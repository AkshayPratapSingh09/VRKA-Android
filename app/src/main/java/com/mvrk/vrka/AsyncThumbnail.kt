package com.mvrk.vrka

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object ThumbnailCache {
    private val maxMemory = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSize = (maxMemory / 8).coerceAtLeast(1024)
    private val cache = object : LruCache<String, ImageBitmap>(cacheSize) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            return (value.width * value.height * 2) / 1024
        }
    }

    fun keyFor(jobId: String?, url: String?): String? {
        val cleanJob = jobId?.takeIf { it.isNotBlank() }
        val cleanUrl = url?.takeIf { it.isNotBlank() }
        return when {
            cleanJob != null -> "job:$cleanJob"
            cleanUrl != null -> "url:$cleanUrl"
            else -> null
        }
    }

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }

    fun removeJob(jobId: String) {
        synchronized(cache) {
            cache.remove("job:$jobId")
        }
    }

    fun clear() {
        synchronized(cache) {
            cache.evictAll()
        }
    }
}

/**
 * Lightweight, persistent local thumbnail store.
 *
 * - Stores job-owned thumbnails in `filesDir/thumbnails/<safeJobKey>.webp` (~320x180 max, ~8-20 KB)
 *   so they survive process restarts, Android cache purges, and expired CDN links.
 * - Stores pre-enqueue Share/Preview thumbnails in `cacheDir/thumb_previews/<sha256>.webp`
 *   capped cleanly and promoted into job storage once enqueued.
 * - Falls back to local media embedded cover art / scaled video frame via [MediaMetadataRetriever]
 *   whenever no remote URL was available or the CDN link expired.
 */
