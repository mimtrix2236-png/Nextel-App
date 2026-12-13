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
    private val queue = ArrayBlockingQueue<ByteArray>(capacity)
    private val closed = AtomicBoolean(false)
    private val generation = AtomicLong(0)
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
            val copy = frame.copyOf()
            if (!queue.offer(copy)) {
                queue.poll()
                if (!queue.offer(copy)) return false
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
                        val observedGeneration = generation.get()
                        val frame = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        if (observedGeneration == generation.get() && !closed.get()) {
                            try {
                                writeFrame(frame)
                            } catch (_: Exception) {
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

    /** Descarta audio de la sesión anterior sin detener el despachador reutilizable. */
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
}
