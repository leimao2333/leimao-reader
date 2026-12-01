package com.novelreader.ui.screens.source

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novelreader.core.source.HealthVerdict
import com.novelreader.core.source.SourceErrorLog
import com.novelreader.core.source.SourceHealthChecker
// 与 core/util/SourceHealth（可用性判定的 object）同名，别名区分：HealthRecord = 单次体检记录
import com.novelreader.core.source.SourceHealth as HealthRecord
import com.novelreader.domain.model.SourceFormat
import com.novelreader.domain.model.SourceInfo
import com.novelreader.domain.model.SourceType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 源管理页。
 *
 * 展示已导入的源列表，支持启用/禁用、删除，并通过浮动按钮进入导入页。
 * 支持类型/分类筛选、排序、列表/表格两种视图。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SourceManageScreen(
    viewModel: SourceManageViewModel,
    onImport: () -> Unit,
    onBack: () -> Unit,
) {
    val sources by viewModel.sources.collectAsState()
    val message by viewModel.message.collectAsState()
    // B12：错误诊断快照（顶部「错误诊断」按钮的计数也用它）
    val diagnostics by viewModel.diagnostics.collectAsState()
    var showDiagnostics by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    // 源名称搜索关键词
    var searchKeyword by remember { mutableStateOf("") }
    // 类型筛选：null = 全部类型
    var selectedType by remember { mutableStateOf<SourceType?>(null) }
    // 自动分类不再是独立的一层筛选（v1.9.4.0）：它们以「分类·xxx」的形式
    // 并进 selectedGroup，和分组行、搜索页的按组搜索共用同一份选择状态。
    // 漫画源二级格式筛选（v1.3.0.0）：选中「漫画」类型后出现下级菜单（legado / Venera）
    var selectedFormat by remember { mutableStateOf<SourceFormat?>(null) }
    // 排序方式
    var sortOrder by remember { mutableStateOf(SourceSortOrder.DEFAULT) }
    // 视图模式：false = 列表，true = 表格
    var tableView by remember { mutableStateOf(false) }
    // 筛选区收起（v1.9.5.1）：类型 / 格式 / 分组 / 分类 / 检测 / 更新这几行叠起来
    // 能吃掉大半屏，浏览源列表时只剩一小半。收起后列表几乎占满屏；
    // rememberSaveable 让进出页面后仍保持用户的收起偏好。
    var filtersExpanded by rememberSaveable { mutableStateOf(true) }
    // 排序菜单展开
    var sortMenuOpen by remember { mutableStateOf(false) }
    // 批量选择模式
    var selectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    // 正在登录的 Venera 源（非空弹出登录对话框，v1.3.0.0）
    var loginTarget by remember { mutableStateOf<SourceInfo?>(null) }
    // 删除失效源二次确认（v1.5.5.0）
    var confirmDeleteFailed by remember { mutableStateOf(false) }

    // ===== 用户自定义分组（v1.9.3.0）=====
    val groupNames by viewModel.groupNames.collectAsState()
    // null = 不按分组筛选；UNGROUPED_KEY = 只看未分组；其余 = 具体分组名
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var showGroupManage by remember { mutableStateOf(false) }
    // 非空 = 弹出「把这些源放进哪一组」的对话框
    var assignIds by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(Unit) {
        viewModel.observe()
        // v1.6.6.0：进页面先算一次「可合并的重复源」，驱动合并按钮的可用态
        viewModel.refreshDuplicateCount()
        // B12：进页面读一次错误聚合，让「错误诊断」按钮上的计数立即可用
        viewModel.refreshDiagnostics()
    }

    // 分组被删掉或改名后，旧的筛选值会指向一个不存在的组 —— 自动回到「全部」，
    // 否则用户看到的是空列表却找不到原因（v1.9.3.0）
    LaunchedEffect(groupNames, selectedGroup) {
        if (selectedGroup != null && selectedGroup != UNGROUPED_KEY &&
            !com.novelreader.core.util.SourceGroups.isAutomatic(selectedGroup) &&
            selectedGroup !in groupNames
        ) {
            selectedGroup = null
        }
    }

    // 显示提示消息
    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // 先按关键词搜索，再按类型过滤，再按内容分类过滤，最后排序
    val keywordFiltered = remember(sources, searchKeyword) {
        val kw = searchKeyword.trim()
        if (kw.isEmpty()) sources
        else sources.filter {
            it.name.contains(kw, ignoreCase = true) ||
                it.author.contains(kw, ignoreCase = true) ||
                it.desc.contains(kw, ignoreCase = true)
        }
    }
    val typeFiltered = remember(keywordFiltered, selectedType) {
        if (selectedType == null) keywordFiltered
        else keywordFiltered.filter { it.type == selectedType }
    }
    // 切走漫画类型时复位二级筛选
    LaunchedEffect(selectedType) {
        if (selectedType != SourceType.COMIC) selectedFormat = null
    }
    // 二级格式筛选只对漫画类型生效
    val formatFiltered = remember(typeFiltered, selectedType, selectedFormat) {
        if (selectedType != SourceType.COMIC || selectedFormat == null) typeFiltered
        else typeFiltered.filter { it.format == selectedFormat }
    }
    // 分组筛选（v1.9.3.0）：与类型 / 格式是**叠加**关系，不是替换。
    // groupNames 里可能含刚建好还没有源的空分组，所以计数以名字清单为准。
    val groupCounts = remember(formatFiltered, groupNames) {
        val counts = formatFiltered.groupingBy { it.groupName.trim() }.eachCount()
        groupNames.associateWith { counts[it] ?: 0 }
    }
    // v1.9.4.0：自动推断的类别也并进分组体系，作为只读「自动分组」出现在同一行、
    // 并在搜索下拉里可以整类一起搜。它们不写进用户分组名清单，不能被重命名 / 删除。
    val autoGroupCounts = remember(formatFiltered) {
        formatFiltered.groupingBy {
            com.novelreader.core.util.SourceGroups.AUTO_PREFIX +
                it.category.trim().ifBlank { "未分类" }
        }.eachCount()
    }
    val autoGroupNames = remember(autoGroupCounts) { autoGroupCounts.keys.sorted() }
    val ungroupedCount = remember(formatFiltered) {
        formatFiltered.count { it.groupName.isBlank() }
    }
    val groupFiltered = remember(formatFiltered, selectedGroup) {
        val sel = selectedGroup
        when {
            sel == null -> formatFiltered
            sel == UNGROUPED_KEY -> formatFiltered.filter { it.groupName.isBlank() }
            com.novelreader.core.util.SourceGroups.isAutomatic(sel) -> {
                val cat = com.novelreader.core.util.SourceGroups.categoryOf(sel)
                formatFiltered.filter { it.category.trim().ifBlank { "未分类" } == cat }
            }
            else -> formatFiltered.filter { it.groupName.trim() == sel }
        }
    }
    val grouped = remember(groupFiltered) { viewModel.groupByCategory(groupFiltered) }
    val categories = remember(groupFiltered) { viewModel.sortedCategories(groupFiltered) }
    val displayedSources = remember(groupFiltered, sortOrder) {
        // 手动排序模式下强制展示全部源：拖拽排序需要看到完整列表才有意义，
        // 否则筛选会把部分源排除在外，拖拽持久化时会把它们的手动序号清空（v1.5.9.0）。
        val base = if (sortOrder == SourceSortOrder.MANUAL) sources else groupFiltered
        viewModel.sortSources(base, sortOrder)
    }

    // ===== 分组管理 / 归类弹窗（v1.9.3.0）=====
    if (showGroupManage) {
        GroupManageDialog(
            groups = groupNames,
            currentCount = groupFiltered.size,
            onCreate = { viewModel.createGroup(it) },
            onGroupCurrent = { name ->
                viewModel.assignGroup(groupFiltered.map { it.id }, name)
            },
            onRename = { old, new -> viewModel.renameGroup(old, new) },
            onDelete = { name ->
                viewModel.deleteGroup(name)
                if (selectedGroup == name) selectedGroup = null
            },
            onDismiss = { showGroupManage = false },
        )
    }
    assignIds?.let { ids ->
        AssignGroupDialog(
            groups = groupNames,
            count = ids.size,
            onAssign = { group ->
                viewModel.assignGroup(ids, group)
                assignIds = null
            },
            onDismiss = { assignIds = null },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                    // 顶栏避让状态栏：enableEdgeToEdge 下部分设备 Scaffold 默认 inset 失效
                    windowInsets = WindowInsets.statusBars,
                title = {
                    if (selectionMode) Text("已选 ${selectedIds.size} 个")
                    else Text("源管理（${sources.size}）")
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectionMode) {
                            selectionMode = false
                            selectedIds.clear()
                        } else onBack()
                    }) {
                        Icon(
                            imageVector = if (selectionMode) Icons.Default.Close else Icons.Default.ArrowBack,
                            contentDescription = if (selectionMode) "退出多选" else "返回",
                        )
                    }
                },
                actions = {
                    if (selectionMode) {
                        // 批量操作：全选 / 全启用 / 全禁用 / 删除
                        TextButton(onClick = {
                            if (selectedIds.size == displayedSources.size) selectedIds.clear()
                            else {
                                selectedIds.clear()
                                selectedIds.addAll(displayedSources.map { it.id })
                            }
                        }) { Text(if (selectedIds.size == displayedSources.size && displayedSources.isNotEmpty()) "取消全选" else "全选") }
                        TextButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val sel = displayedSources.filter { it.id in selectedIds }
                                viewModel.setEnabledBatch(sel, true)
                                selectionMode = false
                                selectedIds.clear()
                            },
                        ) { Text("启用") }
                        TextButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val sel = displayedSources.filter { it.id in selectedIds }
                                viewModel.setEnabledBatch(sel, false)
                                selectionMode = false
                                selectedIds.clear()
                            },
                        ) { Text("禁用") }
                        TextButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val sel = displayedSources.filter { it.id in selectedIds }
                                viewModel.deleteBatch(sel)
                                selectionMode = false
                                selectedIds.clear()
                            },
                        ) { Text("删除") }
                    } else {
                        // 排序菜单
                        Box {
                            TextButton(onClick = { sortMenuOpen = true }) { Text("排序") }
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                            ) {
                                SourceSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (sortOrder == order) "✓ ${order.label}" else order.label,
                                                fontWeight = if (sortOrder == order) FontWeight.Bold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = {
                                            sortOrder = order
                                            sortMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                        // 批量管理入口
                        TextButton(onClick = { selectionMode = true }) { Text("批量") }
                        // 视图切换
                        IconButton(onClick = { tableView = !tableView }) {
                            Icon(
                                imageVector = if (tableView) Icons.Default.ViewList else Icons.Default.GridView,
                                contentDescription = if (tableView) "列表视图" else "表格视图",
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (!selectionMode) {
                ExtendedFloatingActionButton(
                    onClick = onImport,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("导入源") },
                )
            }
        },
    ) { padding ->
        if (sources.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "还没有导入任何源",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "点击右下角「导入源」按钮\n导入 JSON 或 JS 格式的小说/漫画/视频源",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                // 这些状态在筛选区收起时也要继续订阅：列表卡片仍要显示检测结果，
                // 检测 / 更新在后台跑完回来也要能看到进度。
                val testResults by viewModel.testResults.collectAsState()
                val testing by viewModel.testing.collectAsState()
                val testProgress by viewModel.testProgress.collectAsState()
                val testRunning by viewModel.testRunning.collectAsState()
                val unreadable by viewModel.unreadable.collectAsState()
                val updating by viewModel.updating.collectAsState()
                val updateProgress by viewModel.updateProgress.collectAsState()
                val duplicateCount by viewModel.duplicateCount.collectAsState()
                // B5：sourceId -> 单次体检记录（正常 / 偏慢 / 失效）
                val healthResults by viewModel.healthResults.collectAsState()

                // 搜索框：按名称/作者/描述过滤
                androidx.compose.material3.OutlinedTextField(
                    value = searchKeyword,
                    onValueChange = { searchKeyword = it },
                    placeholder = { Text("搜索源名称 / 作者") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchKeyword.isNotEmpty()) {
                            IconButton(onClick = { searchKeyword = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "清空")
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )

                // 收起后只留这一行：既能看到当前筛到的是什么、有多少条，也能一键展开。
                val filterSummary = buildList {
                    add(selectedType?.label() ?: "全部")
                    if (selectedType == SourceType.COMIC) {
                        selectedFormat?.let {
                            add(if (it == SourceFormat.LEGADO) "legado" else "Venera")
                        }
                    }
                    selectedGroup?.let { g ->
                        add(
                            when {
                                g == UNGROUPED_KEY -> "未分组"
                                com.novelreader.core.util.SourceGroups.isAutomatic(g) ->
                                    com.novelreader.core.util.SourceGroups.categoryOf(g)
                                else -> g
                            },
                        )
                    }
                    if (searchKeyword.isNotBlank()) add("搜索「$searchKeyword」")
                }.joinToString(" · ")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (filtersExpanded) {
                            "筛选 · ${displayedSources.size} 个源"
                        } else {
                            "$filterSummary · ${displayedSources.size} 个源"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { filtersExpanded = !filtersExpanded }) {
                        Icon(
                            imageVector = if (filtersExpanded) Icons.Default.KeyboardArrowUp
                            else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (filtersExpanded) "收起" else "展开")
                    }
                }

                if (filtersExpanded) {
                // 类型筛选栏（小说 / 漫画 / 视频）
                TypeFilterBar(
                    selected = selectedType,
                    onSelect = { selectedType = it },
                )
                // 漫画源二级格式筛选（legado / Venera，v1.3.0.0）
                if (selectedType == SourceType.COMIC) {
                    FormatFilterBar(
                        selected = selectedFormat,
                        onSelect = { selectedFormat = it },
                    )
                }
                // 分组筛选栏（v1.9.3.0）：用户自建分组 + 自动推断类别（只读），共一行
                GroupFilterBar(
                    groups = groupNames,
                    counts = groupCounts,
                    autoGroups = autoGroupNames,
                    autoCounts = autoGroupCounts,
                    ungroupedCount = ungroupedCount,
                    total = formatFiltered.size,
                    selected = selectedGroup,
                    onSelect = { selectedGroup = it },
                    onCreate = { showGroupManage = true },
                    onManage = { showGroupManage = true },
                )
                // 自动分类筛选栏：与上面的自动组 chips 共用 selectedGroup，
                // 点哪边都会同步高亮（v1.9.4.0）
                CategoryFilterBar(
                    categories = categories,
                    counts = grouped.mapValues { it.value.size },
                    selected = selectedGroup
                        ?.takeIf { com.novelreader.core.util.SourceGroups.isAutomatic(it) }
                        ?.let { com.novelreader.core.util.SourceGroups.categoryOf(it) },
                    onSelect = { cat ->
                        selectedGroup = cat?.let {
                            com.novelreader.core.util.SourceGroups.AUTO_PREFIX + it
                        }
                    },
                )
                // 一键全启用 / 全禁用 + 启用统计
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val enabledCount = displayedSources.count { it.enabled }
                    Text(
                        text = "启用 $enabledCount / ${displayedSources.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectionMode) {
                        // 批量模式下把位置让给分组归类：勾选若干源后一次性放进同一组
                        TextButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = { assignIds = selectedIds.toList() },
                        ) { Text("批量设分组") }
                    } else {
                        TextButton(onClick = {
                            viewModel.setAllEnabled(displayedSources, true)
                        }) { Text("全部启用") }
                        TextButton(onClick = {
                            viewModel.setAllEnabled(displayedSources, false)
                        }) { Text("全部禁用") }
                    }
                }
                // 源有效性检测（自动筛选无用源）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val failedCount = testResults.count { !it.value }
                    val partialCount = unreadable.size
                    Text(
                        text = when {
                            // v1.9.5.0：检测中实时报进度与已发现的失效数，卡片也逐个即时标注
                            testRunning -> buildString {
                                val (d, t) = testProgress ?: (0 to 0)
                                append("正在检测 $d/$t")
                                if (failedCount > 0) append(" · 已发现 $failedCount 个失效")
                            }
                            testResults.isEmpty() -> "尚未检测源可用性"
                            failedCount == 0 && partialCount == 0 -> "检测完成：全部可用"
                            else -> buildString {
                                append("检测到 $failedCount 个失效")
                                if (partialCount > 0) append("（其中 $partialCount 个能搜到书但没有目录）")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            if (testRunning) viewModel.stopTesting()
                            else viewModel.testSources(displayedSources)
                        },
                    ) {
                        Text(
                            text = if (testRunning) "停止检测" else "检测可用性",
                            color = if (testRunning) MaterialTheme.colorScheme.error
                            else androidx.compose.ui.graphics.Color.Unspecified,
                        )
                    }
                    TextButton(
                        enabled = failedCount > 0 && !testRunning,
                        onClick = { viewModel.disableFailedSources() },
                    ) { Text("禁用失效") }
                    TextButton(
                        enabled = failedCount > 0 && !testRunning,
                        onClick = { confirmDeleteFailed = true },
                    ) { Text("删除失效", color = MaterialTheme.colorScheme.error) }
                }
                // 检测进度条（v1.4.7.0）
                if (testProgress != null) {
                    val (done, total) = testProgress!!
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                    ) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { if (total > 0) done.toFloat() / total else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "$done / $total",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // ===== 健康检测摘要（B5）+ 错误诊断入口（B12）=====
                // 只统计「当前筛选出来的源」，否则按分组 / 类型筛选后数字对不上列表。
                val healthOfShown = remember(displayedSources, healthResults) {
                    displayedSources.mapNotNull { healthResults[it.id] }
                }
                val healthSummary = remember(healthOfShown) {
                    SourceHealthChecker.summarize(healthOfShown)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (healthOfShown.isEmpty()) {
                        Text(
                            text = "检测摘要：尚未体检",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "检测摘要",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HealthCount("正常", healthSummary[HealthVerdict.HEALTHY] ?: 0, HealthColorOk)
                            HealthCount("偏慢", healthSummary[HealthVerdict.SLOW] ?: 0, HealthColorSlow)
                            HealthCount(
                                "失效",
                                healthSummary[HealthVerdict.DEAD] ?: 0,
                                MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    // B12：错误诊断入口（有记录时带上条数，便于判断要不要点进去）
                    TextButton(onClick = {
                        viewModel.refreshDiagnostics()
                        showDiagnostics = true
                    }) {
                        Text(
                            text = if (diagnostics.isEmpty()) "错误诊断"
                            else "错误诊断(${diagnostics.size})",
                        )
                    }
                }

                // 删除失效源二次确认（v1.5.5.0；v1.5.5.1 列出具体源名）
                if (confirmDeleteFailed) {
                    val failedNames = testResults.filterValues { !it }.keys.mapNotNull { id ->
                        sources.firstOrNull { it.id == id }?.name ?: id
                    }
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirmDeleteFailed = false },
                        title = { Text("删除失效源") },
                        text = {
                            Column {
                                Text(
                                    text = "确定删除以下 ${failedNames.size} 个已检出的失效源吗？此操作不可撤销。",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = failedNames.take(10).joinToString("、") +
                                        if (failedNames.size > 10) " 等" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmDeleteFailed = false
                                    viewModel.deleteFailedSources()
                                },
                            ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDeleteFailed = false }) { Text("取消") }
                        },
                    )
                }

                // 书源 URL 一键更新（v1.3.0.0 对标 legado）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            updating -> updateProgress ?: "正在更新…"
                            else -> "从网络源地址拉取最新书源规则"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !updating,
                        onClick = { viewModel.updateFromNetwork(displayedSources) },
                    ) { Text(if (updating) "更新中" else "一键更新") }
                }

                // 合并重复源（v1.6.6.0）：同类型 + 同名 + 同站的条目只留一条
                if (duplicateCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "检测到 $duplicateCount 个重复源（同名且同站点）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.mergeDuplicateSources() }) {
                            Text("合并重复源")
                        }
                    }
                }
                } // if (filtersExpanded)

                if (tableView) {
                    SourceTableView(
                        sources = displayedSources,
                        testResults = testResults,
                        testing = testing,
                        unreadable = unreadable,
                        healthResults = healthResults,
                        onToggle = { viewModel.toggleEnabled(it) },
                        onEdit = { viewModel.openEditSource(it) },
                        onDelete = { viewModel.deleteSource(it) },
                        onAssignGroup = { assignIds = listOf(it.id) },
                    )
                } else {
                    val loginStates by viewModel.loginStates.collectAsState()
                    val loggingIn by viewModel.loggingIn.collectAsState()
                    val manualMode = sortOrder == SourceSortOrder.MANUAL
                    val lazyListState = rememberLazyListState()
                    val density = LocalDensity.current

                    // 手动排序模式下的实时顺序（拖拽过程中在本地交换，松手后持久化）。
                    // 当外部 displayedSources 变化时重置（例如刚切到手动模式、或拖拽松手后刷新）。
                    var manualList by remember(displayedSources) { mutableStateOf(displayedSources) }
                    // 当前正在拖拽的项在 manualList 中的索引（null = 未拖拽）
                    var draggingIndex by remember { mutableStateOf<Int?>(null) }
                    // 累计垂直位移（用于判断何时与相邻项交换）
                    var dragAccum by remember { mutableStateOf(0f) }

                    // 拖拽结束：把 manualList 的最终顺序持久化
                    fun commitDragOrder() {
                        if (manualList != displayedSources) {
                            viewModel.applyManualOrder(manualList)
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = lazyListState,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(manualList, key = { _, it -> it.id }) { index, source ->
                            val isDragging = draggingIndex == index
                            // 手动模式下用「长按拖动」手势；其它模式保持原有的长按进多选
                            val dragModifier = if (manualMode) {
                                Modifier.pointerInput(index, manualList) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggingIndex = index
                                            dragAccum = 0f
                                        },
                                        onDragEnd = {
                                            commitDragOrder()
                                            draggingIndex = null
                                            dragAccum = 0f
                                        },
                                        onDragCancel = {
                                            draggingIndex = null
                                            dragAccum = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val currentIdx = draggingIndex ?: return@detectDragGesturesAfterLongPress
                                            dragAccum += dragAmount.y
                                            // 用当前拖拽项的实际高度作为交换阈值（含间距）
                                            val itemInfo = lazyListState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.index == currentIdx }
                                            val itemHeight = itemInfo?.size ?: 0
                                            val spacingPx = with(density) { 8.dp.toPx() }
                                            val threshold = (itemHeight + spacingPx)
                                                .takeIf { it > 0f }
                                                ?: with(density) { 88.dp.toPx() }
                                            while (dragAccum > threshold && currentIdx < manualList.size - 1) {
                                                val newList = manualList.toMutableList()
                                                val moved = newList.removeAt(currentIdx)
                                                newList.add(currentIdx + 1, moved)
                                                manualList = newList
                                                draggingIndex = currentIdx + 1
                                                dragAccum -= threshold
                                            }
                                            while (dragAccum < -threshold && currentIdx > 0) {
                                                val newList = manualList.toMutableList()
                                                val moved = newList.removeAt(currentIdx)
                                                newList.add(currentIdx - 1, moved)
                                                manualList = newList
                                                draggingIndex = currentIdx - 1
                                                dragAccum += threshold
                                            }
                                        },
                                    )
                                }
                            } else {
                                Modifier
                            }

                            SourceCard(
                                source = source,
                                selectionMode = if (manualMode) false else selectionMode,
                                selected = if (manualMode) false else source.id in selectedIds,
                                testStatus = statusOf(source.id, testing, testResults, unreadable),
                                // B5：健康档位（正常 / 偏慢 / 失效），与状态徽标同时刷新
                                verdict = verdictOf(source.id, healthResults),
                                loggedIn = loginStates[source.id] == true,
                                loggingIn = source.id in loggingIn,
                                manualMode = manualMode,
                                dragging = isDragging,
                                dragHandleModifier = dragModifier,
                                onToggle = { viewModel.toggleEnabled(source) },
                                onEdit = { viewModel.openEditSource(source) },
                                onDelete = { viewModel.deleteSource(source) },
                                onLogin = { loginTarget = source },
                                // D18：打开该源的设置项编辑
                                onSettings = { viewModel.openSourceSettings(source) },
                                onAssignGroup = { assignIds = listOf(source.id) },
                                onLongClick = {
                                    selectionMode = true
                                    if (source.id !in selectedIds) selectedIds.add(source.id)
                                },
                                onSelectToggle = {
                                    if (source.id in selectedIds) selectedIds.remove(source.id)
                                    else selectedIds.add(source.id)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // ===== 源规则编辑对话框 =====
    SourceEditDialog(viewModel = viewModel)

    // ===== 源自定义设置项（D18）=====
    val settingTarget = viewModel.settingTarget.collectAsState().value
    val sourceSettings = viewModel.sourceSettings.collectAsState().value
    if (settingTarget != null) {
        VeneraSourceSettingDialog(
            source = settingTarget,
            settings = sourceSettings,
            onSave = { name, value -> viewModel.saveSourceSetting(settingTarget, name, value) },
            onDelete = { name -> viewModel.deleteSourceSetting(settingTarget, name) },
            onDismiss = { viewModel.closeSourceSettings() },
        )
    }

    // ===== 错误诊断对话框（B12）=====
    if (showDiagnostics) {
        SourceDiagnosticsDialog(
            diagnostics = diagnostics,
            onRefresh = { viewModel.refreshDiagnostics() },
            onClear = { viewModel.clearDiagnostics() },
            onDismiss = { showDiagnostics = false },
        )
    }

    // ===== 可选添加对话框（v1.4.7.0） =====
    ImportCandidatesDialog(viewModel = viewModel)

    // ===== Venera 登录对话框（v1.3.0.0）=====
    val loggingIn by viewModel.loggingIn.collectAsState()
    val target = loginTarget
    if (target != null) {
        VeneraLoginDialog(
            source = target,
            loggingIn = target.id in loggingIn,
            loggedIn = viewModel.loginStates.collectAsState().value[target.id] == true,
            onConfirm = { account, password ->
                viewModel.login(target, account, password)
                loginTarget = null
            },
            onLogout = {
                viewModel.logout(target)
                loginTarget = null
            },
            onVerify = { viewModel.verifyLogin(target) },
            onDismiss = { loginTarget = null },
        )
    }
}

/**
 * Venera 源登录对话框（v1.3.0.0）。
 *
 * 输入账号密码调用源自己实现的 account.login；已登录时提供「退出登录」。
 */
@Composable
private fun VeneraLoginDialog(
    source: SourceInfo,
    loggingIn: Boolean,
    loggedIn: Boolean,
    onConfirm: (String, String) -> Unit,
    onLogout: () -> Unit,
    /** D14：主动探活一次登录态（服务端会话可能已过期） */
    onVerify: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!loggingIn) onDismiss() },
        title = { Text("登录 · ${source.name}") },
        text = {
            Column {
                Text(
                    text = "使用该漫画源的网站账号登录，会话将保存到本机",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = account,
                    onValueChange = { account = it },
                    label = { Text("账号 / 邮箱") },
                    singleLine = true,
                    enabled = !loggingIn,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !loggingIn,
                    visualTransformation = if (showPassword) {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    } else {
                        androidx.compose.ui.text.input.PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !loggingIn && account.isNotBlank() && password.isNotBlank(),
                onClick = { onConfirm(account, password) },
            ) { Text(if (loggingIn) "登录中…" else "登录") }
        },
        dismissButton = {
            Row {
                if (loggedIn) {
                    TextButton(
                        enabled = !loggingIn,
                        onClick = onVerify,
                    ) { Text("检测登录态") }
                    TextButton(
                        enabled = !loggingIn,
                        onClick = onLogout,
                    ) { Text("退出登录") }
                }
                TextButton(
                    enabled = !loggingIn,
                    onClick = onDismiss,
                ) { Text("取消") }
            }
        },
    )
}

