package com.nextelapp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.Collections

class PcmPlaybackDispatcherTest {
    @Test
    fun offerDoesNotWaitForBlockingPlayback() {
        val enteredPlayback = CountDownLatch(1)
        val releasePlayback = CountDownLatch(1)
        val dispatcher = PcmPlaybackDispatcher(capacity = 2, frameBytes = 2) {
            enteredPlayback.countDown()
            releasePlayback.await(2, TimeUnit.SECONDS)
        }
        try {
            assertTrue(dispatcher.offer(byteArrayOf(1, 1)))
            assertTrue(enteredPlayback.await(1, TimeUnit.SECONDS))
            val started = System.nanoTime()
            assertTrue(dispatcher.offer(byteArrayOf(2, 2)))
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("offer bloqueó esperando a la reproducción: ${elapsedMs}ms", elapsedMs < 100)
        } finally {
            releasePlayback.countDown()
            dispatcher.close()
        }
    }

    @Test
    fun queueRemainsBoundedAndKeepsRecentFrames() {
        val enteredPlayback = CountDownLatch(1)
        val releasePlayback = CountDownLatch(1)
        val dispatcher = PcmPlaybackDispatcher(capacity = 2, frameBytes = 2) {
            enteredPlayback.countDown()
            releasePlayback.await(2, TimeUnit.SECONDS)
        }
        try {
            dispatcher.offer(byteArrayOf(1, 1))
            assertTrue(enteredPlayback.await(1, TimeUnit.SECONDS))
            dispatcher.offer(byteArrayOf(2, 2))
            dispatcher.offer(byteArrayOf(3, 3))
            dispatcher.offer(byteArrayOf(4, 4))
            assertEquals(2, dispatcher.queuedFrames())
            assertEquals(1L, dispatcher.droppedFrames())
        } finally {
            releasePlayback.countDown()
            dispatcher.close()
        }
    }

    @Test
    fun clearDiscardsQueuedFramesAndCloseRejectsNewFrames() {
        val dispatcher = PcmPlaybackDispatcher(capacity = 2, frameBytes = 2) { }
        dispatcher.offer(byteArrayOf(1, 2))
        dispatcher.clear()
        assertEquals(0, dispatcher.queuedFrames())
        dispatcher.close()
        assertFalse(dispatcher.offer(byteArrayOf(3, 4)))
    }

    @Test
    fun clearAllowsOnlyFramesFromTheNewGenerationAfterAnActiveWrite() {
        val firstWriteEntered = CountDownLatch(1)
        val releaseFirstWrite = CountDownLatch(1)
        val secondWriteEntered = CountDownLatch(1)
        val written = Collections.synchronizedList(mutableListOf<ByteArray>())
        val dispatcher = PcmPlaybackDispatcher(capacity = 3, frameBytes = 2) { frame ->
            written.add(frame.copyOf())
            if (frame[0] == 1.toByte()) {
                firstWriteEntered.countDown()
                releaseFirstWrite.await(2, TimeUnit.SECONDS)
            } else {
                secondWriteEntered.countDown()
            }
        }
        try {
            assertTrue(dispatcher.offer(byteArrayOf(1, 1)))
            assertTrue(firstWriteEntered.await(1, TimeUnit.SECONDS))
            assertTrue(dispatcher.offer(byteArrayOf(2, 2)))
            dispatcher.clear()
            assertTrue(dispatcher.offer(byteArrayOf(3, 3)))
            releaseFirstWrite.countDown()
            assertTrue(secondWriteEntered.await(1, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            while (written.size < 2 && System.nanoTime() < deadline) Thread.yield()
            assertEquals(2, written.size)
            assertEquals(1.toByte(), written[0][0])
            assertEquals(3.toByte(), written[1][0])
        } finally {
            releaseFirstWrite.countDown()
            dispatcher.close()
        }
    }

    @Test
    fun countsPlaybackWriteFailuresWithoutStoppingTheWorker() {
        val failedWrite = CountDownLatch(1)
        val successfulWrite = CountDownLatch(1)
        val dispatcher = PcmPlaybackDispatcher(capacity = 2, frameBytes = 2) { frame ->
            if (frame[0] == 1.toByte()) {
                failedWrite.countDown()
                throw IllegalStateException("fallo simulado de salida")
            }
            successfulWrite.countDown()
        }
        try {
            assertTrue(dispatcher.offer(byteArrayOf(1, 1)))
            assertTrue(failedWrite.await(1, TimeUnit.SECONDS))
            assertTrue(dispatcher.offer(byteArrayOf(2, 2)))
            assertTrue(successfulWrite.await(1, TimeUnit.SECONDS))
            assertEquals(1L, dispatcher.failedWrites())
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun offerCopiesFrameSoCallerMutationCannotChangeQueuedAudio() {
        val firstWriteEntered = CountDownLatch(1)
        val releaseFirstWrite = CountDownLatch(1)
        val secondWriteEntered = CountDownLatch(1)
        val written = Collections.synchronizedList(mutableListOf<ByteArray>())
        val dispatcher = PcmPlaybackDispatcher(capacity = 2, frameBytes = 2) { frame ->
            written.add(frame.copyOf())
            if (frame[0] == 1.toByte()) {
                firstWriteEntered.countDown()
                releaseFirstWrite.await(2, TimeUnit.SECONDS)
            } else {
                secondWriteEntered.countDown()
            }
        }
        try {
            assertTrue(dispatcher.offer(byteArrayOf(1, 1)))
            assertTrue(firstWriteEntered.await(1, TimeUnit.SECONDS))
            val callerBuffer = byteArrayOf(7, 8)
            assertTrue(dispatcher.offer(callerBuffer))
            callerBuffer[0] = 99
            callerBuffer[1] = 99
            releaseFirstWrite.countDown()
            assertTrue(secondWriteEntered.await(1, TimeUnit.SECONDS))
            assertEquals(2, written.size)
            assertArrayEquals(byteArrayOf(7, 8), written[1])
        } finally {
            releaseFirstWrite.countDown()
            dispatcher.close()
        }
    }


    @Test
    fun closeInterruptsAnActivePlaybackWorker() {
        val playbackEntered = CountDownLatch(1)
        val playbackInterrupted = CountDownLatch(1)
        val dispatcher = PcmPlaybackDispatcher(capacity = 1, frameBytes = 2) {
            playbackEntered.countDown()
            try {
                CountDownLatch(1).await()
            } catch (error: InterruptedException) {
                playbackInterrupted.countDown()
                throw error
            }
        }
        assertTrue(dispatcher.offer(byteArrayOf(1, 1)))
        assertTrue(playbackEntered.await(1, TimeUnit.SECONDS))
        dispatcher.close()
        assertTrue(
            "close() no interrumpió el trabajador de reproducción",
            playbackInterrupted.await(1, TimeUnit.SECONDS)
        )
        assertFalse(dispatcher.offer(byteArrayOf(2, 2)))
    }

}
