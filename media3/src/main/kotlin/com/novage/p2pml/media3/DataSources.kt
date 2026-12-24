package com.novage.p2pml.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import com.novage.p2pml.core.ByteRange
import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreRequestError
import com.novage.p2pml.core.ProcessedManifest
import java.io.ByteArrayInputStream

/** A playlist as it came: its URL after redirects, the URL asked for when it differs, its text. */
internal class Playlist(val url: String, val requestedUrl: String?, val text: String)

/** Gives [playlist] to the core: see [Core.processManifest]. */
internal suspend fun Core.processManifest(playlist: Playlist): ProcessedManifest? =
    processManifest(playlist.url, playlist.requestedUrl, playlist.text)

/** The response to a DASH `SegmentBase` index request: its URL, its range, its bytes. */
internal class SegmentIndex(val url: String, val range: ByteRange, val data: ByteArray)

/** Gives [index] to the core: see [Core.processSegmentIndex]. */
internal suspend fun Core.processSegmentIndex(index: SegmentIndex): ProcessedManifest? =
    processSegmentIndex(index.url, index.range, index.data)

/** A `SegmentBase` index that a DASH manifest names: its media file, and its place in it. */
internal class IndexRequest(
    private val url: String,
    private val start: Long,
    private val length: Long,
) {
    /** Whether request [url] of [range] holds this index, whose length Media3 always knows. */
    fun isIn(url: String, range: ByteRange): Boolean =
        url == this.url && range.start <= start && range.end >= start + length - 1
}

/**
 * The indexes that Media3 loads for [manifest]: the index of each `SegmentBase` representation that
 * has one, at each of its base URLs, of which Media3 picks one.
 */
@OptIn(UnstableApi::class)
internal fun indexesOf(manifest: DashManifest): List<IndexRequest> =
    (0 until manifest.periodCount)
        .flatMap { manifest.getPeriod(it).adaptationSets }
        .flatMap { it.representations }
        .flatMap { representation ->
            val index = representation.indexUri ?: return@flatMap emptyList()
            representation.baseUrls.map {
                IndexRequest(index.resolveUriString(it.url), index.start, index.length)
            }
        }

/**
 * What the data sources of one media source know of it (`Media3P2PEngine`'s sources): whether it
 * has the core, which only then gets its playlists and loads its segments, and where its playlists
 * go.
 */
internal interface SourceLink {
    val isServed: Boolean

    /**
     * Keeps [playlist] as [key] for the source's hand-over: the URL that the player asked for (with
     * no blocking reload parameters), or one key for a DASH source's MPD, which replaces the last.
     */
    fun keep(key: String, playlist: Playlist)

    /**
     * Whether request [url] of [range] is for a `SegmentBase` index of the source's DASH manifest,
     * as Media3 parsed it: a range that holds the index counts, as Media3 loads the init segment
     * and the index in one request. False for an HLS source.
     */
    fun isIndex(url: String, range: ByteRange): Boolean

    /** Keeps [index] for the source's hand-over: Media3 loads an index once for each period. */
    fun keep(index: SegmentIndex)

    /** What the core made of a playlist or an index of the source. */
    fun onManifest(manifest: ProcessedManifest)
}

/**
 * The data sources of one HLS source: the playlists go through [ManifestDataSource], the segments
 * through [SegmentDataSource], and every other request to [upstream] untouched (a whitelist, as the
 * web adapters'), such as keys and steering manifests.
 */
@OptIn(UnstableApi::class)
internal class P2pHlsDataSourceFactory(
    private val core: Core,
    private val upstream: DataSource.Factory,
    private val link: SourceLink,
) : HlsDataSourceFactory {
    override fun createDataSource(dataType: Int): DataSource =
        when (dataType) {
            C.DATA_TYPE_MANIFEST -> ManifestDataSource(core, upstream.createDataSource(), link)
            C.DATA_TYPE_MEDIA -> SegmentDataSource(core, upstream.createDataSource(), link)
            else -> upstream.createDataSource()
        }
}

