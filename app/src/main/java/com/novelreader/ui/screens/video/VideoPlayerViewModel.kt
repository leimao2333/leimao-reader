package com.novelreader.ui.screens.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.novelreader.core.media.MediaHostPool
import com.novelreader.core.media.MediaMirrorResolver
import com.novelreader.core.media.NextEpisodePrefetcher
import com.novelreader.core.media.NextPrefetchPolicy
import com.novelreader.core.media.PlayPageResolver
import com.novelreader.core.media.VideoAdFilter
import com.novelreader.core.media.VideoMediaCache
import com.novelreader.core.network.HttpClient
import com.novelreader.core.preferences.PreferencesManager
import com.novelreader.core.util.LineSwitch
import com.novelreader.core.util.VideoLineMemory
import com.novelreader.core.util.VideoQualityTag
import com.novelreader.data.cache.VideoPrefetchCache
import com.novelreader.domain.model.ChapterItem
import com.novelreader.domain.model.ChapterLine
import com.novelreader.domain.model.SourceType
import com.novelreader.domain.repository.ContentRepository
import com.novelreader.domain.repository.ProgressRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.novelreader.domain.model.MediaItem as NovelMediaItem

/**
 * 播放器实时状态（供自定义控制层订阅）。
 */
data class VideoPlaybackState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** 常规倍速（用户选择） */
    val speed: Float = 1f,
    /** 长按加速中的倍速；0 表示未加速 */
    val boostSpeed: Float = 0f,
    /** 长按方向：+1 快进，-1 快退，0 无 */
    val boostDirection: Int = 0,
)

/**
 * 清晰度档位（v1.3.9.0）。
 *
 * 仅从多码率 HLS master playlist 提取，按视频轨道分辨率高度去重。
 */
data class QualityTrack(
    val height: Int,
    val label: String,
)

/**
 * 播放器相关用户偏好（DataStore 映射，供 UI 直接读取）。
 */
data class VideoPrefs(
    val fullscreenDefault: Boolean = false,
    val longPressSpeed: Float = 3f,
    val doubleTapSeekSec: Int = 10,
    val savedSpeed: Float = 1f,
    val autoNext: Boolean = false,
    /** 横屏全屏上下滑切换上下集（v1.4.7.0） */
    val verticalSwipeSwitch: Boolean = true,
    /** 竖屏 / 短视频上下滑切换上下集（v1.9.7.0，默认开启） */
    val portraitSwipeSwitch: Boolean = true,
    /** 小窗播放（PIP）开关（v1.5.1.0，默认关闭） */
    val pipEnabled: Boolean = false,
    /** 预加载集数（向后预取接下来 N 集，默认 3；v1.6.0.0） */
    val prefetchAhead: Int = 3,
    /** 长按左侧是否快退（v1.8.3.0，默认开启；关闭后左右长按都变成快进） */
    val longPressRewind: Boolean = true,
    /** 向后缓冲时长（秒，0 = 关闭；v1.8.4.0） */
    val bufferSeconds: Int = 120,
    /** 默认清晰度偏好（0 = 自动，其余为期望高度；v1.8.4.0） */
    val qualityHeight: Int = 0,
    /** 尾段预缓冲是否只在 WiFi 下做（v1.8.4.4，默认开启） */
    val prefetchWifiOnly: Boolean = true,
    /** 是否已完成首次读取（UI 依据此判断能否应用"默认全屏"） */
    val loaded: Boolean = false,
)

/**
 * 视频播放 ViewModel。
 *
 * 管理 Media3 ExoPlayer 实例、播放状态、视频目录与进度，
 * 并为 v1.3.2.0 的播放器交互（全屏 / 长按倍速 / 手势 / 连播）提供状态来源。
 */
