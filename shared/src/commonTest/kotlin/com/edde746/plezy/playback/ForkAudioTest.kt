package com.edde746.plezy.playback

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
}
