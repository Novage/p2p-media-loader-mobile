@file:OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)

package com.novage.p2pml.engine

import cnames.structs.p2pml_engine
import com.novage.p2pml.cinterop.P2PML_CHANNEL_MAX_ARGS
import com.novage.p2pml.cinterop.p2pml_arg
import com.novage.p2pml.cinterop.p2pml_arg_type
import com.novage.p2pml.cinterop.p2pml_engine_close
import com.novage.p2pml.cinterop.p2pml_engine_eval
import com.novage.p2pml.cinterop.p2pml_engine_free
import com.novage.p2pml.cinterop.p2pml_engine_new
import com.novage.p2pml.cinterop.p2pml_engine_post
import com.novage.p2pml.cinterop.p2pml_engine_run
import com.novage.p2pml.cinterop.p2pml_eval_result
import com.novage.p2pml.cinterop.p2pml_eval_result_free
import com.novage.p2pml.cinterop.p2pml_http_client
import com.novage.p2pml.cinterop.p2pml_http_data
import com.novage.p2pml.cinterop.p2pml_http_end
import com.novage.p2pml.cinterop.p2pml_http_fail
import com.novage.p2pml.cinterop.p2pml_http_response
import com.novage.p2pml.cinterop.p2pml_is_own_connection
import com.novage.p2pml.cinterop.p2pml_player_client
import com.novage.p2pml.cinterop.p2pml_player_event
import com.novage.p2pml.cinterop.p2pml_ws_client
import com.novage.p2pml.cinterop.p2pml_ws_close
import com.novage.p2pml.cinterop.p2pml_ws_message
import com.novage.p2pml.cinterop.p2pml_ws_open
import kotlin.native.concurrent.ThreadLocal
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toCStringArray
import kotlinx.cinterop.toKString
import kotlinx.cinterop.toLong
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Runnable
import platform.posix.free
import platform.posix.malloc
import platform.posix.memcpy
import platform.posix.size_t

