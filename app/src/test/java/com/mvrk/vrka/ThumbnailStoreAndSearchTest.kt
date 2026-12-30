package com.mvrk.vrka

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mvrk.vrka.storage.RoomStorageRepository
import com.mvrk.vrka.storage.VrkaDatabase
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThumbnailStoreAndSearchTest {
    private lateinit var context: Context
    private lateinit var database: VrkaDatabase
    private lateinit var repository: RoomStorageRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ThumbnailCache.clear()
        ThumbnailStore.jobDirectory(context).deleteRecursively()
        ThumbnailStore.previewDirectory(context).deleteRecursively()
        database = Room.inMemoryDatabaseBuilder(context, VrkaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomStorageRepository(database)
    }

    @After
    fun tearDown() {
        runCatching { database.close() }
        ThumbnailCache.clear()
        ThumbnailStore.jobDirectory(context).deleteRecursively()
        ThumbnailStore.previewDirectory(context).deleteRecursively()
    }

    @Test
    fun remoteThumbnailIsDownsampledCompressedToLightWebpAndAvailableOffline() = runBlocking {
        val largeBmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(30, 144, 90))
        }
        val pngBytes = ByteArrayOutputStream().use { out ->
            largeBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        val requests = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/thumb.png") { exchange ->
                requests.incrementAndGet()
                exchange.sendResponseHeaders(200, pngBytes.size.toLong())
                exchange.responseBody.use { it.write(pngBytes) }
            }
            start()
        }
        try {
            val thumbUrl = "http://127.0.0.1:${server.address.port}/thumb.png"
            val jobId = UUID.randomUUID().toString()

            val loaded = ThumbnailStore.resolveOrFetch(
                context = context,
                url = thumbUrl,
                jobId = jobId,
                outputUris = emptyList(),
            )
            assertNotNull("Expected downloaded thumbnail bitmap", loaded)
            assertTrue("Width must be bounded <= 320px", loaded!!.width <= 320)
            assertTrue("Height must be bounded <= 180px", loaded.height <= 180)

            val savedFile = ThumbnailStore.jobThumbnailFile(context, jobId)
            assertNotNull(savedFile)
            assertTrue("Lightweight disk file must exist in filesDir/thumbnails", savedFile!!.isFile)
            assertTrue("Cached file should be non-empty", savedFile.length() > 0L)
            assertFalse("No temporary file should remain", File(savedFile.parentFile, "${savedFile.name}.tmp").exists())
            assertEquals("Request count should be 1", 1, requests.get())

            // Evict RAM cache and shut down server to simulate app restart + offline / expired CDN
            ThumbnailCache.clear()
            server.stop(0)

            val offlineLoaded = ThumbnailStore.resolveOrFetch(
                context = context,
                url = thumbUrl,
                jobId = jobId,
                outputUris = emptyList(),
            )
            assertNotNull("Thumbnail must still load offline from local lightweight WebP", offlineLoaded)
            assertEquals(loaded.width, offlineLoaded!!.width)

            ThumbnailStore.deleteForJob(context, jobId)
            assertFalse("Deleting job must remove disk thumbnail", savedFile.exists())
        } finally {
            runCatching { server.stop(0) }
        }
    }

    @Test
    fun previewThumbnailPromotesIntoJobStorageWithoutRefetching() = runBlocking {
        val bmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(151, 231, 186))
        }
        val pngBytes = ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        val requests = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/preview.png") { exchange ->
                requests.incrementAndGet()
                exchange.sendResponseHeaders(200, pngBytes.size.toLong())
                exchange.responseBody.use { it.write(pngBytes) }
            }
            start()
        }
        try {
            val thumbUrl = "http://127.0.0.1:${server.address.port}/preview.png"

            // First open in ShareFormatPickerSheet (jobId == null)
            val preview = ThumbnailStore.resolveOrFetch(context, thumbUrl, jobId = null, outputUris = emptyList())
            assertNotNull(preview)
            assertTrue(ThumbnailStore.previewThumbnailFile(context, thumbUrl)!!.isFile)

            // Clear RAM cache and verify JobCard promotes from preview file with 0 extra HTTP requests
            ThumbnailCache.clear()
            val jobId = UUID.randomUUID().toString()
            val jobLoaded = ThumbnailStore.resolveOrFetch(context, thumbUrl, jobId = jobId, outputUris = emptyList())
            assertNotNull(jobLoaded)
            assertTrue(ThumbnailStore.hasJobThumbnail(context, jobId))
            assertEquals(1, requests.get())
        } finally {
            runCatching { server.stop(0) }
        }
    }

    @Test
    fun deadRemoteUrlReturnsNullCleanlyWhenNoLocalFallbackExists() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/missing.jpg") { exchange ->
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            }
            start()
        }
        try {
            val result = ThumbnailStore.resolveOrFetch(
                context = context,
                url = "http://127.0.0.1:${server.address.port}/missing.jpg",
                jobId = UUID.randomUUID().toString(),
                outputUris = emptyList(),
            )
            assertNull(result)
        } finally {
            runCatching { server.stop(0) }
        }
    }

    @Test
    fun downloadJobSearchMatchesTitleUploaderUrlResolutionAndFormat() {
        val job = DownloadJob(
            id = UUID.randomUUID().toString(),
            request = DownloadRequest(
                url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                mode = MediaMode.VIDEO,
                quality = VideoQuality.P1080,
            ),
            title = "Relaxing Synthwave Mix 100% Pure",
            uploader = "SynthChannel_Official",
            actualResolution = "1080p60",
            state = JobState.DONE,
        )

        assertTrue(DownloadJobSearch.matches(job, ""))
        assertTrue(DownloadJobSearch.matches(job, "", HistoryMediaFilter.VIDEO))
        assertFalse(DownloadJobSearch.matches(job, "", HistoryMediaFilter.AUDIO))
        assertTrue(DownloadJobSearch.matches(job, "synthwave"))
        assertTrue(DownloadJobSearch.matches(job, "SynthChannel"))
        assertTrue(DownloadJobSearch.matches(job, "1080p60"))
        assertTrue(DownloadJobSearch.matches(job, "dQw4w9WgXcQ"))
        assertTrue(DownloadJobSearch.matches(job, "synthwave video"))
        assertFalse(DownloadJobSearch.matches(job, "audio mp3"))
        assertFalse(DownloadJobSearch.matches(job, "unrelated query"))
    }

    @Test
    fun roomHistorySearchFiltersSafelyAndEscapesSqlWildcards() = runBlocking {
        val job1 = DownloadJob(
            id = UUID.randomUUID().toString(),
            request = DownloadRequest(url = "https://example.com/watch?v=1", mode = MediaMode.VIDEO),
            title = "100% Kotlin_Coroutines Deep Dive",
            uploader = "Android Devs",
            actualResolution = "1440p",
            state = JobState.DONE,
            legacyVerification = "LEGACY_DONE_NO_HASH",
            outputUris = listOf("content://media/external/video/1"),
            createdAt = 1000L,
            updatedAt = 2000L,
        )
        val job2 = DownloadJob(
            id = UUID.randomUUID().toString(),
            request = DownloadRequest(url = "https://example.com/watch?v=2", mode = MediaMode.AUDIO, audioFormat = AudioFormat.OPUS),
            title = "Acoustic Guitar Session",
            uploader = "IndieStudio",
            state = JobState.DONE,
            legacyVerification = "LEGACY_DONE_NO_HASH",
            outputUris = listOf("content://media/external/audio/2"),
            createdAt = 1100L,
            updatedAt = 2100L,
        )
        val saveResult = repository.saveJobs(listOf(job1, job2), emptySet())
        assertTrue(saveResult.success)

        assertEquals(2, repository.terminalCount(""))
        assertEquals(1, repository.terminalCount("", HistoryMediaFilter.VIDEO))
        assertEquals(1, repository.terminalCount("", HistoryMediaFilter.AUDIO))
        assertEquals(listOf(job1.id), repository.terminalJobIds("", HistoryMediaFilter.VIDEO))
        assertEquals(listOf(job2.id), repository.terminalJobIds("", HistoryMediaFilter.AUDIO))
        val videoPage = repository.historyPagingSource("", HistoryMediaFilter.VIDEO).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(job1.id), videoPage.data.map { it.id })
        val audioPage = repository.historyPagingSource("", HistoryMediaFilter.AUDIO).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(job2.id), audioPage.data.map { it.id })

        assertEquals(1, repository.terminalCount("100%"))
        assertEquals(1, repository.terminalCount("Kotlin_Coroutines"))
        assertEquals(listOf(job1.id), repository.terminalJobIds("Android Devs"))
        assertEquals(listOf(job2.id), repository.terminalJobIds("Acoustic"))
        assertEquals(0, repository.terminalCount("nonexistent"))

        val pageResult = repository.historyPagingSource("IndieStudio").load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(job2.id), pageResult.data.map { it.id })
    }
}
