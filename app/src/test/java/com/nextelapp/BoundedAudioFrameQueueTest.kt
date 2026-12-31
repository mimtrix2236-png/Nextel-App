package com.nextelapp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

class BoundedAudioFrameQueueTest {
    @Test
    fun dropsOldestFrameWhenCapacityIsReached() {
        val queue = BoundedAudioFrameQueue(capacity = 2, frameBytes = 2)
        queue.offer(byteArrayOf(1, 1))
        queue.offer(byteArrayOf(2, 2))
        queue.offer(byteArrayOf(3, 3))

        assertEquals(2, queue.size())
        assertEquals(1L, queue.droppedFrames())
        assertArrayEquals(byteArrayOf(2, 2), requireNotNull(queue.take()))
        assertArrayEquals(byteArrayOf(3, 3), requireNotNull(queue.take()))
    }

    @Test
    fun queuedFramesAreCopiedFromCallerBuffer() {
        val queue = BoundedAudioFrameQueue(capacity = 1, frameBytes = 2)
        val source = byteArrayOf(4, 5)
        queue.offer(source)
        source[0] = 9

        assertArrayEquals(byteArrayOf(4, 5), requireNotNull(queue.take()))
    }

    @Test
    fun closedQueueRejectsNewFrames() {
        val queue = BoundedAudioFrameQueue(capacity = 1, frameBytes = 2)
        queue.close()

        assertTrue(queue.isClosed())
        assertFalse(queue.offer(byteArrayOf(1, 2)))
        assertEquals(0, queue.size())
        assertNull(queue.take())
    }

    @Test
    fun closeReleasesAWriterWaitingForAudio() {
        val queue = BoundedAudioFrameQueue(capacity = 1, frameBytes = 2)
        val result = AtomicReference<ByteArray?>()
        val writer = Thread { result.set(queue.take()) }

        writer.start()
        queue.close()
        writer.join(1000)

        assertFalse("El escritor quedó bloqueado después de close()", writer.isAlive)
        assertNull(result.get())
    }

    @Test
    fun closeCannotLeaveAFrameEnqueuedByAConcurrentOffer() {
        repeat(100) {
            val queue = BoundedAudioFrameQueue(capacity = 1, frameBytes = 2)
            val start = CountDownLatch(1)
            val offerer = Thread {
                start.await()
                queue.offer(byteArrayOf(7, 8))
            }
            val closer = Thread {
                start.await()
                queue.close()
            }

            offerer.start()
            closer.start()
            start.countDown()
            offerer.join(1000)
            closer.join(1000)

            assertFalse("offer() no terminó", offerer.isAlive)
            assertFalse("close() no terminó", closer.isAlive)
            assertTrue(queue.isClosed())
            assertEquals("La cola no debe retener audio después del cierre", 0, queue.size())
            assertFalse(queue.offer(byteArrayOf(9, 10)))
            assertNull(queue.take())
        }
    }

    @Test
    fun closeDiscardsFramesThatWereQueuedBeforeShutdown() {
        val queue = BoundedAudioFrameQueue(capacity = 2, frameBytes = 2)
        queue.offer(byteArrayOf(1, 2))
        queue.offer(byteArrayOf(3, 4))

        queue.close()

        assertTrue(queue.isClosed())
        assertEquals(0, queue.size())
        assertNull(queue.take())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFramesWithUnexpectedSize() {
        BoundedAudioFrameQueue(capacity = 2, frameBytes = 2).offer(byteArrayOf(1))
    }
}
