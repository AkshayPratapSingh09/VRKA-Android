package com.mvrk.vrka.player

import com.mvrk.vrka.DownloadJob
import com.mvrk.vrka.DownloadRequest
import com.mvrk.vrka.JobState
import org.junit.Assert.assertEquals
import org.junit.Test

class VrkaPlaybackHostQueueTest {

    @Test
    fun buildHistoryQueueFiltersMissingMediaAndAttachesSidecarSubtitles() {
        val doneExistingVideo = DownloadJob(
            id = "job-1",
            request = DownloadRequest(url = "https://example.test/v1"),
            state = JobState.DONE,
            title = "Sample Video",
            uploader = "Studio",
            durationText = "03:20",
            actualResolution = "1080p",
            outputUris = listOf("file:///media/video.mp4", "file:///media/video.en.srt"),
        )
        val doneMissingVideo = DownloadJob(
            id = "job-missing",
            request = DownloadRequest(url = "https://example.test/v2"),
            state = JobState.DONE,
            title = "Deleted Video",
            outputUris = listOf("file:///media/deleted.mp4"),
        )
        val doneExistingAudio = DownloadJob(
            id = "job-2",
            request = DownloadRequest(url = "https://example.test/a1"),
            state = JobState.DONE,
            title = "Audio Track",
            outputUris = listOf("file:///media/audio.m4a"),
        )
        val failedJob = DownloadJob(
            id = "job-failed",
            request = DownloadRequest(url = "https://example.test/fail"),
            state = JobState.FAILED,
            outputUris = listOf("file:///media/audio.m4a"),
        )

        val existing = setOf(
            "file:///media/video.mp4",
            "file:///media/video.en.srt",
            "file:///media/audio.m4a",
        )

        val (queue, startIndex) = VrkaPlaybackHost.buildHistoryQueue(
            jobs = listOf(doneExistingVideo, doneMissingVideo, doneExistingAudio, failedJob),
            clickedJob = doneExistingAudio,
            clickedUri = "file:///media/audio.m4a",
            fileExists = { it in existing },
        )

        assertEquals(2, queue.size)
        assertEquals(1, startIndex)
        assertEquals("Sample Video", queue[0].displayTitle)
        assertEquals(listOf("file:///media/video.en.srt"), queue[0].subtitleUris)
        assertEquals("Audio Track", queue[1].displayTitle)
        assertEquals("03:20", queue[0].displayDuration)
    }

    @Test
    fun softenedLoudnessGainNeverAmplifiesAndSoftensAttenuation() {
        assertEquals(1f, softenedLoudnessGain(1f), 0.0001f)
        assertEquals(0.85f, softenedLoudnessGain(0.7f), 0.0001f)
        assertEquals(0.5f, softenedLoudnessGain(0f), 0.0001f)
    }
}
