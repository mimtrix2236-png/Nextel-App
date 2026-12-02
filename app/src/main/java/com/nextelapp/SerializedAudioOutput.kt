package com.nextelapp

/**
 * Serializa la creación, escritura y liberación de una salida PCM.
 *
 * Una única instancia de salida recibe todos los frames. Si el backend acepta
 * escrituras parciales, el resto del frame se envía antes de permitir otro.
 * reset() espera a que termine cualquier escritura en curso.
 */
internal class SerializedAudioOutput<T : Any>(
    private val createOutput: () -> T,
    private val writeOutput: (T, ByteArray, Int, Int) -> Int,
    private val releaseOutput: (T) -> Unit
) {
    private val lock = Any()
    private var output: T? = null

    fun write(frame: ByteArray) {
        if (frame.isEmpty()) return

        synchronized(lock) {
            val activeOutput = output ?: createOutput().also { output = it }
            try {
                var offset = 0
                while (offset < frame.size) {
                    val remaining = frame.size - offset
                    val written = writeOutput(activeOutput, frame, offset, remaining)
                    if (written <= 0 || written > remaining) {
                        throw IllegalStateException("La salida PCM devolvió una escritura inválida: $written")
                    }
                    offset += written
                }
            } catch (failure: Exception) {
                if (output === activeOutput) output = null
                releaseSafely(activeOutput)
                throw failure
            }
        }
    }

    /** Libera la salida después de cualquier escritura que estuviera en curso. */
    fun reset() {
        synchronized(lock) {
            val activeOutput = output
            output = null
            if (activeOutput != null) releaseSafely(activeOutput)
        }
    }

    private fun releaseSafely(activeOutput: T) {
        try {
            releaseOutput(activeOutput)
        } catch (_: Exception) {
            // La limpieza no debe ocultar el error original ni impedir el cierre de la sala.
        }
    }
}
