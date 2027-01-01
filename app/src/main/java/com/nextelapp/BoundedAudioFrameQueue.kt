package com.nextelapp

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Cola acotada de frames PCM para un participante remoto.
 * Si el escritor TCP se atrasa, se descarta el frame más antiguo para
 * mantener la voz reciente y limitar el retraso acumulado.
 */
internal class BoundedAudioFrameQueue(
    private val capacity: Int,
    private val frameBytes: Int = PttAudioFormat.FRAME_BYTES
) {
    init {
        require(capacity > 0) { "capacity debe ser mayor que cero" }
        require(frameBytes > 0) { "frameBytes debe ser mayor que cero" }
    }

    private val queue = ArrayBlockingQueue<ByteArray>(capacity)
    private val closed = AtomicBoolean(false)
    private val dropped = AtomicLong(0)
    // Serializa offer() con close(): ningún frame puede insertarse después
    // de que close() haya vaciado definitivamente la cola.
    private val lifecycleLock = Any()

    fun offer(frame: ByteArray): Boolean {
        require(frame.size == frameBytes) { "El frame debe contener $frameBytes bytes" }
        synchronized(lifecycleLock) {
            if (closed.get()) return false
            val copy = frame.copyOf()
            if (queue.offer(copy)) return true
            queue.poll()
            dropped.incrementAndGet()
            return queue.offer(copy)
        }
    }

    /**
     * Devuelve null al cerrar la cola. El sondeo acotado evita dejar un
     * escritor bloqueado indefinidamente si close() ocurre justo antes
     * de que el hilo entre en la espera.
     */
    @Throws(InterruptedException::class)
    fun take(): ByteArray? {
        while (true) {
            val frame = queue.poll(100, TimeUnit.MILLISECONDS)
            if (frame != null) {
                // Linearize delivery with close(): if shutdown wins the lock
                // after poll() removes a frame, that frame must not escape.
                synchronized(lifecycleLock) {
                    if (closed.get()) return null
                    return frame
                }
            }
            if (closed.get()) return null
        }
    }

    fun close() {
        synchronized(lifecycleLock) {
            if (closed.compareAndSet(false, true)) queue.clear()
        }
    }

    fun isClosed(): Boolean = closed.get()
    fun size(): Int = queue.size
    fun droppedFrames(): Long = dropped.get()
}
