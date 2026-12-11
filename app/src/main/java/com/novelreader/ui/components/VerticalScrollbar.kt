package com.novelreader.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 侧边垂直滚动条（v1.8.2.0）。
 *
 * Compose 的 Android 侧没有内置滚动条（`VerticalScrollbar` 只在 desktop 版有），
 * 这里按「列表状态 → 拇指位置/长度」自己画一个：
 * - 拇指长度按「可见高度 / 估算内容高度」算，内容不满一屏时**不显示**；
 * - 位置按首个可见项的比例算，拖动时用相反比例换算成滚动距离；
 * - 手指落在右侧的触控带内即可拖（静止时拇指 7dp、触控带 30dp；**按住即变粗**，
 *   拇指涨到 13dp、触控带涨到 52dp 并向内扩，见下）；
 * - 静止时半透明、滚动或拖动时加深，尽量不挡内容。
 *
 * 估算用的是可见项的平均高度，所以用 `items` 铺平列表时最准；分组卡片高低不一时
 * 拇指长度只是近似，但拖动方向和落点比例是对的，够用。
 *
 * ## v1.8.7.2：拖动改成「合并位移、单协程串行消费」（修 ANR）
 *
 * v1.8.7.1 在视频模块（3 列海报网格 + 长标题）拖滚动条会把主线程堵死 5s 以上，
 * bugreport 的 ANR 主线程栈是：
 *
 * ```
 * VerticalScrollbarKt$VerticalScrollbar$7$1.invokeSuspend(VerticalScrollbar.kt:96)
 *   → ScrollbarBox$2$1$4$1(VerticalScrollbar.kt:175)
 *   → AndroidComposeView.measureAndLayout → LazyGridMeasure
 *   → TextStringSimpleNode.measure → LineBreaker.nComputeLineBreaks
 * ```
 *
 * 原因是拖动回调里 `scope.launch { onScrollBy(...) }`：每个 MotionEvent 都新起一个
 * 协程，每个协程各自 `scrollBy` → 各自触发一次整张 LazyGrid 的重新测量。触摸采样
 * 率高于帧率时，一帧能塞进十几个 `scrollBy`，文字换行测量（最贵的一步）被反复重跑，
 * 主线程排不上输入事件，于是 Input dispatching timed out。
 *
 * 现在改成：拖动只往 `pendingDelta` 里累加位移，再用一个 conflated 信号唤醒**唯一**
 * 一个消费协程，由它串行执行。
 *
 * ## v1.8.7.5：大位移改成「按索引直跳」（合并位移还不够，ANR 仍在）
 *
 * 真机 ANR 记录（`data_app_anr`，v1.8.7.6）的主线程栈证明合并之后**依旧会卡死**，
 * 而且卡在同一个地方：
 *
 * ```
 * VerticalScrollbar → LazyGridState.scroll → LazyGridState.onScroll
 *   → forceRemeasure → LazyGridMeasure → Text.measure → LineBreaker.nComputeLineBreaks
 * ```
 *
 * 症结在于 `scrollBy` 是**同步**的、而且它会**逐项测量滚动路径上经过的每一个格子**。
 * 海报纸宽高比 2:3、三列布局下每行约 400px，而拇指拖 1px ≈ 内容滚 400px 以上
 * （3000 项的列表里这个比例能到 1:475）—— 快速下拉 800px 就是「一次 scrollBy 跳 1200 项」，
 * 上千个标题的换行测量挤在同一个帧里，5 秒都跑不完。
 *
 * 所以现在按位移大小分流：
 * - **小位移**（< 约一屏）：走 `scrollBy`，逐像素平滑，适合精细定位；
 * - **大位移**：换算成目标索引走 `scrollToItem` —— 懒加载布局只需组合**可见的那几项**，
 *   跳过中间上千项不做测量，代价从 O(跳过项数) 降到 O(可见项数)。
 *
 * 两条路都包在 `runCatching` 里：拖动过程中列表被新数据替换时，框架层偶发的
 * 回收时序异常只会让这一帧少滚一点，不会再把进程带崩。
 *
 * ## v1.8.7.5：按住变大 + 让开系统手势区
 *
 * 拇指一直是 6dp 的话，全面屏手势机型上很难按中：右侧边缘 20dp 左右是系统的返回手势带，
 * 手指一碰就被系统接管，而拇指本身又细，表现就是「按半天按不到，还老触发返回」。
 *
 * 现在两件事一起做：
 * 1. **按住就变大**：手指一落下（还没滑，也就没有触摸阈值的延迟）拇指 7dp → 13dp，
 *    并伴随一次轻震动。放大的方向是**向内**扩，不去抢屏幕最外侧那一条 —— 越靠中间
 *    越不容易被系统手势截走。
 * 2. **触控带一直是宽的**（v1.8.7.6 起固定 52dp）：一开始想让触控带也跟着按下变宽，
 *    结果按下瞬间节点重排，Compose 会取消正在进行的手势 —— 表现为「快速一甩完全不动，
 *    只有慢慢拖才生效」，正是用户抱怨的那种「按半天按不到」。现在触控带固定宽、
 *    只有拇指的绘制宽度做动画，手势节点不再重排。拇指本身仍是 7dp，视觉不吵。
 * 3. **不跟系统手势硬抢**：v1.8.7.5 一度给整条滚动条加过 `systemGestureExclusion()`，
 *    撞上系统「单边最多排除 200dp」的上限，实测没用又添乱，已移除；v1.9.8.5 改成
 *    只排除拇指附近一小块（见下），既贴边又不抢系统返回手势。
 *
 * 按下与拖动合在同一个 `pointerInput` 里（`awaitEachGesture` + 自己跟事件流）：拆成两个
 * 实测会在边缘互相干扰，按下根本没反应。拖动的手势检测一旦被重组重启，正在进行的
 * 拖动会当场断掉，所以滚动比例、首项索引都用 `rememberUpdatedState` 读最新值。
 *
 * ## v1.9.8.0：命中区对齐滑块 + 按下就有马达震动
 *
 * 旧版拿「距右边缘 16dp」当命中条件，而滑块实际画在距右 `(touchWidth - thumbWidth)/2`
 * 处（52dp 触控带下是 22.5~29.5dp）—— 两处根本不重叠。手指照着看得见的滑块按下去，
 * 事件全漏给下层卡片：要么拖不动，要么「按了滚动条却点开了视频」。现在改成按滑块
 * 的实际绘制范围算命中区，并给横向 / 纵向都留容错。
 *
 * 事件消费也收紧了：只有累计位移超过触摸阈值、确认是拖动之后才 `consume`；
 * UP 事件一律不吞，下层卡片的 `clickable` 能正常收到抬起。纯点击 / 轻微抖动
 * 不会再被当成拖动，也就不会「按过一次滚动条后视频点不开」。
 *
 * 震动改成按下命中即触发一次短震（`Vibrator` 真实马达，兼容 API 24），不再等产生
 * 位移；无马达的设备回退到 Compose 的 haptic。
 *
 * ## v1.9.8.5：贴边 + 拇指局部手势排除
 *
 * 用户要求滚动条必须贴屏幕右缘。整条做 `systemGestureExclusion` 会撞上系统
 * 「单边最多排除 200dp」的上限，所以只让拇指附近一块 24dp 宽、随拇指移动的区域
 * 排除手势：按下拇指不再被系统返回手势截走，其他区域的返回手势不受影响。
 *
 * 滚动条同时改成覆盖在内容上，不再单独占窄栏；内容与拇指之间只留 8dp。
 * 最右一列卡片的右边缘点击仍然放行 —— 只有最外侧 12dp 或拇指本身接管事件。
 */
