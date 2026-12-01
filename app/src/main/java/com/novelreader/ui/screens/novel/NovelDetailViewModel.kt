package com.novelreader.ui.screens.novel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novelreader.core.download.DownloadManager
import com.novelreader.core.download.DownloadState
import com.novelreader.domain.model.ChapterItem
import com.novelreader.domain.model.ContentResult
import com.novelreader.domain.model.MediaItem
import com.novelreader.domain.model.SourceType
import com.novelreader.domain.repository.BookRepository
import com.novelreader.domain.repository.ContentRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 相关推荐最多展示几本（C13）：横滑一排，太多既滑不完也拖慢搜索 */
private const val RELATED_LIMIT = 12

/**
 * 小说详情 ViewModel。
 *
 * 管理详情信息、章节列表、收藏状态、下载。
 */
class NovelDetailViewModel(
    private val contentRepository: ContentRepository,
    private val bookRepository: BookRepository,
    private val downloadManager: DownloadManager? = null,
    private val progressRepository: com.novelreader.domain.repository.ProgressRepository? = null,
    private val chapterCacheRepository: com.novelreader.domain.repository.ChapterCacheRepository? = null,
    /** 书籍备注仓库（C7）；为 null 时详情页不展示备注入口（例如测试/预览环境） */
    private val bookNoteRepository: com.novelreader.data.repository.BookNoteRepository? = null,
    /** 本地书库（v1.9.8.2）：详情页「目录规则」按钮切换分章规则 */
    private val localBookStore: com.novelreader.core.local.LocalBookStore? = null,
) : ViewModel() {

    /** 详情信息 */
    private val _detail = MutableStateFlow<MediaItem?>(null)
    val detail: StateFlow<MediaItem?> = _detail.asStateFlow()

    /** 章节列表 */
    private val _chapters = MutableStateFlow<List<ChapterItem>>(emptyList())
    val chapters: StateFlow<List<ChapterItem>> = _chapters.asStateFlow()

    /** 加载状态 */
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** 是否已收藏 */
    private val _collected = MutableStateFlow(false)
    val collected: StateFlow<Boolean> = _collected.asStateFlow()

    /** 是否有阅读进度（决定按钮文案：开始阅读 / 继续阅读） */
    private val _hasProgress = MutableStateFlow(false)
    val hasProgress: StateFlow<Boolean> = _hasProgress.asStateFlow()

    /**
     * 相关推荐（C13）：同标签 / 同作者的其他作品。
     *
     * 异步加载、失败静默——推荐是锦上添花，网络失败不该在详情页弹错或卡住页面；
     * 列表为空时 UI 整块隐藏，用户甚至感知不到这次请求。
     */
    private val _related = MutableStateFlow<List<MediaItem>>(emptyList())
    val related: StateFlow<List<MediaItem>> = _related.asStateFlow()
    private var relatedJob: kotlinx.coroutines.Job? = null

    /** 轻量提示（原地换源后展示） */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun dismissNotice() {
        _notice.value = null
    }

    // ===== 书籍备注（C7） =====

    /**
     * 当前书的备注正文（无备注 = 空串）。
     *
     * 由 com.novelreader.data.repository.BookNoteRepository.observe 实时驱动：保存 / 清空后无需手动刷新页面。
     */
    private val _note = MutableStateFlow("")
    val note: StateFlow<String> = _note.asStateFlow()

    /** 当前书对应的备注主键（见 [novelNoteKeyOf]），切换书目时会重建订阅 */
    private var noteBookId: Long? = null

    /** 备注订阅任务（换书 / 换源时取消，避免串台） */
    private var noteJob: kotlinx.coroutines.Job? = null

    /**
     * 绑定当前书的备注订阅。
     *
     * 只在「同一本书」时复用已有订阅：换源后 itemId 会变，必须重新 observe，
     * 否则页面会一直显示上一本书的备注。
     */
    private fun bindNote(item: MediaItem) {
        val repo = bookNoteRepository ?: return
        val key = novelNoteKeyOf(item)
        if (noteBookId == key && noteJob?.isActive == true) return
        noteBookId = key
        noteJob?.cancel()
        // 先清空，避免新书加载期间短暂显示上一本书的备注
        _note.value = ""
        noteJob = viewModelScope.launch {
            repo.observe(key).collect { current -> _note.value = current?.note.orEmpty() }
        }
    }

    /**
     * 保存备注。
     *
     * 空白内容视为「删除备注」——仓库层 com.novelreader.data.repository.BookNoteRepository.save
     * 对空白直接删行，这里只做 trim，不额外判断，保证与仓库语义一致。
     */
    fun saveNote(text: String) {
        val repo = bookNoteRepository ?: return
        val key = noteBookId ?: return
        val body = text.trim()
        viewModelScope.launch {
            runCatching { repo.save(key, body) }
                .onSuccess { _notice.value = if (body.isEmpty()) "备注已清空" else "备注已保存" }
                .onFailure { _notice.value = "备注保存失败：${it.message ?: "未知错误"}" }
        }
    }

    /** 下载状态 */
    private val _download = MutableStateFlow<DownloadState?>(null)
    val download: StateFlow<DownloadState?> = _download.asStateFlow()

    // ===== 换源（详情页） =====
    /** 换源面板是否打开 */
    private val _changeSourceOpen = MutableStateFlow(false)
    val changeSourceOpen: StateFlow<Boolean> = _changeSourceOpen.asStateFlow()

    /** 同名同作者的候选源（排除当前源） */
    private val _changeSourceCandidates = MutableStateFlow<List<MediaItem>>(emptyList())
    val changeSourceCandidates: StateFlow<List<MediaItem>> = _changeSourceCandidates.asStateFlow()

    /** 换源搜索中 */
    private val _changeSourceLoading = MutableStateFlow(false)
    val changeSourceLoading: StateFlow<Boolean> = _changeSourceLoading.asStateFlow()

    /** 换源错误信息 */
    private val _changeSourceError = MutableStateFlow<String?>(null)
    val changeSourceError: StateFlow<String?> = _changeSourceError.asStateFlow()

    /** 换源搜索进度：已搜源数 / 总源数 */
    private val _changeSourceProgress = MutableStateFlow<String?>(null)
    val changeSourceProgress: StateFlow<String?> = _changeSourceProgress.asStateFlow()

    fun load(item: MediaItem) = loadInternal(item, allowAutoFallback = true)

    private fun loadInternal(item: MediaItem, allowAutoFallback: Boolean) {
        _detail.value = item
        // 备注与详情/目录并行：备注是本地库，读失败不影响页面
        bindNote(item)
        viewModelScope.launch {
            _loading.value = true
            // 详情与章节的收藏/进度状态并行取，但**目录必须在详情之后**：
            // 详情规则可能写入 legado 变量（`@put:{cid:$.comic_id}` 等），
            // 目录地址里的 `@get:{cid}` 依赖它；并行会导致目录拿到空 ID → 目录空白。
            try {
                val metaDeferred = launch { loadCollected(item) }
                val progressDeferred = launch { loadProgressFlag(item) }
                val detailed = loadDetail(item)
                loadChapters(detailed)
                // v1.9.4.0：聚合源包里大量老变体源「搜得到书、目录却是 0 章」，
                // 用户点开只看到一句「该源未返回任何章节」，还得手点换源再等一轮全量搜索。
                // 这里在目录为空时自动找一本同名且能取到目录的书，直接就地换过去。
                if (allowAutoFallback && _chapters.value.isEmpty()) {
                    // 目录已经回来了（就是 0 章），先解除「目录加载中…」（v1.9.8.3）：
                    // 自动找可读源还要几秒，不能让按钮一直转圈，看起来像卡死。
                    _loading.value = false
                    _notice.value = "当前源没有章节，正在自动查找可读源…"
                    val fallback = findReadableSource(detailed)
                    if (fallback != null) {
                        _notice.value = "已自动切换到可读源「${fallback.sourceName.ifBlank { fallback.title }}」"
                        // 在当前协程里就地续上，不递归 launch（否则外层 finally 会提前关掉 loading）
                        _detail.value = fallback
                        val detailed2 = loadDetail(fallback)
                        loadChapters(detailed2)
                    } else {
                        _notice.value = null
                    }
                }
                metaDeferred.join()
                progressDeferred.join()
            } finally {
                // 任何一步抛异常都不能让页面永远停在加载态：
                // 那表现就是「整页空白 + 一个转圈」，用户只能退出重进。
                _loading.value = false
            }
        }
    }

    /**
     * 找一本同名、且能取到目录的书（v1.9.4.0）。
     *
     * 复用「换源」的同名 + 作者判定，但只试前几个候选、每个有独立超时，
     * 整体 25 秒封顶；找不到就原样返回 null，页面照旧显示 0 章提示，不会更差。
     */
    private suspend fun findReadableSource(current: MediaItem): MediaItem? {
        val title = current.title.trim()
        if (title.isBlank()) return null
        val results = mutableListOf<MediaItem>()
        runCatching {
            // 兜底搜索限时 12 秒（v1.9.8.3）：这只是「0 章时顺手找一本」，
            // 不能把详情页的加载态拖到二三十秒。
            withTimeoutOrNull(12_000L) {
                contentRepository.searchWithProgress(
                    type = SourceType.NOVEL,
                    keyword = title,
                    page = 1,
                    concurrency = 8,
                    fuzzyEnabled = true,
                ).collect { state ->
                    results.clear()
                    results.addAll(state.results)
                }
            }
        }
        val candidates = filterCandidates(results, current, title).take(6)
        for (cand in candidates) {
            val chapters = runCatching {
                withTimeoutOrNull(6_000L) { contentRepository.chapterList(cand) }
            }.getOrNull()
            if (!chapters.isNullOrEmpty()) return cand
        }
        return null
    }

    /** 是否有阅读进度（按钮文案用） */
    private suspend fun loadProgressFlag(item: MediaItem) {
        val repo = progressRepository ?: return
        _hasProgress.value = runCatching {
            repo.getProgress(item.sourceId, item.id)
        }.getOrNull()?.let { it.chapterUrl.isNotBlank() } == true
    }

    /**
     * 原地换源：不新开页面、不叠加返回栈，直接在当前详情页载入目标源的同名书。
     *
     * 旧实现是 navigate 到目标源的详情页（`Routes.novelDetail(candidate)`），
     * 用户连点几次换源后返回栈里堆一串详情页，返回要按很多次才能退出。
     */
    fun switchTo(target: MediaItem) {
        _changeSourceOpen.value = false
        _notice.value = "已切换到「${target.sourceName.ifBlank { target.title }}」"
        load(target)
    }

    // ===== 本地书目录规则（v1.9.8.2）=====

    /** 是否本地书：只有本地书能切换分章规则 */
    fun isLocalBook(item: MediaItem): Boolean =
        item.sourceId.startsWith(com.novelreader.core.local.LocalBookStore.SOURCE_PREFIX)

    /** 当前书使用的分章规则（导入时选中、或上次「目录规则」切换后写回的） */
    fun localSplitRule(item: MediaItem): Pair<String, String> {
        val store = localBookStore ?: return com.novelreader.core.local.ChapterSplitRules.AUTO to ""
        val meta = store.getBook(
            item.sourceId.removePrefix(com.novelreader.core.local.LocalBookStore.SOURCE_PREFIX),
        ) ?: return com.novelreader.core.local.ChapterSplitRules.AUTO to ""
        return meta.splitRuleId to meta.splitPattern
    }

    /**
     * 切换本地书分章规则：重切目录 → 清旧缓存 → 原地刷新详情页目录。
     */
    fun resplitLocal(item: MediaItem, ruleId: String, pattern: String) {
        val store = localBookStore ?: return
        viewModelScope.launch {
            val bookId = item.sourceId.removePrefix(com.novelreader.core.local.LocalBookStore.SOURCE_PREFIX)
            runCatching { store.resplit(bookId, ruleId, pattern) }
                .onSuccess { meta ->
                    if (meta == null) {
                        _notice.value = "找不到本地书文件"
                        return@onSuccess
                    }
                    // 章节区间变了：旧章节缓存与导航层目录缓存都作废
                    runCatching { chapterCacheRepository?.removeBooks(listOf(item)) }
                    com.novelreader.ui.navigation.NavCache.clearChapters(item)
                    load(item)
                    val ruleName = com.novelreader.core.local.ChapterSplitRules.resolve(ruleId, pattern).name
                    _notice.value = "已按「$ruleName」重新分章：${meta.chapterCount} 章"
                }
                .onFailure { e ->
                    _notice.value = "重新分章失败：${e.message ?: "未知错误"}"
                }
        }
    }

    /** 取详情，返回带上详情阶段变量的条目（目录规则要用） */
    private suspend fun loadDetail(item: MediaItem): MediaItem =
        runCatching { contentRepository.detail(item) }
            .onSuccess { _detail.value = it }
            .getOrDefault(item)

    private suspend fun loadChapters(item: MediaItem) {
        runCatching { contentRepository.chapterList(item) }
            .onSuccess { _chapters.value = it }
    }

    /**
     * 加载相关推荐（C13）。
     *
     * 关键词优先级：来源声明的题材标签（如「玄幻」）> 作者名。
     * 用标签而不是书名——书名搜出来只会是不同源的同一本书（换源候选），
     * 标签/作者才代表「同类作品」。复用现有跨源搜索 [ContentRepository.search]，
     * 12 秒超时兜底（源多且慢时不能让评论区一直空着），失败静默置空。
     */
    fun loadRelated(item: MediaItem, tags: List<String>) {
        relatedJob?.cancel()
        _related.value = emptyList()
        val keyword = tags.firstOrNull { it.isNotBlank() && it.length >= 2 }
            ?: item.author?.takeIf { it.isNotBlank() }
            ?: return
        relatedJob = viewModelScope.launch {
            val found = runCatching {
                withTimeoutOrNull(12_000L) {
                    contentRepository.search(SourceType.NOVEL, keyword, 1)
                }
            }.getOrNull().orEmpty()
            val seen = HashSet<String>()
            _related.value = found.filter { cand ->
                // 排除自己（同源同 id 或详情地址一致），并按 sourceId:id 去重
                val self = cand.sourceId == item.sourceId &&
                    (cand.id == item.id || (cand.id.isBlank() && cand.detailUrl == item.detailUrl))
                !self && seen.add("${cand.sourceId}:${cand.id}")
            }.take(RELATED_LIMIT)
        }
    }

    private suspend fun loadCollected(item: MediaItem) {
        // 收藏状态读失败不该影响详情页本身，更不该把 loading 卡死
        _collected.value = runCatching { bookRepository.isCollected(item) }.getOrDefault(false)
    }

    /** 切换收藏 */
    fun toggleCollect() {
        val item = _detail.value ?: return
        viewModelScope.launch {
            if (_collected.value) {
                bookRepository.removeFromBookshelf(item)
                _collected.value = false
            } else {
                bookRepository.addToBookshelf(item)
                _collected.value = true
            }
        }
    }

    /**
     * 下载整本小说（拼接所有章节正文为单个 txt）。
     *
     * 断点续传（v1.4.3.0）：逐章处理时优先读章节缓存——已缓存的章节直接取本地，
     * 未缓存的拉取后顺手写入缓存。这样中途取消 / 失败后，已完成的章节仍在缓存里，
     * 下次重新下载会自动跳过、从断点继续，不会从头重拉整本。
     *
     * 进度按「已完成章节数 / 总章节数」实时更新；已缓存章节也计入进度（视为已完成）。
     */
    private var downloadJob: kotlinx.coroutines.Job? = null

    fun downloadBook() {
        val item = _detail.value ?: return
        val manager = downloadManager ?: return
        val chapters = _chapters.value
        val cache = chapterCacheRepository
        if (chapters.isEmpty()) {
            _download.value = DownloadState(isDownloading = false, success = false, message = "目录为空，无法下载")
            return
        }
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _download.value = DownloadState(isDownloading = true, progress = 0f)
            // 先统计已缓存章节数（断点续传的起点）
            val alreadyCached = if (cache != null) {
                runCatching { cache.cachedIndices(item.sourceId, item.id) }.getOrDefault(emptySet())
            } else emptySet()
            runCatching {
                val sb = StringBuilder()
                var done = 0
                for (chapter in chapters) {
                    // 响应取消：下载被取消时立即停止，已完成的章节已写入缓存可续传
                    if (!isActive) {
                        throw kotlinx.coroutines.CancellationException("下载取消")
                    }
                    // 已缓存 → 直接读缓存；未缓存 → 网络拉取并写缓存
                    val text = if (chapter.index in alreadyCached && cache != null) {
                        runCatching { cache.getCached(item.sourceId, item.id, chapter.index) }.getOrNull()
                    } else {
                        val fetched = contentRepository.content(chapter).novelText
                        if (!fetched.isNullOrBlank() && cache != null) {
                            runCatching {
                                cache.saveCache(item, chapter.index, chapter.title, chapter.url, fetched)
                            }
                        }
                        fetched
                    }
                    if (!text.isNullOrBlank()) {
                        sb.append(chapter.title).append("\n\n").append(text).append("\n\n")
                    }
                    done++
                    _download.value = DownloadState(
                        isDownloading = true,
                        progress = done.toFloat() / chapters.size,
                    )
                }
                sb.toString()
            }.onSuccess { text ->
                manager.download(item, ContentResult.novel(text)).collect { _download.value = it }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) {
                    _download.value = DownloadState(
                        isDownloading = false,
                        success = false,
                        message = "下载已取消（已缓存章节保留，可重新下载续传）",
                    )
                } else {
                    _download.value = DownloadState(isDownloading = false, success = false, message = "下载失败：${e.message}")
                }
            }
        }
    }

    /** 取消下载（已完成的章节已写入缓存，下次下载可续传） */
    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _download.value = DownloadState(isDownloading = false, success = false, message = "下载已取消（已缓存章节保留，可重新下载续传）")
    }

    // ===== 批量离线缓存（v1.2.3.0） =====

    /** 批量缓存进度（running=false 且 message 非空时表示结束） */
    data class CacheProgress(
        val done: Int,
        val total: Int,
        val newCached: Int,
        val running: Boolean,
        val message: String? = null,
    )

    private val _cacheProgress = MutableStateFlow<CacheProgress?>(null)
    val cacheProgress: StateFlow<CacheProgress?> = _cacheProgress.asStateFlow()

    private var cacheJob: kotlinx.coroutines.Job? = null

    /**
     * 批量缓存章节：从列表位置 fromIndex（0 起，含）开始缓存 count 章；count < 0 表示缓存到末尾。
     * 4 路并发，已缓存的章节自动跳过；正文写入章节缓存后可离线阅读。
     */
    fun cacheChapters(fromIndex: Int, count: Int) {
        val item = _detail.value ?: return
        val repo = chapterCacheRepository ?: return
        val chapters = _chapters.value
        if (chapters.isEmpty()) {
            _cacheProgress.value = CacheProgress(0, 0, 0, false, message = "目录为空，无法缓存")
            return
        }
        val start = fromIndex.coerceIn(0, chapters.size - 1)
        val end = if (count < 0) chapters.size else (start + count).coerceAtMost(chapters.size)
        val targets = chapters.subList(start, end)
        cacheJob?.cancel()
        cacheJob = viewModelScope.launch {
            val alreadyCached = runCatching { repo.cachedIndices(item.sourceId, item.id) }
                .getOrDefault(emptySet())
            val toFetch = targets.filter { it.index !in alreadyCached }
            _cacheProgress.value = CacheProgress(0, toFetch.size, 0, true)
            val semaphore = kotlinx.coroutines.sync.Semaphore(4)
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            val fetched = java.util.concurrent.atomic.AtomicInteger(0)
            kotlinx.coroutines.coroutineScope {
                toFetch.forEach { ch ->
                    launch {
                        semaphore.withPermit {
                            val result = runCatching { contentRepository.content(ch) }.getOrNull()
                            val text = result?.novelText
                            if (!text.isNullOrBlank()) {
                                runCatching { repo.saveCache(item, ch.index, ch.title, ch.url, text) }
                                fetched.incrementAndGet()
                            }
                        }
                        val d = done.incrementAndGet()
                        _cacheProgress.value = CacheProgress(d, toFetch.size, fetched.get(), true)
                    }
                }
            }
            _cacheProgress.value = CacheProgress(
                done = toFetch.size,
                total = toFetch.size,
                newCached = fetched.get(),
                running = false,
                message = "缓存完成：本次处理 ${targets.size} 章，新缓存 ${fetched.get()} 章" +
                    if (toFetch.size < targets.size) "（已缓存 ${targets.size - toFetch.size} 章跳过）" else "",
            )
        }
    }

    /** 缓存全书 */
    fun cacheAll() = cacheChapters(0, -1)

    /** 缓存前 50 章 */
    fun cacheFirst50() = cacheChapters(0, 50)

    /** 从当前阅读进度的下一章起缓存 50 章（无进度则从头开始） */
    fun cacheNext50() {
        val item = _detail.value ?: return
        val repo = progressRepository ?: run { cacheChapters(0, 50); return }
        viewModelScope.launch {
            val idx = runCatching { repo.getProgress(item.sourceId, item.id) }
                .getOrNull()?.chapterIndex ?: -1
            cacheChapters((idx + 1).coerceAtLeast(0), 50)
        }
    }

    /** 取消批量缓存 */
    fun cancelCache() {
        cacheJob?.cancel()
        cacheJob = null
        _cacheProgress.value = _cacheProgress.value?.copy(running = false, message = "已取消缓存")
    }

    /** 清除缓存进度（关闭完成弹窗） */
    fun clearCacheProgress() {
        _cacheProgress.value = null
    }

    // ===== 换源（详情页） =====

    /** 打开换源面板并搜索同名书 */
    fun openChangeSource() {
        _changeSourceOpen.value = true
        searchSameTitle()
    }

    /** 关闭换源面板 */
    fun closeChangeSource() {
        _changeSourceOpen.value = false
    }

    /**
     * 搜索同名书：按「书名 + 作者」匹配（与阅读页换源同一套判定），排除当前源。
     *
     * 用并发带进度的 [ContentRepository.searchWithProgress]（8 路并发 + 模糊匹配），
     * 旧实现是串行 [ContentRepository.search]——22 个源逐个抓，死源要等满超时，
     * 总耗时可达数分钟，面板看起来像「永远没有结果」。
     *
     * 候选**增量刷新**：每完成一个源就刷新一次候选，不等全部搜完；
     * 底层按源数动态给整体超时，外层只留 6 分钟兜底——旧写死 60 秒会让源多时搜不全。
     */
    private fun searchSameTitle() {
        val current = _detail.value ?: return
        val title = current.title.trim()
        if (title.isBlank()) return
        viewModelScope.launch {
            _changeSourceLoading.value = true
            _changeSourceError.value = null
            _changeSourceProgress.value = null
            runCatching {
                // 底层整体超时已按源数动态放大，这里只留一个更宽的兜底（v1.9.8.2）
                kotlinx.coroutines.withTimeoutOrNull(360_000) {
                    contentRepository.searchWithProgress(
                        type = SourceType.NOVEL,
                        keyword = title,
                        page = 1,
                        concurrency = 8,
                        fuzzyEnabled = true,
                    ).collect { state ->
                        _changeSourceProgress.value =
                            if (state.isSearching) "正在搜索书源 ${state.searchedCount}/${state.totalCount}"
                            else null
                        _changeSourceCandidates.value = filterCandidates(state.results, current, title)
                    }
                }
            }.onFailure { e ->
                _changeSourceError.value = e.message ?: "换源搜索失败"
                _changeSourceCandidates.value = emptyList()
            }
            _changeSourceLoading.value = false
        }
    }

    /** 换源候选过滤：书名归一化互相包含 + 作者归一化一致（与阅读页同一套判定） */
    private fun filterCandidates(
        results: List<com.novelreader.domain.model.MediaItem>,
        current: com.novelreader.domain.model.MediaItem,
        title: String,
    ): List<com.novelreader.domain.model.MediaItem> {
        val curTitleNorm = com.novelreader.source.search.FuzzyMatch.normalize(title)
        val curAuthor = current.author?.trim()?.let {
            com.novelreader.source.search.FuzzyMatch.normalizeAuthor(it)
        }
        return results.filter { cand ->
            // 排除当前这本书（id 或详情 URL 一致都算同一本）
            if (cand.sourceId == current.sourceId &&
                (cand.id == current.id || (cand.id.isBlank() && cand.detailUrl == current.detailUrl))
            ) return@filter false
            val t = com.novelreader.source.search.FuzzyMatch.normalize(cand.title)
            // 同源 + 同名（归一化后）视为当前书换了个 id，同样排除
            if (cand.sourceId == current.sourceId && t == curTitleNorm) return@filter false
            val titleMatch = t == curTitleNorm || t.contains(curTitleNorm) || curTitleNorm.contains(t)
            if (!titleMatch) return@filter false
            // 作者一致（归一化去站点前缀；任一为空视为通过）
            val candAuthor = cand.author?.trim()?.let {
                com.novelreader.source.search.FuzzyMatch.normalizeAuthor(it)
            }
            if (curAuthor.isNullOrBlank() || candAuthor.isNullOrBlank()) true
            else candAuthor == curAuthor
        }
    }
}

