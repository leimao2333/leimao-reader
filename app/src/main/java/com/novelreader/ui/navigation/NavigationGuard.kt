package com.novelreader.ui.navigation

import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder

/**
 * 导航防抖（v1.9.8.2）。
 *
 * 书架 / 首页的卡片点击是「点一下 → 先加载目录 → 再导航」，加载期间界面没有反馈，
 * 用户很自然会连点几下；每一下都会走到导航回调，于是同一个详情页 / 阅读页
 * 被连续入栈好几次，返回时要一层层退出来。
 *
 * 这里按「目标路由」做时间窗判重：同一个路由在 [DEFAULT_WINDOW_MS] 内的重复调用
 * 直接丢弃。不同路由不受影响——点开 A 之后立刻点 B 仍然正常跳转。
 */
object NavigationGuard {

    /** 判重时间窗：覆盖连点（约 3~5 次/秒），又不会误伤「返回后再点同一本」 */
    const val DEFAULT_WINDOW_MS = 600L

    private var lastRoute: String? = null
    private var lastAtNanos: Long = 0L

    /**
     * 是否允许这次导航。
     *
     * @param route 目标路由（含参数）
     * @param windowMs 时间窗（毫秒）
     * @param nowNanos 当前时间（纳秒），仅测试注入
     */
    @Synchronized
    fun shouldNavigate(
        route: String,
        windowMs: Long = DEFAULT_WINDOW_MS,
        nowNanos: Long = System.nanoTime(),
    ): Boolean {
        val windowNanos = windowMs * 1_000_000
        if (route == lastRoute && nowNanos - lastAtNanos < windowNanos) return false
        lastRoute = route
        lastAtNanos = nowNanos
        return true
    }

    /** 清空状态（单测用） */
    @Synchronized
    fun reset() {
        lastRoute = null
        lastAtNanos = 0L
    }
}

/**
 * 带防抖的导航器：替换 `navController.navigate(route)` 的裸调用。
 *
 * 只拦截「纯路由」跳转（详情 / 阅读 / 播放）；带 [NavOptionsBuilder] 的跳转
 * （返回、清栈、popUpTo 等）保持原样，它们本来就是幂等的。
 */
class SafeNavigator(private val controller: NavHostController) {

    fun navigate(route: String) {
        if (!NavigationGuard.shouldNavigate(route)) return
        controller.navigate(route)
    }

    fun navigate(route: String, builder: NavOptionsBuilder.() -> Unit) {
        controller.navigate(route, builder)
    }
}
