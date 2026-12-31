@file:OptIn(
    BetaInteropApi::class,
    ExperimentalForeignApi::class,
    ExperimentalNativeApi::class,
    NativeRuntimeApi::class,
)

package com.novage.p2pml.proxy

import com.novage.p2pml.testing.TestConnection
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.awaitClosed
import com.novage.p2pml.testing.get
import com.novage.p2pml.testing.requestOf
import io.ktor.http.Url
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSNotificationCenter
import platform.posix.AF_INET
import platform.posix.RLIMIT_NOFILE
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_RCVBUF
import platform.posix.close
import platform.posix.dup
import platform.posix.dup2
import platform.posix.getpeername
import platform.posix.getrlimit
import platform.posix.getsockname
import platform.posix.getsockopt
import platform.posix.rlimit
import platform.posix.setrlimit
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.usleep

class LocalServerAppleTest {
    // The number of the server's socket is then too high for Ktor. Without the handler, its throw
    // ends the process.
    @Test
    fun manyOpenFilesDoNotEndTheApp() = memScoped {
        val limit = alloc<rlimit>()
        getrlimit(RLIMIT_NOFILE, limit.ptr)
        val before = limit.rlim_cur
        limit.rlim_cur = 2048u
        setrlimit(RLIMIT_NOFILE, limit.ptr)
        val files = mutableListOf<Int>()
        // Null when the server opened: an earlier test can close its files late, and then low
        // numbers are free.
        fun openWithManyFiles(): Pair<LocalServer, String>? {
            do files += dup(0) while (files.last() in 0..<1024)
            val warnings = TestQueue<String>()
            val server =
                LocalServer({ _, _, _ -> true }, Dispatchers.Default, { warnings.put(it) }) { _, _
                    ->
                }
            val local = runBlocking { server.localOf("http://a.example") }
            val warning = warnings.nextOrNull(2.seconds)
            if (warning == null) {
                server.close()
                return null
            }
            assertTrue("larger" in warning, warning)
            return server to local
        }
        var opened: LocalServer? = null
        try {
            val (server, local) =
                try {
                    assertNotNull((1..10).firstNotNullOfOrNull { openWithManyFiles() })
                } finally {
                    // The test's own connection has the same limit.
                    files.forEach(::close)
                }
            opened = server
            // A few tries: many of them fill the queue of an open port, which then looks closed.
            val isClosed =
                (1..20).any {
                    usleep(50_000u)
                    runCatching { TestConnection(Url(local).port).close() }.isFailure
                }
            assertTrue(isClosed, "The port is still open")
        } finally {
            opened?.close()
            limit.rlim_cur = before
            setrlimit(RLIMIT_NOFILE, limit.ptr)
        }
    }

    @Test
    fun aPortThatTheSystemClosedOpensAgainWhenTheAppReturns() {
        val warnings = TestQueue<String>()
        val server =
            LocalServer({ _, _, _ -> true }, Dispatchers.Default, { warnings.put(it) }) { _, answer
                ->
                answer.send(204)
            }
        try {
            val port = Url(runBlocking { server.localOf("http://a.example") }).port
            // A connection of the player from before stays in the system's list.
            val old = TestConnection(port)
            old.write(requestOf(port, "GET /"))
            assertEquals(204, old.readHead().status)
            closeListenerOf(port)
            awaitClosed(port)
            appReturns()
            assertTrue(waitForPort(port), "It did not open again: ${warnings.all()}")
            assertEquals(204, get("http://127.0.0.1:$port/").status)
            assertEquals(
                "http://127.0.0.1:$port",
                runBlocking { server.localOf("http://a.example") },
            )
            old.close()
        } finally {
            server.close()
        }
        assertEquals(emptyList(), warnings.all())
    }

