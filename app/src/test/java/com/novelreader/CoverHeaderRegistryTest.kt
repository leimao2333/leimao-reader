package com.novelreader

import com.novelreader.core.image.CoverHeaderRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 封面请求头注册表（v1.9.7.1）。
 *
 * 重点验证 [CoverHeaderRegistry.registerIfAbsent]：适配器补的「站点级兜底头」
 * 不能盖掉源自己声明的图床请求头（后者可能还带 Cookie / 自定义头）。
 */
class CoverHeaderRegistryTest {

    @Test
    fun `registerIfAbsent 不覆盖已有条目`() {
        val host = "override-check-v1971.test"
        val precise = mapOf("Referer" to "https://site.test/page/1", "Cookie" to "sid=abc")
        CoverHeaderRegistry.register(host, precise)

        CoverHeaderRegistry.registerIfAbsent(host, mapOf("Referer" to "https://site.test"))

        assertEquals(precise, CoverHeaderRegistry.find(host))
    }

    @Test
    fun `registerIfAbsent 在空表时写入`() {
        val host = "fresh-check-v1971.test"
        val headers = mapOf("Referer" to "https://site.test", "User-Agent" to "UA")
        CoverHeaderRegistry.registerIfAbsent(host, headers)

        assertEquals(headers, CoverHeaderRegistry.find(host))
    }

    @Test
    fun `子域按父域回退命中`() {
        val headers = mapOf("Referer" to "https://parent-v1971.test")
        CoverHeaderRegistry.register("parent-v1971.test", headers)

        assertEquals(headers, CoverHeaderRegistry.find("img.parent-v1971.test"))
    }

    @Test
    fun `空 host 与空请求头不写入`() {
        CoverHeaderRegistry.registerIfAbsent("  ", mapOf("Referer" to "https://x.test"))
        CoverHeaderRegistry.registerIfAbsent("blank-check-v1971.test", emptyMap())

        assertTrue(CoverHeaderRegistry.find("blank-check-v1971.test").isEmpty())
    }
}
