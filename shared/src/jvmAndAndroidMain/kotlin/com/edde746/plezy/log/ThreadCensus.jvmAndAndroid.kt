package com.edde746.plezy.log

internal actual fun platformCaptureThreadCensus(limit: Int): ThreadCensus = captureThreadCensusSafe(limit)

/**
 * Captures live thread counts grouped by normalized name using [Thread.getAllStackTraces], falling back to root
 * [ThreadGroup.enumerate] if allocating stack traces fails (e.g. under OOM / pthread exhaustion). Never throws.
 */
fun captureThreadCensusSafe(limit: Int = 15): ThreadCensus {
    val cap = limit.coerceAtLeast(0)
    val counts = HashMap<String, Int>(64)
    var total = 0
    val collected = try {
        val traces = Thread.getAllStackTraces()
        for (thread in traces.keys) {
            total++
            val key = ThreadDiagnostics.normalizeThreadName(thread.name)
            counts[key] = (counts[key] ?: 0) + 1
        }
        true
    } catch (_: Throwable) {
        false
    }
    if (!collected) {
        total = 0
        counts.clear()
        try {
            var root = Thread.currentThread().threadGroup
            while (root?.parent != null) root = root.parent
            if (root != null) {
                var size = (root.activeCount() + 32).coerceAtLeast(64)
                var array = arrayOfNulls<Thread>(size)
                var count = root.enumerate(array, true)
                var attempts = 0
                while (count >= array.size && attempts < 3) {
                    size = (array.size * 2).coerceAtMost(8192)
                    array = arrayOfNulls(size)
                    count = root.enumerate(array, true)
                    attempts++
                }
                for (i in 0 until count) {
                    val thread = array[i] ?: continue
                    total++
                    val key = ThreadDiagnostics.normalizeThreadName(thread.name)
                    counts[key] = (counts[key] ?: 0) + 1
                }
            }
        } catch (_: Throwable) {
            return ThreadCensus(total, emptyList())
        }
    }
    if (cap == 0 || counts.isEmpty()) return ThreadCensus(total, emptyList())
    val sorted = counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(cap)
        .map { (name, count) ->
            val safe = try { Redactor.redact(name) } catch (_: Throwable) { name }
            ThreadGroupCount(safe, count)
        }
    return ThreadCensus(total, sorted)
}
