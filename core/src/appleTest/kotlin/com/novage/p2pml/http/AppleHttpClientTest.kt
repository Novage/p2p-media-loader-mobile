package com.novage.p2pml.http

import com.novage.p2pml.testing.TestServer
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.contentLength
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException

// What differs in Apple's client. The rest of its rules are in HttpBridgeTest and WsBridgeTest.
class AppleHttpClientTest {
    // Without the check of the response, the whole process ends here.
    @Test
    fun aResponseThatKtorRefusesFailsOnlyTheRequest() {
        val server = TestServer {
            when (request.path) {
                "/name" -> respond("x", headers = listOf("X Odd" to "1"))
                "/value" -> respond("x", headers = listOf("X-Odd" to "a\u0001b"))
                // Its response is not one of HTTP: it has no status.
                "/data" -> respond(status = FOUND, headers = listOf("Location" to "data:,x"))
                else -> respond("fine")
            }
        }
        server.use {
            runBlocking {
                for (path in listOf("/name", "/value", "/data")) {
                    assertFailsWith<IOException>(path) { SharedHttpClient.client.get(it.url(path)) }
                }
                assertEquals("fine", SharedHttpClient.client.get(it.url("/")).bodyAsText())
            }
        }
    }

    @Test
    fun aRequestWithARangeAsksForNoCompression() {
        TestServer { respond("x") }
            .use { server ->
                runBlocking {
                    val client = SharedHttpClient.client
                    client.get(server.url("/")) { header("Range", "bytes=0-9") }
                    client.get(server.url("/")) {
                        header("Range", "bytes=0-9")
                        header("Accept-Encoding", "gzip")
                    }
                }
                assertEquals(
                    listOf("identity", "identity"),
                    server.requests.map { it.headers["Accept-Encoding"] },
                )
            }
    }

    // By default, all sessions of an app share one storage.
    @Test
    fun aCookieOfAResponseIsNotKept() {
        TestServer { respond("x", headers = listOf("Set-Cookie" to "a=b")) }
            .use { server ->
                runBlocking { repeat(2) { SharedHttpClient.client.get(server.url("/")) } }
                assertEquals(listOf(null, null), server.requests.map { it.headers["Cookie"] })
            }
    }

    // Apple's client decodes it whatever the request asked for, and Ktor removes the length, which
    // is not the body's.
    @Test
    fun aCompressedBodyArrivesDecodedAndWithNoLength() {
        val hello = Base64.decode("H4sIAAAAAAAA/8tIzcnJBwCGphA2BQAAAA==")
        TestServer { respond(hello, headers = listOf("Content-Encoding" to "gzip")) }
            .use {
                runBlocking {
                    val response = SharedHttpClient.client.get(it.url("/"))
                    assertEquals("hello", response.bodyAsText())
                    assertNull(response.contentLength())
                }
            }
    }

    private companion object {
        const val FOUND = 302
    }
}
