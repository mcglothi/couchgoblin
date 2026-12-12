package com.edde746.plezy.log

/** One thread-name group in a [ThreadCensus]: normalized [name] and live [count]. */
data class ThreadGroupCount(val name: String, val count: Int)

/** Point-in-time live thread summary: [total] live threads and the top [groups] by count. */
data class ThreadCensus(val total: Int, val groups: List<ThreadGroupCount>)

/**
 * Groups live threads by name with trailing digits stripped so thread-pool leaks stand out immediately
 * (e.g. `DefaultDispatcher-worker-1` .. `DefaultDispatcher-worker-64` collapse to one group).
 */
object ThreadDiagnostics {
    private const val UNNAMED = "(unnamed)"

    /**
     * Normalizes a thread name for census grouping by stripping trailing digits (and any immediately preceding
     * numbering separator `-`, `_`, `#`, or space when digits were stripped). Blank names become `(unnamed)`;
     * all-digit names stay as-is rather than becoming empty.
     */
    fun normalizeThreadName(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return UNNAMED
        var end = trimmed.length
        while (end > 0 && trimmed[end - 1] in '0'..'9') end--
        if (end == 0) return trimmed
        if (end < trimmed.length) {
            while (end > 0 && trimmed[end - 1] in "-_# ") end--
            if (end == 0) return trimmed
        }
        return trimmed.substring(0, end)
    }

    /** Counts [names] by [normalizeThreadName], sorted descending by count then ascending by name, capped at [limit]. */
    fun groupThreadNames(names: Iterable<String?>, limit: Int = 15, redact: Boolean = true): ThreadCensus {
        val counts = LinkedHashMap<String, Int>()
        var total = 0
        for (raw in names) {
            total++
            val key = normalizeThreadName(raw)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val cap = limit.coerceAtLeast(0)
        if (cap == 0 || counts.isEmpty()) return ThreadCensus(total, emptyList())
        val top = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(cap)
            .map { (name, count) ->
                val safeName = if (redact) runCatching { Redactor.redact(name) }.getOrDefault(name) else name
                ThreadGroupCount(safeName, count)
            }
        return ThreadCensus(total, top)
    }

    /** Formats a single compact log line summarizing [census] with up to [topN] groups. */
    fun formatOneLine(census: ThreadCensus, topN: Int = 5): String {
        val top = census.groups.take(topN.coerceAtLeast(0))
            .joinToString(", ") { "${it.name}=${it.count}" }
        return "threads total=${census.total} top=[$top]"
    }

    /** Captures a live thread census on the current platform (top [limit] groups). */
    fun capture(limit: Int = 15): ThreadCensus = platformCaptureThreadCensus(limit)
}

internal expect fun platformCaptureThreadCensus(limit: Int): ThreadCensus
