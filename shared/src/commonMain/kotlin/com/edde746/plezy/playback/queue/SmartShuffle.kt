package com.edde746.plezy.playback.queue

import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import kotlin.math.ln
import kotlin.random.Random

// Fork: weighted sampling without replacement keeps each playable item in the queue once.
internal fun smartShuffle(items: List<MediaItem>, seed: Long, nowSeconds: Long): List<MediaItem> {
    val random = Random(seed)
    return items.asSequence()
        .filter { it.kind == MediaKind.MOVIE || it.kind == MediaKind.EPISODE }
        .filter { it.subtype.isNullOrBlank() && (it.kind != MediaKind.EPISODE || it.parentIndex != 0) }
        .distinctBy { it.globalKey }
        .map { item ->
            val weight = if ((item.viewCount ?: 0) <= 0 && item.lastViewedAt == null) {
                8.0
            } else {
                val ageDays = item.lastViewedAt?.let { ((nowSeconds - it).coerceAtLeast(0) / 86400.0) } ?: 0.0
                // Fork: keep increasing with age without overtaking never-watched items.
                1.0 + 5.0 * ageDays / (ageDays + 50.0)
            }
            item to (-ln(1.0 - random.nextDouble()) / weight)
        }
        .sortedBy { it.second }
        .map { it.first }
        .toList()
}
