package com.novage.p2pml.proxy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PlaylistsTest {
    private val playlists = Playlists(url("https://a.example/master.m3u8?t=1"))

    private fun url(text: String) = assertNotNull(httpUrlOf(text))

    // The URL that the player asked for first, or its own when it was not redirected.
    private fun firstUrlOf(text: String) =
        playlists.requestOf(url(text))?.let { "${it.requestedUrl ?: text}" }

    private fun redirect(from: String, to: String) =
        playlists.redirected(url(from), assertNotNull(playlists.requestOf(url(from))), url(to))

    @Test
    fun onlyThePlaylistsOfTheStreamAreKnown() {
        val first = "https://a.example/master.m3u8?t=1"
        assertEquals(first, firstUrlOf(first))
        assertNull(firstUrlOf("https://a.example/master.m3u8?t=2"))
        assertNull(firstUrlOf("https://a.example/hd.m3u8"))
        playlists.add(listOf(url("https://b.example/hd.m3u8")))
        val refresh = "https://b.example/hd.m3u8?_HLS_msn=4"
        assertEquals(refresh, firstUrlOf(refresh))
    }

    @Test
    fun aRedirectKeepsTheFirstUrlAlongItsChain() {
        val a = "https://a.example/master.m3u8?t=1"
        redirect(a, "https://b.example/master.m3u8")
        assertEquals(a, firstUrlOf("https://b.example/master.m3u8"))
        redirect("https://b.example/master.m3u8", "https://c.example/master.m3u8?u=1")
        assertEquals(a, firstUrlOf("https://c.example/master.m3u8?u=1&_HLS_msn=4"))
        // One note for each playlist: the latest place.
        assertNull(firstUrlOf("https://b.example/master.m3u8"))
        redirect(a, "https://c.example/master.m3u8?u=2")
        assertEquals(a, firstUrlOf("https://c.example/master.m3u8?u=2"))
        assertNull(firstUrlOf("https://c.example/master.m3u8?u=1"))
        assertEquals(a, firstUrlOf(a))
    }

    @Test
    fun aPlayerCanWriteTheQueryAgain() {
        // As ExoPlayer does when it adds a parameter. The core knows only the URL of the master.
        val hd = "https://a.example/hd.m3u8?t=exp=1~acl=/*&b=x+y&a=%c3%a9%2f"
        playlists.add(listOf(url(hd)))
        val again =
            "https://a.example/hd.m3u8?a=%C3%A9%2F&b=x%20y&p2pml-pathway=C&t=exp%3D1%7Eacl%3D%2F%2A"
        redirect(again, "https://b.example/hd.m3u8")
        assertEquals(hd, firstUrlOf("https://b.example/hd.m3u8"))
        assertNull(firstUrlOf("https://a.example/hd.m3u8?t=exp=1~acl=/*&b=x%26y&a=%c3%a9%2f"))
    }

    @Test
    fun theCoreGetsThePathAsThePlayerEncodesIt() {
        // The master can have a space, which the core and the player encode.
        playlists.add(listOf(url("https://a.example/my video/hd.m3u8?b=1&a=2&c")))
        val asked = "https://a.example/my%20video/hd.m3u8?b=1&a=2&c"
        redirect(asked, "https://b.example/1.m3u8")
        assertEquals(asked, firstUrlOf("https://b.example/1.m3u8"))
        redirect(
            "https://a.example/my%20video/hd.m3u8?a=2&b=1&c=&p2pml-pathway=C",
            "https://b.example/2.m3u8",
        )
        assertEquals(asked, firstUrlOf("https://b.example/2.m3u8"))
        // The query too, when the player adds no such parameter.
        playlists.add(listOf(url("https://a.example/sd.m3u8?t=x y")))
        redirect("https://a.example/sd.m3u8?t=x%20y", "https://b.example/3.m3u8")
        assertEquals("https://a.example/sd.m3u8?t=x%20y", firstUrlOf("https://b.example/3.m3u8"))
    }

    @Test
    fun eachPlaylistHasARedirectOfItsOwn() {
        val hd = "https://a.example/hd.m3u8"
        val sd = "https://a.example/sd.m3u8"
        playlists.add(listOf(url(hd), url(sd)))
        redirect(hd, "https://b.example/hd.m3u8")
        redirect(sd, "https://b.example/sd.m3u8")
        assertEquals(hd, firstUrlOf("https://b.example/hd.m3u8"))
        assertEquals(sd, firstUrlOf("https://b.example/sd.m3u8"))
        // In turn: whichever is kept first, one of the two is wrong.
        for (playlist in listOf(hd, sd, hd)) {
            redirect(playlist, "https://b.example/break.m3u8")
            assertEquals(playlist, firstUrlOf("https://b.example/break.m3u8"))
        }
    }
}
