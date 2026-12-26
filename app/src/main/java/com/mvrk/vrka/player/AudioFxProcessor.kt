@file:androidx.annotation.OptIn(UnstableApi::class)

package com.mvrk.vrka.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Pure-Kotlin port of YMusicV4's AudioFx DSP pipeline (`mse/native/audio_fx.c` & `AudioFxProcessor.kt`),
 * licensed under GNU GPLv3. Runs directly inside Media3's AudioProcessorChain without native JNI libraries:
 * - 10-band ISO peaking EQ (31 Hz .. 16 kHz)
 * - 150 Hz low-shelf Bass Boost
 * - ITU-R BS.1770 K-weighted loudness compensation + Preamp
 * - Mid/Side stereo Virtualizer (0.5x .. 2.0x)
 * - Peak limiter (-0.18 dBFS) + 2048-pt FFT spectrum & PCM waveform buffer
 */

internal val EQ_FREQUENCIES_HZ = floatArrayOf(
    31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f,
)

private const val AFX_BANDS = 10
private const val AFX_BASS_HZ = 150f
private const val AFX_LIMIT = 32112f
private const val AFX_LIMIT_RELEASE_S = 0.08f
private const val AFX_LIMIT_ABSORB_DB = 6f
private const val AFX_MAKEUP_DB = 3f
private const val AFX_GRID = 48
private const val AFX_FFT = 2048
private const val AFX_VIS_CAP = 65536
private const val AFX_LEVELS = 40
private const val AFX_WAVE_MAX = 512

private class Biquad(
    var b0: Float = 1f,
    var b1: Float = 0f,
    var b2: Float = 0f,
    var a1: Float = 0f,
    var a2: Float = 0f,
) {
    private val z1 = FloatArray(2)
    private val z2 = FloatArray(2)

    fun clear() {
        z1[0] = 0f
        z1[1] = 0f
        z2[0] = 0f
        z2[1] = 0f
    }

    fun designPeak(fs: Float, f0: Float, db: Float, q: Float = 1.4f) {
        if (fs < 1f || f0 >= fs * 0.48f || abs(db) < 0.05f) {
            b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
            return
        }
        val a = 10f.pow(db / 40f)
        val w0 = (2.0 * PI * f0 / fs).toFloat()
        val c = cos(w0)
        val s = sin(w0)
        val alpha = s / (2f * q)
        val rawB0 = 1f + alpha * a
        val rawB1 = -2f * c
        val rawB2 = 1f - alpha * a
        val rawA0 = 1f + alpha / a
        val rawA1 = -2f * c
        val rawA2 = 1f - alpha / a
        b0 = rawB0 / rawA0
        b1 = rawB1 / rawA0
        b2 = rawB2 / rawA0
        a1 = rawA1 / rawA0
        a2 = rawA2 / rawA0
    }

    fun designLowShelf(fs: Float, f0: Float, db: Float) {
        if (fs < 1f || abs(db) < 0.05f) {
            b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
            return
        }
        val a = 10f.pow(db / 40f)
        val w0 = (2.0 * PI * f0 / fs).toFloat()
        val c = cos(w0)
        val s = sin(w0)
        val alpha = s / 2f * sqrt(2f)
        val sq = 2f * sqrt(a) * alpha
        val rawB0 = a * ((a + 1f) - (a - 1f) * c + sq)
        val rawB1 = 2f * a * ((a - 1f) - (a + 1f) * c)
        val rawB2 = a * ((a + 1f) - (a - 1f) * c - sq)
        val rawA0 = (a + 1f) + (a - 1f) * c + sq
        val rawA1 = -2f * ((a - 1f) + (a + 1f) * c)
        val rawA2 = (a + 1f) + (a - 1f) * c - sq
        b0 = rawB0 / rawA0
        b1 = rawB1 / rawA0
        b2 = rawB2 / rawA0
        a1 = rawA1 / rawA0
        a2 = rawA2 / rawA0
    }

    fun gainDb(w: Float): Float {
        val c1 = cos(w)
        val s1 = sin(w)
        val c2 = cos(2f * w)
        val s2 = sin(2f * w)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = -(b1 * s1 + b2 * s2)
        val dr = 1f + a1 * c1 + a2 * c2
        val di = -(a1 * s1 + a2 * s2)
        return 10f * log10(((nr * nr + ni * ni) / (dr * dr + di * di)) + 1e-20f)
    }

    fun tick(ch: Int, x: Float): Float {
        val y = b0 * x + z1[ch]
        z1[ch] = b1 * x - a1 * y + z2[ch]
        z2[ch] = b2 * x - a2 * y
        return y
    }
}

