package com.nextelapp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PcmFrameAssemblerTest {
    @Test
    fun joinsSeveralPartialReadsIntoOneExactFrame() {
        val assembler = PcmFrameAssembler(6)
        val frames = mutableListOf<ByteArray>()

        assembler.append(byteArrayOf(1, 2), 2, frames::add)
        assertEquals(2, assembler.pendingBytes())
        assembler.append(byteArrayOf(3, 4, 5, 6, 7), 5, frames::add)

        assertEquals(1, frames.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), frames.single())
        assertEquals(1, assembler.pendingBytes())
    }

    @Test
    fun emitsMultipleFramesFromOneReadWithoutChangingOrder() {
        val assembler = PcmFrameAssembler(3)
        val frames = mutableListOf<ByteArray>()

        assembler.append(byteArrayOf(1, 2, 3, 4, 5, 6, 7), 7, frames::add)

        assertEquals(2, frames.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), frames[0])
        assertArrayEquals(byteArrayOf(4, 5, 6), frames[1])
        assertEquals(1, assembler.pendingBytes())
    }

    @Test
    fun resetDiscardsOnlyTheIncompleteTail() {
        val assembler = PcmFrameAssembler(4)
        val frames = mutableListOf<ByteArray>()
        assembler.append(byteArrayOf(1, 2, 3), 3, frames::add)

        assembler.reset()
        assembler.append(byteArrayOf(8, 9, 10, 11), 4, frames::add)

        assertEquals(0, assembler.pendingBytes())
        assertArrayEquals(byteArrayOf(8, 9, 10, 11), frames.single())
    }

    @Test
    fun rejectsInvalidReadLength() {
        val assembler = PcmFrameAssembler(4)
        assertThrows(IllegalArgumentException::class.java) {
            assembler.append(byteArrayOf(1, 2), 3) { }
        }
    }

    @Test
    fun preservesEveryByteAcrossIrregularMicrophoneReadBoundaries() {
        val frameBytes = PttAudioFormat.FRAME_BYTES
        val source = ByteArray(frameBytes * 7 + 123) { (it % 251).toByte() }
        val assembler = PcmFrameAssembler(frameBytes)
        val frames = mutableListOf<ByteArray>()
        val readSizes = intArrayOf(1, 7, 319, 2, 641, 13, 127, 5, 997)

        var offset = 0
        var readIndex = 0
        while (offset < source.size) {
            val count = minOf(readSizes[readIndex % readSizes.size], source.size - offset)
            assembler.append(source.copyOfRange(offset, offset + count), count, frames::add)
            offset += count
            readIndex++
        }

        assertEquals(7, frames.size)
        val rebuilt = frames.flatMap { it.toList() }.toByteArray()
        assertArrayEquals(source.copyOfRange(0, frameBytes * 7), rebuilt)
        assertEquals(123, assembler.pendingBytes())
    }

    @Test
    fun emittedFramesDoNotShareTheReusableInternalBuffer() {
        val assembler = PcmFrameAssembler(2)
        val frames = mutableListOf<ByteArray>()

        assembler.append(byteArrayOf(1, 2), 2, frames::add)
        assembler.append(byteArrayOf(3, 4), 2, frames::add)

        assertEquals(2, frames.size)
        assertArrayEquals(byteArrayOf(1, 2), frames[0])
        assertArrayEquals(byteArrayOf(3, 4), frames[1])
        assertNotSame(frames[0], frames[1])
    }

    @Test
    fun callbackFailureDoesNotLeaveAssemblerStuckAtAFullFrame() {
        val assembler = PcmFrameAssembler(2)

        assertThrows(IllegalStateException::class.java) {
            assembler.append(byteArrayOf(1, 2), 2) {
                throw IllegalStateException("falló el envío del frame")
            }
        }
        assertEquals(0, assembler.pendingBytes())

        val recoveredFrames = mutableListOf<ByteArray>()
        assembler.append(byteArrayOf(3, 4), 2, recoveredFrames::add)

        assertEquals(1, recoveredFrames.size)
        assertArrayEquals(byteArrayOf(3, 4), recoveredFrames.single())
        assertEquals(0, assembler.pendingBytes())
    }
}
