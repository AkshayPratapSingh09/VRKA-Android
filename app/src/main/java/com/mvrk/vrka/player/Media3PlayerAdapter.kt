@file:androidx.annotation.OptIn(UnstableApi::class)

package com.mvrk.vrka.player

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.media3.common.Player as Media3Player

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

internal class Media3PlayerAdapter(
    private val player: Player,
    private val describe: (PlayableItem) -> MediaMetadata,
    extraInvalidations: Flow<*> = emptyFlow<Unit>(),
    private val errorMessage: (PlayerError) -> String? = { null },
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        var prevPositionMs = 0L
        var prevAtMs = SystemClock.elapsedRealtime()
        var prevDurationMs = Long.MIN_VALUE
        scope.launch {
            merge(
                player.status,
                player.queue,
                player.config,
                player.rateLocked,
                player.orderLock,
                player.queueLocked,
                player.progress.mapNotNull { p ->
                    val now = SystemClock.elapsedRealtime()
                    val status = player.status.value
                    val expectedAdvance =
                        if (status.state.isPlaying()) ((now - prevAtMs) * engineSpeed).toLong() else 0L
                    val jumped = abs((p.positionMs - prevPositionMs) - expectedAdvance) > POSITION_JUMP_MS
                    val durationChanged = meaningfulDurationChange(p.durationMs, prevDurationMs)
                    prevPositionMs = p.positionMs
                    prevAtMs = now
                    prevDurationMs = p.durationMs
                    if (jumped || durationChanged) Unit else null
                },
                extraInvalidations.onEach { builtFor = null },
            ).collect { invalidateState() }
        }
    }

    override fun getState(): State {
        val status = player.status.value
        val queue = player.queue.value
        val items = queue.items
        val prepared = status.state as? PlaybackState.Prepared
        val error = (status.state as? PlaybackState.Error)?.error
        val orderLock = player.orderLock.value

        val initializing = (status.state as? PlaybackState.Uninitialized)?.isInitializing == true
        val playbackState = when {
            items.isEmpty() || error != null -> Media3Player.STATE_IDLE
            prepared == null ->
                if (initializing || status.playWhenReady) Media3Player.STATE_BUFFERING else Media3Player.STATE_IDLE
            prepared.ended -> Media3Player.STATE_ENDED
            prepared.buffering -> Media3Player.STATE_BUFFERING
            else -> Media3Player.STATE_READY
        }

        val builder = State.Builder()
            .setAvailableCommands(availableCommands())
            .setPlaybackState(playbackState)
            .setPlayWhenReady(status.playWhenReady, Media3Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setIsLoading(playbackState == Media3Player.STATE_BUFFERING)
            .setRepeatMode(
                when (orderLock ?: queue.loopMode) {
                    LoopMode.None -> Media3Player.REPEAT_MODE_OFF
                    LoopMode.One -> Media3Player.REPEAT_MODE_ONE
                    LoopMode.All -> Media3Player.REPEAT_MODE_ALL
                },
            )
            .setShuffleModeEnabled(queue.shuffle && orderLock == null)
            .setVolume(player.volume.coerceIn(0f, 1f))
            .setPlaybackParameters(
                if (engineSpeed == 1f) PlaybackParameters.DEFAULT else PlaybackParameters(engineSpeed),
            )
            .setSeekBackIncrementMs(SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(SEEK_INCREMENT_MS)

        if (error != null) {
            builder.setPlayerError(
                PlaybackException(
                    errorMessage(error) ?: listOfNotNull(error.code, error.message).joinToString(": "),
                    error.cause,
                    PlaybackException.ERROR_CODE_UNSPECIFIED,
                ),
            )
        }

        if (items.isNotEmpty()) {
            val currentIndex = queue.currentIndex.coerceIn(0, items.lastIndex)
            builder.setPlaylist(playlist(items, currentIndex, player.progress.value.durationMs))
            builder.setCurrentMediaItemIndex(currentIndex - windowStart(items.size, currentIndex))
            builder.setContentPositionMs { player.progress.value.positionMs }
            builder.setContentBufferedPositionMs { player.progress.value.bufferedPositionMs }
            builder.setTotalBufferedDurationMs {
                (player.progress.value.bufferedPositionMs - player.progress.value.positionMs).coerceAtLeast(0L)
            }
        }
        return builder.build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = done {
        if (playWhenReady) player.play() else player.pause()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> = done {
        if (player.queueLocked.value) return@done
        val size = player.queue.value.items.size
        val from = toAbsolute(fromIndex).coerceIn(0, size)
        val to = toAbsolute(toIndex).coerceIn(from, size)
        if (to > from) {
            runCatching { player.remove(from, to) }
        }
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> = done {
        if (player.queueLocked.value) return@done
        val size = player.queue.value.items.size
        val from = toAbsolute(fromIndex).coerceIn(0, size)
        val to = toAbsolute(toIndex).coerceIn(from, size)
        val target = toAbsolute(newIndex).coerceIn(0, size - (to - from))
        if (to > from) {
            runCatching { player.move(from, to, target) }
        }
    }

    private fun toAbsolute(windowIndex: Int): Int {
        if (windowIndex == C.INDEX_UNSET) return C.INDEX_UNSET
        val queue = player.queue.value
        return windowIndex + windowStart(queue.items.size, queue.currentIndex.coerceAtLeast(0))
    }

    override fun handlePrepare(): ListenableFuture<*> = done { player.play() }

    override fun handleStop(): ListenableFuture<*> = done { player.stop() }

    override fun handleRelease(): ListenableFuture<*> = done { scope.cancel() }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> = done {
        when (seekCommand) {
            Media3Player.COMMAND_SEEK_TO_NEXT, Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> player.skipNext()
            Media3Player.COMMAND_SEEK_TO_PREVIOUS, Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> player.skipPrev()
            Media3Player.COMMAND_SEEK_TO_MEDIA_ITEM -> {
                val absolute = toAbsolute(mediaItemIndex)
                if (absolute != C.INDEX_UNSET && absolute != player.queue.value.currentIndex) {
                    player.playAt(absolute)
                } else if (positionMs != C.TIME_UNSET) {
                    player.seekTo(positionMs)
                }
            }
            Media3Player.COMMAND_SEEK_BACK -> player.rewind()
            Media3Player.COMMAND_SEEK_FORWARD -> player.fastForward()
            else -> player.seekTo(if (positionMs == C.TIME_UNSET) 0L else positionMs)
        }
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> = done {
        if (player.orderLock.value == null) player.setShuffle(shuffleModeEnabled)
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> = done {
        if (player.orderLock.value != null) return@done
        player.setLoopMode(
            when (repeatMode) {
                Media3Player.REPEAT_MODE_ONE -> LoopMode.One
                Media3Player.REPEAT_MODE_ALL -> LoopMode.All
                else -> LoopMode.None
            },
        )
    }

    override fun handleSetVolume(volume: Float): ListenableFuture<*> = done {
        player.volume = volume.coerceIn(0f, 1f)
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> = done {
        if (!player.rateLocked.value) player.speed = playbackParameters.speed
    }

    private val engineSpeed: Float
        get() = if (player.rateLocked.value) 1f else player.speed

    private fun availableCommands(): Media3Player.Commands {
        val rateLocked = player.rateLocked.value
        val orderLocked = player.orderLock.value != null
        val queueLocked = player.queueLocked.value
        if (!rateLocked && !orderLocked && !queueLocked) return COMMANDS
        return COMMANDS.buildUpon().apply {
            if (rateLocked) remove(Media3Player.COMMAND_SET_SPEED_AND_PITCH)
            if (orderLocked) removeAll(Media3Player.COMMAND_SET_SHUFFLE_MODE, Media3Player.COMMAND_SET_REPEAT_MODE)
            if (queueLocked) remove(Media3Player.COMMAND_CHANGE_MEDIA_ITEMS)
        }.build()
    }

    private var builtFor: List<PlayableItem>? = null
    private var builtIndex = -1
    private var builtDurationMs = Long.MIN_VALUE
    private var builtPlaylist: List<MediaItemData> = emptyList()

    private fun playlist(items: List<PlayableItem>, currentIndex: Int, durationMs: Long): List<MediaItemData> {
        if (items !== builtFor || currentIndex != builtIndex || meaningfulDurationChange(durationMs, builtDurationMs)) {
            builtFor = items
            builtIndex = currentIndex
            builtDurationMs = durationMs
            val start = windowStart(items.size, currentIndex)
            val end = (start + QUEUE_WINDOW_MAX).coerceAtMost(items.size)
            builtPlaylist = (start until end).map { i ->
                val item = items[i]
                val key = item.mediaKey
                val itemDurationMs = when {
                    i == currentIndex && durationMs > 0 -> durationMs
                    else -> item.durationMs?.takeIf { it > 0 }
                }
                MediaItemData.Builder("$i:$key")
                    .setMediaItem(
                        MediaItem.Builder().setMediaId(key).setMediaMetadata(describe(item)).build(),
                    )
                    .setDurationUs(itemDurationMs?.let { it * 1000 } ?: C.TIME_UNSET)
                    .setIsSeekable(true)
                    .build()
            }
        }
        return builtPlaylist
    }

    private inline fun done(block: () -> Unit): ListenableFuture<*> {
        block()
        return Futures.immediateVoidFuture()
    }

    private companion object {
        const val SEEK_INCREMENT_MS = 10_000L
        const val QUEUE_WINDOW_MAX = 51

        fun windowStart(size: Int, currentIndex: Int): Int {
            if (size <= QUEUE_WINDOW_MAX) return 0
            return (currentIndex - QUEUE_WINDOW_MAX / 2).coerceIn(0, size - QUEUE_WINDOW_MAX)
        }

        const val POSITION_JUMP_MS = 2_000L
        const val DURATION_EPSILON_MS = 1_000L

        fun meaningfulDurationChange(durationMs: Long, prevMs: Long): Boolean =
            (durationMs > 0) != (prevMs > 0) || (durationMs > 0 && abs(durationMs - prevMs) > DURATION_EPSILON_MS)

        val SEEK_COMMANDS = intArrayOf(
            Media3Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Media3Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Media3Player.COMMAND_SEEK_TO_PREVIOUS,
            Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Media3Player.COMMAND_SEEK_TO_NEXT,
            Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Media3Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Media3Player.COMMAND_SEEK_BACK,
            Media3Player.COMMAND_SEEK_FORWARD,
        )

        val COMMANDS: Media3Player.Commands = Media3Player.Commands.Builder()
            .addAll(*SEEK_COMMANDS)
            .addAll(
                Media3Player.COMMAND_PLAY_PAUSE,
                Media3Player.COMMAND_PREPARE,
                Media3Player.COMMAND_STOP,
                Media3Player.COMMAND_CHANGE_MEDIA_ITEMS,
                Media3Player.COMMAND_SET_SPEED_AND_PITCH,
                Media3Player.COMMAND_SET_SHUFFLE_MODE,
                Media3Player.COMMAND_SET_REPEAT_MODE,
                Media3Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Media3Player.COMMAND_GET_TIMELINE,
                Media3Player.COMMAND_GET_METADATA,
                Media3Player.COMMAND_GET_VOLUME,
                Media3Player.COMMAND_SET_VOLUME,
                Media3Player.COMMAND_RELEASE,
            )
            .build()
    }
}
