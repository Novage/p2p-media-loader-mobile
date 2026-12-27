package com.novage.p2pml.engine

import platform.Foundation.NSLog

internal actual val systemLog: JsLog = JsLog { level, message ->
    // The message is the format: NSLog takes no Kotlin string as an argument of one.
    NSLog("P2PML $level: ${message.replace("%", "%%")}")
}
