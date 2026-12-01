package com.novelreader.domain.model

/**
 * 内容条目（搜索/发现/详情的结果项）。
 *
 * 小说、漫画、视频三类共用此模型，用 [type] 区分。
 */
data class MediaItem(
    /** 唯一 ID（源内） */
    val id: String,
    /** 标题 */
    val title: String,
    /** 封面图地址 */
    val cover: String? = null,
    /** 作者 / up主 / 出版社 */
    val author: String? = null,
    /** 简介 */
    val desc: String? = null,
    /** 内容类型 */
    val type: SourceType,
    /** 详情页地址（用于后续请求目录/正文） */
    val detailUrl: String = id,
    /** 所属源 ID */
    val sourceId: String = "",
    /** 所属源名称（用于搜索结果展示来源） */
    val sourceName: String = "",
    /** 其他扩展字段（预留冗余，各源可自定义） */
    val extras: Map<String, String> = emptyMap(),
    /** 收藏时间戳（书架条目带出，用于「按加入时间」排序；搜索结果为 0） */
    val addedAt: Long = 0,
    /** 书架分组名（书架条目带出，空 = 未分组，v1.3.0.0） */
    val groupName: String = "",
    /**
     * legado 变量表（`@put:{k:v}` 写入 / `@get:{k}` 读取）。
     *
     * 搜索时按「单条结果」独立求值并带出，供后续详情 / 目录 / 正文步骤使用。
     * 很多 JSON API 源依赖它：搜索规则里 `@put:{bid:$.comic_id}` 存下作品 ID，
     * 目录地址再用 `...&comic_id=@get:{bid}` 取回，否则目录会请求到错误地址而空白。
     */
    val variableMap: Map<String, String> = emptyMap(),
    /**
     * 随地址带出的请求配置（legado 的 `URL,{请求配置JSON}` 写法）。
     *
     * 「App 接口型」源在搜索结果的 bookUrl 后拼一段 JSON 指定 method / headers
     * （如把接口签名塞进 `m-request-id`），详情 / 目录 / 正文请求必须原样带上，
     * 否则服务端返回空数据 → 目录空白、图片不显示。存 JSON 原文，用时再解析。
     */
    val requestOptions: String = "",
    /**
     * 标签（v1.6.5.0）。
     *
     * 两个来源：
     * 1. **浏览上下文**：从某个发现分类点进详情时，由发现页/影视首页把分类名写进来
     *    （见 `ExploreViewModel.aggregate` / `HomeViewModel.loadChannelCategory`）；
     * 2. **详情派生**：详情页加载后用 `ItemTags.of(item)` 从 extras 派生
     *    （视频 = `type_name`，小说/漫画 = legado `kind`）。
     *
     * 详情页顶部「标签小栏」展示这些标签，点击可跳标签搜索同标签内容。
     * 默认空列表；Gson 反序列化旧数据（无该字段）时同样为空。
     */
    val tags: List<String> = emptyList(),
)

/**
 * 章节 / 目录项。
 *
 * 小说=章节，漫画=话，视频=集/选集。
 */
data class ChapterItem(
    /** 章节唯一 ID */
    val id: String,
    /** 章节标题 */
    val title: String,
    /** 章节内容地址 */
    val url: String,
    /** 排序序号 */
    val index: Int = 0,
    /** 所属源 ID（用于定位源适配器） */
    val sourceId: String = "",
    /** 随地址带出的请求配置（同 [MediaItem.requestOptions]，漫画章节接口常用） */
    val requestOptions: String = "",
)

/**
 * 章节线路（v1.3.6.0）。
 *
 * 影视源常见「同一部片有多条线路」（苹果 CMS 的 `vod_play_from` 用 `$$$` 分隔），
 * 每条线路是一套独立的剧集地址 —— 某条线路卡顿或挂掉时可以换一条继续看。
 *
 * 小说 / 漫画源只有一条线路，用 [DEFAULT_NAME] 包装即可（见 `SourceAdapter.chapterLines`）。
 */
