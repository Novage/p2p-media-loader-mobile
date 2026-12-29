package com.novage.p2pml.engine

import kotlinx.coroutines.Runnable

/**
 * The functions of the C engine (`native/src/engine.h`), over JNI on Android and cinterop on Apple
 * platforms. An engine is a handle that [create] returns; [JsEngine] owns it and keeps the rules of
 * engine.h.
 */
// One function for each of the C engine's that Kotlin calls.
@Suppress("TooManyFunctions")
internal expect object NativeEngine {
    /**
     * [userAgent] is `navigator.userAgent`, UTF-8. Throws an `OutOfMemoryError` when the engine
     * cannot be created.
     */
    fun create(userAgent: ByteArray): Long

    /**
     * Blocks until the engine is closed, and writes the engine's lines to [log] meanwhile; the
     * requests of `fetch` go to [http], the sockets of `WebSocket` to [ws], and the answers of the
     * player bridge to [player]. False if the runtime or its globals could not be created, and no
     * close came first.
     */
    fun run(
        engine: Long,
        log: LogSink,
        http: HttpSink,
        ws: WsSink,
        player: PlayerSink,
    ): Boolean

    /** False once the engine is closed, or when out of memory. */
    fun post(engine: Long, task: Runnable): Boolean

    fun close(engine: Long)

    fun free(engine: Long)

    /**
     * Engine thread only. [code] is UTF-8. Throws [JsException] for a JS exception,
     * [JsEngineClosedException] once the engine is closed, and `OutOfMemoryError`.
     */
    fun evaluateScript(engine: Long, code: ByteArray, fileName: String): String

    /**
     * The events of request [id] of `fetch`, from any thread, while [engine] is not freed. False
     * once the engine is closed, or when out of memory. [headers] are names and values, in turn;
     * `bytes` up to `length` are copied.
     */
    // Its parameters are those of p2pml_http_response (native/src/http.h).
    @Suppress("LongParameterList")
    fun httpResponse(
        engine: Long,
        id: Int,
        status: Int,
        statusText: String,
        url: String,
        headers: Array<String>,
    ): Boolean

    fun httpData(engine: Long, id: Int, bytes: ByteArray, length: Int): Boolean

    fun httpEnd(engine: Long, id: Int): Boolean

    fun httpFail(engine: Long, id: Int, message: String): Boolean

    /**
     * The events of socket [id] of `WebSocket`, as [httpResponse]'s (native/src/websocket.h).
     * [protocol] and [extensions] are ASCII.
     */
    fun wsOpen(engine: Long, id: Int, protocol: String, extensions: String): Boolean

    /** [bytes] are UTF-8 text unless [binary]. */
    fun wsMessage(engine: Long, id: Int, binary: Boolean, bytes: ByteArray): Boolean

    /** [reason] is UTF-8. */
    // Its parameters are those of p2pml_ws_close (native/src/websocket.h).
    @Suppress("LongParameterList")
    fun wsClose(
        engine: Long,
        id: Int,
        code: Int,
        reason: ByteArray,
        wasClean: Boolean,
        failed: Boolean,
    ): Boolean

    /**
     * Engine thread only, in a task: gives event [name] of call [id] (a query or a load; 0 for an
     * event with no answer) to the player bridge (native/src/player.h), with its [texts], UTF-8 or
     * null for none, and then [data] as a Uint8Array when it is not null. False when JS did not
     * take it. Throws an `OutOfMemoryError`.
     */
    fun playerEvent(
        engine: Long,
        name: String,
        id: Int,
        texts: Array<ByteArray?>,
        data: ByteArray?,
    ): Boolean

    /**
     * Whether this process has the client's end of the loopback connection from [clientPort] to
     * [serverPort] (`native/src/peer.h`). It needs no engine. Any thread.
     */
    fun isOwnConnection(serverPort: Int, clientPort: Int): Boolean
}
