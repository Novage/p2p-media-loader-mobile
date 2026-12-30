package com.novage.p2pml.proxy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SteeringTest {
    private val steering = Steering()

    private fun url(text: String) = assertNotNull(httpUrlOf(text))

    // The steering manifest of [server] for the player.
    private fun given(manifest: String, server: String = "https://s.example/steer") = runBlocking {
        steering.manifestForPlayer(manifest, url(server)) { "local" }
    }

    private fun targetOf(url: String) = steering.targetOf(url(url))?.toString()

    @Test
    fun aNewPathwayHasThePortOfTheOldOne() {
        given(
            manifest(clone(""""HOST":"N.example""""), clone(""""HOST":"n.example:9"""", id = "D"))
        )
        for ((old, new) in
            listOf(
                "https://a.example" to "https://n.example",
                "http://a.example:81" to "http://n.example:81",
                "https://[::1]:8" to "https://n.example:8",
                "https://[::1]" to "https://n.example",
            )) {
            assertEquals("$new/v.m3u8", targetOf("$old/v.m3u8?p2pml-pathway=C"))
        }
        assertEquals("https://n.example:9/v", targetOf("https://a.example/v?p2pml-pathway=D"))
    }

    @Test
    fun aPathwayOfANewPathwayHasItsHostToo() {
        given(
            manifest(
                clone(""""HOST":"n.example","PARAMS":{"a":"1","b":"1"}"""),
                clone(""""PARAMS":{"b":"2"}""", id = "D", base = "C"),
            )
        )
        assertEquals(
            "https://n.example/v?q=1&a=1&b=2",
            targetOf("https://a.example/v?q=1&p2pml-pathway=D"),
        )
    }

    @Test
    fun aPathwayThatNobodyNamedLeadsNowhere() {
        for (host in
            listOf("b.example/x", "b.example/", "b.example?", "b.example#", "u@b.example", "")) {
            val text = manifest(clone("\"HOST\":\"$host\""))
            assertEquals(text, given(text))
        }
        assertNull(targetOf("https://a.example/v?p2pml-pathway=C"))
        assertNull(targetOf("https://a.example/v"))
    }

    // Two definitions of one pathway, and a pathway made from it.
    private val withUrls = clone(""""PER-VARIANT-URIS":{"1":"https://w.example/v?sig=1"}""")
    private val withHost = clone(""""HOST":"n.example"""")
    private val madeFromIt = clone(""""HOST":"d.example"""", id = "D", base = "C")

    @Test
    fun aPathwayThatFirstHasWholeUrlsKeepsThem() {
        given(manifest(withUrls))
        assertEquals(manifest(withHost, madeFromIt), given(manifest(withHost, madeFromIt)))
        assertNull(targetOf("https://a.example/v?p2pml-pathway=D"))
    }

    @Test
    fun aPathwayThatFirstHasAHostKeepsIt() {
        given(manifest(withHost))
        given(manifest(withUrls, madeFromIt))
        assertEquals("https://n.example/v", targetOf("https://a.example/v?p2pml-pathway=C"))
        assertEquals("https://d.example/v", targetOf("https://a.example/v?p2pml-pathway=D"))
    }

    @Test
    fun aPathwayThatChangesNothingCanBeABase() {
        val none = """"PER-VARIANT-URIS":{},"PER-RENDITION-URIS":null"""
        given(
            manifest(
                clone(""""HOST":"n.example",$none"""),
                clone("", id = "D", base = "C"),
                clone(""""PARAMS":{"a[b]":"1"}""", id = "E", base = "D"),
            )
        )
        assertEquals(
            "https://n.example/v?a%5Bb%5D=1",
            targetOf("https://a.example/v?a%5bb%5d=0&p2pml-pathway=E"),
        )
    }

    @Test
    fun aManifestCanStartWithAByteOrderMark() {
        assertEquals(
            manifest(clone(""""PARAMS":{"p2pml-pathway":"C"}""")),
            given("\uFEFF" + manifest(clone(""""HOST":"n.example""""))),
        )
    }

    @Test
    fun aManifestThatIsTooDeepIsNoManifest() {
        val deep = "[".repeat(100_000)
        assertNull(given("""{"VERSION":1,"X":$deep"""))
        // The parser takes these for lists in lists too.
        assertNull(given("""{"VERSION":1,"X":${"[1]".repeat(100_000)}"""))
        assertNull(given("""{"X":[1]${"1]".repeat(100_000)}$deep"""))
        // The brackets in a string do not count, in either direction.
        assertNull(given("""{"X":"\\"${"]".repeat(100_000)}","Y":$deep"""))
        val brackets = """{"X":"$deep"}"""
        assertEquals(brackets, given(brackets))
    }

    @Test
    fun theNextUrlIsBesideTheOneBeforeOrAfterARedirect() {
        steering.add(url("https://s.example/steer"))
        steering.redirected(
            url("https://s.example/steer?_HLS_pathway=A"),
            url("https://t.example/deep/1"),
        )
        steering.redirected(url("https://t.example/deep/1"), url("https://t.example/deep/2"))
        // Another request that redirects is not for a steering server.
        steering.redirected(url("https://s.example/key"), url("https://s.example/key2"))
        given("""{"RELOAD-URI":"next"}""", server = "https://t.example/deep/2")
        for (next in listOf("https://s.example/next", "https://t.example/deep/next")) {
            assertTrue(steering.isServer(url(next)), next)
        }
        assertFalse(steering.isServer(url("https://s.example/key2")))
    }

    @Test
    fun aPathwayWithWholeUrlsStaysAsItIs() {
        // Its host, which can have signed URLs, would get the parameter.
        val urls = """"PER-VARIANT-URIS":{"v":"https://c.example/v"}"""
        for (first in listOf(urls, """"HOST":"n.example","PARAMS":{"t":"1"},$urls""")) {
            val text = manifest(clone(first), clone(""""HOST":"d.example"""", id = "D", base = "C"))
            assertEquals(text, given(text))
        }
        assertNull(targetOf("https://a.example/a?p2pml-pathway=D"))
    }
}
