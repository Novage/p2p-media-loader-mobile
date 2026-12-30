package com.novage.p2pml.proxy

/** Whether [text] is an HLS playlist, by the core's own rule. */
internal fun isPlaylist(text: String): Boolean =
    text.trimStart { it.isWhitespace() || it == BYTE_ORDER_MARK }.startsWith("#EXTM3U")

/**
 * The URLs of the HLS playlist [text] at [url] that lead to P2P: of segments, and of the playlists
 * that lead to them (specs/local-server.md, "What the server rewrites"). It reads the playlist line
 * by line, only to find these; everything else only the core reads.
 */
internal class PlaylistLinks(private val text: String, private val url: HttpUrl) {
    // A place in the text whose URL gets the local port of its origin.
    private class Edit(val range: IntRange, val url: HttpUrl)

    private val edits = ArrayList<Edit>()
    // A new pathway changes these too: the player cannot add the server's parameter to a real URL.
    private val isSteered = STEERING in text
    private val variables = HashMap<String, String>()
    // From the query of the playlist's URL. Only to find the playlists, never written in the text:
    // players do not all read a query in the same way, such as a "+".
    private val queryVariables = HashMap<String, String>()

    private val foundPlaylists = ArrayList<HttpUrl>()
    private val foundSteering = ArrayList<HttpUrl>()

    /** The variant, audio and video playlists that a master names. */
    val playlists: List<HttpUrl> = foundPlaylists

    /** The steering server that a master names: none or one. */
    val steering: List<HttpUrl> = foundSteering

    init {
        read()
    }

    /** The origins that [rewrite] needs a local one for. */
    val origins: Set<String> = edits.mapTo(LinkedHashSet()) { it.url.origin }

    /**
     * The playlist for the player: each absolute URL of these has the local origin that [localOf]
     * gives for its own. Every other character stays.
     */
    fun rewrite(localOf: (String) -> String): String = buildString {
        var end = 0
        for (edit in edits) {
            append(text, end, edit.range.first)
            append(localOf(edit.url.origin)).append(edit.url.target)
            end = edit.range.last + 1
        }
        append(text, end, text.length)
    }

    private fun read() {
        // The lines with no tag of a master are its variants, and of another playlist, its
        // segments.
        var isMaster = false
        var start = 0
        // Not with a Regex: each of its matches copies the whole text on Android.
        for (line in text.splitToSequence('\n')) {
            val value = line.trim()
            val first = start + line.indexOf(value)
            when {
                value.startsWith(DEFINE) -> define(value)
                value.startsWith(STREAM_INF) -> isMaster = true
                value.startsWith(MEDIA) -> readRendition(value, first)
                value.startsWith(I_FRAMES) && isSteered ->
                    attributesOf(value)["URI"]?.let { linkAttribute(it, first, found = null) }
                value.startsWith(STEERING) ->
                    attributesOf(value)["SERVER-URI"]?.let {
                        linkAttribute(it, first, foundSteering)
                    }
                value.isEmpty() || value.startsWith("#") -> {}
                else ->
                    link(
                        first until first + value.length,
                        value,
                        foundPlaylists.takeIf { isMaster },
                    )
            }
            start += line.length + 1
        }
    }

    // A variable of the playlist's own, or from the query of its URL (QUERYPARAM). Not one from the
    // master (IMPORT): the core does not know it.
    private fun define(line: String) {
        // Its value can use the variables before it.
        val attributes = attributesOf(withValues(line))
        attributes["QUERYPARAM"]?.text()?.let { name ->
            url.parameter(name)?.let { queryVariables[name] = it }
        }
        val name = attributes["NAME"] ?: return
        val value = attributes["VALUE"] ?: return
        variables[name.text()] = value.text()
    }

    private fun readRendition(line: String, start: Int) {
        val attributes = attributesOf(line)
        val isShared = attributes["TYPE"]?.text() in SHARED_TYPES
        if (!isShared && !isSteered) return
        attributes["URI"]?.let { linkAttribute(it, start, foundPlaylists.takeIf { isShared }) }
    }

    // The [uri] of a tag that starts at [start].
    private fun linkAttribute(uri: MatchResult, start: Int, found: MutableList<HttpUrl>?) {
        val written = uri.text()
        // Without the quotes, which are after the name.
        val first = start + uri.range.first + uri.value.lastIndexOf(written)
        link(first until first + written.length, written, found)
    }

    // Adds the whole URL to [found], when the server must know its requests.
    private fun link(range: IntRange, written: String, found: MutableList<HttpUrl>?) {
        val uri = withValues(written)
        found?.let { urls -> resolve(withValues(uri, queryVariables), url)?.let { urls += it } }
        // As the playlist writes it, not as resolved.
        val absolute = absoluteUrlOf(uri, url) ?: return
        // With a variable that only the player knows in its place, there is no origin yet.
        if (!VARIABLE.containsMatchIn(absolute.origin)) edits += Edit(range, absolute)
    }

    private fun withValues(text: String, values: Map<String, String> = variables) =
        VARIABLE.replace(text) { values[it.groupValues[1]] ?: it.value }

    private companion object {
        const val DEFINE = "#EXT-X-DEFINE:"
        const val STREAM_INF = "#EXT-X-STREAM-INF"
        const val I_FRAMES = "#EXT-X-I-FRAME-STREAM-INF:"
        const val MEDIA = "#EXT-X-MEDIA:"
        const val STEERING = "#EXT-X-CONTENT-STEERING:"
        val SHARED_TYPES = setOf("AUDIO", "VIDEO")

        val ATTRIBUTE = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")
        val VARIABLE = Regex("\\{\\$([a-zA-Z0-9_-]+)\\}")

        // The attributes by name, in turn from the tag's colon, so that a text in quotes is never
        // read as one.
        fun attributesOf(line: String): Map<String, MatchResult> =
            ATTRIBUTE.findAll(line, line.indexOf(':') + 1).associateBy { it.groupValues[1] }

        fun MatchResult.text() = groupValues[2].removeSurrounding("\"")
    }
}

internal const val BYTE_ORDER_MARK = '\uFEFF'
