package com.nextelapp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Test

class PttPacketProtocolTest {
    @Test
    fun roundTripsConsecutivePacketsWithoutLosingBoundaries() {
        val audioPayload = ByteArray(PttAudioFormat.FRAME_BYTES) { (it % 127).toByte() }
        val textPayload = "hola".toByteArray(Charsets.UTF_8)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            PttPacketProtocol.write(output, PttPacketProtocol.TYPE_AUDIO, audioPayload)
            PttPacketProtocol.write(output, PttPacketProtocol.TYPE_TEXT, textPayload)
        }

        DataInputStream(ByteArrayInputStream(bytes.toByteArray())).use { input ->
            val audio = PttPacketProtocol.read(input)
            assertEquals(PttPacketProtocol.TYPE_AUDIO, audio.type)
            assertArrayEquals(audioPayload, audio.payload)

            val message = PttPacketProtocol.read(input)
            assertEquals(PttPacketProtocol.TYPE_TEXT, message.type)
            assertArrayEquals(textPayload, message.payload)
        }
    }

    @Test
    fun acceptsMaximumSupportedTextPayload() {
        val payload = ByteArray(PttPacketProtocol.MAX_PACKET_BYTES) { (it % 127).toByte() }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { PttPacketProtocol.write(it, PttPacketProtocol.TYPE_TEXT, payload) }

        val decoded = DataInputStream(ByteArrayInputStream(bytes.toByteArray())).use {
            PttPacketProtocol.read(it)
        }
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun rejectsTextPayloadAboveMaximumOnWrite() {
        val output = DataOutputStream(ByteArrayOutputStream())
        assertThrows(IOException::class.java) {
            PttPacketProtocol.write(
                output,
                PttPacketProtocol.TYPE_TEXT,
                ByteArray(PttPacketProtocol.MAX_PACKET_BYTES + 1)
            )
        }
    }

    @Test
    fun rejectsUnknownPacketTypeOnWrite() {
        val output = DataOutputStream(ByteArrayOutputStream())
        assertThrows(IOException::class.java) {
            PttPacketProtocol.write(output, 99, byteArrayOf(1))
        }
    }

    @Test
    fun rejectsAudioFrameShorterThanTwentyMillisecondsOnWrite() {
        val output = DataOutputStream(ByteArrayOutputStream())
        assertThrows(IOException::class.java) {
            PttPacketProtocol.write(output, PttPacketProtocol.TYPE_AUDIO, ByteArray(638))
        }
    }

    @Test
    fun rejectsAudioFrameLongerThanTwentyMillisecondsOnWrite() {
        val output = DataOutputStream(ByteArrayOutputStream())
        assertThrows(IOException::class.java) {
            PttPacketProtocol.write(
                output,
                PttPacketProtocol.TYPE_AUDIO,
                ByteArray(PttAudioFormat.FRAME_BYTES + 2)
            )
        }
    }

    @Test
    fun rejectsAudioFrameLongerThanTwentyMillisecondsOnRead() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(PttPacketProtocol.TYPE_AUDIO)
            it.writeInt(PttAudioFormat.FRAME_BYTES + 2)
        }
        assertThrows(IOException::class.java) {
            PttPacketProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        }
    }

    @Test
    fun rejectsUnknownPacketType() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(99)
            it.writeInt(0)
        }
        assertThrows(IOException::class.java) {
            PttPacketProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        }
    }

    @Test
    fun rejectsNegativePayloadLength() {
        assertInvalidLength(-1)
    }

    @Test
    fun rejectsPayloadLengthAboveLimit() {
        assertInvalidLength(PttPacketProtocol.MAX_PACKET_BYTES + 1)
    }

    @Test
    fun rejectsTruncatedTextPayload() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(PttPacketProtocol.TYPE_TEXT)
            it.writeInt(3)
            it.write(byteArrayOf(7, 8))
        }

        try {
            PttPacketProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
            fail("Se esperaba EOFException para un payload incompleto")
        } catch (_: EOFException) {
            // Un cierre TCP a mitad de paquete debe detectarse, no entregar contenido parcial.
        }
    }

    @Test
    fun rejectsTruncatedAudioFrameWhenTcpConnectionClosesMidPayload() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(PttPacketProtocol.TYPE_AUDIO)
            it.writeInt(PttAudioFormat.FRAME_BYTES)
            it.write(ByteArray(PttAudioFormat.FRAME_BYTES - 1))
        }

        assertThrows(EOFException::class.java) {
            PttPacketProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        }
    }

    @Test
    fun readsFramesCorrectlyWhenTcpInputArrivesInSmallFragments() {
        val payload = ByteArray(PttAudioFormat.FRAME_BYTES) { (it * 7).toByte() }
        val encoded = ByteArrayOutputStream()
        DataOutputStream(encoded).use {
            PttPacketProtocol.write(it, PttPacketProtocol.TYPE_AUDIO, payload)
        }

        val fragmented = object : java.io.FilterInputStream(ByteArrayInputStream(encoded.toByteArray())) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                super.read(buffer, offset, minOf(length, 3))
        }

        DataInputStream(fragmented).use { input ->
            val packet = PttPacketProtocol.read(input)
            assertEquals(PttPacketProtocol.TYPE_AUDIO, packet.type)
            assertArrayEquals(payload, packet.payload)
        }
    }

    private fun assertInvalidLength(length: Int) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(PttPacketProtocol.TYPE_TEXT)
            it.writeInt(length)
        }

        try {
            PttPacketProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
            fail("Se esperaba IOException para longitud $length")
        } catch (_: IOException) {
            // El tamaño se rechaza antes de reservar el payload.
        }
    }
}
