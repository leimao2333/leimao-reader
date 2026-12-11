package com.novelreader

import com.novelreader.domain.model.SourceFormat
import com.novelreader.domain.model.SourceInfo
import com.novelreader.domain.model.SourceType
import com.novelreader.source.legado.LegadoBookSource
import com.novelreader.source.legado.LegadoSourceAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书源规则失效时的通用兜底（v1.9.8.2）。
 *
 * 覆盖：正文 JSON 键名不同 / HTML 选择器不同、目录 JSON 结构不同 / HTML 规则对不上。
 */
class LegadoFallbackTest {

    private fun adapter(type: SourceType = SourceType.NOVEL): LegadoSourceAdapter {
        val sourceType = when (type) {
            SourceType.COMIC -> 2
            SourceType.VIDEO -> 3
            else -> 0
        }
        val src = LegadoBookSource.parseOne(
            """{"bookSourceName":"fallback","bookSourceUrl":"https://example.com","bookSourceType":$sourceType}""",
        )
        val info = SourceInfo(
            id = "fallback_test",
            name = src.name,
            type = type,
            baseUrl = src.url,
            format = SourceFormat.LEGADO,
        )
        return LegadoSourceAdapter(info, src)
    }

    private val longText = "第一章 开端。这是一段足够长的正文内容，用来验证通用兜底规则能在站点改版后仍然取到章节文本。"

    @Test
    fun `JSON 正文规则键名不同 仍能取到正文`() {
        val json = """{"code":200,"data":{"text":"$longText"}}"""
        assertEquals(longText, adapter().fallbackJsonText(json))
    }

    @Test
    fun `JSON 正文里的 HTML 片段转成纯文本`() {
        val json = """{"data":{"content":"<p>$longText</p>"}}"""
        val text = adapter().fallbackJsonText(json)
        assertTrue(text.contains("第一章 开端"))
        assertTrue(!text.contains("<p>"))
    }

    @Test
    fun `HTML 正文选择器不同 仍能取到正文`() {
        val html = """<html><body><nav>上一章 下一章 目录</nav><div class="chapter-content">$longText</div></body></html>"""
        assertEquals(longText, adapter().fallbackHtmlText(html))
    }

    @Test
    fun `短文本不当正文`() {
        assertEquals("", adapter().fallbackHtmlText("<html><body><div class=\"content\">下一章</div></body></html>"))
    }

    @Test
    fun `JSON 目录字段结构不同 仍能取到章节`() {
        val json = """{"result":{"list":[{"title":"第一章","link":"/1.html"},{"title":"第二章","link":"/2.html"}]}}"""
        val fields = adapter().fallbackJsonChapterFields(json)
        assertEquals(2, fields.size)
        assertEquals("第一章", fields[0]["chapterName"])
        assertEquals("/1.html", fields[0]["chapterUrl"])
    }

    @Test
    fun `没有可用数组的 JSON 目录兜底为空`() {
        assertTrue(adapter().fallbackJsonChapterFields("""{"code":500,"msg":"error"}""").isEmpty())
    }

    @Test
    fun `HTML 目录规则对不上时按章节链接兜底`() {
        val html = """
            <html><body>
              <a href="https://example.com/">首页</a>
              <a href="https://example.com/1.html">第一章 开端</a>
              <a href="https://example.com/2.html">第二章 深入</a>
            </body></html>
        """.trimIndent()
        val fields = adapter().fallbackTocLinks(listOf("https://example.com/" to html))
        assertEquals(2, fields.size)
        assertEquals("第一章 开端", fields[0]["chapterName"])
        assertEquals("https://example.com/1.html", fields[0]["chapterUrl"])
    }

    // ===== v1.9.8.4：漫画 / 视频的对称兜底 =====

    @Test
    fun `图片键名不同 仍能取到漫画图片`() {
        val json = """{"code":200,"data":{"pics":["https://cdn.example.com/1.jpg","https://cdn.example.com/2.png"]}}"""
        val urls = adapter(SourceType.COMIC).fallbackComicImages(json, "https://example.com/chapter/1")
        assertEquals(listOf("https://cdn.example.com/1.jpg", "https://cdn.example.com/2.png"), urls)
    }

    @Test
    fun `漫画规则落空时扫整页 img 并过滤图标`() {
        val html = """
            <html><body><div class="comic">
              <img src="/logo.svg"><img src="data:image/png;base64,AAAA">
              <img src="/c/1.jpg"><img data-src="/c/2.jpg">
            </div></body></html>
        """.trimIndent()
        val urls = adapter(SourceType.COMIC).fallbackComicImages(html, "https://example.com/chapter/1")
        assertEquals(listOf("https://example.com/c/1.jpg", "https://example.com/c/2.jpg"), urls)
    }

    @Test
    fun `双重编码的 JSON 图片列表仍能取到`() {
        val json = """{"data":"{\"images\":[\"https://cdn.example.com/a.webp\"]}"}"""
        val urls = adapter(SourceType.COMIC).fallbackComicImages(json, "https://example.com/1")
        assertEquals(listOf("https://cdn.example.com/a.webp"), urls)
    }

    @Test
    fun `视频键名不同 仍能取到 m3u8`() {
        val json = """{"data":{"playUrl":"https://cdn.example.com/v/index.m3u8?token=1"}}"""
        assertEquals(
            "https://cdn.example.com/v/index.m3u8?token=1",
            adapter(SourceType.VIDEO).fallbackVideoUrl(json),
        )
    }

    @Test
    fun `苹果CMS 多线路播放地址取第一条`() {
        val d = '$'
        val json = """{"vod_play_url":"线路一${d}${d}${d}第1集${d}https://cdn.example.com/1.m3u8#第2集${d}https://cdn.example.com/2.m3u8"}"""
        assertEquals(
            "https://cdn.example.com/1.m3u8",
            adapter(SourceType.VIDEO).fallbackVideoUrl(json),
        )
    }

    @Test
    fun `苹果CMS 多线路优先选集数最多的线路`() {
        val d = '$'
        val json = """{"vod_play_url":"线路一${d}${d}${d}预告${d}https://cdn.example.com/trailer.m3u8${d}${d}${d}线路二${d}第1集${d}https://cdn.example.com/1.m3u8#第2集${d}https://cdn.example.com/2.m3u8"}"""
        assertEquals(
            "https://cdn.example.com/1.m3u8",
            adapter(SourceType.VIDEO).fallbackVideoUrl(json),
        )
    }

    @Test
    fun `HTML 里扫 video 的播放地址`() {
        val html = """<html><body><video src="https://cdn.example.com/v/index.m3u8"></video></body></html>"""
        assertEquals(
            "https://cdn.example.com/v/index.m3u8",
            adapter(SourceType.VIDEO).fallbackVideoUrl(html),
        )
    }
}
