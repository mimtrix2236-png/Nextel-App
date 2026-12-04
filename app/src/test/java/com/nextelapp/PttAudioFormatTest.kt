package com.nextelapp

import org.junit.Assert.assertEquals
import org.junit.Test

class PttAudioFormatTest {
    @Test
    fun frameContainsExactlyTwentyMillisecondsOfPcmAudio() {
        assertEquals(20, PttAudioFormat.FRAME_DURATION_MS)
        assertEquals(640, PttAudioFormat.FRAME_BYTES)
        assertEquals(
            PttAudioFormat.SAMPLE_RATE * PttAudioFormat.CHANNEL_COUNT *
                PttAudioFormat.BYTES_PER_SAMPLE * PttAudioFormat.FRAME_DURATION_MS / 1_000,
            PttAudioFormat.FRAME_BYTES
        )
    }
}
