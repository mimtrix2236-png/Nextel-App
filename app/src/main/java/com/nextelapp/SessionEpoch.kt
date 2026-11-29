package com.nextelapp

import java.util.concurrent.atomic.AtomicLong

/**
 * Identifica una sesión de red y permite invalidar de forma segura los hilos antiguos.
 */
internal class SessionEpoch {
    private val value = AtomicLong(0L)

    fun advance(): Long = value.incrementAndGet()

    fun current(): Long = value.get()

    fun isCurrent(token: Long): Boolean = value.get() == token
}
