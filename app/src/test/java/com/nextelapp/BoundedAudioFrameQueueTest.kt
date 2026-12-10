package com.nextelapp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedAudioFrameQueueTest {
    @Test
    fun dropsOldestFrameWhenCapacityIsReached() {
        val queue = BoundedAudioFrameQueue(capacity = 2, frameBytes = 2)
        queue.offer(byteArrayOf(1, 1))
        queue.offer(byteArrayOf(2, 2))
        queue.offer(byteArrayOf(3, 3))

        assertEquals(2, queue.size())
        assertEquals(1L, queue.droppedFrames())
        assertArrayEquals(byteArrayOf(2, 2), queue.take())
        assertArrayEquals(byteArrayOf(3, 3), queue.take())
    }

    @Test
    fun queuedFramesAreCopiedFromCallerBuffer() {
        val queue = BoundedAudioFrameQueue(capacity = 1, frameBytes = 2)
        val source = byteArrayOf(4, 5)
        queue.offer(source)
        source[0] = 9

        assertArrayEquals(byteArrayOf(4, 5), queue.take())
    }

    @Test
    fun closedQueueRejectsNewFrames() {
        val queue = BoundedAudioFrameQueue(capacity = 1, frameBytes = 2)
        queue.close()

        assertTrue(queue.isClosed())
        assertFalse(queue.offer(byteArrayOf(1, 2)))
        assertEquals(0, queue.size())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFramesWithUnexpectedSize() {
        BoundedAudioFrameQueue(capacity = 2, frameBytes = 2).offer(byteArrayOf(1))
    }
}
