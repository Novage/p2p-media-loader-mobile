package com.novage.p2pml.proxy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HttpUrlTest {
    @Test
    fun anOriginHasOneSpelling() {
        for (url in
            listOf(
                "https://cdn.example/a.ts?b=1",
                "HTTPS://CDN.example:443/a.ts?b=1",
                "https://cdn.example:/a.ts?b=1#part",
            )) {
            val parts = assertNotNull(httpUrlOf(url), url)
            assertEquals("https://cdn.example", parts.origin)
            assertEquals("/a.ts?b=1", parts.target)
        }
        assertEquals("http://cdn.example:8080", httpUrlOf("http://cdn.example:8080")?.origin)
        assertEquals("http://cdn.example:443", httpUrlOf("http://cdn.example:443")?.origin)
        assertEquals("http://[::1]", httpUrlOf("http://[::1]:80/a")?.origin)
        assertEquals("/?a=1", httpUrlOf("https://cdn.example?a=1")?.target)
    }

    @Test
    fun aUrlWithNoOriginForAPortHasNoParts() {
        for (url in
            listOf(
                "/a.ts",
                "a.ts",
                "skd://key",
                "data:text/plain,a",
                "https://",
                "https://a:b@c.example/",
            )) {
            assertNull(httpUrlOf(url), url)
        }
    }

    @Test
    fun aUriResolvesAgainstItsDocument() {
        val base = assertNotNull(httpUrlOf("https://cdn.example/live/hd/index.m3u8?t=1/2"))
        for ((uri, url) in
            listOf(
                "a.ts" to "https://cdn.example/live/hd/a.ts",
                "../sd/a.ts?x=../b" to "https://cdn.example/live/sd/a.ts?x=../b",
                "./a/./b/../c.ts" to "https://cdn.example/live/hd/a/c.ts",
                "../../../a.ts" to "https://cdn.example/a.ts",
                ".." to "https://cdn.example/live/",
                "/a//b.ts" to "https://cdn.example/a//b.ts",
                "?t=3" to "https://cdn.example/live/hd/index.m3u8?t=3",
                "//Other.example/a.ts" to "https://other.example/a.ts",
                "http://other.example/a/../b.ts" to "http://other.example/b.ts",
                "" to "https://cdn.example/live/hd/index.m3u8?t=1/2",
            )) {
            assertEquals(url, resolve(uri, base).toString(), uri)
        }
        assertNull(resolve("skd://key", base))
    }

    @Test
    fun aRedirectFromHttpsToHttpHasNoLocalUrl() {
        val url = assertNotNull(httpUrlOf("https://a.example/1.ts"))
        assertEquals("https://b.example/2", redirectTarget("//b.example/2", url).toString())
        assertNull(redirectTarget("http://b.example/2", url))
        val plain = assertNotNull(httpUrlOf("http://a.example/1.ts"))
        assertEquals("http://b.example/2", redirectTarget("http://b.example/2", plain).toString())
        assertEquals("https://b.example/2", redirectTarget("https://b.example/2", plain).toString())
    }

    @Test
    fun aPlaylistHasOneKeyWhateverThePlayerDoesWithItsUrl() {
        val key = keyOf("https://cdn.example/a b/\u00e9|1.m3u8?t=x y&n=1")
        for (request in
            listOf(
                "https://cdn.example/a%20b/%C3%A9%7C1.m3u8?t=x%20y&n=1",
                "https://cdn.example/a%20b/%C3%A9|1.m3u8?t=x%20y&n=1&_HLS_msn=5&_HLS_part=2",
                "https://cdn.example/a%20b/%C3%A9%7C1.m3u8?CMCD=br%3D1&t=x%20y&n=1",
            )) {
            assertEquals(key, keyOf(request), request)
        }
        // Some players send the URL as written, and others resolve it.
        assertEquals(keyOf("https://a.example/a/../b"), keyOf("https://a.example/b"))
        // The parameters of a refresh leave no empty query.
        assertEquals(keyOf("https://a.example/a"), keyOf("https://a.example/a?_HLS_msn=5"))
        assertEquals(keyOf("https://a.example/a?"), keyOf("https://a.example/a?_HLS_msn=5"))
        // As AVPlayer writes the value of a variable, and as ExoPlayer does.
        assertEquals(keyOf("https://a.example/a?t=b+c"), keyOf("https://a.example/a?t=b%20c"))
        for (other in
            listOf(
                "https://cdn.example/a b/\u00e9|1.m3u8?t=x y&n=2",
                "https://cdn.example/a b/\u00e9|1.m3u8",
                "http://cdn.example/a b/\u00e9|1.m3u8?t=x y&n=1",
            )) {
            assertNotEquals(key, keyOf(other), other)
        }
    }

    private fun keyOf(url: String) = playlistKey(assertNotNull(httpUrlOf(url)))
}
