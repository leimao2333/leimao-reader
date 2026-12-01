package com.novelreader

import com.google.gson.JsonParser
import com.novelreader.domain.model.SourceFormat
import com.novelreader.domain.model.SourceInfo
import com.novelreader.domain.model.SourceType
import com.novelreader.source.legado.LegadoBookSource
import com.novelreader.source.legado.LegadoSourceAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SF 轻小说系三条源规则（🔶SF轻小说 / 日轻小说 / 安轻小说）的离线读取验证。
 *
 * 三条规则的接口与字段完全一致，差别只在 baseUrl / header，所以这里用一份 fixture
 * 覆盖它们的公共链路：搜索 → 详情 → 目录（volumeList 两层展开）→ 正文。
 */
class SfacgRulesTest {

    private fun adapter(): LegadoSourceAdapter {
        val src = LegadoBookSource.parseOne(
            """{"bookSourceName":"sf","bookSourceUrl":"https://api.sfacg.com","bookSourceType":0}""",
        )
        val info = SourceInfo(
            id = "sf_test",
            name = src.name,
            type = SourceType.NOVEL,
            baseUrl = src.url,
            format = SourceFormat.LEGADO,
        )
        return LegadoSourceAdapter(info, src)
    }

    private val searchJson = """{"Novels":[{"NovelID":12345,"NovelName":"仙子，再哈气","AuthorName":"合雪","TypeName":"轻小说","NovelCover":"abc.jpg"}]}"""

    private val detailJson = """{"data":{"novelId":12345,"novelName":"仙子，再哈气","authorName":"合雪","typeName":"轻小说","charCount":100000,"novelCover":"abc.jpg","expand":{"intro":"简介","latestChapter":{"title":"第三章"}}}}"""

    private val tocJson = """
        {"data":{"volumeList":[
          {"volumeName":"第一卷","chapterList":[
            {"chapId":111,"title":"第一章 开端","isVip":false,"updateTime":1},
            {"chapId":112,"title":"第二章 深入","isVip":false,"updateTime":2}
          ]},
          {"volumeName":"第二卷","chapterList":[
            {"chapId":211,"title":"第三章 归来","isVip":true,"updateTime":3}
          ]}
        ]}}
    """.trimIndent()

    private val chapterJson = """{"data":{"expand":{"content":"<p>正文内容一</p><p>正文内容二</p>"}}}"""

    private val tocRule = mapOf(
        "chapterList" to "$.data.volumeList[*].chapterList[*]",
        "chapterName" to "$.title",
        "chapterUrl" to "https://minipapi.sfacg.com/pas/mpapi/Chaps/{{$.chapId}}?expand=content,needFireMoney,originNeedFireMoney,tsukkomi&autoOrder=false",
        "isVip" to "$.isVip",
        "updateTime" to "$.updateTime",
    )

    @Test
    fun `搜索字段 Novels 数组可直接取到`() {
        val a = adapter()
        val root = JsonParser.parseString(searchJson).asJsonObject.getAsJsonArray("Novels")[0]
        assertEquals("仙子，再哈气", a.renderJsonRule("$.NovelName", root))
        assertEquals("合雪", a.renderJsonRule("$.AuthorName", root))
        assertEquals("轻小说", a.renderJsonRule("$.TypeName", root))
    }

    @Test
    fun `目录地址模板用 data 包装内的 novelId 渲染`() {
        val raw = "https://minipapi.sfacg.com/pas/mpapi/novels/{{$.data.novelId}}/dirs"
        val url = adapter().resolveTocUrl(raw, detailJson, "https://minipapi.sfacg.com/pas/mpapi/novels/12345")
        assertEquals("https://minipapi.sfacg.com/pas/mpapi/novels/12345/dirs", url)
    }

    @Test
    fun `volumeList 两层星号投影能展开成全部章节`() {
        val a = adapter()
        val root = JsonParser.parseString(tocJson)
        val (arr, _) = a.resolveJsonList(root, tocRule["chapterList"])
        assertEquals(3, arr?.size())
    }

