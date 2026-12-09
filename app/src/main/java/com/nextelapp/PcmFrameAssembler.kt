package com.nextelapp

/**
 * Reensambla lecturas parciales de AudioRecord en frames PCM de tamaño fijo.
 * AudioRecord puede devolver menos bytes que los solicitados; esos fragmentos
 * deben acumularse para no cambiar la duración ni los límites de los paquetes.
 */
internal class PcmFrameAssembler(
    private val frameBytes: Int
) {
    init {
        require(frameBytes > 0) { "frameBytes debe ser mayor que cero" }
    }

    private val frame = ByteArray(frameBytes)
    private var bufferedBytes = 0

    /** Emite copias completas; nunca expone el búfer interno reutilizable. */
    fun append(source: ByteArray, length: Int, onFrame: (ByteArray) -> Unit) {
        require(length in 0..source.size) { "Longitud de lectura inválida: $length" }

        var sourceOffset = 0
        while (sourceOffset < length) {
            val copied = minOf(frameBytes - bufferedBytes, length - sourceOffset)
            source.copyInto(frame, bufferedBytes, sourceOffset, sourceOffset + copied)
            bufferedBytes += copied
            sourceOffset += copied

            if (bufferedBytes == frameBytes) {
                // Consumir el frame antes del callback: si la escritura TCP falla,
                // el ensamblador no queda bloqueado con un búfer aparentemente lleno.
                val completedFrame = frame.copyOf()
                bufferedBytes = 0
                onFrame(completedFrame)
            }
        }
    }

    /** Descarta únicamente el fragmento incompleto al finalizar una transmisión. */
    fun reset() {
        bufferedBytes = 0
    }

    internal fun pendingBytes(): Int = bufferedBytes
}
