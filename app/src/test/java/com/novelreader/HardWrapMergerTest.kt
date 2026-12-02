package com.novelreader

import com.novelreader.core.text.HardWrapMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 硬换行合并（v1.9.7.9）。
 *
 * 三条纪律：
 * 1. 固定宽度硬换行的 TXT 要还原成一段一行（本地书「每行都缩进」的根因）；
 * 2. 本来就是一段一行的文本**一个字都不能动**（判错会把整章并成一大段）；
 * 3. 行数太少看不出排版时原样返回。
 */
class HardWrapMergerTest {

    private val p1 = "他推开那扇门的时候，屋里的人正在灯下翻着一本旧书，谁也没有抬头看他一眼。" +
        "风从窗户的缝隙里钻进来，吹得灯芯一跳一跳的，影子在墙上晃了好几下才停住。" +
        "桌上那只粗瓷碗里还剩半碗已经凉透的茶水，浮着一层薄薄的光。" +
        "他终于开口问了一句，声音低得像是怕惊动了什么。" +
        "对面的人合上书，慢慢地抬起头来。"

    private val p2 = "她把手里的伞靠在门边，抖了抖袖子上的水珠，才在火炉旁边坐下。" +
        "火光把两个人的影子拉得很长，一直铺到墙角那堆旧报纸上去。" +
        "屋外的雨声一阵紧过一阵，敲在瓦片上噼里啪啦地响。" +
        "她说这条路她走过很多次，从来没有像今天这样觉得长。"

    /** 按 [width] 个字符硬换行（下载站 TXT 的典型排版） */
    private fun wrap(text: String, width: Int = 40): String =
        text.chunked(width).joinToString("\n")

    private fun hardWrappedText(): String = wrap(p1) + "\n" + wrap(p2)

    @Test
    fun `硬换行的段落会被接回一整段`() {
        val merged = HardWrapMerger.merge(hardWrappedText())
        val lines = merged.split("\n").filter { it.isNotBlank() }
        assertEquals(2, lines.size)
        assertEquals(p1, lines[0])
        assertEquals(p2, lines[1])
    }

    @Test
    fun `输入是硬换行时行数会明显减少`() {
        val source = hardWrappedText()
        val merged = HardWrapMerger.merge(source)
        assertTrue(source.split("\n").size > merged.split("\n").size)
    }

    @Test
    fun `本来就是一段一行的文本原样返回`() {
        val text = "“你来了。”他说。\n“嗯。”\n她把伞收起来，抖了抖上面的水，随手靠在门边。\n" +
            "屋里的火炉烧得很旺，木柴偶尔炸开一声脆响。\n两个人谁也没有先开口。"
        assertEquals(text, HardWrapMerger.merge(text))
    }

    @Test
    fun `行数太少不做判断`() {
        val text = "第一行\n第二行"
        assertEquals(text, HardWrapMerger.merge(text))
    }

    @Test
    fun `空串原样返回`() {
        assertEquals("", HardWrapMerger.merge(""))
    }

    @Test
    fun `段间空行会被保留`() {
        val merged = HardWrapMerger.merge(wrap(p1) + "\n\n" + wrap(p2))
        val lines = merged.split("\n")
        // 两段之间隔着一个空行（阅读页据此显示段间距）
        val blankAt = lines.indexOfFirst { it.isBlank() }
        assertTrue(blankAt > 0)
        assertEquals(p1, lines.subList(0, blankAt).joinToString(""))
        assertEquals(p2, lines.subList(blankAt + 1, lines.size).filter { it.isNotBlank() }.joinToString(""))
    }
}