@Composable
fun VerticalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    thumbWidth: Dp = 7.dp,
    /** 触控带宽度（v1.8.7.6 起固定生效） */
    touchWidth: Dp = 30.dp,
    /** 按住 / 拖动时的拇指宽度（v1.8.7.5）：比静止态粗近一倍，手指按上去才看得见、抓得住 */
    pressedThumbWidth: Dp = 13.dp,
    /** 触控带宽度（向内扩，避开屏幕最外侧的系统返回手势带）；实际取它与 [touchWidth] 的较大者 */
    pressedTouchWidth: Dp = 52.dp,
    minThumbHeight: Dp = 36.dp,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    ScrollbarBox(
        totalItems = listState.layoutInfo.totalItemsCount,
        visibleSizes = listState.layoutInfo.visibleItemsInfo.map { it.size },
        firstIndex = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0,
        firstOffsetFraction = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.let { info ->
            if (info.size > 0) info.offset.toFloat() / info.size else 0f
        } ?: 0f,
        visibleCount = listState.layoutInfo.visibleItemsInfo.size,
        scrolling = listState.isScrollInProgress,
        onScrollBy = { delta -> listState.scrollBy(delta) },
        onScrollToIndex = { index -> listState.scrollToItem(index) },
        modifier = modifier,
        thumbWidth = thumbWidth,
        touchWidth = touchWidth,
        pressedThumbWidth = pressedThumbWidth,
        pressedTouchWidth = pressedTouchWidth,
        minThumbHeight = minThumbHeight,
        color = color,
    )
}

