package com.nextelapp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class PttPacketProtocolTest {
    @Test
    fun roundTripsConsecutivePacketsWithoutLosingBoundaries() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            PttPacketProtocol.write(output, PttPacketProtocol.TYPE_AUDIO, byteArrayOf(1, 2, 3, 4))
            PttPacketProtocol.write(output, PttPacketProtocol.TYPE_TEXT, "hola".toByteArray(Charsets.UTF_8))
        }

        DataInputStream(ByteArrayInputStream(bytes.toByteArray())).use { input ->
            val audio = PttPacketProtocol.read(input)
            assertEquals(PttPacketProtocol.TYPE_AUDIO, audio.type)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), audio.payload)

            val message = PttPacketProtocol.read(input)
            assertEquals(PttPacketProtocol.TYPE_TEXT, message.type)
            assertArrayEquals("hola".toByteArray(Charsets.UTF_8), message.payload)
        }
    }

    @Test
    fun acceptsMaximumSupportedPayload() {
        val payload = ByteArray(PttPacketProtocol.MAX_PACKET_BYTES) { (it % 127).toByte() }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { PttPacketProtocol.write(it, PttPacketProtocol.TYPE_AUDIO, payload) }

        val decoded = DataInputStream(ByteArrayInputStream(bytes.toByteArray())).use {
            PttPacketProtocol.read(it)
        }
        assertArrayEquals(payload, decoded.payload)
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
    fun rejectsTruncatedPayload() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(PttPacketProtocol.TYPE_AUDIO)
            it.writeInt(3)
            it.write(byteArrayOf(7, 8))
        }

        try {
            PttPacketProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
            fail("Se esperaba EOFException para un payload incompleto")
        } catch (_: EOFException) {
            // Un cierre TCP a mitad de paquete debe detectarse, no entregar audio parcial.
        }
    }

    private fun assertInvalidLength(length: Int) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeByte(PttPacketProtocol.TYPE_AUDIO)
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
