package com.novage.p2pml.proxy

import com.novage.p2pml.core.RequestByteRange
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * A segment that the core failed to load, from the [origin]: [write] sends its bytes to [body],
 * after a response with the [status].
 *
 * The response has no length, so the player cannot ask for the rest of a body that breaks off:
 * AVPlayer then stops for good. This class asks for the rest itself, until the player leaves.
 */
internal class OriginSegment(
    private val origin: Origin,
    private val request: LocalRequest,
    private val status: HttpStatusCode,
    private val body: BodyWriter,
) {
    // A 200 is the whole file, also for a player that asked for it with a range from 0.
    private val range = if (status == HttpStatusCode.OK) null else rangeOf(request.headers)
    private val first = range?.start ?: 0
    private var next = first
    // Null when it is not known.
    private var end = range?.end?.plus(1)
    private var lastByte = TimeSource.Monotonic.markNow()
    // Another request would get the same answer.
    private var isFinal = false

    suspend fun write() {
        while (true) {
            val failure = runCatching { load() }.exceptionOrNull()
            currentCoroutineContext().ensureActive()
            if (end?.let { next >= it } ?: (failure == null)) return
            // With no byte, the player asks for the segment again.
            if (isFinal || next == first || lastByte.elapsedNow() > LONGEST_WAIT) {
                failure?.let { throw it }
                error("The body ended at $next of $end")
            }
            delay(RETRY_INTERVAL)
        }
    }

    private suspend fun load() {
        val rest = if (next > first) RequestByteRange(next, range?.end) else null
        isFinal = false
        origin.load(request, WHOLE_BODY, rest ?: range) { _, answer ->
            isFinal = answer.status.value !in TRY_AGAIN
            answer.check(rest)
            isFinal = false
            end = end ?: answer.contentLength()?.plus(next)
            answer.bodyAsChannel().writeTo { bytes, offset, count ->
                body.write(bytes, offset, count)
                next += count
                lastByte = TimeSource.Monotonic.markNow()
            }
        }
    }

    // Whether the body has the bytes that come next: the ones of [rest], or the first ones.
    private fun HttpResponse.check(rest: RequestByteRange?) {
        val expected =
            if (rest == null) this@OriginSegment.status else HttpStatusCode.PartialContent
        check(status == expected) { "The origin answered ${status.value}" }
        val sent = headers[HttpHeaders.ContentRange]
        val isRest = sent?.startsWith("bytes $next-") == true
        check(rest == null || isRest && HttpHeaders.ContentEncoding !in headers) {
            "The origin sent $sent"
        }
    }

    private companion object {
        val RETRY_INTERVAL = 1.seconds
        val LONGEST_WAIT = 60.seconds
        // A timeout, too many requests, and each fault of the server.
        val TRY_AGAIN = setOf(408, 429) + (500..599)
    }
}
