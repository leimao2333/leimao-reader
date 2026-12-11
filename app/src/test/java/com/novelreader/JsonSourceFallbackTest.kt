package com.novelreader

import com.novelreader.domain.model.SourceInfo
import com.novelreader.domain.model.SourceType
import com.novelreader.source.engine.JsonRuleSet
import com.novelreader.source.parser.JsonSourceAdapter
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 自研 JSON 源的漫画 / 视频通用兜底（v1.9.8.4）。
 *
 * 规则路径失效时仍应能从响应里取到图片 / 播放地址，口径与 Legado 侧一致。
 */
class JsonSourceFallbackTest {

    private fun adapter(type: SourceType): JsonSourceAdapter = JsonSourceAdapter(
        info = SourceInfo(
            id = "json_fallback",
            name = "fallback",
            type = type,
            baseUrl = "https://example.com",
        ),
        ruleSet = JsonRuleSet(
            name = "fallback",
            type = if (type == SourceType.VIDEO) "video" else "comic",
            baseUrl = "https://example.com",
        ),
    )

    @Test
    fun `JSON 图片键名不同仍能取到并转绝对地址`() {
        val json = """{"data":{"pics":["/c/1.jpg","/c/2.png"]}}"""
        assertEquals(
            listOf("https://example.com/c/1.jpg", "https://example.com/c/2.png"),
            adapter(SourceType.COMIC).fallbackImageUrls(json),
        )
    }

    @Test
    fun `双重编码 JSON 图片列表仍能取到`() {
        val json = """{"data":"{\"images\":[\"https://cdn.example.com/a.webp\"]}"}"""
        assertEquals(
            listOf("https://cdn.example.com/a.webp"),
            adapter(SourceType.COMIC).fallbackImageUrls(json),
        )
    }

    @Test
    fun `HTML 扫图会过滤图标占位图`() {
        val html = """
            <html><body><div class="comic">
              <img src="/c/1.jpg">
              <img src="/logo.png">
              <img data-src="/c/2.jpg">
            </div></body></html>
        """.trimIndent()
        assertEquals(
            listOf("https://example.com/c/1.jpg", "https://example.com/c/2.jpg"),
            adapter(SourceType.COMIC).fallbackImageUrls(html),
        )
    }

    @Test
    fun `苹果 CMS 多线路优先选集数最多的线路`() {
        val d = '$'
        val json = """{"data":{"vod_play_url":"线路一${d}${d}${d}预告${d}https://cdn.example.com/trailer.m3u8${d}${d}${d}线路二${d}第1集${d}https://cdn.example.com/1.m3u8#第2集${d}https://cdn.example.com/2.m3u8"}}"""
        assertEquals(
            "https://cdn.example.com/1.m3u8",
            adapter(SourceType.VIDEO).fallbackVideoAddress(json),
        )
    }

    @Test
    fun `HTML source 标签的播放地址仍能取到`() {
        val html = """<html><body><video><source src="https://cdn.example.com/v/index.m3u8"></video></body></html>"""
        assertEquals(
            "https://cdn.example.com/v/index.m3u8",
            adapter(SourceType.VIDEO).fallbackVideoAddress(html),
        )
    }
}
