package com.novage.p2pml.proxy

import io.ktor.http.URLDecodeException
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter

/**
 * An absolute HTTP URL in its two parts: the server has a port for each [origin], and a local URL
 * keeps the [target] (specs/local-server.md, "One port for each origin").
 */
internal class HttpUrl(
    /** The scheme, the host and the port, in one spelling: lower case, with no default port. */
    val origin: String,
    /** The path and the query as written, from the first slash, with no fragment. */
    val target: String,
) {
    override fun toString() = origin + target
}

private val ABSOLUTE =
    Regex("(https?)://([^/?#@]+)((?:[/?][^#]*)?)(?:#.*)?", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("[a-zA-Z][a-zA-Z0-9+.-]*:.*")

/**
 * The parts of [url], or null when it is not an absolute HTTP URL. Also null for one with a user
 * name: an origin has no place for it, so the player keeps such a URL.
 */
internal fun httpUrlOf(url: String): HttpUrl? {
    val (scheme, authority, rest) = ABSOLUTE.matchEntire(url)?.destructured ?: return null
    val defaultPort = if (scheme.equals("https", ignoreCase = true)) ":443" else ":80"
    // An empty port, as in "https://a.example:/", is the default one too.
    val host = authority.lowercase().removeSuffix(defaultPort).removeSuffix(":")
    return HttpUrl(
        "${scheme.lowercase()}://$host",
        if (rest.startsWith("/")) rest else "/$rest",
    )
}

/**
 * The parts of [uri] as a document of [base] writes it, or null when it is not an absolute HTTP one
 * (see [httpUrlOf]). One that starts with "//" is absolute too: it has the scheme of [base].
 */
internal fun absoluteUrlOf(uri: String, base: HttpUrl): HttpUrl? = httpUrlOf(withScheme(uri, base))

private fun withScheme(uri: String, base: HttpUrl): String =
    if (uri.startsWith("//")) base.origin.substringBefore("//") + uri else uri

/**
 * The URL that [uri] is in a document of [base]; null when it is not an HTTP one (see [httpUrlOf]).
 */
internal fun resolve(uri: String, base: HttpUrl): HttpUrl? {
    val path = base.target.substringBefore('?')
    val url =
        when {
            uri.startsWith("//") || SCHEME.matches(uri) -> withScheme(uri, base)
            uri.startsWith("/") -> base.origin + uri
            uri.startsWith("?") -> base.origin + path + uri
            uri.isEmpty() || uri.startsWith("#") -> base.toString()
            else -> base.origin + path.substringBeforeLast('/') + "/" + uri
        }
    return httpUrlOf(url)?.let { HttpUrl(it.origin, withoutDots(it.target)) }
}

// Resolves the "." and ".." segments of the path.
private fun withoutDots(target: String): String {
    val path = target.substringBefore('?')
    val query = target.substring(path.length)
    val kept = ArrayList<String>()
    val segments = path.split('/').drop(1)
    for (segment in segments) {
        when (segment) {
            "." -> {}
            ".." -> kept.removeLastOrNull()
            else -> kept += segment
        }
    }
    // A last "." or ".." names the folder.
    if (segments.last() in DOTS) kept += ""
    return kept.joinToString("/", prefix = "/") + query
}

/**
 * Where a redirect of [url] to [location] leads; null when no local URL can stand for it: another
 * scheme, or one from https to http, which the server does not follow for the player.
 */
internal fun redirectTarget(location: String, url: HttpUrl): HttpUrl? =
    resolve(location, url)?.takeUnless {
        url.origin.startsWith("https:") && it.origin.startsWith("http:")
    }

/** The parts of the query between each "&", as written; one empty part when there is no query. */
internal val HttpUrl.parameters: List<String>
    get() = target.substringAfter('?', "").split('&')

/**
 * The decoded value of the first query parameter [name]; null when there is none, or when it cannot
 * be decoded.
 */
internal fun HttpUrl.parameter(name: String): String? {
    val value = parameters.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
    return try {
        value?.decodeURLQueryComponent()
    } catch (_: URLDecodeException) {
        null
    }
}

/**
 * This URL of a playlist without the parameters that a player adds, also for the server; the others
 * as written.
 */
internal fun HttpUrl.withoutPlayerParameters(): HttpUrl {
    val parameters = this.parameters
    val kept = parameters.filterNot {
        val name = it.substringBefore('=')
        name.startsWith("_HLS_") || name == "CMCD" || name == Steering.PATHWAY
    }
    if (kept.size == parameters.size) return this
    val query = if (kept.isEmpty()) "" else kept.joinToString("&", prefix = "?")
    return HttpUrl(origin, target.substringBefore('?') + query)
}

/**
 * The name of a playlist's URL: equal for the URL in the master and for the player's request of it.
 * It has no parameter that a player adds, and each character that some HTTP clients encode is
 * encoded, whichever of the two forms the URL has. A "+" is as a space, which some players read it
 * as. The parameters are in one order: a player that adds one can write the others again.
 */
internal fun playlistKey(url: HttpUrl): String =
    url.origin +
        encoded(withoutDots(url.target.substringBefore('?')).replace('+', ' ')) +
        url.withoutPlayerParameters()
            .parameters
            .filter { it.isNotEmpty() }
            // Some players write a name with no value in this way.
            .map { parameterKey(if ('=' in it) it else "$it=") }
            .sorted()
            .joinToString("&", "?")

/** A name for a [parameter] of a query, or for a part of one: equal for each way to encode it. */
internal fun parameterKey(parameter: String): String =
    NOT_PLAIN.replace(parameter.replace('+', ' ')) {
        val char =
            if (it.value.length == ESCAPE_LENGTH && it.value[0] == '%')
                it.value.drop(1).hexToInt().toChar()
            else null
        when {
            char == null -> it.value.encodeURLParameter()
            NOT_PLAIN.matches("$char") -> it.value.uppercase()
            else -> "$char"
        }
    }

private fun encoded(text: String): String = buildString {
    for (byte in text.encodeToByteArray()) {
        // A byte that is not ASCII is negative, so its character is not in the range.
        val char = byte.toInt().toChar()
        if (char in PRINTABLE && char !in ENCODED_BY_SOME) append(char)
        else append('%').append(byte.toHexString(HexFormat.UpperCase))
    }
}

// An encoded byte, or characters that can be encoded.
private val NOT_PLAIN = Regex("%[0-9a-fA-F]{2}|%|[^A-Za-z0-9._~%-]+")
private const val ESCAPE_LENGTH = 3
private val DOTS = setOf(".", "..")
private val PRINTABLE = '!'..'~'
private const val ENCODED_BY_SOME = "\"'<>[]\\^`{|}"
