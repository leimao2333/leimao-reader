package com.novelreader

import com.novelreader.core.reader.ReaderImageParser
import com.novelreader.domain.model.SourceFormat
import com.novelreader.domain.model.SourceInfo
import com.novelreader.domain.model.SourceType
import com.novelreader.source.legado.LegadoBookSource
import com.novelreader.source.legado.LegadoSourceAdapter
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 小说正文插图（v1.9.7.1）：正文 HTML 里的 `<img>` 必须换成阅读页能识别的
 * `![alt](绝对地址)` 段落，否则图片会在 `htmlToPlainText` 阶段被整个丢掉。
 */
class NovelInlineImageTest {

    private fun adapter(): LegadoSourceAdapter {
        val source = LegadoBookSource(
            name = "测试源",
            url = "https://site-v1971.test",
            type = 0,
            ruleContent = mapOf("content" to "div.content"),
        )
        return LegadoSourceAdapter(
            SourceInfo(
                id = "test_v1971",
                name = source.name,
                type = SourceType.NOVEL,
                baseUrl = source.url,
                format = SourceFormat.LEGADO,
            ),
            source,
        )
    }

    @Test
    fun `相对地址与懒加载字段都转成插图段落`() {
        val doc = Jsoup.parse(
            """
            <div class="content">
              <p>正文甲<img src="/images/a.jpg" alt="插图一"></p>
              <p>正文乙<img data-src="https://cdn-v1971.test/b.webp"></p>
              <p>正文丙<img src="https:\/\/cdn-v1971.test\/c.png"></p>
            </div>
            """.trimIndent(),
        )
        adapter().replaceNovelImages(doc, "https://site-v1971.test/chapter/1.html")

        val images = ReaderImageParser.parse(doc.wholeText())
        assertEquals(3, images.size)
        assertEquals("插图一", images[0].alt)
        assertEquals("https://site-v1971.test/images/a.jpg", images[0].source)
        assertEquals("https://cdn-v1971.test/b.webp", images[1].source)
        assertEquals("https://cdn-v1971.test/c.png", images[2].source)
        assertEquals("正文甲", ReaderImageParser.strip(doc.wholeText()).lines().first { it.isNotBlank() }.trim())
        assertEquals(0, doc.select("img").size)
    }

    @Test
    fun `脏地址与无地址图片不生成插图段落`() {
        val doc = Jsoup.parse(
            """
            <div><img src="undefined"><img data-src=""><img alt="只有说明"></div>
            """.trimIndent(),
        )
        adapter().replaceNovelImages(doc, "https://site-v1971.test/chapter/2.html")

        assertEquals(0, ReaderImageParser.parse(doc.wholeText()).size)
    }
}
