package com.novelreader

import com.novelreader.core.util.MediaFallbackRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 漫画 / 视频共享兜底规则（v1.9.8.6）。
 *
 * 规则参考 legado 漫画方案、Venera 图片字段口径与 MoonTV 的 vod_play_url 拆分。
 */
class MediaFallbackRulesTest {

    // ===== 漫画图片 =====

    @Test
    fun `漫画图片优先取 data-original 而不是占位 src`() {
        val html = """<img src="/placeholder.jpg" data-original="/real/1.jpg">"""
        assertEquals(
            listOf("https://example.com/real/1.jpg"),
            MediaFallbackRules.collectComicImages(html, "https://example.com/chapter/1"),
        )
    }

    @Test
    fun `srcset 取最大分辨率而不是最后一档`() {
        val html = """<img src="/small.jpg" srcset="/640.jpg 640w, /1280.jpg 1280w, /960.jpg 960w">"""
        assertEquals(
            listOf("https://example.com/1280.jpg"),
            MediaFallbackRules.collectComicImages(html, "https://example.com/chapter/1"),
        )
    }

    @Test
    fun `noscript 与背景图里的图片也能兜底`() {
        val html = """
            <div>
              <noscript><img src="/n/1.jpg"></noscript>
              <div style="background-image:url('/bg/1.jpg')"></div>
            </div>
        """.trimIndent()
        val urls = MediaFallbackRules.collectComicImages(html, "https://example.com/chapter/1")
        assertTrue(urls.contains("https://example.com/n/1.jpg"))
        assertTrue(urls.contains("https://example.com/bg/1.jpg"))
    }

    @Test
    fun `JSON 未知键按图片特征兜底`() {
        val json = """{"foo":{"bar":"https://cdn.example.com/a/1.jpg"}}"""
        assertEquals(
            listOf("https://cdn.example.com/a/1.jpg"),
            MediaFallbackRules.collectComicImages(json, "https://example.com"),
        )
    }

    @Test
    fun `JSON 字符串里的 HTML 图片也能兜底`() {
        val json = """{"data":"<img src='/h/1.jpg'>"}"""
        assertEquals(
            listOf("https://example.com/h/1.jpg"),
            MediaFallbackRules.collectComicImages(json, "https://example.com"),
        )
    }

    @Test
    fun `长 data image 保留 短占位丢弃`() {
        val long = "data:image/png;base64," + "A".repeat(200)
        assertEquals(
            listOf(long),
            MediaFallbackRules.collectComicImages("""{"img":"$long"}""", "https://example.com"),
        )
        assertTrue(
            MediaFallbackRules.collectComicImages(
                """{"img":"data:image/png;base64,AAAA"}""",
                "https://example.com",
            ).isEmpty(),
        )
    }

    // ===== 视频地址 =====

    @Test
    fun `视频地址支持 JS 转义斜杠`() {
        val json = "{\"url\":\"https:\\/\\/cdn.example.com\\/v\\/index.m3u8\"}"
        assertEquals(
            "https://cdn.example.com/v/index.m3u8",
            MediaFallbackRules.collectVideoUrl(json, "https://example.com"),
        )
    }

    @Test
    fun `视频地址支持协议相对 URL`() {
        val html = """<video src="//cdn.example.com/v/index.m3u8"></video>"""
        assertEquals(
            "https://cdn.example.com/v/index.m3u8",
            MediaFallbackRules.collectVideoUrl(html, "https://example.com"),
        )
    }

    @Test
    fun `视频地址支持 og video meta`() {
        val html = """<meta property="og:video" content="https://cdn.example.com/v/x.mp4">"""
        assertEquals(
            "https://cdn.example.com/v/x.mp4",
            MediaFallbackRules.collectVideoUrl(html, "https://example.com"),
        )
    }

    @Test
    fun `视频地址支持 JSONP 包裹`() {
        val jsonp = """cb({"data":{"playUrl":"https://cdn.example.com/v/index.m3u8"}})"""
        assertEquals(
            "https://cdn.example.com/v/index.m3u8",
            MediaFallbackRules.collectVideoUrl(jsonp, "https://example.com"),
        )
    }

    @Test
    fun `苹果 CMS 播放列表支持 URL 编码分隔符`() {
        val encoded = "线路一%24%24%24第1集%24https://cdn.example.com/1.m3u8" +
            "%23第2集%24https://cdn.example.com/2.m3u8"
        assertEquals(
            "https://cdn.example.com/1.m3u8",
            MediaFallbackRules.firstPlayableFromPlaylist(encoded),
        )
    }

    @Test
    fun `视频地址支持 mpd 清单`() {
        val json = """{"url":"https://cdn.example.com/v/manifest.mpd"}"""
        assertEquals(
            "https://cdn.example.com/v/manifest.mpd",
            MediaFallbackRules.collectVideoUrl(json, "https://example.com"),
        )
    }
}
