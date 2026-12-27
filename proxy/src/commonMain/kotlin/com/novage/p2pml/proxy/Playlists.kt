package com.novage.p2pml.proxy

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The playlists of one stream, by which the server knows a request for one from its URL
 * (specs/local-server.md, "Which requests are for a playlist"): [first], and the ones that the
 * master names ([add]). Any thread.
 */
internal class Playlists(first: HttpUrl) {
    /** A playlist that the player asks for; [requestedUrl] is its URL before the redirects. */
    class Request(val requestedUrl: HttpUrl?)

    // A playlist that redirects: the URL that the player asked for first, and the latest one that
    // it leads to.
    private class Redirect(val from: HttpUrl, val to: String)

    private val lock = SynchronizedObject()
    private val known = hashSetOf(playlistKey(first))
    // One for each playlist, by its key.
    private val redirects = HashMap<String, Redirect>()

    fun add(playlists: List<HttpUrl>) {
        synchronized(lock) { playlists.mapTo(known, ::playlistKey) }
    }

    /** The request for [url], or null when it is not for a playlist of the stream. */
    fun requestOf(url: HttpUrl): Request? {
        val key = playlistKey(url)
        return synchronized(lock) {
            if (key in known) Request(null)
            else redirects.values.find { it.to == key }?.let { Request(it.from) }
        }
    }

    /** The playlist of [request], for [url], leads the player to [target]. */
    fun redirected(url: HttpUrl, request: Request, target: HttpUrl) {
        val from = request.requestedUrl ?: url
        val to = playlistKey(target)
        synchronized(lock) {
            // Two playlists can lead to one place, such as in a break: the latest one is played.
            redirects.values.removeAll { it.to == to }
            redirects[playlistKey(from)] = Redirect(from, to)
        }
    }
}
