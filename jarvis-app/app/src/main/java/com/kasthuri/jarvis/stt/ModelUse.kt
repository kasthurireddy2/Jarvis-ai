package com.kasthuri.jarvis.stt

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Keeps a speech model from being closed while it's working. Closing one in use crashes native code
 * and takes the whole app down, which could happen when a session ended in the middle of a sentence
 * and another began at once.
 */
class ModelUse {
    private val lock = ReentrantReadWriteLock()
    private val holders = AtomicInteger(0)

    /** Several at a time may use the models. */
    fun <T> using(work: () -> T): T = lock.read(work)

    /** Waits until no model is working. */
    fun <T> alone(work: () -> T): T = lock.write(work)

    fun hold() {
        holders.incrementAndGet()
    }

    /** True when nobody needs the models any more. */
    fun letGo(): Boolean = holders.decrementAndGet() <= 0
}
