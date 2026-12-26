package com.mvrk.vrka.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class VrkaAudioFxProcessorTest {

    @Test
    fun processesStereoPcmAndProducesSpectrumLevelsWithFxActiveAndBypassed() {
        val processor = VrkaAudioFxProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        val configured = processor.configure(format)
        assertEquals(format, configured)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        processor.applyFx(
            bandsDb = listOf(4f, 3f, 0f, 0f, 0f, 2f, 3f, 1f, 0f, 0f),
            bassBoostDb = 5f,
            virtualizer = 1.4f,
            preampDb = 1f,
            inAppAudioFx = true,
        )

        val frames = 2048
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val sample = (sin(2.0 * PI * 440.0 * i / 48_000.0) * 16_000.0).toInt().toShort()
            input.putShort(sample)
            input.putShort(sample)
        }
        input.flip()

        processor.queueInput(input)
        val out = processor.getOutput()
        assertEquals(frames * 4, out.remaining())

        val spectrum = FloatArray(40)
        val count = processor.readLevels(spectrum)
        assertEquals(40, count)
        assertTrue("Expected non-zero spectrum energy on 440 Hz tone", spectrum.any { it > 0.05f })

        val wave = FloatArray(128)
        assertEquals(128, processor.readWave(wave))
        assertTrue("Expected non-zero waveform samples", wave.any { kotlin.math.abs(it) > 0.01f })

        // Verify bypass leaves samples untouched when inAppAudioFx is disabled
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.applyFx(
            bandsDb = listOf(12f, 12f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            bassBoostDb = 12f,
            virtualizer = 1.8f,
            preampDb = 6f,
            inAppAudioFx = false,
        )
        val passthrough = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).apply {
            putShort(1234)
            putShort(-1234)
            putShort(5000)
            putShort(-5000)
            flip()
        }
        processor.queueInput(passthrough)
        val bypassOut = processor.getOutput()
        assertEquals(1234.toShort(), bypassOut.short)
        assertEquals((-1234).toShort(), bypassOut.short)
    }
}
