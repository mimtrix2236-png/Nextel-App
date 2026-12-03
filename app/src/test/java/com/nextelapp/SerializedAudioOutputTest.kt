package com.nextelapp

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SerializedAudioOutputTest {
    @Test
    fun concurrentFramesShareOneOutputAndNeverWriteAtTheSameTime() {
        val creates = AtomicInteger()
        val activeWrites = AtomicInteger()
        val maxConcurrentWrites = AtomicInteger()
        val completedWrites = AtomicInteger()
        val output = SerializedAudioOutput(
            createOutput = { creates.incrementAndGet() },
            writeOutput = { _, _, _, length ->
                val active = activeWrites.incrementAndGet()
                maxConcurrentWrites.updateAndGet { previous -> maxOf(previous, active) }
                try {
                    Thread.sleep(2)
                    completedWrites.incrementAndGet()
                    length
                } finally {
                    activeWrites.decrementAndGet()
                }
            },
            releaseOutput = { }
        )

        val workers = 6
        val framesPerWorker = 8
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)
        try {
            val tasks = (0 until workers).map {
                executor.submit {
                    start.await()
                    repeat(framesPerWorker) { output.write(byteArrayOf(it.toByte())) }
                }
            }
            start.countDown()
            tasks.forEach { it.get(5, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        assertEquals(1, creates.get())
        assertEquals(1, maxConcurrentWrites.get())
        assertEquals(workers * framesPerWorker, completedWrites.get())
    }

    @Test
    fun completesFramesWhenBackendReportsPartialWrites() {
        val writes = Collections.synchronizedList(mutableListOf<Pair<Int, Int>>())
        val output = SerializedAudioOutput(
            createOutput = { Unit },
            writeOutput = { _, _, offset, length ->
                writes += offset to length
                minOf(2, length)
            },
            releaseOutput = { }
        )

        output.write(byteArrayOf(1, 2, 3, 4, 5))

        assertEquals(listOf(0 to 5, 2 to 3, 4 to 1), writes)
    }

    @Test
    fun resetReleasesCurrentOutputAndNextFrameCreatesANewOne() {
        val creates = AtomicInteger()
        val released = Collections.synchronizedList(mutableListOf<Int>())
        val output = SerializedAudioOutput(
            createOutput = { creates.incrementAndGet() },
            writeOutput = { _, _, _, length -> length },
            releaseOutput = { released += it }
        )

        output.write(byteArrayOf(1))
        output.write(byteArrayOf(2))
        output.reset()
        output.write(byteArrayOf(3))
        output.reset()

        assertEquals(2, creates.get())
        assertEquals(listOf(1, 2), released)
    }

    @Test
    fun failedWriteReleasesBrokenOutputBeforeNextFrame() {
        val creates = AtomicInteger()
        val released = Collections.synchronizedList(mutableListOf<Int>())
        val failFirstWrite = AtomicInteger(1)
        val output = SerializedAudioOutput(
            createOutput = { creates.incrementAndGet() },
            writeOutput = { _, _, _, length ->
                if (failFirstWrite.getAndSet(0) == 1) -6 else length
            },
            releaseOutput = { released += it }
        )

        assertThrows(IllegalStateException::class.java) {
            output.write(byteArrayOf(1, 2))
        }
        output.write(byteArrayOf(3, 4))

        assertEquals(2, creates.get())
        assertEquals(listOf(1), released)
    }

    @Test
    fun resetWaitsUntilAnActiveWriteHasFinishedBeforeReleasingOutput() {
        val writeEntered = CountDownLatch(1)
        val allowWriteToFinish = CountDownLatch(1)
        val resetStarted = CountDownLatch(1)
        val resetFinished = CountDownLatch(1)
        val releases = AtomicInteger()
        val output = SerializedAudioOutput(
            createOutput = { Unit },
            writeOutput = { _, _, _, length ->
                writeEntered.countDown()
                check(allowWriteToFinish.await(2, TimeUnit.SECONDS))
                length
            },
            releaseOutput = { releases.incrementAndGet() }
        )

        val writer = Thread { output.write(byteArrayOf(1, 2)) }
        val resetter = Thread {
            resetStarted.countDown()
            output.reset()
            resetFinished.countDown()
        }

        writer.start()
        try {
            assertEquals(true, writeEntered.await(1, TimeUnit.SECONDS))
            resetter.start()
            assertEquals(true, resetStarted.await(1, TimeUnit.SECONDS))
            assertEquals(false, resetFinished.await(50, TimeUnit.MILLISECONDS))
            assertEquals(0, releases.get())
        } finally {
            allowWriteToFinish.countDown()
            writer.join(1000)
            if (resetter.state != Thread.State.NEW) resetter.join(1000)
        }

        assertEquals(true, resetFinished.count == 0L)
        assertEquals(1, releases.get())
    }

}
