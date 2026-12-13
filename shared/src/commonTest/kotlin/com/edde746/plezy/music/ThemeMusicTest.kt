package com.edde746.plezy.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeMusicTest {
    private val show = ThemeMusicSource("https://plex.example.test/library/metadata/500/theme/1", emptyMap())

    private fun input(
        enabled: Boolean = true,
        musicPlaying: Boolean = false,
        source: ThemeMusicSource? = show,
        foreground: Boolean = true,
        screensaverActive: Boolean = false,
        playbackActive: Boolean = false,
    ) = ThemeMusicInput(enabled, musicPlaying, source, foreground, screensaverActive, playbackActive)

    @Test
    fun `setting off stops theme`() {
        assertEquals(ThemeMusicCommand.Stop, themeMusicCommand(input(enabled = false), ThemeMusicState(show, ThemeMusicStatus.PLAYING)))
    }

    @Test
    fun `music playing stops theme`() {
        assertEquals(ThemeMusicCommand.Stop, themeMusicCommand(input(musicPlaying = true), ThemeMusicState(show, ThemeMusicStatus.PLAYING)))
    }

    @Test
    fun `no theme stops theme`() {
        assertEquals(ThemeMusicCommand.Stop, themeMusicCommand(input(source = null), ThemeMusicState(show, ThemeMusicStatus.PLAYING)))
    }

    @Test
    fun `show to season keeps playing theme`() {
        assertNull(themeMusicCommand(input(source = show), ThemeMusicState(show, ThemeMusicStatus.PLAYING)))
    }

    @Test
    fun `start playback stops theme`() {
        assertEquals(ThemeMusicCommand.Stop, themeMusicCommand(input(playbackActive = true), ThemeMusicState(show, ThemeMusicStatus.PLAYING)))
    }
}
