package com.nextelapp

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Desacopla la lectura TCP de AudioTrack. La cola limitada prioriza audio reciente;
 * un escritor dedicado realiza las escrituras potencialmente bloqueantes.
 */
internal class PcmPlaybackDispatcher(
    capacity: Int = 25,
    private val frameBytes: Int = PttAudioFormat.FRAME_BYTES,
    private val writeFrame: (ByteArray) -> Unit
) {
    private data class QueuedFrame(val generation: Long, val bytes: ByteArray)

    private val queue = ArrayBlockingQueue<QueuedFrame>(capacity)
    private val closed = AtomicBoolean(false)
    private val generation = AtomicLong(0)
    private val droppedFrames = AtomicLong(0)
    private val failedWrites = AtomicLong(0)
    private val startLock = Any()
    private val lifecycleLock = Any()
    @Volatile private var worker: Thread? = null

    init {
        require(capacity > 0) { "capacity debe ser mayor que cero" }
        require(frameBytes > 0) { "frameBytes debe ser mayor que cero" }
    }

    fun offer(frame: ByteArray): Boolean {
        require(frame.size == frameBytes) { "El frame debe contener $frameBytes bytes" }
        synchronized(lifecycleLock) {
            if (closed.get()) return false
            val queued = QueuedFrame(generation.get(), frame.copyOf())
            if (!queue.offer(queued)) {
                if (queue.poll() != null) droppedFrames.incrementAndGet()
                if (!queue.offer(queued)) return false
            }
        }
        startWorker()
        return true
    }

    private fun startWorker() {
        synchronized(startLock) {
            if (closed.get() || worker?.isAlive == true) return
            Thread {
                while (!closed.get()) {
                    try {
                        val queued = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        // La generación se comprueba justo antes de despachar el frame.
                        // Si clear() ocurre después de esta comprobación, el frame ya se
                        // considera en curso aunque writeFrame() todavía no haya entrado;
                        // clear() no puede cancelar una escritura admitida.
                        if (queued.generation == generation.get() && !closed.get()) {
                            try {
                                writeFrame(queued.bytes)
                            } catch (_: Exception) {
                                failedWrites.incrementAndGet()
                                // Un frame fallido no debe detener la recepción TCP posterior.
                            }
                        }
                    } catch (_: InterruptedException) {
                        if (closed.get()) break
                    }
                }
            }.also {
                it.name = "NextelAudioPlayback"
                it.isDaemon = true
                worker = it
                it.start()
            }
        }
    }

    /** Descarta audio de la sesión anterior que aún no haya comenzado a reproducirse. */
    fun clear() {
        synchronized(lifecycleLock) {
            generation.incrementAndGet()
            queue.clear()
        }
    }

    fun close() {
        synchronized(lifecycleLock) {
            if (closed.compareAndSet(false, true)) {
                generation.incrementAndGet()
                queue.clear()
                worker?.interrupt()
            }
        }
    }

    fun queuedFrames(): Int = queue.size

    /** Cantidad acumulada de frames descartados por saturación de la cola. */
    fun droppedFrames(): Long = droppedFrames.get()

    /** Cantidad acumulada de escrituras de AudioTrack (o backend) que fallaron. */
    fun failedWrites(): Long = failedWrites.get()
}
