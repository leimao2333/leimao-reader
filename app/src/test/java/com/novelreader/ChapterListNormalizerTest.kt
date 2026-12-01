package com.novelreader

import com.novelreader.core.util.ChapterListNormalizer
import com.novelreader.domain.model.ChapterItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** 在线书目录归一化：卷头不能当章节（v1.9.8.2） */
class ChapterListNormalizerTest {

    private fun ch(title: String) = ChapterItem(id = title, title = title, url = title)

    @Test
    fun `卷名加多章时剔除卷头`() {
        val raw = listOf(
            ch("第一卷 也无风雨也无晴"),
            ch("01 我说三句话"),
            ch("02 另一句"),
            ch("第二卷 料峭春风吹酒醒"),
            ch("01 又一句"),
        )
        val normalized = ChapterListNormalizer.normalize(raw)
        assertEquals(listOf("01 我说三句话", "02 另一句", "01 又一句"), normalized.map { it.title })
    }

    @Test
    fun `只有分卷时保留卷`() {
        val raw = listOf(ch("第一卷 风起"), ch("第二卷 云涌"), ch("第三卷 收尾"))
        assertSame(raw, ChapterListNormalizer.normalize(raw))
    }

    @Test
    fun `卷比章多时不误删`() {
        val raw = listOf(ch("第一卷"), ch("第二卷"), ch("第三卷"), ch("第一章"))
        assertSame(raw, ChapterListNormalizer.normalize(raw))
    }

    @Test
    fun `没有卷头时原样返回`() {
        val raw = listOf(ch("第一章"), ch("第二章"), ch("第三章"))
        assertSame(raw, ChapterListNormalizer.normalize(raw))
    }

    @Test
    fun `英文章节与数字编号都算章级证据`() {
        val raw = listOf(ch("第一卷"), ch("Chapter 1"), ch("2. 深入"), ch("Chapter 2"), ch("第二卷"))
        val normalized = ChapterListNormalizer.normalize(raw)
        assertEquals(
            listOf("Chapter 1", "2. 深入", "Chapter 2"),
            normalized.map { it.title },
        )
    }
}
