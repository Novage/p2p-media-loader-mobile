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
    // By its key: the URL before its redirects.
    private val servers = HashMap<String, HttpUrl>()
    // By the pathway's ID.
    private val clones = HashMap<String?, Clone>()
    // The pathways that stay as they are, and the ones made from them: those with whole URLs, whose
    // host would get the parameter and can refuse a signed URL with it, and those with no correct
    // host.
    private val whole = HashSet<String?>()

    /** The player can ask [url] for a steering manifest. */
    fun add(url: HttpUrl) {
        synchronized(lock) { servers[playlistKey(url)] = url }
    }

    /** A request for [url], of a steering server or not, leads the player to [target]. */
    fun redirected(url: HttpUrl, target: HttpUrl) {
        synchronized(lock) {
            servers[playlistKey(url)]?.let { servers[playlistKey(target)] = it }
        }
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
        val manifest = manifestOf(text) ?: return null
        val changed = manifest.toMutableMap()
        manifest[RELOAD_URI]?.text()?.let { uri ->
            // Players resolve it to the URL before the redirects, or to the one after them.
            val first = synchronized(lock) { servers[playlistKey(url)] }
            for (base in setOfNotNull(url, first)) resolve(uri, base)?.let(::add)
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
        val hasUrls = URLS.any { !(replacement[it] as? JsonObject).isNullOrEmpty() }
        val isWhole = hasUrls || host != null && !CORRECT_HOST.matches(host)
        return synchronized(lock) {
            if (id in whole || isWhole || baseId in whole) {
                // Players keep the first definition of a pathway, also when a later one is of the
                // other kind.
                if (id !in clones) whole += id
                return false
            }
            // Also one that changes nothing: another one can be made from it.
            val base = clones[baseId]
            clones[id] = Clone(host ?: base?.host, base?.parameters.orEmpty() + parameters)
            host != null || parameters.isNotEmpty()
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
        val host = clone.host ?: authority
        // For a host with no port, the one of the URL stays.
        val port = if (PORT in host) "" else PORT.find(authority)?.value.orEmpty()
        val names = (clone.parameters.keys + PATHWAY).map { parameterKey(it.encodeURLParameter()) }
        val kept = url.parameters.filterNot { parameterKey(it.substringBefore('=')) in names }
        val added =
            clone.parameters.entries
                .sortedBy { it.key }
                .map { (name, value) ->
                    "${name.encodeURLParameter()}=${value.encodeURLParameter()}"
                }
        val all = (kept + added).joinToString("&")
        val target = url.target.substringBefore('?') + if (all.isEmpty()) "" else "?$all"
        return httpUrlOf("$scheme://$host$port$target")
    }

    companion object {
        /** The parameter that the player adds to the URLs of a new pathway: its ID. */
        const val PATHWAY = "p2pml-pathway"

        private const val RELOAD_URI = "RELOAD-URI"
        private const val CLONES = "PATHWAY-CLONES"
        private const val REPLACEMENT = "URI-REPLACEMENT"
        private const val HOST = "HOST"
        private const val PARAMS = "PARAMS"
        private val URLS = setOf("PER-VARIANT-URIS", "PER-RENDITION-URIS")
        private val CORRECT_HOST = Regex("[^/?#@]+")
        private val PORT = Regex(":\\d+$")

        private fun manifestOf(text: String): JsonObject? =
            try {
                if (isTooDeep(text)) null
                else Json.parseToJsonElement(text.removePrefix("$BYTE_ORDER_MARK")) as? JsonObject
            } catch (_: SerializationException) {
                null
            }

        // A correct manifest has far less.
        private const val MAX_DEPTH = 100

        /**
         * Whether the lists and objects of [json] can be too deep for the parser, which calls
         * itself for each level: a server could use up the stack, and that ends an app on Apple
         * platforms.
         */
        private fun isTooDeep(json: String): Boolean {
            var depth = 0
            var isInString = false
            var isEscaped = false
            for (char in json) {
                when {
                    isEscaped -> isEscaped = false
                    char == '\\' -> isEscaped = true
                    char == '"' -> isInString = !isInString
                    isInString -> {}
                    char == '[' || char == '{' -> if (++depth > MAX_DEPTH) return true
                    // Not at a ']': in a text that is not correct, such as [1][1], the parser takes
                    // the second list for a part of the first one.
                    char == '}' -> depth--
                }
            }
            return false
        }

        private fun JsonElement.text() = (this as? JsonPrimitive)?.contentOrNull
    }
}