private val K_SHELF = Biquad(1.53512486f, -2.69169619f, 1.19839281f, -1.69065929f, 0.73248077f)
private val K_RLB = Biquad(1f, -2f, 1f, -1.99004745f, 0.99007225f)

internal class VrkaAudioFxProcessor : BaseAudioProcessor() {
    private val lock = Any()

    private var sampleRate = 48_000
    private val bands = FloatArray(AFX_BANDS)
    private var bassDb = 0f
    private var preampDb = 0f
    private var width = 1f
    private var fxEnabled = true

    private val peakFilters = Array(AFX_BANDS) { Biquad() }
    private val bassFilter = Biquad()
    private var preGain = 1f
    private var limiterGain = 1f
    private var limiterRelease = 0.001f
    private var colorActive = false

    private val visRing = FloatArray(AFX_VIS_CAP)
    private var visWrite = 0
    private var visCount = 0
    private val visHold = FloatArray(AFX_LEVELS)
    private val hannWindow = FloatArray(AFX_FFT) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (AFX_FFT - 1)))).toFloat()
    }
    private val fftRe = FloatArray(AFX_FFT)
    private val fftIm = FloatArray(AFX_FFT)

    init {
        synchronized(lock) {
            rebuildLocked()
        }
    }

    fun applyFx(
        bandsDb: List<Float>,
        bassBoostDb: Float,
        virtualizer: Float,
        preampDb: Float,
        inAppAudioFx: Boolean,
    ) {
        synchronized(lock) {
            for (i in 0 until AFX_BANDS) {
                bands[i] = bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            }
            this.bassDb = bassBoostDb.coerceIn(-12f, 12f)
            this.width = virtualizer.coerceIn(0.5f, 2f)
            this.preampDb = preampDb.coerceIn(-12f, 12f)
            this.fxEnabled = inAppAudioFx
            rebuildLocked()
        }
    }

    private fun rebuildLocked() {
        val fs = (if (sampleRate > 0) sampleRate else 48_000).toFloat()
        var active = false
        for (i in 0 until AFX_BANDS) {
            val db = if (fxEnabled) bands[i] else 0f
            peakFilters[i].designPeak(fs, EQ_FREQUENCIES_HZ[i], db, 1.4f)
            if (abs(db) >= 0.05f) active = true
        }
        val effectiveBass = if (fxEnabled) bassDb else 0f
        bassFilter.designLowShelf(fs, AFX_BASS_HZ, effectiveBass)
        if (abs(effectiveBass) >= 0.05f) active = true

        val (loudnessDb, maxBoostDb) = chainGainDbLocked(fs)
        val autoPreDb = min(-loudnessDb, AFX_LIMIT_ABSORB_DB - maxBoostDb).coerceIn(-12f, AFX_MAKEUP_DB)
        val effectivePreamp = if (fxEnabled) preampDb else 0f
        if (abs(effectivePreamp) >= 0.05f) active = true
        preGain = 10f.pow((autoPreDb + effectivePreamp) / 20f)
        if (fxEnabled && abs(width - 1f) >= 0.02f) active = true
        limiterRelease = 1f - exp(-1f / (AFX_LIMIT_RELEASE_S * fs))
        colorActive = active && fxEnabled
    }

    private fun chainGainDbLocked(fs: Float): Pair<Float, Float> {
        val top = min(20_000f, 0.45f * fs)
        var num = 0.0
        var den = 0.0
        var worst = 0f
        for (k in 0 until AFX_GRID) {
            val f = 20f * (top / 20f).pow(k.toFloat() / (AFX_GRID - 1))
            val w = (2.0 * PI * f / fs).toFloat()
            val wk = (2.0 * PI * f / 48_000f).toFloat()
            var g = bassFilter.gainDb(w)
            for (i in 0 until AFX_BANDS) {
                g += peakFilters[i].gainDb(w)
            }
            if (g > worst) worst = g
            val weight = 10.0.pow(((K_SHELF.gainDb(wk) + K_RLB.gainDb(wk)) / 10.0).toDouble())
            num += weight * 10.0.pow((g / 10.0).toDouble())
            den += weight
        }
        val loudness = if (den > 0.0) (10.0 * ln(num / den) / ln(10.0)).toFloat() else 0f
        return loudness to worst
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            return AudioFormat.NOT_SET
        }
        synchronized(lock) {
            if (inputAudioFormat.sampleRate > 0 && inputAudioFormat.sampleRate != sampleRate) {
                sampleRate = inputAudioFormat.sampleRate
                for (filter in peakFilters) filter.clear()
                bassFilter.clear()
                rebuildLocked()
            }
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val ch = outputAudioFormat.channelCount
        val frameBytes = 2 * ch
        if (frameBytes <= 0 || remaining % frameBytes != 0) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }
        val frames = remaining / frameBytes
        val out = replaceOutputBuffer(remaining)

        synchronized(lock) {
            val applyColor = colorActive
            val w = width
            val useWidth = applyColor && ch > 1 && abs(w - 1f) >= 0.02f
            val pre = preGain
            val release = limiterRelease

            for (i in 0 until frames) {
                val sL = inputBuffer.short
                val sR = if (ch > 1) inputBuffer.short else sL

                val outLShort: Short
                val outRShort: Short
                if (applyColor) {
                    var l = sL.toFloat() * pre
                    var r = if (ch > 1) sR.toFloat() * pre else l
                    for (b in 0 until AFX_BANDS) {
                        l = peakFilters[b].tick(0, l)
                        if (ch > 1) r = peakFilters[b].tick(1, r)
                    }
                    l = bassFilter.tick(0, l)
                    if (ch > 1) r = bassFilter.tick(1, r)

                    if (useWidth) {
                        val mid = 0.5f * (l + r)
                        val side = 0.5f * (l - r) * w
                        l = mid + side
                        r = mid - side
                    }

                    val peak = max(abs(l), if (ch > 1) abs(r) else 0f)
                    val target = if (peak > AFX_LIMIT) AFX_LIMIT / peak else 1f
                    limiterGain = if (target < limiterGain) {
                        target
                    } else {
                        limiterGain + (target - limiterGain) * release
                    }
                    outLShort = saturate16(l * limiterGain)
                    outRShort = if (ch > 1) saturate16(r * limiterGain) else outLShort
                } else {
                    outLShort = sL
                    outRShort = sR
                }

                out.putShort(outLShort)
                if (ch > 1) out.putShort(outRShort)

                visRing[visWrite] = 0.5f * (outLShort + outRShort) / 32768f
                visWrite = (visWrite + 1) and (AFX_VIS_CAP - 1)
                if (visCount < AFX_VIS_CAP) visCount++
            }
        }
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        synchronized(lock) {
            for (filter in peakFilters) filter.clear()
            bassFilter.clear()
            limiterGain = 1f
        }
    }

    override fun onReset() {
        synchronized(lock) {
            for (filter in peakFilters) filter.clear()
            bassFilter.clear()
            limiterGain = 1f
            visRing.fill(0f)
            visHold.fill(0f)
            visWrite = 0
            visCount = 0
        }
    }

    fun readLevels(out: FloatArray, delayFrames: Int = 0): Int {
        if (out.isEmpty()) return 0
        val got = min(out.size, AFX_LEVELS)
        val clampedDelay = delayFrames.coerceIn(0, AFX_VIS_CAP - AFX_FFT)

        synchronized(lock) {
            if (visCount <= 0) {
                for (i in 0 until got) {
                    visHold[i] *= 0.84f
                    out[i] = visHold[i]
                }
                return got
            }
            fftRe.fill(0f)
            fftIm.fill(0f)
            val end = visWrite - clampedDelay
            val avail = visCount - clampedDelay
            val take = min(avail, AFX_FFT).coerceAtLeast(0)
            for (i in 0 until take) {
                fftRe[AFX_FFT - take + i] = visRing[(end - take + i) and (AFX_VIS_CAP - 1)]
            }
            for (i in 0 until AFX_FFT) {
                fftRe[i] *= hannWindow[i]
            }
            fftRadix2(fftRe, fftIm, AFX_FFT)
            val nyq = AFX_FFT / 2
            var prev = 1
            for (i in 0 until got) {
                val t = (i + 1).toFloat() / got.toFloat()
                val next = (nyq.toDouble().pow(t.toDouble()) + 0.5).toInt().coerceIn(prev + 1, nyq)
                var peak = 0f
                for (k in prev until next) {
                    val m = hypot(fftRe[k], fftIm[k])
                    if (m > peak) peak = m
                }
                prev = next
                val mag = (peak * (4f / AFX_FFT) * 3.2f).coerceIn(0f, 1f)
                val alpha = if (mag > visHold[i]) 0.72f else 0.14f
                visHold[i] += (mag - visHold[i]) * alpha
                out[i] = visHold[i]
            }
        }
        return got
    }

    fun readWave(out: FloatArray, delayFrames: Int = 0): Int {
        if (out.isEmpty()) return 0
        val maxN = min(out.size, AFX_WAVE_MAX)
        val clampedDelay = delayFrames.coerceIn(0, AFX_VIS_CAP - AFX_WAVE_MAX)
        synchronized(lock) {
            val end = visWrite - clampedDelay
            val avail = visCount - clampedDelay
            val take = min(avail, maxN).coerceAtLeast(0)
            for (i in 0 until take) {
                out[i] = visRing[(end - take + i) and (AFX_VIS_CAP - 1)]
            }
            return take
        }
    }

    private fun saturate16(x: Float): Short = when {
        x > 32767f -> 32767
        x < -32768f -> -32768
        else -> x.toInt().toShort()
    }

    private fun fftRadix2(re: FloatArray, im: FloatArray, n: Int) {
        var j = 0
        for (i in 0 until n) {
            if (i < j) {
                val tr = re[i]; val ti = im[i]
                re[i] = re[j]; im[i] = im[j]
                re[j] = tr; im[j] = ti
            }
            var m = n shr 1
            while (m >= 1 && j >= m) {
                j -= m
                m = m shr 1
            }
            j += m
        }
        var m = 2
        while (m <= n) {
            val angle = -2.0 * PI / m
            val wmRe = cos(angle).toFloat()
            val wmIm = sin(angle).toFloat()
            var k = 0
            while (k < n) {
                var wRe = 1f
                var wIm = 0f
                val half = m shr 1
                for (jj in 0 until half) {
                    val u = k + jj
                    val t = u + half
                    val tr = wRe * re[t] - wIm * im[t]
                    val ti = wRe * im[t] + wIm * re[t]
                    re[t] = re[u] - tr
                    im[t] = im[u] - ti
                    re[u] += tr
                    im[u] += ti
                    val nextRe = wRe * wmRe - wIm * wmIm
                    wIm = wRe * wmIm + wIm * wmRe
                    wRe = nextRe
                }
                k += m
            }
            m = m shl 1
        }
    }
}

