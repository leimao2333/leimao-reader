package com.novelreader.source.legado

import com.novelreader.core.network.HttpClient
import com.novelreader.core.network.RequestBudget
import com.novelreader.core.util.MediaFallbackRules
import com.novelreader.domain.model.ChapterItem
import com.novelreader.domain.model.ContentResult
import com.novelreader.domain.model.MediaItem
import com.novelreader.domain.model.SourceAdapter
import com.novelreader.domain.model.SourceInfo
import com.novelreader.domain.model.ExploreCategory
import kotlinx.coroutines.currentCoroutineContext
import org.jsoup.Jsoup

/**
 * legado 书源适配器。
 *
 * 实现 [SourceAdapter] 接口，用 legado 书源的规则完成
 * search / detail / chapterList / content 的标准化实现。
 *
 * legado 书源的占位符与自研格式略有差异：
 * - {{key}} 搜索关键词（同 {{keyword}}）
 * - {{page}} 页码
 * - {{$.字段}} 当前 JSON 节点的字段（JSON 源）
 * - {{baseUrl}} 源基础地址
 * - 目录/正文地址直接为绝对 URL，或用 bookSourceUrl 拼接
 */
class LegadoSourceAdapter(
    override val info: SourceInfo,
    private val source: LegadoBookSource,
    private val requestTimeoutMs: Long? = null,
    private val retryRequests: Boolean = false,
) : SourceAdapter {

    private val headers: Map<String, String> = source.parseHeaders()
    // 清理 baseUrl：去掉 URL 片段（#…）、末尾斜杠，以及源包里常见的非 URL 标记
    // （`[图片]` 前缀、「已校验 / 已整理」中文后缀、缺协议等）。片段保留会让
    // `{{baseUrl}}/path` 拼出 `site.com#🎃/path`；中文混进 host 则会让 URI 解析失败，
    // 目录 / 正文的相对地址与源级请求头注册一起失效（v1.9.3.0）。
    // 规范化不出合法域名时退回原来的裁法，保证不比修复前更差。
    private val baseUrl: String =
        com.novelreader.core.util.SourceUrlNormalizer.normalize(source.url)
            .ifEmpty { source.url.trim().substringBefore('#').trimEnd('/') }

    // 预编译正则（v1.9.8.3）：目录动辄几百上千章，这些正则原来在「每章 × 每字段」的
    // 渲染里重复编译，是「目录加载很慢」的主要开销。
    private val braceTemplateRegex = Regex("""\{\{(.*?)\}\}""")
    private val jsonPathSplitRegex = Regex("""[.\[\]]""")
    private val jsonProjectionStarRegex = Regex("""(^|\.)\*(\.|$)""")
    private val simpleJsonPathRegex = Regex("""^\$(\.[A-Za-z0-9_]+)+$""")

    /** 目录规则里的结构性字段：不是章节字段，不能逐章渲染 */
    private val structuralTocKeys = setOf("chapterList", "list", "bookList", "nextList", "nextTocUrl", "init")

    init {
        // 源级请求头注册进封面注册表：书架/搜索/详情的封面由 Coil 直接加载，
        // 拿不到源上下文，按 host 命中后由 CoverDefaultsInterceptor 补齐（防盗链）
        if (headers.isNotEmpty()) {
            runCatching {
                val host = java.net.URI(baseUrl).host
                if (!host.isNullOrBlank()) {
                    com.novelreader.core.image.CoverHeaderRegistry.register(host, headers)
                }
            }
        }
    }

    // ===== 搜索 =====
    override suspend fun search(keyword: String, page: Int): List<MediaItem> {
        if (source.searchUrl.isBlank()) return emptyList()

        // searchUrl 可能形如 "url,{请求配置JSON}"（含 method/body/charset/headers），
        // 或以 @js: 开头（执行 JS 得到 URL，可再带 ,{配置}）
        val spec = if (source.searchUrl.trimStart().startsWith("@js:")) {
            val js = source.searchUrl.trimStart().substringAfter("@js:")
            evalSearchUrlJs(js, keyword, page) ?: return emptyList()
        } else {
            source.searchUrl
        }
        return loadList(spec, keyword, page, source.ruleSearch)
    }

    /**
     * 从「URL（可带 ,{请求配置} 尾巴）」按规则拉取书籍列表。
     * 搜索（ruleSearch）与发现（ruleExplore）共用同一条抓取+解析链路。
     */
    private suspend fun loadList(
        rawSpec: String,
        keyword: String,
        page: Int,
        rule: Map<String, String>,
    ): List<MediaItem> {
        val (urlTemplate, requestConfig) = splitRequestConfig(rawSpec)

        // v1.8.8.4：标签搜索会在协程上下文里下发 [RequestBudget]，要求「到点真中断」。
        // 只认 callTimeoutMs —— timeoutMs 管的是 connect/read 各自的等待，一次
        // 「连上了但慢慢吐数据」的请求仍能拖满 readTimeout；callTimeout 是整个调用
        // 的总闸，到点 OkHttp 直接掐连接。未下发时行为与以前完全一致。
        val budgetTimeoutMs = currentCoroutineContext()[RequestBudget]?.callTimeoutMs
        val listTimeoutMs = budgetTimeoutMs ?: requestTimeoutMs
        val listCallTimeoutMs = budgetTimeoutMs ?: requestTimeoutMs

        val charset = requestConfig?.get("charset")?.asString?.takeIf { it.isNotBlank() }
        var url = renderUrl(urlTemplate, keyword, page, charset)
        if (!url.startsWith("http")) {
            url = LegadoRuleEngine.toAbsoluteUrl(baseUrl, url) ?: url
        }

        // 合并请求头：源级 headers + 请求配置中的 headers（UA/Referer 等，防盗链）
        val reqHeaders = buildMap {
            putAll(headers)
            requestConfig?.get("headers")?.let { h ->
                if (h.isJsonObject) {
                    h.asJsonObject.entrySet().forEach { (k, v) ->
                        if (v.isJsonPrimitive) put(k, v.asString)
                    }
                }
            }
        }

        val content = runCatching {
            val method = requestConfig?.get("method")?.asString?.uppercase() ?: "GET"
            if (method == "POST") {
                val bodyTemplate = requestConfig?.get("body")?.asString ?: ""
                // body 中的 {{key}} 按请求字符集编码（GBK 源语义，与 legado 一致）
                val body = renderUrl(bodyTemplate, keyword, page, charset)
                val contentType = if (bodyTemplate.trimStart().startsWith("{")) {
                    "application/json; charset=utf-8"
                } else {
                    "application/x-www-form-urlencoded"
                }
                HttpClient.post(
                    url,
                    body,
                    reqHeaders,
                    charset,
                    contentType,
                    timeoutMs = listTimeoutMs,
                    retry = retryRequests,
                    callTimeoutMs = listCallTimeoutMs,
                )
            } else {
                HttpClient.get(
                    url,
                    reqHeaders,
                    charset,
                    timeoutMs = listTimeoutMs,
                    retry = retryRequests,
                    callTimeoutMs = listCallTimeoutMs,
                )
            }
        }.getOrNull()
        if (content.isNullOrBlank()) return emptyList()

        // 判断响应是否为 JSON（@json 规则或 JSON 内容）
        val isJson = content.trimStart().startsWith("{") || content.trimStart().startsWith("[")

        val listRule = rule["bookList"] ?: rule["list"] ?: ""
        val fieldRules = rule

        // 每条搜索结果独立收集 `@put:{...}` 变量，随条目带出供详情/目录使用。
        // 外层换成空表，保证每次拉取从干净状态开始（不复用上一步残留的变量）。
        val varsSink = mutableListOf<Map<String, String>>()
        val list = LegadoRuleEngine.withVariables(mutableMapOf()) {
            if (isJson || listRule.startsWith("@json:")) {
                extractJsonResults(content, rule, varsSink = varsSink, listRule = listRule)
            } else {
                // v1.7.9.1：HTML 列表规则也可能带 JS 段（`+<js>` / 选择器+尾部 `<js>`）
                extractListViaJs(content, listRule, fieldRules, baseUrl, varsSink)
                    ?: LegadoRuleEngine.extractList(content, listRule, fieldRules, baseUrl, varsSink)
            }
        }

        return list.mapIndexed { idx, fields ->
            val title = fields["name"] ?: fields["title"] ?: ""
            val bookUrlRaw = fields["bookUrl"] ?: fields["url"] ?: ""
            // 地址后可能跟一段请求配置：`url,{"method":"GET","headers":{...}}`（legado 约定）。
            // App 接口型源把接口签名放在这里（如 `m-request-id`），详情/目录/正文请求都得原样带上。
            val (bookUrl, reqOptions) = splitUrlOptions(bookUrlRaw)
            val detailUrl = LegadoRuleEngine.toAbsoluteUrl(baseUrl, bookUrl) ?: bookUrl
            // 清理简介中的 HTML 标签（legado intro 规则常插入 <br>）
            val intro = (fields["intro"] ?: fields["desc"])
                ?.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                ?.replace(Regex("<[^>]+>"), "")
                ?.trim()
            MediaItem(
                id = detailUrl.ifBlank { title },
                title = title,
                // v1.8.3.0：封面必须过 CoverUrl 清洗（JS undefined 会被拼成
                // `https://站点/org.mozilla.javascript.Undefined@hash` 这种假地址，
                // 非空但永远加载不出来，还会让首页补封面逻辑误判「已有封面」）
                cover = com.novelreader.core.util.CoverUrl.sanitize(
                    LegadoRuleEngine.toAbsoluteUrl(baseUrl, fields["coverUrl"]),
                ),
                author = fields["author"],
                desc = intro,
                type = info.type,
                detailUrl = detailUrl,
                sourceId = info.id,
                variableMap = varsSink.getOrNull(idx)?.takeIf { it.isNotEmpty() } ?: emptyMap(),
                requestOptions = reqOptions,
                extras = buildMap {
                    fields["kind"]?.let { put("kind", it) }
                    fields["lastChapter"]?.let { put("lastChapter", it) }
                    // 搜索元数据（#23/#25）：state/wordCount/lastUpdate 一并带出，供结果卡片展示
                    fields["status"]?.let { put("status", it) }
                    fields["wordCount"]?.let { put("wordCount", it) }
                    fields["lastUpdate"]?.let { put("lastUpdate", it) }
                    fields["totalChapter"]?.let { put("totalChapter", it) }
                },
            )
        }.filter {
            it.title.isNotBlank() && it.detailUrl.isNotBlank() && !looksLikeChapterTitle(it.title)
        }
        // v1.8.2.0：只留「有名字也有地址」的条目。
        // 有的源列表规则能抓到名字、`bookUrl` 规则却命不中（或渲染出空串），于是产出一批
        // 「有名称、没地址」的残条目：首页卡片上看得见，点进去详情拿不到、目录自然也空。
        // 这种条目留在列表里只会骗点击，直接从源头丢掉（详情地址为空 = 必然没目录）。
        // 同时丢掉「书名其实是章节名」的条目：部分源的发现规则错位，把目录页当成了书籍
        // 列表，抓出来的是「第四章　救养孤儿」「第十章　离奇玄幻」这种东西 —— 详情页打开
        // 自然也没有目录（实测一个源能刷出上百条）。
    }

    /**
     * 标题看起来是「章节名」而不是「书名」。
     *
     * 只认最明确的一类：以「第 N 章 / 回 / 节 / 卷 / 篇 / 集 / 话」开头，且序号后跟
     * 分隔符或空白（「第一章　讨论兴亡」「第12章：…」）。正常书名极少这样写，
     * 而规则错位的源会把整本目录按章节名摊出来。
     */
    private fun looksLikeChapterTitle(title: String): Boolean =
        CHAPTER_TITLE_RE.containsMatchIn(title.trim())

    // ===== 发现页（v1.2.3.0 对标 legado exploreUrl / ruleExplore） =====

    /**
     * 解析发现分类。支持三种格式（与 legado 一致）：
     * - JSON 数组：[{"title":"玄幻","url":"..."},...]
     * - 逐行 "分类名::地址"
     * - 逐行纯地址（标题即地址）
     * @js: 形式的发现暂不支持（返回空，UI 侧该源不展示）。
     */
    override suspend fun exploreCategories(): List<ExploreCategory> {
        val raw = source.exploreUrl.trim()
        if (raw.isBlank() || raw.startsWith("@js:")) return emptyList()
        return runCatching {
            if (raw.startsWith("[")) {
                val arr = com.google.gson.JsonParser.parseString(raw).asJsonArray
                arr.mapNotNull { el ->
                    val obj = el as? com.google.gson.JsonObject ?: return@mapNotNull null
                    val t = obj.get("title")?.asString?.trim() ?: return@mapNotNull null
                    val u = obj.get("url")?.asString?.trim() ?: return@mapNotNull null
                    if (t.isBlank() || u.isBlank()) null else ExploreCategory(t, u)
                }
            } else {
                raw.lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { line ->
                        if (line.contains("::")) {
                            val t = line.substringBefore("::").trim()
                            val u = line.substringAfter("::").trim()
                            ExploreCategory(t.ifBlank { u }, u)
                        } else {
                            ExploreCategory(line, line)
                        }
                    }
            }
        }.getOrDefault(emptyList())
    }

    /** 按发现分类地址拉取列表：{{page}} 等占位符渲染后走与搜索相同的解析链路 */
    override suspend fun explore(url: String, page: Int): List<MediaItem> {
        if (source.ruleExplore.isEmpty() || url.isBlank()) return emptyList()
        // v1.7.2.0：发现规则没写 coverUrl 时借搜索规则的封面。实测 138 个小说源里
        // 36 个 `ruleExplore` 没配 coverUrl（52PO小说、飞卢、猫九…），探索列表整排
        // 变成首字占位块；而两条规则解析的是同一套站点结构，搜索的封面选择器在
        // 发现页通常同样命中。只在确实缺失时补，不覆盖源自己写的规则。
        val searchCover = source.ruleSearch["coverUrl"]
        val rule = if (
            source.ruleExplore["coverUrl"].isNullOrBlank() &&
            !searchCover.isNullOrBlank()
        ) {
            source.ruleExplore + ("coverUrl" to searchCover)
        } else {
            source.ruleExplore
        }
        return loadList(url, "", page, rule)
    }

    /** 处理 JSON 响应的搜索（@json 规则） */
    internal fun extractJsonResults(
        content: String,
        rule: Map<String, String>,
        contextUrl: String = baseUrl,
        varsSink: MutableList<Map<String, String>>? = null,
        listRule: String? = null,
    ): List<Map<String, String>> {
        return runCatching {
            // 列表规则可能是「前置 <js> 块 + 后续 JSONPath」的链式写法：
            // 如目录规则 `<js>整体解密</js>\n$.chapters[*]`（部分 App 接口源）。
            // 先执行 JS 得到新的内容，再按剩余路径取数组。
            var json = content
            var effectiveRule = listRule
            LegadoRuleEngine.splitLeadingJs(listRule)?.let { (js, rest) ->
                LegadoRuleEngine.evalJsWithContent(js, content, contextUrl)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { decoded ->
                        json = decoded
                        effectiveRule = rest
                    }
            }

            // v1.7.9.1：JS 列表规则（legado splitSourceRule 语义，此前只支持「前置 <js>」）。
            // 1) 整条 `@js:` / `<js>`：JS 直接产出列表（中文万维/繁星四月/Xnxx）；
            // 2) JSON 路径 + 尾部 `<js>`：先取数组再加工（安稳小说
            //    `$.data.chapterList[0].volumeList<js>java.put(...);result</js>`）。
            extractJsonListViaJs(json, effectiveRule, rule, contextUrl, varsSink)
                ?.let { return@runCatching it }

            val root = com.google.gson.JsonParser.parseString(json)
            val (arr, reverse) = resolveJsonList(root, effectiveRule)
            val list = arr?.toList() ?: emptyList()

            // 只渲染真正的章节字段：`chapterList` 这类结构性规则逐章求值纯属浪费
            val fieldRule = rule.filterKeys { it !in structuralTocKeys }
            val pairs = list.mapNotNull { node ->
                // `isVolume` / `volume` 为真的条目是分卷标题，不是章节（v1.9.8.2）
                if (node.isJsonObject) {
                    val volumeFlag = listOf("isVolume", "isvolume", "volume")
                        .firstNotNullOfOrNull { key -> node.asJsonObject.get(key) }
                    if (volumeFlag != null && !volumeFlag.isJsonNull &&
                        volumeFlag.asString !in setOf("false", "0", "")
                    ) {
                        return@mapNotNull null
                    }
                }
                // 每条记录用独立变量表：`@put:{bid:$.comic_id}` 之类必须按条目隔离。
                // 注意要以当前变量表为**初值**（目录阶段要能看到搜索/详情写入的变量），
                // 否则外层变量会被空表遮蔽，章节地址里的 `@get:` 就取不到了。
                val vars = LinkedHashMap(LegadoRuleEngine.variables)
                val fields = LegadoRuleEngine.withVariables(vars) {
                    fieldRule.mapValues { (_, r) ->
                        renderJsonRule(r, node, contextUrl) ?: ""
                    }
                }
                fields to vars
            }
            // legado 语义：列表规则前置 `-` 表示结果倒置；变量表必须同步倒置才能与条目配对
            val ordered = if (reverse) pairs.reversed() else pairs
            varsSink?.addAll(ordered.map { it.second })
            ordered.map { it.first }
        }.getOrDefault(emptyList())
    }

    /**
     * v1.7.9.1：JSON 列表规则的 JS 形态（任务 #127）。
     *
     * legado 的 `splitSourceRule` 把列表规则按 JS_PATTERN 切段接力，JS 段有两种位置：
     * - **整条 JS**（`@js:` / `<js>`，可带 `+` 前缀）：JS 直接产出列表，
     *   `result` 绑定 JSON 原文（中文万维的 `JSON.parse(result).list.map(...)`）；
     * - **路径 + 尾部 `<js>`**：先按路径取节点数组，再以节点列表为 `result`
     *   跑 JS 做二次加工（安稳小说借 `java.put/getString` 把正文前缀写进变量表）。
     *
     * @return 字段表列表；规则不含 JS 段时返回 null（调用方走纯 JSON 路径）
     */
    private fun extractJsonListViaJs(
        json: String,
        listRule: String?,
        rule: Map<String, String>,
        contextUrl: String,
        varsSink: MutableList<Map<String, String>>?,
    ): List<Map<String, String>>? {
        var r = listRule?.trim().orEmpty()
        if (r.isEmpty() || !r.hasJsSegment()) return null
        // `-` 倒置 / `+` 前缀（legado 语义：`-` 后紧跟数字时是负索引，不倒置）
        var reverse = false
        if (r.length > 1 && r.startsWith("-") && !r[1].isDigit()) {
            reverse = true
            r = r.substring(1).trim()
        }
        if (r.startsWith("+")) r = r.substring(1).trim()

        val wholeJs = jsBodyOf(r)
        val rawItems: List<Any> = if (wholeJs != null) {
            // 整条 JS：result = JSON 原文
            LegadoRuleEngine.evalJsListResult(wholeJs, json, json, contextUrl)
        } else {
            // 路径 + 尾部 JS：先按路径取节点数组，再以节点列表为 result 跑 JS
            val (path, trailingJs) = LegadoRuleEngine.splitJsSuffixLegado(r) ?: return null
            val root = runCatching { com.google.gson.JsonParser.parseString(json) }.getOrNull()
                ?: return null
            // 路径沿用 resolveJsonList 的语义（`||` 备选 / data 兜底 / 终态数组取元素）
            val nodes = resolveJsonList(root, path).first?.toList()?.takeIf { it.isNotEmpty() }
                ?: return null
            LegadoRuleEngine.evalJsListResult(trailingJs, nodes, json, contextUrl)
        } ?: return null

        val pairs = rawItems.mapNotNull { item -> fieldsFromRawItem(item, rule, contextUrl) }
        val ordered = if (reverse) pairs.reversed() else pairs
        varsSink?.addAll(ordered.map { it.second })
        return ordered.map { it.first }
    }

    /** 列表规则里是否含 JS 段（`<js>...</js>` 或 `@js:`） */
    private fun String.hasJsSegment(): Boolean =
        contains("<js>") || contains("@js:", ignoreCase = true)

    /**
     * v1.7.9.1：JS 产出的原始列表项 → 字段表（任务 #127）。
     *
     * 按项类型分派字段规则：
     * - [org.jsoup.nodes.Element] → HTML 字段规则（海棠书屋 `java.getElements` 的结果）；
     * - [com.google.gson.JsonElement] → JSON 字段规则（中文万维 / 轻菠萝包的 JS 对象）；
     * - `List<String>` → 正则分组列表，字段规则用 `$1` `$2` 引用分组；
     * - 其它 → 字符串原样（规则写 `text` 时取之）。
     *
     * 卷标项（`volsName` / `volume` / `isVolume` 为真）不是章节，返回 null 跳过
     * —— 轻菠萝包的目录 JS 会插入 `📖[卷名]📖` 卷头（href 还是谷歌翻译链接）。
     */
    private fun fieldsFromRawItem(
        item: Any,
        rule: Map<String, String>,
        contextUrl: String,
    ): Pair<Map<String, String>, Map<String, String>>? {
        if (item is com.google.gson.JsonElement && item.isJsonObject) {
            val vol = listOf("volsName", "volume", "isVolume", "isvolume")
                .firstNotNullOfOrNull { k -> item.asJsonObject.get(k) }
            if (vol != null && !vol.isJsonNull && vol.asString != "false") return null
        }
        val vars = LinkedHashMap(LegadoRuleEngine.variables)
        val fields = LegadoRuleEngine.withVariables(vars) {
            when (item) {
                is org.jsoup.nodes.Element -> rule.mapValues { (_, r) ->
                    LegadoRuleEngine.extractFieldFromElement(item, r, contextUrl) ?: ""
                }

                is com.google.gson.JsonElement -> rule.mapValues { (_, r) ->
                    renderJsonRule(r, item, contextUrl) ?: ""
                }

                is List<*> -> {
                    // 正则分组列表（allInOne 模式）：字段规则用 $1/$2 引用分组
                    val groups = item.map { it?.toString().orEmpty() }
                    rule.mapValues { (_, r) ->
                        Regex("\\$(\\d)").replace(r) { m ->
                            groups.getOrNull(m.groupValues[1].toIntOrNull() ?: 0).orEmpty()
                        }
                    }
                }

                else -> rule.mapValues { (_, r) ->
                    if (r == "text" || r.isBlank()) item.toString() else ""
                }
            }
        }
        return fields to vars
    }

    /**
     * 测试用：直接渲染目录地址（v1.7.9.1，内部对单测可见）。
     * 覆盖 `{{$.字段}}` 模板、整条 `@js:`、选择器提取三种形态。
     */
    internal fun tocUrlForTest(
        rule: String,
        detailContent: String,
        detailUrl: String = baseUrl,
        vars: Map<String, String> = emptyMap(),
    ): String? = resolveTocUrl(rule, detailContent, detailUrl, vars)

    /**
     * 测试用：直接渲染 JSON 列表（含前置 `-` 倒置、`||` 备选路径与 `@put:` 变量收集）。
     * 与 [extractComicImages] 同为 internal，便于离线单测覆盖，不参与线上逻辑。
     */
    internal fun jsonListForTest(
        content: String,
        fields: Map<String, String>,
        listRule: String,
        contextUrl: String = baseUrl,
    ): List<Map<String, String>> = extractJsonResults(content, fields, contextUrl, listRule = listRule)

    /**
     * 测试用：按 HTML 列表规则走 JS 段接力路径（v1.7.9.1，任务 #127）。
     * 覆盖 `+<js>` 前缀、选择器+尾部 `<js>`、整条 `<js>` 三种形态；
     * 规则不含 JS 段时返回 null（与生产路径一致）。
     */
    internal fun htmlListViaJsForTest(
        content: String,
        fields: Map<String, String>,
        listRule: String,
        contextUrl: String = baseUrl,
    ): List<Map<String, String>>? = extractListViaJs(content, listRule, fields, contextUrl)

    /**
     * 测试用：按 JSON 字段规则渲染单个字段（含 `@js:` / `<js>` / `{{}}` 模板 / 变量机制）。
     * 与 [extractComicImages] 同为 internal，便于离线单测覆盖。
     */
    internal fun jsonFieldForTest(content: String, rule: String, contextUrl: String = baseUrl): String? =
        runCatching {
            val root = com.google.gson.JsonParser.parseString(content)
            renderJsonRule(rule, root, contextUrl)
        }.getOrNull()

    /**
     * 解析 JSON 列表规则，取「列表数组」与「是否倒置」。
     *
     * 支持：
     * - 前置 `-` → 列表倒置（legado 语义，很多站点目录本身是倒序的）
     * - `@json:` / `@JSon:` 前缀（大小写不敏感）
     * - `||` 备选路径（取第一个能解析出数组的）
     * - 尾部 `[*]` / `.*`（表示「数组全部元素」）
     * - 路径缺失时兜底取根对象的 `data` 字段
     */
    internal fun resolveJsonList(
        root: com.google.gson.JsonElement,
        listRule: String?,
    ): Pair<com.google.gson.JsonArray?, Boolean> {
        var raw = listRule?.trim().orEmpty()

        // 前置 `-` = 列表倒置（`-` 后紧跟数字时是负索引，不倒置）
        var reverse = false
        if (raw.length > 1 && raw.startsWith("-") && !raw[1].isDigit()) {
            reverse = true
            raw = raw.substring(1).trim()
        }
        raw = raw.replaceFirst(Regex("^@json:", RegexOption.IGNORE_CASE), "").trim()

        val paths = raw.split("||").map { it.trim() }.filter { it.isNotEmpty() }
        var arr: com.google.gson.JsonArray? = null
        for (p in paths) {
            val cleaned = p.removeSuffix("[*]").removeSuffix(".*").trim()
            val node = when {
                cleaned.isBlank() || cleaned == "$" -> root
                cleaned.startsWith("$") -> selectJsonNode(root, cleaned)
                else -> null
            }
            // 含 `*` 的路径用「多层投影」求值：如 SF 轻小说的
            // `$.data.volumeList[*].chapterList[*]` 要把每一卷的章节摊平成一个列表。
            // 旧实现遇到第一个 `[*]` 就返回整卷数组，导致目录只剩「卷数」条。
            val nodes = if (p.contains('*')) {
                // 用原规则（不能去掉末尾 `[*]`），否则两层投影会少拍平一层
                selectJsonList(root, p)
            } else {
                listOfNotNull(node)
            }
            arr = when {
                nodes.isEmpty() -> null
                nodes.size == 1 && nodes[0].isJsonArray -> nodes[0].asJsonArray
                nodes.size == 1 && nodes[0].isJsonObject && nodes[0].asJsonObject.has("data") ->
                    nodes[0].asJsonObject.get("data").takeIf { it.isJsonArray }?.asJsonArray
                else -> com.google.gson.JsonArray().apply { nodes.forEach { add(it) } }
            }
            if (arr != null) break
        }
        // 兜底：根对象自带的 data 数组（不少接口直接返回 {"data":[...]}）
        if (arr == null && root.isJsonObject && root.asJsonObject.has("data")) {
            arr = root.asJsonObject.get("data").takeIf { it.isJsonArray }?.asJsonArray
        }
        return arr to reverse
    }

    /**
     * 按简化 JSONPath 取**一组**节点，支持多层 `*` 投影后拍平（v1.9.8.2）。
     *
     * `$.data.volumeList[*].chapterList[*]` 会依次展开卷数组与每卷的章节数组，
     * 返回全部章节节点；`$.Novels[*]` 这类单层投影也返回元素本身。
     */
    private fun selectJsonList(node: com.google.gson.JsonElement, path: String): List<com.google.gson.JsonElement> {
        val cleaned = path.removePrefix("$").removePrefix(".").trim()
        if (cleaned.isEmpty()) return listOf(node)
        val tokens = cleaned.split(Regex("[.\\[\\]]")).filter { it.isNotBlank() }

        fun walk(current: com.google.gson.JsonElement, index: Int): List<com.google.gson.JsonElement> {
            if (index >= tokens.size) return listOf(current)
            val token = tokens[index]
            if (token == "*") {
                val children = when (current) {
                    is com.google.gson.JsonArray -> current.asJsonArray.toList()
                    is com.google.gson.JsonObject -> current.asJsonObject.entrySet().map { it.value }
                    else -> emptyList()
                }
                return children.flatMap { walk(it, index + 1) }
            }
            val next = when (current) {
                is com.google.gson.JsonObject -> current.asJsonObject.get(token)
                is com.google.gson.JsonArray -> token.toIntOrNull()?.let { idx ->
                    if (idx >= 0 && idx < current.asJsonArray.size()) current.asJsonArray[idx] else null
                }
                else -> null
            }
            return next?.let { walk(it, index + 1) } ?: emptyList()
        }
        return runCatching { walk(node, 0) }.getOrDefault(emptyList())
    }

    /** 简单 JSONPath 的直达取值（`$.a.b`，不含投影/下标/模板） */
    private fun simpleJsonPathValue(node: com.google.gson.JsonElement, path: String): String? {
        var current: com.google.gson.JsonElement = node
        for (token in path.removePrefix("$").split('.')) {
            if (token.isEmpty()) continue
            current = when {
                current.isJsonObject -> current.asJsonObject.get(token) ?: return null
                current.isJsonArray -> {
                    val index = token.toIntOrNull() ?: return null
                    if (index < 0 || index >= current.asJsonArray.size()) return null
                    current.asJsonArray[index]
                }
                else -> return null
            }
        }
        return when {
            current.isJsonPrimitive -> current.asString
            current.isJsonNull -> null
            else -> current.toString()
        }
    }

    /** 按简化 JSONPath 取节点（`$.a.b`、`$.a[0].b`、`$.a.*`） */
    private fun selectJsonNode(node: com.google.gson.JsonElement, path: String): com.google.gson.JsonElement? {        return runCatching {
            val cleaned = path.removePrefix("$").removePrefix(".").trim()
            if (cleaned.isEmpty()) return node
            var current: com.google.gson.JsonElement = node
            for (t in cleaned.split(Regex("[.\\[\\]]")).filter { it.isNotBlank() }) {
                // `[*]` / `.*`：数组全部元素，原样返回数组
                if (t == "*") {
                    if (current.isJsonArray) return current
                    continue
                }
                current = when {
                    current.isJsonObject -> current.asJsonObject.get(t) ?: return null
                    current.isJsonArray -> {
                        val idx = t.toIntOrNull() ?: return null
                        if (idx < 0 || idx >= current.asJsonArray.size()) return null
                        current.asJsonArray.get(idx)
                    }
                    else -> return null
                }
            }
            current
        }.getOrNull()
    }

    /**
     * 渲染 JSON 规则：支持纯字段名、@json: 路径、{{$.字段}} 模板、{{baseUrl}}、## 正则净化及简单 JS 表达式。
     *
     * 规则格式（legado 标准）：
     * - "title"                     → 纯字段名
     * - "@json:data.name"           → JSON 路径
     * - "http://x/{{$.book_id}}"    → 模板
     * - "chapter_title##正则"       → 取字段后正则删除
     * - "intro##正则##$1<br>"       → 取字段后正则替换
     *
     * @param rule 规则字符串
     * @param node 当前 JSON 节点
     * @param contextUrl 用于 {{baseUrl}} 替换的上下文 URL（目录章节场景为 tocUrl）
     */
    // internal：单测要直接对「多段链式规则」写断言（同 module 可见）
    internal fun renderJsonRule(rule: String, node: com.google.gson.JsonElement, contextUrl: String = baseUrl): String? {
        if (rule.isBlank()) return null

        // 绝大多数目录字段就是 `$.title` / `$.isVip` 这种纯路径，走直达取值，
        // 跳过多段链式 / JS / 模板/ `##` 的全套判定（v1.9.8.3 目录提速）
        if (simpleJsonPathRegex.matches(rule)) return simpleJsonPathValue(node, rule)

        // v1.7.9.1：先剥掉「地址,{请求配置}」后缀再求值（红薯阅读的 bookUrl 把 POST
        // 配置写成多行单引号 JSON 跟在地址后）。此前整条规则按行切分，配置的每一行
        // 被当成独立规则段，最后只活下来 `'body': 'bid=47999'` —— 详情地址变成
        // `https://host/'body':%20'bid=47999'`，详情/目录全废。legado 的语义本就是
        // 「先求值整条规则，再在 AnalyzeUrl 拆 `,{配置}`」，这里保持一致。
        val (mainRule, optSuffix) = splitRuleRequestOptions(rule)
        val value = renderJsonRuleInner(mainRule, node, contextUrl) ?: return null
        if (optSuffix == null) return value
        // 配置里的 {{$.x}} 占位 / @get: 变量回填按当前节点渲染，再原样拼回地址后
        val renderedOpts = renderRequestOptionsSuffix(optSuffix, node, contextUrl)
        return value + "," + renderedOpts
    }

    /**
     * 剥离字段规则尾部的「,{请求配置}」后缀（legado `地址,{json}` 约定）。
     *
     * 只在**确实像请求配置**时才剥（花括号配对成功且含 method/body/headers/charset 键），
     * 避免把正则替换段里偶然出现的 `,{...}` 或 JS 串里拼的配置误当后缀。
     * 整条规则就是一个 JS 块时不剥（JS 自己拼地址，拆了会把代码切碎）。
     */
    private fun splitRuleRequestOptions(rule: String): Pair<String, String?> {
        if (startsWithJsBlock(rule.trimStart())) return rule to null
        val idx = rule.indexOf(",{")
        if (idx <= 0) return rule to null
        val opt = extractJsonObject(rule.substring(idx + 1)) ?: return rule to null
        val looksLikeOptions = listOf("method", "body", "headers", "charset").any { opt.contains(it) }
        if (!looksLikeOptions) return rule to null
        return rule.substring(0, idx).trim() to opt
    }

    /** 渲染请求配置后缀里的 {{}} 占位与 @get: 变量回填（红薯阅读 body 里的 bid） */
    private fun renderRequestOptionsSuffix(
        options: String,
        node: com.google.gson.JsonElement,
        contextUrl: String,
    ): String {
        var s = LegadoRuleEngine.resolveGetRules(options)
        if (s.contains("{{")) {
            s = renderJsonTemplate(s, node, contextUrl) ?: s
        }
        return s
    }

    private fun renderJsonRuleInner(
        rule: String,
        node: com.google.gson.JsonElement,
        contextUrl: String,
    ): String? {
        // ===== v1.7.6.0：多段链式规则（legado 语义）=====
        // 真实书源里一条规则常常写成**多行**，逐行接力，每行的 `result` 就是上一行的值。
        // 典型写法（企鹅阅读的 bookUrl）：
        //     $.bid
        //     <js>1100000000+parseInt(result)</js>
        //     https://.../intro-info?bookid={{result}}
        // 此前整条规则被当成「一个表达式」处理：多行串既不是合法 JSONPath 也不含 `{{result}}` 的
        // 取值来源，`{{result}}` 被替换成空 → 详情地址缺 bookid → 站点返回 "incorrect referer"
        // 之类的错误体，表现为「这个源的小说点进去什么都没有」。
        // 只有**确实存在多行**时才走链式，单行规则仍走原来的路径（行为完全不变）。
        // **整条规则本身就是一个跨行 JS 块时不能参与切分** —— 源里大量存在
        // `<js>\n"https://h/d?c="+id\n</js>`、`@js:\nt=...;\nsign=...;\n b=...;` 这种写法，
        // 它的换行属于 JS 代码本身；此时按行切会把 `<js>` 与 `</js>` 拆到不同段、
        // 把多行函数体切碎。这类规则只有一段，交给下面的既有逻辑处理（含
        // `{{$.字段}}` 先替换再执行 JS），行为与修复前完全一致。
        val withoutTrailing = rule.trim()
        if (!startsWithJsBlock(withoutTrailing)) {
            val segments = withoutTrailing.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (segments.size > 1) {
                val chained = evalChainedRule(segments, node, contextUrl)
                if (!chained.isNullOrBlank()) return chained
                // 链式没解出来时继续尝试原逻辑，保证不比修复前更差
            }
        }

        // `@put:{k:v}` 写入变量、`@get:{k}` 回填（legado 变量机制）。
        // JSON API 源常用它把搜索结果里的 ID 传给后续的目录 / 正文规则。
        var normalized = rule
        if (normalized.contains("@get:") || normalized.contains("@put:")) {
            normalized = LegadoRuleEngine.resolveVariableRules(normalized) { v ->
                renderJsonRule(v, node, contextUrl)
            }
            if (normalized.isBlank()) return null
        }

        // 整条规则就是一段 JS（`@js:...` / `<js>...</js>`）：JSON 接口源大量使用，
        // 例如 `bookUrl` 里拼「带 md5 签名的地址,{请求配置}」、`chapterUrl` 里拼图片接口地址。
        // legado 语义：先替换规则中的 {{表达式}}（如 {{$.comic_id}}），再执行 JS。
        // 必须放在 `##` 拆分之前，避免 JS 代码里出现 `##` 被误当正则段切开。
        jsBodyOf(normalized)?.let { js ->
            val script = renderJsonTemplate(js, node, contextUrl) ?: js
            return LegadoRuleEngine.evalJsonJs(script, node, contextUrl)
        }

        // v1.7.9.1：尾部 JS 段（legado splitSourceRule 语义）——
        // `$.bid<js>java.put('bid',result);'http://...'+result</js>`：安稳小说把 bid
        // 写进变量表、再拼 UC 书页地址就是这么写的。此前整条被当 JSONPath 求值直接
        // 失败 → bookUrl 为空 → 详情/目录全废。先求前缀段的值，再把它作为 result
        // 传给 JS（java.put 的写入随条目变量表带出，供详情/目录阶段取用）。
        LegadoRuleEngine.splitJsSuffixLegado(normalized)?.let { (pre, js) ->
            if (pre.isNotBlank()) {
                val preValue = renderJsonRule(pre, node, contextUrl)
                return LegadoRuleEngine.evalJsonJsCarry(js, node, contextUrl, preValue)
            }
        }

        // 拆分 ## 正则段（第一段是取值表达式，后续段是 正则[##替换]）
        val parts = normalized.split("##")
        val expr = parts[0].trim()

        var value: String? = when {
            // 取值表达式为空（如 "##正则"）→ 取节点文本
            expr.isBlank() -> if (node.isJsonPrimitive) node.asString else null
            expr.startsWith("@json:") -> extractJsonPath(node, expr.substringAfter("@json:"))
            expr.contains("{{") -> renderJsonTemplate(expr, node, contextUrl)
            // 静态地址字面量（红薯阅读 bookUrl 的地址段不含占位符）：JSONPath 取不到
            // 值时按 legado 语义原样返回，否则详情地址为空、条目被过滤
            else -> extractJsonPath(node, expr)
                ?: expr.takeIf { it.startsWith("http") || it.startsWith("/") }
        }

        // 应用 ## 正则净化/替换
        if (parts.size > 1 && value != null) {
            value = applyLegadoReplace(value, parts.drop(1))
        }
        return value
    }

    /**
     * 整条规则是否就是一个 JS 块（`@js:` 或 `<js>` 开头）。
     *
     * 这类规则里的换行属于 JS 代码本身 —— 参与按行切分会把它切碎，
     * 因此 [renderJsonRule] 遇到它时必须保持原有（单段）的处理路径。
     */
    private fun startsWithJsBlock(rule: String): Boolean =
        rule.startsWith("@js:", ignoreCase = true) || rule.startsWith("<js>")

    /**
     * 多段链式规则求值（legado 语义，v1.7.6.0）：逐行处理，`result` 接力。
     *
     * 每行按出现顺序可以是：
     * - **取值**：JSONPath（`$.bid` / `@json:$.a.b`），仅在尚无结果时替换当前值；
     * - **JS**：`<js>...</js>` 或 `@js:...`，作用域里的 `result` 是上一段的值；
     *   单独成行的 `@js:` 是「JS 块引导」，会吞掉它之后的所有行作为函数体
     *   （真实源的 `coverUrl` 常这么写，函数体里难免有换行）；
     * - **正则净化 / 替换**：`A##B##C`（legado 的 `##` 语法）；
     * - **模板**：含 `{{...}}`，`{{result}}` 回填上一段的值。
     *
     * @return 最后一段的结果；全部失败时返回 null（由调用方回退到原逻辑）
     */
    private fun evalChainedRule(
        segments: List<String>,
        node: com.google.gson.JsonElement,
        contextUrl: String,
    ): String? {
        var carry: String? = null
        var i = 0
        while (i < segments.size) {
            val seg = segments[i]
            i++

            // 单独的 @js: 引导行 → JS 体一直延伸到本规则末尾（遇 </js> 提前收尾）
            val bareJs = seg.equals("@js:", ignoreCase = true) ||
                seg.trimEnd(':').equals("@js", ignoreCase = true)
            if (bareJs) {
                val rest = segments.drop(i).joinToString("\n")
                val js = rest.substringBeforeOrAll("</js>")
                carry = evalJsSegment(js, node, contextUrl, carry)
                break
            }

            carry = when {
                seg.startsWith("@js:", ignoreCase = true) -> {
                    // "@js:" 固定 4 个字符，大小写不影响长度
                    val js = seg.drop(4).substringBeforeOrAll("</js>")
                    evalJsSegment(js, node, contextUrl, carry)
                }
                seg.startsWith("<js>") -> {
                    val js = seg.substringAfter("<js>").substringBeforeOrAll("</js>")
                    evalJsSegment(js, node, contextUrl, carry)
                }
                seg.contains("##") -> {
                    val parts = seg.split("##")
                    val base = carry ?: extractJsonPath(node, parts[0].trim())
                    base?.let { applyLegadoReplace(it, parts.drop(1)) } ?: base
                }
                seg.contains("{{") -> renderJsonTemplate(seg, node, contextUrl, carry)
                else -> {
                    // 取值段：第一段通常没有 carry；后续段若已有值就别用选择器覆盖掉
                    val value = extractJsonPath(node, seg)
                    if (value.isNullOrBlank()) carry else value
                }
            }
        }
        return carry
    }

    /**
     * 链式规则里的 JS 段求值。
     *
     * 与既有 `jsBodyOf` 分支同口径：**先替换 `{{...}}` 再执行 JS** ——
     * `{{$.字段}}` 取节点值、`{{result}}` 回填上一段的结果。
     * 直接求值会让模板原样留在输出里。
     */
    private fun evalJsSegment(
        js: String,
        node: com.google.gson.JsonElement,
        contextUrl: String,
        carry: String?,
    ): String? {
        val script = renderJsonTemplate(js, node, contextUrl, carry) ?: js
        // 顶层 `return` 在 Rhino 里是语法错误。legado 源的 JS 惯例是「最后一行写表达式」，
        // 但也有源在链式 JS 里写 `return ...` —— 检测到就包一层立即执行函数吃掉它。
        val callable = if (TOP_RETURN.containsMatchIn(script)) {
            "(function(){\n$script\n})()"
        } else {
            script
        }
        return LegadoRuleEngine.evalJsonJsCarry(callable, node, contextUrl, carry)
    }

    /** 顶层 return 的判别（行首出现 return） */
    private val TOP_RETURN = Regex("(^|\\n)\\s*return\\b")

    /** 取某个分隔串之前的子串；没有该分隔串时返回整串 */
    private fun String.substringBeforeOrAll(delimiter: String): String {
        val idx = indexOf(delimiter, ignoreCase = true)
        return if (idx >= 0) substring(0, idx) else this
    }

    /**
     * 判断整条规则是否就是一段 JS，是则返回 JS 代码。
     *
     * 支持 `@js:代码` 与 `<js>代码</js>` 两种写法；
     * `xxx@js:代码`（前段取值 + 尾部 JS）不属于此情形，由 selector 路径处理。
     */
    private fun jsBodyOf(rule: String): String? {
        val r = rule.trim()
        if (r.startsWith("@js:", ignoreCase = true)) return r.substringAfter("@js:")
        LegadoRuleEngine.splitLeadingJs(r)?.let { (js, rest) -> if (rest.isBlank()) return js }
        if (r.startsWith("<js>") && r.endsWith("</js>")) return r.substring(4, r.length - 5)
        return null
    }

    /** 应用 legado ## 正则替换（支持 正则##替换，替换中可用 $1 分组引用） */
    private fun applyLegadoReplace(value: String, parts: List<String>): String {
        return runCatching {
            val regex = parts[0]
            val replacement = parts.getOrElse(1) { "" }
            value.replace(Regex(regex), replacement)
        }.getOrDefault(value)
    }

    /**
     * 渲染含 {{...}} 的模板字符串，支持：
     * - {{$.字段.子字段}} → 从当前 JSON 节点取值
     * - {{baseUrl}} → 上下文 URL（默认源地址，目录章节场景为 tocUrl）
     * - {{baseUrl.replace('a','b')}} → 简单 JS 表达式（用 Rhino）
     */
    /**
     * 渲染含 `{{...}}` 的模板。
     *
     * @param carry 多段链式规则里**上一段的结果**；出现 `{{result}}` 时回填它
     *              （legado 的 `result` 就是上一段的值，v1.7.6.0）
     */
    private fun renderJsonTemplate(
        template: String,
        node: com.google.gson.JsonElement,
        contextUrl: String = baseUrl,
        carry: String? = null,
    ): String? {
        return runCatching {
            var result = template
            // 逐段替换 {{...}} 表达式（正则预编译，目录逐章渲染时不再重复编译）
            val matches = braceTemplateRegex.findAll(template).toList()
            for (m in matches) {
                val expr = m.groupValues[1].trim()
                val value = if (expr == "result") carry else evalTemplateExpr(expr, node, contextUrl)
                result = result.replace(m.value, value ?: "")
            }
            result
        }.getOrNull()
    }

    /**
     * 规则里的 `{{$.x}}` 占位符是否都能在节点上取到值（v1.7.9.1）。
     *
     * 目录地址渲染用：根层取不到占位值时，[resolveTocUrl] 要换 `data` 包装内层
     * 重渲——否则会产出缺字段的残品地址（`.../novel//chapters`），
     * 目录接口因此返回错误数据。非 JSON 占位（`{{baseUrl}}` 等）不参与判定。
     */
    private fun jsonPlaceholdersResolve(rule: String, node: com.google.gson.JsonElement): Boolean {
        if (!rule.contains("{{")) return true
        return braceTemplateRegex.findAll(rule).all { m ->
            val expr = m.groupValues[1].trim()
            if (!expr.startsWith("$.")) {
                true
            } else {
                !extractJsonPath(node, expr.removePrefix("$.")).isNullOrEmpty()
            }
        }
    }

    /** 求值单个 {{...}} 内的表达式 */
    private fun evalTemplateExpr(expr: String, node: com.google.gson.JsonElement, contextUrl: String = baseUrl): String? {
        // {{$.字段}} → JSON 取值
        if (expr.startsWith("$.")) {
            return extractJsonPath(node, expr.removePrefix("$."))
        }
        // {{baseUrl}} → 上下文 URL
        if (expr == "baseUrl") {
            return contextUrl
        }
        // {{baseUrl.replace('a','b')}}、{{java.getString('$.x')}} 等表达式 → 用 Rhino
        if (expr.contains("baseUrl") || expr.contains("$") || expr.contains("java.")) {
            return runCatching {
                val ctx = org.mozilla.javascript.Context.enter()
                try {
                    ctx.optimizationLevel = -1
                    val scope = ctx.initSafeStandardObjects()
                    // 注入 $ 节点（转成可序列化对象）
                    val jsonStr = node.toString()
                    val jsJson = ctx.evaluateString(scope, "($jsonStr)", "<json>", 1, null)
                    scope.put("$", scope, jsJson)
                    scope.put("baseUrl", scope, contextUrl)
                    // 注入 java 桥：{{java.getString('$.x')}} / {{java.timeFormat(...)}} 等
                    scope.put(
                        "java",
                        scope,
                        org.mozilla.javascript.Context.javaToJS(
                            LegadoJavaBridge(jsonStr, jsonStr, contextUrl),
                            scope,
                        ),
                    )
                    val v = ctx.evaluateString(scope, "($expr)", "<expr>", 1, null)
                    org.mozilla.javascript.Context.toString(v)
                } finally {
                    org.mozilla.javascript.Context.exit()
                }
            }.getOrNull()
        }
        return null
    }

    /**
     * 从 JSON 节点按路径取字符串。
     *
     * 支持 `a.b.c`、`a.b[0].c`，以及 **投影** `a.list[*].url` / `a.list.*.url`
     * （jayway JSONPath 语义：`[*]` 之后的字段对每个元素生效，多值换行拼接）。
     *
     * 投影必须走 [LegadoRuleEngine.selectJsonList]：此前的简化实现把 `*` 当成数组下标，
     * `toIntOrNull()` 失败直接返回 null —— 漫画源常见的图片规则 `$.data.images[*].url`
     * 因此恒为空，表现为「有封面、有目录，点进去一张图都没有」。
     */
    private fun extractJsonPath(node: com.google.gson.JsonElement, path: String): String? {
        return runCatching {
            val cleaned = path.removePrefix("$").removePrefix(".").trim()
            val hasProjection = cleaned.contains("[*]") ||
                jsonProjectionStarRegex.containsMatchIn(cleaned)
            if (cleaned.isEmpty()) {
                if (node.isJsonPrimitive) node.asString else null
            } else if (hasProjection) {
                val values = LegadoRuleEngine.selectJsonList(node, cleaned)
                if (values.isEmpty()) null
                // 多值按换行拼接（与 legado「全部获取」语义一致，正文/图片规则按行消费）
                else values.joinToString("\n") { el ->
                    if (el.isJsonPrimitive) el.asString else el.toString()
                }
            } else {
                var current: com.google.gson.JsonElement = node
                val tokens = cleaned.split(jsonPathSplitRegex).filter { it.isNotBlank() }
                for (t in tokens) {
                    current = when {
                        current.isJsonObject -> current.asJsonObject.get(t) ?: return null
                        current.isJsonArray -> {
                            val idx = t.toIntOrNull() ?: return null
                            val arr = current.asJsonArray
                            if (idx < 0 || idx >= arr.size()) return null
                            arr.get(idx)
                        }
                        else -> return null
                    }
                }
                when {
                    current.isJsonPrimitive -> current.asString
                    current.isJsonNull -> null
                    else -> current.toString()
                }
            }
        }.getOrNull()
    }

    // ===== 详情 =====
    override suspend fun detail(item: MediaItem): MediaItem {
        val rule = source.ruleBookInfo
        if (rule.isEmpty()) return item

        // 详情地址也可能自带 `,{...}` 请求配置（如从书架读回的历史数据），先拆出来
        val (detailUrlClean, detailUrlOptions) = splitUrlOptions(item.detailUrl)
        val detailOptions = item.requestOptions.ifBlank { detailUrlOptions }
        val url = if (detailUrlClean.startsWith("http")) detailUrlClean
        else LegadoRuleEngine.toAbsoluteUrl(baseUrl, detailUrlClean) ?: return item

        var content = fetch(url, detailOptions) ?: return item
        // legado 的 init 规则：先对响应体做一次整体变换（很多 App 接口源用它做整体解密 / 去包装）
        content = applyInitRule(content, rule["init"], url)

        var cover = item.cover
        var author = item.author
        var desc = item.desc

        // 判断详情内容是否为 JSON
        val isJson = content.trimStart().startsWith("{") || content.trimStart().startsWith("[")

        fun fieldValue(key: String): String? {
            val r = rule[key] ?: return null
            return if (isJson) {
                // JSON 详情：解析根节点（可能含 data 包装）后提取字段
                runCatching {
                    val root = com.google.gson.JsonParser.parseString(content)
                    val node = if (root.isJsonObject && root.asJsonObject.has("data")) {
                        root.asJsonObject.get("data")
                    } else root
                    renderJsonRule(r, node)
                }.getOrNull()
            } else {
                LegadoRuleEngine.extractString(content, r, baseUrl)
            }
        }

        // 详情规则里也可能出现 `@put:{...}` / `@get:{...}`：
        // 用搜索阶段带出的变量表求值，并把详情阶段新写入的变量继续带下去（目录/正文要用）
        val vars = item.variableMap.toMutableMap()
        val extras = item.extras.toMutableMap()

        LegadoRuleEngine.withVariables(vars) {
            // 详情页的封面同样要转绝对地址（v1.8.2.0）。有的源详情规则给的是站内相对
            // 路径（实测 `/files/article/image/104/104246/104246s.jpg`），直接拿去加载
            // 必然失败 —— 列表规则那边一直有 toAbsoluteUrl，详情这边漏了，于是
            // 「列表没封面 → 靠详情补封面」补回来的仍是一张破图。
            // v1.8.3.0：同上，详情补出来的封面也要清洗，脏值宁可留空让下一次补
            (fieldValue("coverUrl")
                ?.takeIf { it.isNotBlank() }
                ?.let { LegadoRuleEngine.toAbsoluteUrl(baseUrl, it) ?: it }
                ?.let { com.novelreader.core.util.CoverUrl.sanitize(it) })
                ?.let { cover = it }
            author = fieldValue("author") ?: author
            desc = fieldValue("intro") ?: desc
            // 详情页元信息（#27）：状态 / 字数 / 最新章节 / 更新时间
            // 搜索阶段未带出的字段，在此从详情规则补齐（缺失则保留搜索时的值）
            //
            // kind 是**一物两用**的字段：多数源写的是分类（「玄幻」「热血」），
            // 少数源混写状态（「连载中」）。v1.6.9.0 之前只落到 extras["status"]，
            // 结果详情页标签栏（ItemTags 读 extras["kind"]）在只由详情规则给出 kind
            // 的源上永远是空的 —— 小说 / 漫画详情页看不到标签就是这么来的。
            // 现在 extras["kind"] 一定写（状态词会被 ItemTags 过滤掉，不会当标签）；
            // extras["status"] 只在还是空的时候回填，免得把搜索阶段拿到的真实状态
            // （「连载中」）覆盖成分类名（v1.7.0.0）。
            fieldValue("kind")?.takeIf { it.isNotBlank() }?.let {
                extras["kind"] = it
                if (extras["status"].isNullOrBlank()) extras["status"] = it
            }
            fieldValue("wordCount")?.takeIf { it.isNotBlank() }?.let { extras["wordCount"] = it }
            fieldValue("lastUpdate")?.takeIf { it.isNotBlank() }?.let { extras["lastUpdate"] = it }
            fieldValue("lastChapter")?.takeIf { it.isNotBlank() }?.let { extras["lastChapter"] = it }
            // `@put:{k:取值规则}` 是「渲染字段时的副作用」，legado 只要渲染过该字段就会写入变量表。
            // 上面只渲染了 UI 用得到的字段，但变量可能挂在别的字段上：
            // 某源把 `@put:{cid:$.comic_id}` 挂在 `ruleBookInfo.name` 上，
            // 而详情页书名直接用搜索/书架的值（不渲染 name）→ cid 永远写不进变量表 →
            // 章节地址里 `@get:{cid}` 变成空 → 图片接口签名错误 → 正文空白。
            // 因此把所有带 `@put:` 的字段补渲染一遍，保证副作用完整。
            rule.forEach { (key, r) -> if (r.contains("@put:")) fieldValue(key) }
        }

        // 清理简介中的 HTML 标签
        desc = desc?.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            ?.replace(Regex("<[^>]+>"), "")
            ?.trim()

        return item.copy(cover = cover, author = author, desc = desc, extras = extras, variableMap = vars)
    }

    // ===== 目录 =====
    override suspend fun chapterList(item: MediaItem): List<ChapterItem> {
        val rule = source.ruleToc
        if (rule.isEmpty()) return emptyList()

        val (detailUrlClean, detailUrlOptions) = splitUrlOptions(item.detailUrl)
        val detailOptions = item.requestOptions.ifBlank { detailUrlOptions }
        val detailUrl = if (detailUrlClean.startsWith("http")) detailUrlClean
        else LegadoRuleEngine.toAbsoluteUrl(baseUrl, detailUrlClean) ?: return emptyList()

        // 请求头不对会被部分源直接 403：带配置失败后再裸请求一次（v1.9.8.2）。
        // 没有额外配置时第二次请求与第一次完全相同，直接跳过（v1.9.8.3 目录提速）
        val rawContent = fetch(detailUrl, detailOptions)
            ?: (if (detailOptions.isNotBlank()) fetch(detailUrl, null) else null)
            ?: return emptyList()
        // 注意：只应用 **目录规则自己的** init。ruleBookInfo.init 不能套到目录响应上——
        // 很多源的目录列表规则自身就带 `<js>` 解密（如某些 App 接口源），
        // 若先把响应体整体解密，规则里的 `java.getString("$.data")` 就取不到原文了。
        val content = applyInitRule(rawContent, rule["init"], detailUrl)

        // 目录阶段的 `@get:{...}` 变量来自搜索/详情（如 `&comic_id=@get:{cid}`）。
        // 注意：变量表按线程隔离，因此这里只在「不挂起」的求值块内使用，不跨 fetch 持有。
        var vars = item.variableMap.toMutableMap()
        // 变量表为空、但详情规则里确实有 `@put:` 时，先补跑一次详情取变量：
        // 从书架直接打开（条目来自数据库，不带变量表）时否则会取到空 ID → 目录空白。
        if (vars.isEmpty() && source.ruleBookInfo.values.any { it.contains("@put:") }) {
            vars = detail(item).variableMap.toMutableMap()
        }

        // v1.7.9.1：ruleBookInfo.init 产出的变量并入目录阶段（安稳小说：init JS 用
        // `java.get('bid')` 拼出 `{'turl': 目录接口}`，`tocUrl` 规则写裸键 `turl`）。
        // legado 语义：init 的 JS 返回对象时各键成为变量。**只并入变量，不回写目录
        // 响应内容** —— 目录规则自身 init 的解密语义见下方注释，不能破坏。
        val bookInfoInit = source.ruleBookInfo["init"]
        if (!bookInfoInit.isNullOrBlank()) {
            LegadoRuleEngine.withVariables(vars) {
                runCatching {
                    LegadoRuleEngine.evalContentRule(rawContent, bookInfoInit, detailUrl)
                }.getOrNull()?.first?.let { mergeInitVariables(it, vars) }
            }
        }

        // 目录可能有独立 URL：
        // 1. ruleToc.url（URL 模板或选择器规则）
        // 2. ruleBookInfo.tocUrl（需从详情页渲染/提取，baseUrl 指详情页 URL）
        val tocUrlRaw = rule["url"]?.takeIf { it.isNotBlank() }
            ?: source.ruleBookInfo["tocUrl"]?.takeIf { it.isNotBlank() }
        val tocResolved = LegadoRuleEngine.withVariables(vars) {
            tocUrlRaw?.let { resolveTocUrl(it, content, detailUrl, vars) }
        }
        // 重要：**先拆请求配置再绝对化**。
        // tocUrl 常写成 `地址,{"method":"POST","body":"..."}`，若先 toAbsoluteUrl，
        // sanitizeUrl 会把 JSON 里的 `"` `{` `}` 百分号编码（`,{` → `,%7B`），
        // 于是 splitUrlOptions 认不出配置、整串被当成 URL 去 GET ——
        // 目录接口因此恒为空（点外漫画、madara 主题的 ajax 目录都是这种形态）。
        val (tocUrlPart, tocOptions) = splitUrlOptions(tocResolved)
        // 目录地址后可能跟请求配置（`url,{...}`）：地址用于取值与相对拼接，配置用于发请求
        val tocUrlClean = LegadoRuleEngine.toAbsoluteUrl(detailUrl, tocUrlPart).orEmpty()
        val effectiveTocOptions = tocOptions.ifBlank { detailOptions }
        val usesOwnPage = tocUrlClean.isNotBlank() && tocUrlClean != detailUrl
        val firstPageUrl = if (usesOwnPage) tocUrlClean else detailUrl
        val listContent = if (usesOwnPage) {
            fetch(firstPageUrl, effectiveTocOptions)
                ?: (if (effectiveTocOptions.isNotBlank()) fetch(firstPageUrl, null) else null)
                ?: content
        } else content

        val listRule = rule["chapterList"] ?: rule["list"] ?: return emptyList()
        val fieldRules = rule

        // 列表规则以 `<js>` 开头时同样是「JS 产出 JSON」的形态（先用 JS 整体解密）
        val isJson = listRule.startsWith("@json:") || listRule.trimStart().startsWith("<js>") ||
            listContent.trimStart().startsWith("{") || listContent.trimStart().startsWith("[")

        // JSON 目录时，{{baseUrl}} 指代目录实际请求 URL（tocUrl），供 chapterUrl 模板使用
        val jsonContextUrl = tocUrlClean.ifBlank { detailUrl }

        if (isJson) {
            val list = LegadoRuleEngine.withVariables(vars) {
                extractJsonResults(
                    listContent,
                    rule,
                    jsonContextUrl,
                    listRule = rule["chapterList"] ?: rule["list"],
                )
            }
            // 主规则没解析出条目时，按常见 JSON 字段名再兜一层（v1.9.8.2）
            val fields = list.ifEmpty { fallbackJsonChapterFields(listContent) }
            return fields.mapIndexed { index, item ->
                fieldsToChapter(item, index, jsonContextUrl)
            }
        }

        // HTML 目录：支持 nextTocUrl 翻页（legado 语义），循环抓取下一页并追加章节
        data class TocPage(val url: String, val content: String)
        val pages = mutableListOf(TocPage(firstPageUrl, listContent))
        val nextRule = rule["nextTocUrl"]?.takeIf { it.isNotBlank() }
        if (nextRule != null) {
            val visited = mutableSetOf(firstPageUrl)
            var guard = 0
            while (guard++ < 50) {
                val last = pages.last()
                val nextRaw = LegadoRuleEngine.withVariables(vars) {
                    LegadoRuleEngine.extractString(last.content, nextRule, last.url)
                } ?: break
                val nextUrl = LegadoRuleEngine.toAbsoluteUrl(last.url, nextRaw) ?: break
                if (!visited.add(nextUrl)) break
                val nextContent = fetch(nextUrl, effectiveTocOptions) ?: break
                pages.add(TocPage(nextUrl, nextContent))
            }
        }

        var index = 0
        val chapters = pages.flatMap { page ->
            // v1.7.9.1：列表规则含 JS 段（`+<js>` 前缀 / 选择器+尾部 `<js>` / 整条 `@js:`）
            // 时走 JS 段接力（海棠书屋 / 轻菠萝包 / 海马读书 / 52PO）。
            val viaJs = extractListViaJs(page.content, listRule, fieldRules, page.url)
            if (viaJs != null) {
                return@flatMap viaJs.map { fieldsToChapter(it, index++, page.url) }
            }
            // {{baseUrl}} 在目录规则中指「目录页自身地址」（legado 语义），
            // 传 page.url 而非源根地址，否则相对章节链接会被拼错
            LegadoRuleEngine.withVariables(vars) {
                LegadoRuleEngine.extractList(page.content, listRule, fieldRules, page.url).map { fields ->
                    fieldsToChapter(fields, index++, page.url)
                }
            }
        }
        if (chapters.isEmpty()) {
            // 规则对不上改版页面时，按「像章节标题的链接」通用兜底（v1.9.8.2）
            val fallback = fallbackTocLinks(pages.map { it.url to it.content })
                .mapIndexed { i, fields -> fieldsToChapter(fields, i, firstPageUrl) }
            return com.novelreader.core.util.ChapterListNormalizer.normalize(fallback)
        }
        return chapters
    }

    /** JSON 目录通用兜底：在任意层级找「标题 + 地址」字段都齐全的数组 */
    internal fun fallbackJsonChapterFields(json: String): List<Map<String, String>> {
        val root = runCatching { com.google.gson.JsonParser.parseString(json) }.getOrNull()
            ?: return emptyList()
        val titleKeys = listOf("chapterName", "title", "name", "chapterTitle", "sectionName")
        val urlKeys = listOf("chapterUrl", "url", "link", "href", "chapterLink")

        fun firstString(obj: com.google.gson.JsonObject, keys: List<String>): String? {
            for (key in keys) {
                val value = obj.get(key) ?: continue
                if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                    return value.asString.takeIf { it.isNotBlank() }
                }
            }
            return null
        }

        fun findArrays(node: com.google.gson.JsonElement, depth: Int): List<com.google.gson.JsonArray> {
            if (depth > 5) return emptyList()
            val out = mutableListOf<com.google.gson.JsonArray>()
            if (node.isJsonArray) {
                out += node.asJsonArray
                node.asJsonArray.forEach { out += findArrays(it, depth + 1) }
            } else if (node.isJsonObject) {
                node.asJsonObject.entrySet().forEach { (_, value) -> out += findArrays(value, depth + 1) }
            }
            return out
        }

        for (array in findArrays(root, 0)) {
            val fields = array.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val obj = element.asJsonObject
                val title = firstString(obj, titleKeys) ?: return@mapNotNull null
                val url = firstString(obj, urlKeys) ?: return@mapNotNull null
                mapOf("chapterName" to title, "chapterUrl" to url)
            }
            if (fields.size >= 2) return fields
        }
        return emptyList()
    }

    /** HTML 目录通用兜底：抓标题像章节的链接，地址按目录页绝对化 */
    internal fun fallbackTocLinks(pages: List<Pair<String, String>>): List<Map<String, String>> {
        val chapterLike = Regex(
            """(?:第\s*[0-9０-９〇零一二三四五六七八九十百千万两]+\s*[章节回话幕折篇集卷部]|序章|楔子|引子|番外|外篇|Chapter\s+\d+|^\d{1,4}\s*[.、)）:：])""",
            RegexOption.IGNORE_CASE,
        )
        return pages.flatMap { (pageUrl, html) ->
            val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return@flatMap emptyList()
            doc.select("a[href]").mapNotNull { anchor ->
                val title = anchor.text().trim()
                    .takeIf { it.length in 1..60 && chapterLike.containsMatchIn(it) }
                    ?: return@mapNotNull null
                val href = anchor.absUrl("href").takeIf { it.isNotBlank() }
                    ?: LegadoRuleEngine.toAbsoluteUrl(pageUrl, anchor.attr("href")).orEmpty()
                if (href.isBlank()) null else mapOf("chapterName" to title, "chapterUrl" to href)
            }
        }
    }

    /**
     * v1.7.9.1：JS 列表规则入口（接在引擎 [LegadoRuleEngine.extractListRaw] 的段接力和
     * [extractJsonListViaJs] 的 JSON 版之间，任务 #127）。
     *
     * 覆盖三种形态：整条 `@js:` / `<js>`、选择器（或 JSON 路径）+ 尾部 `<js>`、
     * `+<js>` 前缀（轻菠萝包的纯 JS 目录解析，`java.*` 桥读整页）。
     *
     * @return 字段表列表；规则不含 JS 段或 JS 没产出内容时返回 null（调用方走原路径）
     */
    private fun extractListViaJs(
        content: String,
        listRule: String,
        fieldRules: Map<String, String>,
        contextUrl: String,
        varsSink: MutableList<Map<String, String>>? = null,
    ): List<Map<String, String>>? {
        var r = listRule.trim()
        if (r.isEmpty() || !r.hasJsSegment()) return null
        var reverse = false
        if (r.length > 1 && r.startsWith("-") && !r[1].isDigit()) {
            reverse = true
            r = r.substring(1).trim()
        }
        // 段接力（引擎负责剥 `+`、拆 JS 段、按段求值）
        val raw = LegadoRuleEngine.extractListRaw(content, r, contextUrl) ?: return null
        val pairs = raw.mapNotNull { item -> fieldsFromRawItem(item, fieldRules, contextUrl) }
        val ordered = if (reverse) pairs.reversed() else pairs
        varsSink?.addAll(ordered.map { it.second })
        return ordered.map { it.first }
    }

    /** 目录字段 -> ChapterItem（pageBase 为章节锚点所在页面 URL，相对地址按其解析） */
    private fun fieldsToChapter(fields: Map<String, String>, index: Int, pageBase: String): ChapterItem {
        // 章节名为空串时也要落到默认名（漫画源的 `.reading` 按钮常是纯图标，
        // `text` 取不到字，若直接用 "" 会渲染成一行空白，看起来像「没有目录」）。
        val name = fields["chapterName"]?.takeIf { it.isNotBlank() }
            ?: fields["name"]?.takeIf { it.isNotBlank() }
            ?: fields["title"]?.takeIf { it.isNotBlank() }
            ?: "第${index + 1}话"
        val chapterUrlRaw = fields["chapterUrl"] ?: fields["url"] ?: ""
        // 章节地址后可能跟请求配置（`url,{"method":...,"headers":{...}}`）：
        // 漫画 App 接口源把 access-token / m-request-id 签名放在这里，正文请求必须带上。
        // 注意：**地址保持原样（含请求配置）**，另外再单独解析出 requestOptions。
        // 这样 url 被写进进度 / 章节缓存 / 书签后，签名依旧随地址保留，
        // 「最近阅读续读」「离线缓存重放」不会因为配置丢失而请求失败；
        // 发请求时由 content() 统一拆分（见其中注释）。
        val (chapterUrlOnly, reqOptions) = splitUrlOptions(chapterUrlRaw)
        val absClean = LegadoRuleEngine.toAbsoluteUrl(pageBase, chapterUrlOnly) ?: chapterUrlOnly
        val chapterUrl = if (reqOptions.isBlank()) absClean else "$absClean,${reqOptions}"
        return ChapterItem(
            id = absClean.ifBlank { "$index" },
            title = name,
            url = chapterUrl,
            requestOptions = reqOptions,
            index = index,
            sourceId = info.id,
        )
    }

    /** 渲染仅含 {{baseUrl}} 等简单占位符的 URL 模板（baseUrl 用给定上下文替换） */
    private fun renderUrlTemplate(template: String, contextUrl: String): String {
        // `@get:{k}` → 变量回填（如目录接口的 `&comic_id=@get:{bid}`）
        val t = LegadoRuleEngine.resolveGetRules(template)
        var out = t.replace("{{baseUrl}}", contextUrl)
            .replace("{{baseUrl.replace('?paging=0','')}}", contextUrl.replace("?paging=0", ""))
        // v1.7.9.1：其余 {{...}} 是 JS 表达式（legado 语义）——爱下电子书把 POST 请求
        // 配置的 body 写成 `bid={{baseUrl.match(/\/(\d+)/)[1]}}`，从详情地址取 bid。
        // 此前表达式原样留在 body 里，服务端收到字面量后返回 `{"rs":200,"data":[]}`，
        // 目录恒空。以 baseUrl 为作用域逐个求值，失败保留原样（不比修复前更差）。
        if (out.contains("{{")) out = LegadoRuleEngine.evalTemplateJs(out, contextUrl)
        return out
    }

    /**
     * 解析目录地址（legado `AnalyzeUrl` 语义，v1.7.9.1 增强）。
     *
     * - **整条 JS**（`@js:` / `<js>`）：以详情页为数据源求值出地址。先渲染规则里的
     *   `{{...}}` 占位（米读小说的 `@js:` 里带 `{{$.book_id}}`），再执行 JS
     *   （海棠书屋从详情页匹配出全量目录接口；轻菠萝包把详情地址改写成目录站地址）；
     * - **详情页为 JSON**：按 JSON 节点渲染 `{{$.字段}}` 模板（中文书城 / 企鹅阅读 /
     *   安轻小说 / 红薯阅读等 App 接口源的目录地址带 bookId 模板）。根节点取不到
     *   字段时再试 `data` 包装内层（不同接口的包装层级不一样）；
     * - 含 `http` 或 `{{baseUrl}}` → URL 模板渲染；
     * - 否则视为「选择器规则」，从详情页中提取（如 `.yuedu@a@href##...`）。
     *
     * internal：单测直接对目录地址推导写断言（同 module 可见）。
     *
     * @param vars 搜索/详情/init 阶段积累的变量表。**裸键规则**（如安稳小说的
     *   `turl`）先在这里查表 —— legado 里 init 返回 `{'turl':...}` 后，tocUrl
     *   写变量名即可取到值；查不到再走后面的选择器/模板逻辑。
     */
    internal fun resolveTocUrl(
        raw: String,
        detailContent: String,
        detailUrl: String,
        vars: Map<String, String> = emptyMap(),
    ): String? {
        val r = raw.trim()
        if (r.isBlank()) return null

        // 0) 裸键变量引用（`turl` 这类纯标识符永远不是合法选择器，查不到不影响后续逻辑）
        if (r.matches(Regex("[A-Za-z_][\\w.]*"))) {
            vars[r]?.takeIf { it.isNotBlank() }?.let { return it }
        }

        // 1) 整条 JS：先渲染 {{}} 占位，再以求值结果为地址
        val js = jsBodyOf(r)
        if (js != null) {
            val script = renderTocTemplate(js, detailContent, detailUrl) ?: js
            return LegadoRuleEngine.evalJsWithContent(script, detailContent, detailUrl)
                ?.trim()?.takeIf { it.isNotBlank() }
        }

        // 2) 详情页是 JSON：按节点渲染（{{$.x}} 模板 / @json: / ## 正则），
        //    根节点取不到时再试 data 包装内层（不同接口的包装层级不一样）
        if (detailContent.trimStart().let { it.startsWith("{") || it.startsWith("[") }) {
            val rendered = runCatching {
                val root = com.google.gson.JsonParser.parseString(detailContent)
                val direct = renderJsonRule(r, root, detailUrl)
                // 模板占位符在根层取不到时，direct 已是缺字段的残品
                // （如 `.../novel//chapters`）——必须换 data 内层重渲，不能直接采用
                if (direct.isNullOrBlank() || (r.contains("{{") && !jsonPlaceholdersResolve(r, root))) {
                    (root as? com.google.gson.JsonObject)?.get("data")
                        ?.let { renderJsonRule(r, it, detailUrl) } ?: direct
                } else {
                    direct
                }
            }.getOrNull()
            if (!rendered.isNullOrBlank()) return rendered
        }

        // 3) URL 模板 / 选择器
        return if (r.startsWith("http") || r.contains("{{")) {
            renderUrlTemplate(r, detailUrl)
        } else {
            LegadoRuleEngine.extractString(detailContent, r, detailUrl)
        }
    }

    /** 目录地址模板渲染：详情页是 JSON 时按节点渲染 `{{$.x}}`，否则只替换 `{{baseUrl}}` */
    private fun renderTocTemplate(template: String, detailContent: String, detailUrl: String): String? {
        val isJson = detailContent.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        if (!isJson) return renderUrlTemplate(template, detailUrl)
        return runCatching {
            val root = com.google.gson.JsonParser.parseString(detailContent)
            renderJsonTemplate(template, root, detailUrl)
                ?: (root as? com.google.gson.JsonObject)?.get("data")
                    ?.let { renderJsonTemplate(template, it, detailUrl) }
        }.getOrNull()
    }

    // ===== 正文 =====
    override suspend fun content(chapter: ChapterItem): ContentResult {
        val rule = source.ruleContent
        // 规则为空不再直接返回空：extractNovelText 已有 body 兜底（v1.9.8.2）

        // 章节地址后可能跟请求配置（access-token / m-request-id 等签名），先拆出来再发请求。
        // 注意：目录阶段（fieldsToChapter）已把这段配置剥离并存进 ChapterItem.requestOptions，
        // 因此这里必须优先用 requestOptions，否则 `url` 已是干净地址 → 后缀为空 →
        // 签名请求头全部丢失 → 部分 App 接口源返回错误数据 → 正文空白。
        val (chapterUrlClean, urlOptions) = splitUrlOptions(chapter.url)
        val reqOptions = chapter.requestOptions.ifBlank { urlOptions }
        val url = if (chapterUrlClean.startsWith("http")) chapterUrlClean
        else LegadoRuleEngine.toAbsoluteUrl(baseUrl, chapterUrlClean) ?: return ContentResult()

        // 带签名请求头失败时再裸请求一次：部分源对多余请求头 / 错误 Referer 直接 403，
        // 而规则本身只靠 URL 就能取到正文（v1.9.8.2）。
        val content = fetch(url, reqOptions)
            ?: (if (reqOptions.isNotBlank()) fetch(url, null) else null)
            ?: return ContentResult()

        return when (info.type) {
            com.novelreader.domain.model.SourceType.COMIC -> {
                val result = extractComicImages(content, rule, url)
                // v1.9.8.3：一章图片都没有时，页面往往只剩「购买本章」「VIP专享」话术
                if (result.comicImages.isNullOrEmpty()) restrictIfPaywall(result, content) else result
            }
            com.novelreader.domain.model.SourceType.VIDEO -> {
                extractVideoUrl(content, rule)
            }
            else -> {
                extractNovelText(content, rule, url)
            }
        }
    }

    /**
     * VIP / 付费 / 登录墙兜底（v1.9.8.3）：正文（或图片）拿不到时再看一眼原始响应。
     *
     * 命中就把结果换成「带原因的受限结果」，阅读页据此说清楚「这一章要 VIP」，
     * 而不是笼统报「正文为空，可能源已失效」把人引到换源 / 修规则的错方向。
     */
    private fun restrictIfPaywall(
        result: ContentResult,
        body: String,
    ): ContentResult {
        val kind = com.novelreader.core.text.PaywallDetector.detect(result.novelText, body)
            ?: return result
        return ContentResult.restricted(com.novelreader.core.text.PaywallDetector.message(kind))
    }

    /** 提取小说正文 */
    internal suspend fun extractNovelText(content: String, rule: Map<String, String>, pageUrl: String): ContentResult {
        val contentRule = rule["content"] ?: rule["text"] ?: ""
        if (contentRule.isBlank()) {
            // 无规则时取 body 文本
            val bodyText = normalizePlainText(Jsoup.parse(content).body()?.wholeText() ?: "")
            return restrictIfPaywall(ContentResult.novel(bodyText), content)
        }

        // JSON 正文（如 {"code":200,"data":{"content":"..."}}）
        // 注意：content 规则通常自带 data 前缀（如 "data.content"），相对根节点解析
        val isJson = content.trimStart().startsWith("{") || content.trimStart().startsWith("[")

        // 单页正文提取（原始 HTML 片段或纯文本）
        fun extractPage(c: String): String = if (isJson) {
            runCatching {
                val root = com.google.gson.JsonParser.parseString(c)
                renderJsonRule(contentRule, root)
            }.getOrNull() ?: ""
        } else {
            // 用 pageUrl（当前正文页地址）作上下文：相对链接与 {{baseUrl}} 语义与 legado 一致
            LegadoRuleEngine.extractString(c, contentRule, pageUrl) ?: ""
        }

        var text = extractPage(content)
        // 主规则没抓到正文时，用通用规则再兜一层（v1.9.8.2）：
        // 站点改版后选择器 / JSONPath 会失效，但正文往往仍在常见容器里。
        if (text.isBlank()) {
            text = if (isJson) fallbackJsonText(content) else fallbackHtmlText(content)
        }

        // 正文翻页：nextContentUrl（legado 语义），循环抓取下一页正文并拼接
        val nextRule = rule["nextContentUrl"]?.takeIf { it.isNotBlank() }
        if (nextRule != null && !isJson) {
            val visited = mutableSetOf(pageUrl)
            var curUrl = pageUrl
            var curContent = content
            var guard = 0
            while (guard++ < 30) {
                val nextRaw = LegadoRuleEngine.extractString(curContent, nextRule, curUrl) ?: break
                val nextUrl = LegadoRuleEngine.toAbsoluteUrl(curUrl, nextRaw) ?: break
                if (!visited.add(nextUrl)) break
                val nextContent = fetch(nextUrl) ?: break
                text += "\n" + extractPage(nextContent)
                curContent = nextContent
                curUrl = nextUrl
            }
        }

        // ## 正则净化（非 JSON 路径下已由 renderJsonRule 处理；此处兜底 HTML 路径）
        val cleaned = if (!isJson) {
            val afterRegex = applySourceReplaceRegex(text, rule["replaceRegex"])
            // 正文规则常带 @html 提取（如 xxx@html），结果是 HTML 片段，
            // 必须转成纯文本（按块级标签保留段落换行），否则 div/br/&nbsp; 直接显示给用户
            htmlToPlainText(afterRegex, pageUrl)
        } else {
            // JSON 正文可能是含 <br>/&nbsp; 的 HTML 片段，同样归一化并保留缩进
            normalizePlainText(applyHtmlEntities(text, pageUrl))
        }
        // v1.9.8.3：正文为空 / 只剩一句「本章为VIP章节」时，先判是不是被源回绝了
        return restrictIfPaywall(ContentResult.novel(cleaned), content)
    }

    /**
     * JSON 正文的通用兜底（v1.9.8.2）。
     *
     * 书源里的 `content` 规则常写死 `data.content`，站点把字段改成 `text` / `body` /
     * `chapterContent` 后整章空白。这里按常见键名递归找一段足够长的文本；
     * 字段里塞的是 HTML 片段时先过 Jsoup 转纯文本。
     */
    internal fun fallbackJsonText(json: String): String = fallbackJsonText(json, 0)

    /**
     * [fallbackJsonText] 的递归实现。
     *
     * 补充判定（来自 Legado/阅读 规则文档的常见形态）：
     * - `{{$.result.content}}` 模板式的字段同样可能藏在 `expand` / `chapter` 里；
     * - 正文可能是字符串数组（逐段），要拼起来而不是丢掉；
     * - 少数接口把 JSON 正文再序列化成字符串（双重编码），需要再解一层。
     */
    private fun fallbackJsonText(json: String, depth: Int): String {
        if (depth > 2) return ""
        val root = runCatching { com.google.gson.JsonParser.parseString(json) }.getOrNull()
            ?: return ""
        val textKeys = listOf(
            "content", "text", "body", "chapterContent", "novel", "article", "data", "result", "html",
        )
        val objectKeys = listOf("data", "result", "chapter", "chapters", "book", "novel", "expand", "content")

        fun stringOf(value: com.google.gson.JsonElement): String? = when {
            value.isJsonPrimitive && value.asJsonPrimitive.isString -> value.asString
            value.isJsonArray -> value.asJsonArray
                .takeIf { arr -> arr.all { it.isJsonPrimitive && it.asJsonPrimitive.isString } }
                ?.joinToString("\n") { it.asString }
            else -> null
        }

        fun findText(node: com.google.gson.JsonElement, level: Int): String? {
            if (level > 6) return null
            if (node.isJsonObject) {
                val obj = node.asJsonObject
                for (key in textKeys) {
                    val value = obj.get(key) ?: continue
                    val s = stringOf(value) ?: continue
                    if (s.length >= 20) return s
                }
                for (key in objectKeys) {
                    val value = obj.get(key) ?: continue
                    findText(value, level + 1)?.let { return it }
                }
            }
            if (node.isJsonArray) {
                for (element in node.asJsonArray) findText(element, level + 1)?.let { return it }
            }
            return null
        }

        val raw = findText(root, 0) ?: return ""
        val unwrapped = if (raw.trimStart().startsWith("{") || raw.trimStart().startsWith("[")) {
            fallbackJsonText(raw, depth + 1).ifBlank { raw }
        } else {
            raw
        }
        return if (unwrapped.contains('<') || unwrapped.contains("&lt;")) {
            normalizePlainText(Jsoup.parse(unwrapped).wholeText())
        } else {
            normalizePlainText(unwrapped)
        }
    }

    /**
     * HTML 正文的通用兜底（v1.9.8.2）：按常见容器选择器依次找一段像正文的长文本。
     * 只接受「足够长」的结果，避免把导航 / 版权栏 / 登录提示塞进正文。
     */
    internal fun fallbackHtmlText(html: String): String {
        val doc = runCatching { Jsoup.parse(html) }.getOrNull() ?: return ""
        doc.select("script,style,nav,header,footer").forEach { it.remove() }
        val selectors = listOf(
            "#content", "#chapter-content", "#chapterContent", "#article",
            ".chapter-content", ".read-content", ".article-content", ".post-content",
            ".entry-content", ".content", ".article", ".nr", ".neirong", ".text",
            "article", "[id*=content]", "[class*=content]", "body",
        )
        for (selector in selectors) {
            val element = doc.selectFirst(selector) ?: continue
            val text = normalizePlainText(element.wholeText())
            val chinese = text.count { it in '\u4e00'..'\u9fff' }
            if (text.length >= 30 && (chinese >= 10 || text.length >= 200)) return text
        }
        return ""
    }

    /**
     * 漫画图片的通用兜底（v1.9.8.4）：规则没写 / 站点改了键名时，仍从响应里找出图片。
     *
     * 与小说正文的 [fallbackJsonText] / [fallbackHtmlText] 对称：
     * - JSON 按常见键（images/image/img/pics/list/data/result/content…）递归找地址，
     *   兼容字符串数组、对象里的 url/src 字段、以及再包一层的双重编码 JSON；
     * - HTML 先扫常见漫画容器，再扫整页 `<img>`，属性按 src → data-src →
     *   data-original → data-echo → data-url 回退（同 venera 的字段容错口径）；
     * - 图标 / 占位图 / data URI 一律丢掉，保持顺序去重。
     */
    internal fun fallbackComicImages(content: String, pageUrl: String): List<String> =
        MediaFallbackRules.collectComicImages(content, pageUrl)

    /**
     * 视频地址的通用兜底（v1.9.8.4）：规则失效时从响应里找直链。
     *
     * 参考 Moon_TV 的口径：多键查找 → `$${'$'}$` / `#` / `$` 多线路拆分 →
     * `<video>/<source src>` 属性 → m3u8/mp4 正则（先 m3u8 后 mp4）→ JS 变量。
     * 结果优先返回真正的 m3u8/mp4，避免把封面图或统计 URL 当播放地址。
     */
    internal fun fallbackVideoUrl(content: String): String =
        MediaFallbackRules.collectVideoUrl(content, baseUrl)

    /**
     * 应用书源级 replaceRegex 净化规则（legado 语义）：
     * - `##正则` → 删除匹配
     * - `##正则##替换` → 替换（支持 $1 分组）
     * - 无 ## 前缀 → 整串视为正则删除
     */
    private fun applySourceReplaceRegex(text: String, raw: String?): String {
        if (raw.isNullOrBlank()) return text
        val body = if (raw.startsWith("##")) raw.substring(2) else raw
        if (body.isBlank()) return text
        val regex = body.substringBefore("##")
        val replacement = body.substringAfter("##", "")
        return runCatching { text.replace(Regex(regex), replacement) }.getOrDefault(text)
    }

    /** 解码 JSON 正文里常见的 HTML 实体与 <br> 标签（保留段落与缩进） */
    private fun applyHtmlEntities(text: String, pageUrl: String? = null): String {
        if (text.isBlank()) return text
        var t = text
        if (t.contains('<')) {
            t = runCatching {
                val doc = Jsoup.parse(t)
                doc.outputSettings().prettyPrint(false)
                replaceNovelImages(doc, pageUrl)
                doc.select("br").forEach { it.appendText("\n") }
                doc.select("p, div").forEach { it.appendText("\n") }
                doc.wholeText()
            }.getOrDefault(t)
        }
        return t.replace("&nbsp;", "\u3000")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }

    /**
     * HTML 片段转正文纯文本：
     * - br 视为换行；p/div 等块级标签边界视为段落换行；
     * - 其余标签剥除；HTML 实体（&nbsp; 等）由 Jsoup 自动解码。
     * 已经是纯文本（不含标签）时原样返回（避免误伤含 < 的正文）。
     *
     * 注意：**不要 trim 掉段首的全角空格**——中文小说源常用 `\u3000\u3000` 做首行缩进，
     * 旧实现对每行做了 `trim()`，把缩进一并删除，导致「段落没有首行缩进」。
     * 这里只压缩「行尾空白与行内连续空白」，保留行首缩进。
     */
    private fun htmlToPlainText(text: String, pageUrl: String? = null): String {
        if (!text.contains('<')) return normalizePlainText(text)
        return runCatching {
            val doc = Jsoup.parse(text)
            doc.outputSettings().prettyPrint(false)
            // v1.9.7.1：先把 <img> 换成独立成行的 `![alt](绝对地址)`，
            // 阅读页 A10 的 ReaderImageParser 会把它抽成插图卡片并从正文剔除
            replaceNovelImages(doc, pageUrl)
            // Jsoup 的 text() 会丢失段落边界，先用 br 换行占位再转
            doc.select("br").forEach { it.appendText("\n") }
            // 块级标签结束处补换行，让 <p>/<div> 之间形成分段
            doc.select("p, div").forEach { it.appendText("\n") }
            val raw = doc.wholeText()
            normalizePlainText(raw)
        }.getOrDefault(text)
    }

    /**
     * 把正文 HTML 里的 `<img>` 换成阅读页能识别的插图段落（v1.9.7.1）。
     *
     * - 相对地址按**当前正文页 URL**补全（与漫画正文同一口径），协议相对地址、
     *   `data-src` / `data-original` 这类懒加载字段一并支持；
     * - URL 经 [CoverUrl.sanitize] 清洗，JS `undefined` / 空值字面量不会混进正文；
     * - 图床 host 注册进 [CoverHeaderRegistry]，让图片请求带站点 Referer / UA，
     *   否则独立图床上会 403；
     * - 输出格式严格是整行 `![alt](url)`，与 `ReaderImageParser` 的识别规则一致。
     */
    internal fun replaceNovelImages(doc: org.jsoup.nodes.Document, pageUrl: String?) {
        val imgs = doc.select("img").toList()
        if (imgs.isEmpty()) return
        for (img in imgs) {
            val raw = listOf("data-src", "data-original", "data-url", "data-echo", "src")
                .asSequence()
                .map { img.attr(it) }
                .firstOrNull { it.isNotBlank() }
                ?: continue
            // JS 字符串字面量常把斜杠转义（`https:\/\/…`），先归一再补全，
            // 否则会把整串当作相对路径拼到章节地址后面
            val normalized = raw.replace("\\/", "/").replace('\\', '/').replace("&amp;", "&").trim()
            val url = com.novelreader.core.util.CoverUrl.resolve(normalized, pageUrl) ?: continue
            rememberNovelImageHost(url)
            val alt = img.attr("alt").ifBlank { img.attr("title") }
                .replace(']', ' ').replace(')', ' ').replace('\n', ' ').trim()
            img.before("\n![${alt}](${url.replace(")", "%29")})\n")
            img.remove()
        }
    }

    /** 正文插图的图床 host 注册请求头（v1.9.7.1，与封面注册同一套语义） */
    private fun rememberNovelImageHost(url: String) {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        val registered = buildMap {
            putAll(headers)
            if (keys.none { it.equals("Referer", ignoreCase = true) }) put("Referer", baseUrl)
            if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                put("User-Agent", com.novelreader.core.network.UserAgents.WEB)
            }
        }
        com.novelreader.core.image.CoverHeaderRegistry.registerIfAbsent(host, registered)
    }

    /**
     * 规范化纯文本：保留每行行首缩进（全角/半角空格），仅压缩行尾与行内多余空白，
     * 并把连续空行折叠为单空行。
     */
    private fun normalizePlainText(raw: String): String {
        if (!raw.contains('\n')) return raw.trimEnd()
        return raw.split("\n")
            .joinToString("\n") { line ->
                // 1) 保留行首空白（缩进）；2) 行内多空格压缩为一个半角空格；3) 去掉行尾空白
                val leading = line.takeWhile { it == ' ' || it == '\t' || it == '\u3000' }
                val rest = line.substring(leading.length)
                    .replace(Regex("[ \\t\\u00A0]{2,}"), " ")
                    .trimEnd()
                leading + rest
            }
            // 连续 3 个以上换行折叠为 1 个空行
            .replace(Regex("\n{3,}"), "\n\n")
            .trim('\n')
    }

    /**
     * 提取漫画图片列表。
     *
     * 与小说正文不同，漫画图片有两点关键差异：
     * 1. 图片地址必须相对**章节页 URL**解析（源里大量使用相对路径 / `{{baseUrl}}`）；
     * 2. 多数漫画站有防盗链，必须带 `Referer`（源规则里常写 `header={"Referer":baseUrl}`），
     *    否则 CDN 返回 403 → 页面「无法加载」。这里把请求头一并带给图片加载器。
     *
     * 可见性为 internal：供单元测试直接注入 HTML + 规则做离线验证（无需联网）。
     */
    internal fun extractComicImages(content: String, rule: Map<String, String>, pageUrl: String): ContentResult {
        val contentRule = rule["content"] ?: rule["images"] ?: ""
        val baseHeaders = imageHeaders(pageUrl)
        // v1.9.8.4：规则没写也别直接空手而归，按通用口径扫一遍响应（与小说正文一致）
        if (contentRule.isBlank()) return ContentResult.comic(fallbackComicImages(content, pageUrl), baseHeaders)

        // 单张图片地址可能带「按图请求头」后缀：`url,{"headers":{...}}`（legado 约定）
        val perImageHeaders = LinkedHashMap<String, String>()

        // JSON 正文（如 {"data":{"images":[...]}}）：规则相对根节点解析
        val isJson = content.trimStart().startsWith("{") || content.trimStart().startsWith("[")
        if (isJson && !contentRule.contains("@js:") && !contentRule.contains("<js>")) {
            return runCatching {
                val root = com.google.gson.JsonParser.parseString(content)
                val rendered = renderJsonRule(contentRule, root)
                val urls = parseImageList(rendered, pageUrl, perImageHeaders)
                ContentResult.comic(urls, baseHeaders + perImageHeaders)
            }.getOrDefault(ContentResult.comic(fallbackComicImages(content, pageUrl), baseHeaders))
        }

        // 尾部 @js:/<js> 规则：走兼容 legado 的求值（额外提供 src 与 java.*，并可读取 headers 变量）
        val (value, jsHeadersJson) = LegadoRuleEngine.evalContentRule(content, contentRule, pageUrl)
        val jsHeaders = parseHeaderJson(jsHeadersJson)

        val doc = Jsoup.parse(content)
        val images = mutableListOf<String>()

        fun addImage(rawSrc: String) {
            if (rawSrc.isBlank()) return
            val (url, hdr) = splitUrlAndHeaders(rawSrc)
            if (hdr.isNotEmpty()) perImageHeaders.putAll(hdr)
            LegadoRuleEngine.toAbsoluteUrl(pageUrl, url)?.let { images.add(it) }
        }

        // 支持 @css: 选择器提取多图
        if (contentRule.startsWith("@css:")) {
            val selector = contentRule.substringAfter("@css:").trim()
            val imgAttr = rule["imageStyle"] ?: "src"
            doc.select(selector).forEach { el ->
                val src = when (imgAttr.uppercase()) {
                    "FULL" -> el.attr("src").ifEmpty { el.attr("data-src").ifEmpty { el.attr("data-original") } }
                    else -> el.attr(imgAttr.lowercase()).ifEmpty { el.attr("src") }
                }
                addImage(src)
            }
        } else {
            // 常规选择器（如 class.xx@tag.img@html）或 JS 结果（可能是 HTML 片段 / 地址列表）
            val html = value ?: LegadoRuleEngine.extractString(content, contentRule, pageUrl)
            if (!html.isNullOrBlank()) {
                // (1) JS 拼出的 `<img src="url,{"headers":{...}}">`：src 内部含有引号，
                //     HTML 解析会在第一个引号处截断，导致请求头后缀丢失。
                //     这里按「一直取到 `">`」的方式抓 img 的 src/data-src，保住地址与请求头。
                //     （限定在 <img> 标签内，避免误抓 <script src> 之类的地址）
                if (html.contains("<img", ignoreCase = true)) {
                    Regex(
                        """<img\b[^>]*?\s(?:data-)?src\s*=\s*"([\s\S]*?)"(?=\s*/?>)""",
                        RegexOption.IGNORE_CASE,
                    ).findAll(html).forEach { m -> addImage(m.groupValues[1]) }
                }
                // (2) 结果可能本身就是图片地址列表（换行/逗号分隔，或 JSON 数组）
                if (images.isEmpty()) {
                    val direct = parseImageList(html, pageUrl, perImageHeaders)
                    if (direct.isNotEmpty()) images.addAll(direct)
                }
                // (3) 退化为「结果是 HTML 片段」
                if (images.isEmpty()) {
                    val subDoc = Jsoup.parse(html)
                    subDoc.select("img").forEach { img ->
                        addImage(
                            img.attr("src").ifEmpty {
                                img.attr("data-src").ifEmpty { img.attr("data-original") }
                            }
                        )
                    }
                }
                // (4) 兜底：结果里直接出现裸图片地址（如 JS 拼接的数组字符串）
                if (images.isEmpty()) {
                    Regex("https?://[^\\s\"'<>,\\[\\]{}]+").findAll(html).forEach { m ->
                        val u = m.value
                        if (Regex("\\.(jpg|jpeg|png|webp|gif|bmp|avif)(\\?|$)", RegexOption.IGNORE_CASE)
                                .containsMatchIn(u)
                        ) images.add(u)
                    }
                }
            }
        }
        // 部分站点的漫画页是「每页按 N 段纵向打乱」后下发的，页面里只给出推导段数的元数据
        // （`var scramble_id` / `var aid`），段数本身要按 aid + 页序号现算。
        // 见 [com.novelreader.core.image.HashBandScramble]。
        // 规则取不到图（站点改键名 / 选择器失效）时走通用兜底，与小说正文同口径
        val allImages = images.ifEmpty { fallbackComicImages(content, pageUrl) }
        val (pageImages, scripts) = bandScramble(content, allImages)
        return ContentResult.comic(pageImages.distinct(), baseHeaders + jsHeaders + perImageHeaders, scripts)
    }

    /**
     * 生成「逐图分段还原标记」，顺带剔掉混在正文里的广告位。
     *
     * 站点不在页面上直接给段数，而是给出两个元数据，由前端按
     * `md5(aid + 页序号)` 现算（算法见 [com.novelreader.core.image.HashBandScramble]）。
     * 因此这里把每张图对应的段数算出来，拼成阅读链路认识的 `bands:N` 标记。
     *
     * 只有页面**同时**声明 `scramble_id` 与 `aid`、且 `aid >= scramble_id` 时才启用：
     * 早期专辑（`aid < scramble_id`）是原样下发的，误判会把正常图切乱。
     *
     * 同一段 HTML 里除了正文页图，还夹着站点广告位 / 占位图 —— 它们**没有页序号**。
     * 正规页图够多时按页序号筛选，把广告位一并挡在正文之外。
     *
     * @return 过滤后的图片列表（保持原顺序）与「地址 → 标记」映射
     */
    private fun bandScramble(
        content: String,
        images: List<String>,
    ): Pair<List<String>, Map<String, String>> {
        if (images.isEmpty() || !content.contains("scramble_id")) return images to emptyMap()
        val scrambleId = Regex("""var\s+scramble_id\s*=\s*(\d+)""")
            .find(content)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return images to emptyMap()
        val aid = Regex("""var\s+aid\s*=\s*(\d+)""")
            .find(content)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return images to emptyMap()
        if (aid < scrambleId) return images to emptyMap()

        val withPageId = images.mapNotNull { url -> pageIdOf(url)?.let { url to it } }
        val kept = if (withPageId.size >= MIN_PAGES) withPageId.map { it.first } else images

        val scripts = LinkedHashMap<String, String>(kept.size)
        kept.forEachIndexed { index, url ->
            // 页序号取自文件名主干（`…/00001.webp` → `00001`），与站点前端的取法一致
            val pageId = pageIdOf(url) ?: (index + 1).toString().padStart(5, '0')
            scripts[url] = com.novelreader.core.image.HashBandScramble.script(
                com.novelreader.core.image.HashBandScramble.bandCount(aid, pageId),
            )
        }
        return kept to scripts
    }

    /** 取图片地址里的页序号（不带扩展名）；不是纯数字则返回 null（广告位、占位图） */
    private fun pageIdOf(url: String): String? {
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        if (name.isEmpty()) return null
        val stem = name.substringBeforeLast('.', name)
        return stem.takeIf { it.length <= 6 && it.all(Char::isDigit) }
    }

    /**
     * 判断一个片段是否「像图片地址」。
     *
     * 需要接受相对地址（如 `2.jpg`、`../img/3.png`）——它们要按章节页 URL 解析；
     * 同时排除规则结果里混进来的 HTML/JSON 残片。
     */
    private fun String.isUrlLike(): Boolean {
        if (isBlank()) return false
        if (startsWith("__HDR__")) return true
        if (any { it == '<' || it == '>' || it == '"' || it == '\'' || it == ' ' || it == '\t' }) return false
        if (startsWith("http://") || startsWith("https://") || startsWith("//") ||
            startsWith("/") || startsWith("data:image")
        ) return true
        // 相对路径：带扩展名（2.jpg / ../img/3.png?x=1）
        return contains('.') && !endsWith(".")
    }

    /** 拆分单图地址的「按图请求头」后缀：`url,{"headers":{...}}` → (url, headers) */
    private fun splitUrlAndHeaders(raw: String): Pair<String, Map<String, String>> {
        val idx = raw.indexOf(",{")
        if (idx <= 0) return raw.trim() to emptyMap()
        val url = raw.substring(0, idx).trim()
        val json = extractJsonObject(raw.substring(idx + 1)) ?: raw.substring(idx + 1).trim()
        return url to parseHeaderJson(json)
    }

    /**
     * 从一段文本中截出第一个「括号配对」的 JSON 对象。
     *
     * 漫画源的 JS 常把 `,{"headers":{...}}` 后缀拼在 `<img src="...">` 里，
     * 抓出来的串尾部会带 `">` 之类的残留，直接用 Gson 解析会失败——这里按括号配对截断。
     */
    private fun extractJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inStr) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inStr = false
                }
            } else {
                when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    /**
     * 组装图片请求头：源自带 header + 默认 `Referer`（章节页，满足多数站防盗链）+ 规则内声明的头。
     */
    private fun imageHeaders(pageUrl: String, extra: Map<String, String> = emptyMap()): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        h.putAll(headers)
        if (h.keys.none { it.equals("Referer", ignoreCase = true) }) {
            h["Referer"] = runCatching {
                val u = java.net.URI(pageUrl)
                "${u.scheme}://${u.host}${if (u.port > 0) ":${u.port}" else ""}/"
            }.getOrDefault(pageUrl)
        }
        h.putAll(extra)
        return h
    }

    /** 解析 JS 中设置的 headers JSON（兼容 `{"Referer":x}`、`{"headers":{...}}`、`{"headers":"{...}"}` 三种写法） */
    private fun parseHeaderJson(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            var obj = com.google.gson.JsonParser.parseString(json).asJsonObject
            val h = obj.get("headers")
            if (h != null) {
                obj = when {
                    h.isJsonObject -> h.asJsonObject
                    h.isJsonPrimitive && h.asJsonPrimitive.isString ->
                        com.google.gson.JsonParser.parseString(h.asString).asJsonObject
                    else -> obj
                }
            }
            obj.entrySet()
                .filter { it.value.isJsonPrimitive }
                .associate { it.key to it.value.asString }
        }.getOrDefault(emptyMap())
    }

    /** 解析渲染后的图片列表（JSON 数组字符串 / 换行、逗号分隔的 URL），相对地址按 pageUrl 解析 */
    private fun parseImageList(
        rendered: String?,
        pageUrl: String,
        headersOut: MutableMap<String, String> = mutableMapOf(),
    ): List<String> {
        if (rendered.isNullOrBlank()) return emptyList()
        val trimmed = rendered.trim()

        // 按换行/逗号切分（注意：地址可能带 `,{headers}` 后缀，按 ",{" 断开而不是按逗号断）
        fun splitPlain(text: String): List<String> = text.split("\n").flatMap { line ->
            val cut = line.indexOf(",{")
            if (cut > 0) {
                val rest = line.substring(cut)
                // 后缀本身可能还含有逗号（JSON 内部），这里不做二次切分
                listOf(line.substring(0, cut), "__HDR__$rest")
            } else {
                line.split(",")
            }
        }.map { it.trim() }
            .filter { it.isUrlLike() }

        // JSON 数组优先；不是 JSON 数组时走通用切分（此前 getOrElse 分支永远进不去，已修正）
        val raw: List<String> = if (trimmed.startsWith("[")) {
            runCatching { com.google.gson.JsonParser.parseString(trimmed).asJsonArray.map { it.asString } }
                .getOrElse { splitPlain(trimmed) }
        } else {
            splitPlain(trimmed)
        }

        // 收集按图请求头后缀，并返回清洗后的地址
        val urls = mutableListOf<String>()
        raw.forEach { item ->
            if (item.startsWith("__HDR__")) {
                val body = item.removePrefix("__HDR__").removePrefix(",")
                headersOut.putAll(parseHeaderJson(extractJsonObject(body) ?: body))
            } else {
                val (u, hdr) = splitUrlAndHeaders(item)
                if (hdr.isNotEmpty()) headersOut.putAll(hdr)
                urls.add(u)
            }
        }
        return urls.mapNotNull { LegadoRuleEngine.toAbsoluteUrl(pageUrl, it) ?: it }
    }

    /** 提取视频播放地址 */
    private fun extractVideoUrl(content: String, rule: Map<String, String>): ContentResult {
        val contentRule = rule["content"] ?: rule["videoUrl"] ?: ""
        val isJson = content.trimStart().startsWith("{") || content.trimStart().startsWith("[")
        val videoUrl = when {
            contentRule.isBlank() -> null
            isJson -> runCatching {
                val root = com.google.gson.JsonParser.parseString(content)
                renderJsonRule(contentRule, root)
            }.getOrNull()
            else -> LegadoRuleEngine.extractString(content, contentRule, baseUrl)
        }
        val abs = LegadoRuleEngine.toAbsoluteUrl(baseUrl, videoUrl) ?: videoUrl ?: ""
        // 规则可能直接返回整段苹果 CMS 播放列表（`线路$$$第1集$url#第2集$url`），
        // 不能把它当播放地址；先拆出真正 URL，再走通用兜底。
        val looksLikePlaylist = abs.contains('$') || abs.contains('#') ||
            abs.startsWith("{") || abs.startsWith("[")
        // v1.9.8.4：规则取不到时扫 m3u8/mp4 直链（参照 Moon_TV 的多模式兜底）
        val finalUrl = when {
            abs.isBlank() -> fallbackVideoUrl(content)
            looksLikePlaylist -> fallbackVideoUrl(abs).ifBlank { fallbackVideoUrl(content) }
            else -> abs
        }
        // v1.9.8.4：视频以前完全没有付费墙判定，回绝页只剩一句提示时说清楚原因
        return if (finalUrl.isBlank()) restrictIfPaywall(ContentResult.video(""), content)
        else ContentResult.video(finalUrl, headers)
    }

    // ===== 有效性自检 =====
    override suspend fun test(): Boolean {
        // 无搜索规则时无法联网自检，直接视为可用（避免误判）
        if (source.searchUrl.isBlank()) return true
        // 超时保护：个别源网络极慢，避免测试卡死；
        // 捕获 Throwable（含 Rhino/正则可能抛出的 Error），runCatching 只拦 Exception 拦不住 Error。
        return kotlinx.coroutines.withTimeoutOrNull(15_000L) {
            runCatching {
                search("测试", 1).isNotEmpty()
            }.getOrDefault(false)
        } ?: false
    }

    /** 渲染 URL（处理 {{key}}/{{keyword}}/{{page}} 占位；关键词按 charset 编码，其余 {{表达式}} 用 Rhino 求值） */
    private fun renderUrl(template: String, keyword: String, page: Int, charset: String? = null): String {
        val enc = charset?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        val simple = mapOf(
            "key" to java.net.URLEncoder.encode(keyword, enc.name()),
            "keyword" to java.net.URLEncoder.encode(keyword, enc.name()),
            "searchKey" to java.net.URLEncoder.encode(keyword, enc.name()),
            "searchPage" to page.toString(),
            "page" to page.toString(),
        )
        var result = template
        simple.forEach { (k, v) -> result = result.replace("{{$k}}", v) }
        // 其余 {{表达式}}（如 {{(page-1)*50}}）→ Rhino 求值
        if (result.contains("{{")) {
            result = Regex("\\{\\{(.*?)\\}\\}").replace(result) { m ->
                evalUrlExpr(m.groupValues[1], keyword, page).orEmpty()
            }
        }
        return result
    }

    /** 求值 URL 中的 {{表达式}}：注入 key/searchKey/page/searchPage/baseUrl */
    private fun evalUrlExpr(expr: String, keyword: String, page: Int): String? = runCatching {
        val ctx = org.mozilla.javascript.Context.enter()
        try {
            ctx.optimizationLevel = -1
            val scope = ctx.initSafeStandardObjects()
            scope.put("key", scope, keyword)
            scope.put("searchKey", scope, keyword)
            scope.put("page", scope, page)
            scope.put("searchPage", scope, page)
            scope.put("baseUrl", scope, baseUrl)
            val v = ctx.evaluateString(scope, expr, "<url-expr>", 1, null)
            org.mozilla.javascript.Context.toString(v)
        } finally {
            org.mozilla.javascript.Context.exit()
        }
    }.getOrNull()

    /**
     * 执行 @js: 搜索地址脚本，返回 URL 字符串（可含 `,{配置}` 尾巴）。
     * 注入变量：key / searchKey / page / searchPage / baseUrl / bookSourceUrl，
     * 并提供 java 桩（put/get/toast 等常用方法 no-op，避免脚本直接失败）。
     * 取值优先级：脚本返回值 > result 变量。
     */
    private fun evalSearchUrlJs(js: String, keyword: String, page: Int): String? = runCatching {
        val ctx = org.mozilla.javascript.Context.enter()
        try {
            ctx.optimizationLevel = -1
            val scope = ctx.initSafeStandardObjects()
            scope.put("key", scope, keyword)
            scope.put("searchKey", scope, keyword)
            scope.put("page", scope, page)
            scope.put("searchPage", scope, page)
            scope.put("baseUrl", scope, baseUrl)
            scope.put("bookSourceUrl", scope, baseUrl)
            // java 桩：脚本里常见的 java.put / java.toast 等在这里只做记录，不产生副作用
            ctx.evaluateString(
                scope,
                "var java = { put: function(k,v){ this['_p_'+k]=v; }, " +
                    "get: function(k){ return this['_p_'+k] || ''; }, " +
                    "toast: function(){}, ajax: function(){ return ''; }, " +
                    "startBrowserAwait: function(){ return null; }, " +
                    "getElement: function(){ return null; } };",
                "<java-stub>", 1, null,
            )
            // 先渲染脚本里的 {{key}}/{{page}} 占位（legado 语义：先替换再执行）
            val script = renderUrl(js, keyword, page)
            val out = ctx.evaluateString(scope, script, "<search-url>", 1, null)
            val s = org.mozilla.javascript.Context.toString(out)
            if (s.isNotBlank() && s != "undefined" && s != "null") {
                s
            } else {
                val rv = scope.get("result", scope)
                if (rv != null && rv != org.mozilla.javascript.Scriptable.NOT_FOUND) {
                    org.mozilla.javascript.Context.toString(rv)
                } else null
            }
        } finally {
            org.mozilla.javascript.Context.exit()
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * 拆分 `"url,{请求配置JSON}"` 形式的 searchUrl。
     * 返回 (url 模板, 配置对象或 null)。配置含 method / body / charset 等字段。
     */
    private fun splitRequestConfig(raw: String): Pair<String, com.google.gson.JsonObject?> {
        var i = raw.indexOf(',')
        while (i >= 0) {
            val rest = raw.substring(i + 1).trim()
            if (rest.startsWith("{")) {
                val cfg = runCatching {
                    com.google.gson.JsonParser.parseString(rest).asJsonObject
                }.getOrNull()
                if (cfg != null) return raw.substring(0, i).trim() to cfg
            }
            i = raw.indexOf(',', i + 1)
        }
        return raw.trim() to null
    }

    /**
     * 应用 legado 的 `init` 规则（整体变换响应体）。
     *
     * 很多 App 接口型源用它把响应整体解密 / 去掉外层包装，之后再按普通规则取值。
     * 规则求值失败（或结果为空）时返回原内容，保证不影响其他源。
     */
    private fun applyInitRule(content: String, initRule: String?, baseUrl: String): String {
        if (initRule.isNullOrBlank()) return content
        return runCatching {
            LegadoRuleEngine.evalContentRule(content, initRule, baseUrl).first
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: content
    }

    /**
     * 把 init 规则的返回值并入变量表（legado 语义：init 的 JS 返回对象时各键成为变量）。
     *
     * 安稳小说的 `ruleBookInfo.init` 用 `java.get('bid')` 算出带 sign 的目录接口，
     * 返回 `{'turl': 'https://ocean.shuqireader.com/...'}`，`tocUrl` 规则再写裸键
     * `turl` 引用它。非 JSON 对象（普通字符串）时忽略 —— 那种形态的 init 是
     * 「整体变换响应体」，由 [applyInitRule] 消费。
     */
    private fun mergeInitVariables(result: String?, vars: MutableMap<String, String>) {
        val text = result?.trim().orEmpty()
        if (text.isEmpty()) return
        runCatching {
            val obj = com.google.gson.JsonParser.parseString(text)
            if (!obj.isJsonObject) return
            obj.asJsonObject.entrySet().forEach { (k, v) ->
                if (!v.isJsonNull) vars[k] = v.asString
            }
        }
    }

    /**
     * 拆分「地址 + 请求配置」：`url,{"method":"GET","headers":{...}}` → (url, 配置 JSON)。
     *
     * legado 允许在任意地址后追加一段请求配置（搜索结果的 bookUrl、目录地址、章节地址都常见），
     * 配置里的 headers 往往是接口签名（m-request-id / access-token），不带就会拿到空数据。
     */
    internal fun splitUrlOptions(raw: String?): Pair<String, String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "" to ""
        val idx = text.indexOf(",{")
        if (idx <= 0) return text to ""
        val url = text.substring(0, idx).trim()
        val options = extractJsonObject(text.substring(idx + 1)) ?: text.substring(idx + 1).trim()
        return url to options
    }

    /** 解析请求配置 JSON → method / headers / body / charset */
    private data class RequestOptions(
        val method: String = "GET",
        val headers: Map<String, String> = emptyMap(),
        val body: String = "",
        val charset: String? = null,
    )

    private fun parseRequestOptions(json: String?): RequestOptions {
        if (json.isNullOrBlank()) return RequestOptions()
        return runCatching {
            val obj = com.google.gson.JsonParser.parseString(json).asJsonObject
            val method = obj.get("method")?.takeIf { it.isJsonPrimitive }?.asString
                ?.uppercase()?.takeIf { it.isNotBlank() } ?: "GET"
            val headers = obj.get("headers")?.let { h ->
                when {
                    h.isJsonObject -> h.asJsonObject.entrySet()
                        .filter { it.value.isJsonPrimitive }
                        .associate { it.key to it.value.asString }
                    h.isJsonPrimitive && h.asJsonPrimitive.isString ->
                        parseHeaderJson(h.asString)
                    else -> emptyMap()
                }
            } ?: emptyMap()
            val body = obj.get("body")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
            val charset = obj.get("charset")?.takeIf { it.isJsonPrimitive }?.asString
                ?.takeIf { it.isNotBlank() }
            RequestOptions(method, headers, body, charset)
        }.getOrDefault(RequestOptions())
    }

    /** 带请求头抓取（可带 `URL,{...}` 里的请求配置：method / headers / body / charset） */
    private suspend fun fetch(url: String, optionsJson: String? = null): String? {
        val opts = parseRequestOptions(optionsJson)
        val h = LinkedHashMap(headers)
        h.putAll(opts.headers)
        return runCatching {
            if (opts.method == "POST") {
                val contentType = if (opts.body.trimStart().startsWith("{")) {
                    "application/json; charset=utf-8"
                } else {
                    "application/x-www-form-urlencoded"
                }
                HttpClient.post(
                    url,
                    opts.body,
                    h,
                    opts.charset,
                    contentType,
                    timeoutMs = requestTimeoutMs,
                    retry = retryRequests,
                    callTimeoutMs = requestTimeoutMs,
                )
            } else {
                HttpClient.get(
                    url,
                    h,
                    opts.charset,
                    timeoutMs = requestTimeoutMs,
                    retry = retryRequests,
                    callTimeoutMs = requestTimeoutMs,
                )
            }
        }.getOrNull()
    }
}

/**
 * 判定「这一页确实是正文页图」所需的最少页数。
 *
 * 分段乱序站点的正文里只应有带页序号的图；若整页凑不出这么多，宁可按原样全留，
 * 也别因为规则改版把正文图整批误删。
 */
private const val MIN_PAGES = 3

/**
 * 「章节名当书名」的识别正则（v1.8.2.0）。
 *
 * 只认最明确的一类：以「第 N 章 / 回 / 节 / 卷 / 篇 / 集 / 话」开头，序号后跟分隔符
 * 或直接结束。部分源的发现规则错位，把目录页当书籍列表抓，于是首页里冒出
 * 「第四章　救养孤儿」「第十章　离奇玄幻」这种条目 —— 点进去没有目录，纯属噪音。
 *
 * 正常书名极少这样写，宁可漏判也不误杀（不匹配「第一次」「第二天」这类常用词：
 * 序号后必须紧跟章节单位字，再跟分隔符）。
 */
private val CHAPTER_TITLE_RE = Regex(
    "^第[0-9０-９一二三四五六七八九十百千零〇两]{1,8}" +
        "[章回節节卷篇集話话](?:[\\s:：、.．·\\-—]|$)",
)
