@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.testing.TestQueue
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import platform.Foundation.CFBridgingRetain
import platform.posix.RLIMIT_NOFILE
import platform.posix.close
import platform.posix.dup
import platform.posix.getrlimit
import platform.posix.rlimit
import platform.posix.setrlimit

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
        val files = List(1024) { dup(0) }
        val warnings = TestQueue<String>()
        val server =
            LocalServer({ _, _, _ -> true }, Dispatchers.Default, { warnings.put(it) }) { _, _ -> }
        try {
            runBlocking { server.localOf("http://a.example") }
            assertTrue("larger" in warnings.next())
        } finally {
            server.close()
            files.forEach(::close)
            limit.rlim_cur = before
            setrlimit(RLIMIT_NOFILE, limit.ptr)
        }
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
