package dev.idev

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TrustedReconnectTest {
    @Test
    fun retriesOnlyTransientFailuresAndStopsAtDeadlineCount() = runBlocking {
        val delays = mutableListOf<Long>()
        val attempts = mutableListOf<Int>()
        val result = retryTrusted<Unit>(wait = { delays.add(it) }) { index, total ->
            assertEquals(5, total)
            attempts.add(index)
            RetryResult.Transient
        }
        assertSame(RetryResult.Transient, result)
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L), delays)
        assertEquals(listOf(1, 2, 3, 4, 5), attempts)
    }

    @Test
    fun successfulIdentityOrTrustFailureStopsFurtherAttempts() = runBlocking {
        for (outcome in listOf(RetryResult.NeedsAttention, RetryResult.Connected("authenticated"))) {
            var attempts = 0
            val got = retryTrusted(wait = {}) { _, _ ->
                if (++attempts == 1) RetryResult.Transient else outcome
            }
            assertEquals(outcome, got)
            assertEquals(2, attempts)
        }
    }

    @Test
    fun cancellationDuringBackoffPreventsAnotherAttempt() = runBlocking {
        var attempts = 0
        val error = runCatching {
            retryTrusted<Unit>(wait = { if (it > 1000L) throw CancellationException() }) { _, _ ->
                attempts++
                RetryResult.Transient
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(1, attempts)
    }
}
