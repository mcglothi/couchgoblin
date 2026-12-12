package com.edde746.plezy.log

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Two-file rotating UTF-8 log under [directory] (`app.log` + `app.log.1`), bounded to ~2x [maxFileBytes]
 * (~2 MiB total by default). Safe from any thread, never spawns background threads, and never throws out of
 * [append] or [appendUncaughtCrash].
 *
 * Callers of [append] pass records already redacted by [Log]; [appendUncaughtCrash] redacts explicitly before
 * writing so secrets never touch disk.
 */
class RotatingFileLog(
    private val directory: File,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
) : PersistentLogStore {
    val activeFile: File = File(directory, ACTIVE_FILE_NAME)
    val previousFile: File = File(directory, PREVIOUS_FILE_NAME)

    private val lock = Any()
    private var output: FileOutputStream? = null
    private var currentBytes: Long = if (activeFile.exists()) activeFile.length() else 0L

    override fun append(epochMillis: Long, level: Log.Level, tag: String, message: String, error: String?) {
        val formatted = try {
            formatRecord(epochMillis, level, tag, message, error)
        } catch (_: Throwable) {
            return
        }
        writeRaw(formatted)
    }

    /**
     * Appends an uncaught-exception record (stack trace + live thread census) directly to the active log file.
     * Kept cheap, bounded, and fully guarded so it is safe to call during an [OutOfMemoryError].
     */
    fun appendUncaughtCrash(
        thread: Thread,
        throwable: Throwable,
        epochMillis: Long = System.currentTimeMillis(),
        census: ThreadCensus? = null,
    ) {
        try {
            val safeThread = redactOrFallback(thread.name ?: "unknown", "unknown").replace('\n', ' ').replace('\r', ' ')
            val className = try { throwable::class.java.name } catch (_: Throwable) { "Throwable" }
            val rawMsg = try { throwable.message } catch (_: Throwable) { null }
            val safeSummary = if (!rawMsg.isNullOrBlank()) {
                val redactedMsg = redactOrFallback(rawMsg.take(512), "(redacted)")
                    .replace('\n', ' ')
                    .replace('\r', ' ')
                "$className: $redactedMsg"
            } else {
                className
            }
            val message = "$CRASH_PREFIX$safeThread: $safeSummary"

            val liveCensus = census ?: captureThreadCensusSafe(limit = CRASH_CENSUS_LIMIT)
            val trace = formatBoundedStackTrace(throwable, className)

            val errorText = StringBuilder(trace.length + liveCensus.groups.size * 48 + 64)
            errorText.append(CENSUS_TOTAL_PREFIX).append(liveCensus.total).append('\n')
            for (group in liveCensus.groups) {
                errorText.append(CENSUS_GROUP_PREFIX)
                    .append(group.count)
                    .append(' ')
                    .append(group.name.replace('\n', ' ').replace('\r', ' '))
                    .append('\n')
            }
            errorText.append(trace)

            append(epochMillis, Log.Level.ERROR, CRASH_TAG, message, errorText.toString().trimEnd('\n'))
        } catch (_: Throwable) {
            // Never throw from crash persistence.
        }
    }

    override fun readEntries(): List<LogBuffer.Entry> = synchronized(lock) {
        val result = ArrayList<LogBuffer.Entry>()
        readFileInto(previousFile, result)
        readFileInto(activeFile, result)
        result
    }

    override fun readCrashRecords(limit: Int): List<CrashLogRecord> {
        val cap = limit.coerceAtLeast(0)
        if (cap == 0) return emptyList()
        return readEntries()
            .asReversed()
            .asSequence()
            .filter { it.tag == CRASH_TAG }
            .take(cap)
            .map(::parseCrashEntry)
            .toList()
    }

    fun close() {
        synchronized(lock) {
            closeOutputLocked()
        }
    }

    private fun writeRaw(text: String) {
        val bytes = try {
            text.toByteArray(Charsets.UTF_8)
        } catch (_: Throwable) {
            return
        }
        synchronized(lock) {
            try {
                if (!directory.exists()) directory.mkdirs()
                if (activeFile.exists() && currentBytes == 0L) currentBytes = activeFile.length()
                if (currentBytes > 0L && currentBytes + bytes.size > maxFileBytes) {
                    rotateLocked()
                }
                val stream = output ?: FileOutputStream(activeFile, true).also { output = it }
                stream.write(bytes)
                stream.flush()
                currentBytes += bytes.size
            } catch (_: Throwable) {
                closeOutputLocked()
            }
        }
    }

    private fun rotateLocked() {
        closeOutputLocked()
        if (previousFile.exists()) previousFile.delete()
        if (activeFile.exists() && !activeFile.renameTo(previousFile)) {
            try {
                activeFile.copyTo(previousFile, overwrite = true)
            } catch (_: Throwable) {
            }
            activeFile.delete()
        }
        currentBytes = 0L
    }

    private fun closeOutputLocked() {
        try {
            output?.close()
        } catch (_: Throwable) {
        }
        output = null
    }

    private fun readFileInto(file: File, out: MutableList<LogBuffer.Entry>) {
        if (!file.exists()) return
        try {
            BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
                var epochMillis = 0L
                var level: Log.Level? = null
                var tag = ""
                val msg = StringBuilder()
                val err = StringBuilder()

                fun flush() {
                    val lvl = level ?: return
                    out.add(
                        LogBuffer.Entry(
                            epochMillis = epochMillis,
                            level = lvl,
                            tag = tag,
                            message = msg.toString(),
                            error = if (err.isNotEmpty()) err.toString() else null,
                        ),
                    )
                    level = null
                    msg.setLength(0)
                    err.setLength(0)
                }

                while (true) {
                    val line = reader.readLine() ?: break
                    val header = parseHeader(line)
                    if (header != null) {
                        flush()
                        epochMillis = header.epochMillis
                        level = header.level
                        tag = header.tag
                        msg.append(header.message)
                    } else if (level != null) {
                        when {
                            line.startsWith('\t') -> {
                                if (err.isNotEmpty()) err.append('\n')
                                err.append(line, 1, line.length)
                            }
                            line.startsWith(MSG_CONT_PREFIX) -> {
                                msg.append('\n').append(line, MSG_CONT_PREFIX.length, line.length)
                            }
                            else -> {
                                if (err.isNotEmpty()) err.append('\n')
                                err.append(line)
                            }
                        }
                    }
                }
                flush()
            }
        } catch (_: Throwable) {
            // Partial/unreadable log file should not break the caller.
        }
    }

    private data class ParsedHeader(val epochMillis: Long, val level: Log.Level, val tag: String, val message: String)

    private fun parseHeader(line: String): ParsedHeader? {
        if (!line.startsWith('[')) return null
        val mid = line.indexOf("] [", startIndex = 1)
        if (mid <= 1) return null
        val epoch = line.substring(1, mid).toLongOrNull() ?: return null
        val lvlEnd = line.indexOf("] ", startIndex = mid + 3)
        if (lvlEnd <= mid + 3) return null
        val level = when (line.substring(mid + 3, lvlEnd)) {
            "DEBUG" -> Log.Level.DEBUG
            "INFO" -> Log.Level.INFO
            "WARN" -> Log.Level.WARN
            "ERROR" -> Log.Level.ERROR
            else -> return null
        }
        val tagEnd = line.indexOf(": ", startIndex = lvlEnd + 2)
        if (tagEnd <= lvlEnd + 2) return null
        val tag = line.substring(lvlEnd + 2, tagEnd)
        val message = line.substring(tagEnd + 2)
        return ParsedHeader(epoch, level, tag, message)
    }

    private fun formatRecord(epochMillis: Long, level: Log.Level, tag: String, message: String, error: String?): String {
        val safeTag = sanitizeTag(tag)
        val cleanMsg = message.replace("\r\n", "\n").replace('\r', '\n')
        val sb = StringBuilder(cleanMsg.length + (error?.length ?: 0) + 48)
        sb.append('[').append(epochMillis).append("] [").append(level.name).append("] ").append(safeTag).append(": ")
        var first = true
        for (line in cleanMsg.split('\n')) {
            if (first) {
                sb.append(line).append('\n')
                first = false
            } else {
                sb.append(MSG_CONT_PREFIX).append(line).append('\n')
            }
        }
        if (error != null) {
            val cleanErr = error.replace("\r\n", "\n").replace('\r', '\n')
            for (line in cleanErr.split('\n')) {
                sb.append('\t').append(line).append('\n')
            }
        }
        val maxRecordChars = (maxFileBytes / 2).coerceAtLeast(4096L).coerceAtMost(MAX_RECORD_CHARS.toLong()).toInt()
        return if (sb.length > maxRecordChars) sb.substring(0, maxRecordChars) + "\n" else sb.toString()
    }

    private fun sanitizeTag(tag: String): String {
        val cleaned = buildString(tag.length) {
            for (ch in tag) {
                append(if (ch == '\n' || ch == '\r' || ch == ':') '_' else ch)
            }
        }.trim()
        return cleaned.ifEmpty { "app" }
    }

    private fun formatBoundedStackTrace(root: Throwable, rootClassName: String): String {
        val sb = StringBuilder(1024)
        val seen = arrayOfNulls<Throwable>(MAX_CAUSE_DEPTH)
        var current: Throwable? = root
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH && sb.length < MAX_TRACE_CHARS) {
            var cycle = false
            for (i in 0 until depth) {
                if (seen[i] === current) {
                    cycle = true
                    break
                }
            }
            if (cycle) break
            seen[depth] = current

            if (depth > 0) sb.append("Caused by: ")
            val name = try { current::class.java.name } catch (_: Throwable) { "Throwable" }
            val msg = try { current.message } catch (_: Throwable) { null }
            sb.append(name)
            if (!msg.isNullOrBlank()) {
                sb.append(": ").append(msg.take(512))
            }
            sb.append('\n')

            val frames = try { current.stackTrace } catch (_: Throwable) { null }
            if (frames != null) {
                val frameLimit = frames.size.coerceAtMost(MAX_FRAMES_PER_THROWABLE)
                for (i in 0 until frameLimit) {
                    if (sb.length >= MAX_TRACE_CHARS) break
                    sb.append("  at ").append(frames[i]).append('\n')
                }
                if (frames.size > frameLimit && sb.length < MAX_TRACE_CHARS) {
                    sb.append("  ... ").append(frames.size - frameLimit).append(" more\n")
                }
            }
            current = try { current.cause } catch (_: Throwable) { null }
            depth++
        }
        val raw = sb.toString().trimEnd('\n')
        return try {
            Redactor.redact(raw)
        } catch (_: Throwable) {
            // If redaction fails under OOM, omit free-text messages and emit only class name + frames.
            buildString(512) {
                append(rootClassName).append('\n')
                val frames = try { root.stackTrace } catch (_: Throwable) { null }
                if (frames != null) {
                    for (i in 0 until frames.size.coerceAtMost(32)) {
                        append("  at ").append(frames[i]).append('\n')
                    }
                }
            }.trimEnd('\n')
        }
    }

    private fun redactOrFallback(raw: String, fallback: String): String = try {
        Redactor.redact(raw)
    } catch (_: Throwable) {
        fallback
    }

    private fun parseCrashEntry(entry: LogBuffer.Entry): CrashLogRecord {
        val (thread, summary) = if (entry.message.startsWith(CRASH_PREFIX)) {
            val rest = entry.message.removePrefix(CRASH_PREFIX)
            val sep = rest.indexOf(": ")
            if (sep > 0) rest.substring(0, sep) to rest.substring(sep + 2) else "unknown" to rest
        } else {
            "unknown" to entry.message
        }
        var total: Int? = null
        val groups = ArrayList<ThreadGroupCount>()
        val traceLines = ArrayList<String>()
        entry.error?.split('\n')?.forEach { line ->
            when {
                line.startsWith(CENSUS_TOTAL_PREFIX) -> {
                    total = line.removePrefix(CENSUS_TOTAL_PREFIX).trim().toIntOrNull()
                }
                line.startsWith(CENSUS_GROUP_PREFIX) -> {
                    val body = line.removePrefix(CENSUS_GROUP_PREFIX)
                    val sp = body.indexOf(' ')
                    val count = if (sp > 0) body.substring(0, sp).toIntOrNull() else null
                    if (count != null && sp + 1 < body.length) {
                        groups.add(ThreadGroupCount(body.substring(sp + 1), count))
                    }
                }
                else -> traceLines.add(line)
            }
        }
        val census = total?.let { ThreadCensus(it, groups) }
        return CrashLogRecord(
            timestamp = entry.epochMillis,
            thread = thread,
            message = summary,
            stackTrace = traceLines.joinToString("\n"),
            threadCensus = census,
        )
    }

    companion object {
        const val ACTIVE_FILE_NAME = "app.log"
        const val PREVIOUS_FILE_NAME = "app.log.1"
        const val CRASH_TAG = "CRASH"
        const val DEFAULT_MAX_FILE_BYTES: Long = 1024L * 1024L

        private const val MSG_CONT_PREFIX = "  "
        private const val CRASH_PREFIX = "Uncaught exception on thread "
        private const val CENSUS_TOTAL_PREFIX = "ThreadCensus-Total: "
        private const val CENSUS_GROUP_PREFIX = "ThreadCensus-Group: "
        private const val CRASH_CENSUS_LIMIT = 15
        private const val MAX_CAUSE_DEPTH = 4
        private const val MAX_FRAMES_PER_THROWABLE = 64
        private const val MAX_TRACE_CHARS = 16_384
        private const val MAX_RECORD_CHARS = 65_536
    }
}

/**
 * Wraps the current default [Thread.UncaughtExceptionHandler] so every uncaught exception appends its redacted
 * stack trace and live thread census to [log] before delegating to [previous]. Safe and re-entrancy guarded.
 */
fun createUncaughtExceptionHandler(
    log: RotatingFileLog,
    previous: Thread.UncaughtExceptionHandler?,
): Thread.UncaughtExceptionHandler {
    val handling = AtomicBoolean(false)
    return Thread.UncaughtExceptionHandler { thread, throwable ->
        if (handling.compareAndSet(false, true)) {
            try {
                log.appendUncaughtCrash(thread, throwable)
            } catch (_: Throwable) {
                // Best effort only; never block delegation to the previous handler.
            } finally {
                handling.set(false)
            }
        }
        previous?.uncaughtException(thread, throwable)
    }
}

/** Installs [createUncaughtExceptionHandler] as the JVM/process default handler. */
fun installUncaughtExceptionHandler(log: RotatingFileLog) {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler(createUncaughtExceptionHandler(log, previous))
}
