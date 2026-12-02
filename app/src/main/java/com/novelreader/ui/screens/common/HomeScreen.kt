package com.novelreader.ui.screens.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Source
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.novelreader.core.util.BookshelfAutoGroup
import com.novelreader.core.util.ShelfCompanionGroup
import com.novelreader.domain.model.ChapterItem
import com.novelreader.domain.model.MediaItem
import com.novelreader.domain.model.SourceType
import com.novelreader.ui.components.ChapterSplitRuleDialog
import com.novelreader.ui.screens.bookshelf.BookGrid

/**
 * 主页（合并书架 + 最近阅读）。
 *
 * 底部导航三栏：小说 / 动漫 / 视频，各自对应独立页面。
 * 每个页面顶部是「搜索栏」（点击进入独立搜索页），
 * 搜索栏下方直接是「书架」封面墙（收藏内容，按最近阅读时间倒序），
 * 不再单设「最近阅读」列表与「书架」入口——两者本就是同一件事。
 * 顶栏右侧提供 源管理 / 设置 入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenNovelItem: (MediaItem) -> Unit,
    onOpenComicItem: (MediaItem) -> Unit,
    onOpenVideoItem: (MediaItem) -> Unit,
    onOpenSources: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNovelSearch: () -> Unit,
    onOpenComicSearch: () -> Unit,
    onOpenVideoSearch: () -> Unit,
    /** 打开 RSS 订阅（v1.3.1.0） */
    onOpenRss: () -> Unit = {},
    onContinueReading: (MediaItem, List<ChapterItem>, ChapterItem?) -> Unit,
    /** 打开短剧（直达竖屏播放，v1.3.10.0） */
    onOpenShortDrama: (MediaItem) -> Unit = {},
    /** 打开阅读历史（v1.4.3.0） */
    onOpenHistory: () -> Unit = {},
    /** 打开小说书城（D26） */
    onOpenNovelBookCity: () -> Unit = {},
    /** 打开漫画书城（D26） */
    onOpenComicBookCity: () -> Unit = {},
    /** 打开排行榜（D28） */
    onOpenRank: () -> Unit = {},
    /** 打开标签搜索（v1.5.10.0）；[initialTag] 为预填标签（可空 = 用户主动进入 / 复合搜索页可展示热门推荐） */
    onOpenTagSearch: (SourceType, String) -> Unit = { _, _ -> },
) {
    val importMessage by viewModel.importMessage.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(importMessage) {
        importMessage?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.dismissImportMessage()
        }
    }
    // 待导入文件：选完文件先选分章规则，确认后再导入（v1.9.8.0）
    var pendingImport by remember { mutableStateOf<Pair<android.net.Uri, String?>?>(null) }
    val txtPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val displayName = runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                }
            }.getOrNull() ?: uri.lastPathSegment
            pendingImport = uri to displayName
        }
    }
    val splitRuleId by viewModel.splitRuleId.collectAsState()
    val splitPattern by viewModel.splitPattern.collectAsState()
    pendingImport?.let { (uri, displayName) ->
        ChapterSplitRuleDialog(
            ruleId = splitRuleId,
            customPattern = splitPattern,
            onDismiss = { pendingImport = null },
            onConfirm = { ruleId, pattern ->
                pendingImport = null
                viewModel.importLocalBook(uri, displayName, ruleId, pattern)
            },
        )
    }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val books by viewModel.books.collectAsState()
    val progressMap by viewModel.progressMap.collectAsState()
    val lastChapterMap by viewModel.lastChapterMap.collectAsState()
    val chapterCountMap by viewModel.chapterCountMap.collectAsState()
    // 书架是否显示「已读 x 小时 y 分」（设置项，默认开；v1.9.7.9）
    val showReadTime by viewModel.showReadTime.collectAsState()
    // 是否正在检查书源更新（书架刷新按钮转圈；v1.9.7.9）
    val refreshing by viewModel.refreshing.collectAsState()

    // 影视首页状态（v1.3.3.0，MoonTV 风格）
    val videoHomeState by viewModel.videoHome.collectAsState()
    // 小说 / 漫画「推荐」视图状态（v1.7.1.0）
    val novelFeedState by viewModel.novelFeed.collectAsState()
    val comicFeedState by viewModel.comicFeed.collectAsState()
    val homeHiddenRows by viewModel.homeHiddenRows.collectAsState()
    // 小说 / 漫画 Tab 的视图：0=推荐 1=发现 2=书架（v1.7.1.0；与视频 Tab 的频道胶囊同构）
    var contentSubTab by rememberSaveable { mutableIntStateOf(0) }
    // 视频 Tab 频道栏目：0=首页 1=电影 2=动漫 3=短剧 4=收藏（v1.5.0.0 持久化，重启恢复）
    var videoSubTab by rememberSaveable { mutableIntStateOf(0) }
    // 从持久化读回上次停留的频道（v1.5.0.0），并触发对应频道的加载
    // （重启后频道运行时是空的，只置索引不加载会停在空态）
    LaunchedEffect(Unit) {
        val saved = runCatching { viewModel.getVideoChannelIndex() }.getOrDefault(0)
        if (saved in 0..4) {
            videoSubTab = saved
            when (saved) {
                1 -> viewModel.onMovieChannelShown()
                2 -> viewModel.onAnimeChannelShown()
                3 -> viewModel.onShortDramaShown()
            }
        }
    }

    // 书架分组（v1.3.0.0）
    val groupNames by viewModel.groupNames.collectAsState()
    val selectedGroup by viewModel.selectedGroup.collectAsState()
    var assignTarget by remember { mutableStateOf<MediaItem?>(null) }
    // 删除书籍二次确认（v1.8.3.0 待办 #4）：单本与批量共用一个确认框
    var deleteTargets by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    // 书架多选管理（v1.8.3.0 待办 #5）
    var shelfSelecting by remember { mutableStateOf(false) }
    var shelfSelected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 批量移动到分组的目标条目
    var shelfMoveTargets by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var manageGroup by remember { mutableStateOf<String?>(null) }
    var newGroupForItem by remember { mutableStateOf<MediaItem?>(null) }
    var coverEditForItem by remember { mutableStateOf<MediaItem?>(null) }
    // 长按「继续观看」海报待删除的记录（v1.5.10.0 历史编辑）
    var removeContinueTarget by remember { mutableStateOf<MediaItem?>(null) }
    // 「继续观看」一键清空的确认弹窗（v1.8.1.2）
    var clearContinueConfirm by remember { mutableStateOf(false) }

    // 展现形式：0=封面墙网格，1=列表
    var gridMode by rememberSaveable { mutableIntStateOf(0) }

    // 搜索模式：SEARCH = 进入普通搜索页；TAG = 进入标签搜索页（v1.6.1.0）
    // rememberSaveable 跨 tab 切回保留用户选择
    var searchMode by rememberSaveable { mutableStateOf(SearchMode.SEARCH) }

    // RSS 订阅入口位置（v1.8.6.0 待办 #24）：false = 顶栏图标（默认），true = 内容区顶部常驻
    val rssEntryBelow by viewModel.rssEntryBelow.collectAsState()

    // 每次回到前台时刷新（进度可能已变化）
    // key 里带上 selectedTab：观察者闭包会捕获它，只用 lifecycleOwner 作 key 会读到旧值
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, selectedTab) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.refreshProgress()
                // 影视 Tab：播放页返回后「继续观看」要立刻反映刚看过的片
                if (selectedTab == 2) viewModel.refreshContinueWatching()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    data class TabItem(val label: String, val icon: ImageVector)

    val tabs = listOf(
        TabItem("小说", Icons.AutoMirrored.Filled.MenuBook),
        // 注意：这里是**漫画**板块（SourceType.COMIC），不是视频里的「动漫」频道。
        // 两者名字相近但语义不同，别把视频频道的「动漫」改掉（v1.6.6.0 修正过此处文案）。
        TabItem("漫画", Icons.Filled.PhotoLibrary),
        TabItem("视频", Icons.Filled.PlayCircle),
    )

    // 当前 tab 的类型（用于书架过滤）
    val currentType = when (selectedTab) {
        0 -> SourceType.NOVEL
        1 -> SourceType.COMIC
        else -> SourceType.VIDEO
    }

    // 分组按类型隔离（v1.8.3.0 待办 #6）：切 tab 时同步给 ViewModel，
    // 小说建的分组不再出现在漫画书架的分组 chip 里
    androidx.compose.runtime.LaunchedEffect(currentType) {
        viewModel.setShelfType(currentType)
    }

    // 影视 Tab 首次进入 / 每次切回时刷新源列表并按需加载首屏
    androidx.compose.runtime.LaunchedEffect(selectedTab) {
        if (selectedTab == 2) viewModel.onVideoTabShown()
    }

    // 小说 / 漫画「推荐」视图：首次进入 / 切回时按需加载首屏（v1.7.1.0，幂等）
    androidx.compose.runtime.LaunchedEffect(selectedTab, contentSubTab) {
        if (selectedTab != 2 && contentSubTab == 0) viewModel.onFeedTabShown(currentType)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // 顶栏重叠修复：显式声明消费状态栏 inset。enableEdgeToEdge 下某些设备
                // Scaffold 默认 inset 未生效，导致标题压在状态栏上且图标点不到。
                windowInsets = WindowInsets.statusBars,
                title = { Text(tabs[selectedTab].label) },
                actions = {
                    // RSS 订阅入口（v1.8.6.0 待办 #24）：开关打开时下移到内容区顶部，顶栏让位
                    if (!rssEntryBelow) {
                        IconButton(onClick = onOpenRss) {
                            Icon(Icons.Filled.RssFeed, contentDescription = "订阅")
                        }
                    }
                    IconButton(onClick = onOpenHistory) {
                        Icon(Icons.Filled.History, contentDescription = "阅读历史")
                    }
                    IconButton(onClick = onOpenSources) {
                        Icon(Icons.Filled.Source, contentDescription = "源管理")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(imageVector = tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            val placeholder = when (selectedTab) {
                0 -> "搜索小说"
                1 -> "搜索漫画"
                else -> "搜索视频"
            }
            val onOpenSearch = when (selectedTab) {
                0 -> onOpenNovelSearch
                1 -> onOpenComicSearch
                else -> onOpenVideoSearch
            }

            Column(modifier = Modifier.fillMaxSize()) {
                // RSS 订阅入口（v1.8.6.0 待办 #24）：开关开启时常驻在分类导航下方的首行
                if (rssEntryBelow) {
                    RssEntryRow(onClick = onOpenRss)
                }

                // 搜索栏（点击进入对应页面）+ 左侧「搜索 / 标签」模式切换（v1.6.1.0）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchModeDropdown(
                        mode = searchMode,
                        onSelect = { searchMode = it },
                    )
                    SearchEntryBar(
                        placeholder = if (searchMode == SearchMode.SEARCH) placeholder else "标签搜索（多个标签用空格分开）",
                        onClick = {
                            if (searchMode == SearchMode.SEARCH) onOpenSearch()
                            else onOpenTagSearch(currentType, "")
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                // 书城入口（D26）：小说 / 漫画各有独立书城（榜单 + 分类导航）
                if (selectedTab == 0 || selectedTab == 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (selectedTab == 0) "小说书城 ›" else "漫画书城 ›",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable {
                                    if (selectedTab == 0) onOpenNovelBookCity()
                                    else onOpenComicBookCity()
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        // D28：排行榜直达（落书城「榜单」分区）
                        if (selectedTab == 0) {
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "排行榜 ›",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable { onOpenRank() }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // 视频 Tab：首页（多分区）/ 电影 / 动漫 / 短剧（竖屏沉浸）/ 收藏 五视图切换
                // v1.3.4.0 起改用 MoonTV 式胶囊切换（灰色药丸 + 滑动指示块）
                // v1.5.0.0 新增「电影」「动漫」频道（分类 Tab + 海报网格）
                if (selectedTab == 2) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        com.novelreader.ui.components.CapsuleSwitch(
                            options = listOf("首页", "电影", "动漫", "短剧", "收藏"),
                            selectedIndex = videoSubTab,
                            onSelect = { idx ->
                                videoSubTab = idx
                                // 持久化频道选择（v1.5.0.0，重启 App 仍停留该频道）
                                viewModel.setVideoChannelIndex(idx)
                                when (idx) {
                                    1 -> viewModel.onMovieChannelShown()
                                    2 -> viewModel.onAnimeChannelShown()
                                    3 -> viewModel.onShortDramaShown()
                                }
                            },
                        )
                    }
                }

                // 小说 / 漫画 Tab：推荐（首位）/ 书架 两视图切换（v1.7.1.0）
                // 推荐与发现**合并为一个视图**：推荐页顶部带「栏目」下拉，
                // 默认「推荐」= 各源推荐位的横滑合览；选中具体栏目 = 该栏目的聚合结果。
                // 两者本就是同一件事的两个粒度（先扫一眼推荐位，不满意再按栏目精确找），
                // 拆成两个平级视图反而让人多点一次。
                if (selectedTab != 2) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        com.novelreader.ui.components.CapsuleSwitch(
                            options = listOf("推荐", "书架"),
                            selectedIndex = contentSubTab,
                            onSelect = { idx ->
                                contentSubTab = idx
                                if (idx == 0) viewModel.onFeedTabShown(currentType)
                            },
                        )
                    }
                }

                val showVideoHome = selectedTab == 2 && videoSubTab == 0
                val showMovieChannel = selectedTab == 2 && videoSubTab == 1
                val showAnimeChannel = selectedTab == 2 && videoSubTab == 2
                val showShortDrama = selectedTab == 2 && videoSubTab == 3
                if (showVideoHome) {
                    // 影视首页（MoonTV 风格）：继续观看 + 分类分区横滑 / 分类网格 + 四维筛选（v1.3.5.0）
                    // v1.5.1.0：去掉下拉刷新容器，刷新仅靠顶部刷新按钮（下拉手势太灵敏，容易误触发）
                    com.novelreader.ui.screens.video.VideoHomeContent(
                        state = videoHomeState,
                        onSelectType = viewModel::selectVideoType,
                        onSelectCategory = viewModel::selectVideoCategory,
                        onSelectArea = viewModel::selectVideoArea,
                        onSelectYear = viewModel::selectVideoYear,
                        onSelectOrder = viewModel::selectVideoOrder,
                        onExpandCategory = viewModel::expandVideoCategory,
                        onCollapseCategory = viewModel::collapseVideoCategory,
                        onItemClick = onOpenVideoItem,
                        onRefresh = viewModel::refreshVideoHome,
                        onLoadMore = viewModel::loadMoreVideo,
                        onOpenSearch = onOpenVideoSearch,
                        onRemoveContinue = { removeContinueTarget = it },
                        onClearContinue = { clearContinueConfirm = true },
                    )
                }

                if (showMovieChannel) {
                    // 电影频道（v1.5.0.0：分类 Tab + 海报网格 + 触底分页；v1.5.1.0 刷新仅靠顶部按钮）
                    val channelState by viewModel.movieChannel.collectAsState()
                    com.novelreader.ui.screens.video.VideoChannelScreen(
                        title = "电影",
                        state = channelState,
                        onSelectCategory = viewModel::selectMovieChannelCategory,
                        onLoadMore = viewModel::loadMoreMovieChannel,
                        onRefresh = { viewModel.refreshMovieChannel() },
                        onOpenDetail = onOpenVideoItem,
                    )
                }

                if (showAnimeChannel) {
                    // 动漫频道（v1.5.0.0：同上结构）
                    val channelState by viewModel.animeChannel.collectAsState()
                    com.novelreader.ui.screens.video.VideoChannelScreen(
                        title = "动漫",
                        state = channelState,
                        onSelectCategory = viewModel::selectAnimeChannelCategory,
                        onLoadMore = viewModel::loadMoreAnimeChannel,
                        onRefresh = { viewModel.refreshAnimeChannel() },
                        onOpenDetail = onOpenVideoItem,
                    )
                }

                if (showShortDrama) {
                    // 短剧频道（红果式：分类 Tab + 竖屏海报网格）
                    val dramaState by viewModel.shortDrama.collectAsState()
                    com.novelreader.ui.screens.video.VideoChannelScreen(
                        title = "短剧",
                        state = dramaState,
                        onSelectCategory = viewModel::selectShortDramaCategory,
                        onLoadMore = viewModel::loadMoreShortDrama,
                        onRefresh = { viewModel.refreshShortDrama() },
                        onOpenDetail = onOpenShortDrama,
                    )
                }

                // 书架内容（合并后的主内容区）
                // 视频 Tab 的「收藏」视图同样落在这里，所以对视频强制走书架分支
                val contentTab = if (selectedTab == 2) 1 else contentSubTab
                if (!showVideoHome && !showMovieChannel && !showAnimeChannel && !showShortDrama) when (contentTab) {
                    // 推荐（v1.7.1.0，含原「发现」）：顶部栏目下拉 + 横滑排 / 栏目聚合网格
                    0 -> FeedContent(
                        state = if (currentType == SourceType.COMIC) comicFeedState else novelFeedState,
                        onItemClick = if (currentType == SourceType.COMIC) onOpenComicItem else onOpenNovelItem,
                        onRefresh = { viewModel.refreshFeed(currentType) },
                        onSelectCategory = { viewModel.selectFeedCategory(currentType, it) },
                        onOpenSearch = onOpenSearch,
                        hiddenRows = homeHiddenRows,
                        onToggleRowHidden = viewModel::setHomeRowHidden,
                    )
                    else -> BookshelfContent(
                        books = books,
                        currentType = currentType,
                        progressMap = progressMap,
                        lastChapterMap = lastChapterMap,
                        chapterCountMap = chapterCountMap,
                        gridMode = gridMode,
                        onToggleGridMode = { gridMode = if (gridMode == 0) 1 else 0 },
                        onImportLocalBook = { txtPicker.launch(arrayOf("text/plain", "text/*", "application/octet-stream")) },
                        groupNames = groupNames,
                        selectedGroup = selectedGroup,
                        onSelectGroup = { viewModel.selectGroup(it) },
                        onManageGroup = { manageGroup = it },
                        onAssignGroup = { assignTarget = it },
                        // ===== 多选批量管理（v1.8.3.0 待办 #5） =====
                        selecting = shelfSelecting,
                        selectedKeys = shelfSelected,
                        onToggleSelectMode = {
                            shelfSelecting = !shelfSelecting
                            shelfSelected = emptySet()
                        },
                        onSelectAll = { list -> shelfSelected = list.map { it.itemKey() }.toSet() },
                        onInvertSelection = { list ->
                            val all = list.map { it.itemKey() }.toSet()
                            shelfSelected = all - shelfSelected
                        },
                        onDeleteSelected = { list -> deleteTargets = list },
                        onMoveGroupSelected = { list -> shelfMoveTargets = list },
                        onItemClick = { item ->
                            if (shelfSelecting) {
                                val k = item.itemKey()
                                shelfSelected =
                                    if (k in shelfSelected) shelfSelected - k else shelfSelected + k
                            } else {
                                viewModel.continueReading(item) { chapters, target ->
                                    onContinueReading(item, chapters, target)
                                }
                            }
                        },
                        showReadTime = showReadTime,
                        refreshing = refreshing,
                        onRefreshShelf = { viewModel.refreshFromSources() },
                    )
                }

                // 分组管理弹窗（长按分组 chip 触发：重命名 / 删除）
                manageGroup?.let { g ->
                    var nameInput by remember(g) { mutableStateOf(g) }
                    AlertDialog(
                        onDismissRequest = { manageGroup = null },
                        title = { Text("管理分组") },
                        text = {
                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = { nameInput = it },
                                label = { Text("分组名") },
                                singleLine = true,
                            )
                        },
                        confirmButton = {
                            TextButton(
                                enabled = nameInput.isNotBlank() && nameInput.trim() != g,
                                onClick = {
                                    viewModel.renameGroup(g, nameInput)
                                    manageGroup = null
                                },
                            ) { Text("重命名") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                viewModel.deleteGroup(g)
                                manageGroup = null
                            }) { Text("删除分组") }
                        },
                    )
                }

                // 移动到分组弹窗（长按书触发）
                assignTarget?.let { item ->
                    AlertDialog(
                        onDismissRequest = { assignTarget = null },
                        title = { Text("移动到分组") },
                        text = {
                            Column {
                                // 删除放首位（v1.8.3.0 待办 #4：长按删除恢复）
                                TextButton(onClick = {
                                    deleteTargets = listOf(item)
                                    assignTarget = null
                                }) {
                                    Text(
                                        text = "删除书籍（含缓存与进度）",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                HorizontalDivider()
                                if (groupNames.isEmpty()) {
                                    Text(
                                        text = "还没有分组，先新建一个吧",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                groupNames.forEach { g ->
                                    TextButton(onClick = {
                                        viewModel.setBookGroup(item, g)
                                        assignTarget = null
                                    }) { Text(g) }
                                }
                                if (item.groupName.isNotBlank()) {
                                    TextButton(onClick = {
                                        viewModel.setBookGroup(item, "")
                                        assignTarget = null
                                    }) { Text("移出分组") }
                                }
                                TextButton(onClick = {
                                    newGroupForItem = item
                                    assignTarget = null
                                }) { Text("＋ 新建分组") }
                                TextButton(onClick = {
                                    coverEditForItem = item
                                    assignTarget = null
                                }) { Text("更换封面") }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { assignTarget = null }) { Text("取消") }
                        },
                    )
                }

                // 删除书籍确认（v1.8.3.0 待办 #4：二次确认 + 说明会清缓存与进度）
                if (deleteTargets.isNotEmpty()) {
                    val single = deleteTargets.size == 1
                    AlertDialog(
                        onDismissRequest = { deleteTargets = emptyList() },
                        title = {
                            Text(
                                if (single) "删除「${deleteTargets.first().title}」？"
                                else "删除 ${deleteTargets.size} 本书？",
                            )
                        },
                        text = {
                            Text(
                                "删除会同时清除这些书的章节缓存与阅读进度，操作不可恢复。" +
                                    "\n（书源里仍然存在，可重新搜索收藏）",
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                deleteTargets.forEach { viewModel.remove(it) }
                                deleteTargets = emptyList()
                                shelfSelecting = false
                                shelfSelected = emptySet()
                            }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { deleteTargets = emptyList() }) { Text("取消") }
                        },
                    )
                }

                // 批量移动到分组（v1.8.3.0 待办 #5）
                if (shelfMoveTargets.isNotEmpty()) {
                    var batchGroup by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { shelfMoveTargets = emptyList() },
                        title = { Text("移动 ${shelfMoveTargets.size} 本到分组") },
                        text = {
                            Column {
                                groupNames.forEach { g ->
                                    TextButton(onClick = {
                                        viewModel.setGroupBatch(shelfMoveTargets, g)
                                        shelfMoveTargets = emptyList()
                                        shelfSelecting = false
                                        shelfSelected = emptySet()
                                    }) { Text(g) }
                                }
                                TextButton(onClick = {
                                    viewModel.setGroupBatch(shelfMoveTargets, "")
                                    shelfMoveTargets = emptyList()
                                    shelfSelecting = false
                                    shelfSelected = emptySet()
                                }) { Text("移出分组") }
                                OutlinedTextField(
                                    value = batchGroup,
                                    onValueChange = { batchGroup = it },
                                    label = { Text("新建分组") },
                                    singleLine = true,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = batchGroup.isNotBlank(),
                                onClick = {
                                    viewModel.setGroupBatch(shelfMoveTargets, batchGroup.trim())
                                    shelfMoveTargets = emptyList()
                                    shelfSelecting = false
                                    shelfSelected = emptySet()
                                },
                            ) { Text("新建并移入") }
                        },
                        dismissButton = {
                            TextButton(onClick = { shelfMoveTargets = emptyList() }) { Text("取消") }
                        },
                    )
                }

                // 新建分组输入弹窗
                newGroupForItem?.let { item ->
                    var nameInput by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { newGroupForItem = null },
                        title = { Text("新建分组") },
                        text = {
                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = { nameInput = it },
                                label = { Text("分组名") },
                                singleLine = true,
                            )
                        },
                        confirmButton = {
                            TextButton(
                                enabled = nameInput.isNotBlank(),
                                onClick = {
                                    viewModel.setBookGroup(item, nameInput.trim())
                                    newGroupForItem = null
                                },
                            ) { Text("确定") }
                        },
                        dismissButton = {
                            TextButton(onClick = { newGroupForItem = null }) { Text("取消") }
                        },
                    )
                }

                // 长按「继续观看」删除确认（v1.5.10.0 历史编辑）
                if (clearContinueConfirm) {
                    AlertDialog(
                        onDismissRequest = { clearContinueConfirm = false },
                        title = { Text("清空观看记录") },
                        text = { Text("确定清空全部视频观看记录吗？\n（只清视频，小说 / 漫画的阅读进度不受影响）") },
                        confirmButton = {
                            TextButton(onClick = {
                                viewModel.clearWatchHistory()
                                clearContinueConfirm = false
                            }) { Text("清空", color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = {
                            TextButton(onClick = { clearContinueConfirm = false }) { Text("取消") }
                        },
                    )
                }

                removeContinueTarget?.let { target ->
                    AlertDialog(
                        onDismissRequest = { removeContinueTarget = null },
                        title = { Text("删除观看记录") },
                        text = { Text("确定删除「${target.title}」的观看记录吗？\n（不影响收藏，仅清除继续观看与历史）") },
                        confirmButton = {
                            TextButton(onClick = {
                                viewModel.removeContinueWatching(target)
                                removeContinueTarget = null
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = {
                            TextButton(onClick = { removeContinueTarget = null }) { Text("取消") }
                        },
                    )
                }

                // 更换封面弹窗（长按书 → 更换封面，v1.2.3.0）
                coverEditForItem?.let { item ->
                    var urlInput by remember(item) { mutableStateOf(item.cover ?: "") }
                    AlertDialog(
                        onDismissRequest = { coverEditForItem = null },
                        title = { Text("更换封面") },
                        text = {
                            Column {
                                Text(
                                    text = "输入新的封面图片地址",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = urlInput,
                                    onValueChange = { urlInput = it },
                                    label = { Text("封面 URL") },
                                    singleLine = true,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = urlInput.isNotBlank() && urlInput.trim() != item.cover,
                                onClick = {
                                    viewModel.updateCover(item, urlInput.trim())
                                    coverEditForItem = null
                                },
                            ) { Text("确定") }
                        },
                        dismissButton = {
                            TextButton(onClick = { coverEditForItem = null }) { Text("取消") }
                        },
                    )
                }
            }
        }
    }
}

/**
 * RSS 订阅入口行（v1.8.6.0 待办 #24）。
 *
 * 设置里打开「RSS 入口移到导航栏下方」后，入口从顶栏图标改成内容区顶部常驻一行 ——
 * 顶栏让位给历史 / 源 / 设置，订阅入口不必再「记得右上角有个图标」。
 */
@Composable
private fun RssEntryRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.RssFeed,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("订阅", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "RSS / 期刊订阅 · 本地 PDF",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 书架内容区：标题行（含网格/列表切换）+ 封面墙。
 * 内容按当前 tab 类型过滤，未开始阅读的收藏也展示（无进度）。
 */
@Composable
private fun BookshelfContent(
    books: List<MediaItem>,
    currentType: SourceType,
    progressMap: Map<String, com.novelreader.domain.repository.ReadingProgress>,
    lastChapterMap: Map<String, String>,
    chapterCountMap: Map<String, Int>,
    gridMode: Int,
    onToggleGridMode: () -> Unit,
    onImportLocalBook: () -> Unit = {},
    groupNames: List<String> = emptyList(),
    selectedGroup: String? = null,
    onSelectGroup: (String?) -> Unit = {},
    onManageGroup: (String) -> Unit = {},
    onAssignGroup: (MediaItem) -> Unit = {},
    /** 多选模式（v1.8.3.0 待办 #5） */
    selecting: Boolean = false,
    selectedKeys: Set<String> = emptySet(),
    onToggleSelectMode: () -> Unit = {},
    onSelectAll: (List<MediaItem>) -> Unit = {},
    onInvertSelection: (List<MediaItem>) -> Unit = {},
    onDeleteSelected: (List<MediaItem>) -> Unit = {},
    onMoveGroupSelected: (List<MediaItem>) -> Unit = {},
    onItemClick: (MediaItem) -> Unit,
    /** 是否显示「已读 x 小时 y 分」（设置项，默认开；v1.9.7.9） */
    showReadTime: Boolean = false,
    /** 是否正在检查书源更新（v1.9.7.9） */
    refreshing: Boolean = false,
    onRefreshShelf: () -> Unit = {},
) {
    // 按当前 tab 类型过滤
    val typeFiltered = books.filter { it.type == currentType }

    // C6 智能伴生分组：按「是否有进度 / 是否读完」把书架分成 在读·未读·已读完。
    // 口径与独立的 BookShelfScreen 一致（同一个 BookshelfAutoGroup 判定函数）。
    val companionOf = remember(typeFiltered, progressMap) {
        typeFiltered.associate { item ->
            val p = progressMap[item.itemKey()]
            val group = when {
                p == null -> ShelfCompanionGroup.UNREAD
                BookshelfAutoGroup.approxFinished(p.chapterIndex, p.totalChapter) ->
                    ShelfCompanionGroup.FINISHED
                else -> ShelfCompanionGroup.READING
            }
            item.itemKey() to group
        }
    }
    val companionCounts = remember(companionOf) {
        ShelfCompanionGroup.entries.associateWith { g -> companionOf.count { it.value == g } }
    }
    // 切类型 tab 时重置筛选，避免「小说里选的在读」带到漫画下变成空列表
    var companionFilter by remember(currentType) { mutableStateOf<ShelfCompanionGroup?>(null) }

    // 分组筛选：null=全部；""=未分组；其余=指定分组。智能分组在其上叠加。
    val groupFiltered = when (selectedGroup) {
        null -> typeFiltered
        "" -> typeFiltered.filter { it.groupName.isBlank() }
        else -> typeFiltered.filter { it.groupName == selectedGroup }
    }
    // v1.9.7.9：**按最近阅读冒泡**。此前这里直接沿用收藏表的顺序（加入时间倒序），
    // 读完一章回来，书还停在原地 —— 首页书架是「最常用」的那一屏，用户要的是
    // 「刚看的排第一」。独立书架页有排序菜单，这里保持一致口径：进度新的在前，
    // 没读过的按加入时间倒序垫后。
    val filtered = remember(groupFiltered, companionFilter, companionOf, progressMap) {
        val base = if (companionFilter == null) groupFiltered
        else groupFiltered.filter { companionOf[it.itemKey()] == companionFilter }
        base.sortedWith(
            compareByDescending<MediaItem> { progressMap[it.itemKey()]?.updatedAt ?: 0L }
                .thenByDescending { it.addedAt },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "书架",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (selecting) {
                // 多选态：已选计数 + 全选 + 退出（v1.8.3.0 待办 #5）
                Text(
                    text = "已选 ${selectedKeys.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                IconButton(onClick = { onSelectAll(filtered) }) {
                    Icon(
                        imageVector = Icons.Filled.SelectAll,
                        contentDescription = "全选",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = { onInvertSelection(filtered) }) {
                    Icon(
                        imageVector = Icons.Filled.SwapHoriz,
                        contentDescription = "反选",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onToggleSelectMode) {
                    Icon(Icons.Filled.Close, contentDescription = "退出多选")
                }
            } else {
                // 中文文字按钮，避免加号被误解成「添加源 / 新建分组」（#3）
                TextButton(
                    onClick = onImportLocalBook,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text("加载本地资源", style = MaterialTheme.typography.labelMedium)
                }
                // 检查书源更新（v1.9.7.9）：强制问源，拉回网络书籍的最新章节
                IconButton(onClick = onRefreshShelf, enabled = !refreshing) {
                    if (refreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "检查书源更新",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(onClick = onToggleSelectMode) {
                    Icon(
                        imageVector = Icons.Filled.SelectAll,
                        contentDescription = "多选管理",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onToggleGridMode) {
                    Icon(
                        imageVector = if (gridMode == 0) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                        contentDescription = if (gridMode == 0) "切换为列表" else "切换为封面墙",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // 分组筛选 chips（长按分组可重命名/删除）
        if (groupNames.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    GroupChip("全部", selectedGroup == null) { onSelectGroup(null) }
                }
                rowItems(groupNames) { g ->
                    GroupChip(g, selectedGroup == g, onLongClick = { onManageGroup(g) }) {
                        onSelectGroup(g)
                    }
                }
                item {
                    GroupChip("未分组", selectedGroup == "") { onSelectGroup("") }
                }
            }
        }

        // C6 智能分组 chips：在读 / 未读 / 已读完。数量为 0 的仍显示但禁用，
        // 避免用户以为「书丢了」。与上方自建分组是叠加关系，互不覆盖。
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                GroupChip("全部", companionFilter == null) { companionFilter = null }
            }
            item {
                val count = companionCounts[ShelfCompanionGroup.READING] ?: 0
                GroupChip(
                    "在读 $count",
                    companionFilter == ShelfCompanionGroup.READING,
                    enabled = count > 0,
                ) { companionFilter = ShelfCompanionGroup.READING }
            }
            item {
                val count = companionCounts[ShelfCompanionGroup.UNREAD] ?: 0
                GroupChip(
                    "未读 $count",
                    companionFilter == ShelfCompanionGroup.UNREAD,
                    enabled = count > 0,
                ) { companionFilter = ShelfCompanionGroup.UNREAD }
            }
            item {
                val count = companionCounts[ShelfCompanionGroup.FINISHED] ?: 0
                GroupChip(
                    "已读完 $count",
                    companionFilter == ShelfCompanionGroup.FINISHED,
                    enabled = count > 0,
                ) { companionFilter = ShelfCompanionGroup.FINISHED }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (selectedGroup != null && typeFiltered.isNotEmpty()) "该分组下暂无内容\n长按封面可移动到分组"
                        else "书架空空如也\n去搜索并收藏喜欢的内容吧",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (gridMode == 0) {
                // 封面墙网格（复用书架组件）
                BookGrid(
                    books = filtered,
                    columns = 3,
                    progressMap = progressMap,
                    lastChapterMap = lastChapterMap,
                    chapterCountMap = chapterCountMap,
                    selecting = selecting,
                    selectedKeys = selectedKeys,
                    onClick = onItemClick,
                    onLongClick = { item ->
                        if (selecting) onItemClick(item) else onAssignGroup(item)
                    },
                    showReadTime = showReadTime,
                )
            } else {
                // 列表形式（复用书架网格 cell 的封面+信息，简化）
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filtered, key = { it.itemKey() }) { item ->
                        com.novelreader.ui.screens.bookshelf.BookGridCell(
                            item = item,
                            progress = progressMap[item.itemKey()],
                            lastChapter = lastChapterMap[item.itemKey()],
                            chapterCount = chapterCountMap[item.itemKey()],
                            selected = item.itemKey() in selectedKeys,
                            selecting = selecting,
                            onClick = { onItemClick(item) },
                            onLongClick = {
                                if (selecting) onItemClick(item) else onAssignGroup(item)
                            },
                            showReadTime = showReadTime,
                        )
                    }
                }
            }
        }

        // 多选批量操作浮条（v1.8.3.0 待办 #5）
        if (selecting) {
            val targets = filtered.filter { it.itemKey() in selectedKeys }
            androidx.compose.material3.Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已选 ${selectedKeys.size} 本",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = targets.isNotEmpty(),
                        onClick = { onMoveGroupSelected(targets) },
                    ) { Text("分组") }
                    TextButton(
                        enabled = targets.isNotEmpty(),
                        onClick = { onDeleteSelected(targets) },
                    ) {
                        Text(
                            text = "删除",
                            color = if (targets.isNotEmpty()) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }                }
            }
        }
    }
}

/** 分组筛选 chip（长按触发分组管理） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupChip(
    label: String,
    selected: Boolean,
    onLongClick: (() -> Unit)? = null,
    /** 禁用态：数量为 0 的智能分组 chip 用它，点击无反应并降低不透明度 */
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = fg,
        maxLines = 1,
        modifier = Modifier
            .background(
                if (enabled) bg else bg.copy(alpha = 0.45f),
                RoundedCornerShape(16.dp),
            )
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

private fun com.novelreader.domain.model.MediaItem.itemKey(): String = "$sourceId:$id"

/**
 * 搜索栏左侧的「搜索模式」切换器（v1.6.1.0）。
 *
 * 用户选择「搜索」或「标签」两种模式，决定点击搜索栏后进入哪种页面。
 * 设计目的：把标签搜索和普通搜索**统一到同一行入口**，用户切模式即可；
 * 不再让标签搜索作为独立的「标签下拉菜单」藏在搜索框左侧。
 */
private enum class SearchMode(val label: String) {
    SEARCH("搜索"),
    TAG("标签"),
}

/**
 * 「搜索 / 标签」模式切换下拉按钮（v1.6.1.0）。
 *
 * 单选：SEARCH ⇄ TAG。
 * 当前选中的模式高亮（primary container 配色），未选 mode 显示表面色；
 * 点击下拉图标弹出菜单选另一模式即可。
 */
@Composable
private fun SearchModeDropdown(
    mode: SearchMode,
    onSelect: (SearchMode) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.padding(start = 12.dp)) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.padding(end = 4.dp),
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = "切换搜索模式",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
        ) {
            SearchMode.values().forEach { m ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = m.label,
                            fontWeight = if (m == mode) androidx.compose.ui.text.font.FontWeight.Bold
                            else androidx.compose.ui.text.font.FontWeight.Normal,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(m)
                    },
                )
            }
        }
    }
}

/**
 * 可点击的「搜索栏」入口（非输入框，点击跳转搜索页）。
 */
@Composable
private fun SearchEntryBar(
    placeholder: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