/** 网格版滚动条（标签搜索的分类网格在用） */
@Composable
fun VerticalScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    thumbWidth: Dp = 7.dp,
    /** 触控带宽度（v1.8.7.6 起固定生效） */
    touchWidth: Dp = 30.dp,
    /** 按住 / 拖动时的拇指宽度（v1.8.7.5）：比静止态粗近一倍，手指按上去才看得见、抓得住 */
    pressedThumbWidth: Dp = 13.dp,
    /** 触控带宽度（向内扩，避开屏幕最外侧的系统返回手势带）；实际取它与 [touchWidth] 的较大者 */
    pressedTouchWidth: Dp = 52.dp,
    minThumbHeight: Dp = 36.dp,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val first = gridState.layoutInfo.visibleItemsInfo.minByOrNull { it.offset.y }
    ScrollbarBox(
        totalItems = gridState.layoutInfo.totalItemsCount,
        visibleSizes = gridState.layoutInfo.visibleItemsInfo.map { it.size.height },
        firstIndex = first?.index ?: 0,
        firstOffsetFraction = first?.let { info ->
            if (info.size.height > 0) info.offset.y.toFloat() / info.size.height else 0f
        } ?: 0f,
        visibleCount = gridState.layoutInfo.visibleItemsInfo.size,
        scrolling = gridState.isScrollInProgress,
        onScrollBy = { delta -> gridState.scrollBy(delta) },
        onScrollToIndex = { index -> gridState.scrollToItem(index) },
        modifier = modifier,
        thumbWidth = thumbWidth,
        touchWidth = touchWidth,
        pressedThumbWidth = pressedThumbWidth,
        pressedTouchWidth = pressedTouchWidth,
        minThumbHeight = minThumbHeight,
        color = color,
    )
}

/**
 * 滚动条本体：两个重载都把「列表长什么样」抽成这几个标量后走这里。
 *
 * @param onScrollBy 精细滚动（小位移）
 * @param onScrollToIndex 直接跳到某个索引（大位移，避免逐项测量）
 */