internal class VrkaAudioProcessorChain(
    private val fx: VrkaAudioFxProcessor,
) : AudioProcessorChain {
    private val silence = SilenceSkippingAudioProcessor()
    private val sonic = SonicAudioProcessor()
    private val processors: Array<AudioProcessor> = arrayOf(silence, sonic, fx)

    override fun getAudioProcessors(): Array<AudioProcessor> = processors

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        val speed = playbackParameters.speed.coerceIn(0.25f, 4f)
        val pitch = playbackParameters.pitch.coerceIn(0.5f, 2f)
        sonic.setSpeed(speed)
        sonic.setPitch(pitch)
        return PlaybackParameters(speed, pitch)
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
        silence.setEnabled(skipSilenceEnabled)
        return skipSilenceEnabled
    }

    override fun getMediaDuration(playoutDuration: Long): Long =
        sonic.getMediaDuration(playoutDuration)

    override fun getSkippedOutputFrameCount(): Long = silence.skippedFrames
}

internal class AudioFxTimingSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    private var frameBytes = 0
    private var sampleRate = 0
    private var bufferPtsUs = C.TIME_UNSET
    private var bufferOrigin = 0

    @Volatile private var aheadUs = 0L
    @Volatile private var aheadStampNs = 0L
    @Volatile private var speed = 1f
    @Volatile private var rate = 0

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val format = config.format
        frameBytes = if (format.pcmEncoding == Format.NO_VALUE || format.channelCount <= 0) {
            0
        } else {
            Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
        }
        sampleRate = format.sampleRate.coerceAtLeast(0)
        rate = sampleRate
        super.configure(config)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (presentationTimeUs != bufferPtsUs) {
            bufferPtsUs = presentationTimeUs
            bufferOrigin = buffer.position()
        }
        val handled = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val heardUs = getCurrentPositionUs(false)
        if (frameBytes > 0 && sampleRate > 0 && heardUs != AudioSink.CURRENT_POSITION_NOT_SET) {
            val consumedFrames = (buffer.position() - bufferOrigin) / frameBytes
            val fedUs = presentationTimeUs + consumedFrames * 1_000_000L / sampleRate
            aheadUs = (fedUs - heardUs).coerceAtLeast(0L)
            aheadStampNs = System.nanoTime()
            speed = playbackParameters.speed.coerceIn(0.25f, 4f)
        }
        return handled
    }

    override fun flush() {
        super.flush()
        bufferPtsUs = C.TIME_UNSET
        aheadUs = 0L
        aheadStampNs = 0L
    }

    fun delayFrames(): Int {
        val r = rate
        val stamp = aheadStampNs
        if (r <= 0 || stamp == 0L) return 0
        val elapsedUs = (System.nanoTime() - stamp) / 1_000L
        val leftUs = aheadUs - (elapsedUs * speed).toLong()
        return if (leftUs <= 0L) 0 else (leftUs * r / 1_000_000L).toInt()
    }
}
