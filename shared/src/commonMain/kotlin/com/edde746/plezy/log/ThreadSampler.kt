package com.edde746.plezy.log

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Lightweight periodic thread-census sampler: every [period] (default 5 minutes), only while [playing] is true,
 * logs one line with the live thread total and top 5 groups through [Log] (reaching the persistent log as well as
 * [LogBuffer]). Suspends with zero timers when nothing is playing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ThreadSampler(
    private val playing: Flow<Boolean>,
    private val period: Duration = DEFAULT_PERIOD,
    private val capture: suspend () -> ThreadCensus = { ThreadDiagnostics.capture(limit = TOP_GROUPS) },
    private val log: (String) -> Unit = { line -> Log.i(TAG) { line } },
) {
    suspend fun run() {
        playing.distinctUntilChanged().collectLatest { active ->
            if (!active) return@collectLatest
            while (true) {
                delay(period)
                val census = capture()
                log(ThreadDiagnostics.formatOneLine(census, topN = TOP_GROUPS))
            }
        }
    }

    companion object {
        const val TAG = "threads"
        const val TOP_GROUPS = 5
        val DEFAULT_PERIOD: Duration = 5.minutes
    }
}
