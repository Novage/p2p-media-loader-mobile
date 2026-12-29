package com.novage.p2pml.engine

// What the C engine calls. jni.c finds these interfaces and their methods by name
// (core/consumer-rules.pro).

/** Takes the engine's lines on the engine thread. `level` is a [JsLog.Level]'s ordinal. */
internal fun interface LogSink {
    fun write(level: Int, message: String)
}

/** The platform's HTTP client, on the engine thread (native/src/http.h). */
internal interface HttpSink {
    /** [headers] are names and values, in turn. */
    fun start(id: Int, method: String, url: String, headers: Array<String>)

    fun cancel(id: Int)
}

/**
 * The platform's WebSocket client, on the engine thread (native/src/websocket.h). Text and reasons
 * are UTF-8 bytes: JNI's strings are modified UTF-8.
 */
internal interface WsSink {
    fun open(id: Int, url: String, protocols: Array<String>)

    fun send(id: Int, binary: Boolean, bytes: ByteArray)

    /** [code] is -1 for none. */
    fun close(id: Int, code: Int, reason: ByteArray)

    fun cancel(id: Int)
}

/**
 * The answers of the player bridge, on the engine thread (native/src/player.h): one for each call,
 * the core's events that the platform listens to, and the calls of the platform's functions in the
 * core's settings ([call]). Texts are UTF-8 bytes, as [WsSink]'s text.
 */
internal interface PlayerSink {
    /** The answer of query [id]: JSON. */
    fun value(id: Int, json: ByteArray)

    /**
     * The whole segment of load [id], the bandwidth (bits per second) the core measured, and
     * whether its stream is of the main type.
     */
    fun segment(id: Int, bytes: ByteArray, bandwidth: Double, main: Boolean)

    /** Load [id] failed: the error's [type], such as "failed" or "aborted", and its message. */
    fun fail(id: Int, type: ByteArray, message: ByteArray)

    /** The core's event [name], with its details as [json]. */
    fun coreEvent(name: ByteArray, json: ByteArray)

    /**
     * Calls the platform's [function] (a setting of the core) with its argument as [json]: the
     * answer as JSON, or null for none.
     */
    fun call(function: Int, json: ByteArray): ByteArray?

    /**
     * Calls the platform's async [function] with its argument as [json] and [bytes], with no wait:
     * the platform answers call [id] later, with the bridge's `answer` event.
     */
    fun callAsync(function: Int, id: Int, json: ByteArray, bytes: ByteArray?)
}
