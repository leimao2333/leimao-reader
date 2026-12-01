package com.novelreader

import com.novelreader.core.local.ChapterSplitRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地 TXT 分章规则（v1.9.8.0）。
 *
 * 覆盖：内置规则命中、自定义正则、非法正则回退、偏移区间正确性。
 * 这些都是纯 Kotlin 逻辑，不需要 Android 环境。
 */
class ChapterSplitRulesTest {

    private fun rule(id: String) = ChapterSplitRules.BUILTIN.first { it.id == id }

    @Test
    fun `内置规则 id 唯一且都带名字`() {
        val ids = ChapterSplitRules.BUILTIN.map { it.id }
        assertEquals("规则 id 不能重复（持久化按 id 找回）", ids.size, ids.distinct().size)
        assertTrue(ChapterSplitRules.BUILTIN.all { it.name.isNotBlank() })
        assertEquals(ChapterSplitRules.AUTO, ChapterSplitRules.BUILTIN.first().id)
    }

    @Test
    fun `第X章规则不把分卷当章节`() {
        val text = "第一卷 也无风雨也无晴\n01 我说三句话\n正文\n第二卷 料峭春风吹酒醒\n01 又一句\n正文"

        assertEquals(0, ChapterSplitRules.split(text, rule("cn_chapter")).size)
        assertEquals(2, ChapterSplitRules.split(text, rule("cn_volume")).size)
    }

    @Test
    fun `第X章规则命中常见标题`() {
        val text = """
            第一章 开端
            正文一
            第 2 章 深入
            正文二
            第三回 归来
            正文三
        """.trimIndent()

        val marks = ChapterSplitRules.split(text, rule("cn_chapter"))

        assertEquals(3, marks.size)
        assertEquals("第一章 开端", marks[0].title)
        assertEquals("第 2 章 深入", marks[1].title)
        assertEquals("第三回 归来", marks[2].title)
    }

    @Test
    fun `带括号章名规则命中并可切片`() {
        val text = "【第1章】开端\n正文一\n【第2章】继续\n正文二"

        val marks = ChapterSplitRules.split(text, rule("cn_bracket"))

        assertEquals(2, marks.size)
        // 偏移区间必须能切出标题行本身
        assertEquals("【第1章】开端", text.substring(marks[0].start, marks[0].end))
        assertEquals("【第2章】继续", text.substring(marks[1].start, marks[1].end))
    }

    @Test
    fun `英文章节规则命中 Chapter 与 Part`() {
        val text = "Chapter 1 Beginning\nbody\nPART II Middle\nbody2"

        val marks = ChapterSplitRules.split(text, rule("en_chapter"))

        assertEquals(2, marks.size)
        assertEquals("Chapter 1 Beginning", marks[0].title)
        assertEquals("PART II Middle", marks[1].title)
    }

    @Test
    fun `数字编号规则命中 1点 与 001`() {
        val text = "1. 开端\n正文\n001 深入\n正文2"

        val marks = ChapterSplitRules.split(text, rule("numbered"))

        assertEquals(2, marks.size)
    }

    @Test
    fun `分隔线规则自动编号`() {
        val text = "开头\n***\n正文\n---\n正文2"

        val marks = ChapterSplitRules.split(text, rule("separator"))

        assertEquals(2, marks.size)
        assertEquals("第 1 章", marks[0].title)
        assertEquals("第 2 章", marks[1].title)
    }

    @Test
    fun `空行分块规则以块首行作标题`() {
        val text = "第一块标题\n正文\n\n\n第二块标题\n正文"

        val marks = ChapterSplitRules.split(text, rule("blank_block"))

        assertEquals(2, marks.size)
        assertEquals("第一块标题", marks[0].title)
        assertEquals("第二块标题", marks[1].title)
    }

    @Test
    fun `自动识别规则走智能识别`() {
        val text = "第一章 开端\n正文一\n第二章 深入\n正文二"

        val marks = ChapterSplitRules.split(text, rule(ChapterSplitRules.AUTO))

        assertEquals(2, marks.size)
    }

    @Test
    fun `自定义正则可用且非法正则判为不可用`() {
        assertTrue(ChapterSplitRules.isValidPattern("""^\*\*\*$"""))
        assertFalse(ChapterSplitRules.isValidPattern(""))
        assertFalse(ChapterSplitRules.isValidPattern("["))
    }

    @Test
    fun `自定义正则按用户输入切分`() {
        val custom = ChapterSplitRules.customRule("""^==.*""")
        val text = "== 第一幕 ==\n正文\n== 第二幕 ==\n正文2"

        val marks = ChapterSplitRules.split(text, custom)

        assertEquals(2, marks.size)
        assertEquals("== 第一幕 ==", marks[0].title)
    }

    @Test
    fun `非法自定义正则回退到自动识别`() {
        val resolved = ChapterSplitRules.resolve(ChapterSplitRules.CUSTOM, "[")

        assertEquals(
            "非法正则不能导致崩溃或零章，必须回退自动识别",
            ChapterSplitRules.AUTO,
            resolved.id,
        )
    }

    @Test
    fun `未知规则 id 回退到自动识别`() {
        assertEquals(ChapterSplitRules.AUTO, ChapterSplitRules.resolve("not_exists").id)
    }

    @Test
    fun `空文本不产生章节`() {
        ChapterSplitRules.BUILTIN.forEach { r ->
            assertTrue("规则 ${r.id} 对空文本应返回空列表", ChapterSplitRules.split("   \n\n", r).isEmpty())
        }
    }

    @Test
    fun `偏移区间单调递增且不重叠`() {
        val text = "第一章 甲\n正文\n\n第二章 乙\n正文2\n第三章 丙\n正文3"

        val marks = ChapterSplitRules.split(text, rule("cn_chapter"))

        assertEquals(3, marks.size)
        marks.zipWithNext { a, b ->
            assertTrue("章节起点必须递增", a.start < b.start)
            assertTrue("章末不能越过下一章标题行起点", a.end <= b.start)
        }
        assertTrue("末章终点不能超过原文长度", marks.last().end <= text.length)
    }
}
