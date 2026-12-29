package com.aethermesh.app.routing

import java.util.concurrent.ConcurrentLinkedQueue

class TokenBucket(
    private val refillRatePerSecond: Double = 10.0,
    val capacity: Double = 10.0
) {
    private val lock = Any()
    private var tokens: Double = capacity
    private var lastRefillNano: Long = System.nanoTime()

    private val priority1Queue = ConcurrentLinkedQueue<Any>()
    private val priority2Queue = ConcurrentLinkedQueue<Any>()

    private fun refillLocked(nowNano: Long) {
        val elapsedSeconds = ((nowNano - lastRefillNano).coerceAtLeast(0L)) / 1_000_000_000.0
        if (elapsedSeconds > 0.0) {
            tokens = (tokens + elapsedSeconds * refillRatePerSecond).coerceAtMost(capacity)
            lastRefillNano = nowNano
        }
    }

    fun tryConsume(amount: Double = 1.0, isSosBypass: Boolean = false): Boolean {
        if (isSosBypass) return true
        synchronized(lock) {
            refillLocked(System.nanoTime())
            return if (tokens >= amount) {
                tokens -= amount
                true
            } else {
                false
            }
        }
    }

    fun <T : Any> enqueuePriority1(item: T) {
        priority1Queue.add(item)
    }

    fun <T : Any> enqueuePriority2(item: T) {
        priority2Queue.add(item)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> pollNextIfTokenAvailable(): T? {
        val hasP1 = priority1Queue.isNotEmpty()
        val hasP2 = priority2Queue.isNotEmpty()
        if (!hasP1 && !hasP2) return null
        if (!tryConsume(1.0, isSosBypass = false)) return null
        return (if (hasP1) priority1Queue.poll() else priority2Queue.poll()) as? T
    }

    fun priority1Size(): Int = priority1Queue.size
    fun priority2Size(): Int = priority2Queue.size

    fun availableTokens(): Double {
        synchronized(lock) {
            refillLocked(System.nanoTime())
            return tokens
        }
    }
}
