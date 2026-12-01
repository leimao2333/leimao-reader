package com.novelreader.core.util

import com.novelreader.domain.model.ChapterItem

/**
 * 目录归一化（v1.9.8.2）：把「卷标题」从章节列表里剔除。
 *
 * 很多 Legado 源的目录规则会把「第一卷 xxx / 第二卷 xxx」也抓成章节，
 * 结果目录里混进几条卷头；点进去往往是没有正文的空页（用户看到「内容不可达」）。
 * 这和本地 TXT 分章里的问题同源：卷是章节的上一层，不是一章。
 *
 * 保守原则：只有在**明确存在更多章级标题**时才剔除卷，避免把「整本书只按卷分段」
 * 的源误删成空目录。
 */
object ChapterListNormalizer {

    /** 卷 / 部 / 篇 / 集（分组层） */
    private val CN_VOLUME = Regex(
        """^\s*(?:第\s*[0-9０-９〇零一二三四五六七八九十百千万两]+\s*[卷部篇集]|卷\s*[0-9〇零一二三四五六七八九十百千万两]+)"""
    )

    /** 章 / 节 / 回 / 话 / 幕 / 折 + 序章等（章节层） */
    private val CN_CHAPTER = Regex(
        """^\s*(?:第\s*[0-9０-９〇零一二三四五六七八九十百千万两]+\s*[章节回话幕折]|序章|序言|楔子|引子|前言|后记|尾声|终章|自序|后序|番外|外篇|附录)"""
    )

    /** Chapter 1 / Part 2 */
    private val EN_CHAPTER = Regex("""^\s*(?:chapter|part)\s*\d+""", RegexOption.IGNORE_CASE)

    /** `1.` / `01 标题` 这类数字编号 */
    private val NUMBERED = Regex("""^\s*\d{1,4}\s*[.、)）:：]?\s*\S""")

    private fun isChapterTitle(title: String): Boolean =
        CN_CHAPTER.containsMatchIn(title) || EN_CHAPTER.containsMatchIn(title) || NUMBERED.containsMatchIn(title)

    /**
     * 过滤卷头；没有足够证据时原样返回（同一个 List 实例）。
     */
    fun normalize(chapters: List<ChapterItem>): List<ChapterItem> {
        if (chapters.size < 3) return chapters
        val volumeIndexes = chapters.indices.filter { CN_VOLUME.containsMatchIn(chapters[it].title) }
        if (volumeIndexes.isEmpty()) return chapters

        val chapterCount = chapters.count { isChapterTitle(it.title) }
        // 章级标题至少 2 条、且明显多于卷数，才认定「卷只是分组」
        if (chapterCount < 2 || chapterCount <= volumeIndexes.size) return chapters

        val removed = volumeIndexes.toSet()
        return chapters.filterIndexed { index, _ -> index !in removed }
    }
}
