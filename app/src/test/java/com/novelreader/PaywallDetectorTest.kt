package com.novelreader

import com.novelreader.core.text.PaywallDetector
import com.novelreader.core.text.PaywallKind
import com.novelreader.domain.model.ContentResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * VIP / 付费 / 登录墙识别（v1.9.8.3）。
 *
 * 覆盖三条纪律：
 * 1. 正常长正文里出现「VIP」字样**不能**被判受限（否则每章都弹提示）；
 * 2. 正文为空 / 只有一句站点话术时，要按类型给出具体原因；
 * 3. JSON 接口的 `needFireMoney:0`（免费章）不算付费，非零才算。
 */
class PaywallDetectorTest {

    @Test
    fun `正常长正文里出现 VIP 字样不判受限`() {
        val text = "他在会上说，VIP 名单已经定下来了。".repeat(40)
        assertNull(PaywallDetector.detect(text, """<div class="vip-nav">开通VIP</div>"""))
    }

    @Test
    fun `正文为空而页面写着本章为VIP章节`() {
        val body = "<html><body><div>本章为VIP章节，请开通会员后阅读</div></body></html>"
        assertEquals(PaywallKind.VIP, PaywallDetector.detect("", body))
    }

    @Test
    fun `提取出来的文字本身就是一句回绝话术`() {
        val text = "本章为VIP章节，请登录后阅读全文"
        assertEquals(PaywallKind.VIP, PaywallDetector.detect(text, null))
    }

    @Test
    fun `购买本章之类的话术判付费`() {
        assertEquals(PaywallKind.PAID, PaywallDetector.detect("", "<p>本章需购买后阅读，书币不足</p>"))
    }

    @Test
    fun `需要登录的话术判登录墙`() {
        assertEquals(PaywallKind.LOGIN, PaywallDetector.detect("", "<p>请先登录后再阅读本章</p>"))
    }

    @Test
    fun `JSON 接口 needFireMoney 非零算付费 零不算`() {
        assertEquals(
            PaywallKind.PAID,
            PaywallDetector.detect("", """{"data":{"expand":{"content":"","needFireMoney":35}}}"""),
        )
        assertNull(
            PaywallDetector.detect("", """{"data":{"expand":{"content":"","needFireMoney":0}}}"""),
        )
    }

    @Test
    fun `干净的空响应不判受限 交给通用提示`() {
        assertNull(PaywallDetector.detect("", "<html><body></body></html>"))
        assertNull(PaywallDetector.detect(null, null))
    }

    @Test
    fun `受限结果带原因且没有正文`() {
        val result = ContentResult.restricted(PaywallDetector.message(PaywallKind.VIP))
        assertTrue(result.isRestricted)
        assertNull(result.novelText)
        val reason = result.restrictedReason
        assertNotNull(reason)
        // 文案要能指导用户，且提到换源（不写任何具体站点名）
        assertTrue(reason!!.contains("VIP"))
        assertTrue(reason.contains("换源"))
    }

    @Test
    fun `普通正文结果不算受限`() {
        val result = ContentResult.novel("正文")
        assertTrue(!result.isRestricted)
        assertNull(result.restrictedReason)
    }
}
