@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.proxy

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import platform.CFNetwork.CFNetworkCopyProxiesForURL
import platform.CFNetwork.CFNetworkCopySystemProxySettings
import platform.CFNetwork.kCFProxyTypeKey
import platform.CFNetwork.kCFProxyTypeNone
import platform.CoreFoundation.CFArrayGetCount
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCompare
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFCompareEqualTo
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSURL

/** Apple's clients have no rule for localhost: a proxy of the settings takes it too. */
internal actual fun isLocalhostReachable(): Boolean {
    val settings = CFNetworkCopySystemProxySettings() ?: return true
    return isLocalhostDirect(settings).also { CFRelease(settings) }
}

/**
 * Whether a request to 127.0.0.1 uses no proxy of [settings]. With a script that chooses the proxy,
 * it is not known: false.
 */
internal fun isLocalhostDirect(settings: CFDictionaryRef): Boolean {
    val url = CFBridgingRetain(NSURL(string = "http://127.0.0.1/"))
    val proxies = CFNetworkCopyProxiesForURL(url?.reinterpret(), settings)
    CFRelease(url)
    if (proxies == null) return true
    val first: CFDictionaryRef? =
        if (CFArrayGetCount(proxies) > 0) CFArrayGetValueAtIndex(proxies, 0)?.reinterpret()
        else null
    val type: CFStringRef? = first?.let { CFDictionaryGetValue(it, kCFProxyTypeKey)?.reinterpret() }
    val isDirect = type == null || CFStringCompare(type, kCFProxyTypeNone, 0u) == kCFCompareEqualTo
    CFRelease(proxies)
    return isDirect
}
