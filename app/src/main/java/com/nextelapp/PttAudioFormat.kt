package com.nextelapp

/**
 * Formato PCM compartido por captura y reproducción LAN.
 * 16 kHz × mono × 16 bits produce 640 bytes cada 20 ms.
 */
internal object PttAudioFormat {
    const val SAMPLE_RATE = 16_000
    const val CHANNEL_COUNT = 1
    const val BYTES_PER_SAMPLE = 2
    const val FRAME_DURATION_MS = 20
    const val FRAME_BYTES =
        SAMPLE_RATE * CHANNEL_COUNT * BYTES_PER_SAMPLE * FRAME_DURATION_MS / 1_000
}