/**
 * 源自定义设置项对话框（D18）。
 *
 * Venera 运行时没有 `setting` schema（`runtime.js` 也不枚举），所以这里不做「动态生成
 * 表单」，而是直接编辑源 `loadSetting(name)` 读的那批键：
 * `venera:setting:<源key>:<name>`。用户按源的文档 / 源码填名字即可，值原样传给源。
 */
@Composable
private fun VeneraSourceSettingDialog(
    source: SourceInfo,
    settings: Map<String, String>,
    onSave: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置项 · ${source.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "设置名要与源 JS 里 loadSetting('名字') 一致；值按字符串写入，" +
                        "源读取时会自动还原类型。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                if (settings.isEmpty()) {
                    Text(
                        text = "该源还没有自定义设置",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    settings.forEach { (key, raw) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = raw,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { onDelete(key) }) { Text("删除") }
                        }
                        HorizontalDivider()
                    }
                }
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("设置名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("值") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(name, value)
                    name = ""
                    value = ""
                },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

/**
 * 「可选添加」对话框（v1.4.7.0）。
 *
 * 当一份内容解析出多个源（legado 列表 / MoonTV 配置）时弹出，
 * 让用户勾选要添加哪些源，而不是一股脑全部导入。
 */
@Composable
internal fun ImportCandidatesDialog(viewModel: SourceManageViewModel) {
    val candidates by viewModel.importCandidates.collectAsState()
    val selectedIds by viewModel.selectedImportIds.collectAsState()
    val importing by viewModel.importingSelected.collectAsState()

    if (candidates.isEmpty()) return

    androidx.compose.runtime.LaunchedEffect(candidates) {
        viewModel.onImportCandidatesShown()
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!importing) viewModel.cancelImportCandidates() },
        title = { Text("选择要添加的源") },
        text = {
            Column {
                Text(
                    text = "解析出 ${candidates.size} 个源，勾选要添加的：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                // 全选 / 取消全选
                TextButton(
                    onClick = { viewModel.toggleSelectAllImportCandidates() },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(if (selectedIds.size == candidates.size) "取消全选" else "全选")
                }
                // 候选源列表（可滚动）
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp),
                ) {
                    items(candidates, key = { it.id }) { src ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.toggleImportCandidate(src.id) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Checkbox(
                                checked = src.id in selectedIds,
                                onCheckedChange = { viewModel.toggleImportCandidate(src.id) },
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = src.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${src.type.label()} · ${src.format.name}" +
                                        (if (src.author.isNotBlank()) " · ${src.author}" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedIds.isNotEmpty() && !importing,
                onClick = { viewModel.confirmImportSelected() },
            ) {
                Text(if (importing) "添加中…" else "添加（${selectedIds.size}）")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !importing,
                onClick = { viewModel.cancelImportCandidates() },
            ) { Text("取消") }
        },
    )
}

/**
 * 源规则编辑对话框。
 *
 * 展示并允许修改源的原始规则（JSON/JS/legado 文本），保存后重新解析并生效。
 */
@Composable
private fun SourceEditDialog(viewModel: SourceManageViewModel) {
    val editingSource by viewModel.editingSource.collectAsState()
    val editingContent by viewModel.editingContent.collectAsState()
    val editingLoading by viewModel.editingLoading.collectAsState()
    val editingSaving by viewModel.editingSaving.collectAsState()

    val source = editingSource ?: return

    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!editingSaving) viewModel.closeEditSource() },
        title = { Text("编辑源规则") },
        text = {
            Column {
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "${source.format.name} · ${source.type.label()} · v${source.version}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // v1.9.8.3：网络书的「目录规则」就在这份文本里（legado 源为 ruleToc），
                // 阅读页没有单独的目录规则按钮——那是本地书分章规则的入口，别找错地方。
                Text(
                    text = "目录规则：ruleToc（chapterList / chapterName / chapterUrl）；" +
                        "正文规则：ruleContent。改完保存即生效。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(8.dp))
                if (editingLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.CircularProgressIndicator()
                    }
                } else {
                    androidx.compose.material3.OutlinedTextField(
                        value = editingContent,
                        onValueChange = viewModel::setEditingContent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        ),
                        placeholder = { Text("在此编辑源规则（JSON / JS / legado）…") },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !editingLoading && !editingSaving,
                onClick = { viewModel.saveEditingSource() },
            ) { Text(if (editingSaving) "保存中…" else "保存") }
        },
        dismissButton = {
            TextButton(
                enabled = !editingSaving,
                onClick = { viewModel.closeEditSource() },
            ) { Text("取消") }
        },
    )
}

