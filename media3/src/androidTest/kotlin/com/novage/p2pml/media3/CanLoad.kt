package com.novage.p2pml.media3

import com.novage.p2pml.core.ByteRange
import com.novage.p2pml.core.Core

/** [Core.isSegmentLoadable], for a test's thread. */
internal fun Core.canLoad(url: String, byteRange: ByteRange? = null): Boolean = blocking {
    isSegmentLoadable(url, byteRange)
}
