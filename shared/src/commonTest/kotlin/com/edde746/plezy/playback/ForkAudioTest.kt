package com.edde746.plezy.playback

import dev.edde746.mpv.engine.AudioChannels
import dev.edde746.mpv.engine.Downmix
import kotlin.test.Test
import kotlin.test.assertEquals

class ForkAudioTest {
    @Test
    fun aLegacyCenterBoostReadsAsDialogueBoost() {
        assertEquals(DownmixStyle.DIALOGUE_BOOST, effectiveDownmixStyle(null, 9))
        assertEquals(DownmixStyle.STANDARD, effectiveDownmixStyle(null, 0))
        assertEquals(DownmixStyle.STANDARD, effectiveDownmixStyle(DownmixStyle.STANDARD, 9))
    }

    @Test
    fun theStyleDecidesTheCenterLift() {
        assertEquals(Downmix(9, true), forkDownmix(9, true, null))
        assertEquals(Downmix(0, true), forkDownmix(9, true, DownmixStyle.STANDARD))
        assertEquals(Downmix(DIALOGUE_BOOST_DEFAULT_DB, false), forkDownmix(0, false, DownmixStyle.DIALOGUE_BOOST))
        assertEquals(Downmix(Downmix.MAX_CENTER_BOOST_DB, true), forkDownmix(40, true, DownmixStyle.DIALOGUE_BOOST))
    }

    @Test
    fun surroundEncodedFoldsAsStandard() {
        assertEquals(Downmix(0, true), forkDownmix(12, true, DownmixStyle.SURROUND_ENCODED))
    }

    /** Fork: the engine yields `af` and `audio-swresample-o` to these lines, so they are what plays. */
    @Test
    fun nightModeAndSurroundEncodedReachTheEnginesConfig() {
        val both = dev.edde746.mpv.engine.MpvUserConfig.of(forkMpvConfig(true, DownmixStyle.SURROUND_ENCODED, AudioChannels.STEREO))
        assertEquals(NIGHT_MODE_FILTER, both["af"])
        assertEquals(SURROUND_ENCODED_SWRESAMPLE, both["audio-swresample-o"])
        kotlin.test.assertFalse(both.appWrites("af"))
        kotlin.test.assertFalse(both.appWrites("audio-swresample-o"))
        // Pro Logic II is a stereo fold: other limits keep the engine's own swresample options.
        assertEquals("", forkMpvConfig(false, DownmixStyle.SURROUND_ENCODED, AudioChannels.SURROUND_51))
        assertEquals("", forkMpvConfig(false, DownmixStyle.DIALOGUE_BOOST, AudioChannels.STEREO))
    }

    @Test
    fun theUsersOwnMpvConfLineWins() {
        val text = forkMpvConfig(true, null, AudioChannels.ORIGINAL) + "\naf=volume=2"
        assertEquals("volume=2", dev.edde746.mpv.engine.MpvUserConfig.of(text)["af"])
    }
}