/**
 * 表格视图：以表格形式展示源列表。
 */
@Composable
private fun SourceTableView(
    sources: List<SourceInfo>,
    testResults: Map<String, Boolean> = emptyMap(),
    testing: Set<String> = emptySet(),
    unreadable: Set<String> = emptySet(),
    /** B5：健康档位（表格视图与卡片视图保持同一套标注） */
    healthResults: Map<String, HealthRecord> = emptyMap(),
    onToggle: (SourceInfo) -> Unit,
    onEdit: (SourceInfo) -> Unit,
    onDelete: (SourceInfo) -> Unit,
    onAssignGroup: (SourceInfo) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 表头
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            TableCell("名称", 2.0f)
            TableCell("类型", 0.8f)
            TableCell("分组", 1f)
            TableCell("状态", 1f)
            TableCell("启用", 0.9f)
            TableCell("操作", 1.4f)
        }
        HorizontalDivider()

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(sources, key = { it.id }) { source ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TableCell(source.name, 2.0f)
                    TableCell(source.type.label(), 0.8f)
                    TableCell(
                        text = source.groupName.ifBlank { "未分组" },
                        weight = 1.0f,
                        onClick = { onAssignGroup(source) },
                    )
                    val status = statusOf(source.id, testing, testResults, unreadable)
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SourceTestBadge(status)
                        SourceHealthBadge(verdictOf(source.id, healthResults))
                    }
                    Row(modifier = Modifier.weight(0.9f)) {
                        Switch(
                            checked = source.enabled,
                            onCheckedChange = { onToggle(source) },
                        )
                    }
                    Row(modifier = Modifier.weight(1.4f)) {
                        TextButton(onClick = { onEdit(source) }) { Text("编辑") }
                        TextButton(onClick = { onDelete(source) }) { Text("删除") }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TableCell(
    text: String,
    weight: Float,
    onClick: (() -> Unit)? = null,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .weight(weight)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    )
}

