package com.novage.p2pml.proxy

import com.novage.p2pml.core.RequestByteRange
import com.novage.p2pml.internal.ConnectionCheck
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.availableForRead
import io.ktor.utils.io.peek
import io.ktor.utils.io.toByteArray
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** The core, as [StreamServer] uses it: with real URLs only. */
internal interface StreamCore {
    /**
     * Takes the playlist [text] of [url]; [requestedUrl] is the URL before its redirects, where
     * there were any.
     */
    suspend fun takePlaylist(url: String, requestedUrl: String?, text: String)

    /**
     * Answers a request for a segment that the core loads; false when it is not one. When the core
     * fails after the response started, [fromOrigin] writes the body: the one that the origin gives
     * with the response's status.
     */
    suspend fun answerSegment(
        request: LocalRequest,
        response: LocalResponse,
        fromOrigin: suspend (HttpStatusCode, BodyWriter) -> Unit,
    ): Boolean
}

/**
 * The local server of the stream [manifestUrl] (specs/local-server.md): the playlists of the stream
 * and its segments go through [core], and every other request to the origin.
 */
internal class StreamServer(
    private val manifestUrl: HttpUrl,
    private val origin: Origin,
    private val core: StreamCore,
    check: ConnectionCheck,
    dispatcher: CoroutineDispatcher,
    warn: (String) -> Unit,
) : AutoCloseable {
    private val playlists = Playlists(manifestUrl)
    private val server = LocalServer(check, dispatcher, warn, ::answer)

    /** Opens the first port, and gives the URL for the player. */
    suspend fun open(): String = localOf(manifestUrl)

    override fun close() {
        server.close()
    }

    private suspend fun localOf(url: HttpUrl) = server.localOf(url.origin) + url.target

    private suspend fun answer(request: LocalRequest, response: LocalResponse) {
        val playlist = playlists.requestOf(request.url)
        when {
            playlist != null ->
                origin.load(request, WHOLE_BODY) { url, answer ->
                    if (!redirect(request, playlist, url, answer, response)) {
                        answerPlaylist(request, playlist, answer, response)
                    }
                }
            core.answerSegment(request, response) { status, body ->
                writeFromOrigin(request, status, body)
            } -> {}
            else ->
                origin.load(request) { url, answer ->
                    if (!redirect(request, playlist = null, url, answer, response)) {
                        response.pass(answer, answer.bodyAsChannel())
                    }
                }
        }
    }

    // The response has no length, so the player cannot ask for the rest of a body that breaks off:
    // AVPlayer then stops for good. The server asks for the rest itself, until the player leaves.
    private suspend fun writeFromOrigin(
        request: LocalRequest,
        status: HttpStatusCode,
        body: BodyWriter,
    ) {
        // A 200 is the whole file, also for a player that asked for it with a range from 0.
        val range = if (status == HttpStatusCode.OK) null else rangeOf(request.headers)
        val first = range?.start ?: 0
        var next = first
        val counted = BodyWriter { bytes, offset, count ->
            body.write(bytes, offset, count)
            next += count
        }
        var tries = 0
        while (true) {
            val rest = if (next > first) RequestByteRange(next, range?.end) else null
            try {
                origin.load(request, WHOLE_BODY, rest ?: range) { _, answer ->
                    if (rest == null) answer.check(status) else answer.checkStart(rest)
                    answer.checkWhole(answer.bodyAsChannel().writeTo(counted))
                }
                return
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                currentCoroutineContext().ensureActive()
                // With no byte, the player asks for the segment again.
                if (next == first || ++tries == MOST_TRIES) throw e
                delay(RETRY_INTERVAL)
            }
        }
    }

    private fun HttpResponse.check(expected: HttpStatusCode) =
        check(status == expected) { "The origin answered ${status.value}" }

    // An origin can answer with other bytes than the ones of [part].
    private fun HttpResponse.checkStart(part: RequestByteRange) {
        check(HttpStatusCode.PartialContent)
        val range = headers[HttpHeaders.ContentRange]
        check(range?.startsWith("bytes ${part.start}-") == true) { "The origin sent $range" }
    }

    private suspend fun answerPlaylist(
        request: LocalRequest,
        playlist: Playlists.Request,
        answer: HttpResponse,
        response: LocalResponse,
    ) {
        val headers = answer.headersForPlayer(CACHE) + NO_STORE
        val channel = answer.bodyAsChannel()
        if (request.method == HttpMethod.Head) {
            // The length is not the one of the playlist that the player gets.
            response.send(answer.status.value, headers, length = null)
        } else if (answer.status == HttpStatusCode.OK && isPlaylist(channel.start())) {
            val bytes = channel.toByteArray()
            answer.checkWhole(bytes.size.toLong())
            val text = bytes.decodeToString()
            response.send(answer.status.value, headers, localText(request, playlist, text))
        } else {
            // Not read whole: it can be a film, whose URL the app gave.
            response.pass(answer, channel)
        }
    }

    // The bytes are still in the channel after it. A shorter body is in it whole.
    private suspend fun ByteReadChannel.start(): String {
        val bytes = peek(PLAYLIST_START) ?: peek(availableForRead)
        return bytes?.toByteArray()?.decodeToString().orEmpty()
    }

    // Gives a playlist to the core, and then its text for the player.
    private suspend fun localText(
        request: LocalRequest,
        playlist: Playlists.Request,
        text: String,
    ): ByteArray {
        val links = PlaylistLinks(text, request.url)
        playlists.add(links.playlists)
        // Before the player has it: its next request can be for a segment that the playlist names.
        core.takePlaylist(
            request.url.withoutPlayerParameters().toString(),
            playlist.requestedUrl?.withoutPlayerParameters()?.toString(),
            text,
        )
        val ports = links.origins.associateWith { server.localOf(it) }
        return links.rewrite(ports::getValue).encodeToByteArray()
    }

    // Gives a redirect of the origin to the player; false when the answer is not one.
    private suspend fun redirect(
        request: LocalRequest,
        playlist: Playlists.Request?,
        url: String,
        answer: HttpResponse,
        response: LocalResponse,
    ): Boolean {
        val location = answer.headers[HttpHeaders.Location]
        if (answer.status !in REDIRECTS || location == null) return false
        // Not from the player's URL: httpRequestSetup can send the request to another host.
        val target = httpUrlOf(url)?.let { redirectTarget(location, it) }
        if (target != null && playlist != null) {
            playlists.redirected(request.url, playlist, target)
        }
        // Without a local URL for it, the player does what it can.
        val local = target?.let { localOf(it) } ?: location
        response.send(
            HttpStatusCode.Found.value,
            listOf(HttpHeaders.Location to local, NO_STORE),
        )
        return true
    }

    private companion object {
        // There can be blank lines before "#EXTM3U".
        const val PLAYLIST_START = 1024
        const val MOST_TRIES = 30
        val RETRY_INTERVAL = 1.seconds
        val NO_STORE = HttpHeaders.CacheControl to "no-store"

        // What asks for a part of a body, for a compressed one, or for none when it did not change.
        val WHOLE_BODY =
            setOf(
                HttpHeaders.AcceptEncoding,
                HttpHeaders.Range,
                HttpHeaders.IfRange,
                HttpHeaders.IfNoneMatch,
                HttpHeaders.IfModifiedSince,
            )

        val CACHE =
            setOf(
                HttpHeaders.CacheControl,
                HttpHeaders.Expires,
                HttpHeaders.ETag,
                HttpHeaders.LastModified,
            )

        val REDIRECTS =
            setOf(
                HttpStatusCode.MovedPermanently,
                HttpStatusCode.Found,
                HttpStatusCode.SeeOther,
                HttpStatusCode.TemporaryRedirect,
                HttpStatusCode.PermanentRedirect,
            )
    }
}