internal object ThumbnailStore {
    private const val JOB_THUMBS_DIR = "thumbnails"
    private const val PREVIEW_THUMBS_DIR = "thumb_previews"
    private const val MAX_WIDTH = 320
    private const val MAX_HEIGHT = 180
    private const val WEBP_QUALITY = 75
    private const val MAX_REMOTE_IMAGE_BYTES = 5 * 1024 * 1024
    private const val MAX_PREVIEW_FILES = 50
    private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "lrc", "ttml")

    private val jobLocks = ConcurrentHashMap<String, Mutex>()

    private fun jobMutex(jobId: String): Mutex = jobLocks.getOrPut(jobId) { Mutex() }

    private fun safeKey(raw: String): String =
        if (PathGuards.isUuid(raw)) raw else sha256Hex(raw)

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun jobDirectory(context: Context): File = File(context.filesDir, JOB_THUMBS_DIR)

    fun previewDirectory(context: Context): File = File(context.cacheDir, PREVIEW_THUMBS_DIR)

    fun jobThumbnailFile(context: Context, jobId: String): File? {
        if (jobId.isBlank()) return null
        val dir = jobDirectory(context)
        val candidate = File(dir, "${safeKey(jobId)}.webp")
        return candidate.takeIf { PathGuards.isInsideDirectory(dir, it) }
    }

    fun previewThumbnailFile(context: Context, url: String): File? {
        if (url.isBlank()) return null
        val dir = previewDirectory(context)
        val candidate = File(dir, "${sha256Hex(url)}.webp")
        return candidate.takeIf { PathGuards.isInsideDirectory(dir, it) }
    }

    fun hasJobThumbnail(context: Context, jobId: String): Boolean {
        val file = jobThumbnailFile(context, jobId) ?: return false
        return runCatching { file.isFile && file.length() > 0L }.getOrDefault(false)
    }

    fun deleteForJob(context: Context, jobId: String) {
        ThumbnailCache.removeJob(jobId)
        val file = jobThumbnailFile(context, jobId) ?: return
        runCatching { if (file.exists()) file.delete() }
        jobLocks.remove(jobId)
    }

    fun deleteForJobs(context: Context, jobIds: Collection<String>) {
        jobIds.forEach { deleteForJob(context, it) }
    }

    fun cacheRemoteForJobAsync(
        context: Context,
        scope: CoroutineScope,
        jobId: String,
        url: String?,
    ) {
        val cleanUrl = url?.trim()?.takeIf { isHttpUrl(it) } ?: return
        scope.launch(Dispatchers.IO) {
            resolveOrFetch(
                context = context,
                url = cleanUrl,
                jobId = jobId,
                outputUris = emptyList(),
            )
        }
    }

    /**
     * Ensures a compact local WebP thumbnail is cached from staging outputs or published URIs
     * whenever remote thumbnail fetching did not already populate one.
     */
    suspend fun ensureCachedFromLocalMedia(
        context: Context,
        jobId: String,
        stagingFiles: List<File> = emptyList(),
        outputUris: List<String> = emptyList(),
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        if (hasJobThumbnail(context, jobId)) {
            return@withContext loadFromJobFile(context, jobId)
        }
        jobMutex(jobId).withLock {
            if (hasJobThumbnail(context, jobId)) {
                return@withLock loadFromJobFile(context, jobId)
            }
            val bitmap = extractFromStagingFiles(stagingFiles)
                ?: extractFromOutputUris(context, outputUris)
                ?: return@withLock null
            persistAndDecodeLightweight(context, bitmap, jobId = jobId, url = null)
        }
    }

    suspend fun resolveOrFetch(
        context: Context,
        url: String?,
        jobId: String?,
        outputUris: List<String>,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        val memKey = ThumbnailCache.keyFor(jobId, url)
        if (memKey != null) {
            ThumbnailCache.get(memKey)?.let { return@withContext it }
        }
        if (!url.isNullOrBlank()) {
            ThumbnailCache.get("url:$url")?.let { cached ->
                if (!jobId.isNullOrBlank()) {
                    ThumbnailCache.put("job:$jobId", cached)
                }
                return@withContext cached
            }
        }

        // Stage 1: Job-owned persistent disk file (`filesDir/thumbnails/<jobId>.webp`)
        if (!jobId.isNullOrBlank()) {
            loadFromJobFile(context, jobId)?.let { loaded ->
                ThumbnailCache.put("job:$jobId", loaded)
                if (!url.isNullOrBlank()) ThumbnailCache.put("url:$url", loaded)
                return@withContext loaded
            }
        }

        // Stage 2: URL preview disk file (`cacheDir/thumb_previews/<sha256>.webp`), promoted into job storage
        if (!url.isNullOrBlank()) {
            val previewFile = previewThumbnailFile(context, url)
            if (previewFile != null && previewFile.isFile && previewFile.length() > 0L) {
                if (!jobId.isNullOrBlank()) {
                    promotePreviewFileToJob(context, previewFile, jobId)
                }
                decodeFileForUi(previewFile)?.let { loaded ->
                    if (!jobId.isNullOrBlank()) ThumbnailCache.put("job:$jobId", loaded)
                    ThumbnailCache.put("url:$url", loaded)
                    return@withContext loaded
                }
            }
        }

        val lock = if (!jobId.isNullOrBlank()) jobMutex(jobId) else null
        val result = if (lock != null) {
            lock.withLock {
                resolveUncached(context, url, jobId, outputUris)
            }
        } else {
            resolveUncached(context, url, null, outputUris)
        }

        if (result != null) {
            if (!jobId.isNullOrBlank()) ThumbnailCache.put("job:$jobId", result)
            if (!url.isNullOrBlank()) ThumbnailCache.put("url:$url", result)
        }
        result
    }

    private fun resolveUncached(
        context: Context,
        url: String?,
        jobId: String?,
        outputUris: List<String>,
    ): ImageBitmap? {
        if (!jobId.isNullOrBlank()) {
            loadFromJobFile(context, jobId)?.let { return it }
        }
        val cleanUrl = url?.trim()?.takeIf { isHttpUrl(it) }
        val fetchedBitmap = if (cleanUrl != null) downloadRemoteBitmap(cleanUrl) else null
        val resolvedBitmap = fetchedBitmap ?: if (outputUris.isNotEmpty()) {
            extractFromOutputUris(context, outputUris)
        } else {
            null
        }
        return resolvedBitmap?.let { bmp ->
            persistAndDecodeLightweight(context, bmp, jobId = jobId, url = cleanUrl)
        }
    }

    private fun loadFromJobFile(context: Context, jobId: String): ImageBitmap? {
        val file = jobThumbnailFile(context, jobId) ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        return decodeFileForUi(file)
    }

    private fun promotePreviewFileToJob(context: Context, previewFile: File, jobId: String) {
        val target = jobThumbnailFile(context, jobId) ?: return
        if (target.isFile && target.length() > 0L) return
        runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp")
            previewFile.copyTo(temp, overwrite = true)
            if (!temp.renameTo(target)) {
                temp.delete()
            }
        }
    }

    private fun downloadRemoteBitmap(url: String): Bitmap? = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", DownloadRequestFactory.DESKTOP_USER_AGENT)
            setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        }
        try {
            if (connection.responseCode !in 200..299) return@runCatching null
            val bytes = readBoundedBytes(connection, MAX_REMOTE_IMAGE_BYTES) ?: return@runCatching null
            decodeDownsampledBitmap(bytes)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun readBoundedBytes(connection: HttpURLConnection, maxBytes: Int): ByteArray? {
        val declaredLength = connection.contentLengthLong
        if (declaredLength > maxBytes) return null
        val buffer = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val chunk = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                buffer.write(chunk, 0, read)
            }
        }
        return buffer.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun extractFromStagingFiles(files: List<File>): Bitmap? {
        for (file in files) {
            if (!file.isFile || file.length() <= 0L) continue
            if (file.extension.lowercase() in SUBTITLE_EXTENSIONS) continue
            val retriever = MediaMetadataRetriever()
            val bitmap = runCatching {
                retriever.setDataSource(file.absolutePath)
                extractFromRetriever(retriever)
            }.getOrNull()
            runCatching { retriever.release() }
            if (bitmap != null) return bitmap
        }
        return null
    }

    private fun extractFromOutputUris(context: Context, outputUris: List<String>): Bitmap? {
        for (uriText in outputUris) {
            val uri = runCatching { Uri.parse(uriText) }.getOrNull() ?: continue
            val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
            if (ext in SUBTITLE_EXTENSIONS) continue
            val retriever = MediaMetadataRetriever()
            val bitmap = runCatching {
                retriever.setDataSource(context, uri)
                extractFromRetriever(retriever)
            }.getOrNull()
            runCatching { retriever.release() }
            if (bitmap != null) return bitmap
        }
        return null
    }

    private fun extractFromRetriever(retriever: MediaMetadataRetriever): Bitmap? {
        retriever.embeddedPicture?.let { embedded ->
            decodeDownsampledBitmap(embedded)?.let { return it }
        }
        val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" ||
            (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0) > 0
        if (!hasVideo) return null

        val frameTimeUs = 1_000_000L
        val rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MAX_WIDTH, MAX_HEIGHT)
                ?: retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MAX_WIDTH, MAX_HEIGHT)
        } else {
            retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
        return rawFrame?.let(::scaleDownToMaxBounds)
    }

    private fun decodeDownsampledBitmap(bytes: ByteArray): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        var inSample = 1
        val halfHeight = boundsOpts.outHeight / 2
        val halfWidth = boundsOpts.outWidth / 2
        while ((halfHeight / inSample) >= MAX_HEIGHT && (halfWidth / inSample) >= MAX_WIDTH) {
            inSample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = inSample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        return scaleDownToMaxBounds(decoded)
    }

    private fun scaleDownToMaxBounds(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= MAX_WIDTH && height <= MAX_HEIGHT) return bitmap
        val ratio = minOf(MAX_WIDTH.toFloat() / width.toFloat(), MAX_HEIGHT.toFloat() / height.toFloat())
        val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
        val targetHeight = (height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        if (scaled !== bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    private fun persistAndDecodeLightweight(
        context: Context,
        bitmap: Bitmap,
        jobId: String?,
        url: String?,
    ): ImageBitmap {
        val targetFile = when {
            !jobId.isNullOrBlank() -> jobThumbnailFile(context, jobId)
            !url.isNullOrBlank() -> previewThumbnailFile(context, url)
            else -> null
        }
        if (targetFile != null) {
            writeWebpAtomically(targetFile, bitmap)
            if (!jobId.isNullOrBlank() && !url.isNullOrBlank()) {
                previewThumbnailFile(context, url)?.let { preview ->
                    if (!preview.exists()) writeWebpAtomically(preview, bitmap)
                }
            }
            if (jobId.isNullOrBlank()) {
                prunePreviewCache(context)
            }
        }
        return bitmap.asImageBitmap()
    }

    private fun writeWebpAtomically(target: File, bitmap: Bitmap) {
        runCatching {
            val parent = target.parentFile ?: return
            parent.mkdirs()
            val temp = File(parent, "${target.name}.tmp")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(temp).use { out ->
                bitmap.compress(format, WEBP_QUALITY, out)
            }
            if (temp.length() > 0L) {
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.delete()
                }
            } else {
                temp.delete()
            }
        }
    }

    private fun prunePreviewCache(context: Context) {
        runCatching {
            val dir = previewDirectory(context)
            val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            if (files.size <= MAX_PREVIEW_FILES) return
            files.sortedBy { it.lastModified() }
                .take(files.size - MAX_PREVIEW_FILES)
                .forEach { it.delete() }
        }
    }

    private fun decodeFileForUi(file: File): ImageBitmap? = runCatching {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
    }.getOrNull()

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}

