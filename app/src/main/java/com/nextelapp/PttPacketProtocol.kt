package com.nextelapp

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Formato binario compartido por todos los participantes LAN:
 * 1 byte de tipo, 4 bytes de longitud y el payload PCM/texto.
 *
 * Se mantiene independiente de Android para poder probar el encuadre TCP en JVM.
 */
internal object PttPacketProtocol {
    const val TYPE_AUDIO = 1
    const val TYPE_TEXT = 2
    const val MAX_PACKET_BYTES = 64 * 1024

    data class Packet(val type: Int, val payload: ByteArray)

    @Throws(IOException::class)
    fun read(input: DataInputStream): Packet {
        val type = input.readUnsignedByte()
        val length = input.readInt()
        if (length < 0 || length > MAX_PACKET_BYTES) {
            throw IOException("Tamaño de paquete LAN inválido: $length")
        }

        val payload = ByteArray(length)
        input.readFully(payload)
        return Packet(type, payload)
    }

    @Throws(IOException::class)
    fun write(output: DataOutputStream, type: Int, payload: ByteArray) {
        require(type == TYPE_AUDIO || type == TYPE_TEXT) {
            "Tipo de paquete LAN desconocido: $type"
        }
        require(payload.size <= MAX_PACKET_BYTES) {
            "Paquete LAN demasiado grande: ${payload.size}"
        }

        output.writeByte(type)
        output.writeInt(payload.size)
        output.write(payload)
        output.flush()
    }
}