/** SourceType 中文标签 */
private fun SourceType.label(): String = when (this) {
    SourceType.NOVEL -> "小说"
    SourceType.COMIC -> "漫画"
    SourceType.VIDEO -> "视频"
}

/**
 * 类型筛选栏（小说 / 漫画 / 视频）。
 */
@Composable
private fun TypeFilterBar(
    selected: SourceType?,
    onSelect: (SourceType?) -> Unit,
) {
    data class TypeOption(val type: SourceType?, val label: String)

    val types = listOf(
        TypeOption(null, "全部"),
        TypeOption(SourceType.NOVEL, "小说"),
        TypeOption(SourceType.COMIC, "漫画"),
        TypeOption(SourceType.VIDEO, "视频"),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        types.forEach { option ->
            FilterChip(
                selected = selected == option.type,
                onClick = { onSelect(option.type) },
                label = { Text(option.label) },
            )
        }
    }
}

/**
 * 漫画源二级格式筛选栏（v1.3.0.0）：全部分类下按源格式再分一级菜单，
 * Venera 源（独立 WebView 运行时，支持账号登录）与 legado 漫画源分开管理。
 */
@Composable
private fun FormatFilterBar(
    selected: SourceFormat?,
    onSelect: (SourceFormat?) -> Unit,
) {
    data class FormatOption(val format: SourceFormat?, val label: String)

    val options = listOf(
        FormatOption(null, "全部漫画"),
        FormatOption(SourceFormat.LEGADO, "legado"),
        FormatOption(SourceFormat.VENERA, "Venera"),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            FilterChip(
                selected = selected == option.format,
                onClick = { onSelect(option.format) },
                label = { Text(option.label) },
            )
        }
    }
}

