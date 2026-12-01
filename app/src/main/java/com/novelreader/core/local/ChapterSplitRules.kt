package com.novelreader.core.local

/**
 * 本地小说分章规则（v1.9.8.0）。
 *
 * 背景：本地 TXT 的分章此前只有一套「智能识别 + 旧正则」的自动策略，
 * 遇到排版特殊的文本（`【第1章】`、纯数字编号、`***` 分隔）只能整本一章。
 * 这里把「自动识别」和「按正则切分」统一成可选规则：
 *
 * - [BUILTIN] 内置规则，覆盖常见排版；
 * - 自定义规则由用户传入正则，和内置规则走同一条切分路径；
 * - [AUTO] 仍走 [ChapterDetector] 的多策略识别，保持原有最优行为。
 *
 * 全部是纯 Kotlin（不依赖 Android），可直接单测。
 */
object ChapterSplitRules {

    /** 自动识别：交给 [ChapterDetector] 的多策略判断 */
    const val AUTO = "auto"

    /** 自定义正则的固定 id（正则本体存在偏好里，随规则 id 一起持久化） */
    const val CUSTOM = "custom"

    /** 标题最多保留的字符数（与 [ChapterDetector.MAX_SUFFIX_LENGTH] 口径一致） */
    private const val MAX_TITLE_LENGTH = 60

    /** 单条规则：id 用于持久化，name 给用户看，pattern 是逐行匹配的正则 */
    data class Rule(
        val id: String,
        val name: String,
        val pattern: String,
        val builtin: Boolean = false,
    )

    /** 内置规则（顺序即选择列表顺序） */
    val BUILTIN: List<Rule> = listOf(
        Rule(AUTO, "自动识别（推荐）", ""),
        Rule(
            id = "cn_chapter",
            name = "第X章 / 节 / 回 / 话",
            // 只认「章」这一级：卷 / 部 / 篇 / 集是分组，混进来会把整本书切成几卷
            pattern = """^\s*(第\s*[0-9零一二三四五六七八九十百千万两]+\s*[章节回话幕折]|序章|序言|楔子|引子|前言|后记|尾声|终章|番外[篇外]?).{0,50}$""",
            builtin = true,
        ),
        Rule(
            id = "cn_volume",
            name = "第X卷 / 部 / 篇（分卷）",
            // 只有整本书按卷分段、没有更细的章节时才需要选这条
            pattern = """^\s*(第\s*[0-9零一二三四五六七八九十百千万两]+\s*[卷部篇集]|卷\s*[0-9零一二三四五六七八九十百千万两]+).{0,50}$""",
            builtin = true,
        ),
        Rule(
            id = "cn_bracket",
            name = "【第X章】带括号",
            pattern = """^\s*[【\[［]\s*第\s*[0-9零一二三四五六七八九十百千万两]+\s*[章节回卷篇集部]\s*[】\]］]?.{0,50}$""",
            builtin = true,
        ),
        Rule(
            id = "en_chapter",
            name = "Chapter N / Part N",
            pattern = """^\s*(chapter|part|book|episode|section)\s+[-_]?\s*([0-9]+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)\b.{0,50}$""",
            builtin = true,
        ),
        Rule(
            id = "numbered",
            name = "数字编号（1. / 001 / 1、）",
            // 两种写法：带分隔符的「1. / 1、」与补零后跟空格的「001 标题」
            pattern = """^\s*(?:\d{1,4}\s*[.、)）:：]\s*\S|0\d{2,3}\s+\S).{0,50}$""",
            builtin = true,
        ),
        Rule(
            id = "separator",
            name = "分隔线（*** / --- / ===）",
            pattern = """^\s*([-—=*~#＊·_]{3,})\s*$""",
            builtin = true,
        ),
        Rule(
            id = "blank_block",
            name = "空行分块",
            pattern = "",
            builtin = true,
        ),
    )

    /** 找规则：先内置、再自定义；找不到返回 null */
    fun find(id: String, custom: List<Rule> = emptyList()): Rule? =
        BUILTIN.firstOrNull { it.id == id } ?: custom.firstOrNull { it.id == id }

    /** 用用户输入的正则构造一条自定义规则 */
    fun customRule(pattern: String): Rule = Rule(CUSTOM, "自定义正则", pattern)

    /**
     * 按 id + 自定义正则解析出可执行的规则。
     *
     * 找不到（例如老版本存下的规则 id 已下线）或自定义正则非法时，回退到 [AUTO]，
     * 保证调用方永远不会拿到 null 或一个必定失败的规则。
     */
    fun resolve(id: String, customPattern: String = ""): Rule {
        if (id == CUSTOM) {
            val rule = customRule(customPattern)
            return if (isValidPattern(customPattern)) rule else BUILTIN.first()
        }
        return find(id) ?: BUILTIN.first()
    }

    /** 自定义正则是否可用（能被正则引擎编译） */
    fun isValidPattern(pattern: String): Boolean {
        if (pattern.isBlank()) return false
        return runCatching { Regex(pattern) }.isSuccess
    }

    /**
     * 按规则找出章节标记。
     *
     * @return 章节标记列表；规则不命中或正则非法时返回空列表（调用方回退到自动识别）
     */
    fun split(text: String, rule: Rule): List<ChapterDetector.ChapterMark> {
        if (text.isBlank()) return emptyList()
        return when {
            rule.id == AUTO -> ChapterDetector.detect(text)
            rule.id == "blank_block" -> splitByBlankBlocks(text)
            rule.pattern.isBlank() -> emptyList()
            else -> splitByRegex(text, rule)
        }
    }

    /** 逐行匹配正则；标题取整行，分隔线规则自动编号 */
    private fun splitByRegex(text: String, rule: Rule): List<ChapterDetector.ChapterMark> {
        val regex = runCatching { Regex(rule.pattern, RegexOption.IGNORE_CASE) }.getOrNull()
            ?: return emptyList()
        val marks = mutableListOf<ChapterDetector.ChapterMark>()
        var lineStart = 0
        var number = 0
        for (raw in text.lineSequence()) {
            val lineEnd = lineStart + raw.length
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty() && regex.containsMatchIn(trimmed)) {
                number++
                val title = if (rule.id == "separator") {
                    "第 $number 章"
                } else {
                    trimmed.take(MAX_TITLE_LENGTH)
                }
                marks.add(ChapterDetector.ChapterMark(title, lineStart, lineEnd))
            }
            lineStart = lineEnd + 1
        }
        return marks
    }

    /** 连续两个空行视为一块；标题取块首行 */
    private fun splitByBlankBlocks(text: String): List<ChapterDetector.ChapterMark> {
        val marks = mutableListOf<ChapterDetector.ChapterMark>()
        var blockStart = -1
        var blankRun = 0
        var lineStart = 0
        var number = 0
        for (raw in text.lineSequence()) {
            val lineEnd = lineStart + raw.length
            val blank = raw.isBlank()
            if (!blank && blockStart < 0) {
                blockStart = lineStart
                number++
                val title = raw.trim().take(MAX_TITLE_LENGTH).ifBlank { "第 $number 章" }
                marks.add(ChapterDetector.ChapterMark(title, blockStart, lineEnd))
            }
            blankRun = if (blank) blankRun + 1 else 0
            if (blankRun >= 2) blockStart = -1
            lineStart = lineEnd + 1
        }
        return marks
    }
}
