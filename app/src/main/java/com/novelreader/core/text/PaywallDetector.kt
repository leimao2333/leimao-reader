package com.novelreader.core.text

/**
 * 章节受限类型（VIP / 付费 / 需登录）。
 *
 * 只用于「源把正文扣住不给」这一种情况，与网络错误、规则失效区分开：
 * 前者是站点明确回绝，换一个源就能读；后者是源坏了，要修规则。
 */
enum class PaywallKind(
    /** 接在「本章…」后面的说明文字（阅读页错误提示用） */
    val label: String,
) {
    /** 会员 / VIP 专享 */
    VIP("属于 VIP 会员章节"),

    /** 付费 / 订阅章节 */
    PAID("需要付费购买"),

    /** 需要登录的章节 */
    LOGIN("需要登录后才可阅读"),
}

/**
 * VIP / 付费 / 登录墙识别（v1.9.8.3）。
 *
 * 背景：不少书源对 VIP 章节、付费章节、APP 接口章节会把正文扣住——响应里根本没有正文，
 * 只有一句「本章为VIP章节，请登录后阅读」之类的提示，或直接返回空 JSON。
 * 旧链路只会把空字符串交给阅读页，用户看到的是「本章正文为空：该书源可能已失效」——
 * 方向完全错了（源没失效，是这一章本身读不了），于是换源换不到、修规则也修不好。
 *
 * 这里的判定只在**正文明显不成立**时才启用：
 * 1. 提取出的文字不足 [MIN_REAL_CONTENT] 字（正常章节远多于此），且
 * 2. 提取出的文字或原始响应体里出现站点回绝话术。
 *
 * 两条同时成立才判受限——宁可漏判（退回「正文为空」的通用提示），也不能把正常章节
 * 误标成 VIP。纯 Kotlin（只用 JDK），无 Android / 网络依赖，可单测。
 */
object PaywallDetector {

    /**
     * 「足够长得像真正文」的字数门槛。
     *
     * 取 400：项目里最短的正常章节也远不止这个数（`ContentQualityChecker` 判低质量的门槛
     * 比这更松）；而站点回绝话术连同 HTML 包装一般不到 200 字。
     */
    const val MIN_REAL_CONTENT = 400

    /** VIP / 会员专享话术（小写比对，中文不受影响） */
    private val VIP_MARKERS = listOf(
        "vip章节",
        "本章为vip",
        "vip专享",
        "vip会员",
        "会员专享",
        "开通vip",
        "vip用户",
        "vip阅读",
        "上架vip",
        "vip作品",
        "\"isvip\":true",
        "\"isvip\": true",
    )

    /** 付费 / 订阅 / 余额话术 */
    private val PAID_MARKERS = listOf(
        "付费章节",
        "付费阅读",
        "付费订阅",
        "购买本章",
        "购买章节",
        "购买后阅读",
        "本章需购买",
        "本章需订阅",
        "订阅本章",
        "章节订阅",
        "需要订阅",
        "金币不足",
        "书币不足",
        "点券不足",
        "点数不足",
        "余额不足",
        "火币不足",
        "本章为收费",
        "收费章节",
    )

    /** 登录墙话术 */
    private val LOGIN_MARKERS = listOf(
        "请先登录",
        "请登录后",
        "登录后阅读",
        "登录后继续",
        "未登录",
        "login required",
        "please log in",
    )

    /**
     * JSON 接口式回绝：`"needFireMoney": 1` 这类非零数值才判（0 = 免费章，不能误伤）。
     */
    private val FIRE_MONEY = Regex("\"needfiremoney\"\\s*:\\s*[1-9]", RegexOption.IGNORE_CASE)

    /**
     * 判定一段正文结果是否被站点回绝。
     *
     * @param text 规则解析出来的正文（可为空串）
     * @param body 原始响应体（HTML / JSON，用于在正文为空时找站点话术）
     * @return 命中的受限类型；正常正文 / 看不出所以然时返回 null
     */
    fun detect(text: String?, body: String?): PaywallKind? {
        val extracted = text?.trim().orEmpty()
        // 有实质正文就一律不判：正文里出现「VIP」字样是常事，不能据此打断阅读
        if (extracted.length >= MIN_REAL_CONTENT) return null
        // 先看提取结果本身（多数源直接把「本章为VIP章节」这行提取成了正文）
        match(extracted)?.let { return it }
        // 再看原始响应：正文为空时，站点话术通常还在页面 / JSON 里
        return match(body)
    }

    /** 生成阅读页可直接展示的提示文案（不带任何站点名，遵守项目文案红线） */
    fun message(kind: PaywallKind): String =
        "本章${kind.label}，该源没有返回正文（不是网络问题）。" +
            "可在菜单里「换源」换一个来源，或点「重试」再试一次。"

    /** 在一段文本里找第一条命中的受限话术 */
    private fun match(source: String?): PaywallKind? {
        if (source.isNullOrBlank()) return null
        if (FIRE_MONEY.containsMatchIn(source)) return PaywallKind.PAID
        if (containsAny(source, VIP_MARKERS)) return PaywallKind.VIP
        if (containsAny(source, PAID_MARKERS)) return PaywallKind.PAID
        if (containsAny(source, LOGIN_MARKERS)) return PaywallKind.LOGIN
        return null
    }

    private fun containsAny(source: String, markers: List<String>): Boolean =
        markers.any { source.contains(it, ignoreCase = true) }
}
