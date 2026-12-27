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
