package com.mvrk.vrka.player

import android.content.Context
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VrkaPlayerSurfaceAndRotationTest {

    @Test
    fun autoAdvanceUpdatesCurrentItemTitleAndQueueChangeInState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val track1 = PlayableItem.LocalMedia(
            uri = "file:///media/nonexistent-1.mp4",
            title = "First Video",
            jobId = "job-1",
        )
        val track2 = PlayableItem.LocalMedia(
            uri = "file:///media/nonexistent-2.mp4",
            title = "Second Video",
            jobId = "job-2",
        )
        val player = VrkaPlayerImpl(
            localEngineFactory = { AndroidLocalPlayer(context) },
            mainDispatcher = Dispatchers.Main.immediate,
        )
        try {
            player.setQueue(listOf(track1, track2), playIndex = 0, playWhenReady = false)
            assertEquals("First Video", player.queue.value.currentItem?.displayTitle)

            player.onEngineAutoAdvanced(track2)
            assertEquals(1, player.queue.value.currentIndex)
            assertEquals("Second Video", player.queue.value.currentItem?.displayTitle)
            assertEquals(QueueChange.Auto, player.queue.value.lastChange)
        } finally {
            player.release()
        }
    }

    @Test
    fun videoSizeAspectRatioAccountsForPixelRatioAndZeroHeight() {
        val standard16x9 = VideoSize(width = 1920, height = 1080)
        assertEquals(16f / 9f, standard16x9.aspectRatio, 0.0001f)

        val anamorphic = VideoSize(width = 1440, height = 1080, pixelWidthHeightRatio = 4f / 3f)
        assertEquals(16f / 9f, anamorphic.aspectRatio, 0.0001f)

        val invalid = VideoSize(width = 1280, height = 0)
        assertEquals(0f, invalid.aspectRatio, 0.0001f)
    }

    @Test
    fun staleContainerDetachDoesNotClearNewerVideoContainer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val host = VrkaPlaybackHost(context, scope)
        try {
            val inlineContainer = FrameLayout(context)
            val fullscreenContainer = FrameLayout(context)

            host.attachVideoContainer(inlineContainer)
            host.attachVideoContainer(fullscreenContainer)

            // Simulate an outgoing composable's onDispose running after the incoming one attached.
            host.detachVideoContainerIfMatches(inlineContainer)

            val attached = host.player.javaClass
                .getDeclaredField("attachedVideoContainer")
                .apply { isAccessible = true }
                .get(host.player)
            assertTrue(
                "Expected fullscreen container to remain attached after stale container disposed",
                attached === fullscreenContainer,
            )

            host.detachVideoContainerIfMatches(fullscreenContainer)
            val afterClear = host.player.javaClass
                .getDeclaredField("attachedVideoContainer")
                .apply { isAccessible = true }
                .get(host.player)
            assertEquals(null, afterClear)
        } finally {
            host.player.release()
            scope.cancel()
        }
    }

    @Test
    fun rotationTogglesLandscapeAndPortraitAndResetsWhenExitingFullscreenOrOverlay() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val host = VrkaPlaybackHost(context, scope)
        try {
            assertEquals(VrkaPlaybackHost.VideoRotation.Free, host.videoRotation.value)

            host.openNowPlaying()
            assertTrue(host.nowPlayingExpanded.value)

            host.setFullscreen(true)
            assertTrue(host.videoFullscreen.value)

            host.toggleScreenOrientation(currentlyLandscape = false)
            assertEquals(VrkaPlaybackHost.VideoRotation.Landscape, host.videoRotation.value)

            host.toggleScreenOrientation(currentlyLandscape = true)
            assertEquals(VrkaPlaybackHost.VideoRotation.Portrait, host.videoRotation.value)

            host.setFullscreen(false)
            assertFalse(host.videoFullscreen.value)
            assertEquals(VrkaPlaybackHost.VideoRotation.Free, host.videoRotation.value)

            host.toggleScreenOrientation(currentlyLandscape = false)
            assertEquals(VrkaPlaybackHost.VideoRotation.Landscape, host.videoRotation.value)

            host.closeNowPlaying()
            assertFalse(host.nowPlayingExpanded.value)
            assertEquals(VrkaPlaybackHost.VideoRotation.Free, host.videoRotation.value)
        } finally {
            host.player.release()
            scope.cancel()
        }
    }
}
