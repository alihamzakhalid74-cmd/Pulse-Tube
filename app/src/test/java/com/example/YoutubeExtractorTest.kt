package com.example

import com.example.network.YoutubeExtractor
import com.example.network.YoutubeSearchFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeExtractorTest {

    @Test
    fun testExtractVideoIdFromStandardUrl() {
        val url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        assertEquals("dQw4w9WgXcQ", YoutubeExtractor.extractVideoId(url))
    }

    @Test
    fun testExtractVideoIdFromShortUrl() {
        val url = "https://youtu.be/kJQP7kiw5Fk?si=abcdef"
        assertEquals("kJQP7kiw5Fk", YoutubeExtractor.extractVideoId(url))
    }

    @Test
    fun testExtractVideoIdFromShortsAndMusicUrls() {
        assertEquals("9bZkp7q19f0", YoutubeExtractor.extractVideoId("https://www.youtube.com/shorts/9bZkp7q19f0"))
        assertEquals("aqz-KE-bpKQ", YoutubeExtractor.extractVideoId("https://music.youtube.com/watch?v=aqz-KE-bpKQ"))
        assertEquals("aqz-KE-bpKQ", YoutubeExtractor.extractVideoId("https://www.youtube.com/live/aqz-KE-bpKQ"))
    }

    @Test
    fun testExtractPlaylistIdAndDetection() {
        val playlistUrl = "https://www.youtube.com/playlist?list=PLrAXtmErZgOdP_8GztsuKi9fqloDQsEg4"
        assertEquals("PLrAXtmErZgOdP_8GztsuKi9fqloDQsEg4", YoutubeExtractor.extractPlaylistId(playlistUrl))
        assertTrue(YoutubeExtractor.isPlaylistUrl(playlistUrl))

        val singleVideoWithList = "https://www.youtube.com/watch?v=aqz-KE-bpKQ&list=PLrAXtmErZgOdP_8GztsuKi9fqloDQsEg4"
        assertFalse(YoutubeExtractor.isPlaylistUrl(singleVideoWithList))
    }

    @Test
    fun testIsYouTubeUrlVsSearchQuery() {
        assertTrue(YoutubeExtractor.isYouTubeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(YoutubeExtractor.isYouTubeUrl("https://youtu.be/aqz-KE-bpKQ"))
        assertTrue(YoutubeExtractor.isYouTubeUrl("https://www.youtube.com/playlist?list=PL123"))
        assertTrue(YoutubeExtractor.isYouTubeUrl("https://www.youtube-nocookie.com/embed/aqz-KE-bpKQ"))
        assertTrue(YoutubeExtractor.isYouTubeUrl("aqz-KE-bpKQ"))

        assertFalse(YoutubeExtractor.isYouTubeUrl("lofi chill beats"))
        assertFalse(YoutubeExtractor.isYouTubeUrl("android kotlin compose tutorial"))
        assertFalse(YoutubeExtractor.isYouTubeUrl("   "))
    }

    @Test
    fun testMessySharedAndWrappedUrls() {
        val sharedWithNewlineAndTitle = "Amazing Track!\nhttps://youtu.be/dQw4w9WgXcQ?si=share123\nCheck it out"
        assertTrue(YoutubeExtractor.isYouTubeUrl(sharedWithNewlineAndTitle))
        assertEquals("dQw4w9WgXcQ", YoutubeExtractor.extractVideoId(sharedWithNewlineAndTitle))

        val withoutScheme = "youtu.be/aqz-KE-bpKQ?t=42"
        assertTrue(YoutubeExtractor.isYouTubeUrl(withoutScheme))
        assertEquals("aqz-KE-bpKQ", YoutubeExtractor.extractVideoId(withoutScheme))

        val shortsWithTrailingSlash = "https://youtube.com/shorts/9bZkp7q19f0/"
        assertEquals("9bZkp7q19f0", YoutubeExtractor.extractVideoId(shortsWithTrailingSlash))

        val watchWithLeadingParams = "https://m.youtube.com/watch?app=desktop&v=kJQP7kiw5Fk&feature=share"
        assertEquals("kJQP7kiw5Fk", YoutubeExtractor.extractVideoId(watchWithLeadingParams))

        val attributionLink = "https://www.youtube.com/attribution_link?a=abc&u=%2Fwatch%3Fv%3Daqz-KE-bpKQ%26feature%3Dshare"
        assertEquals("aqz-KE-bpKQ", YoutubeExtractor.extractVideoId(attributionLink))

        val quotedUrl = "\"https://www.youtube.com/watch/dQw4w9WgXcQ\""
        assertTrue(YoutubeExtractor.isYouTubeUrl(quotedUrl))
        assertEquals("dQw4w9WgXcQ", YoutubeExtractor.extractVideoId(quotedUrl))

        val shortEmbed = "https://www.youtube.com/e/9bZkp7q19f0"
        assertEquals("9bZkp7q19f0", YoutubeExtractor.extractVideoId(shortEmbed))

        val uppercaseShortUrl = "HTTPS://YOUTU.BE/dQw4w9WgXcQ?SI=SHARE"
        assertTrue(YoutubeExtractor.isYouTubeUrl(uppercaseShortUrl))
        assertEquals("dQw4w9WgXcQ", YoutubeExtractor.extractVideoId(uppercaseShortUrl))

        val uppercaseShortsUrl = "https://YouTube.com/Shorts/9bZkp7q19f0"
        assertEquals("9bZkp7q19f0", YoutubeExtractor.extractVideoId(uppercaseShortsUrl))

        val googleRedirectUrl = "https://www.google.com/url?q=https%3A%2F%2Fyoutu.be%2Faqz-KE-bpKQ"
        assertTrue(YoutubeExtractor.isYouTubeUrl(googleRedirectUrl))
        assertEquals("aqz-KE-bpKQ", YoutubeExtractor.extractVideoId(googleRedirectUrl))
    }

    @Test
    fun testYoutubeSearchFilterParams() {
        assertNull(YoutubeSearchFilter.ALL.spParam)
        assertEquals("EgIQAQ%3D%3D", YoutubeSearchFilter.VIDEOS.spParam)
        assertEquals("EgIQAw%3D%3D", YoutubeSearchFilter.PLAYLISTS.spParam)
    }

    @Test
    fun testCipherOpsParsing() {
        val mockJs = """
            var ab={cd:function(a){a.reverse()},ef:function(a,b){a.splice(0,b)},gh:function(a,b){var c=a[0];a[0]=a[b%a.length];a[b%a.length]=c}};
            var xyz=function(a){a=a.split("");ab.gh(a,2);ab.cd(a,0);ab.ef(a,1);return a.join("")};
        """.trimIndent()
        val ops = com.example.network.YoutubeCipherHelper.parseCipherOpsFromJs(mockJs)
        assertEquals(3, ops.size)

        val minifiedJs = """
            var x=1,k2={r:function(a){a.reverse()},s:function(a,b){a.splice(0,b)},w:function(a,b){var t=a[0];a[0]=a[b%a.length];a[b%a.length]=t}},y=2;
            decFn=function(a){a=a.split("");k2.w(a,3);k2.r(a,0);return a.join("")};
        """.trimIndent()
        val minOps = com.example.network.YoutubeCipherHelper.parseCipherOpsFromJs(minifiedJs)
        assertEquals(2, minOps.size)
    }
}