@Composable
fun AsyncThumbnail(
    url: String?,
    modifier: Modifier = Modifier,
    placeholderIconRes: Int = R.drawable.ic_download,
    jobId: String? = null,
    outputUris: List<String> = emptyList(),
) {
    val context = LocalContext.current
    val memoryKey = ThumbnailCache.keyFor(jobId, url)
    var bitmap by remember(jobId, url) {
        mutableStateOf(
            (memoryKey?.let { ThumbnailCache.get(it) })
                ?: url?.let { ThumbnailCache.get("url:$it") },
        )
    }

    LaunchedEffect(jobId, url, outputUris) {
        if (bitmap == null && (!url.isNullOrBlank() || !jobId.isNullOrBlank() || outputUris.isNotEmpty())) {
            val loaded = ThumbnailStore.resolveOrFetch(
                context = context,
                url = url,
                jobId = jobId,
                outputUris = outputUris,
            )
            if (loaded != null) {
                bitmap = loaded
            }
        }
    }

    Box(
        modifier = modifier.background(VrkaTokens.SurfaceInset),
        contentAlignment = Alignment.Center,
    ) {
        val currentBitmap = bitmap
        if (currentBitmap != null) {
            Image(
                bitmap = currentBitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                painter = painterResource(placeholderIconRes),
                contentDescription = null,
                tint = VrkaTokens.TextTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