/**
 * The data sources of one DASH source's chunks: see [DashChunkDataSource]. Its manifests go through
 * [ManifestDataSource].
 */
@OptIn(UnstableApi::class)
internal class P2pDashChunkDataSourceFactory(
    private val core: Core,
    private val upstream: DataSource.Factory,
    private val link: SourceLink,
) : DataSource.Factory {
    override fun createDataSource(): DataSource {
        val segments = SegmentDataSource(core, upstream.createDataSource(), link)
        return DashChunkDataSource(core, upstream.createDataSource(), link, segments)
    }
}

/**
 * Loads a playlist through [upstream], keeps it in its source ([link]), and gives it to the core
 * when the source has it, as HLS.js's engine does: with its URL after redirects, which its URIs
 * resolve against, and the URL that the player asked for. The link gets what the core made of it.
 * Media3 reports no transfer of a playlist to its bandwidth meter, so neither does this.
 *
 * For a DASH source ([isDash]), the source keeps one MPD, the latest: an MPD describes the whole
 * presentation, and its URL can change at each refresh (a `Location` with a token). Media3 also
 * loads the time of the MPD's `UTCTiming` through this data source; a text that is not an MPD is
 * not kept, and the core does not get it.
 */
@OptIn(UnstableApi::class)
internal class ManifestDataSource(
    private val core: Core,
    private val upstream: DataSource,
    private val link: SourceLink,
    private val isDash: Boolean = false,
) : DataSource {
    private var response: Response? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val request = dataSpec.withoutDeltaUpdate()
        val response = readWhole(upstream, request)
        val uri = response.uri
        val url = uri.toString()
        val asked = request.uri.toString()
        val text = String(response.bytes, Charsets.UTF_8)
        val playlist = Playlist(url, asked.takeIf { it != url }, text)
        // Media3 interrupts the thread of a load that it cancels, as at a source's release. The
        // core loads over HTTP only, so a local playlist (a file, an asset) is not for it.
        val isManifest = !isDash || isMpd(text)
        if (
            !Thread.currentThread().isInterrupted &&
                uri.scheme?.lowercase() in HTTP_SCHEMES &&
                isManifest
        ) {
            // Kept before the check: a hand-over that starts after the check has it. Each blocking
            // reload of LL-HLS asks for a new `_HLS_msn` and `_HLS_part`: one key keeps the latest.
            val key = if (isDash) DASH_KEY else request.uri.without(BLOCKING_RELOAD).toString()
            link.keep(key, playlist)
            if (link.isServed) blocking { core.processManifest(playlist) }?.let(link::onManifest)
        }
        this.response = response
        return response.bytes.size.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(response).data.readAsDataSource(buffer, offset, length)

    override fun getUri(): Uri? = response?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = response?.headers.orEmpty()

    override fun close() {
        response = null
    }
}

/**
 * Loads a segment through the core when its source has the core ([link]) and the core knows it, and
 * else through [upstream], as the web adapters' segment loaders.
 *
 * The engine's bandwidth meter gets the core's bandwidth for a segment from the core. Other
 * listeners see the transfer from the start of the core's wait. Not
 * [androidx.media3.datasource.BaseDataSource]: its listeners cannot reach [upstream], which reports
 * its own transfers.
 */
