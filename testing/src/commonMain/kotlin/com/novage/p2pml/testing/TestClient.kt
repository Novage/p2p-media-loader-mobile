package com.novage.p2pml.testing

import io.ktor.http.Url
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.toByteArray
import io.ktor.utils.io.writeFully
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.readByteArray

private const val HEX = 16
private const val NOT_MODIFIED = 304

/** The `User-Agent` of [get]. */
const val TEST_PLAYER = "test-player"

/** A connection to a server on 127.0.0.1. Its functions fail after [TIMEOUT]. */
class TestConnection(port: Int) : AutoCloseable {
    private val selector = SelectorManager()
    private val socket =
        try {
            wait { aSocket(selector).tcp().connect("127.0.0.1", port) }
        } catch (e: IOException) {
            selector.close()
            throw e
        }
    private val input = socket.openReadChannel()
    private val output = socket.openWriteChannel()

    private fun <T> wait(block: suspend () -> T): T = runBlocking {
        withTimeout(TIMEOUT) { block() }
    }

    fun write(bytes: ByteArray) = wait {
        output.writeFully(bytes)
        output.flush()
    }

    fun readHead(): TestHead = wait {
        TestHead(
            buildList {
                while (true) add(input.readLine()?.ifEmpty { null } ?: break)
            }
        )
    }

    /** The body after [head], of the last answer of the connection; fails when it breaks off. */
    fun readBody(head: TestHead): ByteArray = head.bodyOf(readRest())

    /** Everything until the server closes the connection. */
    fun readRest(): ByteArray = wait { input.toByteArray() }

    override fun close() {
        socket.close()
        selector.close()
    }
}

/** An answer as the player gets it, with no body yet. */
class TestHead(lines: List<String>) {
    val status = lines.firstOrNull()?.split(' ')?.get(1)?.toInt() ?: throw IOException("No answer")
    private val headers = lines.drop(1)

    /** The value of the header [name], which must not come twice; null when it did not come. */
    operator fun get(name: String): String? =
        headers
            .filter { it.substringBefore(':').equals(name, ignoreCase = true) }
            .also { check(it.size <= 1) { "$it" } }
            .firstOrNull()
            ?.substringAfter(':')
            ?.trim()

    /** The whole body in [bytes], which came after the headers. */
    internal fun bodyOf(bytes: ByteArray): ByteArray {
        if (this["Transfer-Encoding"] == "chunked") return chunksOf(bytes)
        val length = this["Content-Length"]?.toInt()
        if (length != null && bytes.size != length) {
            throw IOException("${bytes.size} bytes of $length")
        }
        return bytes
    }
}

/** An answer as the player gets it. */
class TestAnswer(private val head: TestHead, val body: ByteArray) {
    val status
        get() = head.status

    val text
        get() = body.decodeToString()

    operator fun get(name: String): String? = head[name]
}

/** The bytes of a request with no body; [line] is its first line without the version. */
fun requestOf(port: Int, line: String, headers: Map<String, String> = emptyMap()): ByteArray {
    val lines = headers.entries.joinToString("") { (name, value) -> "$name: $value\r\n" }
    return "$line HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n$lines\r\n".encodeToByteArray()
}

/**
 * Requests [url] as a player that follows no redirect, on a connection of its own. Fails with an
 * `IOException` when the body breaks off.
 */
fun get(
    url: String,
    headers: Map<String, String> = emptyMap(),
    method: String = "GET",
): TestAnswer {
    val target = Url(url)
    val sent = mapOf("User-Agent" to TEST_PLAYER, "Connection" to "close") + headers
    return TestConnection(target.port).use {
        // As it is in the text: Url can write it in another way.
        val path = "/" + url.substringAfter("://").substringAfter('/', "")
        it.write(requestOf(target.port, "$method $path", sent))
        val head = it.readHead()
        val hasBody = method != "HEAD" && head.status != NOT_MODIFIED
        TestAnswer(head, if (hasBody) it.readBody(head) else ByteArray(0))
    }
}

private fun chunksOf(body: ByteArray): ByteArray {
    val rest = Buffer().apply { write(body) }
    val whole = Buffer()
    while (true) {
        val size = rest.readLine().toIntOrNull(HEX) ?: throw IOException("No last chunk")
        if (rest.size < size + 2) throw IOException("A chunk breaks off")
        whole.write(rest, size.toLong())
        check(rest.readLine() == "") { "No end of a chunk" }
        if (size == 0) return whole.readByteArray()
    }
}

private fun Buffer.readLine(): String = buildString {
    while (size > 0) {
        val char = readByte().toInt().toChar()
        if (char == '\n') break
        if (char != '\r') append(char)
    }
}

/** Waits until nobody listens on [port]: the system closes a port a moment later. */
fun awaitClosed(port: Int) {
    val end = TimeSource.Monotonic.markNow() + TIMEOUT
    while (runCatching { TestConnection(port).close() }.isSuccess) {
        check(end.hasNotPassedNow()) { "The port is still open" }
    }
}