/**
 * 条目 → 备注主键（`book_notes.bookId`）。
 *
 * **为什么不用 `books.bookId`**：备注表主键是 Long、注释里写的是「与 books.bookId 对应」，
 * 但详情页的条目大多**还没进书架**（`books` 表里没有行、也就没有自增 bookId），
 * 而 [BookRepository] 目前也没有「按 sourceId + itemId 查书架行」的方法。
 * 为了不改数据层，这里用「源 + 源内条目 ID」做稳定散列当作主键：
 *
 * - 稳定：FNV-1a 是纯函数，同一本书在任何版本、任何进程里都算出同一个值，重启不丢备注；
 * - 唯一性：64 位散列，撞车概率约 1/2^64（可接受）；
 * - 通过 `or Long.MIN_VALUE` 把最高位置 1，使结果恒为**负数**，
 *   从而不可能与 `books` 表自增主键（恒为正数、从 1 开始）相等，
 *   避免书架侧按真实 bookId 清理备注时误删到这里的行。
 *
 * 已知代价：备注不随「从书架删除书籍」一起清理（`ShelfPurger` 按真实 bookId 删），
 * 会留下孤儿行。日后若在 [BookRepository] 里补上「按 sourceId + itemId 查 bookId」，
 * 建议改为直接复用该书架的 bookId，并做一次备注表迁移。
 *
 * 阅读页若也要展示备注，请复用本函数，保证两端读到同一行。
 */
internal fun novelNoteKeyOf(item: MediaItem): Long {
    // itemId 在少数源里为空（只有详情地址），退化为按详情地址 + 源名定位
    val identity = buildString {
        append(item.sourceId)
        append('\u0000')
        append(item.id.ifBlank { item.detailUrl })
    }
    // FNV-1a 64 位
    var hash = -0x340d631b7bdddcdbL // 14695981039346656037 (0xcbf29ce484222325)
    for (byte in identity.toByteArray(Charsets.UTF_8)) {
        hash = hash xor (byte.toLong() and 0xFF)
        hash *= 0x100000001b3L
    }
    return hash or Long.MIN_VALUE
}

