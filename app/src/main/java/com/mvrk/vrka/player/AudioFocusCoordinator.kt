package com.mvrk.vrka.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

internal class AudioFocusCoordinator(
    private val context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false
    private var inFocusStack = false
    private var resumeOnGain = false
    private var ducked = false
    private var noisyRegistered = false

    private fun playing(): Boolean = isPlaying(player.status.value, player.queue.value)

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasFocus = false
                inFocusStack = false
                resumeOnGain = false
                restoreDuck()
                if (playing()) player.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasFocus = false
                if (playing()) {
                    resumeOnGain = true
                    player.pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> duck()
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasFocus = true
                restoreDuck()
                if (resumeOnGain) {
                    resumeOnGain = false
                    player.play()
                }
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && playing()) {
                player.pause()
            }
        }
    }

    fun start() {
        scope.launch {
            combine(player.status, player.queue) { status, queue ->
                isPlaying(status, queue)
            }.distinctUntilChanged().collect { activelyPlaying ->
                if (activelyPlaying) registerNoisy() else unregisterNoisy()
            }
        }
        scope.launch {
            combine(player.status, player.queue) { status, queue ->
                when {
                    queue.currentItem == null -> false
                    isPlaying(status, queue) -> true
                    else -> null
                }
            }.distinctUntilChanged().collect { want ->
                when (want) {
                    true -> requestFocus()
                    false -> {
                        restoreDuck()
                        abandonFocus()
                    }
                    null -> Unit
                }
            }
        }
    }

    private fun requestFocus() {
        if (hasFocus) return
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setOnAudioFocusChangeListener(focusListener)
                .setWillPauseWhenDucked(false)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (hasFocus) {
            inFocusStack = true
            resumeOnGain = false
            restoreDuck()
        }
    }

    private fun abandonFocus() {
        if (!inFocusStack) return
        if (Build.VERSION.SDK_INT >= 26) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
        hasFocus = false
        inFocusStack = false
        resumeOnGain = false
    }

    private fun duck() {
        if (ducked) return
        ducked = true
        player.setDucked(true)
    }

    private fun restoreDuck() {
        if (!ducked) return
        ducked = false
        player.setDucked(false)
    }

    private fun registerNoisy() {
        if (noisyRegistered) return
        ContextCompat.registerReceiver(
            context,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        noisyRegistered = true
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        runCatching { context.unregisterReceiver(noisyReceiver) }
        noisyRegistered = false
    }
}
