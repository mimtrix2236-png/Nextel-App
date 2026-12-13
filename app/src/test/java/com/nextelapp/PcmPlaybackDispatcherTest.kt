package com.nextelapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
}