    @Test
    fun `目录字段表能渲染 chapId 地址与标题`() {
        val a = adapter()
        val fields = a.extractJsonResults(
            tocJson,
            tocRule,
            "https://minipapi.sfacg.com/pas/mpapi/novels/12345/dirs",
            listRule = tocRule["chapterList"],
        )
        assertEquals(3, fields.size)
        assertEquals("第一章 开端", fields[0]["chapterName"])
        assertTrue(fields[0]["chapterUrl"]!!.contains("/Chaps/111?"))
        assertEquals("false", fields[0]["isVip"])
    }

    @Test
    fun `正文 data expand content 可直接取到`() {
        val root = JsonParser.parseString(chapterJson)
        val text = adapter().renderJsonRule("$.data.expand.content", root)
        assertTrue(text!!.contains("正文内容一"))
    }

    @Test
    fun `正文规则完整走一遍后能拿到可见文本`() = kotlinx.coroutines.runBlocking {
        val rule = mapOf(
            "content" to "$.data.expand.content",
            "imageStyle" to "",
            "replaceRegex" to "",
            "sourceRegex" to "",
        )
        val result = adapter().extractNovelText(
            chapterJson,
            rule,
            "https://minipapi.sfacg.com/pas/mpapi/Chaps/111?expand=content",
        )
        assertTrue(result.novelText?.contains("正文内容一") == true)
        assertTrue(result.novelText?.contains("正文内容二") == true)
    }

    @Test
    fun `模板形态的正文规则也能取到内容`() {
        val root = JsonParser.parseString(chapterJson)
        val text = adapter().renderJsonRule("{{$.data.expand.content}}", root)
        assertTrue(text?.contains("正文内容一") == true)
    }

    @Test
    fun `正文是段落数组时拼成完整正文`() {
        val json = """{"data":{"content":["第一段：这是一段足够长的正文内容。","第二段：这是另一段足够长的正文内容。"]}}"""
        val text = adapter().fallbackJsonText(json)
        assertTrue(text.contains("第一段"))
        assertTrue(text.contains("第二段"))
    }

    @Test
    fun `正文被二次序列化时再解一层`() {
        val inner = """{"expand":{"content":"第一章 开端。这里是足够长的一段正文内容，用来验证双重编码的兜底。"}}"""
        val outer = "{\"data\":" + com.google.gson.Gson().toJson(inner) + "}"
        val text = adapter().fallbackJsonText(outer)
        assertTrue(text.contains("第一章 开端"))
    }

    @Test
    fun `目录里的分卷标记条目被过滤`() {
        val json = """
            {"data":{"volumeList":[{"chapterList":[
              {"chapId":0,"title":"第一卷 序","isVolume":true},
              {"chapId":1,"title":"第一章 开端"}
            ]}]}}
        """.trimIndent()
        val fields = adapter().extractJsonResults(
            json,
            tocRule,
            "https://minipapi.sfacg.com/pas/mpapi/novels/12345/dirs",
            listRule = tocRule["chapterList"],
        )
        assertEquals(1, fields.size)
        assertEquals("第一章 开端", fields[0]["chapterName"])
    }

    @Test
    fun `六百多章的多卷目录能正确展开`() {
        val volumes = (1..40).joinToString(",") { v ->
            val chapters = (1..16).joinToString(",") { c ->
                val id = v * 100 + c
                """{"chapId":$id,"title":"第${v}卷第${c}章","isVip":false,"updateTime":$id}"""
            }
            """{"volumeName":"第${v}卷","chapterList":[$chapters]}"""
        }
        val json = """{"data":{"volumeList":[$volumes]}}"""
        val fields = adapter().extractJsonResults(
            json,
            tocRule,
            "https://minipapi.sfacg.com/pas/mpapi/novels/12345/dirs",
            listRule = tocRule["chapterList"],
        )
        assertEquals(640, fields.size)
        assertEquals("第1卷第1章", fields[0]["chapterName"])
    }

    @Test
    fun `正文键名改成 data text 时通用兜底仍可读`() {
        val text = adapter().fallbackJsonText("""{"data":{"text":"第一章 开端。这里是足够长的一段正文内容，用来验证键名变化后的通用兜底。"}}""")
        assertTrue(text.contains("第一章 开端"))
    }
}
