package com.edde746.plezy.playback.queue

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmartShuffleTest {
    private fun episode(id: String, count: Int = 0, last: Long? = null, season: Int = 1, subtype: String? = null) =
        MediaItem(id = id, backend = BackendKind.PLEX, kind = MediaKind.EPISODE, viewCount = count, lastViewedAt = last, parentIndex = season, subtype = subtype)

    @Test fun excludesSpecialsExtrasAndDuplicatesAndIsSeeded() {
        val items = listOf(episode("a"), episode("a"), episode("b"), episode("special", season = 0), episode("extra", subtype = "clip"))
        val result = smartShuffle(items, seed = 42, nowSeconds = 1_000_000)
        assertEquals(result, smartShuffle(items, seed = 42, nowSeconds = 1_000_000))
        assertEquals(setOf("a", "b"), result.map { it.id }.toSet())
        assertEquals(2, result.size)
    }

    @Test fun favorsUnwatchedAndOlderItemsAcrossSeeds() {
        val items = listOf(episode("new"), episode("old", 1, 1), episode("recent", 1, 999_999))
        val first = (0L until 2000L).groupingBy { smartShuffle(items, it, 1_000_000).first().id }.eachCount()
        assertTrue(first.getValue("new") > first.getValue("old"))
        assertTrue(first.getValue("old") > first.getValue("recent"))
    }
    // Fork: older watched items should remain distinguishable beyond the first 50 days.
    @Test fun favorsOlderItemsBeyondFiftyDays() {
        val now = 30_000_000L
        val items = listOf(episode("older", 1, now - 200 * 86400L), episode("old", 1, now - 60 * 86400L))
        val first = (0L until 4000L).groupingBy { smartShuffle(items, it, now).first().id }.eachCount()
        assertTrue(first.getValue("older") > first.getValue("old") * 1.1)
    }

}