/** The C engine over cinterop: jni.c for Apple platforms, with the same rules. */
@Suppress("TooManyFunctions", "LongParameterList") // As the common declaration.
internal actual object NativeEngine {
    actual fun create(userAgent: ByteArray): Long =
        (p2pml_engine_new(userAgent.decodeToString()) ?: throw outOfMemory()).toLong()

    actual fun run(
        engine: Long,
        log: LogSink,
        http: HttpSink,
        ws: WsSink,
        player: PlayerSink,
    ): Boolean {
        val run = EngineRun(engineOf(engine), log, http, ws, player)
        current = run
        try {
            val ran = memScoped {
                p2pml_engine_run(
                    run.engine,
                    staticCFunction { _, level, message ->
                        inKotlin { this.log.write(level.ordinal, message!!.cesu8ToKString()) }
                    },
                    null,
                    httpClient(),
                    wsClient(),
                    playerClient(),
                )
            }
            run.thrown?.let { throw it }
            return ran
        } finally {
            current = null
        }
    }

    actual fun post(engine: Long, task: Runnable): Boolean {
        val ref = StableRef.create(task)
        val posted =
            p2pml_engine_post(
                engineOf(engine),
                staticCFunction { _, data ->
                    val posted = data!!.asStableRef<Runnable>()
                    inKotlin { posted.get().run() }
                    posted.dispose()
                },
                staticCFunction { data -> data!!.asStableRef<Runnable>().dispose() },
                ref.asCPointer(),
            )
        if (!posted) ref.dispose()
        return posted
    }

    actual fun close(engine: Long) = p2pml_engine_close(engineOf(engine))

    actual fun free(engine: Long) = p2pml_engine_free(engineOf(engine))

    actual fun evaluateScript(engine: Long, code: ByteArray, fileName: String): String = memScoped {
        val result = alloc<p2pml_eval_result>()
        // QuickJS needs a NUL after the code.
        val source = code.copyOf(code.size + 1)
        val isOk = source.usePinned {
            p2pml_engine_eval(
                engineOf(engine),
                it.addressOf(0),
                code.size.convert(),
                fileName.cstr,
                result.ptr,
            )
        }
        try {
            // From the log, while the script ran: it goes to the caller.
            current?.takeThrown()?.let { throw it }
            if (result.closed) throw JsEngineClosedException("The JS engine is closed")
            val text = (if (isOk) result.value else result.error) ?: throw outOfMemory()
            if (isOk) return text.cesu8ToKString()
            throw JsException(text.cesu8ToKString(), result.stack?.cesu8ToKString())
        } finally {
            p2pml_eval_result_free(result.ptr)
        }
    }

    actual fun httpResponse(
        engine: Long,
        id: Int,
        status: Int,
        statusText: String,
        url: String,
        headers: Array<String>,
    ): Boolean = memScoped {
        p2pml_http_response(
            engineOf(engine),
            id,
            status,
            statusText,
            url,
            (headers.size / 2).convert(),
            headers.toCStringArray(this),
        )
    }

    actual fun httpData(engine: Long, id: Int, bytes: ByteArray, length: Int): Boolean =
        bytes.withPointer {
            p2pml_http_data(engineOf(engine), id, it, length.convert())
        }

    actual fun httpEnd(engine: Long, id: Int): Boolean = p2pml_http_end(engineOf(engine), id)

    actual fun httpFail(engine: Long, id: Int, message: String): Boolean =
        p2pml_http_fail(engineOf(engine), id, message)

    actual fun wsOpen(engine: Long, id: Int, protocol: String, extensions: String): Boolean =
        p2pml_ws_open(engineOf(engine), id, protocol, extensions)

    actual fun wsMessage(engine: Long, id: Int, binary: Boolean, bytes: ByteArray): Boolean =
        bytes.withPointer {
            p2pml_ws_message(engineOf(engine), id, binary, it, bytes.size.convert())
        }

    actual fun wsClose(
        engine: Long,
        id: Int,
        code: Int,
        reason: ByteArray,
        wasClean: Boolean,
        failed: Boolean,
    ): Boolean = reason.withPointer {
        p2pml_ws_close(engineOf(engine), id, code, it, reason.size.convert(), wasClean, failed)
    }

    actual fun playerEvent(
        engine: Long,
        name: String,
        id: Int,
        texts: Array<ByteArray?>,
        data: ByteArray?,
    ): Boolean = memScoped {
        val count = texts.size + if (data != null) 1 else 0
        if (count > P2PML_CHANNEL_MAX_ARGS) return false
        val args = allocArray<p2pml_arg>(P2PML_CHANNEL_MAX_ARGS)
        texts.forEachIndexed { i, text ->
            args[i].type =
                if (text != null) p2pml_arg_type.P2PML_ARG_STRING
                else p2pml_arg_type.P2PML_ARG_UNDEFINED
            args[i].pointer = text?.let { allocArrayOf(it) }
            args[i].length = (text?.size ?: 0).convert()
        }
        if (data != null) {
            args[texts.size].type = p2pml_arg_type.P2PML_ARG_BYTES
            args[texts.size].pointer = data.mallocCopy()
            args[texts.size].length = data.size.convert()
        }
        val isTaken = p2pml_player_event(engineOf(engine), name, id, count.convert(), args)
        // NULL once JS has the bytes: its ArrayBuffer frees them.
        if (data != null) free(args[texts.size].pointer)
        // From a sink, while JS ran: it goes to the caller.
        current?.takeThrown()?.let { throw it }
        isTaken
    }

    actual fun isOwnConnection(serverPort: Int, clientPort: Int): Boolean =
        p2pml_is_own_connection(serverPort.toUShort(), clientPort.toUShort())
}

/** What C calls while [NativeEngine.run] runs, on the engine thread. */
private class EngineRun(
    val engine: CPointer<p2pml_engine>,
    val log: LogSink,
    val http: HttpSink,
    val ws: WsSink,
    val player: PlayerSink,
) {
    // As the pending exception of JNI in jni.c: what a sink or a task threw closes the engine, and
    // no sink is called after it. [NativeEngine.run] throws it at its end.
    var thrown: Throwable? = null

    fun takeThrown(): Throwable? = thrown.also { thrown = null }
}

// Each engine has a thread of its own.
@ThreadLocal private var current: EngineRun? = null

// Every call from C: an exception that passes through C skips what C has to free, or ends the app.
// The engine thread lives long, so each call has a pool for Apple's objects.
private inline fun inKotlin(crossinline block: EngineRun.() -> Unit) {
    val run = current ?: return
    if (run.thrown != null) return
    try {
        autoreleasepool { run.block() }
    } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
        run.thrown = error
        p2pml_engine_close(run.engine)
    }
}

