package com.novage.p2pml.engine

import android.util.Log

internal actual val systemLog: JsLog = JsLog { level, message ->
    val priority =
        when (level) {
            JsLog.Level.DEBUG -> Log.DEBUG
            JsLog.Level.INFO -> Log.INFO
            JsLog.Level.WARN -> Log.WARN
            JsLog.Level.ERROR -> Log.ERROR
        }
    Log.println(priority, "P2PML", message)
}
