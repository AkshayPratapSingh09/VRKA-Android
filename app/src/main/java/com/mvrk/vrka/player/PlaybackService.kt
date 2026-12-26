package com.mvrk.vrka.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.mvrk.vrka.MainActivity
import com.mvrk.vrka.R
import com.mvrk.vrka.ThumbnailStore
import com.mvrk.vrka.vrkaApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var player: Player? = null
    private var session: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var foreground = false
    private var foregroundRefused = false
    private var dismissed = false
    private var notificationPostedAt = 0L
    private var notificationJob: Job? = null
    private var art: Pair<String, Bitmap?>? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var headsetClickCount = 0
    private var headsetClickJob: Job? = null

    private val mediaButtonIntents = HashMap<Int, PendingIntent>()

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val playbackHost = applicationContext.vrkaApplication.playbackHost
        val vrkaPlayer = playbackHost.player.also { this.player = it }

        val adapter = Media3PlayerAdapter(
            player = vrkaPlayer,
            describe = { item -> item.toMediaMetadata() },
        )

        sessionOwner?.takeIf { it !== this }?.releaseSession()
        sessionOwner = this

        val artworkLoader = CacheBitmapLoader(ThumbnailStoreBitmapLoader(vrkaPlayer, sessionArtworkLimit()))

        session = MediaSession.Builder(this, adapter)
            .setId("vrka-playback-${++sessionCount}")
            .setSessionActivity(sessionActivityIntent)
            .setBitmapLoader(artworkLoader)
            .setCallback(SessionCallback())
            .build()

        serviceScope.launch {
            combine(vrkaPlayer.status, vrkaPlayer.queue, vrkaPlayer.orderLock) { status, queue, orderLock ->
                ButtonState(queue.shuffle, queue.loopMode, isPlaying(status, queue), orderLock != null)
            }.distinctUntilChanged().collect { btn ->
                session?.setMediaButtonPreferences(customButtons(btn))
            }
        }
        serviceScope.launch {
            combine(vrkaPlayer.status, vrkaPlayer.queue) { status, queue ->
                isPlaying(status, queue) to queue.currentItem
            }.distinctUntilChanged().collect {
                updateNotification()
            }
        }
        holdWakeLockWhilePlaying(vrkaPlayer)
    }

    private data class ButtonState(
        val shuffle: Boolean,
        val loop: LoopMode,
        val playing: Boolean,
        val orderLocked: Boolean,
    )

    private fun customButtons(state: ButtonState): ImmutableList<CommandButton> {
        val (shuffle, loop, playing, orderLocked) = state
        val closeButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_close)
            .setDisplayName(getString(R.string.notification_close))
            .setSessionCommand(COMMAND_CLOSE)
            .build()
        if (orderLocked) return if (playing) ImmutableList.of() else ImmutableList.of(closeButton)
        val shuffleButton = CommandButton.Builder(
            if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF,
        )
            .setDisplayName(getString(R.string.player_shuffle))
            .setSessionCommand(COMMAND_SHUFFLE)
            .build()
        if (!playing) return ImmutableList.of(shuffleButton, closeButton)
        val repeatButton = CommandButton.Builder(
            when (loop) {
                LoopMode.None -> CommandButton.ICON_REPEAT_OFF
                LoopMode.All -> CommandButton.ICON_REPEAT_ALL
                LoopMode.One -> CommandButton.ICON_REPEAT_ONE
            },
        )
            .setDisplayName(
                getString(
                    when (loop) {
                        LoopMode.None -> R.string.player_repeat_off
                        LoopMode.All -> R.string.player_repeat_all
                        LoopMode.One -> R.string.player_repeat_one
                    },
                ),
            )
            .setSessionCommand(COMMAND_REPEAT)
            .build()
        return ImmutableList.of(shuffleButton, repeatButton)
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        if (startInForegroundRequired) {
            if (!foreground) foreground = promote(buildNotification())
        } else if (foreground && player?.queue?.value?.currentItem == null) {
            updateNotification()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISS) {
            super.onStartCommand(intent, flags, startId)
            dismiss()
            return START_NOT_STICKY
        }
        val result = super.onStartCommand(intent, flags, startId)
        if (!foreground) {
            foreground = promote(buildNotification())
        }
        return result
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlaying = player?.let { isPlaying(it.status.value, it.queue.value) } == true
        if (currentPlaying) return
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        runCatching { serviceScope.cancel() }
        releaseWakeLock()
        releaseSession()
        if (sessionOwner === this) sessionOwner = null
        art = null
        super.onDestroy()
    }

    private fun releaseSession() {
        session?.let { mediaSession ->
            val adapter = mediaSession.player
            runCatching { mediaSession.release() }
            runCatching { adapter.release() }
        }
        session = null
    }

    private fun dismiss() {
        dismissed = true
        notificationJob?.cancel()
        player?.stop()
        player?.clearQueue()
        stopForegroundSafely()
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID)
        foreground = false
        stopSelf()
    }

    private fun updateNotification() {
        val vrkaPlayer = this.player ?: return
        if (vrkaPlayer.queue.value.currentItem == null) {
            removeNotification()
            return
        }
        if (!foreground) {
            notificationJob?.cancel()
            postNotification()
            return
        }
        if (notificationJob?.isActive == true) return
        notificationJob = serviceScope.launch {
            val wait = (notificationPostedAt + NOTIFICATION_MIN_INTERVAL_MS - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            if (wait > 0L) delay(wait)
            postNotification()
        }
    }

    private fun removeNotification() {
        notificationJob?.cancel()
        stopForegroundSafely()
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID)
        foreground = false
    }

    private fun postNotification() {
        val vrkaPlayer = this.player ?: return
        if (vrkaPlayer.queue.value.currentItem == null) {
            removeNotification()
            return
        }
        if (isPlaying(vrkaPlayer.status.value, vrkaPlayer.queue.value)) {
            dismissed = false
        } else if (dismissed) {
            return
        }
        val notification = buildNotification()
        if (foreground) {
            notifySafely(notification)
            notificationPostedAt = SystemClock.uptimeMillis()
        } else {
            foreground = promote(notification)
        }
    }

    private fun promote(notification: Notification): Boolean {
        notificationPostedAt = SystemClock.uptimeMillis()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundRefused = false
            true
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                e !is android.app.ForegroundServiceStartNotAllowedException
            ) {
                throw e
            }
            foregroundRefused = true
            notifySafely(notification)
            false
        }
    }

    private fun notifySafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
    }

    private fun stopForegroundSafely() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: NullPointerException) {
        }
    }

    private fun buildNotification(): Notification {
        val item = player?.queue?.value?.currentItem
        val playing = player?.let { isPlaying(it.status.value, it.queue.value) } == true
        val local = item as? PlayableItem.LocalMedia
        val contentText = local?.artist?.takeIf { it.isNotBlank() } ?: local?.album ?: item?.displaySubtitle
        val subText = local?.album?.takeIf { local.artist != null && it.isNotBlank() }
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (playing) R.drawable.ic_play_arrow else R.drawable.ic_pause)
            .setContentTitle(item?.displayTitle ?: getString(R.string.app_name))
            .setContentText(contentText)
            .setSubText(subText)
            .setContentIntent(sessionActivityIntent)
            .setDeleteIntent(dismissIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(
                R.drawable.ic_skip_previous,
                getString(if (rtl) R.string.notification_next else R.string.notification_previous),
                mediaButtonIntent(if (rtl) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS),
            )
            .addAction(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                getString(if (playing) R.string.notification_pause else R.string.notification_play),
                mediaButtonIntent(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
            )
            .addAction(
                R.drawable.ic_skip_next,
                getString(if (rtl) R.string.notification_previous else R.string.notification_next),
                mediaButtonIntent(if (rtl) KeyEvent.KEYCODE_MEDIA_PREVIOUS else KeyEvent.KEYCODE_MEDIA_NEXT),
            )
            .addAction(R.drawable.ic_close, getString(R.string.notification_close), dismissIntent)

        session?.let { s ->
            builder.setStyle(
                MediaStyleNotificationHelper.MediaStyle(s)
                    .setShowActionsInCompactView(0, 1, 2)
                    .setShowCancelButton(true)
                    .setCancelButtonIntent(dismissIntent),
            )
        }

        val artKey = item?.mediaKey
        if (artKey != null) {
            val cached = art
            if (cached?.first == artKey) {
                cached.second?.let(builder::setLargeIcon)
            } else if (item is PlayableItem.LocalMedia) {
                loadNotificationArtwork(artKey, item)
            }
        }
        return builder.build()
    }

    private fun loadNotificationArtwork(key: String, item: PlayableItem.LocalMedia) {
        art = key to null
        serviceScope.launch(Dispatchers.IO) {
            val maxPx = sessionArtworkLimit().coerceAtMost(ARTWORK_MAX_PX)
            val bmp = ThumbnailStore.resolveOrFetch(
                context = applicationContext,
                url = item.thumbnailUrl,
                jobId = item.jobId,
                outputUris = item.outputUris,
            )?.asAndroidBitmap()?.let { raw ->
                val bounded = if (raw.width <= maxPx && raw.height <= maxPx) {
                    raw
                } else {
                    val ratio = maxPx.toFloat() / maxOf(raw.width, raw.height)
                    Bitmap.createScaledBitmap(
                        raw,
                        maxOf(1, (raw.width * ratio).toInt()),
                        maxOf(1, (raw.height * ratio).toInt()),
                        true,
                    )
                }
                bounded.copy(bounded.config ?: Bitmap.Config.ARGB_8888, false)
            }
            if (bmp != null) {
                launch(Dispatchers.Main.immediate) {
                    if (art?.first == key || player?.queue?.value?.currentItem?.mediaKey == key) {
                        art = key to bmp
                        updateNotification()
                    }
                }
            }
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun sessionArtworkLimit(): Int {
        val aospId = resources.getIdentifier("config_mediaMetadataBitmapMaxSize", "dimen", "android")
        val aospLimit = if (aospId != 0) resources.getDimensionPixelSize(aospId) else Int.MAX_VALUE
        val romId = resources.getIdentifier("config_maxBitmapSizePx", "integer", "android")
        val romLimit = if (romId != 0) resources.getInteger(romId) else Int.MAX_VALUE
        return minOf(aospLimit, romLimit, MediaSession.getBitmapDimensionLimit(this))
    }

    private val sessionActivityIntent: PendingIntent by lazy {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_PLAYER
            putExtra(EXTRA_OPEN_PLAYER, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private val dismissIntent: PendingIntent by lazy {
        PendingIntent.getService(
            this,
            DISMISS_REQUEST_CODE,
            Intent(this, PlaybackService::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun mediaButtonIntent(keyCode: Int): PendingIntent = mediaButtonIntents.getOrPut(keyCode) {
        PendingIntent.getService(
            this,
            keyCode,
            Intent(Intent.ACTION_MEDIA_BUTTON)
                .setClass(this, PlaybackService::class.java)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode)),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.playback_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    private fun holdWakeLockWhilePlaying(player: Player) {
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VRKA:playback")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        serviceScope.launch {
            combine(player.status, player.queue) { status, queue ->
                isPlaying(status, queue) && status.state !is PlaybackState.Error && !status.state.isEnded()
            }.distinctUntilChanged().collect { playing ->
                if (playing) {
                    @Suppress("WakelockTimeout")
                    runCatching { wake.acquire() }
                } else {
                    delay(LOCK_RELEASE_GRACE_MS)
                    releaseWakeLock()
                }
            }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { runCatching { if (it.isHeld) it.release() } }
    }

    private fun onHeadsetButtonClick() {
        headsetClickJob?.cancel()
        headsetClickCount++
        if (headsetClickCount > 2) {
            resolveHeadsetClicks()
        } else {
            headsetClickJob = serviceScope.launch {
                delay(HEADSET_CLICK_WINDOW_MS)
                resolveHeadsetClicks()
            }
        }
    }

    private fun resolveHeadsetClicks() {
        val clicks = headsetClickCount
        headsetClickCount = 0
        headsetClickJob = null
        val vrkaPlayer = player ?: return
        when {
            clicks == 1 -> vrkaPlayer.togglePlay()
            clicks == 2 -> vrkaPlayer.skipNext()
            clicks > 2 -> vrkaPlayer.skipPrev()
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    .add(COMMAND_SHUFFLE)
                    .add(COMMAND_REPEAT)
                    .add(COMMAND_CLOSE)
                    .build(),
            )
            .build()

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val vrkaPlayer = this@PlaybackService.player
                ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_SESSION_DISCONNECTED))
            val queue = vrkaPlayer.queue.value
            val orderCommand = customCommand.customAction == COMMAND_SHUFFLE.customAction ||
                customCommand.customAction == COMMAND_REPEAT.customAction
            if (orderCommand && vrkaPlayer.orderLock.value != null) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
            }
            when (customCommand.customAction) {
                COMMAND_SHUFFLE.customAction -> vrkaPlayer.setShuffle(!queue.shuffle)
                COMMAND_REPEAT.customAction -> vrkaPlayer.setLoopMode(
                    when (queue.loopMode) {
                        LoopMode.None -> LoopMode.All
                        LoopMode.All -> LoopMode.One
                        LoopMode.One -> LoopMode.None
                    },
                )
                COMMAND_CLOSE.customAction -> dismiss()
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val keyEvent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            if (keyEvent != null &&
                (keyEvent.keyCode == KeyEvent.KEYCODE_HEADSETHOOK ||
                    keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            ) {
                if (keyEvent.action == KeyEvent.ACTION_DOWN) onHeadsetButtonClick()
                return true
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }
    }

    private inner class ThumbnailStoreBitmapLoader(
        private val vrkaPlayer: Player,
        sessionLimitPx: Int,
    ) : BitmapLoader {
        private val maxPx = minOf(ARTWORK_MAX_PX, sessionLimitPx)

        override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
            val future = SettableFuture.create<Bitmap>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val decoded = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
                        ?: throw IllegalArgumentException("Unable to decode artwork bytes")
                    future.set(fitWithin(decoded))
                } catch (c: CancellationException) {
                    future.cancel(false)
                } catch (t: Throwable) {
                    future.setException(t)
                }
            }
            return future
        }

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            val future = SettableFuture.create<Bitmap>()
            serviceScope.launch(Dispatchers.IO) {
                try {
                    val key = uri.toString()
                    val item = vrkaPlayer.queue.value.items
                        .filterIsInstance<PlayableItem.LocalMedia>()
                        .firstOrNull {
                            it.thumbnailUrl == key || it.jobId == key || it.uri == key ||
                                artworkUriFor(it)?.toString() == key
                        }
                    val bmp = ThumbnailStore.resolveOrFetch(
                        context = applicationContext,
                        url = item?.thumbnailUrl ?: key.takeIf { it.startsWith("http") },
                        jobId = item?.jobId,
                        outputUris = item?.outputUris ?: listOf(key),
                    )?.asAndroidBitmap()?.let(::fitWithin)
                        ?: throw IllegalStateException("Artwork unavailable for $uri")
                    future.set(bmp)
                } catch (c: CancellationException) {
                    future.cancel(false)
                } catch (t: Throwable) {
                    future.setException(t)
                }
            }
            return future
        }

        private fun fitWithin(bmp: Bitmap): Bitmap {
            if (bmp.width <= maxPx && bmp.height <= maxPx) return bmp
            val ratio = maxPx.toFloat() / maxOf(bmp.width, bmp.height)
            return Bitmap.createScaledBitmap(
                bmp,
                maxOf(1, (bmp.width * ratio).toInt()),
                maxOf(1, (bmp.height * ratio).toInt()),
                true,
            )
        }
    }

    private fun PlayableItem.toMediaMetadata(): MediaMetadata {
        val builder = MediaMetadata.Builder()
            .setTitle(displayTitle)
            .setArtist(displaySubtitle)
        artworkUriFor(this)?.let { builder.setArtworkUri(it) }
        return builder.build()
    }

    private fun artworkUriFor(item: PlayableItem): Uri? = when (item) {
        is PlayableItem.LocalMedia -> {
            item.thumbnailUrl?.takeIf { it.isNotBlank() }?.let(Uri::parse)
                ?: item.jobId?.takeIf { it.isNotBlank() }?.let { Uri.parse("vrka-thumb://$it") }
                ?: Uri.parse(item.uri)
        }
    }

    companion object {
        const val ACTION_DISMISS = "com.mvrk.vrka.player.DISMISS"
        const val ACTION_OPEN_PLAYER = "com.mvrk.vrka.action.OPEN_PLAYER"
        const val EXTRA_OPEN_PLAYER = "com.mvrk.vrka.OPEN_PLAYER"

        private const val CHANNEL_ID = "vrka_media_playback"
        private const val NOTIFICATION_ID = 3042
        private const val DISMISS_REQUEST_CODE = 3043
        private const val ARTWORK_MAX_PX = 512
        private const val LOCK_RELEASE_GRACE_MS = 60_000L
        private const val HEADSET_CLICK_WINDOW_MS = 300L
        private const val NOTIFICATION_MIN_INTERVAL_MS = 800L

        private val COMMAND_SHUFFLE = SessionCommand("com.mvrk.vrka.player.SHUFFLE", Bundle.EMPTY)
        private val COMMAND_REPEAT = SessionCommand("com.mvrk.vrka.player.REPEAT", Bundle.EMPTY)
        private val COMMAND_CLOSE = SessionCommand("com.mvrk.vrka.player.CLOSE", Bundle.EMPTY)

        private var sessionCount = 0
        private var sessionOwner: PlaybackService? = null
    }
}
