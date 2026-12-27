package com.novage.p2pml.engine

/** Where the engine writes its lines: console, and the report of uncaught JS errors. */
internal fun interface JsLog {
    fun write(level: Level, message: String)

    // The order of p2pml_log_level in native/src/engine.h.
    enum class Level {
        DEBUG,
        INFO,
        WARN,
        ERROR,
    }
}

/** The system's log: logcat, and Apple's unified log. */
internal expect val systemLog: JsLog
