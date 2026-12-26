package com.mvrk.vrka.player.ui

import com.mvrk.vrka.R
import com.mvrk.vrka.player.PlaybackConfig
import com.mvrk.vrka.player.VideoQualityOption
import com.mvrk.vrka.player.VideoQualityState
import com.mvrk.vrka.player.showsVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiHelpersTest {

    @Test
    fun eqPresetNameResIdentifiesPresetsAndCustomCurve() {
        assertEquals(R.string.sound_preset_flat, eqPresetNameRes(List(10) { 0f }))
        assertEquals(
            R.string.sound_preset_bass,
            eqPresetNameRes(listOf(6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f, 0f)),
        )
        assertEquals(
            R.string.sound_preset_custom,
            eqPresetNameRes(listOf(11f, -4f, 0f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)),
        )
    }

    @Test
    fun trimFloatFormatsIntegersAndDecimalsCleanly() {
        assertEquals("1", trimFloat(1f))
        assertEquals("1.25", trimFloat(1.25f))
        assertEquals("0.5", trimFloat(0.5f))
    }

    @Test
    fun showsVideoRespectsAudioOnlyAndTrackCapabilities() {
        val withVideo = VideoQualityState(
            options = VideoQualityState.LOCAL_BASE_OPTIONS + VideoQualityOption("hd720", "720p"),
            actualQuality = "hd720",
            preferredQuality = VideoQualityState.AUTO,
        )
        assertTrue(showsVideo(PlaybackConfig(audioOnly = false), withVideo))
        assertFalse(showsVideo(PlaybackConfig(audioOnly = true), withVideo))

        val audioOnlySource = VideoQualityState(
            options = emptyList(),
            actualQuality = VideoQualityState.AUDIO_ONLY,
            preferredQuality = VideoQualityState.AUDIO_ONLY,
        )
        assertFalse(showsVideo(PlaybackConfig(audioOnly = false), audioOnlySource))
    }
}
