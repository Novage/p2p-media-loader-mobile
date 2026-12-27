package com.novage.p2pml.proxy

import platform.Foundation.NSNotificationCenter

// By its name, not with UIKit: so macOS, which has no UIKit, compiles and tests it too.
internal const val APP_RETURN = "UIApplicationWillEnterForegroundNotification"

internal actual fun onAppReturn(action: () -> Unit): AutoCloseable {
    val center = NSNotificationCenter.defaultCenter
    val observer = center.addObserverForName(APP_RETURN, null, null) { action() }
    return AutoCloseable { center.removeObserver(observer) }
}