@Composable
private fun ScrollbarBox(
    totalItems: Int,
    visibleSizes: List<Int>,
    firstIndex: Int,
    firstOffsetFraction: Float,
    visibleCount: Int,
    scrolling: Boolean,
    onScrollBy: suspend (Float) -> Unit,
    onScrollToIndex: suspend (Int) -> Unit,
    modifier: Modifier,
    thumbWidth: Dp,
    touchWidth: Dp,
    pressedThumbWidth: Dp,
    pressedTouchWidth: Dp,
    minThumbHeight: Dp,
    color: Color,
) {
    // 空列表 / 还没布局出来：整个滚动条不占位也不响应
    if (totalItems <= 0 || visibleSizes.isEmpty()) return

    val density = LocalDensity.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    // 真实马达反馈：Compose 的 performHapticFeedback 在部分机型上等于没震，
    // 这里直接走系统 Vibrator；无马达的设备（模拟器等）再回退到 haptic。
    val vibrator = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
    fun bump() {
        if (vibrator?.hasVibrator() == true) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(14L, 70))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(14L)
            }
        } else {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    var dragging by remember { mutableStateOf(false) }
    // 手指一落下就置位（不等触摸阈值），拇指随之变粗 —— 「按到了」这件事要立刻有反馈
    var pressed by remember { mutableStateOf(false) }
    val expanded = pressed || dragging

    val curThumbWidth by animateDpAsState(
        targetValue = if (expanded) pressedThumbWidth else thumbWidth,
        animationSpec = tween(durationMillis = 120),
        label = "scrollbarThumbWidth",
    )
    // 触控带宽度**固定**取放大后的值，不跟着按下动画（v1.8.7.6）：
    // 一旦让这个宽度参与动画，按下瞬间节点就要重排，而重排会让 Compose 取消
    // 正在进行的手势 —— 表现是「快速一甩（<120ms）完全不动，只有慢慢拖才生效」。
    // 宁可一直用宽的那条：拇指仍然只有 7dp，视觉不吵，按中的容错还更大。
    val fixedTouchWidth = pressedTouchWidth.coerceAtLeast(touchWidth)

    // 拖动位移先攒这里，由下面唯一一个协程串行取走；conflated 信号保证「一帧只唤醒一次」
    val pendingDelta = remember { AtomicReference(0f) }
    // 轨道点击的目标索引也走同一个消费协程：AwaitPointerEventScope 是受限协程，
    // 不能在手势里直接调用 onScrollToIndex 这个 suspend 函数。
    val pendingJump = remember { AtomicReference<Int?>(null) }
    val scrollSignal = remember { Channel<Unit>(Channel.CONFLATED) }
    val currentOnScrollBy = rememberUpdatedState(onScrollBy)
    val currentOnScrollToIndex = rememberUpdatedState(onScrollToIndex)
    // 消费协程不会因为索引变化而重启，所以要读**最新**的首项索引（每次跳转后都会更新）
    val latestFirstIndex = rememberUpdatedState(firstIndex)

    BoxWithConstraints(
        // 宽度固定（见 fixedTouchWidth 的说明）：放大只改拇指的绘制宽度，
        // 右侧边缘位置不变，手势节点不重排，快速拖动才不会被打断
        modifier = modifier
            .fillMaxHeight()
            .width(fixedTouchWidth),
    ) {
        val viewportPx = constraints.maxHeight.toFloat()
        if (viewportPx <= 0f) return@BoxWithConstraints

        val visiblePx = visibleSizes.sum().toFloat().coerceAtLeast(1f)
        val avgItemPx = visiblePx / visibleSizes.size
        // 内容总高度：可见项平均高 × 总项数。项数与可见数相同说明只有一屏，不需要滚动条
        val contentPx = max(viewportPx, avgItemPx * totalItems)
        if (contentPx <= viewportPx * 1.02f) return@BoxWithConstraints

        // 超过这个位移就改用「按索引直跳」：一屏以内的位移走 scrollBy 才既平滑又便宜
        val jumpThresholdPx = viewportPx * 0.9f
        // 每滚 1px 大致前进多少项（网格里一行多项，但比例关系一致）
        val itemsPerPx = totalItems / contentPx

        // 键**只能放 scrollSignal**（v1.8.7.6 修）：这两个换算值随 totalItems 变，
        // 而结果是一边翻页一边往列表里加的 —— 键一变，下面这个消费协程就被重启，
        // 攒着的位移跟着一起丢，表现是「数据还在涨的时候怎么甩都甩不动」。
        // 要读最新值一律走 rememberUpdatedState，不要拿它们当 LaunchedEffect 的键。
        val latestJumpThreshold = rememberUpdatedState(jumpThresholdPx)
        val latestItemsPerPx = rememberUpdatedState(itemsPerPx)
        val latestTotalItems = rememberUpdatedState(totalItems)

        LaunchedEffect(scrollSignal) {
            for (signal in scrollSignal) {
                val jump = pendingJump.getAndSet(null)
                if (jump != null) {
                    runCatching { currentOnScrollToIndex.value(jump) }
                        .onFailure { android.util.Log.w("Scrollbar", "轨道跳转失败", it) }
                    continue
                }
                val pending = pendingDelta.getAndSet(0f)
                if (pending == 0f) continue
                if (abs(pending) >= latestJumpThreshold.value) {
                    // 大位移：直接落到估算索引。LazyGrid 只组合可见行，
                    // 不会像 scrollBy 那样把中间经过的每一项都测一遍。
                    val target = (latestFirstIndex.value + pending * latestItemsPerPx.value)
                        .roundToInt()
                        .coerceIn(0, (latestTotalItems.value - 1).coerceAtLeast(0))
                    runCatching { currentOnScrollToIndex.value(target) }
                        .onFailure {
                            android.util.Log.w("Scrollbar", "跳转失败，丢弃本次位移", it)
                        }
                } else {
                    runCatching { currentOnScrollBy.value(pending) }
                        .onFailure {
                            android.util.Log.w("Scrollbar", "scrollBy 失败，丢弃本次位移", it)
                        }
                }
            }
        }

        val minThumbPx = with(density) { minThumbHeight.toPx() }
        // 拇指封顶 30% 视口（v1.9.7.2，原 40%）：搜索结果常常只比一屏多一点，
        // 按比例算出来的拇指能占四成屏高，纵向命中区太大，最右一列的卡片就点不中。
        // 封顶到 30% 后仍是能看出比例的滑块，命中区也跟着收窄。
        val maxThumbPx = (viewportPx * 0.3f).coerceAtLeast(minThumbPx.coerceAtMost(viewportPx))
        val thumbPx = (viewportPx * viewportPx / contentPx)
            .coerceIn(minThumbPx.coerceAtMost(viewportPx), maxThumbPx)
        val maxThumbTop = (viewportPx - thumbPx).coerceAtLeast(0f)

        // 首项已滚出去的部分也算进度，避免整项跳动
        val scrollableItems = (totalItems - visibleCount).coerceAtLeast(1)
        val progress = ((firstIndex + firstOffsetFraction) / scrollableItems).coerceIn(0f, 1f)
        val thumbTop = progress * maxThumbTop

        // 拖 1px 拇指 → 内容滚多少 px。用 rememberUpdatedState 让手势闭包始终读最新值，
        // 又不会因为数值变化重启 pointerInput（重启会中断正在进行的拖动）
        val scrollRatio = if (maxThumbTop > 0f) (contentPx - viewportPx) / maxThumbTop else 1f
        val ratioState = rememberUpdatedState(scrollRatio)

        // 三档：静止最淡、列表自己滚动时略深、按住拖动时最深（这时它是「正在用的控件」）
        val alpha by animateFloatAsState(
            targetValue = when {
                expanded -> 0.85f
                scrolling -> 0.55f
                else -> 0.30f
            },
            label = "scrollbarAlpha",
        )

        // 拇指位置 / 高度要在手势里读，用 rememberUpdatedState 避免数值变化重启 pointerInput
        val thumbTopState = rememberUpdatedState(thumbTop)
        val thumbHeightState = rememberUpdatedState(thumbPx)

        // v1.9.8.5：滚动条贴屏幕右缘时，系统右缘返回手势会先截走触摸，
        // 表现是「一拖就退回上一页」。整条滚动条做 systemGestureExclusion 会撞上
        // 系统「单边最多排除 200dp」的上限；这里只跟拇指走一小块（24dp × 拇指高 + 48dp），
        // 足以覆盖按下点，又不会把整条右边的手势都禁掉。
        val exclusionPadPx = with(density) { 24.dp.toPx() }
        val exclusionTop = (thumbTop - exclusionPadPx / 2f).coerceIn(0f, viewportPx)
        val exclusionBottom = (thumbTop + thumbPx + exclusionPadPx / 2f)
            .coerceIn(0f, viewportPx)
        val exclusionHeight = (exclusionBottom - exclusionTop).coerceAtLeast(1f)

        // 跟手区域只贴右缘：外侧 12dp 归滚动条，内侧留给卡片点击。
        // 覆盖在内容上后，如果整条 24dp 都吃事件，最右一列卡片的右边缘会被误触。
        val edgeTouchPx = with(density) { 12.dp.toPx() }

        // 避开系统返回手势：区域跟着拇指移动，按下拇指时系统不会把这次触摸判成返回
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, exclusionTop.roundToInt()) }
                .width(fixedTouchWidth)
                .height(with(density) { exclusionHeight.toDp() })
                .systemGestureExclusion(),
        )

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(fixedTouchWidth)
                // 一个手势处理器管两件事：按下 → 立刻放大 + 震动；同时开始跟手。
                // 以前拆成两个 pointerInput（一个观察按下、一个检测拖动），实测在边缘
                // 会互相干扰，按下根本没反应 —— 合成一个最稳。
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // v1.9.8.1：整条触控带都接。独立窄栏里它不与卡片重叠了，
                        // 还按滑块绘制范围去裁，只会让「点在轨道上」变成完全没反应。
                        if (down.position.x < 0f || down.position.x > constraints.maxWidth) {
                            return@awaitEachGesture
                        }
                        val top = thumbTopState.value
                        val bottom = top + thumbHeightState.value
                        val verticalSlop = with(density) { 6.dp.toPx() }
                        val onThumb = down.position.y >= top - verticalSlop &&
                            down.position.y <= bottom + verticalSlop
                        // v1.9.8.5：只有最外侧 12dp 或拇指本身接管；内侧直接放行，
                        // 让下面卡片的 clickable 正常收到事件。
                        val nearEdge = down.position.x >= constraints.maxWidth - edgeTouchPx
                        if (!onThumb && !nearEdge) return@awaitEachGesture
                        pressed = true
                        // 手指一落下就有马达反馈，不再等产生位移
                        bump()
                        if (!onThumb) {
                            // 点在轨道而非滑块上：按落点比例直接跳，和同类型软件一致。
                            // 以前这段根本没处理，用户点了就是「没反应」。
                            val target = (down.position.y / viewportPx * latestTotalItems.value)
                                .roundToInt()
                                .coerceIn(0, (latestTotalItems.value - 1).coerceAtLeast(0))
                            pendingJump.set(target)
                            scrollSignal.trySend(Unit)
                        }
                        var moved = false
                        var accumulatedDy = 0f
                        val touchSlop = with(density) { 3.dp.toPx() }
                        try {
                            // 不用 drag()，自己跟事件流（v1.8.7.6 真机定位）：
                            // drag() 只对 Move 事件吐位移、会忽略 UP——而快速一甩时
                            // （事件间隔小于一帧）管线可能一个 Move 都没派出来，
                            // 最后那 900px 全压在 UP 上，drag() 直接返回 0，表现就是
                            // 「甩得越快越不动」。自己跟流则 MOVE 与 UP 的位移都收。
                            val pointerId = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                    ?: break
                                // 顺序不能反（v1.8.7.6 修）：positionChange() 在事件已被消费时
                                // **恒返回 0**，先 consume() 再读位移，等于永远读到 0 ——
                                // 表现就是「滚动条把触摸吃掉了，但列表一格不动」。
                                val dy = change.positionChange().y
                                if (dy != 0f) {
                                    accumulatedDy += dy
                                    // v1.9.8.0：**先判定拖动、再 consume**。轻微抖动（<3dp）
                                    // 当成点击，不吞任何事件；确认是拖动后才接管。
                                    // 旧代码一有位移就 consume，连 UP 都吞，下层卡片的
                                    // clickable 收不到抬起 → 「按过一次滚动条后视频点不开」。
                                    if (abs(accumulatedDy) >= touchSlop) moved = true
                                    if (moved) {
                                        dragging = true
                                        // UP 一律不 consume：快速一甩时最后一段位移可能
                                        // 全压在 UP 上，位移照收，但抬起事件要还给卡片。
                                        if (change.pressed) change.consume()
                                        // 只累加、不启协程：真正滚动由上面的消费协程合并执行
                                        pendingDelta.updateAndGet { it + dy * ratioState.value }
                                        scrollSignal.trySend(Unit)
                                    }
                                }
                                if (!change.pressed) break
                            }
                        } finally {
                            // 松手后**不丢弃**最后一段位移：那是用户拖到的位置，
                            // 丢掉的表现就是「拖到底松手，结果停在半路」。
                            pressed = false
                            dragging = false
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    // v1.9.8.5：视觉上贴屏幕右缘；拖动被系统返回手势截走的问题
                    // 交给上面的「拇指附近手势排除区」处理，不再靠把滚动条往里挪。
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, thumbTop.roundToInt()) }
                    .width(curThumbWidth)
                    .height(with(density) { thumbPx.toDp() })
                    .background(color.copy(alpha = alpha), RoundedCornerShape(50)),
            )
        }
    }
}