data class ChapterLine(
    /** 线路名（苹果 CMS 的 `vod_play_from`，如 `kk线路` / `量子资源`） */
    val name: String,
    /** 该线路下的剧集 */
    val chapters: List<ChapterItem>,
) {
    companion object {
        /** 单线路源的兜底线路名 */
        const val DEFAULT_NAME = "默认线路"
    }
}

/**
 * 正文内容结果。
 *
 * 根据类型，对应字段生效：
 * - NOVEL → [novelText]
 * - COMIC → [comicImages]
 * - VIDEO → [videoUrl]
 */
data class ContentResult(
    /** 小说正文 */
    val novelText: String? = null,
    /** 漫画图片地址列表 */
    val comicImages: List<String>? = null,
    /** 漫画图片加载所需的请求头（防盗链 Referer 等） */
    val comicHeaders: Map<String, String> = emptyMap(),
    /**
     * 逐图后处理脚本（按图片地址索引）。
     *
     * 目前唯一来源是 Venera 源的 `modifyImage`：部分站点把每页图片
     * 按 N 段纵向打乱后下发，需要解码后重排才能得到正常画面。
     * 详见 [com.novelreader.core.image.ComicImageScramble]。
     */
    val comicImageScripts: Map<String, String> = emptyMap(),
    /** 视频播放地址 */
    val videoUrl: String? = null,
    /** 视频播放所需的额外请求头（防盗链等） */
    val videoHeaders: Map<String, String> = emptyMap(),
    /**
     * 源明确回绝时的人类可读原因（VIP / 付费 / 需登录，v1.9.8.3）。
     *
     * 非空表示「这一章源确实不给内容」，此时业务字段（[novelText] / [comicImages] /
     * [videoUrl]）通常为空；阅读页据此展示具体提示，而不是笼统的「正文为空，可能源已失效」。
     * 由 `core.text.PaywallDetector` 产出，见 `ContentResult.restricted`。
     */
    val restrictedReason: String? = null,
) {
    /** 这一章是否被源回绝（VIP / 付费 / 登录墙） */
    val isRestricted: Boolean get() = !restrictedReason.isNullOrBlank()

    companion object {
        fun novel(text: String) = ContentResult(novelText = text)
        fun comic(
            images: List<String>,
            headers: Map<String, String> = emptyMap(),
            scripts: Map<String, String> = emptyMap(),
        ) = ContentResult(comicImages = images, comicHeaders = headers, comicImageScripts = scripts)
        fun video(url: String, headers: Map<String, String> = emptyMap()) =
            ContentResult(videoUrl = url, videoHeaders = headers)

        /** 源回绝（VIP / 付费 / 需登录）：不带正文，只带原因 */
        fun restricted(reason: String) = ContentResult(restrictedReason = reason)
    }
}

/**
 * 最近阅读条目（首页「最近阅读」列表用）。
 *
 * 由阅读进度 + 书架信息合并而来，用于快速回到上次阅读位置。
 */
data class RecentReading(
    /** 源 ID */
    val sourceId: String,
    /** 源内条目 ID */
    val itemId: String,
    /** 标题 */
    val title: String,
    /** 封面 */
    val cover: String? = null,
    /** 作者 */
    val author: String? = null,
    /** 内容类型 */
    val type: SourceType,
    /** 详情地址 */
    val detailUrl: String = itemId,
    /** 最后阅读的章节标题 */
    val chapterTitle: String,
    /** 最后阅读的章节地址（视频续播定位用，v1.3.4.0） */
    val chapterUrl: String = "",
    /** 章节索引 */
    val chapterIndex: Int = 0,
    /** 章节总数（用于计算已读百分比；0 表示未知） */
    val totalChapter: Int = 0,
    /** 视频：上次播放位置（毫秒）——「继续观看」进度条用（v1.3.4.0） */
    val playPositionMs: Long = 0,
    /** 视频：总时长（毫秒，0 = 未知）——「继续观看」进度条分母（v1.3.4.0） */
    val durationMs: Long = 0,
    /** 更新时间戳 */
    val updatedAt: Long = 0L,
)
