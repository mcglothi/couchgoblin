package com.edde746.plezy.music

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** Fork: real playback cannot create a decoder until the asynchronous native preview release has completed. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PreviewPlaybackHandoffTest {
    @Test fun videoWaitsForPreviewTerminationBeforeClaimingMusic() = runTest {
        val coordinator = PlaybackCoordinator()
        val terminated = CompletableDeferred<Unit>()
        var stopped = false
        var musicStopped = false
        coordinator.stopHomePreview = {
            stopped = true
            coordinator.retiringHomePreview(terminated)
            coordinator.stopHomePreview = null
        }
        coordinator.registerMusicSession { musicStopped = true }
        val claim = async { coordinator.claimVideo() }
        runCurrent()
        assertTrue(stopped)
        assertFalse(musicStopped)
        assertFalse(claim.isCompleted)
        terminated.complete(Unit)
        claim.await()
        assertTrue(musicStopped)
    }

    @Test fun retirementSurvivesHomeDisposalAndIsAwaitedOnlyOnce() = runTest {
        val coordinator = PlaybackCoordinator()
        val terminated = CompletableDeferred<Unit>()
        coordinator.retiringHomePreview(terminated)
        coordinator.stopHomePreview = null // Home disposed before playback opens
        val wait = async { coordinator.awaitHomePreviewReleased() }
        runCurrent()
        assertFalse(wait.isCompleted)
        terminated.complete(Unit)
        wait.await()
        coordinator.awaitHomePreviewReleased()
    }
}