    @Test
    fun aConnectionOfThisProcessNeedsNoSecret() {
        val check = assertNotNull(newPlayerCheck())
        val server = LocalServer(check, Dispatchers.Default, {}) { _, answer -> answer.send(204) }
        try {
            val url = Url(runBlocking { server.localOf("http://a.example") })
            assertNotNull(url.password)
            TestConnection(url.port).use {
                it.write(requestOf(url.port, "GET /"))
                assertEquals(204, it.readHead().status)
                // No connection of this process has port 1.
                assertFalse(check.isOwnConnection(url.port, byteArrayOf(127, 0, 0, 1), 1))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun anOpenPortStaysWhenTheAppReturns() {
        val connections = TestQueue<Unit>()
        val check = PlayerCheck { _, _, _ -> connections.put(Unit) }
        val server = LocalServer(check, Dispatchers.Default, {}) { _, answer -> answer.send(204) }
        try {
            val port = Url(runBlocking { server.localOf("http://a.example") }).port
            val socket = assertNotNull(listenerOf(port))
            val mark = 12_345
            setBuffer(socket, mark)
            appReturns()
            // The server's own look at the port.
            connections.next()
            usleep(100_000u)
            assertEquals(mark, bufferOf(assertNotNull(listenerOf(port))))
        } finally {
            server.close()
        }
        // Nobody looks at the ports of a closed server.
        appReturns()
        assertNull(connections.nextOrNull(100.milliseconds))
    }

    private fun appReturns() =
        NSNotificationCenter.defaultCenter.postNotificationName(APP_RETURN, null)

    private fun waitForPort(port: Int) =
        (1..100).any {
            usleep(20_000u)
            runCatching { TestConnection(port).close() }.isSuccess
        }

    @Test
    fun theSystemKeepsNoClosedServer() {
        // The system releases its observers with the pool.
        val servers = List(20) { autoreleasepool { openAndClose() } }
        // A thread can still hold the last one that it used.
        val isFree =
            (1..50).any {
                GC.collect()
                usleep(100_000u)
                servers.count { it.value != null } < servers.size / 2
            }
        assertTrue(isFree, "${servers.count { it.value != null }} are still there")
    }

    // A function of its own, so that no variable of the test holds the server.
    private fun openAndClose(): WeakReference<LocalServer> {
        val server = LocalServer({ _, _, _ -> true }, Dispatchers.Default, {}) { _, _ -> }
        server.close()
        return WeakReference(server)
    }

    // As iOS does it: the socket is gone, and its number stays a file of the process.
    private fun closeListenerOf(port: Int) {
        val empty = socket(AF_INET, SOCK_STREAM, 0)
        dup2(empty, assertNotNull(listenerOf(port)))
        close(empty)
    }

    // The socket of the port that has no other end.
    private fun listenerOf(port: Int): Int? = memScoped {
        val address = alloc<sockaddr_in>()
        val size = alloc<socklen_tVar>()
        (0 until 1024).firstOrNull { file ->
            size.value = sizeOf<sockaddr_in>().convert()
            getsockname(file, address.ptr.reinterpret(), size.ptr) == 0 &&
                address.sin_port.toInt() == ((port and 0xff) shl 8 or (port shr 8)) &&
                getpeername(file, address.ptr.reinterpret(), size.ptr) != 0
        }
    }

    private fun setBuffer(socket: Int, size: Int) = memScoped {
        val value = alloc<IntVar>()
        value.value = size
        setsockopt(socket, SOL_SOCKET, SO_RCVBUF, value.ptr, sizeOf<IntVar>().convert())
    }

    private fun bufferOf(socket: Int): Int = memScoped {
        val value = alloc<IntVar>()
        val size = alloc<socklen_tVar>()
        size.value = sizeOf<IntVar>().convert()
        getsockopt(socket, SOL_SOCKET, SO_RCVBUF, value.ptr, size.ptr)
        value.value
    }

    @Test
    fun aProxyOfTheSettingsTakesLocalhostToo() {
        val proxy = mapOf("HTTPEnable" to 1, "HTTPProxy" to "192.0.2.1", "HTTPPort" to 8080)
        assertTrue(isDirect(emptyMap()))
        assertFalse(isDirect(proxy))
        assertTrue(isDirect(proxy + ("ExceptionsList" to listOf("127.0.0.1"))))
        val script = "http://192.0.2.1/proxy.pac"
        assertFalse(
            isDirect(mapOf("ProxyAutoConfigEnable" to 1, "ProxyAutoConfigURLString" to script))
        )
    }

    private fun isDirect(settings: Map<String, Any>) =
        isLocalhostDirect(assertNotNull(CFBridgingRetain(settings)).reinterpret())
}
