package com.kudo.android

import com.kudo.android.ui.topic.ArticleBlock
import com.kudo.android.ui.topic.ArticleVideoSource
import com.kudo.android.ui.topic.parseArticle
import org.junit.Assert.*
import org.junit.Test

class ArticleVideoParserTest {
    @Test fun videoIsNotAnOpenWebpagePlaceholder() {
        val block = parseArticle("""<div class="video-container"><video controls poster="/cover.jpg"><source src="/uploads/demo.mp4" type="video/mp4"></video></div>""").single()
        assertFalse("视频应保留播放能力，不能变成打开媒体网页的占位卡片", block is ArticleBlock.Embed)
        assertTrue(block is ArticleBlock.Video)
    }

    @Test fun paragraphVideoSurvivesBetweenBeforeAndAfterText() {
        val blocks = parseArticle("""<p>播放前<strong>说明</strong><video src="/demo.mp4"></video>播放后</p>""")
        assertEquals("段落内的视频及前后文字都必须保留", 3, blocks.size)
        assertTrue((blocks.first() as ArticleBlock.TextBlock).html.contains("<strong>说明</strong>"))
        assertTrue(blocks[1] is ArticleBlock.Video)
        assertTrue((blocks.last() as ArticleBlock.TextBlock).html.contains("播放后"))
    }

    @Test fun spoilerVideoStaysInsideItsSpoiler() {
        val blocks = parseArticle("""<p>前<span class="spoiler"><video src="/secret.mp4"></video></span>后</p>""")
        assertEquals(3, blocks.size)
        val spoiler = blocks[1] as ArticleBlock.Spoiler
        assertTrue(spoiler.blocks.single() is ArticleBlock.Video)
    }

    @Test fun reportedTopicKeepsItsSourceAndCoverWithoutInventingAHeight() {
        val video = parseArticle("""<video controls poster="https://cdn3.ldstatic.com/original/4X/b/7/4/b74b255e7b4f9cd157dfd594f6625b1ecb4596d3.jpeg" width="640"><source src="https://dl.cometix.dev/temp/01eb1257a6720cb24f037001a23fe3f06d_3101.mp4" type="video/mp4"></video>""").single() as ArticleBlock.Video
        assertEquals(listOf(ArticleVideoSource("https://dl.cometix.dev/temp/01eb1257a6720cb24f037001a23fe3f06d_3101.mp4", "video/mp4")), video.sources)
        assertEquals("https://cdn3.ldstatic.com/original/4X/b/7/4/b74b255e7b4f9cd157dfd594f6625b1ecb4596d3.jpeg", video.poster)
        assertNull(video.ratio)
    }

    @Test fun sourcesKeepPriorityNormalizeAddressesAndDecodeQueryEntities() {
        val video = parseArticle("""<video src="/first.mp4?x=1&amp;y=2" poster="/cover.jpg" width="1920" height="1080"><source src="/first.mp4?x=1&amp;y=2"><source src="//cdn.example.com/second.webm" type="VIDEO/WEBM; codecs=vp9"><source src="/stream.m3u8" type="application/vnd.apple.mpegurl"></video>""").single() as ArticleBlock.Video
        assertEquals(listOf("https://linux.do/first.mp4?x=1&y=2", "https://cdn.example.com/second.webm", "https://linux.do/stream.m3u8"), video.sources.map { it.url })
        assertEquals("video/webm", video.sources[1].mimeType)
        assertEquals("https://linux.do/cover.jpg", video.poster)
        assertEquals(16f / 9f, video.ratio!!, .001f)
    }

    @Test fun invalidMediaCannotBecomeAPlayerButValidFallbackSurvives() {
        for (raw in listOf("javascript:alert(1)", "data:video/mp4;base64,a", "file:///sdcard/demo.mp4", "http://example.com/v.mp4", "https://user:pass@example.com/v.mp4", "")) {
            assertTrue(parseArticle("""<video src="$raw"></video>""").isEmpty())
            val video = parseArticle("""<video src="$raw" poster="$raw" width="NaN" height="1"><source src="/valid.mp4"><source src="/page" type="text/html"></video>""").single() as ArticleBlock.Video
            assertEquals(listOf(ArticleVideoSource("https://linux.do/valid.mp4")), video.sources)
            assertNull(video.poster)
            assertNull(video.ratio)
        }
    }

    @Test fun nestedVideoKeepsQuotesListsDetailsAndImageGallerySeparate() {
        val html = """<video src="/v.mp4" poster="/cover.jpg"></video>"""
        val blocks = parseArticle("""<blockquote>$html</blockquote><details><summary>视频</summary>$html</details><ul><li>前${html}后</li></ul><p><img src="/photo.jpg"></p>""")
        assertTrue((blocks[0] as ArticleBlock.Quote).blocks.single() is ArticleBlock.Video)
        assertTrue((blocks[1] as ArticleBlock.Details).blocks.single() is ArticleBlock.Video)
        val list = (blocks[2] as ArticleBlock.ListBlock).items.single().blocks
        assertEquals(3, list.size)
        assertTrue(list[1] is ArticleBlock.Video)
        assertEquals(1, blocks.filterIsInstance<ArticleBlock.Image>().size)
    }
}