private fun MemScope.httpClient() =
    alloc<p2pml_http_client> {
            start = staticCFunction { _, id, method, url, headerCount, headers ->
                inKotlin {
                    val pairs = headers.toStrings(2 * headerCount.toInt())
                    http.start(id, method!!.toKString(), url!!.toKString(), pairs)
                }
            }
            cancel = staticCFunction { _, id -> inKotlin { http.cancel(id) } }
        }
        .ptr

private fun MemScope.wsClient() =
    alloc<p2pml_ws_client> {
            open = staticCFunction { _, id, url, protocolCount, protocols ->
                inKotlin {
                    ws.open(id, url!!.toKString(), protocols.toStrings(protocolCount.toInt()))
                }
            }
            send = staticCFunction { _, id, binary, bytes, length ->
                inKotlin { ws.send(id, binary, bytes.toByteArray(length)) }
            }
            close = staticCFunction { _, id, code, reason, length ->
                inKotlin { ws.close(id, code, reason.toByteArray(length)) }
            }
            cancel = staticCFunction { _, id -> inKotlin { ws.cancel(id) } }
        }
        .ptr

private fun MemScope.playerClient() =
    alloc<p2pml_player_client> {
            value = staticCFunction { _, id, json, length ->
                inKotlin { player.value(id, json.toByteArray(length)) }
            }
            segment = staticCFunction { _, id, bytes, length, bandwidth, main ->
                inKotlin { player.segment(id, bytes.toByteArray(length), bandwidth, main) }
            }
            fail = staticCFunction { _, id, type, typeLength, message, messageLength ->
                inKotlin {
                    player.fail(
                        id,
                        type.toByteArray(typeLength),
                        message.toByteArray(messageLength),
                    )
                }
            }
            core_event = staticCFunction { _, name, nameLength, json, jsonLength ->
                inKotlin {
                    player.coreEvent(name.toByteArray(nameLength), json.toByteArray(jsonLength))
                }
            }
            call = staticCFunction { _, function, json, length, answer, answerData ->
                inKotlin {
                    val result = player.call(function, json.toByteArray(length))
                    result?.withPointer { answer!!(answerData, it, result.size.convert()) }
                }
            }
            call_async = staticCFunction { _, function, id, json, length, bytes, bytesLength ->
                inKotlin {
                    val data = bytes?.readBytes(bytesLength.toInt())
                    player.callAsync(function, id, json.toByteArray(length), data)
                }
            }
        }
        .ptr

private fun engineOf(handle: Long): CPointer<p2pml_engine> = handle.toCPointer()!!

private fun outOfMemory() = OutOfMemoryError("Out of memory in the JS engine")

private fun CPointer<UByteVar>?.toByteArray(length: size_t): ByteArray =
    this?.readBytes(length.toInt()) ?: ByteArray(0)

private fun CPointer<CPointerVar<ByteVar>>?.toStrings(count: Int): Array<String> =
    Array(count) { this!![it]!!.toKString() }

// An empty array has no first byte to point to.
private inline fun <T> ByteArray.withPointer(block: (CPointer<UByteVar>) -> T): T =
    (if (isEmpty()) ByteArray(1) else this).usePinned { block(it.addressOf(0).reinterpret()) }

private fun ByteArray.mallocCopy(): CPointer<UByteVar> {
    // One more: malloc can give NULL for no bytes.
    val copy = malloc((size + 1).convert()) ?: throw outOfMemory()
    withPointer { memcpy(copy, it, size.convert()) }
    return copy.reinterpret()
}

/**
 * The string of a CESU-8 text (native/src/engine.h): each half of a surrogate pair has three bytes,
 * which [toKString] does not read.
 */
private fun CPointer<ByteVar>.cesu8ToKString(): String = buildString {
    var i = 0
    fun next() = this@cesu8ToKString[i++].toInt() and 0xFF
    while (this@cesu8ToKString[i] != 0.toByte()) {
        val first = next()
        val char =
            when {
                first < TWO_BYTES -> first
                first < THREE_BYTES -> (first and 0x1F shl 6) or (next() and 0x3F)
                else -> (first and 0x0F shl 12) or (next() and 0x3F shl 6) or (next() and 0x3F)
            }
        append(char.toChar())
    }
}

// The first byte of a longer sequence, from here on.
private const val TWO_BYTES = 0x80
private const val THREE_BYTES = 0xE0
