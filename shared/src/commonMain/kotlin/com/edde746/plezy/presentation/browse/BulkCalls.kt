package com.edde746.plezy.presentation.browse

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Fixed worker pool: even a large loaded list creates at most [concurrency] coroutines. */
internal suspend fun <T, R> List<T>.mapBulk(concurrency: Int = 4, work: suspend (T) -> R): List<R> = coroutineScope {
    require(concurrency > 0)
    val workers = minOf(concurrency, size)
    (0 until workers).map { worker ->
        async { (worker until size step workers).map { index -> index to work(this@mapBulk[index]) } }
    }.awaitAll().flatten().sortedBy { it.first }.map { it.second }
}
