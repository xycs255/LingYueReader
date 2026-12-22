package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.ai.AiCost
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiUsage
import com.xycs.lingyuereader.ai.UsageRow
import org.junit.Assert.assertEquals
import org.junit.Test

/** 用量页一格写钱还是写 token：没估过钱的不写成 ¥0，免得看着像不花钱。 */
class UsageMeasureTest {
    private val chat = UsageRow("", AiFeature.ASK.name, AiUsage(input = 1_000, output = 200, requests = 2), AiCost(cny = 0.5, unpriced = 1))
    private val speech = UsageRow("", AiFeature.SPEECH.name, AiUsage(input = 300, requests = 3, estimatedRequests = 3), AiCost(unpriced = 3))

    @Test
    fun rowsWithoutAPriceShowTokens() {
        val money = UsageMeasure(money = true, rate = 7.1)
        assertEquals("¥0.5", money.label(chat))
        assertEquals("300 token", money.label(speech))
        assertEquals("没用过的照样写 ¥0", "¥0", money.label(UsageRow("", "")))
        assertEquals("加在一起有估过的就写钱", "¥0.5", money.label(chat + speech))
        assertEquals("1200 token", UsageMeasure(money = false, rate = 7.1).label(chat))
    }
}
