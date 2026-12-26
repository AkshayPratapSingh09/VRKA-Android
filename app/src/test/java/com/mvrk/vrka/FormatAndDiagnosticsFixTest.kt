package com.mvrk.vrka

import com.mvrk.vrka.engine.cleanErrorOutput
import com.mvrk.vrka.engine.isContainerMuxFailure
import com.mvrk.vrka.engine.isRequestedFormatUnavailableFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FormatAndDiagnosticsFixTest {

    @Test
    fun lowQualitySelectorsIncludePortraitAndClosestLowestFallbackBeforeBest() {
        val sel120 = DownloadRequestFactory.buildVideoFormat(120, prefer60Fps = false)
        assertEquals(
            "bestvideo[height<=120]+bestaudio/bestvideo[width<=120]+bestaudio/best[height<=120]/best[width<=120]/worstvideo+bestaudio/worst/best",
            sel120,
        )

        val sel360 = DownloadRequestFactory.buildVideoFormat(360, prefer60Fps = false)
        assertTrue(sel360.contains("bestvideo[width<=360]+bestaudio"))
        assertTrue(sel360.endsWith("/best"))

        // High-tier contracts remain intact.
        assertEquals(
            "bestvideo[height<=720]+bestaudio/best[height<=720]/best",
            DownloadRequestFactory.buildVideoFormat(720, prefer60Fps = false),
        )
    }

    @Test
    fun downloadOmitsMergeOutputFormatWhenNativeContainerFallbackRequested() {
        val staging = File("build/format-fix-test")
        val job = DownloadJob(
            id = "job-native-mux",
            request = DownloadRequest(url = "https://example.test/watch?v=1", quality = VideoQuality.P1080),
        )
        val defaultCmd = DownloadRequestFactory.download(job, staging)
        assertEquals("mp4", defaultCmd.getOption("--merge-output-format"))

        val fallbackCmd = DownloadRequestFactory.download(job, staging, mergeFormat = null)
        assertNull(fallbackCmd.getOption("--merge-output-format"))
    }

    @Test
    fun cleanErrorOutputIgnoresBareEmptyErrorPrefixesAndDetectsMuxAndFormatErrors() {
        val cleanedWithDetail = cleanErrorOutput("ERROR:\nERROR:\nHTTP Error 403: Forbidden\n")
        assertEquals("HTTP Error 403: Forbidden", cleanedWithDetail)

        val cleanedOnlyBare = cleanErrorOutput("ERROR:\nERROR:\n")
        assertEquals("", cleanedOnlyBare)

        assertTrue(
            isContainerMuxFailure(
                "Postprocessing: FFmpeg error",
                "[Merger] Could not find tag for codec opus in stream #1, codec not currently supported in container mp4",
            ),
        )
        assertFalse(isContainerMuxFailure("Unable to embed thumbnail", ""))

        assertTrue(isRequestedFormatUnavailableFailure("ERROR: [youtube] xyz: Requested format is not available."))
        assertFalse(isRequestedFormatUnavailableFailure("HTTP Error 403: Forbidden"))
    }

    @Test
    fun shareFormatExtractorBucketsPortraitVideosByShortEdgeAndMapsAudioTiers() {
        val json = """
            {
              "title": "Vertical Short",
              "channel": "Creator",
              "duration": 42,
              "formats": [
                {"format_id": "v1080", "vcodec": "avc1", "acodec": "none", "width": 1080, "height": 1920, "fps": 60, "filesize": 12000000},
                {"format_id": "v720", "vcodec": "avc1", "acodec": "none", "width": 720, "height": 1280, "fps": 30, "filesize": 6000000},
                {"format_id": "v360", "vcodec": "avc1", "acodec": "none", "width": 360, "height": 640, "fps": 30, "filesize": 2500000},
                {"format_id": "v144", "vcodec": "avc1", "acodec": "none", "width": 144, "height": 256, "fps": 30, "filesize": 900000},
                {"format_id": "a251", "vcodec": "none", "acodec": "opus", "abr": 160, "filesize": 500000}
              ]
            }
        """.trimIndent()

        val parsed = ShareFormatExtractor.parseMetadataJson("https://youtube.com/shorts/abc", json)
        assertNotNull(parsed)
        val qualities = parsed!!.videoOptions.map { it.quality }
        assertTrue(VideoQuality.P1080 in qualities)
        assertTrue(VideoQuality.P720 in qualities)
        assertTrue(VideoQuality.P360 in qualities)
        assertTrue(VideoQuality.P144 in qualities)
        assertFalse("1080p portrait must not be mislabeled as 1440p", VideoQuality.P1440 in qualities)
        assertEquals(60, parsed.videoOptions.first { it.quality == VideoQuality.P1080 }.fps)
    }
}
