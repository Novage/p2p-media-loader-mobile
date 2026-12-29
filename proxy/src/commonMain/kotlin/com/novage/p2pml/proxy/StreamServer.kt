package com.novage.p2pml.proxy

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.availableForRead
import io.ktor.utils.io.peek
import io.ktor.utils.io.toByteArray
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
    check: PlayerCheck,
    dispatcher: CoroutineDispatcher,
    warn: (String) -> Unit,
) : AutoCloseable {
    private val playlists = Playlists(manifestUrl)
    private val steering = Steering()
    private val server = LocalServer(check, dispatcher, warn, ::answer)

    /** Opens the first port, and gives the URL for the player. */
    suspend fun open(): String = localOf(manifestUrl)

    override fun close() {
        server.close()
    }

    private suspend fun localOf(url: HttpUrl) = server.localOf(url.origin) + url.target

    private suspend fun answer(request: LocalRequest, response: LocalResponse) {
        val playlist = playlists.requestOf(request.url)
        val steered = steering.targetOf(request.url)
        when {
            steered != null -> lead(request, playlist, steered, response)
            playlist != null ->
                load(request, response, WHOLE_BODY, playlist) {
                    answerPlaylist(request, playlist, it, response)
                }
            steering.isServer(request.url) ->
                load(request, response, WHOLE_BODY) { answerSteering(request, it, response) }
            core.answerSegment(request, response) { status, body ->
                OriginSegment(origin, request, status, body).write()
            } -> {}
            else -> load(request, response) { response.pass(it, it.bodyAsChannel()) }
        }
    }

    // Asks the origin, and gives its redirect to the player. Any other response goes to [answer].
    private suspend fun load(
        request: LocalRequest,
        response: LocalResponse,
        dropped: Set<String> = emptySet(),
        playlist: Playlists.Request? = null,
        answer: suspend (HttpResponse) -> Unit,
    ) =
        origin.load(request, dropped) { url, loaded ->
            val location = loaded.headers[HttpHeaders.Location]
            if (loaded.status !in REDIRECTS || location == null) {
                answer(loaded)
            } else {
                // Not from the player's URL: httpRequestSetup can send the request to another host.
                val target = httpUrlOf(url)?.let { redirectTarget(location, it) }
                if (target == null) {
                    // Without a local URL for it, the player does what it can.
                    response.sendRedirect(location)
                } else {
                    steering.redirected(request.url, target)
                    lead(request, playlist, target, response)
                }
            }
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
            val text = answer.wholeBody(channel).decodeToString()
            response.send(answer.status.value, headers, localText(request, playlist, text))
        } else {
            // Not read whole: it can be a film, whose URL the app gave.
            response.pass(answer, channel)
        }
    }

    private suspend fun answerSteering(
        request: LocalRequest,
        answer: HttpResponse,
        response: LocalResponse,
    ) {
        val channel = answer.bodyAsChannel()
        if (request.method == HttpMethod.Head) {
            response.pass(answer, channel)
            return
        }
        val bytes = answer.wholeBody(channel)
        val text = steering.manifestForPlayer(bytes.decodeToString(), request.url, ::localOf)
        val headers = answer.headersForPlayer(CACHE) + NO_STORE
        response.send(answer.status.value, headers, text?.encodeToByteArray() ?: bytes)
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
        links.steering.forEach(steering::add)
        // Before the player has it: its next request can be for a segment that the playlist names.
        core.takePlaylist(
            request.url.withoutPlayerParameters().toString(),
            playlist.requestedUrl?.withoutPlayerParameters()?.toString(),
            text,
        )
        val ports = links.origins.associateWith { server.localOf(it) }
        return links.rewrite(ports::getValue).encodeToByteArray()
    }

    // Leads the player to the local URL of [target], with a note for a [playlist].
    private suspend fun lead(
        request: LocalRequest,
        playlist: Playlists.Request?,
        target: HttpUrl,
        response: LocalResponse,
    ) {
        if (playlist != null) playlists.redirected(request.url, playlist, target)
        response.sendRedirect(localOf(target))
    }

    private suspend fun LocalResponse.sendRedirect(location: String) =
        send(HttpStatusCode.Found.value, listOf(HttpHeaders.Location to location, NO_STORE))

    private companion object {
        // There can be blank lines before "#EXTM3U".
        const val PLAYLIST_START = 1024
        val NO_STORE = HttpHeaders.CacheControl to "no-store"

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
