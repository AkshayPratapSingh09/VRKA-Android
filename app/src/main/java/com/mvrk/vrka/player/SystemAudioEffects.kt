package com.mvrk.vrka.player

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

internal class SystemAudioEffects(
    private val context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) {
    private var openSession = 0

    fun start() {
        val useSystemEffects = player.config.map { !it.inAppAudioFx }.distinctUntilChanged()
        scope.launch {
            combine(useSystemEffects, player.audioSessionId) { on, session ->
                if (on) session else 0
            }.distinctUntilChanged().collect { session ->
                if (openSession != 0) {
                    broadcast(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, openSession)
                }
                openSession = session
                if (session != 0) {
                    broadcast(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, session)
                }
            }
        }
    }

    private fun broadcast(action: String, session: Int) {
        context.sendBroadcast(
            Intent(action)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC),
        )
    }
}
