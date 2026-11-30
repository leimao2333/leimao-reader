package com.novelreader

import com.novelreader.core.reader.ReaderPaginator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

/**
 * 分页底部留白（v1.9.7.7）：下一段整段放不下时，旧实现直接换页，
 * 当前页底部会剩下好几行空白。现在按句读切一段前缀填进当前页。
 */
class ReaderPaginatorFillTest {

    /** 每行 20 字、每行 100px 的确定性测量器 */
    private class FakeMeasure : ReaderPaginator.MeasureAdapter {
        override fun measureHeight(text: String, widthPx: Int): Float {
            val lines = text.split('\n').sumOf { maxOf(1, ceil(it.length / 20f).toInt()) }
            return lines * 100f
        }

        override fun measureTitleHeight(title: String, widthPx: Int): Float = 0f
    }

    @Test
    fun `下一段放不下时切前缀填满当前页`() {
        val content = "甲".repeat(150) + "\n" + "乙".repeat(500)
        val result = ReaderPaginator(
            FakeMeasure(),
            ReaderPaginator.Config(widthPx = 200f, heightPx = 1000f),
        ).paginate(content)

        assertTrue("应产生多页，实际 ${result.pages.size}", result.pages.size >= 2)
        assertTrue("首页应填入下一段的一部分", result.pages[0].text.contains("乙"))
        val used = FakeMeasure().measureHeight(result.pages[0].text, 200)
        assertTrue("首页不应溢出（实际 $used > 1000）", used <= 1000f)
        assertEquals(150, result.pages.sumOf { it.text.count { c -> c == '甲' } })
        assertEquals(500, result.pages.sumOf { it.text.count { c -> c == '乙' } })
    }

    @Test
    fun `不足一页时仍只有一页`() {
        val result = ReaderPaginator(
            FakeMeasure(),
            ReaderPaginator.Config(widthPx = 200f, heightPx = 1000f),
        ).paginate("短段落")

        assertEquals(1, result.pages.size)
        assertEquals("短段落", result.pages[0].text)
    }
}
