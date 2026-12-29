package com.novage.p2pml.proxy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlaylistLinksTest {
    private val url = assertNotNull(httpUrlOf("https://cdn.example/live/master.m3u8?t=1"))
    private val ports =
        mapOf(
            "https://cdn.example" to "http://127.0.0.1:1",
            "https://b.example" to "http://127.0.0.1:2",
        )

    // Each line's text after the rewrite, by its text before.
    private fun rewritten(vararg lines: String): List<String> {
        val links = PlaylistLinks(lines.joinToString("\n"), url)
        return links.rewrite(ports::getValue).split("\n")
    }

    @Test
    fun aMasterLeadsToItsVariantsAndItsAudioAndVideo() {
        val text =
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="x,URI=y",URI="https://b.example/audio.m3u8?a=1,2"
            #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="v",URI="angle.m3u8",NAME="v"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="in the variant"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",URI="https://b.example/subtitles.m3u8"
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=1,URI="https://b.example/iframes.m3u8"
            #EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI="https://b.example/key"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            # A comment.
            //B.example:443/hd.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2
            sd/index.m3u8
            """
                .trimIndent()
        val links = PlaylistLinks(text, url)
        assertEquals(
            listOf(
                "https://b.example/audio.m3u8?a=1,2",
                "https://cdn.example/live/angle.m3u8",
                "https://b.example/hd.m3u8",
                "https://cdn.example/live/sd/index.m3u8",
            ),
            links.playlists.map { it.toString() },
        )
        assertEquals(setOf("https://b.example"), links.origins)
        assertEquals(
            text
                .replace("https://b.example/audio", "http://127.0.0.1:2/audio")
                .replace("//B.example:443/hd", "http://127.0.0.1:2/hd"),
            links.rewrite(ports::getValue),
        )
    }

    @Test
    fun aMasterWithASteeringServerHasOnlyLocalUrls() {
        // The core still gets no subtitles and no I-frames.
        val text =
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",URI="https://b.example/subtitles.m3u8"
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=1,URI="https://b.example/iframes.m3u8"
            #EXT-X-CONTENT-STEERING:SERVER-URI="https://b.example/steering"
            #EXT-X-STREAM-INF:BANDWIDTH=1
            https://b.example/hd.m3u8
            #EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI="https://c.example/key"
            """
                .trimIndent()
        val links = PlaylistLinks(text, url)
        assertEquals("https://b.example/steering", links.steering.single().toString())
        assertEquals("https://b.example/hd.m3u8", links.playlists.single().toString())
        assertEquals(
            text.replace("https://b.example", "http://127.0.0.1:2"),
            links.rewrite(ports::getValue),
        )
    }

    @Test
    fun aRelativeSteeringServerStaysAsItIs() {
        val text = "#EXTM3U\n#EXT-X-CONTENT-STEERING:SERVER-URI=\"/steer?a=1\",PATHWAY-ID=\"A\"\n"
        val links = PlaylistLinks(text, url)
        assertEquals("https://cdn.example/steer?a=1", links.steering.single().toString())
        assertEquals(text, links.rewrite(ports::getValue))
    }

    @Test
    fun aMediaPlaylistLeadsToItsSegmentsOnly() {
        val text =
            "#EXTM3U\r\n" +
                "#EXT-X-MAP:URI=\"https://b.example/init.mp4\"\r\n" +
                "#EXT-X-KEY:METHOD=AES-128,URI=\"https://b.example/key\"\r\n" +
                "#EXTINF:4,\r\n" +
                "  https://b.example/1.m4s?a=b \t\r\n" +
                "#EXTINF:4,\r\n" +
                "#EXT-X-BYTERANGE:10@0\r\n" +
                "2.m4s\r\n" +
                "#EXT-X-PART:DURATION=1,URI=\"https://b.example/3.1.m4s\"\r\n" +
                "#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"https://b.example/3.2.m4s\"\r\n"
        val links = PlaylistLinks(text, url)
        assertTrue(links.playlists.isEmpty())
        assertEquals(
            text.replace("https://b.example/1", "http://127.0.0.1:2/1"),
            links.rewrite(ports::getValue),
        )
    }

    @Test
    fun aRelativeUrlStaysAsItIs() {
        val lines = arrayOf("#EXTM3U", "a.ts", "/b.ts", "../c.ts", "?d", "\u00e9 f.ts", "")
        assertEquals(lines.toList(), rewritten(*lines))
    }

    @Test
    fun aUrlKeepsItsPathAndQueryAsWritten() {
        assertEquals(
            listOf("http://127.0.0.1:2/a b/../%7e.ts?q=\u00e9&&r", "http://127.0.0.1:1/?q"),
            rewritten("HTTPS://b.example/a b/../%7e.ts?q=\u00e9&&r", "https://cdn.example?q"),
        )
    }

    @Test
    fun aUrlThatTheServerHasNoPortForStays() {
        val lines = arrayOf("https://user:key@b.example/a.ts", "ftp://b.example/a.ts", "data:,a")
        assertEquals(lines.toList(), rewritten(*lines))
    }

    @Test
    fun aVariableIsWrittenInlineOnlyInARewrittenUrl() {
        val defined =
            arrayOf(
                "#EXT-X-DEFINE:NAME=\"base\",VALUE=\"https://b.example/x\"",
                "#EXT-X-DEFINE:NAME=\"n\",VALUE=\"7\"",
                "#EXT-X-DEFINE:IMPORT=\"token\"",
            )
        assertEquals(
            defined.toList() +
                listOf(
                    "http://127.0.0.1:2/x/7.ts?t={\$token}",
                    "{\$n}/a.ts",
                    "#EXT-X-MEDIA:TYPE=AUDIO,URI=\"http://127.0.0.1:2/x/a.m3u8\",NAME=\"{\$n}\"",
                ),
            rewritten(
                *defined,
                "{\$base}/{\$n}.ts?t={\$token}",
                "{\$n}/a.ts",
                "#EXT-X-MEDIA:TYPE=AUDIO,URI=\"{\$base}/a.m3u8\",NAME=\"{\$n}\"",
            ),
        )
    }

    @Test
    fun aVariableCanUseTheOnesBeforeIt() {
        val lines =
            arrayOf(
                "#EXT-X-DEFINE:NAME=\"host\",VALUE=\"b.example\"",
                "#EXT-X-DEFINE:NAME=\"base\",VALUE=\"https://{\$host}/x\"",
            )
        assertEquals("http://127.0.0.1:2/x/1.ts", rewritten(*lines, "{\$base}/1.ts").last())
    }

    @Test
    fun aVariableCanComeFromTheQueryOfThePlaylist() {
        val master = assertNotNull(httpUrlOf("https://cdn.example/m.m3u8?my_t=0&t=a%2Fb+c&t=2"))
        val text =
            "#EXTM3U\n#EXT-X-DEFINE:QUERYPARAM=\"t\"\n#EXT-X-DEFINE:QUERYPARAM=\"none\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=1\nsd.m3u8?t={\$t}\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=2\nhd.m3u8?t={\$none}\n"
        val links = PlaylistLinks(text, master)
        assertEquals(
            listOf(
                "https://cdn.example/sd.m3u8?t=a/b+c",
                "https://cdn.example/hd.m3u8?t={\$none}",
            ),
            links.playlists.map { it.toString() },
        )
        // The player puts the value in itself.
        assertEquals(text, links.rewrite(ports::getValue))
    }

    @Test
    fun aValueOfTheQueryIsNeverWritten() {
        // Also when it cannot be decoded.
        for (value in listOf("1", "a+b", "%22", "%0A", "50%", "%zz")) {
            val master = assertNotNull(httpUrlOf("https://cdn.example/m.m3u8?t=$value"))
            val text =
                "#EXT-X-DEFINE:QUERYPARAM=\"t\"\n#EXT-X-DEFINE:NAME=\"q\",VALUE=\"?t={\$t}\"\n" +
                    "https://b.example/1.ts?t={\$t}\nhttps://{\$t}/2.ts\nhttps://b.example/3.ts{\$q}"
            assertEquals(
                text
                    .replace("https://b", "http://127.0.0.1:2")
                    .replace(":2.example", ":2")
                    .replace("{\$q}", "?t={\$t}"),
                PlaylistLinks(text, master).rewrite(ports::getValue),
            )
        }
    }

    @Test
    fun aUrlWhoseHostOnlyThePlayerKnowsStays() {
        val lines = arrayOf("#EXT-X-DEFINE:IMPORT=\"cdn\"", "https://{\$cdn}/1.ts")
        assertEquals(lines.toList(), rewritten(*lines))
    }

    @Test
    fun aPlaylistStartsWithItsTag() {
        assertTrue(isPlaylist("#EXTM3U\n#EXTINF:4,"))
        assertTrue(isPlaylist("\uFEFF \r\n#EXTM3U"))
        assertFalse(isPlaylist("<MPD></MPD>"))
        assertFalse(isPlaylist("<html>#EXTM3U"))
        assertFalse(isPlaylist(""))
    }
}
