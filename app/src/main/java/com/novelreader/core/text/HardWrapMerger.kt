package com.novelreader.core.text

/**
 * 硬换行合并（v1.9.7.9）：把「按固定宽度硬换行」的 TXT 还原成**一段一行**。
 *
 * 背景：本地导入的 TXT 多数是从网页 / 下载站抓的，排版是「每 40 字左右硬换一行」，
 * 一个自然段被拆成好几行。阅读页的「首行缩进」是逐行补的，于是整章看起来像
 * 「每一行都缩进」，而不是每段只缩进首行 —— 用户反馈的正是这个。
 *
 * 两种排版必须分开处理，判错会很难看（把整章并成一大段）：
 * - **硬换行**：绝大多数行都是满宽，长度高度集中在某个值附近；
 * - **一段一行**：行长参差不齐（对话、短句多）。
 *
 * 所以这里先做**整体判定**（行长中位数 + 满宽行占比），判定为硬换行才合并；
 * 拿不准就原样返回，绝不猜。纯 Kotlin（只用 JDK），可单测。
 */
object HardWrapMerger {

    /** 满宽行判定的下限：中位数小于这个值基本不可能是硬换行（更像对话体） */
    private const val MIN_MEDIAN = 24

    /** 满宽行的长度门槛：不低于中位数的这个比例 */
    private const val FULL_WIDTH_RATIO = 0.85

    /** 满宽行占比达到这个值才认定是硬换行排版 */
    private const val FULL_WIDTH_SHARE = 0.6f

    /** 段落结束的标点（行尾是这些标点就不再与下一行合并） */
    private const val TERMINATORS = "。！？…”’』」】）!?~～"

    /**
     * 合并硬换行。
     *
     * @return 一段一行的文本；判定不像硬换行时**原样返回**
     */
    fun merge(text: String): String {
        if (text.isEmpty()) return text
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')

        val widths = lines.map { it.trim() }.filter { it.isNotEmpty() }.map { it.length }
        if (widths.size < 5) return text

        val median = widths.sorted()[widths.size / 2]
        if (median < MIN_MEDIAN) return text

        val threshold = (median * FULL_WIDTH_RATIO).toInt()
        val fullWidth = widths.count { it >= threshold }
        if (fullWidth.toFloat() / widths.size < FULL_WIDTH_SHARE) return text

        val out = ArrayList<String>(lines.size)
        val paragraph = StringBuilder()
        // 上一行的宽度与末字：续行判定只看**紧邻的上一行**，不能看累积后的段落长度
        var lastLen = 0
        var lastChar = ' '

        fun flush() {
            if (paragraph.isNotEmpty()) {
                out.add(paragraph.toString())
                paragraph.setLength(0)
            }
        }

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) {
                flush()
                // 保留空行分隔（阅读页据此显示段间距），但开头不写空行、连续空行只留一个
                if (out.isNotEmpty() && out.last().isNotEmpty()) out.add("")
                lastLen = 0
                lastChar = ' '
                continue
            }
            if (paragraph.isEmpty()) {
                paragraph.append(line)
            } else if (lastLen >= threshold && lastChar !in TERMINATORS) {
                // 上一行是满宽且没有以段落结束标点收尾 → 硬换行的续行，接回去
                paragraph.append(line)
            } else {
                flush()
                paragraph.append(line)
            }
            lastLen = line.length
            lastChar = line.last()
        }
        flush()
        return out.joinToString("\n")
    }
}
