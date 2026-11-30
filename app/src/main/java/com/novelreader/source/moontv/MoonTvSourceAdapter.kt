package com.novelreader.source.moontv

import com.novelreader.core.network.HttpClient
import com.novelreader.core.media.MediaHostPool
import com.novelreader.domain.model.ChapterItem
import com.novelreader.domain.model.ChapterLine
import com.novelreader.domain.model.ContentResult
import com.novelreader.domain.model.ExploreCategory
import com.novelreader.domain.model.MediaItem
import com.novelreader.domain.model.SourceAdapter
import com.novelreader.domain.model.SourceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * MoonTV / LunaTV 采集源适配器（苹果 CMS maccms10 接口）。
 *
 * 一个 [MoonTvSite] 对应一个源：
 * - 搜索：`?ac=detail&wd=关键词&pg=N`
 * - 详情：`?ac=detail&ids=影片id`
 * - 选集：解析 `vod_play_from` / `vod_play_url`
 * - 分类浏览（影视首页用）：`?ac=list` 取一级分类，`?ac=detail&t=分类id&pg=N` 分页拉取
 */
class MoonTvSourceAdapter(
    override val info: SourceInfo,
    val site: MoonTvSite,
) : SourceAdapter {

    /** 一级分类缓存（分类接口较慢，首页会反复读取） */
    @Volatile
    private var categoriesCache: List<ExploreCategory>? = null
    private val requestHeaders: Map<String, String>
        get() = buildMap {
            put("Accept", "application/json, text/plain, */*")
            if (site.detail.startsWith("http")) put("Referer", site.detail)
        }

    /**
     * 封面相对路径的补全基址（v1.9.6.3）。
     *
     * 优先用站点主页（配置里的 `detail`，形如 `https://host`），它比采集接口
     * （`https://host/api.php/provide/vod`）更接近图片实际所在的位置；
     * 没有配主页时退回接口地址，由解析器自己退到「协议 + 主机」根。
     */
    private val coverBase: String
        get() = site.detail.takeIf { it.startsWith("http") } ?: site.api

    /**
     * 站点级封面请求头（v1.9.7.1）。
     *
     * 采集站的图床普遍按 `Referer` + `User-Agent` 防盗链，而封面由 Coil 直接加载、
     * 拿不到源上下文。此前只补了「图床自己根域的 Referer + 通用 UA」，
     * 站点只认**自己页面**的 Referer 时就会退回占位图。
     */
    private val coverHeaders: Map<String, String>
        get() = buildMap {
            put("User-Agent", com.novelreader.core.network.UserAgents.WEB)
            put("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            site.detail.takeIf { it.startsWith("http") }?.let { put("Referer", it) }
        }

    init {
        // 把「站点主页 / 采集接口」两个 host 的封面头注册进全局表（v1.9.7.1）：
        // 封面挂在主站或其子域时按父域逐级回退即可命中；已经注册过精确头的
        // host 不覆盖（源自己声明的图床头优先级更高）
        val headers = coverHeaders
        for (url in listOf(site.detail, site.api)) {
            val host = runCatching { java.net.URI(url.trim()).host }.getOrNull()
            if (!host.isNullOrBlank()) {
                com.novelreader.core.image.CoverHeaderRegistry.registerIfAbsent(host, headers)
            }
        }
    }

    private fun request(params: List<Pair<String, String>>): String =
        HttpClient.get(
            MacCmsParser.buildUrl(site.api, params),
            headers = requestHeaders,
            timeoutMs = REQUEST_TIMEOUT_MS,
            // 站点不可达属于确定性失败，重试只会让等待翻几倍（影视首页会一直转圈）
            retry = false,
        )

    // ===== 详情响应复用 =====
    //
    // 打开详情页会**并发**触发 detail() 与 chapterList()，两者请求的是同一个
    // `?ac=detail&ids=N`。原本是两次独立请求，任一失败就会出现「简介有、选集空」
    // 或反过来的半残页面（弱网下实测复现）。这里用互斥锁把并发调用收敛成一次请求，
    // 第二个调用直接复用第一个的结果。
    //
    // 带 TTL 是为了不长期返回过期剧集表：只在「同一部片、短时间内」
    // （典型场景就是详情页那两次背靠背调用）复用。
    private val detailMutex = Mutex()
    private var cachedDetailId: String? = null
    private var cachedDetailJson: String? = null
    private var cachedDetailAt = 0L

    private suspend fun detailJson(id: String): String = detailMutex.withLock {
        val now = System.currentTimeMillis()
        val cached = cachedDetailJson
        if (cached != null && cachedDetailId == id && now - cachedDetailAt < DETAIL_CACHE_TTL_MS) {
            return@withLock cached
        }
        val json = request(listOf("ac" to "detail", "ids" to id))
        rememberHosts(json)
        cachedDetailId = id
        cachedDetailJson = json
        cachedDetailAt = now
        json
    }

    companion object {
        /**
         * 采集接口超时（毫秒）。
         *
         * 一份 MoonTV 配置动辄 30~90 个站点，用全局默认的 15s/90s 会让
         * 个别死站点把搜索拖到分钟级；这里收紧到 12s，保证有界等待。
         */
        const val REQUEST_TIMEOUT_MS = 12_000L

        /** 详情响应复用窗口：覆盖详情页那次「detail + 选集」的背靠背调用即可 */
        const val DETAIL_CACHE_TTL_MS = 30_000L
    }

    override suspend fun search(keyword: String, page: Int): List<MediaItem> {
        val json = runCatching {
            request(listOf("ac" to "detail", "wd" to keyword, "pg" to page.toString()))
        }.getOrNull() ?: return emptyList()
        rememberHosts(json)
        return MacCmsParser.parseList(json, info.id, info.name, coverBase)
    }

    /**
     * 顺带把响应里出现过的播放域名记进 [MediaHostPool]（v1.9.5.5）。
     *
     * 采集站的 CDN 域名是轮换的：某个域名到期后，新片照样能播，老片那条线路却成了死链。
     * 有了这份域名表，播放失败时就能用同一路径去其它域名上碰运气。
     */
    private fun rememberHosts(json: String) {
        val hosts = runCatching { MacCmsParser.collectPlayHosts(json) }.getOrDefault(emptyList())
        if (hosts.isNotEmpty()) MediaHostPool.record(info.id, hosts)
        // v1.9.7.1：封面常在**独立图床**（实测有 `img.xxx.com` 这种），
        // 按站点父域注册命中不了。这里按响应里的真实图床 host 注册站点 Referer/UA，
        // 同一 host 被别的源覆盖时以最近解析的这一源为准（与站点 host 的口径一致）。
        val headers = coverHeaders
        MacCmsParser.collectCoverHosts(json).forEach { host ->
            com.novelreader.core.image.CoverHeaderRegistry.register(host, headers)
        }
    }

    /** 本进程内是否已经补过「同源播放域名表」 */
    @Volatile
    private var hostsSeeded = false

    /**
     * 池子里还没有这个源的播放域名时，补拉一次最新列表（v1.9.5.5）。
     *
     * 冷启动后直接从「收藏 / 历史」打开某一集时，本次运行里没走过搜索或分类，
     * 域名池是空的 —— 而那条播放地址偏偏可能挂在一个已经停放的域名上。
     * 这里只取一页最新列表（20 条）里的播放域名，够覆盖这个源当前的 CDN。
     * 每个适配器实例只补一次，失败也不重试，不给正常播放添堵。
     */
    private suspend fun seedHostsOnce() {
        if (hostsSeeded) return
        hostsSeeded = true
        if (MediaHostPool.hosts(info.id).isNotEmpty()) return
        runCatching { request(listOf("ac" to "detail", "pg" to "1")) }
            .getOrNull()?.let { rememberHosts(it) }
    }

    override suspend fun detail(item: MediaItem): MediaItem {
        val json = runCatching { detailJson(item.id) }.getOrNull() ?: return item
        val full = MacCmsParser.findItem(json, item.id, info.id, info.name, coverBase) ?: return item
        // 用详情补全封面 / 简介 / 备注，但保留原 id 与来源信息
        return full.copy(
            id = item.id,
            title = item.title.ifBlank { full.title },
            sourceId = item.sourceId,
            sourceName = item.sourceName,
            detailUrl = item.detailUrl,
        )
    }

    override suspend fun chapterList(item: MediaItem): List<ChapterItem> =
        // 取集数最多的线路（parseEpisodeLines 已按集数降序，第一条即最优），
        // 语义与 v1.3.3.0 起一致
        linesOf(item).firstOrNull()?.chapters.orEmpty()

    /**
     * 全部线路（v1.3.6.0 播放页「换源」）。
     *
     * 苹果 CMS 的 `vod_play_from` / `vod_play_url` 用 `$$$` 分隔线路，
     * 这里把每条线路都转成 [ChapterLine]；`parseEpisodeLines` 已按集数降序排好，
     * 所以第一条就是默认使用的那条（与 [chapterList] 保持一致）。
     */
    override suspend fun chapterLines(item: MediaItem): List<ChapterLine> = linesOf(item)

    private suspend fun linesOf(item: MediaItem): List<ChapterLine> {
        val json = runCatching { detailJson(item.id) }.getOrNull() ?: return emptyList()
        return MacCmsParser.episodeLinesOf(json, item.id).map { line ->
            ChapterLine(
                name = line.name.ifBlank { ChapterLine.DEFAULT_NAME },
                chapters = line.episodes.mapIndexed { i, ep ->
                    ChapterItem(
                        id = "$i",
                        title = ep.title,
                        url = ep.url,
                        index = i,
                        sourceId = info.id,
                    )
                },
            )
        }
    }

    /** 播放页 → 真实流地址的解析结果（同一地址在本进程内只解析一次） */
    private val resolvedPlayUrls = ConcurrentHashMap<String, String>()

    /**
     * 打开播放页，从内联脚本里提取真实流地址（v1.9.5.1）。
     *
     * 采集站常把 `vod_play_url` 写成播放页（HTML + hls.js），播放器直接打开只会
     * 拿到网页。解析放在 IO 线程：预取后续剧集时也会走这里，不能阻塞主线程。
     * 失败 / 超时 / 提取不到都原样返回，不会让本来能播的地址变差。
     */
    private suspend fun resolvePlayUrl(pageUrl: String): String {
        resolvedPlayUrls[pageUrl]?.let { return it }
        return withContext(Dispatchers.IO) {
            val html = runCatching {
                HttpClient.get(
                    pageUrl,
                    headers = buildMap {
                        if (site.detail.startsWith("http")) put("Referer", site.detail)
                    },
                    timeoutMs = 8_000L,
                    retry = false,
                )
            }.getOrNull() ?: return@withContext pageUrl
            val found = MacCmsParser.extractPlayUrl(html, pageUrl) ?: return@withContext pageUrl
            resolvedPlayUrls[pageUrl] = found
            found
        }
    }

    override suspend fun content(chapter: ChapterItem): ContentResult {
        // 播放前确保「同源播放域名表」有内容：死链时才有别的域名可试（v1.9.5.5）
        runCatching { seedHostsOnce() }
        var url = chapter.url.trim()
        // 协议相对地址（//host/xxx.m3u8，部分采集站这么写）补全协议
        if (url.startsWith("//")) {
            val detailBase = site.detail.takeIf { it.startsWith("http") }
            val scheme = detailBase?.substringBefore("://") ?: "https"
            url = "$scheme:$url"
        }
        // 只有 http(s) 地址才交给播放器：解析异常时可能拿到 HTML 片段 /
        // 相对路径等非法 URI，直接报友好错误，避免不可控的播放器行为
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            throw IllegalStateException("该线路的播放地址无效，请换一条线路")
        }
        // 不是媒体直链（没有 m3u8 / mp4 等后缀）→ 很可能是播放页，二次解析出真实流。
        // 「在线播放」这类单线路源就是这么给的，也是「点进去一直加载不出来」的一大类根因。
        if (!MacCmsParser.looksLikeDirectMedia(url)) {
            url = resolvePlayUrl(url)
        }
        return ContentResult.video(url)
    }

    override suspend fun test(): Boolean = runCatching {
        MacCmsParser.isOk(request(listOf("ac" to "list", "pg" to "1")))
    }.getOrDefault(false)

    /** 一级分类（分区标题 / 标签池 / 频道筛选用）；由完整树过滤父级为空得来 */
    override suspend fun exploreCategories(): List<ExploreCategory> =
        tree().filter { it.parent.isBlank() }

    /** 完整分类树（v1.6.7.0）：一级类型 + 其下二级分类，二级下拉用 */
    override suspend fun exploreCategoryTree(): List<ExploreCategory> = tree()

    /**
     * 取（并缓存）完整分类树。故意不吞异常 —— 调用方（影视首页）要据此区分
     * 「源不可达」与「源本身没有分类」。
     */
    private suspend fun tree(): List<ExploreCategory> {
        categoriesCache?.let { return it }
        val list = MacCmsParser.parseCategoryTree(request(listOf("ac" to "list", "pg" to "1")))
        if (list.isNotEmpty()) categoriesCache = list
        return list
    }

    override suspend fun explore(url: String, page: Int): List<MediaItem> =
        exploreFilter(url, page, emptyMap())

    /**
     * 分类浏览（支持片库筛选）。
     *
     * 苹果 CMS 的 `ac=detail` 筛选参数：
     * - `t`     分类 id（空串 = 全部）
     * - `area`  地区（如「大陆」「美国」）
     * - `year`  年份（如「2024」）
     * - `order` 排序（`time` 最新 / `hits` 最热 / `score` 评分）
     *
     * 值为空的参数不提交（等价于「不限」）；源不支持某个参数时通常只是忽略它，
     * 不会报错，所以这里不需要为「源不支持筛选」做额外降级。
     */
    override suspend fun exploreFilter(
        url: String,
        page: Int,
        filters: Map<String, String>,
    ): List<MediaItem> {
        val params = buildList {
            add("ac" to "detail")
            if (url.isNotBlank()) add("t" to url)
            filters.forEach { (key, value) -> if (value.isNotBlank()) add(key to value) }
            add("pg" to page.toString())
        }
        val json = runCatching { request(params) }.getOrNull() ?: return emptyList()
        rememberHosts(json)
        return MacCmsParser.parseList(json, info.id, info.name, coverBase)
    }
}