@OptIn(UnstableApi::class)
internal class SegmentDataSource(
    private val core: Core,
    private val upstream: DataSource,
    private val link: SourceLink,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    // The meter's listeners, which take the core's bandwidth for its segments in place of the
    // clock.
    private val meters = mutableListOf<CoreBandwidthMeter.CoreTransferListener>()
    // The open request when it goes through the core.
    private var coreSpec: DataSpec? = null
    private var data: ByteArrayInputStream? = null
    private var upstreamOpen = false

    override fun addTransferListener(transferListener: TransferListener) {
        if (transferListener is CoreBandwidthMeter.CoreTransferListener) {
            meters += transferListener
        } else {
            listeners += transferListener
        }
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val range = dataSpec.byteRange()
        // Media3 resumes a segment (a position with no length) only after a read fails. Only
        // upstream can fail in a read: the core gives the whole segment in open.
        val resumed = range == null && dataSpec.position != 0L
        val bytes =
            if (resumed || !link.isServed || !blocking { core.isSegmentLoadable(url, range) }) null
            else loadThroughCore(dataSpec, url, range)
        if (bytes == null) {
            upstreamOpen = true
            return upstream.open(dataSpec)
        }
        data = ByteArrayInputStream(bytes)
        return bytes.size.toLong()
    }

    /**
     * The segment from the core, or null when the core failed or aborted it. Upstream can have what
     * the core does not, such as the app's request headers: a failure costs P2P for this request,
     * not the playback. The core keeps one load for each stream type, and aborts the open one when
     * Media3 loads two renditions of one type at once, such as two audio renditions.
     */
    private fun loadThroughCore(dataSpec: DataSpec, url: String, range: ByteRange?): ByteArray? {
        coreSpec = dataSpec
        for (listener in listeners) listener.onTransferInitializing(this, dataSpec, IS_NETWORK)
        for (listener in listeners) listener.onTransferStart(this, dataSpec, IS_NETWORK)
        return try {
            val response = blocking { core.loadSegment(url, range) }
            for (meter in meters) meter.onCoreSegment(response.bandwidth, response.streamType)
            response.data
        } catch (_: CoreRequestError) {
            endCoreTransfer()
            null
        }
    }

    private fun endCoreTransfer() {
        coreSpec?.let { spec ->
            coreSpec = null
            data = null
            for (listener in listeners) listener.onTransferEnd(this, spec, IS_NETWORK)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (upstreamOpen) return upstream.read(buffer, offset, length)
        val count = checkNotNull(data).readAsDataSource(buffer, offset, length)
        if (count > 0) {
            val spec = checkNotNull(coreSpec)
            for (listener in listeners) listener.onBytesTransferred(this, spec, IS_NETWORK, count)
        }
        return count
    }

    override fun getUri(): Uri? = if (upstreamOpen) upstream.uri else coreSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (upstreamOpen) upstream.responseHeaders else emptyMap()

    // Media3 closes a data source also after a failed open.
    override fun close() {
        if (upstreamOpen) {
            upstreamOpen = false
            upstream.close()
        }
        endCoreTransfer()
    }

    private companion object {
        // The core loads over the network, from peers and over HTTP.
        const val IS_NETWORK = true
    }
}

/**
 * The data source of a DASH source's chunks. A `SegmentBase` index request ([SourceLink.isIndex])
 * loads whole through [upstream]; the source keeps it, the core gets it when the source has the
 * core, as the web adapters give it, and Media3 gets the same bytes. Every other request goes to
 * [segments]: the media segments that the core knows through the core, the rest, such as the init
 * segments, through upstream.
 */
@OptIn(UnstableApi::class)
internal class DashChunkDataSource(
    private val core: Core,
    private val upstream: DataSource,
    private val link: SourceLink,
    private val segments: DataSource,
) : DataSource {
    // The open index, from memory; null when the request went to segments.
    private var response: Response? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
        segments.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val range = dataSpec.byteRange()
        // As a playlist, a local index (a file, an asset) is not for the core.
        val local = dataSpec.uri.scheme?.lowercase() !in HTTP_SCHEMES
        if (range == null || local || !link.isIndex(url, range)) return segments.open(dataSpec)
        val response = readWhole(upstream, dataSpec)
        // As a playlist: kept before the check, and not after the source's release.
        if (!Thread.currentThread().isInterrupted) {
            val index = SegmentIndex(url, range, response.bytes)
            link.keep(index)
            if (link.isServed) blocking { core.processSegmentIndex(index) }?.let(link::onManifest)
        }
        this.response = response
        return response.bytes.size.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        response?.data?.readAsDataSource(buffer, offset, length)
            ?: segments.read(buffer, offset, length)

    override fun getUri(): Uri? = response?.uri ?: segments.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        response?.headers ?: segments.responseHeaders

    override fun close() {
        if (response == null) segments.close()
        response = null
    }
}

/**
 * A whole response: its URI after redirects, its headers, its bytes, and the stream that a data
 * source reads them from.
 */
private class Response(val uri: Uri, val headers: Map<String, List<String>>, val bytes: ByteArray) {
    val data = ByteArrayInputStream(bytes)
}

/**
 * Reads the response to [request] whole from [upstream], and closes it. As Media3's own manifest
 * loads, an error of the close does not fail the load.
 */
@OptIn(UnstableApi::class)
private fun readWhole(upstream: DataSource, request: DataSpec): Response =
    try {
        upstream.open(request)
        // Before the close, after which a data source can give the URI that was asked for.
        val uri = upstream.uri ?: request.uri
        Response(uri, upstream.responseHeaders, DataSourceUtil.readToEnd(upstream))
    } finally {
        DataSourceUtil.closeQuietly(upstream)
    }

/** The request's byte range, or null for a request with no length. */
@OptIn(UnstableApi::class)
internal fun DataSpec.byteRange(): ByteRange? =
    if (length == C.LENGTH_UNSET.toLong()) null else ByteRange(position, position + length - 1)

private val HTTP_SCHEMES = setOf("http", "https")

// The key of a DASH source's one kept MPD.
private const val DASH_KEY = "mpd"

/** Whether [text] is an MPD, by the core's own rule: an `MPD` element in its first 2 KB. */
private fun isMpd(text: String): Boolean = MPD_ELEMENT.containsMatchIn(text.take(MPD_SNIFF_CHARS))

private val MPD_ELEMENT = Regex("<MPD[\\s>]")
private const val MPD_SNIFF_CHARS = 2048

/**
 * Keeps in [indexes], by URL and range, the indexes that one of [requests] holds: an index of a
 * representation or a period that left the source's DASH manifest is not for the core again.
 */
internal fun retainIndexesOf(
    indexes: MutableMap<Pair<String, ByteRange>, SegmentIndex>,
    requests: List<IndexRequest>,
) {
    indexes.keys.retainAll { (url, range) -> requests.any { it.isIn(url, range) } }
}

// The query parameters of an LL-HLS blocking reload.
private val BLOCKING_RELOAD = setOf("_HLS_msn", "_HLS_part")

// The query parameter of an HLS delta update.
private val DELTA_UPDATE = setOf("_HLS_skip")

/**
 * The request without `_HLS_skip`. Media3 asks for a delta update when the server offers one, and
 * the core reads a playlist as a whole one: it would number the segments of a delta wrongly. The
 * server then sends the whole playlist, which Media3 also takes. The other parameters stay as they
 * are written, as a signed URL needs.
 */
@OptIn(UnstableApi::class)
private fun DataSpec.withoutDeltaUpdate(): DataSpec {
    val whole = uri.without(DELTA_UPDATE)
    return if (whole === uri) this else buildUpon().setUri(whole).build()
}

/** The URI without the query parameters [names], or this URI when it has none of them. */
private fun Uri.without(names: Set<String>): Uri {
    val params = encodedQuery?.split('&').orEmpty()
    val kept = params.filterNot { it.substringBefore('=') in names }
    if (kept.size == params.size) return this
    return buildUpon().encodedQuery(kept.joinToString("&").ifEmpty { null }).build()
}

/**
 * Reads as `DataSource.read`: the count, or the end ([ByteArrayInputStream]'s -1 is
 * `C.RESULT_END_OF_INPUT`). A read of no bytes gives 0, also at the end.
 */
private fun ByteArrayInputStream.readAsDataSource(buffer: ByteArray, offset: Int, length: Int) =
    if (length == 0) 0 else read(buffer, offset, length)
