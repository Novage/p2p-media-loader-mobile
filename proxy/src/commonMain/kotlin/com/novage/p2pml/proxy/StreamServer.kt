package com.novage.p2pml.proxy

import com.novage.p2pml.internal.ConnectionCheck
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineDispatcher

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
            playlist != null && request.method == HttpMethod.Get ->
                origin.load(request, WHOLE_TEXT) { url, answer ->
                    if (!redirect(request, playlist, url, answer, response)) {
                        answerPlaylist(request, playlist, answer, response)
                    }
                }
            core.answerSegment(request, response) { status, body ->
                writeFromOrigin(request, status, body)
            } -> {}
            else ->
                origin.load(request) { url, answer ->
                    if (!redirect(request, playlist, url, answer, response)) response.pass(answer)
                }
        }
    }

    private suspend fun writeFromOrigin(
        request: LocalRequest,
        status: HttpStatusCode,
        body: BodyWriter,
    ) {
        // A 200 is the whole file, also for a player that asked for it with a range from 0.
        val dropped = if (status == HttpStatusCode.OK) setOf(HttpHeaders.Range) else emptySet()
        origin.load(request, dropped) { _, answer ->
            check(answer.status == status) { "The origin answered ${answer.status.value}" }
            answer.writeTo(body)
        }
    }

    private suspend fun answerPlaylist(
        request: LocalRequest,
        playlist: Playlists.Request,
        answer: HttpResponse,
        response: LocalResponse,
    ) {
        val bytes = answer.bodyAsBytes()
        val text = bytes.decodeToString()
        if (answer.status != HttpStatusCode.OK || !isPlaylist(text)) {
            response.send(answer.status.value, answer.headersForPlayer(), bytes)
            return
        }
        val links = PlaylistLinks(text, request.url)
        playlists.add(links.playlists)
        // Before the player has it: its next request can be for a segment that the playlist names.
        core.takePlaylist(
            request.url.withoutPlayerParameters().toString(),
            playlist.requestedUrl?.withoutPlayerParameters()?.toString(),
            text,
        )
        val ports = links.origins.associateWith { server.localOf(it) }
        val local = links.rewrite(ports::getValue).encodeToByteArray()
        response.send(answer.status.value, answer.headersForPlayer(CACHE) + NO_STORE, local)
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
        val target = httpUrlOf(url)?.let { resolve(location, it) }
        if (target != null && playlist != null) {
            playlists.redirected(request.url, playlist, target)
        }
        // The server has no port for another scheme: the player does what it can.
        val local = target?.let { localOf(it) } ?: location
        response.send(
            HttpStatusCode.Found.value,
            listOf(HttpHeaders.Location to local, NO_STORE),
        )
        return true
    }

    private companion object {
        val NO_STORE = HttpHeaders.CacheControl to "no-store"

        // What asks for a part of a response, or for none when it did not change.
        val WHOLE_TEXT =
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
