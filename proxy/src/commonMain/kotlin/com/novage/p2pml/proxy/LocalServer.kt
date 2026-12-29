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
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readLineStrict
import io.ktor.utils.io.writeStringUtf8
import kotlin.io.encoding.Base64
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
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

    /** The port that stands for [origin], with the [credentials] of its URLs. */
    private class Port(val origin: String, private val credentials: String?) {
        // The system chooses it at the first open.
        var number = 0
        val url
            get() = "http://${credentials?.let { "$it@" }.orEmpty()}$HOST:$number"

        // What the player sends for the user part; null when there is none.
        val authorization = credentials?.let { "Basic ${Base64.encode(it.encodeToByteArray())}" }
        val strangers = Strangers()
        // Accepts its connections. A new one when the port opens again.
        lateinit var listener: Job
    }

    /**
     * The connections of other processes that did not show the secret of the port yet. A new one
     * closes the oldest one of too many: an app that holds connections open does not stop the
     * player.
     */
    private class Strangers {
        private val lock = SynchronizedObject()
        private val sockets = ArrayDeque<Socket>()

        fun add(socket: Socket) {
            val oldest =
                synchronized(lock) {
                    sockets.addLast(socket)
                    if (sockets.size > MAX_STRANGERS) sockets.removeFirst() else null
                }
            oldest?.close()
        }

        fun remove(socket: Socket) {
            synchronized(lock) { sockets.remove(socket) }
        }
    }

    /**
     * The client's end of a connection, of this process ([isOwn]) or of another one, with the
     * number of its requests that got a 401. Few of them always fit in the socket's buffer: a
     * client that does not read them cannot hold the server.
     */
    private class Client(val socket: Socket, val isOwn: Boolean) {
        var questions = 0
    }

    /** The local origin that stands for [origin]: it opens its port at the first call. */
    suspend fun localOf(origin: String): String = mutex.withLock {
        val port =
            ports[origin]
                ?: Port(origin, check.newCredentials()).also {
                    open(it)
                    ports[origin] = it
                }
        port.url
    }

    /** Closes the ports and the connections, and cancels the open requests. */
    override fun close() {
        appReturn.close()
        scope.cancel()
        selector.close()
    }

    // With the number that it has, if it was open before.
    private suspend fun open(port: Port) {
        val server =
            aSocket(selector).tcp().bind(HOST, port.number) {
                // Connections of the closed socket can still have its number.
                reuseAddress = port.number != 0
            }
        port.number = server.localAddress.port()
        port.listener = scope.launch { accept(server, port) }
        // Also closes it when the server is closed already, and the coroutine never starts.
        port.listener.invokeOnCompletion { server.close() }
    }

    /**
     * Opens each port that the system closed again, with the same URL: the player has it. An open
     * port stays, because the player can use it at this moment.
     */
    private suspend fun reopen(): Unit = mutex.withLock {
        for (port in ports.values) {
            if (isOpen(port.number)) continue
            port.listener.cancelAndJoin()
            openAgain(port)
        }
    }

    // When it does not open, the next return of the app tries it again.
    private suspend fun openAgain(port: Port) {
        var failure: Exception? = null
        // The system frees the number a moment after the close.
        repeat(OPEN_TRIES) {
            try {
                return open(port)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                currentCoroutineContext().ensureActive()
                failure = e
                delay(RETRY_MS)
            }
        }
        warn("The local server could not open its port again: $failure")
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

    private suspend fun accept(server: ServerSocket, port: Port) {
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
            val client = Client(socket, isOwn(port.number, socket))
            if (client.isOwn || port.authorization != null) {
                if (!client.isOwn) port.strangers.add(socket)
                scope
                    .launch { serve(port, client) }
                    .invokeOnCompletion {
                        port.strangers.remove(socket)
                        socket.close()
                    }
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
    private suspend fun serve(port: Port, client: Client) {
        try {
            coroutineScope {
                val input = client.socket.openReadChannel()
                val output = client.socket.openWriteChannel()
                do {
                    val request = requestFrom(input) ?: break
                    // Ends the request too when the player closes the connection.
                    val next = launch {
                        if (!input.awaitContent()) this@coroutineScope.cancel()
                    }
                    val isLast =
                        try {
                            !exchange(port, client, request, output)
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
        port: Port,
        client: Client,
        request: Request,
        output: ByteWriteChannel,
    ): Boolean {
        val target = request.uri.toString()
        val response = LocalResponse(output, request.method == HttpMethod.Head)
        val refusal =
            when {
                // A web page's own host name can lead here (specs/local-server.md).
                request.headers[HttpHeaders.Host]?.toString() != "$HOST:${port.number}" ->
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
        if (client.isOwn || given == port.authorization) {
            port.strangers.remove(client.socket)
            pass(port, request, response)
        } else {
            // A player sends the user part of its URL only when the server asks for it.
            response.send(HttpStatusCode.Unauthorized.value, listOf(QUESTION))
            client.questions++
        }
        val connection = request.headers[HttpHeaders.Connection]?.toString()
        return client.questions < MAX_QUESTIONS && !connection.equals("close", ignoreCase = true)
    }

    // Gives a request of the player to [answer], and sends a 502 when that fails.
    private suspend fun pass(port: Port, request: Request, response: LocalResponse) {
        val url = HttpUrl(port.origin, request.uri.toString())
        val all = CIOHeaders(request.headers)
        val headers =
            if (port.authorization == null) all
            else
                Headers.build {
                    appendAll(all)
                    // The port's own secret: the origin must not get it.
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
        // For each port. The player has one or two at a time.
        const val MAX_STRANGERS = 16
        // For each connection. The player needs one.
        const val MAX_QUESTIONS = 8
        val QUERY = Regex("\\?\\S+")
        val QUESTION = HttpHeaders.WWWAuthenticate to "Basic realm=\"p2p\""
    }
}

// The most bytes and lines of a request without its body. A player's own are far less than these.
private const val MAX_HEAD = 65_536L
private const val MAX_LINES = 100

/**
 * The next request of a connection, or null at its end. Throws when it is too long: [parseRequest]
 * itself reads headers without a limit, and its time grows with the square of their number. Another
 * app could fill the memory, or keep the CPU busy.
 */
private suspend fun requestFrom(input: ByteReadChannel): Request? {
    val head = StringBuilder()
    repeat(MAX_LINES) {
        val line = input.readLineStrict(MAX_HEAD - head.length) ?: return null
        if (line.isNotEmpty()) head.append(line).append("\r\n")
        else if (head.isNotEmpty()) return parseRequest(ByteReadChannel("$head\r\n"))
    }
    error("Too many lines")
}
