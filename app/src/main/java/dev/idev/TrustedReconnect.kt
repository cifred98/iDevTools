package dev.idev

internal sealed interface TrustedEndpoint {
    val uid: String
    data class Wifi(override val uid: String, val address: String) : TrustedEndpoint
    data class Usb(override val uid: String, val serial: String) : TrustedEndpoint
}

internal sealed interface RetryResult<out T> {
    data class Connected<T>(val value: T) : RetryResult<T>
    data object Transient : RetryResult<Nothing>
    data object NeedsAttention : RetryResult<Nothing>
}

internal val reconnectBackoff = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)

internal suspend fun <T> retryTrusted(
    wait: suspend (Long) -> Unit,
    attempt: suspend (Int, Int) -> RetryResult<T>,
): RetryResult<T> {
    for ((i, delay) in reconnectBackoff.withIndex()) {
        wait(delay)
        val result = attempt(i + 1, reconnectBackoff.size)
        if (result != RetryResult.Transient) return result
    }
    return RetryResult.Transient
}

// A sleeping phone can remain unavailable indefinitely. Delay only between attempts.
internal suspend fun retryWifi(wait: suspend (Long) -> Unit, connect: suspend () -> Boolean) {
    var backoff = 1000L
    while (!connect()) {
        wait(backoff)
        backoff = (backoff * 2).coerceAtMost(8000L)
    }
}
