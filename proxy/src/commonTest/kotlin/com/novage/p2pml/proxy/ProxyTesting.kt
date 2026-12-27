package com.novage.p2pml.proxy

import com.novage.p2pml.core.CoreConfig

/** No prefetch, and no tracker: the core loads only what the player asks for. */
internal fun testConfig() =
    CoreConfig().apply {
        httpDownloadTimeWindow = 0.0
        p2pDownloadTimeWindow = 0.0
        announceTrackers = emptyList()
        swarmId = "proxy-test"
    }

/** The URL that [uri] in the playlist with this URL leads to: a whole URL, or a name beside it. */
internal fun String.sibling(uri: String): String =
    if ("://" in uri) uri else "${substringBefore('?').substringBeforeLast('/')}/$uri"
