package com.novelreader.core.util

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * 漫画 / 视频解析的通用兜底规则（v1.9.8.6）。
 *
 * 规则来源与对齐口径：
 * - legado 漫画方案：`data-original → data-src → data-lazy-src → data-actualsrc → src`，
 *   `srcset` 取最大档，纯文本 URL 列表也可识别；
 * - Venera：`loadEp` 返回 `images`，图片级配置走 `onImageLoad`，字段缺失不抛整章错误；
 * - MoonTV：`vod_play_url` 按 `$$$` 分线路、`#` 分集、`$` 分标题/地址，选集数最多的线路；
 *   兜底从 `vod_content` 里正则找 m3u8。
 *
 * 这里只做纯文本 / JSON / HTML 的提取，不依赖 Android，便于单元测试。
 */
object MediaFallbackRules {

    /** 漫画图片常见 JSON 键（含单复数与 camel/snake 写法） */
    val IMAGE_KEYS = listOf(
        "images", "image", "img", "imgs", "pics", "pic", "pictures", "picture",
        "photos", "photo", "gallery", "album", "pageImages", "page_images",
        "imageList", "image_list", "imgList", "img_list", "imageUrls", "image_urls",
        "imgUrls", "img_urls", "comicImages", "comic_images", "chapterImages",
        "chapter_images", "contentImages", "content_images", "list", "lists",
        "data", "result", "content", "chapters", "urls", "url", "src", "items",
        "rows", "entries", "nodes", "media", "assets", "origin", "original",
        "large", "raw", "download",
    )

    /** 视频常见播放地址 JSON 键 */
    val VIDEO_KEYS = listOf(
        "videoUrl", "video_url", "videoSrc", "video_src", "video", "videos",
        "playUrl", "play_url", "playurl", "playURL", "play", "playbackUrl",
        "playback_url", "streamUrl", "stream_url", "srcUrl", "src_url",
        "m3u8", "m3u8Url", "m3u8_url", "mp4", "mp4Url", "mp4_url",
        "hls", "hlsUrl", "hls_url", "dash", "mpd", "mpdUrl", "mpd_url",
        "vod_play_url", "vod_play_urls", "url", "src", "source", "sources",
        "streams", "stream", "file", "files", "link", "links", "path", "href",
        "download", "origin", "original", "backup",
    )

    /** 播放地址常见的包一层容器键 */
    val VIDEO_CONTAINER_KEYS = listOf(
        "data", "result", "video", "play", "playInfo", "playinfo", "expand",
        "content", "sources", "streams", "list", "urls", "links", "files",
        "episodes", "episode", "chapters", "vod", "detail", "info",
    )

    /** 漫画 img 懒加载属性，按 legado 的优先级排列；`src` 最后（常是占位图） */
    val IMAGE_ATTRS = listOf(
        "data-original", "data-src", "data-lazy-src", "data-actualsrc",
        "data-cfsrc", "data-lazyload", "data-echo", "data-url", "data-image",
        "data-img", "data-original-src",
    )

