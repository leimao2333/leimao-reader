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

    private fun adapter(): LegadoSourceAdapter {
        val src = LegadoBookSource.parseOne(
            """{"bookSourceName":"fallback","bookSourceUrl":"https://example.com","bookSourceType":0}""",
        )
        val info = SourceInfo(
            id = "fallback_test",
            name = src.name,
            type = SourceType.NOVEL,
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
}
