package com.novage.p2pml.proxy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class SteeringTest {
    private val steering = Steering()

    private fun url(text: String) = assertNotNull(httpUrlOf(text))

    // The steering manifest for the player.
    private fun given(manifest: String) = runBlocking {
        steering.manifestForPlayer(manifest, url("https://s.example/steer")) { "local" }
    }

    private fun targetOf(url: String) = steering.targetOf(url(url))?.toString()

    private fun clone(replacement: String, id: String = "C", base: String = "A") =
        """{"BASE-ID":"$base","ID":"$id","URI-REPLACEMENT":{$replacement}}"""

    private fun manifest(vararg clones: String) =
        """{"VERSION":1,"PATHWAY-CLONES":[${clones.joinToString(",")}]}"""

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
        for (replacement in listOf(""""HOST":"b.example/x"""", """"HOST":"b.example?"""", "")) {
            assertEquals(manifest(clone(replacement)), given(manifest(clone(replacement))))
        }
        assertNull(targetOf("https://a.example/v?p2pml-pathway=C"))
        assertNull(targetOf("https://a.example/v"))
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