    private val JUNK = Regex(
        "(icon|logo|placeholder|loading|default|avatar|spacer|blank|transparent|" +
            "noimage|nopic|dummy|sample|pixel|1x1|\\.svg(\\?|$))",
        RegexOption.IGNORE_CASE,
    )
    private val IMAGE_EXT = Regex(
        "\\.(?:jpe?g|png|webp|gif|bmp|avif)(?:[?#].*)?$",
        RegexOption.IGNORE_CASE,
    )
    private val IMAGE_HINT = Regex(
        // 只认图片语义路径；`/comic/`、`/chapter/` 这类更可能是详情页，交给扩展名判断
        "(/|^)(?:img|image|images|pic|pics|photo|photos|cover|upload|media|file)" +
            "(/|\\.|_|-|$)",
        RegexOption.IGNORE_CASE,
    )
    private val VIDEO_EXT = Regex(
        "\\.(?:m3u8?|mp4|mpd|flv|mov|webm)(?:[?#].*)?$",
        RegexOption.IGNORE_CASE,
    )
    private val MEDIA_URL = Regex(
        """(?:https?:)?//[^\s"'<>,\[\]{}#$]+?\.(?:m3u8?|mp4|mpd|flv|mov|webm)(?:\?[^\s"'<>,\[\]{}#]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val RAW_IMAGE_URL = Regex(
        """(?:https?:)?//[^\s"'<>]+?\.(?:jpe?g|png|webp|gif|bmp|avif)(?:\?[^\s"'<>]*)?|""" +
            """/[^\s"'<>]+?\.(?:jpe?g|png|webp|gif|bmp|avif)(?:\?[^\s"'<>]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val JS_URL = Regex(
        """["']?(?:videoUrl|video_url|videoSrc|video_src|playUrl|play_url|playurl|""" +
            """m3u8Url|m3u8_url|mp4Url|mp4_url|streamUrl|stream_url|url|src|source|""" +
            """file|video|m3u8|mp4|hls|dash|mpd)["']?\s*[:=]\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val JSONP = Regex(
        """^[\w$.]+\s*\(\s*([\[{].*[\]}])\s*\)\s*;?\s*$""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val CSS_URL = Regex(
        """url\(\s*["']?([^"')]+)["']?\s*\)""",
        RegexOption.IGNORE_CASE,
    )

    /** 统一反转义：JS 斜杠、Unicode 转义、HTML 实体、换行 */
    fun normalizeText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var value = raw
            .replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("\\u003A", ":", ignoreCase = true)
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("\\u003D", "=", ignoreCase = true)
            .replace("\\u003F", "?", ignoreCase = true)
            .replace("\r", "")
            .replace("\n", "")
        value = runCatching { Parser.unescapeEntities(value, false) }.getOrDefault(value)
        return value.trim()
    }

    fun normalizeUrl(raw: String?): String? {
        val value = normalizeText(raw).trim().trim('"', '\'').trim()
        return value.takeIf { it.isNotBlank() }
    }

    fun isJunk(url: String): Boolean = JUNK.containsMatchIn(url)

    fun isUsableDataImage(url: String): Boolean =
        url.startsWith("data:image/", ignoreCase = true) && url.length >= 128

    fun looksLikeImage(url: String): Boolean {
        if (isUsableDataImage(url)) return true
        if (!isUrlOrPath(url)) return false
        if (IMAGE_EXT.containsMatchIn(url)) return true
        return IMAGE_HINT.containsMatchIn(url)
    }

    fun looksLikeVideo(url: String): Boolean {
        if (!isUrlOrPath(url)) return false
        return VIDEO_EXT.containsMatchIn(url)
    }

    private fun isUrlOrPath(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("//") ||
            url.startsWith("/") ||
            url.startsWith("./")

    /** `srcset` / `data-srcset`：按 `w` / `x` 描述符取最大档，没有描述符时取最后一档 */
    fun bestFromSrcset(raw: String?): String? {
        val value = normalizeUrl(raw) ?: return null
        val parts = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        fun score(part: String): Float {
            val desc = part.substringAfterLast(' ', "").trim().lowercase()
            return when {
                desc.endsWith("w") -> desc.dropLast(1).toFloatOrNull() ?: 0f
                desc.endsWith("x") -> (desc.dropLast(1).toFloatOrNull() ?: 1f) * 1000f
                else -> 0f
            }
        }
        val best = parts.maxByOrNull { score(it) }
        val chosen = if (best == null || score(best) == 0f) parts.last() else best
        return normalizeUrl(chosen.substringBefore(' '))
    }

    /** 单个 `<img>`：懒加载属性优先，`srcset` 次之，`src` 最后 */
    fun imageFromImg(img: Element): String? {
        for (attr in IMAGE_ATTRS) {
            val value = normalizeUrl(img.attr(attr))
            if (!value.isNullOrBlank()) return value
        }
        val srcset = bestFromSrcset(img.attr("data-srcset").ifBlank { img.attr("srcset") })
        if (!srcset.isNullOrBlank()) return srcset
        return normalizeUrl(img.attr("src"))
    }

    fun unwrapJsonPayload(content: String): String {
        val text = content.trim()
        if (text.startsWith("{") || text.startsWith("[")) return text
        return JSONP.find(text)?.groupValues?.get(1)?.trim() ?: text
    }

    /**
     * 漫画图片兜底：JSON 常见键递归 → 双重编码 JSON → HTML（img / source / noscript /
     * CSS background / og:image）→ 纯文本图片地址。
     */
    fun collectComicImages(content: String, baseUrl: String): List<String> {
        val raw = content.trim()
        if (raw.isEmpty()) return emptyList()
        val result = LinkedHashSet<String>()

        fun accept(value: String?, strict: Boolean = false) {
            val normalized = normalizeUrl(value) ?: return
            if (normalized.length < 8) return
            if (normalized.startsWith("data:", ignoreCase = true) && !isUsableDataImage(normalized)) return
            if (isJunk(normalized)) return
            if (strict && !looksLikeImage(normalized)) return
            val absolute = UrlJoin.normalizeUrl(baseUrl, normalized) ?: normalized
            result.add(absolute)
        }

        var walk: ((JsonElement, Int, Boolean) -> Unit)? = null

        fun consumeText(value: String, strict: Boolean) {
            val text = normalizeText(value)
            if (text.isBlank()) return
            if (text.startsWith("{") || text.startsWith("[")) {
                runCatching { JsonParser.parseString(text) }
                    .getOrNull()?.let { walk?.invoke(it, 0, strict) }
                return
            }
            if (text.contains("<img", ignoreCase = true) ||
                text.contains("<picture", ignoreCase = true) ||
                text.contains("<source", ignoreCase = true)
            ) {
                collectImageUrlsFromText(text).forEach { accept(it, strict) }
                return
            }
            accept(text, strict)
        }

        walk = { node, level, strict ->
            if (level <= 6) {
                when {
                    node.isJsonArray -> node.asJsonArray.forEach { walk?.invoke(it, level + 1, strict) }
                    node.isJsonObject -> {
                        val obj = node.asJsonObject
                        for (key in IMAGE_KEYS) {
                            val value = obj.get(key) ?: continue
                            if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                                consumeText(value.asString, strict)
                            } else {
                                walk?.invoke(value, level + 1, strict)
                            }
                        }
                        // 键名完全对不上时再无差别扫一层，只收像图片的地址，避免把标题当图片
                        if (result.isEmpty()) {
                            obj.entrySet().forEach { walk?.invoke(it.value, level + 1, true) }
                        }
                    }
                    node.isJsonPrimitive && node.asJsonPrimitive.isString ->
                        consumeText(node.asString, strict)
                }
            }
        }

        val payload = unwrapJsonPayload(raw)
        if (payload.startsWith("{") || payload.startsWith("[")) {
            runCatching { JsonParser.parseString(payload) }.getOrNull()?.let { walk?.invoke(it, 0, false) }
        }
        if (result.isEmpty()) {
            collectImageUrlsFromText(raw).forEach { accept(it) }
        }
        return result.toList()
    }

    /** 从 HTML / 文本里提取图片地址（不补全 base，交给调用方） */
    fun collectImageUrlsFromText(content: String): List<String> {
        val raw = normalizeText(content)
        if (raw.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        val doc = runCatching { Jsoup.parse(raw) }.getOrNull()

        fun addImg(img: Element) {
            imageFromImg(img)?.let { out.add(it) }
        }
        fun addSrcset(value: String?) {
            bestFromSrcset(value)?.let { out.add(it) }
        }

        if (doc != null) {
            doc.select("script").remove()
            doc.select("img").forEach { addImg(it) }
            doc.select("source").forEach { source ->
                addSrcset(source.attr("data-srcset").ifBlank { source.attr("srcset") })
                normalizeUrl(source.attr("data-src").ifBlank { source.attr("src") })?.let { out.add(it) }
            }
            doc.select("meta").forEach { meta ->
                val key = meta.attr("property").ifBlank { meta.attr("name") }.lowercase()
                if (key == "og:image" || key == "og:image:url" || key == "twitter:image") {
                    normalizeUrl(meta.attr("content"))?.let { out.add(it) }
                }
            }
            doc.select("[style*=background], [style*=BACKGROUND]").forEach { element ->
                CSS_URL.findAll(element.attr("style")).forEach { match ->
                    normalizeUrl(match.groupValues[1])?.let { out.add(it) }
                }
            }
            doc.select("style").forEach { style ->
                CSS_URL.findAll(style.data()).forEach { match ->
                    normalizeUrl(match.groupValues[1])?.let { out.add(it) }
                }
            }
            // <noscript> 里的 <img> 在 Jsoup 里是文本，重新解析一次
            doc.select("noscript").forEach { noscript ->
                val inner = noscript.html()
                if (inner.isNotBlank()) {
                    runCatching { Jsoup.parse(inner) }.getOrNull()
                        ?.select("img")?.forEach { addImg(it) }
                }
            }
        }

        // 结构化扫图已经拿到结果时不再做全页正则：否则 srcset 的多档地址会一起进来，
        // 去重也去不掉（每档 URL 都不同），排序反而乱。
        if (out.isEmpty()) {
            RAW_IMAGE_URL.findAll(raw).forEach { out.add(it.value) }
        }
        return out.filter { it.isNotBlank() }
    }

    /**
     * 视频播放地址兜底：JSON 常见键 → 双重编码 / JSONP → 苹果 CMS 播放列表 →
     * HTML video/source/meta → JS 变量 / JSON 字段 → m3u8/mp4/mpd 正则。
     */
    fun collectVideoUrl(content: String, baseUrl: String): String {
        val raw = content.trim()
        if (raw.isEmpty()) return ""
        val candidates = LinkedHashSet<String>()

        fun accept(value: String?) {
            val normalized = normalizeUrl(value) ?: return
            val url = normalized.trimStart('$')
            if (url.isBlank() || url.startsWith("data:", ignoreCase = true)) return
            candidates.add(url)
        }

        var walk: ((JsonElement, Int) -> Unit)? = null

        fun consumeText(value: String) {
            val text = normalizeText(value)
            if (text.isBlank()) return
            if (text.startsWith("{") || text.startsWith("[")) {
                runCatching { JsonParser.parseString(text) }
                    .getOrNull()?.let { walk?.invoke(it, 0) }
                return
            }
            if (text.contains("$$$") || (text.contains('$') && text.contains('#'))) {
                firstPlayableFromPlaylist(text)?.let { accept(it) }
                return
            }
            if (text.contains("<video", ignoreCase = true) ||
                text.contains("<source", ignoreCase = true) ||
                text.contains("<meta", ignoreCase = true) ||
                text.contains("<script", ignoreCase = true)
            ) {
                collectVideoUrlsFromText(text).forEach { accept(it) }
                return
            }
            accept(text)
        }

        walk = { node, level ->
            if (level <= 6) {
                when {
                    node.isJsonArray -> node.asJsonArray.forEach { walk?.invoke(it, level + 1) }
                    node.isJsonObject -> {
                        val obj = node.asJsonObject
                        for (key in VIDEO_KEYS) {
                            val value = obj.get(key) ?: continue
                            if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                                val text = value.asString
                                if (key == "vod_play_url" || (text.contains('$') && text.contains('#'))) {
                                    firstPlayableFromPlaylist(text)?.let { accept(it) }
                                } else {
                                    consumeText(text)
                                }
                            } else {
                                walk?.invoke(value, level + 1)
                            }
                        }
                        for (key in VIDEO_CONTAINER_KEYS) {
                            obj.get(key)?.let { walk?.invoke(it, level + 1) }
                        }
                    }
                    node.isJsonPrimitive && node.asJsonPrimitive.isString ->
                        consumeText(node.asString)
                }
            }
        }

        val payload = unwrapJsonPayload(raw)
        if (payload.startsWith("{") || payload.startsWith("[")) {
            runCatching { JsonParser.parseString(payload) }.getOrNull()?.let { walk?.invoke(it, 0) }
        }
        collectVideoUrlsFromText(raw).forEach { accept(it) }

        val resolved = candidates.map { UrlJoin.normalizeUrl(baseUrl, it) ?: it }
        return resolved.firstOrNull { looksLikeVideo(it) }
            ?: resolved.firstOrNull { it.startsWith("http", ignoreCase = true) || it.startsWith("//") }
            ?: ""
    }

    /** 从 HTML / 文本里提取视频地址（不补全 base） */
    fun collectVideoUrlsFromText(content: String): List<String> {
        val raw = normalizeText(content)
        if (raw.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        val doc = runCatching { Jsoup.parse(raw) }.getOrNull()
        if (doc != null) {
            doc.select("video, source").forEach { element ->
                normalizeUrl(element.attr("data-src").ifBlank { element.attr("src") })?.let { out.add(it) }
                bestFromSrcset(element.attr("data-srcset").ifBlank { element.attr("srcset") })?.let { out.add(it) }
            }
            doc.select("meta").forEach { meta ->
                val key = meta.attr("property").ifBlank { meta.attr("name") }.lowercase()
                if (key == "og:video" || key == "og:video:url" ||
                    key == "og:video:secure_url" || key == "twitter:player:stream"
                ) {
                    normalizeUrl(meta.attr("content"))?.let { out.add(it) }
                }
            }
        }
        JS_URL.findAll(raw).forEach { out.add(it.groupValues[1]) }
        MEDIA_URL.findAll(raw).forEach { out.add(it.value) }
        return out.filter { it.isNotBlank() }
    }

    /**
     * 苹果 CMS 播放列表：`线路$$$集#标题$地址`。
     * 优先选「可播放地址最多」的线路；该线路第一集不是 m3u8/mp4 时，退而取同线路第一个
     * http 地址（有些源用不带扩展名的播放接口）。
     */
    fun firstPlayableFromPlaylist(raw: String): String? {
        // 有些接口会把分隔符 URL 编码：%24%24%24 / %23 / %24
        val text = normalizeText(raw)
            .replace("%24%24%24", "\$\$\$", ignoreCase = true)
            .replace("%23", "#", ignoreCase = true)
            .replace("%24", "$", ignoreCase = true)
        if (text.isBlank()) return null
        val lines = text.split("\$\$\$")
        fun entries(line: String): List<String> =
            line.split('#')
                // 有的源在第一条节目前还带线路名：`线路二$第1集$url`；
                // 取最后一个 `$` 之后的段才是地址。
                .map { it.substringAfterLast('$').trim() }
                .filter { it.isNotBlank() }

        fun score(line: String): Int {
            val eps = entries(line)
            return eps.count { looksLikeVideo(it) } * 10 +
                eps.count { it.startsWith("http", ignoreCase = true) || it.startsWith("//") }
        }

        val best = lines.maxByOrNull { score(it) } ?: return null
        val eps = entries(best)
        return eps.firstOrNull { looksLikeVideo(it) }
            ?: eps.firstOrNull { it.startsWith("http", ignoreCase = true) || it.startsWith("//") }
    }
}
