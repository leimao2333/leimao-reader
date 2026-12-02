package com.novelreader.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novelreader.core.preferences.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 设置中心 ViewModel。
 *
 * 集中管理全局设置：日夜间模式、小说字体/背景、漫画翻页方式等。
 */
class SettingsViewModel(
    private val preferencesManager: PreferencesManager,
    private val backupManager: com.novelreader.core.backup.BackupManager? = null,
    private val appContext: android.content.Context? = null,
    /** 本地标签索引（v1.8.1.6）：设置页直达「标签导入」，不必先找到标签搜索页的索引弹窗 */
    private val tagIndexRepository: com.novelreader.data.repository.TagIndexRepository? = null,
    /** 本地模型（离线语音 / 字幕识别，v1.8.7.3）：下载、进度、删除 */
    private val localModelStore: com.novelreader.core.model.LocalModelStore? = null,
    /** 朗读控制器（v1.8.7.3）：设置页「试听」用，与阅读页共用同一个引擎实例 */
    private val ttsController: com.novelreader.core.tts.TtsController? = null,
    /**
     * 阅读进度仓库（C1）：只用于「从封面取色」——取最近阅读那本书的封面地址。
     *
     * 默认 null 是为了不破坏现有构造点；为 null 时会自动尝试从 Application 容器取
     * （见 [recentReadings]），仍取不到就退化成预设色块。
     */
    private val progressRepository: com.novelreader.domain.repository.ProgressRepository? = null,
) : ViewModel() {

    /**
     * 「从封面取色」实际使用的进度仓库。
     *
     * 优先用构造点注入的；没有注入时从 Application 容器里拿一份（本次接入不改 DI 文件，
     * 避免与并行任务冲突）。两条路都拿不到就退化成预设色块，按钮点击只弹提示。
     */
    private val recentReadings: com.novelreader.domain.repository.ProgressRepository? =
        progressRepository ?: runCatching {
            (appContext?.applicationContext as? com.novelreader.NovelReaderApp)
                ?.container?.progressRepository
        }.getOrNull()

    /** 自定义字体路径（v1.9.1.0）：空 = 未导入 */
    val customFontPath: StateFlow<String> = preferencesManager.customFontPathFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    /** 字体导入结果（提示文案），UI 弹一次后清空 */
    private val _fontImportResult = MutableStateFlow<String?>(null)
    val fontImportResult: StateFlow<String?> = _fontImportResult.asStateFlow()

    /**
     * 导入本地字体文件（v1.9.1.0）。
     *
     * 复制到 `filesDir/fonts/` 而不是直接用 content Uri —— Uri 的读取权限是临时的，
     * 重启后就失效了，字体得跟着 App 一起长期可用。
     *
     * 用 `Typeface.createFromFile` 先试读一遍：用户很可能选错文件（选成 zip / 图片），
     * 存下来再发现渲染成豆腐块就晚了。
     */
    fun importFont(uri: android.net.Uri) {
        viewModelScope.launch {
            val ctx = appContext ?: return@launch
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(ctx.filesDir, "fonts").apply { mkdirs() }
                    val displayName = runCatching {
                        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                        }
                    }.getOrNull() ?: "font.ttf"
                    val target = java.io.File(dir, "custom_${System.currentTimeMillis()}_$displayName")
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { input.copyTo(it) }
                    } ?: error("无法读取文件")
                    val tf = android.graphics.Typeface.createFromFile(target)
                    if (tf == null) {
                        target.delete()
                        error("不是有效的字体文件")
                    }
                    target.absolutePath
                }
            }
            result.onSuccess { path ->
                preferencesManager.setCustomFontPath(path)
                preferencesManager.setAppFont(PreferencesManager.APP_FONT_CUSTOM)
                _fontImportResult.value = "已导入：${java.io.File(path).name}"
            }.onFailure { e ->
                _fontImportResult.value = "导入失败：${e.message ?: "文件不可读"}"
            }
        }
    }

    fun removeCustomFont() {
        viewModelScope.launch {
            val path = customFontPath.value
            if (path.isNotBlank()) {
                withContext(Dispatchers.IO) { runCatching { java.io.File(path).delete() } }
            }
            preferencesManager.setCustomFontPath(null)
            preferencesManager.setAppFont(PreferencesManager.APP_FONT_SYSTEM)
        }
    }

    fun consumeFontImportResult() {
        _fontImportResult.value = null
    }

    /** 界面字体（v1.9.0.5）：0 系统 / 1 衬线 / 2 等宽 / 3 手写 */
    val appFont: StateFlow<Int> = preferencesManager.appFontFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    fun setAppFont(value: Int) {
        viewModelScope.launch { preferencesManager.setAppFont(value) }
    }

    /** 详细日志开关（v1.9.0.2）：设置 → 开发者选项 */
    val debugLogging: StateFlow<Boolean> = preferencesManager.debugLoggingFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 导出结果（文件路径或错误文案），UI 弹一次后清空 */
    private val _debugExportResult = MutableStateFlow<String?>(null)
    val debugExportResult: StateFlow<String?> = _debugExportResult.asStateFlow()

    fun setDebugLogging(value: Boolean) {
        viewModelScope.launch { preferencesManager.setDebugLogging(value) }
    }

    fun exportDebugLog() {
        viewModelScope.launch {
            val dir = appContext?.getExternalFilesDir(null)?.resolve("debug")
            val file = withContext(Dispatchers.IO) {
                com.novelreader.core.util.DebugLog.export(dir)
            }
            _debugExportResult.value = file?.absolutePath ?: "导出失败"
        }
    }

    fun consumeDebugExportResult() {
        _debugExportResult.value = null
    }

    fun clearDebugLog() {
        com.novelreader.core.util.DebugLog.clear()
    }

    /** 备份 / 恢复结果提示（UI 展示后自动消失） */
    private val _backupMessage = MutableStateFlow<String?>(null)
    val backupMessage: StateFlow<String?> = _backupMessage.asStateFlow()

    fun dismissBackupMessage() {
        _backupMessage.value = null
    }

    // ===== 应用更新（v1.5.4.0） =====

    /** 更新检查状态：0=空闲 1=检查中 2=下载中 */
    private val _updateBusy = MutableStateFlow(false)
    val updateBusy: StateFlow<Boolean> = _updateBusy.asStateFlow()

    /** 下载进度（0..1，未知总量时为 -1） */
    private val _updateProgress = MutableStateFlow(-1f)
    val updateProgress: StateFlow<Float> = _updateProgress.asStateFlow()

    /** 发现新版本（非空即弹确认框） */
    private val _updateInfo = MutableStateFlow<com.novelreader.core.update.UpdateChecker.UpdateInfo?>(null)
    val updateInfo: StateFlow<com.novelreader.core.update.UpdateChecker.UpdateInfo?> = _updateInfo.asStateFlow()

    /** 下载失败信息（非空时在更新弹框内展示，v1.5.5.4） */
    private val _updateError = MutableStateFlow<String?>(null)
    val updateError: StateFlow<String?> = _updateError.asStateFlow()

    /**
     * 进程级下载状态（v1.8.3.0 待办 #18 / #19）。
     *
     * 下载现在跑在 [com.novelreader.core.update.UpdateDownloadManager] 里，
     * 前台 Service 负责保活与通知栏进度；这里只是把状态镜像成 UI 用的几个流。
     * 好处：退出设置页再进来，进度还在，下载也没被掐掉。
     */
    val updateState: StateFlow<com.novelreader.core.update.UpdateDownloadManager.State> =
        com.novelreader.core.update.UpdateDownloadManager.state

    init {
        viewModelScope.launch {
            com.novelreader.core.update.UpdateDownloadManager.state.collect { st ->
                if (st.version.isBlank()) {
                    // 没任务（首次进入 / 已经安装完被 reset）：只复位进度，不动「检查中」的 busy
                    _updateProgress.value = -1f
                    return@collect
                }
                _updateProgress.value = st.progress
                _updateBusy.value = st.running
                st.error?.let {
                    _updateError.value = it
                    _updateBusy.value = false
                }
                if (st.finished) {
                    // 安装交给 Service（前台自动拉起，后台走通知点击），这里只收尾弹框
                    _updateProgress.value = 1f
                    _updateBusy.value = false
                    _updateInfo.value = null
                }
            }
        }
    }

    /** 手动检查更新 */
    fun checkUpdate() {
        if (_updateBusy.value) return
        viewModelScope.launch {
            _updateBusy.value = true
            _updateProgress.value = -1f
            _updateError.value = null
            val info = withContext(Dispatchers.IO) {
                com.novelreader.core.update.UpdateChecker.checkLatest(
                    com.novelreader.core.version.AppVersion.CURRENT_VERSION,
                )
            }
            if (info == null) {
                _backupMessage.value = "已是最新版本（v${com.novelreader.core.version.AppVersion.CURRENT_VERSION}）"
            } else {
                _updateInfo.value = info
            }
            _updateBusy.value = false
        }
    }

    /** 取消更新弹框 */
    fun dismissUpdateInfo() {
        _updateInfo.value = null
        _updateError.value = null
    }

    /**
     * 下载更新（v1.8.3.0 待办 #18 / #19）。
     *
     * 真正的下载不在这个 ViewModel 里跑，交给前台 [com.novelreader.core.update.UpdateDownloadService]
     * —— 原实现挂在 `viewModelScope` 上，用户一退出设置页下载就被 cancel，
     * 切后台还可能被系统回收进程。现在下载跟页面生命周期完全解耦：
     * 退出页面继续下、切后台有前台服务兜底、断网后从 `.part` 处续传。
     */
    fun downloadUpdate() {
        val info = _updateInfo.value ?: return
        val ctx = appContext ?: return
        if (_updateBusy.value) return
        _updateError.value = null
        _updateProgress.value = 0f
        _updateBusy.value = true
        com.novelreader.core.update.UpdateDownloadService.start(ctx, info)
    }

    /** 导出备份到 SAF Uri */
    fun exportBackup(uri: android.net.Uri) {
        val mgr = backupManager ?: return
        viewModelScope.launch {
            _backupMessage.value = runCatching { mgr.export(uri) }
                .getOrElse { "备份失败：${it.message ?: "未知错误"}" }
        }
    }

    /** 从 SAF Uri 恢复备份 */
    fun importBackup(uri: android.net.Uri) {
        val mgr = backupManager ?: return
        viewModelScope.launch {
            _backupMessage.value = runCatching { mgr.import(uri) }
                .getOrElse { "恢复失败：${it.message ?: "未知错误"}" }
        }
    }

    // ===== 标签导入（v1.8.1.6：与 PC 打标工具 / 标签搜索页同一套打标表）=====

    /** 标签导入是否进行中（云端下载 / 本地解析共用） */
    private val _tagImportBusy = MutableStateFlow(false)
    val tagImportBusy: StateFlow<Boolean> = _tagImportBusy.asStateFlow()

    /**
     * 标签导入实时进度（v1.8.3.0 待办 #17）。
     *
     * 三段：下载（按字节）→ 解析 → 写入标签库（按分块）。
     * 十几 MB 的表在老版本里是「点一下然后界面毫无反应几十秒」，
     * 有了这段进度至少能看出卡在哪一步。
     */
    private val _tagImportProgress = MutableStateFlow<TagImportProgress?>(null)
    val tagImportProgress: StateFlow<TagImportProgress?> = _tagImportProgress.asStateFlow()

    private var tagImportJob: kotlinx.coroutines.Job? = null

    /**
     * 取消标志。
     *
     * 下载走的是阻塞式流式读取，协程 `cancel()` 打断不了正在 `read()` 的线程，
     * 所以在进度回调里查这个标志主动抛 [CancellationException] 跳出来。
     */
    @Volatile
    private var tagImportCancelled = false

    /** 用户取消导入（仅在可取消阶段生效；写入阶段按钮是禁用的） */
    fun cancelTagImport() {
        if (_tagImportProgress.value?.cancelable != true) return
        tagImportCancelled = true
        tagImportJob?.cancel()
        _tagImportProgress.value = null
        _tagImportBusy.value = false
        _backupMessage.value = "已取消导入：已写入的部分保留，重新导入会按同名标签合并覆盖"
    }

    /** 标签导出进度（0..1；-1 = 未在导出），v1.8.1.9 */
    private val _tagExportProgress = MutableStateFlow(-1f)
    val tagExportProgress: StateFlow<Float> = _tagExportProgress.asStateFlow()

    // ===== 云端标签（v1.8.2.0：先读清单再决定要不要下整表）=====

    /** 云端版本清单；null = 还没查过或查不到 */
    private val _cloudManifest = MutableStateFlow<com.novelreader.core.util.TagTable.Manifest?>(null)
    val cloudManifest: StateFlow<com.novelreader.core.util.TagTable.Manifest?> = _cloudManifest.asStateFlow()

    /** 是否正在读云端清单 */
    private val _cloudChecking = MutableStateFlow(false)
    val cloudChecking: StateFlow<Boolean> = _cloudChecking.asStateFlow()

    /** 最近一次导入的云端版本：(generatedAt, 条目数)；从未导入为 (0, 0) */
    private val _cloudImported = MutableStateFlow(0L to 0)
    val cloudImported: StateFlow<Pair<Long, Int>> = _cloudImported.asStateFlow()

    /**
     * 读取云端版本清单（几百字节）。
     *
     * 只拉清单不拉整表 —— 用户打开弹窗就想知道「云端有多少条、比我这新不新」，
     * 为此下载十几 MB 不值当。
     */
    fun checkCloudTags(manifestUrl: String = com.novelreader.data.repository.TagIndexRepository.DEFAULT_CLOUD_MANIFEST_URL) {
        val repo = tagIndexRepository ?: run {
            _backupMessage.value = "当前环境不支持标签导入"
            return
        }
        if (_cloudChecking.value) return
        viewModelScope.launch {
            _cloudChecking.value = true
            _cloudManifest.value = repo.fetchCloudManifest(manifestUrl)
            _cloudImported.value = runCatching { preferencesManager.tagCloudImport() }
                .getOrDefault(0L to 0)
            _cloudChecking.value = false
        }
    }

    /**
     * 导入云端最新打标表（v1.8.2.0，v1.8.3.0 补进度条）。
     *
     * 有清单就用清单里的文件名（并加时间戳绕 CDN 缓存）；清单拿不到就退回默认整表地址，
     * 保证「云端更新了但清单接口抽风」时导入仍然可用。
     */
    fun importCloudLatest(manifestUrl: String = com.novelreader.data.repository.TagIndexRepository.DEFAULT_CLOUD_MANIFEST_URL) {
        startTagImport(TagImportSource.Cloud(manifestUrl))
    }

    /**
     * 从本地文件导入打标表（SAF Uri）。
     *
     * 表里条目按 `itemType` 分流，小说 / 漫画 / 视频各自合并进对应类型的标签层；
     * 合并口径与标签搜索页一致：同名标签取更高置信度，站方 100 分不会被顶掉。
     */
    fun importTagTableFromUri(uri: android.net.Uri) {
        val ctx = appContext ?: return
        startTagImport(TagImportSource.Local(uri, ctx))
    }

    /** 从云端 URL 导入打标表（默认独立打标仓库 leimao2333/leimao-tagger 的 data/tag_table.json，经 jsDelivr 分发） */
    fun importTagTableFromUrl(url: String) {
        val target = url.trim()
        if (target.isEmpty()) return
        startTagImport(TagImportSource.Url(target))
    }

    /**
     * 统一的导入入口：下载 → 解析 → 写入，全程上报进度（v1.8.3.0 待办 #17）。
     *
     * 取消语义：下载 / 解析阶段可随时取消；写入阶段锁定取消（按钮禁用），
     * 并且只在「类型边界」检查取消标志 —— 这样每个类型要么整批写完、要么完全没写，
     * 不会留下 local_tags 写了、tag_instances 没写的半截数据。
     */
    private fun startTagImport(source: TagImportSource) {
        val repo = tagIndexRepository ?: run {
            _backupMessage.value = "当前环境不支持标签导入"
            return
        }
        if (_tagImportBusy.value) return
        tagImportCancelled = false
        tagImportJob = viewModelScope.launch {
            _tagImportBusy.value = true
            _tagImportProgress.value = TagImportProgress(TagImportPhase.DOWNLOAD, 0f)
            val message = try {
                // 本地大文件走流式（v1.8.8.3）：几十 MB 的标签表不能整表读进内存，
                // 直接边读边解析、按类型分块落库。云端/URL 保留原整表解析（要拿 generatedAt 记云端版本）。
                if (source is TagImportSource.Local) {
                    val imported = importLocalTagTableStreaming(repo, source)
                    "标签导入完成：$imported 部作品已合并进本地标签层"
                } else {
                    importRemoteTagTable(repo, source)
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                "已取消导入（已写入的部分保留）"
            } catch (t: Throwable) {
                "标签导入失败：${t.message ?: "未知错误"}"
            } finally {
                _tagImportBusy.value = false
                _tagImportProgress.value = null
            }
            _backupMessage.value = message
        }
    }

    /**
     * 本地大文件流式导入（v1.8.8.3）。
     *
     * 旧实现 `stream.readBytes().toString()` 把整个文件读进内存（ByteArrayOutputStream
     * 累加 + 转 String 再复制一份），大文件直接 OOM。现在直接拿 SAF 输入流 → 包一层
     * InputStreamReader → [TagIndexRepository.importTagTableStreaming] 逐条解析分流落库，
     * 内存峰值与文件大小解耦。
     */
    private suspend fun importLocalTagTableStreaming(
        repo: com.novelreader.data.repository.TagIndexRepository,
        source: TagImportSource.Local,
    ): Int = withContext(Dispatchers.IO) {
        _tagImportProgress.value = TagImportProgress(TagImportPhase.PARSE, TAG_IMPORT_DOWNLOAD_WEIGHT, "解析并写入…")
        val stream = source.context.contentResolver.openInputStream(source.uri)
            ?: error("无法读取所选文件")
        stream.use { raw ->
            val reader = raw.reader(Charsets.UTF_8).buffered(64 * 1024)
            repo.importTagTableStreaming(reader) { done, _ ->
                if (tagImportCancelled) throw kotlinx.coroutines.CancellationException("已取消")
                _tagImportProgress.value = TagImportProgress(
                    phase = TagImportPhase.WRITE,
                    fraction = (TAG_IMPORT_WRITE_BASE + TAG_IMPORT_WRITE_WEIGHT * 0.5f).coerceIn(0f, 1f),
                    detail = "已写入 $done 部",
                    cancelable = false,
                )
            }
        }
    }

    /** 云端 / URL 导入（保留整表解析：需要拿 generatedAt 记云端版本 + 清单条数校验） */
    private suspend fun importRemoteTagTable(
        repo: com.novelreader.data.repository.TagIndexRepository,
        source: TagImportSource,
    ): String {
        val loaded = loadTableText(repo, source)
        _tagImportProgress.value = TagImportProgress(
            TagImportPhase.PARSE, TAG_IMPORT_DOWNLOAD_WEIGHT, "解析中…",
        )
        val payload = com.novelreader.core.util.TagTable.parse(loaded.json)
            ?: error("打标表解析失败（不是有效的 tag_table.json）")
        // 条数校验（v1.8.2.0）：CDN 可能还挂着上一版的文件（jsDelivr 实测缓存最长 7 天），
        // 不校验的话会「导入成功 0 条」，用户以为导入过了其实没有。
        if (loaded.expectedCount > 0 && payload.items.size != loaded.expectedCount) {
            error(
                "云端表条数与版本清单不符（清单 ${loaded.expectedCount} 条，实际下载到 ${payload.items.size} 条），" +
                    "大概率是 CDN 缓存还没刷新，请稍后重试",
            )
        }
        val types = com.novelreader.domain.model.SourceType.entries
        var imported = 0
        types.forEachIndexed { index, type ->
            throwIfCancelled()
            val typeBase = index.toFloat() / types.size
            imported += repo.importTagTable(payload, type) { done, total ->
                val frac = if (total > 0) done.toFloat() / total else 1f
                _tagImportProgress.value = TagImportProgress(
                    phase = TagImportPhase.WRITE,
                    fraction = (TAG_IMPORT_WRITE_BASE +
                        (typeBase + frac / types.size) * TAG_IMPORT_WRITE_WEIGHT)
                        .coerceIn(0f, 1f),
                    detail = "${typeLabel(type)} $done / $total",
                    cancelable = false,
                )
            }
        }
        preferencesManager.setTagCloudImport(payload.generatedAt, payload.items.size)
        _cloudImported.value = payload.generatedAt to payload.items.size
        return "标签导入完成：$imported 部作品已合并进本地标签层（表内 ${payload.items.size} 条）"
    }

    /** 取表文本：本地直接读，网络走带进度的下载 */
    private suspend fun loadTableText(
        repo: com.novelreader.data.repository.TagIndexRepository,
        source: TagImportSource,
    ): LoadedTable = withContext(Dispatchers.IO) {
        when (source) {
            is TagImportSource.Local -> {
                val json = source.context.contentResolver.openInputStream(source.uri)?.use { stream ->
                    stream.readBytes().toString(Charsets.UTF_8)
                } ?: error("无法读取所选文件")
                LoadedTable(json, 0)
            }

            is TagImportSource.Cloud -> {
                _tagImportProgress.value = TagImportProgress(
                    TagImportPhase.DOWNLOAD, 0f, "获取版本清单…",
                )
                val manifest = _cloudManifest.value ?: repo.fetchCloudManifest(source.manifestUrl)
                    .also { _cloudManifest.value = it }
                val url = if (manifest != null) {
                    com.novelreader.data.repository.TagIndexRepository.tableUrlOf(
                        source.manifestUrl, manifest.latest,
                    )
                } else {
                    com.novelreader.data.repository.TagIndexRepository.DEFAULT_CLOUD_TABLE_URL
                }
                // 十几 MB，超时要给够（慢网下 30 秒会被掐断）
                LoadedTable(downloadWithProgress(url), manifest?.count ?: 0)
            }

            is TagImportSource.Url -> LoadedTable(downloadWithProgress(source.url), 0)
        }
    }

    /** 带字节进度的大文本下载；取消标志在回调里检查并抛异常跳出阻塞读 */
    private fun downloadWithProgress(url: String): String =
        com.novelreader.core.network.HttpClient.getTextWithProgress(url, timeoutMs = 180_000) { done, total ->
            if (tagImportCancelled) throw kotlinx.coroutines.CancellationException("已取消")
            val frac = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
            _tagImportProgress.value = TagImportProgress(
                phase = TagImportPhase.DOWNLOAD,
                fraction = frac * TAG_IMPORT_DOWNLOAD_WEIGHT,
                detail = if (total > 0) "${formatBytes(done)} / ${formatBytes(total)}"
                else "已下载 ${formatBytes(done)}",
                // jsDelivr 走分块传输时没有 Content-Length，这时百分比没有意义，
                // 不如显示「已下载 X MB」并把进度条切成不确定态
                indeterminate = total <= 0,
            )
        }

    private fun throwIfCancelled() {
        if (tagImportCancelled) throw kotlinx.coroutines.CancellationException("已取消")
    }

    private fun formatBytes(value: Long): String = when {
        value >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", value / 1024f / 1024f)
        value >= 1024 -> String.format(java.util.Locale.US, "%.0f KB", value / 1024f)
        else -> "$value B"
    }

    private fun typeLabel(type: com.novelreader.domain.model.SourceType): String = when (type) {
        com.novelreader.domain.model.SourceType.NOVEL -> "小说"
        com.novelreader.domain.model.SourceType.COMIC -> "漫画"
        com.novelreader.domain.model.SourceType.VIDEO -> "视频"
    }

    private data class LoadedTable(val json: String, val expectedCount: Int)

    /** 三种导入来源：云端清单 / 直接 URL / 本地文件 */
    private sealed interface TagImportSource {
        data class Cloud(val manifestUrl: String) : TagImportSource
        data class Url(val url: String) : TagImportSource
        data class Local(val uri: android.net.Uri, val context: android.content.Context) : TagImportSource
    }

    /**
     * 导出本地标签层为打标表 JSON（SAF Uri）。
     *
     * 与「导出收录清单」同一份 schema（tag_table.json），小说 / 漫画 / 视频三个类型的
     * 标签层合并导出，PC 端打标工具可直接当基底清单消费。
     */
    fun exportTagTableToUri(uri: android.net.Uri) {
        val repo = tagIndexRepository ?: run {
            _backupMessage.value = "当前环境不支持标签导出"
            return
        }
        val ctx = appContext ?: return
        if (_tagImportBusy.value) return
        viewModelScope.launch {
            _tagImportBusy.value = true
            _tagExportProgress.value = 0f
            _backupMessage.value = runCatching {
                // v1.8.3.0 待办 #20：流式写出 —— 边分页查库边写 SAF 输出流，
                // 不再「全量读进内存 → 拼 12MB 字符串 → 转 byte[]」那样三份数据同时驻留
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { raw ->
                        val counter = CountingOutputStream(raw)
                        counter.bufferedWriter(Charsets.UTF_8).use { writer ->
                            repo.exportTagTable(
                                types = com.novelreader.domain.model.SourceType.entries.toList(),
                                out = writer,
                            ) { done, total ->
                                _tagExportProgress.value =
                                    if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                            }
                                .also { writer.flush() }
                        }
                        counter.count
                    } ?: error("无法写入所选文件")
                }
                "标签导出完成：${(bytes / 1024f).toInt()} KB（小说/漫画/视频全类型，边查边写）"
            }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) {
                    "已取消导出（文件可能不完整）"
                } else {
                    "标签导出失败：${it.message ?: "未知错误"}"
                }
            }
            _tagExportProgress.value = -1f
            _tagImportBusy.value = false
        }
    }

    // ===== WebDav 云备份（v1.3.8.0） =====

    /** WebDav 配置（服务器 / 用户名 / 密码 / 路径） */
    data class WebDavConfig(
        val url: String = "",
        val username: String = "",
        val password: String = "",
        val path: String = "leimao-reader-backup.json",
    ) {
        val isConfigured: Boolean get() = url.isNotBlank()
    }

    private val _webdavConfig = MutableStateFlow(WebDavConfig())
    val webdavConfig: StateFlow<WebDavConfig> = _webdavConfig.asStateFlow()

    /** WebDav 操作是否进行中（上传 / 下载 / 测试连接共用一个开关，防止并发） */
    private val _webdavBusy = MutableStateFlow(false)
    val webdavBusy: StateFlow<Boolean> = _webdavBusy.asStateFlow()

    /** 保存 WebDav 配置 */
    fun saveWebDavConfig(config: WebDavConfig) {
        viewModelScope.launch {
            preferencesManager.setWebdavUrl(config.url.trim())
            preferencesManager.setWebdavUsername(config.username.trim())
            preferencesManager.setWebdavPassword(config.password)
            preferencesManager.setWebdavPath(config.path.trim().ifBlank { "leimao-reader-backup.json" })
            _webdavConfig.value = config.copy(
                url = config.url.trim(),
                username = config.username.trim(),
                path = config.path.trim().ifBlank { "leimao-reader-backup.json" },
            )
            _backupMessage.value = "WebDav 配置已保存"
        }
    }

    /** 测试 WebDav 连接 */
    fun testWebDavConnection() {
        val cfg = _webdavConfig.value
        if (!cfg.isConfigured) {
            _backupMessage.value = "请先填写 WebDav 服务器地址"
            return
        }
        if (_webdavBusy.value) return
        viewModelScope.launch {
            _webdavBusy.value = true
            _backupMessage.value = runCatching {
                val client = com.novelreader.core.backup.WebDavClient(
                    cfg.url, cfg.username.ifBlank { null }, cfg.password,
                )
                client.testConnection() ?: "连接成功"
            }.getOrElse { "连接失败：${it.message ?: "未知错误"}" }
            _webdavBusy.value = false
        }
    }

    /** 上传备份到 WebDav */
    fun uploadToWebDav() {
        val mgr = backupManager ?: return
        val cfg = _webdavConfig.value
        if (!cfg.isConfigured) {
            _backupMessage.value = "请先填写 WebDav 服务器地址"
            return
        }
        if (_webdavBusy.value) return
        viewModelScope.launch {
            _webdavBusy.value = true
            _backupMessage.value = runCatching {
                val (json, stats) = mgr.serialize()
                val client = com.novelreader.core.backup.WebDavClient(
                    cfg.url, cfg.username.ifBlank { null }, cfg.password,
                )
                withContext(kotlinx.coroutines.Dispatchers.IO) { client.put(cfg.path, json) }
                "已上传到 WebDav：${stats.summary}"
            }.getOrElse { "上传失败：${it.message ?: "未知错误"}" }
            _webdavBusy.value = false
        }
    }

    /** 从 WebDav 下载并恢复备份 */
    fun downloadFromWebDav() {
        val mgr = backupManager ?: return
        val cfg = _webdavConfig.value
        if (!cfg.isConfigured) {
            _backupMessage.value = "请先填写 WebDav 服务器地址"
            return
        }
        if (_webdavBusy.value) return
        viewModelScope.launch {
            _webdavBusy.value = true
            _backupMessage.value = runCatching {
                val client = com.novelreader.core.backup.WebDavClient(
                    cfg.url, cfg.username.ifBlank { null }, cfg.password,
                )
                val json = withContext(kotlinx.coroutines.Dispatchers.IO) { client.get(cfg.path) }
                mgr.deserialize(json)
            }.getOrElse { "下载恢复失败：${it.message ?: "未知错误"}" }
            _webdavBusy.value = false
        }
    }

    /** 日夜间模式 0=关闭 1=开启 2=跟随系统（#36） */
    private val _darkThemeMode = MutableStateFlow(PreferencesManager.THEME_MODE_LIGHT)
    val darkThemeMode: StateFlow<Int> = _darkThemeMode.asStateFlow()

    // ===== 动态取色（C1） =====

    /** 主题种子色（argb）；0 = 还没取过色 */
    private val _themeSeedColor = MutableStateFlow(0)
    val themeSeedColor: StateFlow<Int> = _themeSeedColor.asStateFlow()

    /** 动态取色开关 */
    private val _themeDynamicColor = MutableStateFlow(false)
    val themeDynamicColor: StateFlow<Boolean> = _themeDynamicColor.asStateFlow()

    /** 主题风格（C2）：0 标准 / 1 暖色 / 2 冷色 */
    private val _themeStyle = MutableStateFlow(0)
    val themeStyle: StateFlow<Int> = _themeStyle.asStateFlow()

    // ===== 追更提醒（D30）=====

    /** 追更提醒开关 */
    private val _followEnabled = MutableStateFlow(false)
    val followEnabled: StateFlow<Boolean> = _followEnabled.asStateFlow()

    /** 追更检查间隔（小时） */
    private val _followIntervalHours = MutableStateFlow(
        com.novelreader.core.preferences.PreferencesManager.DEFAULT_FOLLOW_INTERVAL_HOURS,
    )
    val followIntervalHours: StateFlow<Int> = _followIntervalHours.asStateFlow()

    /** 是否正在手动检查追更（按钮置灰） */
    private val _followChecking = MutableStateFlow(false)
    val followChecking: StateFlow<Boolean> = _followChecking.asStateFlow()

    /** 手动检查结果提示 */
    private val _followMessage = MutableStateFlow<String?>(null)
    val followMessage: StateFlow<String?> = _followMessage.asStateFlow()

    fun dismissFollowMessage() {
        _followMessage.value = null
    }

    fun setFollowEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.setFollowEnabled(value) }
    }

    fun setFollowIntervalHours(value: Int) {
        viewModelScope.launch { preferencesManager.setFollowIntervalHours(value) }
    }

    /**
     * 手动跑一轮追更检查（D30）。
     *
     * 与后台循环同一套逻辑：首次见到某本书只记基线不通知，所以点第一次可能「没有更新」，
     * 再点才会按新章节数比对 —— 这是刻意的，避免刚收藏就报「更新 200 话」。
     */
    fun checkFollowUpdatesNow() {
        val checker = followChecker ?: run {
            _followMessage.value = "追更检查不可用"
            return
        }
        if (_followChecking.value) return
        _followChecking.value = true
        viewModelScope.launch {
            val updates = runCatching { checker.runOnce() }.getOrDefault(emptyList())
            _followMessage.value = when {
                updates.isEmpty() -> "暂未发现新章节（首次检查只记录基线）"
                else -> "发现 ${updates.size} 本有更新：" +
                    updates.take(3).joinToString("，") { "${it.itemTitle} +${it.newCount}" }
            }
            _followChecking.value = false
        }
    }

    /** 追更检查器：构造点没注入时从 Application 容器取（与 [recentReadings] 同一套兜底） */
    private val followChecker: com.novelreader.core.follow.FollowUpdateChecker? = runCatching {
        (appContext?.applicationContext as? com.novelreader.NovelReaderApp)
            ?.container?.followUpdateChecker
    }.getOrNull()

    /** PDF 夜间反色（夜间模式优化）：与 PDF 阅读页顶栏开关同源 */
    private val _pdfNightInvert = MutableStateFlow(false)
    val pdfNightInvert: StateFlow<Boolean> = _pdfNightInvert.asStateFlow()

    /** 是否正在从封面取色（按钮置灰，避免连点重复下载封面） */
    private val _themeSeedBusy = MutableStateFlow(false)
    val themeSeedBusy: StateFlow<Boolean> = _themeSeedBusy.asStateFlow()

    /**
     * 从「最近阅读的第一本书」的封面提取主色当主题色（C1）。
     *
     * 全流程都在 IO 线程：读最近阅读（Room）→ 下载 / 读本地封面 → 解码 → 提取主色。
     * **任何一步失败都不动主题**：只弹一条提示，原配色继续生效 ——
     * 取色是纯锦上添花的功能，不能让一次网络抖动把整个界面变成不可用的配色。
     */
    fun pickSeedFromRecentCover() {
        if (_themeSeedBusy.value) return
        val repo = recentReadings ?: run {
            _backupMessage.value = "暂无可用的书架数据，可先点下方预设色"
            return
        }
        _themeSeedBusy.value = true
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    // 最近阅读按 updatedAt 倒序；跳过没有封面 / 封面是脏值（JS 源拼出来的
                    // "undefined"）的条目，免得第一本恰好没封面就直接失败。
                    val cover = repo.recentReadings()
                        .asSequence()
                        .map { it.cover?.trim().orEmpty() }
                        .firstOrNull { candidate ->
                            candidate.startsWith("/") || candidate.startsWith("file://") ||
                                ((candidate.startsWith("http://") || candidate.startsWith("https://")) &&
                                    com.novelreader.core.util.CoverUrl.sanitize(candidate) != null)
                        }
                        ?: error("书架里还没有带封面的书")
                    val bitmap = loadCoverBitmap(cover) ?: error("封面加载失败")
                    val argb = com.novelreader.ui.theme.ImageSeedColorExtractor.extractSync(bitmap)
                    bitmap.recycle()
                    argb ?: error("封面里没取到合适的颜色")
                }
            }
            result.onSuccess { argb ->
                preferencesManager.setThemeSeedColor(argb)
                // 取色成功后顺手打开开关：用户点这个按钮的意图就是「我要用这个颜色」
                preferencesManager.setThemeDynamicColor(true)
                _backupMessage.value = "已按最近阅读的封面切换主题色"
            }.onFailure { e ->
                _backupMessage.value = "取色失败：${e.message ?: "未知错误"}（主题保持原样）"
            }
            _themeSeedBusy.value = false
        }
    }

    /** 直接指定种子色（预设色块 / 恢复备份后的手动选择）；同时打开动态取色 */
    fun setThemeSeedColor(argb: Int) {
        viewModelScope.launch {
            preferencesManager.setThemeSeedColor(argb)
            preferencesManager.setThemeDynamicColor(true)
        }
    }

    fun setThemeStyle(value: Int) {
        viewModelScope.launch { preferencesManager.setThemeStyle(value) }
    }

    fun setPdfNightInvert(value: Boolean) {
        viewModelScope.launch { preferencesManager.setPdfNightInvert(value) }
    }

    fun setThemeDynamicColor(value: Boolean) {
        viewModelScope.launch { preferencesManager.setThemeDynamicColor(value) }
    }

    /**
     * 把封面地址变成 Bitmap。
     *
     * 支持两种封面：本地书是绝对路径（`/data/...`），网络书是 http(s) 地址
     * （与 `TagIndexRepository.fetchCoverBitmap` 同一套判定）。下载用共享的
     * [com.novelreader.core.network.HttpClient]，不额外 new OkHttpClient。
     */
    private fun loadCoverBitmap(cover: String): android.graphics.Bitmap? {
        if (cover.isBlank()) return null
        val bytes = when {
            // 本地书的封面是绝对路径；也兼容 file:// 前缀
            cover.startsWith("/") -> runCatching { java.io.File(cover).readBytes() }.getOrNull()
            cover.startsWith("file://") ->
                runCatching { java.io.File(cover.removePrefix("file://")).readBytes() }.getOrNull()
            else -> runCatching {
                val request = okhttp3.Request.Builder().url(cover).build()
                com.novelreader.core.network.HttpClient.executeRaw(request).use { response ->
                    if (!response.isSuccessful) null else response.body?.bytes()
                }
            }.getOrNull()
        } ?: return null
        return runCatching {
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    /** 兼容字段：当前是否处于深色 */
    private val _darkTheme = MutableStateFlow(false)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    /** 小说字体大小 */
    private val _novelFontSize = MutableStateFlow(PreferencesManager.DEFAULT_FONT_SIZE)
    val novelFontSize: StateFlow<Float> = _novelFontSize.asStateFlow()

    /** 小说背景索引 */
    private val _novelBgIndex = MutableStateFlow(PreferencesManager.DEFAULT_BG_INDEX)
    val novelBgIndex: StateFlow<Int> = _novelBgIndex.asStateFlow()

    /**
     * 小说翻页方式（v1.8.7.9，待办 #31）：0=覆盖 1=仿真 2=滑动 3=滚动 4=上下 5=无动画。
     *
     * 与阅读页菜单（`NovelReaderMenu` 的「翻页方式」chip）**共用同一个偏好键**
     * `PreferencesManager.KEY_NOVEL_PAGE_TYPE`，两边任何一处改动都会实时同步到另一边，
     * 这里不另存一份。
     */
    private val _novelPageType = MutableStateFlow(PreferencesManager.DEFAULT_PAGE_TYPE)
    val novelPageType: StateFlow<Int> = _novelPageType.asStateFlow()

    /**
     * 自动翻页倍速（A5）：1.0 / 1.5 / 2.0 / 2.5 / 3.0 / 4.0。
     *
     * 与阅读页菜单、阅读页三支的翻页计时**共用同一个偏好键**，任何一处改动都会同步；
     * 读写都会吸附到合法档位（见 `ReaderAutoPagePolicy.normalizeSpeed`）。
     */
    private val _autoPageSpeed = MutableStateFlow(PreferencesManager.DEFAULT_AUTO_PAGE_SPEED)
    val autoPageSpeed: StateFlow<Float> = _autoPageSpeed.asStateFlow()

    /** 漫画翻页方式：0=上下滚动，1=左右翻页 */
    private val _comicPageMode = MutableStateFlow(0)
    val comicPageMode: StateFlow<Int> = _comicPageMode.asStateFlow()

    /** 漫画预加载张数（1~8，默认 4；C5） */
    private val _comicPreloadCount = MutableStateFlow(PreferencesManager.DEFAULT_COMIC_PRELOAD_COUNT)
    val comicPreloadCount: StateFlow<Int> = _comicPreloadCount.asStateFlow()

    /** 按屏幕数预加载（D10）：0=关闭，1~4 屏 */
    private val _comicPreloadScreens = MutableStateFlow(0)
    val comicPreloadScreens: StateFlow<Int> = _comicPreloadScreens.asStateFlow()

    /** 漫画仅 WiFi 下预加载（C5） */
    private val _comicPreloadWifiOnly = MutableStateFlow(false)
    val comicPreloadWifiOnly: StateFlow<Boolean> = _comicPreloadWifiOnly.asStateFlow()

    /** 漫画阅读页「边缘竖滑调亮度 / 音量」手势（v1.7.6.0，默认关闭） */
    private val _comicEdgeGesture = MutableStateFlow(false)
    val comicEdgeGesture: StateFlow<Boolean> = _comicEdgeGesture.asStateFlow()

    /** 漫画每屏页数（0=自适应 / 1=单页 / 2=双页；D7） */
    private val _comicPagesPerScreen = MutableStateFlow(0)
    val comicPagesPerScreen: StateFlow<Int> = _comicPagesPerScreen.asStateFlow()

    /** 漫画阅读背景（0=纯黑 / 1=深灰 / 2=纯白；D9） */
    private val _comicReaderBg = MutableStateFlow(0)
    val comicReaderBg: StateFlow<Int> = _comicReaderBg.asStateFlow()

    /** 漫画图片间距（dp；D9） */
    private val _comicPageGap = MutableStateFlow(0)
    val comicPageGap: StateFlow<Int> = _comicPageGap.asStateFlow()

    /** 漫画图片适配方式（0=适应宽度 / 1=适应屏幕 / 2=裁剪填满；D9） */
    private val _comicImageScale = MutableStateFlow(0)
    val comicImageScale: StateFlow<Int> = _comicImageScale.asStateFlow()

    /** 漫画常驻亮度（0=跟随系统；D9） */
    private val _comicBrightness = MutableStateFlow(0f)
    val comicBrightness: StateFlow<Float> = _comicBrightness.asStateFlow()

    /** 阅读页显示页码（D11） */
    private val _comicShowPageNumber = MutableStateFlow(true)
    val comicShowPageNumber: StateFlow<Boolean> = _comicShowPageNumber.asStateFlow()

    /** 阅读页显示时钟 / 电量（D11） */
    private val _comicShowClock = MutableStateFlow(false)
    val comicShowClock: StateFlow<Boolean> = _comicShowClock.asStateFlow()

    /** 阅读页显示系统状态栏（D11） */
    private val _comicShowSystemBar = MutableStateFlow(false)
    val comicShowSystemBar: StateFlow<Boolean> = _comicShowSystemBar.asStateFlow()

    /** 并行搜索线程数 */
    private val _searchConcurrency = MutableStateFlow(PreferencesManager.DEFAULT_SEARCH_CONCURRENCY)
    val searchConcurrency: StateFlow<Int> = _searchConcurrency.asStateFlow()

    /** 「全部源」搜索时每个站点最多问几个源（v1.9.4.0，0 = 不限流） */
    private val _searchSiteLimit = MutableStateFlow(PreferencesManager.DEFAULT_SEARCH_SITE_LIMIT)
    val searchSiteLimit: StateFlow<Int> = _searchSiteLimit.asStateFlow()

    /**
     * 标签搜索并发（v1.8.8.4）。
     *
     * 与上面的「并行搜索线程数」分开：标签搜索是「标签 × 源 × 入口」的笛卡尔积，
     * 请求数动辄上百，需要更大的额度区间（1~40）。
     */
    private val _tagSearchConcurrency =
        MutableStateFlow(PreferencesManager.DEFAULT_TAG_SEARCH_CONCURRENCY)
    val tagSearchConcurrency: StateFlow<Int> = _tagSearchConcurrency.asStateFlow()

    /**
     * 单标签搜索源数（v1.9.2.1）：0 = 全部可搜索源（默认）。
     *
     * 组内成员 / 池外自动新建的标签没有源站分类页，只能按关键词挨个源搜。
     * v1.9.2.0 写死 8 个，与整组搜索（全部源）口径分裂，这里改成可调。
     */
    private val _tagSingleSearchSources =
        MutableStateFlow(PreferencesManager.DEFAULT_TAG_SINGLE_SEARCH_SOURCES)
    val tagSingleSearchSources: StateFlow<Int> = _tagSingleSearchSources.asStateFlow()

    /** 隐藏成人内容（v1.7.5.0，默认开启） */
    private val _hideAdult = MutableStateFlow(true)
    val hideAdult: StateFlow<Boolean> = _hideAdult.asStateFlow()

    /** 小说「未加入书架」提示开关（v1.8.3.0，默认开启） */
    private val _novelShelfPrompt = MutableStateFlow(true)
    val novelShelfPrompt: StateFlow<Boolean> = _novelShelfPrompt.asStateFlow()

    /** 漫画「未加入书架」提示开关（v1.8.3.0，默认开启） */
    private val _comicShelfPrompt = MutableStateFlow(true)
    val comicShelfPrompt: StateFlow<Boolean> = _comicShelfPrompt.asStateFlow()

    /** 书架「已阅读时长」显示开关（v1.9.7.9，默认开启） */
    private val _bookshelfShowReadTime = MutableStateFlow(true)
    val bookshelfShowReadTime: StateFlow<Boolean> = _bookshelfShowReadTime.asStateFlow()

    /** 搜索结果长按加入书架开关（v1.8.3.0 待办 #14，默认开启） */
    private val _searchLongPressShelf = MutableStateFlow(true)
    val searchLongPressShelf: StateFlow<Boolean> = _searchLongPressShelf.asStateFlow()

    // ===== 搜索结果展示（v1.8.6.0 待办 #26） =====
    /** 四个模块各自记忆搜索结果布局：false = 列表（默认），true = 宫格 */
    private val _searchGridNovel = MutableStateFlow(false)
    val searchGridNovel: StateFlow<Boolean> = _searchGridNovel.asStateFlow()

    private val _searchGridComic = MutableStateFlow(false)
    val searchGridComic: StateFlow<Boolean> = _searchGridComic.asStateFlow()

    private val _searchGridVideo = MutableStateFlow(false)
    val searchGridVideo: StateFlow<Boolean> = _searchGridVideo.asStateFlow()

    private val _searchGridRss = MutableStateFlow(false)
    val searchGridRss: StateFlow<Boolean> = _searchGridRss.asStateFlow()

    /**
     * 标签搜索结果布局（v1.8.7.1）：false = 列表，true = 宫格。
     *
     * 标签搜索页是小说 / 漫画 / 视频共用的，设置页这里只给「标签搜索」一个总开关，
     * 初值按视频口径（宫格）展示；用户没设置过时保持宫格 —— 与标签页内
     * 「视频默认宫格」的兜底一致，避免设置页显示「关」而实际是宫格。
     */
    private val _searchGridTag = MutableStateFlow(true)
    val searchGridTag: StateFlow<Boolean> = _searchGridTag.asStateFlow()

    /** 搜索结果宫格列数（v1.8.7.5）：0 = 自适应（视频 3、其余 2），2~5 = 固定 */
    private val _gridColumns = MutableStateFlow(0)
    val gridColumns: StateFlow<Int> = _gridColumns.asStateFlow()

    // ===== RSS 订阅（v1.8.6.0 待办 #24） =====
    /** RSS 订阅入口是否移到首页分类导航下方（默认关 = 顶栏图标） */
    private val _rssEntryBelow = MutableStateFlow(PreferencesManager.DEFAULT_RSS_ENTRY_BELOW)
    val rssEntryBelow: StateFlow<Boolean> = _rssEntryBelow.asStateFlow()

    // ===== 视觉模型打标（v1.8.7.2） =====
    /** 是否允许使用视觉模型（WD14）打标（默认关） */
    private val _visualTagging = MutableStateFlow(PreferencesManager.DEFAULT_VISUAL_TAGGING)
    val visualTagging: StateFlow<Boolean> = _visualTagging.asStateFlow()

    // ===== 离线语音与字幕识别（v1.8.7.3） =====
    /** 听书是否使用离线语音模型（默认关 = 用系统 TTS） */
    private val _offlineTts = MutableStateFlow(PreferencesManager.DEFAULT_OFFLINE_TTS)
    val offlineTts: StateFlow<Boolean> = _offlineTts.asStateFlow()

    /** 是否允许离线语音识别生成字幕（默认关） */
    private val _subtitleAsr = MutableStateFlow(PreferencesManager.DEFAULT_SUBTITLE_ASR)
    val subtitleAsr: StateFlow<Boolean> = _subtitleAsr.asStateFlow()

    /** 模型 id → 下载状态（设置页显示进度条 / 删除按钮） */
    val modelStates: StateFlow<Map<String, com.novelreader.core.model.ModelState>> =
        localModelStore?.states ?: MutableStateFlow(emptyMap())

    /** 需要在移动网络下继续下载时，UI 弹确认框（非空即代表「等用户确认」） */
    private val _meteredConfirm =
        MutableStateFlow<com.novelreader.core.model.LocalModelSpec?>(null)
    val meteredConfirm: StateFlow<com.novelreader.core.model.LocalModelSpec?> =
        _meteredConfirm.asStateFlow()

    /** 模型操作的提示消息（下载失败原因等），UI 展示后自动消失 */
    private val _modelMessage = MutableStateFlow<String?>(null)
    val modelMessage: StateFlow<String?> = _modelMessage.asStateFlow()

    fun dismissModelMessage() {
        _modelMessage.value = null
    }

    fun dismissMeteredConfirm() {
        _meteredConfirm.value = null
    }

    fun setOfflineTts(value: Boolean) {
        viewModelScope.launch { preferencesManager.setOfflineTts(value) }
    }

    fun setSubtitleAsr(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSubtitleAsr(value) }
    }

    /**
     * 打开开关后自动准备模型（v1.8.7.3）。
     *
     * 只有「开关刚被打开」才触发：关开关不下载，已下载的也不会自动删
     * （用户可能只是暂时不用，删模型是显式动作）。
     */
    fun ensureModelDownloaded(spec: com.novelreader.core.model.LocalModelSpec) {
        val store = localModelStore ?: return
        if (store.isInstalled(spec)) return
        if (store.stateOf(spec) is com.novelreader.core.model.ModelState.Downloading) return
        downloadModel(spec, allowMetered = false)
    }

    fun downloadModel(
        spec: com.novelreader.core.model.LocalModelSpec,
        allowMetered: Boolean,
    ) {
        val store = localModelStore ?: return
        viewModelScope.launch {
            val result = store.download(spec, allowMetered)
            result.onFailure { e ->
                val message = e.message ?: "下载失败"
                // 非 Wi-Fi 时先问一句，别替用户决定花掉一百多兆流量
                if (!allowMetered && message.contains("Wi-Fi")) {
                    _meteredConfirm.value = spec
                } else {
                    _modelMessage.value = message
                }
            }
        }
    }

    /** 用户在确认框里选了「仍然下载」 */
    fun confirmMeteredDownload() {
        val spec = _meteredConfirm.value ?: return
        _meteredConfirm.value = null
        downloadModel(spec, allowMetered = true)
    }

    fun deleteModel(spec: com.novelreader.core.model.LocalModelSpec) {
        localModelStore?.delete(spec)
    }

    // ==================== 模型自选（v1.8.7.4） ====================

    /** 每个用途下用户自己加的模型 */
    val customModels: StateFlow<Map<com.novelreader.core.model.ModelKind, List<com.novelreader.core.model.InstalledModel>>> =
        localModelStore?.customModels ?: MutableStateFlow(emptyMap())

    /** 每个用途当前选中的模型 id */
    val modelSelection: StateFlow<Map<com.novelreader.core.model.ModelKind, String>> =
        localModelStore?.selection ?: MutableStateFlow(emptyMap())

    /** 导入 / 下载自定义模型的进度提示 */
    val libraryBusy: StateFlow<String?> =
        localModelStore?.libraryBusy ?: MutableStateFlow(null)

    /** 某用途下所有可选项（内置已下载 + 自定义） */
    fun availableModels(kind: com.novelreader.core.model.ModelKind) =
        localModelStore?.available(kind) ?: emptyList()

    /** 当前生效的模型（设置页「当前使用：」那行）；null = 还没装 */
    fun currentModel(kind: com.novelreader.core.model.ModelKind) =
        localModelStore?.selectedModel(kind)

    fun selectModel(kind: com.novelreader.core.model.ModelKind, id: String) {
        localModelStore?.select(kind, id)
        _modelMessage.value = "已切换模型，下一次朗读 / 生成字幕时生效"
    }

    /**
     * 导入本地模型文件。
     *
     * 复制而不是记住 URI：SAF 的读权限在进程重启后就没了，
     * 而模型是要长期用的东西 —— 只记 URI 的表现是「今天能用，明天就加载失败」。
     */
    fun importModel(
        kind: com.novelreader.core.model.ModelKind,
        title: String,
        uris: List<android.net.Uri>,
    ) {
        val store = localModelStore ?: return
        viewModelScope.launch {
            store.importFiles(kind, title, uris)
                .onSuccess { _modelMessage.value = "已导入并切换到「$title」" }
                .onFailure { _modelMessage.value = "导入失败：${it.message ?: "文件读不出来"}" }
        }
    }

    /** 从仓库地址添加（走 hf-mirror 镜像） */
    fun addModelFromRepo(
        kind: com.novelreader.core.model.ModelKind,
        repo: String,
        title: String,
    ) {
        val store = localModelStore ?: return
        viewModelScope.launch {
            store.addFromRepo(kind, repo, title)
                .onSuccess { _modelMessage.value = "已下载并切换到「${title.ifBlank { repo }}」" }
                // 网络异常时 message 可能是 null，别让用户看到「添加失败：null」
                .onFailure {
                    _modelMessage.value = "添加失败：" + (it.message ?: "仓库不存在或网络不通")
                }
        }
    }

    fun deleteCustomModel(model: com.novelreader.core.model.InstalledModel) {
        localModelStore?.deleteCustom(model)
        _modelMessage.value = "已删除「${model.title}」"
    }

    /**
     * 试听离线语音（v1.8.7.3）。
     *
     * 下完 131MB 之后如果听不出区别，用户没法判断值不值 —— 给一句固定的试听文本，
     * 走的是与阅读页完全相同的引擎与参数。
     */
    fun previewOfflineTts() {
        val controller = ttsController
        if (controller == null) {
            _modelMessage.value = "朗读引擎不可用"
            return
        }
        if (controller.speaking.value) {
            controller.stop()
            return
        }
        controller.speak(PREVIEW_TEXT)
    }

    // ===== 视频播放（v1.3.2.0） =====
    /** 进入播放页默认全屏 */
    private val _videoFullscreenDefault = MutableStateFlow(false)
    val videoFullscreenDefault: StateFlow<Boolean> = _videoFullscreenDefault.asStateFlow()

    /** 长按倍速档位（×10） */
    private val _videoLongPressSpeed = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_LONG_PRESS_SPEED)
    val videoLongPressSpeed: StateFlow<Int> = _videoLongPressSpeed.asStateFlow()

    /** 长按左侧快退开关（v1.8.3.0，默认开启） */
    private val _videoLongPressRewind = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_LONG_PRESS_REWIND)
    val videoLongPressRewind: StateFlow<Boolean> = _videoLongPressRewind.asStateFlow()

    /** 小说预加载章数（v1.8.3.0，0=关） */
    private val _novelPreloadChapters = MutableStateFlow(PreferencesManager.DEFAULT_NOVEL_PRELOAD_CHAPTERS)
    val novelPreloadChapters: StateFlow<Int> = _novelPreloadChapters.asStateFlow()

    /** 双击快进步长（秒） */
    private val _videoDoubleTapSeek = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_DOUBLE_TAP_SEEK)
    val videoDoubleTapSeek: StateFlow<Int> = _videoDoubleTapSeek.asStateFlow()

    /** 播完自动连播下一集 */
    private val _videoAutoNext = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_AUTO_NEXT)
    val videoAutoNext: StateFlow<Boolean> = _videoAutoNext.asStateFlow()

    /** 横屏全屏上下滑切换上下集（v1.4.7.0） */
    private val _videoVerticalSwipeSwitch = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_VERTICAL_SWIPE_SWITCH)
    val videoVerticalSwipeSwitch: StateFlow<Boolean> = _videoVerticalSwipeSwitch.asStateFlow()

    /** 竖屏 / 短视频上下滑切换上下集（v1.9.7.0，默认开启） */
    private val _videoPortraitSwipeSwitch =
        MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_PORTRAIT_SWIPE_SWITCH)
    val videoPortraitSwipeSwitch: StateFlow<Boolean> = _videoPortraitSwipeSwitch.asStateFlow()

    /** 小窗播放（PIP）开关（v1.5.1.0，默认关闭） */
    private val _videoPipEnabled = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_PIP_ENABLED)
    val videoPipEnabled: StateFlow<Boolean> = _videoPipEnabled.asStateFlow()

    /** 视频广告过滤（v1.9.6.0，默认开启） */
    private val _videoAdFilter = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_AD_FILTER)
    val videoAdFilter: StateFlow<Boolean> = _videoAdFilter.asStateFlow()

    /** 视频向后缓冲时长（秒，0 = 关闭；v1.8.4.0） */
    private val _videoBufferSeconds = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_BUFFER_SECONDS)
    val videoBufferSeconds: StateFlow<Int> = _videoBufferSeconds.asStateFlow()

    /** 默认清晰度偏好（0 = 自动；v1.8.4.0） */
    private val _videoQuality = MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_QUALITY)
    val videoQuality: StateFlow<Int> = _videoQuality.asStateFlow()

    /** 尾段预缓冲仅在 WiFi 下（v1.8.4.4，默认开启） */
    private val _videoPrefetchWifiOnly =
        MutableStateFlow(PreferencesManager.DEFAULT_VIDEO_PREFETCH_WIFI_ONLY)
    val videoPrefetchWifiOnly: StateFlow<Boolean> = _videoPrefetchWifiOnly.asStateFlow()

    init {
        observePrefs()
        observeWebDav()
    }

    private fun observeWebDav() {
        viewModelScope.launch {
            // 先读一次当前配置
            val url = preferencesManager.webdavUrlFlow.first()
            val username = preferencesManager.webdavUsernameFlow.first()
            val password = preferencesManager.webdavPasswordFlow.first()
            val path = preferencesManager.webdavPathFlow.first()
            _webdavConfig.value = WebDavConfig(url, username, password, path)
        }
    }

    private fun observePrefs() {
        viewModelScope.launch {
            preferencesManager.darkThemeModeFlow.collect {
                _darkThemeMode.value = it
                _darkTheme.value = it == PreferencesManager.THEME_MODE_DARK
            }
        }
        viewModelScope.launch {
            preferencesManager.novelFontSizeFlow.collect { _novelFontSize.value = it }
        }
        viewModelScope.launch {
            preferencesManager.novelBgIndexFlow.collect { _novelBgIndex.value = it }
        }
        viewModelScope.launch {
            preferencesManager.novelPageTypeFlow.collect { _novelPageType.value = it }
        }
        // 自动翻页倍速（A5）：与阅读页共用偏好键，设置页只做镜像
        viewModelScope.launch {
            preferencesManager.novelAutoPageSpeedFlow.collect { _autoPageSpeed.value = it }
        }
        // 动态取色（C1）
        viewModelScope.launch {
            preferencesManager.themeSeedColorFlow.collect { _themeSeedColor.value = it }
        }
        viewModelScope.launch {
            preferencesManager.themeStyleFlow.collect { _themeStyle.value = it }
        }
        viewModelScope.launch {
            preferencesManager.pdfNightInvertFlow.collect { _pdfNightInvert.value = it }
        }
        viewModelScope.launch {
            preferencesManager.themeDynamicColorFlow.collect { _themeDynamicColor.value = it }
        }
        viewModelScope.launch {
            // D30：追更提醒开关与间隔
            preferencesManager.followEnabledFlow.collect { _followEnabled.value = it }
        }
        viewModelScope.launch {
            preferencesManager.followIntervalHoursFlow.collect { _followIntervalHours.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicPageModeFlow.collect { _comicPageMode.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicPreloadCountFlow.collect { _comicPreloadCount.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicPreloadScreensFlow.collect { _comicPreloadScreens.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicPreloadWifiOnlyFlow.collect { _comicPreloadWifiOnly.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicEdgeGestureFlow.collect { _comicEdgeGesture.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicPagesPerScreenFlow.collect { _comicPagesPerScreen.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicReaderBgFlow.collect { _comicReaderBg.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicPageGapFlow.collect { _comicPageGap.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicImageScaleFlow.collect { _comicImageScale.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicBrightnessFlow.collect { _comicBrightness.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicShowPageNumberFlow.collect { _comicShowPageNumber.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicShowClockFlow.collect { _comicShowClock.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicShowSystemBarFlow.collect { _comicShowSystemBar.value = it }
        }
        viewModelScope.launch {
            preferencesManager.searchConcurrencyFlow.collect { _searchConcurrency.value = it }
        }
        viewModelScope.launch {
            preferencesManager.searchSiteLimitFlow.collect { _searchSiteLimit.value = it }
        }
        viewModelScope.launch {
            preferencesManager.tagSearchConcurrencyFlow.collect {
                _tagSearchConcurrency.value = it
            }
        }
        viewModelScope.launch {
            preferencesManager.tagSingleSearchSourcesFlow.collect {
                _tagSingleSearchSources.value = it
            }
        }
        viewModelScope.launch {
            preferencesManager.videoFullscreenDefaultFlow.collect { _videoFullscreenDefault.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoLongPressSpeedFlow.collect { _videoLongPressSpeed.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoLongPressRewindFlow.collect { _videoLongPressRewind.value = it }
        }
        viewModelScope.launch {
            preferencesManager.novelPreloadChaptersFlow.collect { _novelPreloadChapters.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoDoubleTapSeekFlow.collect { _videoDoubleTapSeek.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoAutoNextFlow.collect { _videoAutoNext.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoVerticalSwipeSwitchFlow.collect { _videoVerticalSwipeSwitch.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoPortraitSwipeSwitchFlow.collect { _videoPortraitSwipeSwitch.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoPipEnabledFlow.collect { _videoPipEnabled.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoAdFilterFlow.collect { _videoAdFilter.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoBufferSecondsFlow.collect { _videoBufferSeconds.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoQualityFlow.collect { _videoQuality.value = it }
        }
        viewModelScope.launch {
            preferencesManager.videoPrefetchWifiOnlyFlow.collect { _videoPrefetchWifiOnly.value = it }
        }
        viewModelScope.launch {
            preferencesManager.hideAdultFlow.collect { _hideAdult.value = it }
        }
        viewModelScope.launch {
            preferencesManager.novelShelfPromptFlow.collect { _novelShelfPrompt.value = it }
        }
        viewModelScope.launch {
            preferencesManager.comicShelfPromptFlow.collect { _comicShelfPrompt.value = it }
        }
        viewModelScope.launch {
            preferencesManager.bookshelfShowReadTimeFlow.collect { _bookshelfShowReadTime.value = it }
        }
        viewModelScope.launch {
            preferencesManager.searchLongPressShelfFlow.collect { _searchLongPressShelf.value = it }
        }
        viewModelScope.launch {
            preferencesManager.rssEntryBelowFlow.collect { _rssEntryBelow.value = it }
        }
        viewModelScope.launch {
            preferencesManager.visualTaggingFlow.collect { _visualTagging.value = it }
        }
        // 离线语音 / 字幕识别（v1.8.7.3）
        viewModelScope.launch {
            preferencesManager.offlineTtsFlow.collect { _offlineTts.value = it }
        }
        viewModelScope.launch {
            preferencesManager.subtitleAsrFlow.collect { _subtitleAsr.value = it }
        }
        // 搜索结果展示（v1.8.6.0 待办 #26）：四个模块独立记忆
        viewModelScope.launch {
            preferencesManager.searchGridNovelFlow.collect { _searchGridNovel.value = it }
        }
        viewModelScope.launch {
            preferencesManager.searchGridComicFlow.collect { _searchGridComic.value = it }
        }
        viewModelScope.launch {
            preferencesManager.searchGridVideoFlow.collect { _searchGridVideo.value = it }
        }
        viewModelScope.launch {
            preferencesManager.searchGridRssFlow.collect { _searchGridRss.value = it }
        }
        // 标签搜索结果布局（v1.8.7.1）：没设置过时按视频口径显示宫格
        viewModelScope.launch {
            preferencesManager.searchGridTagFlow.collect { _searchGridTag.value = it ?: true }
        }
        // 宫格列数（v1.8.7.5）：标签搜索与普通搜索共用
        viewModelScope.launch {
            preferencesManager.searchGridColumnsFlow.collect { _gridColumns.value = it }
        }
    }

    /** 切换「隐藏成人内容」开关 */
    fun setHideAdult(value: Boolean) {
        viewModelScope.launch { preferencesManager.setHideAdult(value) }
    }

    /** 切换 RSS 订阅入口位置（v1.8.6.0 待办 #24） */
    fun setRssEntryBelow(value: Boolean) {
        viewModelScope.launch { preferencesManager.setRssEntryBelow(value) }
    }

    /** 开关视觉模型（WD14）打标（v1.8.7.2，默认关） */
    fun setVisualTagging(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVisualTagging(value) }
    }

    /** 切换小说搜索结果宫格展示（v1.8.6.0 待办 #26） */
    fun setSearchGridNovel(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSearchGridNovel(value) }
    }

    /** 切换漫画搜索结果宫格展示（v1.8.6.0 待办 #26） */
    fun setSearchGridComic(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSearchGridComic(value) }
    }

    /** 切换视频搜索结果宫格展示（v1.8.6.0 待办 #26） */
    fun setSearchGridVideo(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSearchGridVideo(value) }
    }

    /** 切换订阅（期刊检索）结果宫格展示（v1.8.6.0 待办 #26） */
    fun setSearchGridRss(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSearchGridRss(value) }
    }

    /** 切换标签搜索结果宫格展示（v1.8.7.1） */
    fun setSearchGridTag(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSearchGridTag(value) }
    }

    /** 设置宫格列数（v1.8.7.5）：0 = 自适应，2~5 = 固定 */
    fun setGridColumns(value: Int) {
        viewModelScope.launch { preferencesManager.setSearchGridColumns(value) }
    }

    fun setDarkTheme(value: Boolean) {
        viewModelScope.launch {
            preferencesManager.setDarkThemeMode(
                if (value) PreferencesManager.THEME_MODE_DARK else PreferencesManager.THEME_MODE_LIGHT
            )
        }
    }

    /** 设置深色模式：0=关闭 1=开启 2=跟随系统 */
    fun setDarkThemeMode(value: Int) {
        viewModelScope.launch { preferencesManager.setDarkThemeMode(value) }
    }

    fun setNovelFontSize(value: Float) {
        viewModelScope.launch { preferencesManager.setNovelFontSize(value) }
    }

    fun setNovelBgIndex(value: Int) {
        viewModelScope.launch { preferencesManager.setNovelBgIndex(value) }
    }

    /** 小说翻页方式（v1.8.7.9，待办 #31）：写回统一偏好键，阅读页菜单同步生效 */
    fun setNovelPageType(value: Int) {
        viewModelScope.launch { preferencesManager.setNovelPageType(value) }
    }

    /** 自动翻页倍速（A5）：写回偏好键，阅读页菜单 / 阅读页计时同步生效 */
    fun setAutoPageSpeed(value: Float) {
        viewModelScope.launch { preferencesManager.setNovelAutoPageSpeed(value) }
    }

    fun setComicPageMode(value: Int) {
        viewModelScope.launch { preferencesManager.setComicPageMode(value) }
    }

    fun setComicPreloadCount(value: Int) {
        viewModelScope.launch { preferencesManager.setComicPreloadCount(value) }
    }

    fun setComicPreloadScreens(value: Int) {
        viewModelScope.launch { preferencesManager.setComicPreloadScreens(value) }
    }

    fun setComicPreloadWifiOnly(value: Boolean) {
        viewModelScope.launch { preferencesManager.setComicPreloadWifiOnly(value) }
    }

    fun setComicEdgeGesture(value: Boolean) {
        viewModelScope.launch { preferencesManager.setComicEdgeGesture(value) }
    }

    fun setComicPagesPerScreen(value: Int) {
        viewModelScope.launch { preferencesManager.setComicPagesPerScreen(value) }
    }

    fun setComicReaderBg(value: Int) {
        viewModelScope.launch { preferencesManager.setComicReaderBg(value) }
    }

    fun setComicPageGap(value: Int) {
        viewModelScope.launch { preferencesManager.setComicPageGap(value) }
    }

    fun setComicImageScale(value: Int) {
        viewModelScope.launch { preferencesManager.setComicImageScale(value) }
    }

    fun setComicBrightness(value: Float) {
        viewModelScope.launch { preferencesManager.setComicBrightness(value) }
    }

    fun setComicShowPageNumber(value: Boolean) {
        viewModelScope.launch { preferencesManager.setComicShowPageNumber(value) }
    }

    fun setComicShowClock(value: Boolean) {
        viewModelScope.launch { preferencesManager.setComicShowClock(value) }
    }

    fun setComicShowSystemBar(value: Boolean) {
        viewModelScope.launch { preferencesManager.setComicShowSystemBar(value) }
    }

    fun setSearchConcurrency(value: Int) {
        viewModelScope.launch { preferencesManager.setSearchConcurrency(value) }
    }

    /** 同站点搜索源上限（v1.9.4.0），下一次搜索生效 */
    fun setSearchSiteLimit(value: Int) {
        viewModelScope.launch { preferencesManager.setSearchSiteLimit(value) }
    }

    /** 标签搜索并发（v1.8.8.4）：下一次标签搜索生效 */
    fun setTagSearchConcurrency(value: Int) {
        viewModelScope.launch { preferencesManager.setTagSearchConcurrency(value) }
    }

    /**
     * 单标签搜索源数（v1.9.2.1）：0 = 全部可搜索源。
     *
     * 改完不需要手动清缓存 —— 快照里记了当时用的值，
     * `TagRepository.tags()` 比对不上会自己重建一次标签池。
     */
    fun setTagSingleSearchSources(value: Int) {
        viewModelScope.launch { preferencesManager.setTagSingleSearchSources(value) }
    }

    // ===== 视频播放（v1.3.2.0） =====
    fun setVideoFullscreenDefault(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoFullscreenDefault(value) }
    }

    fun setVideoLongPressSpeed(value: Int) {
        viewModelScope.launch { preferencesManager.setVideoLongPressSpeed(value) }
    }

    /** 长按左侧快退开关（v1.8.3.0） */
    fun setVideoLongPressRewind(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoLongPressRewind(value) }
    }

    /** 小说预加载章数（v1.8.3.0，0=关） */
    fun setNovelPreloadChapters(value: Int) {
        viewModelScope.launch { preferencesManager.setNovelPreloadChapters(value) }
    }

    /** 小说「未加入书架」提示开关（v1.8.3.0） */
    fun setNovelShelfPrompt(value: Boolean) {
        viewModelScope.launch { preferencesManager.setNovelShelfPrompt(value) }
    }

    /** 漫画「未加入书架」提示开关（v1.8.3.0） */
    fun setComicShelfPrompt(value: Boolean) {
        viewModelScope.launch { preferencesManager.setComicShelfPrompt(value) }
    }

    /** 书架「已阅读时长」显示开关（v1.9.7.9） */
    fun setBookshelfShowReadTime(value: Boolean) {
        viewModelScope.launch { preferencesManager.setBookshelfShowReadTime(value) }
    }

    /** 搜索结果长按加入书架开关（v1.8.3.0 待办 #14） */
    fun setSearchLongPressShelf(value: Boolean) {
        viewModelScope.launch { preferencesManager.setSearchLongPressShelf(value) }
    }

    fun setVideoDoubleTapSeek(value: Int) {
        viewModelScope.launch { preferencesManager.setVideoDoubleTapSeek(value) }
    }

    fun setVideoAutoNext(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoAutoNext(value) }
    }

    fun setVideoVerticalSwipeSwitch(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoVerticalSwipeSwitch(value) }
    }

    /** 竖屏 / 短视频上下滑切换上下集（v1.9.7.0） */
    fun setVideoPortraitSwipeSwitch(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoPortraitSwipeSwitch(value) }
    }

    fun setVideoPipEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoPipEnabled(value) }
    }

    /** 视频广告过滤开关（v1.9.6.0） */
    fun setVideoAdFilter(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoAdFilter(value) }
    }

    /** 视频预缓存时长（秒，0 = 关闭；v1.8.4.0） */
    fun setVideoBufferSeconds(value: Int) {
        viewModelScope.launch { preferencesManager.setVideoBufferSeconds(value) }
    }

    /** 默认清晰度偏好（0 = 自动；v1.8.4.0） */
    fun setVideoQuality(height: Int) {
        viewModelScope.launch { preferencesManager.setVideoQuality(height) }
    }

    /** 尾段预缓冲仅在 WiFi 下（v1.8.4.4） */
    fun setVideoPrefetchWifiOnly(value: Boolean) {
        viewModelScope.launch { preferencesManager.setVideoPrefetchWifiOnly(value) }
    }

    /** 试听是否正在播放（按钮文案在「试听」/「停止」之间切换） */
    val ttsSpeaking: StateFlow<Boolean> =
        ttsController?.speaking ?: MutableStateFlow(false)

    private companion object {
        /**
         * 试听文本刻意包含数字与多音字：这两类读法最考验模型的文本前端
         * （规则 fst 没生效时「2024」会念成「二零二四」）。
         */
        const val PREVIEW_TEXT = "离线语音试听，二〇二四年十月二十一日，天气不错。"
    }
}

/** 标签导入的三个阶段（v1.8.3.0 待办 #17） */
enum class TagImportPhase(val label: String) {
    DOWNLOAD("下载打标表"),
    PARSE("解析打标表"),
    WRITE("写入标签库"),
}

/**
 * 标签导入进度快照。
 *
 * @param fraction 总进度 0..1（三段加权：下载 55%、解析 5%、写库 40%）
 * @param detail 明细文案，如「3.2 MB / 12.4 MB」「漫画 12000 / 24000」
 * @param cancelable 当前是否允许取消（写库阶段不允许，避免留下半截数据）
 */
data class TagImportProgress(
    val phase: TagImportPhase,
    val fraction: Float,
    val detail: String = "",
    val cancelable: Boolean = true,
    /** 服务器没给 Content-Length（分块传输）时为 true：只能显示已下载量，算不出百分比 */
    val indeterminate: Boolean = false,
)

/** 下载段占总进度的比重 */
private const val TAG_IMPORT_DOWNLOAD_WEIGHT = 0.55f

/** 写库段的起点（下载 + 解析之后） */
private const val TAG_IMPORT_WRITE_BASE = 0.60f

/** 写库段占总进度的比重 */
private const val TAG_IMPORT_WRITE_WEIGHT = 0.40f

/**
 * 只数不缓的计数流（v1.8.3.0 待办 #20）。
 *
 * 流式导出完想告诉用户「写了多少 KB」，但写的是 SAF 的 OutputStream，
 * 没法事后问长度 —— 顺手在写出路径上记一笔。不覆盖 `write(byte[],off,len)` 的
 * 默认实现，让 BufferedOutputStream 的整块写也能被统计到。
 */
private class CountingOutputStream(
    private val delegate: java.io.OutputStream,
) : java.io.OutputStream() {

    var count: Long = 0L
        private set

    override fun write(b: Int) {
        delegate.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        count += len
    }

    override fun flush() = delegate.flush()

    override fun close() = delegate.close()
}
