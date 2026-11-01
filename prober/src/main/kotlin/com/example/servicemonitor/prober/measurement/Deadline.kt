package com.example.servicemonitor.prober.measurement

import java.util.concurrent.TimeUnit

class Deadline(timeoutMs: Long) {
    private val expiresAtNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)

    fun remainingNanos(): Long {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val remaining = expiresAtNanos - System.nanoTime()
        if (remaining <= 0) throw ProbeFailure("Scenario deadline exceeded", ProbeOutcome.TIMEOUT)
        return remaining
    }

    fun pause(intervalMs: Long) {
        TimeUnit.NANOSECONDS.sleep(minOf(remainingNanos(), TimeUnit.MILLISECONDS.toNanos(intervalMs)))
    }
}
