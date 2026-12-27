package com.novage.p2pml.proxy

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully

/** The body of a response. */
internal fun interface BodyWriter {
    /**
     * Sends [count] bytes of [bytes], from [offset], at once: it waits while the player is slow.
     */
    suspend fun write(bytes: ByteArray, offset: Int, count: Int)
}

/** The one response to a request of the player ([LocalServer]). */
internal class LocalResponse(private val output: ByteWriteChannel, private val isHead: Boolean) {
    /** Whether the player has a part of the response: no other one can take its place then. */
    var isStarted = false
        private set

    /**
     * Sends the response. [length] is the bytes that [body] writes, or null when they are not
     * known. A HEAD request, and a status that has no body, get the headers only.
     */
    suspend fun send(
        status: Int,
        headers: List<Pair<String, String>> = emptyList(),
        length: Long? = 0,
        body: suspend (BodyWriter) -> Unit = {},
    ) {
        val hasBody = !isHead && status !in NO_BODY
        val isChunked = hasBody && length == null
        val head = buildString {
            append("HTTP/1.1 $status ${HttpStatusCode.fromValue(status).description}\r\n")
            for ((name, value) in headers) {
                val line = "$name: $value"
                // HTTP/2 can carry a line end in a header, which would start another header here.
                if (line.none { it in LINE_ENDS }) append("$line\r\n")
            }
            // Against an HTML page of the origin in the app's WebView (specs/local-server.md).
            append("Content-Security-Policy: sandbox\r\n")
            if (length != null && status !in NO_BODY) {
                append("${HttpHeaders.ContentLength}: $length\r\n")
            }
            if (isChunked) append("${HttpHeaders.TransferEncoding}: chunked\r\n")
            append("\r\n")
        }
        isStarted = true
        output.writeFully(head.encodeToByteArray())
        // The body can take its time, and a player measures its speed from here.
        output.flush()
        if (hasBody) {
            var sent = 0L
            body { bytes, offset, count ->
                if (isChunked) writeChunk(bytes, offset, count)
                else writeBytes(bytes, offset, count)
                sent += count
            }
            // Else the player waits for the rest. HTTP/2 can end a body early with no error.
            check(length == null || sent == length) { "The body had $sent bytes of $length" }
        }
        // Its absence tells the player that the body broke off.
        if (isChunked) output.writeFully("0\r\n\r\n".encodeToByteArray())
        output.flush()
    }

    /** Sends the response with the whole body [bytes]. */
    suspend fun send(status: Int, headers: List<Pair<String, String>>, bytes: ByteArray) {
        send(status, headers, bytes.size.toLong()) { it.write(bytes, 0, bytes.size) }
    }

    private suspend fun writeBytes(bytes: ByteArray, offset: Int, count: Int) {
        output.writeFully(bytes, offset, offset + count)
        output.flush()
    }

    private suspend fun writeChunk(bytes: ByteArray, offset: Int, count: Int) {
        // A chunk of 0 bytes is the end.
        if (count == 0) return
        output.writeFully("${count.toString(HEX)}\r\n".encodeToByteArray())
        output.writeFully(bytes, offset, offset + count)
        output.writeFully("\r\n".encodeToByteArray())
        output.flush()
    }

    private companion object {
        const val HEX = 16
        const val LINE_ENDS = "\r\n"
        val NO_BODY = setOf(HttpStatusCode.NoContent.value, HttpStatusCode.NotModified.value)
    }
}
