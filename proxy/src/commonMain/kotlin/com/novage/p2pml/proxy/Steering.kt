package com.novage.p2pml.proxy

import io.ktor.http.encodeURLParameter
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The content steering of one stream (specs/local-server.md, "Content steering"): the steering
 * servers, and the pathways that they make from others, which can be on a host that no playlist
 * names. Any thread.
 */
internal class Steering {
    // What a new pathway changes in the URLs of the one that it is made from.
    private class Clone(val host: String?, val parameters: Map<String, String>)

    private val lock = SynchronizedObject()
    private val servers = HashSet<String>()
    // By the pathway's ID.
    private val clones = HashMap<String?, Clone>()
    // The pathways that have whole URLs, and the ones made from them. The parameter would go to
    // the real host, which can refuse a signed URL with it.
    private val whole = HashSet<String?>()

    /** The player can ask [url] for a steering manifest. */
    fun add(url: HttpUrl) {
        synchronized(lock) { servers += playlistKey(url) }
    }

    fun isServer(url: HttpUrl): Boolean {
        val key = playlistKey(url)
        return synchronized(lock) { key in servers }
    }

    /**
     * The steering manifest [text] of [url] for the player, or null when it is not one. The player
     * puts the host of a new pathway in a local URL, whose port is not of that host. So the pathway
     * gets a parameter in place of its host: [targetOf] then gives the real URL.
     */
    suspend fun manifestForPlayer(
        text: String,
        url: HttpUrl,
        localOf: suspend (HttpUrl) -> String,
    ): String? {
        val manifest =
            try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        val changed = manifest.toMutableMap()
        manifest[RELOAD_URI]?.text()?.let { uri ->
            resolve(uri, url)?.let(::add)
            absoluteUrlOf(uri, url)?.let { changed[RELOAD_URI] = JsonPrimitive(localOf(it)) }
        }
        (manifest[CLONES] as? JsonArray)?.let { clones ->
            changed[CLONES] = JsonArray(clones.map { (it as? JsonObject)?.let(::forPlayer) ?: it })
        }
        return JsonObject(changed).toString()
    }

    // Keeps the pathway, and gives it with the parameter; as it is when nothing in it needs that.
    private fun forPlayer(pathway: JsonObject): JsonObject {
        val id = pathway["ID"]?.text()
        val replacement = pathway[REPLACEMENT] as? JsonObject
        val base = pathway["BASE-ID"]?.text()
        if (id == null || replacement == null || !keep(id, base, replacement)) return pathway
        val given = JsonObject(mapOf(PATHWAY to JsonPrimitive(id)))
        return JsonObject(
            pathway + (REPLACEMENT to JsonObject(replacement - HOST + (PARAMS to given)))
        )
    }

    // False when the player must get the pathway [id] as it is.
    private fun keep(id: String, baseId: String?, replacement: JsonObject): Boolean {
        val host = replacement[HOST]?.text()
        val parameters = HashMap<String, String>()
        for ((name, value) in (replacement[PARAMS] as? JsonObject).orEmpty()) {
            value.text()?.let { parameters[name] = it }
        }
        val isCorrect = host == null || httpUrlOf("http://$host")?.target == "/"
        val hasUrls = PER_VARIANT in replacement || PER_RENDITION in replacement
        return synchronized(lock) {
            if (hasUrls || baseId in whole) whole += id
            val isNew = id !in whole && isCorrect && (host != null || parameters.isNotEmpty())
            if (isNew) {
                val base = clones[baseId]
                clones[id] = Clone(host ?: base?.host, base?.parameters.orEmpty() + parameters)
            }
            isNew
        }
    }

    /**
     * The real URL of a request for a pathway that a steering server made, or null for any other
     * request. Only for a pathway of this stream: else a web page of the app could name a host, and
     * get the headers that the app gives.
     */
    fun targetOf(url: HttpUrl): HttpUrl? {
        val id = url.parameter(PATHWAY)
        val clone = synchronized(lock) { clones[id] } ?: return null
        val (scheme, authority) = url.origin.split("://")
        // A host has no port: the one of the URL stays.
        val host =
            clone.host?.let { if (PORT in it) it else it + PORT.find(authority)?.value.orEmpty() }
        val query = url.target.substringAfter('?').split('&')
        val names = clone.parameters.keys + PATHWAY
        val kept = query.filterNot { it.substringBefore('=') in names }
        val added =
            clone.parameters.entries
                .sortedBy { it.key }
                .map { (name, value) ->
                    "${name.encodeURLParameter()}=${value.encodeURLParameter()}"
                }
        val all = (kept + added).joinToString("&")
        val target = url.target.substringBefore('?') + if (all.isEmpty()) "" else "?$all"
        return httpUrlOf("$scheme://${host ?: authority}$target")
    }

    companion object {
        /** The parameter that the player adds to the URLs of a new pathway: its ID. */
        const val PATHWAY = "p2pml-pathway"

        private const val RELOAD_URI = "RELOAD-URI"
        private const val CLONES = "PATHWAY-CLONES"
        private const val REPLACEMENT = "URI-REPLACEMENT"
        private const val HOST = "HOST"
        private const val PARAMS = "PARAMS"
        private const val PER_VARIANT = "PER-VARIANT-URIS"
        private const val PER_RENDITION = "PER-RENDITION-URIS"
        private val PORT = Regex(":\\d+$")

        private fun JsonElement.text() = (this as? JsonPrimitive)?.contentOrNull
    }
}
