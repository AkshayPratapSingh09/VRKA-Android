package com.mvrk.vrka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadAccountingTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun playlistPublishedMediaSizeIsTheSumOfAllMediaOutputs() {
        val first = tempFolder.newFile("001.mp4").apply { writeBytes(ByteArray(1_000_000)) }
        val second = tempFolder.newFile("002.webm").apply { writeBytes(ByteArray(2_000_000)) }
        val subtitles = tempFolder.newFile("001.en.srt").apply { writeBytes(ByteArray(500_000)) }

        assertEquals(3_000_000L, DownloadAccounting.mediaOutputBytes(listOf(first, second, subtitles)))
    }

    @Test
    fun sidecarsAreNeverCountedAsMedia() {
        val subtitles = tempFolder.newFile("subtitle.vtt").apply { writeBytes(ByteArray(10)) }
        assertFalse(DownloadAccounting.isMediaExtension("vtt"))
        assertNull(DownloadAccounting.mediaOutputBytes(listOf(subtitles)))
    }

    @Test
    fun allDeclaredVideoAndAudioExtensionsAreMedia() {
        listOf("mp4", "mkv", "webm", "mov", "m4v", "ts", "mp3", "m4a", "mka", "aac", "opus", "flac", "wav", "ogg")
            .forEach { extension ->
                assertTrue("$extension must count as media", DownloadAccounting.isMediaExtension(extension))
            }
    }

    @Test
    fun historyStorageSummaryAdjustsForDeletedFilesAndExcludesSidecars() {
        val f1 = tempFolder.newFile("video1.mp4").apply { writeBytes(ByteArray(12_000)) }
        val f2 = tempFolder.newFile("audio2.mp3").apply { writeBytes(ByteArray(5_000)) }
        val sub1 = tempFolder.newFile("video1.en.srt").apply { writeBytes(ByteArray(400)) }
        val deletedFile = tempFolder.newFile("deleted.mp4").apply {
            writeBytes(ByteArray(99_000))
            delete()
        }

        val done1 = DownloadJob(
            id = "done-1",
            request = DownloadRequest(url = "https://example.test/1"),
            state = JobState.DONE,
            actualFinalFileBytes = 12_000L,
            outputUris = listOf(f1.toURI().toString(), sub1.toURI().toString()),
        )
        val done2 = DownloadJob(
            id = "done-2",
            request = DownloadRequest(url = "https://example.test/2"),
            state = JobState.DONE,
            actualFinalFileBytes = 5_000L,
            outputUris = listOf(f2.toURI().toString()),
        )
        val doneDeleted = DownloadJob(
            id = "done-deleted",
            request = DownloadRequest(url = "https://example.test/3"),
            state = JobState.DONE,
            actualFinalFileBytes = 99_000L,
            outputUris = listOf(deletedFile.toURI().toString()),
        )
        val failedIgnored = DownloadJob(
            id = "failed-1",
            request = DownloadRequest(url = "https://example.test/4"),
            state = JobState.FAILED,
            actualFinalFileBytes = 50_000L,
            outputUris = listOf(f1.toURI().toString()),
        )

        val summary = DownloadAccounting.computeHistoryStorageSummary(
            listOf(done1, done2, doneDeleted, failedIgnored),
        ) { uriText ->
            val file = java.io.File(java.net.URI(uriText))
            MediaOutputProbe(
                exists = file.isFile,
                bytes = if (file.isFile) file.length() else 0L,
                extension = file.extension.takeIf { it.isNotBlank() },
            )
        }

        assertEquals(17_000L, summary.totalBytes)
        assertEquals(2, summary.availableMediaCount)
        assertEquals(1, summary.missingMediaCount)
        assertEquals(3, summary.totalMediaJobsCount)
    }

    @Test
    fun findDeletedHistoryJobIdsTargetsOnlyJobsWhoseMediaFilesWereAllRemoved() {
        val intact = tempFolder.newFile("kept.mp4").apply { writeBytes(ByteArray(100)) }
        val removed = tempFolder.newFile("removed.mp4").apply {
            writeBytes(ByteArray(100))
            delete()
        }
        val removedSecond = tempFolder.newFile("removed2.m4a").apply {
            writeBytes(ByteArray(100))
            delete()
        }
        val existingSub = tempFolder.newFile("removed.en.srt").apply { writeBytes(ByteArray(10)) }

        val intactJob = DownloadJob(
            id = "intact",
            request = DownloadRequest(url = "https://example.test/1"),
            state = JobState.DONE,
            outputUris = listOf(intact.toURI().toString()),
        )
        val partialPlaylistJob = DownloadJob(
            id = "partial",
            request = DownloadRequest(url = "https://example.test/2"),
            state = JobState.DONE,
            outputUris = listOf(intact.toURI().toString(), removed.toURI().toString()),
        )
        val deletedWithExistingSidecarJob = DownloadJob(
            id = "deleted-with-sub",
            request = DownloadRequest(url = "https://example.test/3"),
            state = JobState.DONE,
            outputUris = listOf(removed.toURI().toString(), existingSub.toURI().toString()),
        )
        val deletedSecondJob = DownloadJob(
            id = "deleted-2",
            request = DownloadRequest(url = "https://example.test/4"),
            state = JobState.DONE,
            outputUris = listOf(removedSecond.toURI().toString()),
        )
        val noOutputJob = DownloadJob(
            id = "no-outputs",
            request = DownloadRequest(url = "https://example.test/5"),
            state = JobState.DONE,
            outputUris = emptyList(),
        )
        val runningJob = DownloadJob(
            id = "downloading",
            request = DownloadRequest(url = "https://example.test/6"),
            state = JobState.DOWNLOADING,
            outputUris = listOf(removed.toURI().toString()),
        )

        var probeCalls = 0
        val deletedIds = DownloadAccounting.findDeletedHistoryJobIds(
            listOf(intactJob, partialPlaylistJob, deletedWithExistingSidecarJob, deletedSecondJob, noOutputJob, runningJob),
        ) { uriText ->
            probeCalls++
            val file = java.io.File(java.net.URI(uriText))
            MediaOutputProbe(
                exists = file.isFile,
                bytes = if (file.isFile) file.length() else 0L,
                extension = file.extension.takeIf { it.isNotBlank() },
            )
        }

        assertEquals(listOf("deleted-with-sub", "deleted-2"), deletedIds)
        // intact, removed, removed.en.srt, removed2 -> 4 unique URIs probed once each.
        assertEquals(4, probeCalls)
    }
}
