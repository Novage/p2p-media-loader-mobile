package com.novage.p2pml.proxy

import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.cio.CIOHeaders
import io.ktor.http.cio.Request
import io.ktor.http.cio.parseRequest
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.network.sockets.port
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** A GET or a HEAD request of the player, for the real [url]. */
internal class LocalRequest(val method: HttpMethod, val url: HttpUrl, val headers: Headers)

/**
 * The HTTP server of one stream, on 127.0.0.1 (specs/local-server.md, "One port for each origin"):
 * it gives each request of the app's own player to [answer], which sends one response. The
 * coroutine of [answer] is cancelled when the player closes the connection. [warn] gets the
 * failures of [answer], and the first refused connection of each port.
 */
internal class LocalServer(
    private val check: PlayerCheck,
    dispatcher: CoroutineDispatcher,
    private val warn: (String) -> Unit,
    private val answer: suspend (LocalRequest, LocalResponse) -> Unit,
) : AutoCloseable {
    private val userPart = check.credentials?.let { "$it@" }.orEmpty()
    // The `Authorization` that the player sends for the user part; null when there is none.
    private val authorization =
        check.credentials?.let { "Basic ${Base64.encode(it.encodeToByteArray())}" }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    // On Apple platforms, it throws when the app has more than 1024 files open.
    private val selector =
        SelectorManager(
            dispatcher +
                CoroutineExceptionHandler { _, e ->
                    warn("The local server stopped: $e")
                    // Closes the ports. The selector is dead, and can still have no name here.
                    scope.cancel()
                }
        )
    private val mutex = Mutex()
    // By origin. Under the mutex.
    private val ports = HashMap<String, Port>()
    private val appReturn = onAppReturn { scope.launch { reopen() } }

    /** An open port, and the coroutine that accepts its connections. */
    private class Port(val number: Int, val listener: Job)

    /** The local origin that stands for [origin]: it opens its port at the first call. */
    suspend fun localOf(origin: String): String = mutex.withLock {
        val port = ports[origin] ?: open(origin).also { ports[origin] = it }
        "http://$userPart$HOST:${port.number}"
    }

    /** Closes the ports and the connections, and cancels the open requests. */
    override fun close() {
        appReturn.close()
        scope.cancel()
        selector.close()
    }

    private suspend fun open(origin: String, number: Int = 0): Port {
        val server =
            aSocket(selector).tcp().bind(HOST, number) {
                // Connections of the closed socket can still have its number.
                reuseAddress = number != 0
            }
        val port = server.localAddress.port()
        val listener = scope.launch { accept(server, port, origin) }
        // Also closes it when the server is closed already, and the coroutine never starts.
        listener.invokeOnCompletion { server.close() }
        return Port(port, listener)
    }

    /**
     * Opens each port that the system closed again, with its number: the player has it in its URLs.
     * An open port stays, because the player can use it at this moment.
     */
    private suspend fun reopen(): Unit = mutex.withLock {
        for ((origin, port) in ports) {
            if (isOpen(port.number)) continue
            port.listener.cancelAndJoin()
            openAgain(origin, port.number)?.let { ports[origin] = it }
        }
    }

    // Null when it does not open: the next return of the app tries it again.
    private suspend fun openAgain(origin: String, number: Int): Port? {
        var failure: Exception? = null
        // The system frees the number a moment after the close.
        repeat(OPEN_TRIES) {
            try {
                return open(origin, number)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                currentCoroutineContext().ensureActive()
                failure = e
                delay(RETRY_MS)
            }
        }
        warn("The local server could not open its port again: $failure")
        return null
    }

    // Waits for an answer, 403: the system can take a connection that the server does not accept.
    private suspend fun isOpen(number: Int): Boolean =
        try {
            withTimeoutOrNull(ANSWER_MS) {
                aSocket(selector).tcp().connect(HOST, number).use { socket ->
                    val output = socket.openWriteChannel()
                    output.writeStringUtf8("GET / HTTP/1.1\r\n\r\n")
                    output.flush()
                    socket.openReadChannel().awaitContent()
                }
            } == true
        } catch (@Suppress("TooGenericExceptionCaught") _: Exception) {
            currentCoroutineContext().ensureActive()
            false
        }

    private suspend fun accept(server: ServerSocket, port: Int, origin: String) {
        var hasRefused = false
        while (true) {
            val socket =
                try {
                    server.accept()
                } catch (@Suppress("TooGenericExceptionCaught") _: Exception) {
                    // Such as when the process has too many open files, which can pass.
                    currentCoroutineContext().ensureActive()
                    delay(RETRY_MS)
                    continue
                }
            if (isOwn(port, socket)) {
                scope.launch { serve(port, origin, socket) }.invokeOnCompletion { socket.close() }
            } else {
                socket.close()
                // Once: another app could fill the log.
                if (!hasRefused)
                    warn("The local server refused a connection: not known as one of this app")
                hasRefused = true
            }
        }
    }

    private fun isOwn(port: Int, socket: Socket): Boolean {
        val client = socket.remoteAddress as? InetSocketAddress
        val address = client?.resolveAddress() ?: return false
        return check.isOwnConnection(port, address, client.port)
    }

    // The requests of one connection, one after another.
    private suspend fun serve(port: Int, origin: String, socket: Socket) {
        try {
            coroutineScope {
                val input = socket.openReadChannel()
                val output = socket.openWriteChannel()
                do {
                    val request = parseRequest(input) ?: break
                    // Ends the request too when the player closes the connection.
                    val next = launch {
                        if (!input.awaitContent()) this@coroutineScope.cancel()
                    }
                    val isLast =
                        try {
                            !exchange(port, origin, request, output)
                        } finally {
                            request.release()
                        }
                    if (isLast) next.cancel() else next.join()
                } while (!isLast)
                output.flushAndClose()
            }
        } catch (@Suppress("TooGenericExceptionCaught") _: Throwable) {
            // The player left, or a response broke off: the connection closes, and the player sees
            // that. A throw here would end the app.
            currentCoroutineContext().ensureActive()
        }
    }

    // Answers one request, and says if the connection can have another one.
    private suspend fun exchange(
        port: Int,
        origin: String,
        request: Request,
        output: ByteWriteChannel,
    ): Boolean {
        val target = request.uri.toString()
        val response = LocalResponse(output, request.method == HttpMethod.Head)
        val refusal =
            when {
                // A web page's own host name can lead here (specs/local-server.md).
                request.headers[HttpHeaders.Host]?.toString() != "$HOST:$port" ->
                    HttpStatusCode.Forbidden
                request.method != HttpMethod.Get && request.method != HttpMethod.Head ->
                    HttpStatusCode.MethodNotAllowed
                !target.startsWith("/") -> HttpStatusCode.BadRequest
                else -> null
            }
        if (refusal != null) {
            // The request can have a body, which nobody reads.
            response.send(refusal.value)
            return false
        }
        val given = request.headers[HttpHeaders.Authorization]?.toString()
        if (authorization == null || given == authorization) {
            pass(request, HttpUrl(origin, target), response)
        } else {
            // A player sends the user part of its URL only when the server asks for it.
            response.send(HttpStatusCode.Unauthorized.value, listOf(QUESTION))
        }
        val connection = request.headers[HttpHeaders.Connection]?.toString()
        return !connection.equals("close", ignoreCase = true)
    }

    // Gives a request of the player to [answer], and sends a 502 when that fails.
    private suspend fun pass(request: Request, url: HttpUrl, response: LocalResponse) {
        val all = CIOHeaders(request.headers)
        val headers =
            if (authorization == null) all
            else
                Headers.build {
                    appendAll(all)
                    // The server's own secret: the origin must not get it.
                    remove(HttpHeaders.Authorization)
                }
        try {
            answer(LocalRequest(request.method, url, headers), response)
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            // Also an error of the app's function.
            currentCoroutineContext().ensureActive()
            // Without the query of a URL, which can have a token.
            warn("The local server could not answer a request: ${"$e".replace(QUERY, "?...")}")
            // The player must not take a part of a body for the whole.
            if (response.isStarted) throw e
            response.send(HttpStatusCode.BadGateway.value)
        }
    }

    private companion object {
        const val HOST = "127.0.0.1"
        const val RETRY_MS = 100L
        const val OPEN_TRIES = 20
        const val ANSWER_MS = 2_000L
        val QUERY = Regex("\\?\\S+")
        val QUESTION = HttpHeaders.WWWAuthenticate to "Basic realm=\"p2p\""
    }
}
