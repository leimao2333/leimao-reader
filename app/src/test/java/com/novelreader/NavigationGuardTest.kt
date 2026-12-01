package com.novelreader

import com.novelreader.ui.navigation.NavigationGuard
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 导航防抖（v1.9.8.2）。
 *
 * 书架卡片点击是「先加载目录、再导航」，加载期间连点会重复触发导航回调，
 * 表现为同一个详情页 / 阅读页被压进导航栈好几次。
 */
class NavigationGuardTest {

    private val ms = 1_000_000L

    @Before
    fun setUp() = NavigationGuard.reset()

    @After
    fun tearDown() = NavigationGuard.reset()

    @Test
    fun `同一路由在时间窗内只放行一次`() {
        val t0 = 1_000 * ms
        assertTrue(NavigationGuard.shouldNavigate("novel/1", 600, t0))
        // 连点：100ms 后、500ms 后都应被拦
        assertFalse(NavigationGuard.shouldNavigate("novel/1", 600, t0 + 100 * ms))
        assertFalse(NavigationGuard.shouldNavigate("novel/1", 600, t0 + 500 * ms))
        // 超过窗口后重新放行（用户从详情页返回再点）
        assertTrue(NavigationGuard.shouldNavigate("novel/1", 600, t0 + 700 * ms))
    }

    @Test
    fun `不同路由互不影响`() {
        val t0 = 2_000 * ms
        assertTrue(NavigationGuard.shouldNavigate("novel/1", 600, t0))
        assertTrue(NavigationGuard.shouldNavigate("comic/1", 600, t0 + 50 * ms))
        assertTrue(NavigationGuard.shouldNavigate("novel/1", 600, t0 + 100 * ms))
    }

    @Test
    fun `被拦下的点击不延长窗口`() {
        val t0 = 3_000 * ms
        assertTrue(NavigationGuard.shouldNavigate("novel/2", 600, t0))
        // 反复连点不应该把「可再次进入」的时间不断往后推
        repeat(10) { i ->
            assertFalse(NavigationGuard.shouldNavigate("novel/2", 600, t0 + (i * 50 + 10) * ms))
        }
        assertTrue(NavigationGuard.shouldNavigate("novel/2", 600, t0 + 610 * ms))
    }
}
