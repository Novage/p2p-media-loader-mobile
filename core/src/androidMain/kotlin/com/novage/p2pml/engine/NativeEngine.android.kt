package com.novage.p2pml.engine

/** The JNI functions of `native/src/jni.c`. */
@Suppress("TooManyFunctions", "LongParameterList") // As the common declaration.
internal actual object NativeEngine {
    init {
        System.loadLibrary("p2pml")
    }

    @JvmStatic actual external fun create(userAgent: ByteArray): Long

    @JvmStatic
    actual external fun run(
        engine: Long,
        log: LogSink,
        http: HttpSink,
        ws: WsSink,
        player: PlayerSink,
    ): Boolean

    @JvmStatic actual external fun post(engine: Long, task: Runnable): Boolean

    @JvmStatic actual external fun close(engine: Long)

    @JvmStatic actual external fun free(engine: Long)

    @JvmStatic
    actual external fun evaluateScript(engine: Long, code: ByteArray, fileName: String): String

    @JvmStatic
    actual external fun httpResponse(
        engine: Long,
        id: Int,
        status: Int,
        statusText: String,
        url: String,
        headers: Array<String>,
    ): Boolean

    @JvmStatic
    actual external fun httpData(engine: Long, id: Int, bytes: ByteArray, length: Int): Boolean

    @JvmStatic actual external fun httpEnd(engine: Long, id: Int): Boolean

    @JvmStatic actual external fun httpFail(engine: Long, id: Int, message: String): Boolean

    @JvmStatic
    actual external fun wsOpen(engine: Long, id: Int, protocol: String, extensions: String): Boolean

    @JvmStatic
    actual external fun wsMessage(engine: Long, id: Int, binary: Boolean, bytes: ByteArray): Boolean

    @JvmStatic
    actual external fun wsClose(
        engine: Long,
        id: Int,
        code: Int,
        reason: ByteArray,
        wasClean: Boolean,
        failed: Boolean,
    ): Boolean

    @JvmStatic
    actual external fun playerEvent(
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
    @JvmStatic external fun isOwnConnection(serverPort: Int, clientPort: Int): Boolean
}
