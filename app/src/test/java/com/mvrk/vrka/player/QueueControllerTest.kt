package com.mvrk.vrka.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QueueControllerTest {

    private fun item(id: String) = PlayableItem.LocalMedia(
        uri = "file:///storage/$id.mp4",
        title = "Track $id",
        jobId = id,
    )

    @Test
    fun sequentialNextAndPreviousRespectLoopModes() {
        val controller = QueueController(Random(42))
        controller.setQueue(listOf(item("a"), item("b"), item("c")), playIndex = 0)

        assertEquals(0, controller.state.currentIndex)
        assertEquals(1, controller.advance())
        assertEquals(2, controller.advance())
        assertNull(controller.advance())

        controller.setLoopMode(LoopMode.All)
        assertEquals(0, controller.advance())
        assertEquals(2, controller.previous())

        controller.setLoopMode(LoopMode.One)
        assertEquals(2, controller.peekNext(userInitiated = false))
        assertEquals(0, controller.peekNext(userInitiated = true))
    }

    @Test
    fun addNextPreservesUpNextOrderAndMoveReordersSafely() {
        val controller = QueueController(Random(7))
        controller.setQueue(listOf(item("1"), item("2"), item("3"), item("4")), playIndex = 0)

        controller.addNext(listOf(item("n1"), item("n2")))
        assertEquals(2, controller.state.upNextCount)
        assertEquals(listOf("1", "n1", "n2", "2", "3", "4"), controller.state.items.map { it.jobId })

        assertEquals(1, controller.advance())
        assertEquals("n1", controller.state.currentItem?.jobId)
        assertEquals(1, controller.state.upNextCount)

        controller.move(from = 4, to = 2)
        assertEquals("3", controller.state.items[2].jobId)
        assertEquals("n1", controller.state.currentItem?.jobId)
    }

    @Test
    fun shufflePlaysAllBeforeRepeatingAndSupportsPreviousHistory() {
        val controller = QueueController(Random(1234))
        controller.setQueue(listOf(item("1"), item("2"), item("3"), item("4")), playIndex = 0)
        controller.setShuffle(true)

        val seen = mutableListOf("1")
        repeat(3) {
            val nextIdx = controller.advance()
            assertTrue("Expected next track in shuffle round", nextIdx != null)
            seen += controller.state.items[nextIdx!!].jobId!!
        }
        assertEquals(4, seen.distinct().size)
        assertNull(controller.advance())

        val backIdx = controller.previous()
        assertEquals(seen[2], controller.state.items[backIdx!!].jobId)

        controller.setLoopMode(LoopMode.All)
        assertTrue(controller.advance() != null)
    }

    @Test
    fun removeAtCurrentAdvancesOrEndsCleanly() {
        val controller = QueueController(Random(1))
        controller.setQueue(listOf(item("a"), item("b"), item("c")), playIndex = 1)

        assertTrue(controller.removeAt(1))
        assertEquals(1, controller.state.currentIndex)
        assertEquals("c", controller.state.currentItem?.jobId)

        assertFalse(controller.removeAt(0))
        assertEquals(0, controller.state.currentIndex)

        assertTrue(controller.removeAt(0))
        assertEquals(-1, controller.state.currentIndex)
        assertTrue(controller.state.items.isEmpty())
    }

    @Test
    fun enablingShuffleAtEndOfSequentialPlaybackStartsFreshShufflePool() {
        val controller = QueueController(Random(99))
        controller.setQueue(listOf(item("1"), item("2"), item("3"), item("4")), playIndex = 0)

        assertEquals(1, controller.advance())
        assertEquals(2, controller.advance())
        assertEquals(3, controller.advance())
        assertNull(controller.advance())

        // Enabling shuffle while on the final already-played track must still yield the other tracks.
        controller.setShuffle(true)
        val shuffledRemaining = mutableListOf<String>()
        repeat(3) {
            val nextIdx = controller.advance()
            assertTrue("Expected remaining shuffled track after sequential finish", nextIdx != null)
            shuffledRemaining += controller.state.items[nextIdx!!].jobId!!
        }
        assertEquals(setOf("1", "2", "3"), shuffledRemaining.toSet())
        assertNull(controller.advance())
    }

    @Test
    fun shuffleHonorsUpNextQueueAndManualSkipUnderLoopOne() {
        val controller = QueueController(Random(17))
        controller.setQueue(listOf(item("a"), item("b"), item("c"), item("d")), playIndex = 0)
        controller.setShuffle(true)
        controller.addNext(listOf(item("up1")))
        assertEquals(1, controller.state.upNextCount)

        // Up Next always takes precedence before random shuffle picks resume.
        val upNextIdx = controller.advance()
        assertEquals("up1", controller.state.items[upNextIdx!!].jobId)
        assertEquals(0, controller.state.upNextCount)

        // LoopMode.One repeats current naturally, while manual skipNext advances via shuffle.
        controller.setLoopMode(LoopMode.One)
        assertEquals(upNextIdx, controller.peekNext(userInitiated = false))
        val manualNext = controller.peekNext(userInitiated = true)
        assertTrue(manualNext != null && manualNext != upNextIdx)
    }
}