@UnstableApi
class VideoPlayerViewModel(
    private val contentRepository: ContentRepository,
    private val progressRepository: ProgressRepository,
    private val preferencesManager: PreferencesManager,
    private val videoPrefetchCache: VideoPrefetchCache,
    /**
     * 「当前是否 WiFi」探测（v1.8.4.4，尾段预缓冲的「仅 WiFi」限制用）。
     *
     * ViewModel 里拿不到 Context，所以由注入方（AppNavHost）传一个探测函数进来。
     * 默认恒为 true：不注入时行为等同于「不限制网络」，与 v1.8.4.3 一致，
     * 不会因为漏注入就悄悄把功能关掉。
     */
    private val wifiProbe: () -> Boolean = { true },
    /**
     * AI 字幕生成器（v1.8.7.3，待办 #10）。
     *
     * 不注入时「AI 生成字幕」入口完全不出现 —— 与「设置里关掉」表现一致，
     * 不会因为漏注入而露出一个点了没反应的按钮。
     */
    private val aiSubtitleGenerator: com.novelreader.core.asr.AiSubtitleGenerator? = null,
    /** 本地模型状态（v1.8.7.3）：判断字幕模型是否已下载 */
    private val localModelStore: com.novelreader.core.model.LocalModelStore? = null,
) : ViewModel() {

    /** ExoPlayer 实例（由 UI 层绑定到 PlayerView） */
    var player: ExoPlayer? = null
        private set
    private var playerListener: Player.Listener? = null

    /**
     * 当前视频的画面宽高比（宽 / 高），未知时按 16:9（v1.9.6.3）。
     *
     * 窗口态播放区此前**固定 16:9**：竖屏内容（9:16）塞进去后只剩中间窄窄一条，
     * 两侧大片黑边，而播放器上下又是页面的浅色底 —— 观感就是「一块白色背景里
     * 嵌了个小视频」。拿到真实比例后由 UI 按内容比例决定窗口高度。
     */
    private val _videoAspect = MutableStateFlow(16f / 9f)
    val videoAspect: StateFlow<Float> = _videoAspect.asStateFlow()

    private val _state = MutableStateFlow(VideoPlaybackState())
    val state: StateFlow<VideoPlaybackState> = _state.asStateFlow()

    private val _prefs = MutableStateFlow(VideoPrefs())
    val prefs: StateFlow<VideoPrefs> = _prefs.asStateFlow()

    /** 当前视频地址 */
    private val _videoUrl = MutableStateFlow<String?>(null)
    val videoUrl: StateFlow<String?> = _videoUrl.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _episodes = MutableStateFlow<List<ChapterItem>>(emptyList())
    val episodes: StateFlow<List<ChapterItem>> = _episodes.asStateFlow()

    // ==================== 换源（多线路，v1.3.6.0） ====================

    /** 全部线路（按集数降序，第 0 条为默认） */
    private val _lines = MutableStateFlow<List<ChapterLine>>(emptyList())
    val lines: StateFlow<List<ChapterLine>> = _lines.asStateFlow()

    /** 当前线路下标 */
    private val _currentLineIndex = MutableStateFlow(0)
    val currentLineIndex: StateFlow<Int> = _currentLineIndex.asStateFlow()

    /**
     * 线路测速结果：线路下标 → 延迟毫秒。
     *
     * `null` 表示这条线路**不可达**（超时 / 非 2xx），UI 显示「-」。
     * 未测过的下标不出现在 map 里。
     */
    private val _lineSpeeds = MutableStateFlow<Map<Int, Long?>>(emptyMap())
    val lineSpeeds: StateFlow<Map<Int, Long?>> = _lineSpeeds.asStateFlow()

    /** 是否正在测速（UI 禁用按钮 + 显示进度） */
    private val _speedTesting = MutableStateFlow(false)
    val speedTesting: StateFlow<Boolean> = _speedTesting.asStateFlow()

    // ==================== 记住上次用的源 + 自动优先有效源（v1.6.9.0） ====================

    /**
     * 记忆里的线路落在当前线路表的哪个下标（UI 在换源列表上打「上次」角标）。
     *
     * `null` = 这部片子还没有记忆 / 线路表还没加载出来。
     */
    private val _rememberedLineIndex = MutableStateFlow<Int?>(null)
    val rememberedLineIndex: StateFlow<Int?> = _rememberedLineIndex.asStateFlow()

    /**
     * 全部线路记忆：key = `sourceId\u0001itemId`。
     *
     * 纯逻辑（序列化 / 按名字解析下标 / 裁剪）在 [VideoLineMemory]；这里只做读写。
     */
    private var lineMemory: Map<String, VideoLineMemory.Entry> = emptyMap()

    /**
     * 本次会话里已确认播不通的线路下标（自动换源时每条最多试一次，
     * 否则两条坏线路之间会来回弹）。
     */
    private val failedLines = mutableSetOf<Int>()

    /** 自动起播选线 / 纠错任务（重新进片时取消上一次） */
    private var lineProbeJob: Job? = null

    /**
     * 探测纠线刚切走时，给「上一条线路迟到的播放错误」一次豁免（v1.6.9.0）。
     *
     * 场景：进入播放页时先按导航传进来的线路起播，随后探测发现它不通、切到另一条 ——
     * 旧线路那条 load 的错误回调可能晚一步才到。不豁免的话会出现
     * 「已经切到好线路了，却又被那条死线路的错误带着往回切」。
     * 豁免只给一次，且在新线路真正 READY 后立刻撤销。
     */
    private var staleErrorGrace = false

    /** 当前选集标题 */
    private val _episodeTitle = MutableStateFlow("")
    val episodeTitle: StateFlow<String> = _episodeTitle.asStateFlow()

    /** 当前选集的 url（用于在选集列表中高亮） */
    private val _currentEpisodeUrl = MutableStateFlow("")
    val currentEpisodeUrl: StateFlow<String> = _currentEpisodeUrl.asStateFlow()

    /** 一次性提示（Toast 语义） */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 清晰度（视频轨道）列表，来自 HLS master playlist 的多码率 variant（v1.3.9.0） */
    private val _qualityTracks = MutableStateFlow<List<QualityTrack>>(emptyList())
    val qualityTracks: StateFlow<List<QualityTrack>> = _qualityTracks.asStateFlow()

    /** 当前播放的清晰度（null = 自动） */
    private val _selectedQuality = MutableStateFlow<QualityTrack?>(null)
    val selectedQuality: StateFlow<QualityTrack?> = _selectedQuality.asStateFlow()

    // ==================== 外挂字幕（v1.4.6.0） ====================

    /** 当前加载的字幕文件（本地 SAF Uri），null = 未加载 */
    private val _subtitleUri = MutableStateFlow<Uri?>(null)
    val subtitleUri: StateFlow<Uri?> = _subtitleUri.asStateFlow()

    /** 字幕是否开启（false = 加载但关闭显示） */
    private val _subtitleEnabled = MutableStateFlow(true)
    val subtitleEnabled: StateFlow<Boolean> = _subtitleEnabled.asStateFlow()

    /** 字幕文件名（仅用于展示） */
    private val _subtitleName = MutableStateFlow<String?>(null)
    val subtitleName: StateFlow<String?> = _subtitleName.asStateFlow()

    // ==================== AI 字幕（v1.8.7.3，待办 #10） ====================

    /**
     * 「AI 生成字幕」入口是否出现。
     *
     * 三个条件缺一不可：设置里开了字幕识别、模型已下载、生成器已注入。
     * 由 [init] 里的 combine 持续维护 —— 用户在设置页下完模型再回来，
     * 不用重进播放页入口就会自己出现。
     */
    private val _aiSubtitleAvailable = MutableStateFlow(false)
    val aiSubtitleAvailable: StateFlow<Boolean> = _aiSubtitleAvailable.asStateFlow()

    /** 是否正在生成（菜单里换成「取消生成」） */
    private val _aiSubtitleBusy = MutableStateFlow(false)
    val aiSubtitleBusy: StateFlow<Boolean> = _aiSubtitleBusy.asStateFlow()

    /** 生成进度 0f~1f（总时长未知时恒为 0，靠文案给反馈） */
    private val _aiSubtitleProgress = MutableStateFlow(0f)
    val aiSubtitleProgress: StateFlow<Float> = _aiSubtitleProgress.asStateFlow()

    /** 进度文案（「正在识别… 42%」/「音轨 45分3秒，开始识别…」） */
    private val _aiSubtitleStatus = MutableStateFlow("")
    val aiSubtitleStatus: StateFlow<String> = _aiSubtitleStatus.asStateFlow()

    private var aiSubtitleJob: Job? = null

    private var currentItem: NovelMediaItem? = null
    private var currentEpisode: ChapterItem? = null
    private var tickerJob: Job? = null
    private var boostJob: Job? = null

    /** 预取任务（切集时取消，避免旧集预取覆盖新集） */
    private var prefetchJob: Job? = null

    /**
     * 下一集播放地址预缓存：episode.url → (videoUrl, headers)。切集命中时秒起，无需再等解析。
     * v1.6.0.0：保留内存映射用于会话内秒命中；解析结果同时落盘（[videoPrefetchCache]），
     * 下次进入播放页 / 冷启动可从磁盘热起来。
     */
    private val prefetchCache = mutableMapOf<String, Pair<String, Map<String, String>>>()

    /** 当前正在看的视频条目（用于构造预取 key：sourceId + itemId + lineIndex + episode.index） */
    private var prefetchKeyPrefix: String = ""

    /**
     * 尾段预缓冲下一集的任务（v1.8.4.3）。
     *
     * 和上面的 [prefetchJob] 不是一回事：那个只解析**播放地址**（几百字节），
     * 这个是把下一集开头的几个分片真的下到磁盘缓存里，切过去时起播不用等。
     */
    private var nextEpisodePrefetchJob: Job? = null

    /** 已经为哪一集触发过尾段预缓冲（同一集只触发一次，避免每 400ms 重复下） */
    private var nextPrefetchedFor: String? = null

    /** 缓存最近一次播放的地址与请求头（外挂字幕重载时复用） */
    private var lastVideoUrl: String? = null
    private var lastVideoHeaders: Map<String, String> = emptyMap()

    /**
     * TLS 握手失败时，已对哪个 https 地址做过一次明文（http）降级重试（v1.9.5.1）。
     *
     * 每集 / 每条线路在 [loadEpisode] 里重置，避免同一个死地址无限重试。
     */
    private var httpFallbackFor: String? = null

    /**
     * 已对哪些地址做过「播放页嗅探」（v1.9.5.1）。
     *
     * 只在播放失败时触发，按 URL 去重，保证最多补救一次：
     * 嗅探 → 重播 → 若再失败就直接走换源 / 报错，不会来回死循环。
     */
    private val playPageTried = mutableSetOf<String>()

    /**
     * 已对哪些地址做过「同源 CDN 镜像」尝试（v1.9.5.5）。
     *
     * 采集站的播放域名到期被停放时，同一路径往往还挂在同源其它 CDN 上。
     * 同样按 URL 去重：镜像重播再失败就不再镜像，避免在两个域名之间来回跳。
     */
    private val mirrorTried = mutableSetOf<String>()

    /**
     * 「原地址 → 已确认可用的镜像地址」（v1.9.5.6）。
     *
     * 同一集重播（退出再进、拖动后重载）时直接走镜像，不必再等一次失败 + 探测。
     */
    private val mirrorCache = mutableMapOf<String, String>()

    /** 常规倍速（长按加速结束后恢复到此值） */
    private var normalSpeed: Float = 1f

    /**
     * 当前这一集是否已经按「默认清晰度」自动锁过轨（v1.8.4.0）。
     *
     * 换集 / 换源要复位：轨道覆盖绑定在具体的 TrackGroup 上，新一集是新的组，
     * 旧的覆盖自然失效，得重新锁一次。
     */
    private var qualityAppliedForMedia: Boolean = false

    init {
        // 广告过滤播报（v1.9.6.0）：真正的过滤发生在数据源的下载线程，
        // 这里只负责把结果说给用户听一句，让他知道「刚才少看了几十秒广告」。
        viewModelScope.launch {
            VideoAdFilter.events.collect { report ->
                val seconds = report.removedSeconds
                _message.value = if (seconds > 0) {
                    "已跳过 ${report.removedSegments} 个广告片段（约 ${seconds} 秒）"
                } else {
                    "已跳过 ${report.removedSegments} 个广告片段"
                }
            }
        }

        // AI 字幕入口可见性（v1.8.7.3）：设置开关 + 模型已下载，两个都要满足
        viewModelScope.launch {
            val store = localModelStore
            if (aiSubtitleGenerator == null || store == null) {
                _aiSubtitleAvailable.value = false
                return@launch
            }
            combine(
                preferencesManager.subtitleAsrFlow,
                store.selection,
                store.customModels,
                store.states,
            ) { enabled, _, _, _ ->
                // 只要「设置开着」且「当前选中的模型可用」就露出入口 ——
                // 选中项可能是内置模型，也可能是用户自己导入的
                enabled && store.activeDir(com.novelreader.core.model.ModelKind.ASR) != null
            }.collect { _aiSubtitleAvailable.value = it }
        }

        viewModelScope.launch {
            // 线路记忆（v1.6.9.0）：一次性读进内存，之后写穿回 DataStore。
            // 读失败当作「没有记忆」——这是体验优化，绝不该拖累播放。
            lineMemory = runCatching {
                VideoLineMemory.decode(preferencesManager.videoLineMemoryFlow.first())
            }.getOrDefault(emptyMap())

            // 先取一次真实设置（避免 UI 拿到默认值就把「默认全屏」用错）
            val loaded = VideoPrefs(
                fullscreenDefault = preferencesManager.videoFullscreenDefaultFlow.first(),
                longPressSpeed = preferencesManager.videoLongPressSpeedFlow.first() / 10f,
                doubleTapSeekSec = preferencesManager.videoDoubleTapSeekFlow.first(),
                savedSpeed = preferencesManager.videoSpeedFlow.first() / 100f,
                autoNext = preferencesManager.videoAutoNextFlow.first(),
                verticalSwipeSwitch = preferencesManager.videoVerticalSwipeSwitchFlow.first(),
                portraitSwipeSwitch = preferencesManager.videoPortraitSwipeSwitchFlow.first(),
                pipEnabled = preferencesManager.videoPipEnabledFlow.first(),
                prefetchAhead = preferencesManager.videoPrefetchAheadFlow.first(),
                longPressRewind = preferencesManager.videoLongPressRewindFlow.first(),
                bufferSeconds = preferencesManager.videoBufferSecondsFlow.first(),
                qualityHeight = preferencesManager.videoQualityFlow.first(),
                prefetchWifiOnly = preferencesManager.videoPrefetchWifiOnlyFlow.first(),
                loaded = true,
            )
            _prefs.value = loaded
            normalSpeed = loaded.savedSpeed.coerceIn(0.25f, 5f)
            player?.setPlaybackSpeed(normalSpeed)
            _state.update { it.copy(speed = normalSpeed) }

            // 之后持续跟随设置变化
            launch {
                preferencesManager.videoFullscreenDefaultFlow.collect { v ->
                    _prefs.update { it.copy(fullscreenDefault = v) }
                }
            }
            launch {
                preferencesManager.videoLongPressSpeedFlow.collect { v ->
                    _prefs.update { it.copy(longPressSpeed = v / 10f) }
                }
            }
            launch {
                preferencesManager.videoDoubleTapSeekFlow.collect { v ->
                    _prefs.update { it.copy(doubleTapSeekSec = v) }
                }
            }
            launch {
                preferencesManager.videoAutoNextFlow.collect { v ->
                    _prefs.update { it.copy(autoNext = v) }
                }
            }
            launch {
                preferencesManager.videoVerticalSwipeSwitchFlow.collect { v ->
                    _prefs.update { it.copy(verticalSwipeSwitch = v) }
                }
            }
            launch {
                preferencesManager.videoPortraitSwipeSwitchFlow.collect { v ->
                    _prefs.update { it.copy(portraitSwipeSwitch = v) }
                }
            }
            launch {
                preferencesManager.videoPipEnabledFlow.collect { v ->
                    _prefs.update { it.copy(pipEnabled = v) }
                }
            }
            launch {
                preferencesManager.videoPrefetchAheadFlow.collect { v ->
                    _prefs.update { it.copy(prefetchAhead = v) }
                }
            }
            launch {
                preferencesManager.videoLongPressRewindFlow.collect { v ->
                    _prefs.update { it.copy(longPressRewind = v) }
                }
            }
            launch {
                // 缓冲时长：播放器由 UI 层按此值热切换（见 VideoBufferControl）
                preferencesManager.videoBufferSecondsFlow.collect { v ->
                    _prefs.update { it.copy(bufferSeconds = v) }
                }
            }
            launch {
                // 清晰度偏好变化：重新按偏好挑一档（播放中改设置也能立刻生效）
                preferencesManager.videoQualityFlow.collect { v ->
                    _prefs.update { it.copy(qualityHeight = v) }
                    qualityAppliedForMedia = false
                    collectQualityTracks()
                }
            }
            launch {
                // 记忆倍速：仅在未处于长按加速时同步到播放器
                preferencesManager.videoSpeedFlow.collect { v ->
                    val speed = (v / 100f).coerceIn(0.25f, 5f)
                    normalSpeed = speed
                    if (_state.value.boostSpeed == 0f) player?.setPlaybackSpeed(speed)
                    _state.update { it.copy(speed = speed) }
                    _prefs.update { it.copy(savedSpeed = speed) }
                }
            }
        }
    }

    /**
     * 绑定 UI 层创建的 ExoPlayer（其生命周期由 Composable 管理）。
     */
    fun attachPlayer(player: ExoPlayer) {
        if (this.player === player && playerListener != null) return
        detachPlayer(this.player)
        this.player = player
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
                if (playbackState == Player.STATE_READY) staleErrorGrace = false
                if (playbackState == Player.STATE_ENDED) onEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                // v1.6.9.0：刚因探测纠线切走时，第一条错误多半来自被放弃的那条线路
                if (staleErrorGrace) {
                    staleErrorGrace = false
                    return
                }
                // v1.9.5.1：证书过期 / 自签 / 握手失败时，先在本线路上试一次明文兜底。
                // 采集站 CDN 的证书过期很常见，站点本身往往同时提供 http 分片。
                if (isTlsFailure(error) && tryPlainHttpFallback()) return
                // v1.9.5.1：地址其实是播放页 / 伪 m3u8 时，先嗅探一次就地救回来。
                // 这类源经常只有一条线路，自动换源没得换，必须在本线路上补救。
                Log.d(
                    "NRPlayUrl",
                    "onPlayerError url=$lastVideoUrl err=" +
                        generateSequence<Throwable>(error) { it.cause }
                            .joinToString(" | ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
                            .take(300),
                )
                if (isNotMediaError(error) && tryResolvePlayPage(error)) return
                // 这条路线的流挂了就自动换下一条没试过的（每条最多试一次）；
                // 全部试完才如实把错误抛给用户
                if (tryAutoSwitchOnError()) return
                _error.value = friendlyError(error)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val w = videoSize.width
                val h = videoSize.height
                if (w > 0 && h > 0) {
                    // 0.2~5 是兜底区间：个别源会先报异常尺寸（0 或未应用旋转的值），
                    // 超出范围的比例直接忽略，窗口维持上一次的合理值
                    _videoAspect.value = (w.toFloat() / h.toFloat()).coerceIn(0.2f, 5f)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                collectQualityTracks()
            }
        }
        playerListener = listener
        player.addListener(listener)
        player.setPlaybackSpeed(normalSpeed)
        startTicker()
    }

    /** 移除播放器监听并解除引用；播放器实例由 UI 层创建和释放。 */
    fun detachPlayer(player: ExoPlayer?) {
        if (player == null || this.player !== player) return
        playerListener?.let(player::removeListener)
        playerListener = null
        this.player = null
        tickerJob?.cancel()
        tickerJob = null
    }

    /**
     * 从当前轨道里提取视频清晰度档位（v1.3.9.0）。
     *
     * 仅当源是多码率（HLS master playlist 含多个视频 variant）时才有多个档位；
     * 大多数采集站只提供 1080p 单码率，此时列表为空，UI 不显示清晰度入口。
     */
    private fun collectQualityTracks() {
        val p = player ?: return
        val videoGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        // 只有多视频轨（含自动切换组）时才值得展示清晰度
        val formats = videoGroups.flatMap { group ->
            (0 until group.length).map { group.getTrackFormat(it) }
        }.filter { it.height != Format.NO_VALUE && it.height > 0 }

        if (formats.size <= 1) {
            _qualityTracks.value = emptyList()
            _selectedQuality.value = null
            return
        }

        val tracks = formats
            .distinctBy { it.height }
            .sortedByDescending { it.height }
            .map { QualityTrack(it.height, qualityLabel(it.height, it.bitrate)) }

        // 去重后若仍只有一档（多轨但同分辨率），也不展示
        if (tracks.size <= 1) {
            _qualityTracks.value = emptyList()
            _selectedQuality.value = null
            return
        }
        _qualityTracks.value = tracks

        // 自动模式：把当前已应用的轨道覆盖映射回档位；无显式覆盖则置 null（自动）
        val selector = p.trackSelectionParameters as? DefaultTrackSelector.Parameters
        val currentSelected = selector?.let { params ->
            val height = params.overrides.values
                .flatMap { it.trackIndices }
                .mapNotNull { idx ->
                    p.currentTracks.groups
                        .firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
                        ?.getTrackFormat(idx)?.height
                }
                .firstOrNull()
            tracks.firstOrNull { it.height == height }
        }
        _selectedQuality.value = currentSelected

        // 默认清晰度偏好（v1.8.4.0）：源给了多档、用户设了具体档位、且这一集还没锁过
        // → 挑最接近的一档锁上去。每集只自动锁一次，之后用户手动改的不再被覆盖。
        if (!qualityAppliedForMedia && currentSelected == null) {
            val preferred = _prefs.value.qualityHeight
            val target = VideoQualityTag.nearestHeight(tracks.map { it.height }, preferred)
            if (target != null) {
                qualityAppliedForMedia = true
                tracks.firstOrNull { it.height == target }?.let { applyQuality(it) }
            }
        }
    }

    /** 清晰度标签：`1080P` / `720P` / `480P`（带码率可选，暂只显示分辨率） */
    private fun qualityLabel(height: Int, bitrate: Int): String {
        val name = when {
            height >= 2160 -> "4K"
            height >= 1440 -> "2K"
            height >= 1080 -> "1080P"
            height >= 720 -> "720P"
            height >= 480 -> "480P"
            else -> "360P"
        }
        return name
    }

    /**
     * 切换到指定清晰度（按分辨率高度锁定对应视频轨道）。
     *
     * v1.8.4.0：手动选择会写回「默认清晰度」设置当记忆 —— 下次播放（包括别的片子）
     * 直接按这一档起播，不用每次都重新点。想回到跟随源就点「自动」([resetQuality])。
     */
    fun selectQuality(track: QualityTrack) {
        applyQuality(track)
        qualityAppliedForMedia = true
        viewModelScope.launch {
            runCatching { preferencesManager.setVideoQuality(track.height) }
        }
    }

    /** 真正锁轨（不写设置），自动锁档与手动选择共用 */
    private fun applyQuality(track: QualityTrack) {
        val p = player ?: return
        val selector = p.trackSelectionParameters as? DefaultTrackSelector.Parameters ?: return
        val group = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return
        // 找到该分辨率对应的轨道下标
        val index = (0 until group.length).firstOrNull {
            group.getTrackFormat(it).height == track.height
        } ?: return
        p.trackSelectionParameters = selector.buildUpon()
            .setOverrideForType(
                TrackSelectionOverride(group.mediaTrackGroup, index),
            )
            .build()
        _selectedQuality.value = track
    }

    /** 恢复自动清晰度（清除轨道覆盖，并把偏好改回「自动」） */
    fun resetQuality() {
        val p = player ?: return
        val selector = p.trackSelectionParameters as? DefaultTrackSelector.Parameters ?: return
        p.trackSelectionParameters = selector.buildUpon()
            .clearOverrides()
            .build()
        _selectedQuality.value = null
        qualityAppliedForMedia = true
        viewModelScope.launch {
            runCatching { preferencesManager.setVideoQuality(0) }
        }
    }

    // ==================== 外挂字幕（v1.4.6.0） ====================

    /**
     * 根据当前字幕状态构建 MediaItem。
     *
     * 有字幕时用 [MediaItem.SubtitleConfiguration] 附加一条 side-loaded 文本轨道，
     * 由 Media3 在 prepare 时解析（支持 SRT / WebVTT）。字幕 URI 是本地 SAF 地址，
     * 走 `content://` scheme，DefaultDataSource 可直接读取。
     */
    private fun buildMediaItem(url: String): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
        val subUri = _subtitleUri.value
        if (subUri != null) {
            val mime = subtitleMimeType(subUri)
            val label = _subtitleName.value ?: "外挂字幕"
            val sub = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(mime)
                .setLanguage("und")
                .setLabel(label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(sub))
        }
        return builder.build()
    }

    /** 根据文件扩展名推断字幕 MIME 类型（srt → application/x-subrip，vtt → text/vtt） */
    private fun subtitleMimeType(uri: Uri): String {
        val path = uri.lastPathSegment?.lowercase() ?: return MimeTypes.APPLICATION_SUBRIP
        return when {
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    /**
     * 加载外挂字幕文件并立即生效（保留当前播放位置）。
     *
     * side-loaded 字幕必须在 MediaItem 里声明，所以需要重建媒体并重新 prepare。
     * 为不打断观看，先记下当前位置，重建后 seek 回去。
     */
    fun loadSubtitle(uri: Uri, name: String?) {
        val player = player ?: return
        val url = lastVideoUrl ?: run {
            _message.value = "请先播放视频"
            return
        }
        val position = player.currentPosition
        val wasPlaying = player.isPlaying

        _subtitleUri.value = uri
        _subtitleName.value = name
        _subtitleEnabled.value = true

        // 重建媒体（带字幕轨道）并从原位置续播
        val mediaItem = buildMediaItem(url)
        val mediaSourceFactory = DefaultMediaSourceFactory(
            com.novelreader.core.media.VideoMediaCache.dataSourceFactory(lastVideoHeaders),
        )
        player.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
        player.prepare()
        player.setPlaybackSpeed(normalSpeed)
        applySubtitleEnabled()
        if (position > 0) player.seekTo(position)
        if (wasPlaying) player.play()

        _message.value = "已加载字幕：${name ?: "外挂字幕"}"
    }

    /** 移除字幕（重建媒体，去掉字幕轨道，保留播放位置） */
    fun clearSubtitle() {
        val player = player ?: return
        val url = lastVideoUrl ?: return
        if (_subtitleUri.value == null) return
        val position = player.currentPosition
        val wasPlaying = player.isPlaying

        _subtitleUri.value = null
        _subtitleName.value = null
        _subtitleEnabled.value = false

        val mediaItem = buildMediaItem(url)
        val mediaSourceFactory = DefaultMediaSourceFactory(
            com.novelreader.core.media.VideoMediaCache.dataSourceFactory(lastVideoHeaders),
        )
        player.setMediaSource(mediaSourceFactory.createMediaSource(mediaItem))
        player.prepare()
        player.setPlaybackSpeed(normalSpeed)
        if (position > 0) player.seekTo(position)
        if (wasPlaying) player.play()

        _message.value = "已移除字幕"
    }

    /** 切换字幕显示开关（不重建媒体，仅切换文本轨道启用状态） */
    fun toggleSubtitle() {
        _subtitleEnabled.value = !_subtitleEnabled.value
        applySubtitleEnabled()
        _message.value = if (_subtitleEnabled.value) "字幕已开启" else "字幕已关闭"
    }

    /**
     * 应用字幕开关到播放器：启用时选中文本轨道，关闭时禁用。
     *
     * Media3 通过 [TrackSelectionParameters] 的 disabled track types 控制。
     * 关闭文本轨道类型即隐藏字幕；重新启用则恢复默认文本轨道选择。
     */
    private fun applySubtitleEnabled() {
        val p = player ?: return
        val enabled = _subtitleEnabled.value
        val params = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
        p.trackSelectionParameters = params
    }

    // ==================== AI 字幕生成（v1.8.7.3，待办 #10） ====================

    /**
     * 用离线模型给当前这一集生成字幕。
     *
     * 流程：解出音轨 → 分块识别 → 切成字幕条 → 落 SRT → 走已有的外挂字幕链路加载。
     * 复用外挂字幕链路意味着生成出来的字幕和用户手工加载的 srt 行为完全一致
     * （位置、开关、与播放进度同步都由 Media3 负责）。
     *
     * 再次调用 = 取消。整片识别很慢（约与片长相当），必须给用户一个中途退出的出口。
     */
    fun generateAiSubtitle() {
        val generator = aiSubtitleGenerator ?: return

        if (_aiSubtitleBusy.value) {
            aiSubtitleJob?.cancel()
            _aiSubtitleBusy.value = false
            _aiSubtitleStatus.value = ""
            _message.value = "已取消字幕生成"
            return
        }

        val url = lastVideoUrl ?: run {
            _message.value = "请先播放视频"
            return
        }
        val headers = lastVideoHeaders

        aiSubtitleJob = viewModelScope.launch {
            val self = this
            _aiSubtitleBusy.value = true
            _aiSubtitleProgress.value = 0f
            _aiSubtitleStatus.value = "正在解码音轨…"
            _message.value = "开始生成字幕：全程离线，耗时约与片长相当，可随时取消"

            val outcome = withContext(Dispatchers.Default) {
                generator.generate(
                    url = url,
                    headers = headers,
                    onProgress = { fraction, text ->
                        _aiSubtitleProgress.value = fraction
                        _aiSubtitleStatus.value = text
                    },
                    isCancelled = { !self.isActive },
                )
            }

            _aiSubtitleBusy.value = false
            _aiSubtitleProgress.value = 0f
            _aiSubtitleStatus.value = ""

            when (outcome) {
                is com.novelreader.core.asr.AiSubtitleGenerator.Outcome.Success -> {
                    // 生成完直接挂上，用户不用再去菜单里手动加载一次
                    loadSubtitle(Uri.fromFile(outcome.srt), "AI 字幕")
                    _message.value = "已生成 ${outcome.cues.size} 条字幕"
                }

                com.novelreader.core.asr.AiSubtitleGenerator.Outcome.Cancelled ->
                    _message.value = "已取消字幕生成"

                com.novelreader.core.asr.AiSubtitleGenerator.Outcome.NoModel ->
                    _message.value = "字幕模型未下载，请到「设置 → 离线语音与字幕」里下载"

                com.novelreader.core.asr.AiSubtitleGenerator.Outcome.ModelLoadFailed ->
                    _message.value = "字幕模型加载失败，可在设置里删掉模型后重新下载"

                is com.novelreader.core.asr.AiSubtitleGenerator.Outcome.Unsupported ->
                    _message.value = outcome.reason
            }
        }
    }

    fun init(item: NovelMediaItem, episodes: List<ChapterItem>, episode: ChapterItem) {
        currentItem = item
        _episodes.value = episodes
        currentEpisode = episode
        _episodeTitle.value = episode.title
        _currentEpisodeUrl.value = episode.url
        normalSpeed = _prefs.value.savedSpeed.coerceIn(0.25f, 5f)
        // 换片：清掉上一部片子留下的失败线路记录与「上次」角标
        failedLines.clear()
        _rememberedLineIndex.value = null
        lineProbeJob?.cancel()
        // 预取 key 前缀：按节目源 / 节目 / 线路切分，保证换源 / 换节目不读到别人的缓存
        prefetchKeyPrefix = "${item.sourceId}__${item.id}__${_currentLineIndex.value}__"
        loadEpisode(episode, restoreProgress = true)
        // 线路表后台加载（详情页已把首条线路的剧集通过导航传进来，所以不必阻塞起播）
        viewModelScope.launch { loadLines(item, episode) }
        // 进入播放页时把磁盘预热到内存（冷启动也能秒切）
        warmPrefetchFromDisk()
    }

    /**
     * 把磁盘上的预取条目按当前 key 前缀热到内存（v1.6.0.0）。
     *
     * 落地策略（[VideoPrefetchCache]）保证同一节目源 / 节目 / 线路下切集不重复解析；
     * 换源后旧条目仍占用磁盘，但下一次进入相同节目会被忽略、缓存管理页也能一键清。
     */
    private fun warmPrefetchFromDisk() {
        val prefix = prefetchKeyPrefix
        if (prefix.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                videoPrefetchCache.listAll().forEach { (k, entry) ->
                    if (!k.startsWith(prefix)) return@forEach
                    val episodeKey = k.removePrefix(prefix)
                    if (episodeKey.isBlank()) return@forEach
                    prefetchCache[episodeKey] = entry.videoUrl to entry.headers
                }
            }
        }
    }

    /**
     * 加载全部线路，并把当前线路定位到「当前正在播的那一集所属的线路」。
     *
     * 不覆盖 [episodes] 以外的东西：传入的 episodes 就是首选线路的剧集，
     * `loadLines` 只是补上「还有哪些线路可选」这一层信息。
     */
    private suspend fun loadLines(item: NovelMediaItem, episode: ChapterItem) {
        val raw = runCatching { contentRepository.chapterLines(item) }.getOrDefault(emptyList())
        if (raw.isEmpty()) return
        // 多线路择优（v1.8.4.0）：设了默认清晰度时，把名字里带对应标识的线路排到前面
        // （稳定排序，同档保持站方原顺序）。只是**展示顺序**，当前播放的线路仍按集定位。
        val lines = orderLinesByQuality(raw)
        _lines.value = lines
        val index = lines.indexOfFirst { line -> line.chapters.any { it.url == episode.url } }
        if (index >= 0) {
            _currentLineIndex.value = index
            // 首条线路的剧集与传入的一致时无需替换；不一致（如源返回顺序变了）才同步
            lines[index].chapters.takeIf { it.isNotEmpty() }?.let { _episodes.value = it }
        } else {
            _currentLineIndex.value = 0
        }
        // 线路表就绪后再纠一次线（v1.6.9.0）：能省掉「每次都要手动换源」的重复劳动
        applyRememberedLine()
    }

    /** 按清晰度偏好给线路排序（偏好为「自动」时原样返回） */
    private fun orderLinesByQuality(lines: List<ChapterLine>): List<ChapterLine> {
        val preferred = _prefs.value.qualityHeight
        if (preferred <= VideoQualityTag.AUTO || lines.size <= 1) return lines
        val order = VideoQualityTag.sortIndices(lines.map { it.name }, preferred)
        return order.map { lines[it] }
    }

    // ==================== 记住上次的源 + 自动优先有效源（v1.6.9.0） ====================

    /** 记忆里的线路落在当前线路表的下标（线路表未加载 / 无记忆时为 null） */
    private fun rememberedIndex(): Int? {
        val item = currentItem ?: return null
        return VideoLineMemory.resolveIndex(
            lineMemory[VideoLineMemory.key(item.sourceId, item.id)],
            _lines.value.map { it.name },
        )
    }

    /** 把当前线路记进 [lineMemory] 并落盘（下次进这部片子直接用它） */
    private fun rememberCurrentLine() {
        val item = currentItem ?: return
        val index = _currentLineIndex.value
        val name = _lines.value.getOrNull(index)?.name ?: return
        val now = System.currentTimeMillis()
        val key = VideoLineMemory.key(item.sourceId, item.id)
        lineMemory = VideoLineMemory.prune(
            VideoLineMemory.put(lineMemory, key, name, index, now),
            now,
        )
        _rememberedLineIndex.value = index
        viewModelScope.launch {
            runCatching {
                preferencesManager.setVideoLineMemory(VideoLineMemory.encode(lineMemory))
            }
        }
    }

    /**
     * 进入播放页后把线路纠到「记忆的 / 可用的」那条（v1.6.9.0）。
     *
     * 策略（**只发最少的请求**，不阻塞起播）：
     * 1. 单线路源直接返回（没什么可选的，也别白测一次）；
     * 2. 先探**当前正在播的那条**：通了且就是记忆线路 → 什么都不做；
     * 3. 当前通了、但记忆线路是另一条 → 探一下记忆线路，可达就切回去（「之后还是什么源」）；
     * 4. 当前不通 → 并发探完其余线路，用 [LineSwitch.pickValid] 选
     *    「记忆线路优先、否则最快可达」的那条切过去（「自动优先有效源」）。
     *
     * 一条可达的都没有时**不乱切**，只提示，保持在原位等用户手动换。
     */
    private fun applyRememberedLine() {
        val item = currentItem ?: return
        val lines = _lines.value
        if (lines.size < 2) return

        val preferred = rememberedIndex()
        _rememberedLineIndex.value = preferred
        lineProbeJob?.cancel()
        lineProbeJob = viewModelScope.launch {
            val episodeIndex = currentEpisode?.index ?: 0
            val current = _currentLineIndex.value

            suspend fun probeOf(index: Int): Long? {
                val line = lines.getOrNull(index) ?: return null
                val url = (line.chapters.getOrNull(episodeIndex) ?: line.chapters.firstOrNull())
                    ?.url?.takeIf { it.isNotBlank() } ?: return null
                // 必须切到 IO：probe 是阻塞式 socket 调用（同 speedTest 的教训）
                return withContext(Dispatchers.IO) {
                    HttpClient.probe(url, AUTO_LINE_PROBE_TIMEOUT_MS)
                }
            }

            val collected = mutableMapOf<Int, Long?>()
            val currentMs = probeOf(current)
            collected[current] = currentMs
            _lineSpeeds.value = collected.toMap()
            // 探测已经证明这条不通 → 记进失败集合，别再让它被「出错自动换源」选回来
            if (currentMs == null) failedLines += current

            if (currentMs != null) {
                if (preferred == null || preferred == current) {
                    // 当前就能播，且没有别的偏好 → 不动
                    if (preferred == null) rememberCurrentLine()
                    return@launch
                }
                // 当前能播但用户上次用的是另一条：探一下记忆线路，可达才切回去
                collected[preferred] = probeOf(preferred)
                _lineSpeeds.value = collected.toMap()
            } else {
                // 当前不通 → 其余线路并发探（分片，别把弱站打挂）
                val others = lines.indices.filter { it != current }
                for (chunk in others.chunked(SPEED_CONCURRENCY)) {
                    coroutineScope {
                        chunk.map { i -> async { i to probeOf(i) } }.awaitAll()
                    }.forEach { (i, ms) ->
                        collected[i] = ms
                        _lineSpeeds.value = collected.toMap()
                    }
                }
            }

            val target = LineSwitch.pickValid(preferred, collected, lines.size)
            if (target == null) {
                if (_lines.value.size > 1) _message.value = "所有线路都暂时不可达，已保留当前线路"
                return@launch
            }
            if (target == current) {
                if (preferred == null) rememberCurrentLine()
                return@launch
            }
            val targetName = lines.getOrNull(target)?.name.orEmpty()
            val currentName = lines.getOrNull(current)?.name.orEmpty()
            // 给被放弃那条线路的迟到错误一次豁免（见 [staleErrorGrace]）
            staleErrorGrace = true
            switchLineInternal(
                index = target,
                userInitiated = false,
                note = if (target == preferred) {
                    "已恢复到上次用的「$targetName」"
                } else {
                    "「$currentName」不可用，已自动切换到「$targetName」"
                },
            )
        }
    }

    /**
     * 加载某集的播放地址。
     *
     * @param restoreProgress 是否恢复上次观看位置（进入播放页时用）
     * @param seekToMs 显式起播位置（换源时用来「原位置续播」，优先于 [restoreProgress]）
     */
    fun loadEpisode(
        episode: ChapterItem,
        restoreProgress: Boolean = false,
        seekToMs: Long? = null,
    ) {
        currentEpisode = episode
        // 换集 / 换线路：明文降级重新给一次机会
        httpFallbackFor = null
        // 同理，镜像兜底也重新给一次机会（用户点「重试」时不该被上一轮的去重记录挡住）
        mirrorTried.clear()
        _episodeTitle.value = episode.title
        _currentEpisodeUrl.value = episode.url
        endSpeedBoost()
        // 换集了：上一集的尾段预缓冲作废，新的一集重新判定（v1.8.4.3）
        nextEpisodePrefetchJob?.cancel()
        nextPrefetchedFor = null
        // 新一集：轨道组是新的，之前锁的清晰度已失效，允许再按偏好锁一次（v1.8.4.0）
        qualityAppliedForMedia = false
        // 命中预缓存：直接用缓存地址起播，跳过解析（切下一集时秒起）
        prefetchCache[episode.url]?.let { (url, headers) ->
            _loading.value = false
            _error.value = null
            _videoUrl.value = url
            play(url, headers, restoreProgress, seekToMs)
            schedulePrefetchNext()
            return
        }
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            runCatching { contentRepository.content(episode) }
                .onSuccess { result ->
                    val url = result.videoUrl
                    if (url.isNullOrEmpty()) {
                        _error.value = "未获取到播放地址"
                    } else {
                        // 上一轮已经把这个地址镜像到可用域名：直接用它起播，不用再等一轮失败（v1.9.5.6）
                        val effectiveUrl = mirrorCache[url] ?: url
                        _videoUrl.value = effectiveUrl
                        play(effectiveUrl, result.videoHeaders, restoreProgress, seekToMs)
                        schedulePrefetchNext()
                    }
                }
                .onFailure { e ->
                    _error.value = e.message ?: "加载失败"
                }
            _loading.value = false
        }
    }

    /**
     * 预取接下来 [VideoPrefs.prefetchAhead] 集的播放地址（v1.6.0.0 N 集预加载）。
     *
     * 当前集起播后，后台把后续 N 集的地址解析出来放进 [prefetchCache]（同时落盘到
     * [videoPrefetchCache]），用户点「下一集」/ 连播时命中缓存直接起播，消除
     * 「切集 → 解析 → prepare」的等待；连播多集时也能享受到预加载的加速效果。
     *
     * 预取是纯增强：失败 / 超时静默，绝不影响当前播放。
     */
    private fun schedulePrefetchNext() {
        prefetchJob?.cancel()
        val ahead = _prefs.value.prefetchAhead.coerceIn(1, 6)
        // 取当前之后的 N 集（连续到末尾则少取）
        val targets = (1..ahead).mapNotNull { peekByOffset(it) }
        if (targets.isEmpty()) return
        val prefix = prefetchKeyPrefix
        prefetchJob = viewModelScope.launch {
            for (next in targets) {
                if (prefetchCache.containsKey(next.url)) continue
                val result = runCatching {
                    withContext(Dispatchers.IO) { contentRepository.content(next) }
                }.getOrNull()
                val url = result?.videoUrl
                if (!url.isNullOrEmpty()) {
                    val headers = result.videoHeaders
                    prefetchCache[next.url] = url to headers
                    // 落盘：缓存管理页能列出 / 清理
                    if (prefix.isNotBlank()) {
                        runCatching {
                            videoPrefetchCache.save(
                                prefix + next.url,
                                VideoPrefetchCache.Entry(url, headers),
                            )
                        }
                    }
                }
            }
        }
    }

    /** 当前播放位置向后偏移 [offset] 集（offset = 1 即下一集） */
    private fun peekByOffset(offset: Int): ChapterItem? {
        val i = currentIndex
        return _episodes.value.getOrNull(i + offset)
    }

    /**
     * 尾段预缓冲下一集的开头（v1.8.4.3；v1.8.4.4 加「仅 WiFi」与可取消）。
     *
     * 判定全部交给 [NextPrefetchPolicy]（纯逻辑、可单测），这里只负责：
     * 拿当前状态去问、把拦下来的原因打进日志、以及真正发起任务。
     *
     * 地址优先用 [prefetchCache]（进这一集时已经解析好了），没有再现场解析。
     * 全程静默：失败就是没预缓冲，不影响当前播放。
     */
    private fun maybePrefetchNextEpisode(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        val current = currentEpisode ?: return
        val next = peekByOffset(1)
        val prefs = _prefs.value
        // 只在「仅 WiFi」且前置条件都过的情况下才去探网络：ConnectivityManager 是系统调用，
        // 每 400ms 无脑调一次没必要。策略里先排掉其余条件，这里用 lazy 保证顺序。
        val wifiOnly = prefs.prefetchWifiOnly
        val block = NextPrefetchPolicy.blockReason(
            remainingMs = durationMs - positionMs,
            hasNext = next != null,
            alreadyTriggered = nextPrefetchedFor == current.url,
            bufferSeconds = prefs.bufferSeconds,
            wifiOnly = wifiOnly,
            // 没开「仅 WiFi」时探测结果不参与判定，省一次系统调用
            onWifi = if (wifiOnly) wifiProbe() else true,
        )
        if (block != null || next == null) {
            // 只在「本来该触发但被拦下」时打日志：触发点之前的正常跳过不必刷屏
            if (block != null && durationMs - positionMs <= NextPrefetchPolicy.TRIGGER_MS) {
                android.util.Log.d("NextPrefetch", "跳过：$block @ ${current.url}")
            }
            return
        }
        nextPrefetchedFor = current.url
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = viewModelScope.launch {
            val hit = prefetchCache[next.url]
            val resolved = if (hit != null) {
                hit
            } else {
                val result = runCatching {
                    withContext(Dispatchers.IO) { contentRepository.content(next) }
                }.getOrNull()
                val url = result?.videoUrl
                if (url.isNullOrBlank()) return@launch
                val headers = result.videoHeaders
                // 顺手塞进地址预缓存，切集时连解析都省了
                prefetchCache[next.url] = url to headers
                url to headers
            }
            runCatching {
                NextEpisodePrefetcher.prefetch(resolved.first, resolved.second)
            }
        }
    }

    private fun play(
        url: String,
        headers: Map<String, String>,
        restoreProgress: Boolean,
        seekToMs: Long? = null,
        /** 补救重播时绕开磁盘缓存，避免又读到缓存里的旧网页（v1.9.5.1） */
        bypassCache: Boolean = false,
    ) {
        val player = player ?: return

        // 换集 / 换源时清空清晰度状态，待新流的轨道就绪后由 onTracksChanged 重建
        _qualityTracks.value = emptyList()
        _selectedQuality.value = null
        // 画面比例同样要清：否则上一集是竖屏、下一集是横屏时，窗口会先按旧比例
        // 撑一下再跳变。先回到 16:9，等 onVideoSizeChanged 报出真实尺寸再修正。
        _videoAspect.value = 16f / 9f

        // 缓存当前播放地址与请求头（外挂字幕重载时复用，见 loadSubtitle）
        lastVideoUrl = url
        lastVideoHeaders = headers
        Log.d("NRPlayUrl", "play url=$url bypassCache=$bypassCache")

        val mediaItem = buildMediaItem(url)

        // 防盗链请求头 + 磁盘缓存（v1.7.7.0）：边播边把分片落到本地，
        // 回退重播 / 快退 / 重连都直接读缓存，弱网下卡顿明显减少。
        // 没有请求头的源同样走缓存（以前这条分支直接 setMediaItem，等于没缓存）。
        val upstream = if (bypassCache) {
            // 跳过缓存，但广告过滤照旧（v1.9.6.0）
            VideoMediaCache.networkFactory(headers)
        } else {
            VideoMediaCache.dataSourceFactory(headers)
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(upstream)
        val mediaSource = mediaSourceFactory.createMediaSource(mediaItem)
        player.setMediaSource(mediaSource)

        player.prepare()
        player.setPlaybackSpeed(normalSpeed)
        applySubtitleEnabled()
        _error.value = null
        _state.update { it.copy(positionMs = 0L, durationMs = 0L, bufferedMs = 0L) }

        when {
            // 换源：在**原位置**继续（新线路的时长可能不同，交给 seekTo 夹取）
            seekToMs != null && seekToMs > 0L -> {
                player.seekTo(seekToMs)
                player.play()
            }
            // 恢复上次播放进度
            restoreProgress -> {
                viewModelScope.launch {
                    val item = currentItem ?: return@launch
                    val ep = currentEpisode ?: return@launch
                    val progress = progressRepository.getProgress(item.sourceId, item.id)
                    val position = progress?.playPositionMs ?: 0L
                    // 若进度对应当前集，则 seek 到该位置（避免跨集误 seek）
                    if (progress != null && progress.chapterUrl == ep.url && position > 0) {
                        player.seekTo(position)
                    }
                    player.play()
                }
            }
            else -> player.play()
        }
    }

    // ==================== 进度 / 播放控制 ====================

    /** 跳转到指定位置 */
    fun seekTo(ms: Long) {
        val player = player ?: return
        val duration = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo(ms.coerceIn(0L, duration))
        _state.update { it.copy(positionMs = player.currentPosition) }
    }

    /** 相对跳转（双击快进 / 快退） */
    fun seekBy(deltaMs: Long) {
        val player = player ?: return
        seekTo(player.currentPosition + deltaMs)
    }

    /** 切换播放/暂停 */
    fun togglePlay() {
        val player = player ?: return
        if (player.isPlaying) player.pause() else player.play()
    }

    /** 设置常规倍速（并记忆） */
    fun setSpeed(speed: Float) {
        val s = speed.coerceIn(0.25f, 5f)
        normalSpeed = s
        if (_state.value.boostSpeed == 0f) player?.setPlaybackSpeed(s)
        _state.update { it.copy(speed = s) }
        viewModelScope.launch { preferencesManager.setVideoSpeed((s * 100).toInt()) }
    }

    // ==================== 长按加速 ====================

    /**
     * 开始长按加速。[direction] > 0 为快进（倍速播放），< 0 为快退（连续回退）。
     */
    fun beginSpeedBoost(direction: Int) {
        val player = player ?: return
        // v1.8.3.0：「长按左侧快退」关闭时，左半屏也按快进处理
        if (direction < 0 && !_prefs.value.longPressRewind) {
            val s = _prefs.value.longPressSpeed
            player.setPlaybackSpeed(s)
            _state.update { it.copy(boostSpeed = s, boostDirection = 1) }
            return
        }
        if (direction < 0) {
            boostJob?.cancel()
            boostJob = viewModelScope.launch {
                while (isActive) {
                    val cur = player.currentPosition
                    if (cur <= 0L) break
                    player.seekTo((cur - REWIND_STEP_MS).coerceAtLeast(0L))
                    _state.update { it.copy(positionMs = player.currentPosition) }
                    delay(REWIND_TICK_MS)
                }
            }
            _state.update { it.copy(boostSpeed = REWIND_RATE, boostDirection = -1) }
        } else {
            val s = _prefs.value.longPressSpeed
            player.setPlaybackSpeed(s)
            _state.update { it.copy(boostSpeed = s, boostDirection = 1) }
        }
    }

    /** 结束长按加速，恢复正常倍速 */
    fun endSpeedBoost() {
        boostJob?.cancel()
        boostJob = null
        player?.setPlaybackSpeed(normalSpeed)
        _state.update { it.copy(boostSpeed = 0f, boostDirection = 0) }
    }

    // ==================== 选集 / 连播 ====================

    private val currentIndex: Int
        get() {
            val ep = currentEpisode ?: return -1
            return _episodes.value.indexOfFirst { it.url == ep.url }
        }

    fun hasPrev(): Boolean = currentIndex > 0

    fun hasNext(): Boolean {
        val i = currentIndex
        return i >= 0 && i < _episodes.value.size - 1
    }

    /** 下一集（不切换，供横屏上下滑切集提示用，v1.4.7.0） */
    fun peekNext(): ChapterItem? {
        val i = currentIndex
        return _episodes.value.getOrNull(i + 1)
    }

    /** 上一集（不切换，供横屏上下滑切集提示用，v1.4.7.0） */
    fun peekPrev(): ChapterItem? {
        val i = currentIndex
        return if (i > 0) _episodes.value.getOrNull(i - 1) else null
    }

    fun playNext() {
        val i = currentIndex
        _episodes.value.getOrNull(i + 1)?.let { playEpisode(it, auto = true) }
    }

    fun playPrev() {
        val i = currentIndex
        if (i > 0) _episodes.value.getOrNull(i - 1)?.let { playEpisode(it) }
    }

    /** 播放指定集 */
    fun playEpisode(episode: ChapterItem, auto: Boolean = false) {
        if (!auto) saveProgress() // 手动切集时先把当前进度落盘
        loadEpisode(episode, restoreProgress = false)
        if (auto) _message.value = "已自动连播：${episode.title}"
    }

    private fun onEnded() {
        saveProgress()
        if (_prefs.value.autoNext && hasNext()) {
            playNext()
        } else if (hasNext()) {
            _message.value = "本集播放完毕"
        }
    }

    // ==================== 换源 / 测速择优（v1.3.6.0） ====================

    /**
     * 切换到指定线路（用户在「换源」Tab 手动点选）。
     *
     * 两条保位规则：
     * 1. **保集**：优先切到新线路的**同一集序号**（各线路集序基本一致）；
     *    若新线路集数不够（如只有预告），退回该线路第 1 集。
     * 2. **保位置**：把当前播放进度带到新线路继续，避免换源后从头看。
     *
     * v1.6.9.0：手动换源会**写进记忆**（下次进这部片子直接用它），
     * 并清空本次会话的「失败线路」记录，让之前失败的线路重新有机会。
     */
    fun switchLine(index: Int) = switchLineInternal(index, userInitiated = true, note = null)

    /**
     * 换源的真正实现。
     *
     * @param userInitiated 用户手动点的（清空失败记录 + 提示「已切换到…」）；
     *                      自动纠错传 false（保留失败记录，提示由 [note] 给出）
     * @param note 自定义提示语；`null` = 用默认的「已切换到「X」N集」
     */
    private fun switchLineInternal(index: Int, userInitiated: Boolean, note: String?) {
        val lines = _lines.value
        val target = lines.getOrNull(index) ?: return
        if (index == _currentLineIndex.value) return

        val position = player?.currentPosition ?: 0L
        val wantedIndex = currentEpisode?.index ?: 0
        val next = LineSwitch.pickChapter(target.chapters, wantedIndex)
            ?: run {
                _message.value = "该线路没有可用剧集"
                return
            }

        saveProgress() // 换源前先把当前线路的进度落盘
        // 手动换源后重新给每条线路机会（自动纠错时保留，避免坏线路被反复选中）
        if (userInitiated) failedLines.clear()
        _currentLineIndex.value = index
        _episodes.value = target.chapters
        // 换线路后集地址全变 → 清空内存 + 磁盘上的旧节目预缓存
        clearPrefetch()
        // 重新设置 key 前缀（线路变了）
        val newPrefix = "${currentItem?.sourceId ?: ""}__${currentItem?.id ?: ""}__${index}__"
        prefetchKeyPrefix = newPrefix
        // 删除磁盘上旧线路的预加载条目（按前缀匹配）
        clearDiskPrefetchWithPrefix("${currentItem?.sourceId ?: ""}__${currentItem?.id ?: ""}__")
        loadEpisode(next, restoreProgress = false, seekToMs = position)
        // v1.6.9.0：这次的选择记下来 —— 自动纠错选出的可用线路同样值得记住
        rememberCurrentLine()
        _message.value = note ?: "已切换到「${target.name}」${next.title}"
    }

    // ==================== TLS 失败的兜底与提示（v1.9.5.1） ====================

    /**
     * 播放错误是否来自 TLS / 证书校验。
     *
     * Media3 会把底层异常层层包起来（`ExoPlaybackException` → `HttpDataSourceException`
     * → `SSLHandshakeException` → ...），只看最外层消息会漏判，所以遍历整条 cause 链。
     */
    private fun isTlsFailure(error: PlaybackException): Boolean =
        generateSequence<Throwable>(error) { it.cause }.any { t ->
            val name = t.javaClass.simpleName
            name.contains("SSL", ignoreCase = true) ||
                name.contains("Certificate", ignoreCase = true) ||
                t.message.orEmpty().contains("Chain validation failed", ignoreCase = true)
        }

    /**
     * 同一个 https 地址改用 http 重试一次。
     *
     * 应用已声明 `usesCleartextTraffic=true`，采集站的播放 CDN 通常也保留明文端口。
     * 这是「证书彻底坏掉（自签 / 域名不匹配）」时的第二道兜底；第一道是
     * [com.novelreader.core.media.VideoTls] 对「仅过期」证书的放行。
     *
     * @return true = 已发起重试，本次错误不必再向上抛 / 换线路
     */
    private fun tryPlainHttpFallback(): Boolean {
        val secureUrl = lastVideoUrl ?: return false
        if (!secureUrl.startsWith("https://") || httpFallbackFor == secureUrl) return false
        httpFallbackFor = secureUrl
        _message.value = "安全连接失败，正在改用普通连接重试"
        play(
            "http://" + secureUrl.removePrefix("https://"),
            lastVideoHeaders,
            restoreProgress = false,
            seekToMs = player?.currentPosition ?: 0L,
        )
        return true
    }

    /** 把底层异常翻译成能看懂的中文提示，不再把一长串英文堆栈直接甩给用户 */
    private fun friendlyError(error: PlaybackException): String {
        val chain = generateSequence<Throwable>(error) { it.cause }
            .joinToString(" | ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
        // 只有一条线路时「已尝试其它线路」是假话 —— 这种源根本没得换
        val suffix = if (_lines.value.size > 1) "，已尝试其它线路" else ""
        return when {
            chain.contains("CertificateExpired") || chain.contains("timestamp check failed") ->
                "播放地址的证书已过期$suffix"
            chain.contains("SSLHandshake") || chain.contains("SSLPeerUnverified") ->
                "播放地址的安全连接失败$suffix"
            chain.contains("ParserException") || chain.contains("EXTM3U") ||
                chain.contains("UnrecognizedInputFormat") ->
                "播放地址返回的不是有效视频$suffix"
            chain.contains("HttpDataSource") || chain.contains("Unable to connect") ->
                "播放地址暂时不可达，请换一条线路或稍后重试"
            chain.contains("Unexpected runtime error") ->
                "播放组件初始化失败，请重试或换一条线路"
            else -> error.message ?: "播放出错"
        }
    }

    /**
     * 播放页里连一个流地址都找不到时的提示（v1.9.5.3）。
     *
     * 这种情况多半是线路地址彻底失效：域名被停放 / 转卖、返回的是「此域名可出售」
     * 一类的占位页，或者反盗链页。以前会一路兜到「不是有效视频」，
     * 用户完全不知道该怎么办；现在直接说明是线路死了。
     */
    private fun deadEndpointMessage(): String =
        if (_lines.value.size > 1) {
            "这条线路的地址已失效（打开后返回的是网页，没有视频流），已尝试其它线路"
        } else {
            "这条线路的地址已失效（打开后返回的是网页，没有视频流），建议换一个片源"
        }

    /** 探测时连不上：线路的域名/端口已经不通 */
    private fun unreachableMessage(): String =
        if (_lines.value.size > 1) {
            "这条线路已经打不开，已尝试其它线路"
        } else {
            "这条线路已经打不开（地址无法连接），建议换一个片源"
        }

    // ==================== 播放页地址就地补救（v1.9.5.1） ====================

    /** 错误是否属于「这个地址返回的不是能解析的媒体」 */
    private fun isNotMediaError(error: PlaybackException): Boolean {
        val chain = generateSequence<Throwable>(error) { it.cause }
            .joinToString(" | ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
        return chain.contains("ParserException", ignoreCase = true) ||
            chain.contains("EXTM3U", ignoreCase = true) ||
            chain.contains("UnrecognizedInputFormat", ignoreCase = true)
    }

    /**
     * 播放失败时嗅探地址本体，尽量在当前线路上救回来。
     *
     * 真机上「只有一条线路 + 一直提示不是有效视频」的最后一层：地址可能是播放页、
     * 伪 m3u8，或旧版本落盘的预取缓存里的坏地址。后缀判断并不可靠，所以直接看
     * 响应内容（[PlayPageResolver]），失败时才付这一次请求的代价。
     *
     * @return true = 本次错误已接管，交给后台补救，不要再向上抛错误 / 换源
     */
    private fun tryResolvePlayPage(error: PlaybackException): Boolean {
        val url = lastVideoUrl ?: return false
        if (!url.startsWith("http") || !playPageTried.add(url)) return false
        _error.value = null
        val hasMirror = mirrorCandidates(url).isNotEmpty()
        _message.value = if (hasMirror) "这条线路的域名可能已失效，正在尝试同源其它线路" else "正在检查播放地址"
        viewModelScope.launch {
            // 先试同源其它 CDN：域名被停放时同一路径往往还在，
            // 这比嗅探快，也更接近站点自己播放器能播的原因（v1.9.5.5）
            if (tryMirrorHosts(url)) return@launch
            _message.value = "正在检查播放地址"
            when (val result = PlayPageResolver.probe(url, lastVideoHeaders)) {
                is PlayPageResolver.Result.PlayPage -> {
                    val real = result.realUrl
                    if (!real.isNullOrBlank() && real != url) {
                        invalidateCurrentPrefetch()
                        _message.value = "已解析到真实播放地址，正在重试"
                        play(
                            real,
                            lastVideoHeaders,
                            restoreProgress = false,
                            seekToMs = player?.currentPosition ?: 0L,
                            bypassCache = true,
                        )
                    } else {
                        // 返回的是网页，但页面里连一个流地址都没有：线路本身死了
                        failPlayback(error, deadEndpointMessage())
                    }
                }
                is PlayPageResolver.Result.ValidMedia -> {
                    // 网络上就是正常 m3u8，说明播放器读到了缓存里的旧网页：
                    // 丢掉这份缓存、绕过缓存重播一次。
                    VideoMediaCache.invalidate(url)
                    invalidateCurrentPrefetch()
                    _message.value = "已清理失效的播放缓存，正在重试"
                    play(
                        url,
                        lastVideoHeaders,
                        restoreProgress = false,
                        seekToMs = player?.currentPosition ?: 0L,
                        bypassCache = true,
                    )
                }
                // 探测请求本身都没连上：这条线路直接不可用
                else -> failPlayback(error, unreachableMessage())
            }
        }
        return true
    }

    /**
     * 这条地址可以试哪些**同源其它域名**（v1.9.5.5）。
     *
     * 候选来自两处：
     * - [MediaHostPool]：解析搜索 / 详情 / 分类响应时攒下的播放域名；
     * - 当前这部剧其它线路的域名（换源列表里可能刚好有活着的那个 CDN）。
     */
    private fun mirrorCandidates(url: String): List<String> {
        val sourceId = currentItem?.sourceId ?: return emptyList()
        val currentHost = MediaHostPool.hostOf(url)
        val fromLines = _lines.value.asSequence()
            .flatMap { it.chapters.asSequence() }
            .mapNotNull { MediaHostPool.hostOf(it.url) }
            .toList()
        return (MediaHostPool.hosts(sourceId) + fromLines)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it != currentHost }
            .distinct()
    }

    /**
     * 用同一路径去同源其它 CDN 试播（v1.9.5.5）。
     *
     * 采集站的播放地址里写死的那个域名到期 / 被停放后，整条线路就是死链；
     * 但内容通常还在同源的其它域名上（实测同一路径在 `3sybf.com`、`vip8.3sybf.com`
     * 仍是正常 m3u8，只在 `cdn2.shayubf3.com` 返回「域名出售」占位页）。
     *
     * @return true = 已切到镜像地址重播，本次错误不必再抛
     */
    private suspend fun tryMirrorHosts(url: String): Boolean {
        val sourceId = currentItem?.sourceId ?: return false
        if (!mirrorTried.add(url)) return false
        var candidates = mirrorCandidates(url)
        // 池子里只有当前这个域名（常见于冷启动后直接从历史打开）→ 用片名在同一源里搜一次，
        // 采集站的搜索结果横跨各个年份的片，正好覆盖它历史上用过的所有 CDN 域名（v1.9.5.6）
        if (candidates.size < 2) {
            _message.value = "正在查找这个源可用的播放域名"
            if (seedHostsBySearch()) candidates = mirrorCandidates(url)
        }
        if (candidates.isEmpty()) return false
        _message.value = "这条线路的域名可能已失效，正在尝试同源其它线路"
        val mirror = MediaMirrorResolver.findMirror(url, candidates, lastVideoHeaders) ?: return false
        val host = MediaHostPool.hostOf(mirror) ?: return false
        MediaHostPool.promote(sourceId, host)
        mirrorCache[url] = mirror
        // 镜像地址本身也记一次，它再失败就不再兜（避免两个域名之间来回跳）
        mirrorTried.add(mirror)
        invalidateCurrentPrefetch()
        _message.value = "已切换到同源可用域名，正在重试"
        play(
            mirror,
            lastVideoHeaders,
            restoreProgress = false,
            seekToMs = player?.currentPosition ?: 0L,
            bypassCache = true,
        )
        return true
    }

    /**
     * 用「当前片名 → 同一源搜索」把域名池补齐（v1.9.5.6）。
     *
     * 采集站的搜索结果横跨各个年份的片，而不同年份的片挂在不同的 CDN 上 ——
     * 一次搜索就能拿到这个源历史上用过的多个播放域名（实测同一部老片能搜出
     * `3sybf.com` / `vip8.3sybf.com` / `v2024.sysybf.com` 等 7 个域名，
     * 而最新列表里只有 1 个）。这些才是死链时真正能救回来的候选。
     *
     * 只在镜像候选不足时触发一次，带超时且失败不抛。
     */
    private suspend fun seedHostsBySearch(): Boolean {
        val item = currentItem ?: return false
        val keyword = item.title.trim()
        if (keyword.isEmpty()) return false
        val before = MediaHostPool.hosts(item.sourceId).size
        runCatching {
            withTimeoutOrNull(HOST_SEED_TIMEOUT_MS) {
                contentRepository.searchWithProgress(
                    type = item.type,
                    keyword = keyword,
                    page = 1,
                    concurrency = 1,
                    fuzzyEnabled = false,
                    sourceIds = setOf(item.sourceId),
                ).first { MediaHostPool.hosts(item.sourceId).size > before }
            }
        }
        return MediaHostPool.hosts(item.sourceId).size > before
    }

    /**
     * 补救失败：回到原有的自动换源 / 中文报错流程。
     *
     * @param customMessage 嗅探已经查明具体死因时用它取代通用报错
     */
    private fun failPlayback(error: PlaybackException, customMessage: String? = null) {
        _message.value = null
        if (tryAutoSwitchOnError()) return
        _error.value = customMessage ?: friendlyError(error)
    }

    /**
     * 让当前这一集的地址预取缓存失效。
     *
     * 不清的话，下次点「重试」会直接命中内存 / 磁盘里的旧地址，
     * 连新版的解析逻辑都不会执行，表现为「升级了还是一样播不了」。
     */
    private fun invalidateCurrentPrefetch() {
        val key = currentEpisode?.url ?: return
        prefetchCache.remove(key)
        val prefix = prefetchKeyPrefix
        if (prefix.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { videoPrefetchCache.removeKey(prefix + key) }
        }
    }

    /**
     * 播放出错时自动换到下一条没试过的线路（v1.6.9.0，「自动优先有效源」的兜底）。
     *
     * @return `true` = 已经自动切走了，UI 不必再弹错误
     */
    private fun tryAutoSwitchOnError(): Boolean {
        val lines = _lines.value
        if (lines.size < 2) return false
        val current = _currentLineIndex.value
        failedLines += current
        // 没有别的线路可换（都试过 / 只剩当前这条）→ 如实把错误交给用户
        val next = LineSwitch.nextUntried(lines.size, failedLines)
            ?.takeIf { it != current } ?: return false
        val currentName = lines.getOrNull(current)?.name.orEmpty()
        val nextName = lines.getOrNull(next)?.name.orEmpty()
        switchLineInternal(
            index = next,
            userInitiated = false,
            note = "「$currentName」播放失败，已自动切换到「$nextName」",
        )
        return true
    }

    /** 清空内存预取（换线路 / 退出播放页时调用） */
    private fun clearPrefetch() {
        prefetchCache.clear()
        prefetchJob?.cancel()
        prefetchJob = null
    }

    /** 清空磁盘上指定节目源 / 节目的全部预加载（按前缀匹配） */
    private fun clearDiskPrefetchWithPrefix(prefix: String) {
        if (prefix.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                videoPrefetchCache.listAll().keys
                    .filter { it.startsWith(prefix) }
                    .forEach { videoPrefetchCache.removeKey(it) }
            }
        }
    }

    /** 切到当前测速结果里最快的一条线路；没有可用结果时不动 */
    fun switchToFastestLine() {
        val best = LineSwitch.fastestIndex(_lineSpeeds.value) ?: run {
            _message.value = "还没有可用的测速结果"
            return
        }
        if (best == _currentLineIndex.value) {
            _message.value = "当前已是最快线路"
            return
        }
        switchLine(best)
    }

    /**
     * 对各条线路测速（首字节延迟）。
     *
     * 用**当前正在看的这一集**作为探测目标 —— 这才是真正要播放的地址，
     * 用它测出来的数字才有参考意义（换成第 1 集可能落在不同 CDN 上）。
     *
     * 分片并发 [SPEED_CONCURRENCY] 路：串行在 10 条线路时要等一分钟；
     * 全并发又容易把弱站打挂（首页分片拉取踩过同样的坑），所以折中。
     * 结果**逐条回填**，用户能实时看到先算出来的那些。
     */
    fun speedTest() {
        val lines = _lines.value
        if (lines.size < 2) {
            _message.value = "这个源只有一条线路"
            return
        }
        if (_speedTesting.value) return

        val episodeIndex = currentEpisode?.index ?: 0
        viewModelScope.launch {
            _speedTesting.value = true
            _lineSpeeds.value = emptyMap()
            val collected = mutableMapOf<Int, Long?>()
            for (chunk in lines.indices.chunked(SPEED_CONCURRENCY)) {
                coroutineScope {
                    chunk.map { i ->
                        async {
                            val line = lines[i]
                            val url = line.chapters.getOrNull(episodeIndex)?.url
                                ?: line.chapters.firstOrNull()?.url
                            // 必须切到 IO：probe 是阻塞式 socket 调用，
                            // 在 viewModelScope（Main）上直接跑会抛 NetworkOnMainThreadException，
                            // 被 runCatching 一吞就变成「所有线路都不可达」。
                            val ms = url
                                ?.takeIf { it.isNotBlank() }
                                ?.let { withContext(Dispatchers.IO) { HttpClient.probe(it, SPEED_PROBE_TIMEOUT_MS) } }
                            i to ms
                        }
                    }.awaitAll()
                }.forEach { (i, ms) ->
                    collected[i] = ms
                    _lineSpeeds.value = collected.toMap()
                }
            }
            _speedTesting.value = false
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    // ==================== 进度落盘 ====================

    /**
     * 「退出时最后一次落盘」专用作用域。
     *
     * 不能用 [viewModelScope]：`onDispose` 之后 ViewModel 马上被 clear，
     * 作用域取消会把正在进行的写入直接掐掉——于是「看几秒就退出」
     * 什么都不会记，下次也进不了「继续观看」。
     *
     * 故意不 cancel：写入是一次性短任务，跑完即可被回收，不需要跟随 VM 结束。
     */
    private val finalSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun saveProgress(detached: Boolean = false) {
        val item = currentItem ?: return
        val episode = currentEpisode ?: return
        val player = player ?: return
        val pos = player.currentPosition
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val scope = if (detached) finalSaveScope else viewModelScope
        scope.launch {
            progressRepository.saveProgress(
                sourceId = item.sourceId,
                itemId = item.id,
                chapterUrl = episode.url,
                chapterTitle = episode.title,
                chapterIndex = episode.index,
                playPositionMs = pos,
                durationMs = duration,
                itemType = SourceType.VIDEO.name,
                itemTitle = item.title,
                itemCover = item.cover,
                itemAuthor = item.author,
                totalChapter = _episodes.value.size,
            )
        }
    }

    /** 保存当前播放进度（供退出时调用；脱离 viewModelScope 以免被取消） */
    fun saveCurrentProgress() {
        saveProgress(detached = true)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            var sinceSave = 0L
            while (isActive) {
                val player = player ?: break
                val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                val buffered = player.bufferedPosition.let {
                    if (duration > 0L) it.coerceIn(0L, duration) else it.coerceAtLeast(0L)
                }
                _state.update {
                    it.copy(
                        positionMs = player.currentPosition.coerceAtLeast(0L),
                        durationMs = duration,
                        bufferedMs = buffered,
                        isPlaying = player.isPlaying,
                        isBuffering = player.playbackState == Player.STATE_BUFFERING,
                    )
                }
                // 尾段预缓冲下一集（v1.8.4.3）：只剩最后二十来秒时把下一集开头拉进磁盘缓存
                maybePrefetchNextEpisode(player.currentPosition.coerceAtLeast(0L), duration)
                // 播放中周期性落盘（v1.3.4.0）：此前只在切集 / 退出时保存，
                // 进程被杀 / 崩溃 / 被系统回收时进度就丢了，「继续观看」会退回上一集。
                sinceSave += TICK_MS
                if (player.isPlaying && sinceSave >= SAVE_INTERVAL_MS) {
                    sinceSave = 0L
                    saveProgress()
                }
                delay(TICK_MS)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        tickerJob?.cancel()
        boostJob?.cancel()
        prefetchJob?.cancel()
        nextEpisodePrefetchJob?.cancel()
        lineProbeJob?.cancel()
        detachPlayer(player)
    }

    companion object {
        /** 状态轮询间隔 */
        private const val TICK_MS = 400L
        // 尾段预缓冲的触发点自 v1.8.4.4 起挪到 NextPrefetchPolicy.TRIGGER_MS（连同全部判定条件）
        /** 播放中落盘间隔（毫秒） */
        private const val SAVE_INTERVAL_MS = 10_000L
        /** 长按快退：每步回退的毫秒数 */
        private const val REWIND_STEP_MS = 1_000L
        /** 长按快退：步进间隔 */
        private const val REWIND_TICK_MS = 250L
        /** 长按快退等效倍速（仅用于展示） */
        private const val REWIND_RATE = 4f
        /** 测速并发路数（太高容易把弱站打挂，见 speedTest 注释） */
        private const val SPEED_CONCURRENCY = 3
        /** 单条线路测速超时 */
        private const val SPEED_PROBE_TIMEOUT_MS = 5_000L
        /** 进播放页自动纠线时的探测超时（比手动测速短，别让用户干等） */
        private const val AUTO_LINE_PROBE_TIMEOUT_MS = 4_000L

        /** 「按片名搜一次补齐同源域名」的超时（死链补救路径，别让用户干等） */
        private const val HOST_SEED_TIMEOUT_MS = 9_000L
    }
}