/**
 * 分类筛选栏（横向滚动的 FilterChip）。
 */
@Composable
private fun CategoryFilterBar(
    categories: List<String>,
    counts: Map<String, Int>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // "全部" chip
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text("全部 ${counts.values.sum()}") },
            )
        }
        items(categories) { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(if (selected == category) null else category) },
                label = { Text("$category ${counts[category] ?: 0}") },
            )
        }
    }
}

/** 「未分组」筛选项的内部 key（含 NUL，用户输入的名字不可能撞上） */
private const val UNGROUPED_KEY = "\u0000__ungrouped__"

/**
 * 用户自定义分组筛选栏（v1.9.3.0）。
 *
 * 与下面那行「智能分类」是两套独立维度：分类按源名关键词自动推断、只读；
 * 分组由用户新建 / 改名 / 删除，并且会直接成为搜索页的「按分组搜索」选项。
 */
@Composable
private fun GroupFilterBar(
    groups: List<String>,
    counts: Map<String, Int>,
    /** 自动推断类别，作为只读分组并进来（v1.9.4.0） */
    autoGroups: List<String> = emptyList(),
    autoCounts: Map<String, Int> = emptyMap(),
    ungroupedCount: Int,
    total: Int,
    selected: String?,
    onSelect: (String?) -> Unit,
    onCreate: () -> Unit,
    onManage: () -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text("全部 $total") },
            )
        }
        item {
            FilterChip(
                selected = selected == UNGROUPED_KEY,
                onClick = { onSelect(if (selected == UNGROUPED_KEY) null else UNGROUPED_KEY) },
                label = { Text("未分组 $ungroupedCount") },
            )
        }
        items(groups) { group ->
            FilterChip(
                selected = selected == group,
                onClick = { onSelect(if (selected == group) null else group) },
                label = { Text("$group ${counts[group] ?: 0}") },
            )
        }
        items(autoGroups) { group ->
            FilterChip(
                selected = selected == group,
                onClick = { onSelect(if (selected == group) null else group) },
                label = {
                    Text(
                        "${com.novelreader.core.util.SourceGroups.categoryOf(group)}·自动 " +
                            "${autoCounts[group] ?: 0}",
                    )
                },
            )
        }
        item {
            FilterChip(
                selected = false,
                onClick = onCreate,
                label = { Text("＋ 新建分组") },
            )
        }
        item {
            TextButton(onClick = onManage) { Text("管理") }
        }
    }
}

