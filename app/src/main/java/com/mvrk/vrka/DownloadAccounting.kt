package com.mvrk.vrka

import java.io.File

internal data class MediaOutputProbe(
    val exists: Boolean,
    val bytes: Long,
    val extension: String? = null,
)

internal data class HistoryStorageSummary(
    val totalBytes: Long = 0L,
    val availableMediaCount: Int = 0,
    val missingMediaCount: Int = 0,
    val totalMediaJobsCount: Int = 0,
)

/**
 * Final-output accounting shared by the transfer manager and its regression tests.
 * Subtitles and other sidecars are never counted as media size.
 */
internal object DownloadAccounting {
    val MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "ts",
        "mp3", "m4a", "mka", "aac", "opus", "flac", "wav", "ogg",
    )

    val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa")

    fun isMediaExtension(extension: String): Boolean =
        extension.lowercase() in MEDIA_EXTENSIONS

    fun isSubtitleExtension(extension: String): Boolean =
        extension.lowercase() in SUBTITLE_EXTENSIONS

    fun sortOutputsPrimaryFirst(files: List<File>): List<File> =
        files.sortedWith(compareBy({ !isMediaExtension(it.extension) }, { it.name }))

    fun mediaOutputBytes(files: List<File>): Long? = files
        .filter { isMediaExtension(it.extension) }
        .sumOf { file -> runCatching { file.length() }.getOrDefault(0L) }
        .takeIf { it > 0L }

    /**
     * Computes live on-device storage used and available media count across finished History jobs.
     * Deleted/missing files are excluded from both total bytes and available media count.
     */
    fun computeHistoryStorageSummary(
        doneJobs: List<DownloadJob>,
        probeUri: (String) -> MediaOutputProbe,
    ): HistoryStorageSummary {
        val seenUris = LinkedHashSet<String>()
        var totalBytes = 0L
        var availableMedia = 0
        var missingMedia = 0
        var totalMediaJobs = 0

        for (job in doneJobs) {
            if (job.state != JobState.DONE) continue
            val candidateUris = job.outputUris
                .map { it.trim() }
                .filter { it.isNotBlank() && seenUris.add(it) }
            if (candidateUris.isEmpty()) continue

            val mediaEntries = candidateUris
                .map { uri -> uri to probeUri(uri) }
                .filter { (_, probe) -> probe.extension == null || !isSubtitleExtension(probe.extension) }
            if (mediaEntries.isEmpty()) continue
            totalMediaJobs++

            val singleMediaFallbackBytes = if (mediaEntries.size == 1) {
                job.actualFinalFileBytes?.takeIf { it > 0L } ?: 0L
            } else {
                0L
            }
            for ((_, probe) in mediaEntries) {
                if (probe.exists) {
                    availableMedia++
                    val effectiveBytes = if (probe.bytes > 0L) probe.bytes else singleMediaFallbackBytes
                    if (effectiveBytes > 0L) {
                        totalBytes += effectiveBytes
                    }
                } else {
                    missingMedia++
                }
            }
        }
        return HistoryStorageSummary(
            totalBytes = totalBytes,
            availableMediaCount = availableMedia,
            missingMediaCount = missingMedia,
            totalMediaJobsCount = totalMediaJobs,
        )
    }

    /**
     * Returns finished History job ids whose downloaded media files are all missing from storage.
     * Jobs that still have at least one existing media output (or no recorded outputs) are kept.
     */
    fun findDeletedHistoryJobIds(
        doneJobs: List<DownloadJob>,
        probeUri: (String) -> MediaOutputProbe,
    ): List<String> {
        val probeCache = HashMap<String, MediaOutputProbe>()
        val cachedProbe: (String) -> MediaOutputProbe = { uri ->
            probeCache.getOrPut(uri) { probeUri(uri) }
        }
        val deletedIds = ArrayList<String>()
        for (job in doneJobs) {
            if (job.state != JobState.DONE) continue
            val uris = job.outputUris
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .toList()
            if (uris.isEmpty()) continue

            val probed = uris.map { cachedProbe(it) }
            val mediaProbes = probed.filter { it.extension == null || !isSubtitleExtension(it.extension) }
            val targets = if (mediaProbes.isNotEmpty()) mediaProbes else probed
            if (targets.all { !it.exists }) {
                deletedIds += job.id
            }
        }
        return deletedIds
    }
}
