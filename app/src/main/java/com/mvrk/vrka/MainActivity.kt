package com.mvrk.vrka

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import com.mvrk.vrka.player.PlaybackService
import kotlinx.coroutines.flow.MutableStateFlow

data class SharePickerRequest(
    val url: String,
    val titleHint: String? = null,
    val token: Long = System.currentTimeMillis(),
)

internal object MainActivityIntentPolicy {
    data class IntentDecision(
        val restoreReadyUpdate: Boolean,
        val openQueue: Boolean,
        val fallbackJobId: String?,
    )

    fun evaluate(
        intent: Intent?,
        hasAnyJobs: Boolean,
        hasRestorableUpdate: Boolean,
        canShowFallback: (String) -> Boolean,
    ): IntentDecision {
        if (intent == null) {
            return IntentDecision(restoreReadyUpdate = false, openQueue = false, fallbackJobId = null)
        }
        val rawFallbackJobId = intent.getStringExtra(MainActivity.EXTRA_FALLBACK_JOB_ID)
        val validFallbackJobId = rawFallbackJobId?.takeIf {
            PathGuards.isUuid(it) && canShowFallback(it)
        }
        val requestedUpdate = intent.action == MainActivity.ACTION_OPEN_APP_UPDATE ||
            intent.getBooleanExtra(MainActivity.EXTRA_OPEN_APP_UPDATE, false)
        val restoreReadyUpdate = requestedUpdate && hasRestorableUpdate
        val openQueue = (intent.getBooleanExtra(MainActivity.EXTRA_OPEN_QUEUE, false) && hasAnyJobs) ||
            validFallbackJobId != null

        intent.removeExtra(MainActivity.EXTRA_OPEN_APP_UPDATE)
        intent.removeExtra(MainActivity.EXTRA_OPEN_QUEUE)
        intent.removeExtra(MainActivity.EXTRA_FALLBACK_JOB_ID)
        if (intent.action == MainActivity.ACTION_OPEN_APP_UPDATE) {
            intent.action = null
        }

        return IntentDecision(
            restoreReadyUpdate = restoreReadyUpdate,
            openQueue = openQueue,
            fallbackJobId = validFallbackJobId,
        )
    }
}

class MainActivity : ComponentActivity() {
    private val openQueueRequests = MutableStateFlow(0L)
    private val sharedUrls = MutableStateFlow<String?>(null)
    private val sharePickerRequests = MutableStateFlow<SharePickerRequest?>(null)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.applyLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        enableEdgeToEdge()
        val pipSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        setContent {
            VrkaRoot(
                manager = vrkaApplication.downloads,
                openQueueRequests = openQueueRequests,
                sharedUrl = sharedUrls,
                sharePickerRequest = sharePickerRequests,
                pipSupported = pipSupported,
                onRequestPip = { tryEnterPipMode() },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        vrkaApplication.playbackHost.onEnterForeground()
    }

    override fun onStop() {
        if (!isChangingConfigurations && !isInPictureInPictureMode) {
            vrkaApplication.playbackHost.onLeaveToBackground()
        }
        super.onStop()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (vrkaApplication.playbackHost.autoEnterPipEligible()) {
            tryEnterPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val host = vrkaApplication.playbackHost
        if (isInPictureInPictureMode) {
            host.onPipStarted()
        } else {
            host.onPipStopped(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
    }

    private fun tryEnterPipMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        val vs = vrkaApplication.playbackHost.player.status.value.videoSize
        val aspect = if (vs != null && vs.width > 0 && vs.height > 0) {
            val ratio = vs.width.toFloat() / vs.height.toFloat()
            val clamped = ratio.coerceIn(0.45f, 2.3f)
            Rational((clamped * 1000).toInt(), 1000)
        } else {
            Rational(16, 9)
        }
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(aspect)
                    .build(),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == PlaybackService.ACTION_OPEN_PLAYER ||
            intent?.getBooleanExtra(PlaybackService.EXTRA_OPEN_PLAYER, false) == true
        ) {
            vrkaApplication.playbackHost.openNowPlaying()
            intent.removeExtra(PlaybackService.EXTRA_OPEN_PLAYER)
            if (intent.action == PlaybackService.ACTION_OPEN_PLAYER) {
                intent.action = null
            }
        }
        val downloads = vrkaApplication.downloads
        val decision = MainActivityIntentPolicy.evaluate(
            intent = intent,
            hasAnyJobs = downloads.jobs.value.isNotEmpty(),
            hasRestorableUpdate = downloads.appUpdateManager.hasRestorableUpdate(),
            canShowFallback = downloads::openFallbackViewIfActive,
        )
        if (decision.restoreReadyUpdate) {
            downloads.appUpdateManager.restoreReadyUpdateFlow()
        }
        if (decision.fallbackJobId != null) {
            downloads.showFallbackView(decision.fallbackJobId)
        }
        if (decision.openQueue) {
            openQueueRequests.value = System.currentTimeMillis()
        }

        if (intent == null) return
        val isShare = intent.action == Intent.ACTION_SEND
        val rawText = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> intent.getStringExtra(EXTRA_URL)
        }

        val extracted = UrlExtractor.extractUrl(rawText)
        if (!extracted.isNullOrBlank()) {
            if (isShare) {
                val hint = UrlExtractor.extractTitleHint(rawText)
                sharePickerRequests.value = SharePickerRequest(url = extracted, titleHint = hint)
            } else {
                sharedUrls.value = extracted
            }
            intent.removeExtra(EXTRA_URL)
            intent.removeExtra(Intent.EXTRA_TEXT)
        }
    }

    companion object {
        const val EXTRA_OPEN_QUEUE = "com.mvrk.vrka.OPEN_QUEUE"
        const val EXTRA_URL = "com.mvrk.vrka.URL"
        const val EXTRA_FALLBACK_JOB_ID = "com.mvrk.vrka.FALLBACK_JOB_ID"
        const val ACTION_OPEN_APP_UPDATE = "com.mvrk.vrka.action.OPEN_APP_UPDATE"
        const val EXTRA_OPEN_APP_UPDATE = "com.mvrk.vrka.OPEN_APP_UPDATE"
    }
}

object UrlExtractor {
    fun extractUrl(text: String?): String? = ShareLinkValidator.extract(text)

    fun extractTitleHint(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val url = extractUrl(text) ?: return null
        val withoutUrl = text.replace(url, "").trim()
        val firstLine = withoutUrl.lineSequence()
            .map { it.trim().trim('"', '\'', ':', '-', '—') }
            .firstOrNull { it.isNotBlank() }
        return firstLine?.takeIf { it.length in 3..180 }
    }
}