/** 分组管理：新建 / 重命名 / 删除，都在这一个弹窗里完成（v1.9.3.0） */
@Composable
private fun GroupManageDialog(
    groups: List<String>,
    /** 当前筛选结果里的源数量（用于「一键把这一批归成一组」） */
    currentCount: Int,
    onCreate: (String) -> Unit,
    onGroupCurrent: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理源分组") },
        text = {
            Column {
                Text(
                    text = "分组可以在搜索页一次选中整组源。删除分组只会把源移回「未分组」，不会删源。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (groups.isEmpty()) {
                    Text(
                        text = "还没有分组，在下面输入名字新建一个。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                        items(groups) { group ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = group,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { renameTarget = group }) { Text("重命名") }
                                TextButton(onClick = { deleteTarget = group }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("新分组名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // 同一站点常被导入十几个变体：先用搜索框筛出这一批，再一键建组并归类，
                // 之后就能在搜索页直接「按分组搜索」（v1.9.3.0）
                if (currentCount > 0) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        enabled = input.isNotBlank(),
                        onClick = {
                            onGroupCurrent(input)
                            input = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("把当前筛选的 $currentCount 个源建为一组并归入")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.isNotBlank(),
                onClick = {
                    onCreate(input)
                    input = ""
                },
            ) { Text("新建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    renameTarget?.let { old ->
        var name by remember(old) { mutableStateOf(old) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名分组") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("分组名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onRename(old, name)
                        renameTarget = null
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } },
        )
    }

    deleteTarget?.let { name ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除分组「$name」") },
            text = { Text("组内源会移回「未分组」，源本身不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(name)
                    deleteTarget = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

/** 给一个 / 一批源设置分组（v1.9.3.0）；也支持直接输入新名字「新建并放入」 */
@Composable
private fun AssignGroupDialog(
    groups: List<String>,
    count: Int,
    onAssign: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置分组（$count 个源）") },
        text = {
            Column {
                Text(
                    text = "选一个已有分组，或输入新名字直接新建并放入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                    item {
                        TextButton(onClick = { onAssign("") }) { Text("未分组（移出分组）") }
                    }
                    items(groups) { group ->
                        TextButton(onClick = { onAssign(group) }) { Text(group) }
                    }
                }
                androidx.compose.material3.OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("新分组名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.isNotBlank(),
                onClick = { onAssign(input) },
            ) { Text("新建并放入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SourceCard(
    source: SourceInfo,
    onToggle: () -> Unit,
    onEdit: () -> Unit = {},
    onDelete: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    testStatus: SourceTestStatus = SourceTestStatus.UNKNOWN,
    /** B5 健康档位：正常 / 偏慢 / 失效；UNKNOWN 不显示 */
    verdict: HealthVerdict = HealthVerdict.UNKNOWN,
    onLongClick: () -> Unit = {},
    onSelectToggle: () -> Unit = {},
    /** Venera 源登录态（非 Venera 源恒 false），v1.3.0.0 */
    loggedIn: Boolean = false,
    /** 正在登录中（转圈文案） */
    loggingIn: Boolean = false,
    /** 点击「登录」按钮（仅 Venera 源） */
    onLogin: () -> Unit = {},
    /** 点击「设置项」按钮（D18，仅 Venera 源） */
    onSettings: () -> Unit = {},
    /** 点击分组标签：把这个源放进某个用户分组（v1.9.3.0） */
    onAssignGroup: () -> Unit = {},
    /** 手动排序模式（v1.5.8.0；v1.5.9.0 起为拖拽）：显示拖拽把手 */
    manualMode: Boolean = false,
    /** 是否正在被拖拽（拖拽中提升阴影） */
    dragging: Boolean = false,
    /** 拖拽把手的手势 modifier（在 ReorderableItemScope 内构造，v1.5.9.0） */
    dragHandleModifier: Modifier = Modifier,
) {
    val cardModifier = Modifier
        .fillMaxWidth()
        .then(
            if (selectionMode) {
                Modifier.clickable(onClick = onSelectToggle)
            } else if (manualMode) {
                // 手动模式：整卡长按拖动（手势在 dragHandleModifier 里），点击保持可切换
                Modifier.then(dragHandleModifier)
            } else {
                Modifier.combinedClickable(onClick = {}, onLongClick = onLongClick)
            }
        )
    Card(
        modifier = cardModifier,
        colors = if (selected) {
            androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            )
        } else {
            androidx.compose.material3.CardDefaults.cardColors()
        },
        elevation = if (dragging) {
            androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 8.dp)
        } else {
            androidx.compose.material3.CardDefaults.cardElevation()
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (manualMode) {
                // 拖拽把手（视觉提示，长按整卡即可拖动，v1.5.9.0）
                Icon(
                    imageVector = Icons.Filled.DragHandle,
                    contentDescription = "拖动排序",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            if (selectionMode) {
                androidx.compose.material3.Checkbox(
                    checked = selected,
                    onCheckedChange = { onSelectToggle() },
                )
                Spacer(Modifier.width(4.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = source.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    TypeBadge(source.type)
                    if (source.category.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        CategoryBadge(source.category)
                    }
                    if (testStatus != SourceTestStatus.UNKNOWN) {
                        Spacer(Modifier.width(6.dp))
                        SourceTestBadge(testStatus)
                    }
                    // B5 健康徽标：颜色区分「正常 / 偏慢 / 失效」，UNKNOWN 不占位
                    if (verdict != HealthVerdict.UNKNOWN) {
                        Spacer(Modifier.width(6.dp))
                        SourceHealthBadge(verdict)
                    }
                    if (source.format == SourceFormat.VENERA && loggedIn) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "已登录",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF2E7D32),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${source.format.name} · v${source.version}" +
                        (if (source.author.isNotEmpty()) " · ${source.author}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 分组标签本身就是「设置分组」的入口：未分组的源也常驻一行，
                // 免得用户找不到从哪里把源加进新建的分组（v1.9.3.0）
                Text(
                    text = if (source.groupName.isBlank()) {
                        "分组：未分组（点此设置）"
                    } else {
                        "分组：${source.groupName}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (source.groupName.isBlank()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onAssignGroup),
                )
                if (source.desc.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = source.desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!selectionMode) {
                Switch(checked = source.enabled, onCheckedChange = { onToggle() })
                // Venera 源：登录按钮（v1.3.0.0）
                if (source.format == SourceFormat.VENERA) {
                    TextButton(onClick = onLogin) {
                        Text(
                            when {
                                loggingIn -> "登录中…"
                                loggedIn -> "已登录"
                                else -> "登录"
                            }
                        )
                    }
                    // D18：源自定义设置项（名字与源 JS 的 loadSetting('name') 对应）
                    TextButton(onClick = onSettings) { Text("设置项") }
                }
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

@Composable
private fun TypeBadge(type: SourceType) {
    val label = when (type) {
        SourceType.NOVEL -> "小说"
        SourceType.COMIC -> "漫画"
        SourceType.VIDEO -> "视频"
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun CategoryBadge(category: String) {
    Text(
        text = category,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.tertiary,
    )
}

/** 由「连通性结果 + 目录可读性」合成展示状态（v1.7.4.0，v1.7.6.5 起无目录 = 失效） */
private fun statusOf(
    id: String,
    testing: Set<String>,
    testResults: Map<String, Boolean>,
    unreadable: Set<String>,
): SourceTestStatus = when {
    id in testing -> SourceTestStatus.TESTING
    // 搜得到但读不了目录：判为失效，只是标签上交代失效原因
    testResults[id] == false -> if (id in unreadable) SourceTestStatus.PARTIAL else SourceTestStatus.FAILED
    testResults[id] == true -> if (id in unreadable) SourceTestStatus.PARTIAL else SourceTestStatus.OK
    else -> SourceTestStatus.UNKNOWN
}

/**
 * 源可用性检测状态。
 *
 * [PARTIAL]（v1.7.4.0）= **搜得到但读不了目录**：站还通、搜索也返回结果，
 * 但目录规则对不上改版后的页面（52PO小说这类），点进去一本都读不了。
 *
 * v1.7.6.5 起 [PARTIAL] 在结论上**等同于失效**（计入 `failedCount`，
 * 「禁用失效 / 删除失效」会一并处理），保留独立状态只是让用户知道
 * 它为什么失效 —— 不是连不上，而是目录取不到。
 */
enum class SourceTestStatus { UNKNOWN, TESTING, OK, PARTIAL, FAILED }

/** 源可用性徽标 */
@Composable
private fun SourceTestBadge(status: SourceTestStatus) {
    val (label, color) = when (status) {
        SourceTestStatus.TESTING -> "检测中" to MaterialTheme.colorScheme.onSurfaceVariant
        SourceTestStatus.OK -> "可用" to Color(0xFF2E7D32)
        SourceTestStatus.PARTIAL -> "失效·无目录" to MaterialTheme.colorScheme.error
        SourceTestStatus.FAILED -> "疑似失效" to MaterialTheme.colorScheme.error
        SourceTestStatus.UNKNOWN -> return
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
    )
}

// ===== B5 健康档位配色 =====
// 与「已登录」「可用」用的是同一个绿；橙 / 红取中间明度，深色模式下也不刺眼。
private val HealthColorOk = Color(0xFF2E7D32)
private val HealthColorSlow = Color(0xFFEF6C00)

/**
 * 从健康记录取档位。
 *
 * 记录里本来存的就是成败 + 耗时，这里再调一次 [SourceHealthChecker.verdict]
 * 而不是另存一个字段：阈值只在一处定义，改阈值不用改数据。
 * 没有记录 = UNKNOWN（未体检 / 本轮已清空），不显示徽标。
 */
private fun verdictOf(id: String, healthResults: Map<String, HealthRecord>): HealthVerdict {
    val record = healthResults[id] ?: return HealthVerdict.UNKNOWN
    return SourceHealthChecker.verdict(record.latencyMs, record.ok)
}

/** 健康档位徽标：HEALTHY「正常」绿 / SLOW「偏慢」橙 / DEAD「失效」红；UNKNOWN 不渲染 */
@Composable
private fun SourceHealthBadge(verdict: HealthVerdict) {
    val (label, color) = when (verdict) {
        HealthVerdict.HEALTHY -> "正常" to HealthColorOk
        HealthVerdict.SLOW -> "偏慢" to HealthColorSlow
        HealthVerdict.DEAD -> "失效" to MaterialTheme.colorScheme.error
        HealthVerdict.UNKNOWN -> return
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
    )
}

/** 检测摘要里的「正常 3」这种计数块（数字用对应档位色） */
@Composable
private fun HealthCount(label: String, count: Int, color: Color) {
    Text(
        text = "$label $count",
        style = MaterialTheme.typography.labelSmall,
        color = if (count > 0) color else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

/**
 * 错误诊断对话框（B12）。
 *
 * 数据来自 [SourceErrorLog.summarize]（进程内内存，重启即清空）：
 * 按最近出错时间倒序，展示每个源的累计失败次数、按操作分类的计数与最近一条消息。
 * 只读展示，不改动源本身；排查完可点「清空」把记录归零。
 */
@Composable
private fun SourceDiagnosticsDialog(
    diagnostics: List<SourceErrorLog.SourceDiagnostic>,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 格式化器只建一次：SimpleDateFormat 不是线程安全的，但这里只在主线程组合期使用
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("错误诊断（${diagnostics.size}）") },
        text = {
            Column {
                Text(
                    text = "统计自本次启动以来各源的操作失败，只存在内存里，重启后清空。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (diagnostics.isEmpty()) {
                    Text(
                        text = "暂无可诊断的错误记录",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                    ) {
                        items(diagnostics, key = { it.sourceId }) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = item.sourceName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${item.totalErrors} 次",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Text(
                                    text = buildString {
                                        // 按操作分类计数：哪个环节最容易挂，一眼能看出来
                                        append(
                                            item.byKind.entries
                                                .sortedByDescending { it.value }
                                                .joinToString(" · ") { "${it.key}×${it.value}" },
                                        )
                                        if (item.lastErrorAt > 0L) {
                                            if (isNotEmpty()) append(" · ")
                                            append(formatter.format(Date(item.lastErrorAt)))
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (item.lastMessage.isNotBlank()) {
                                    Text(
                                        text = item.lastMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = diagnostics.isNotEmpty(),
                onClick = onClear,
            ) { Text("清空", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRefresh) { Text("刷新") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}
