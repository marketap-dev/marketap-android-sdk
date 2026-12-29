package com.marketap.sdk

import com.marketap.sdk.domain.service.MarketapCoreService
import com.marketap.sdk.presentation.MarketapRegistry
import io.mockk.mockk
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test

class TrackRevenueTest {
    private val core = mockk<MarketapCoreService>(relaxed = true)

    @Before
    fun setup() {
        MarketapRegistry.marketapCore = core
    }

    @After
    fun cleanup() {
        MarketapRegistry.marketapCore = null
    }

    @Test
    fun `trackRevenue 는 속성 없이 호출해도 매출을 싣는다`() {
        Marketap.trackRevenue("subscribe", 1000.0)

        verify(exactly = 1) { core.track("subscribe", mapOf("mkt_revenue" to 1000.0)) }
    }

    @Test
    fun `trackRevenue 는 넘긴 속성과 상품 목록을 유지하고 매출을 더한다`() {
        val items = listOf(mapOf("mkt_product_id" to "p1"))
        Marketap.trackRevenue("subscribe", 1000.0, mapOf("plan" to "pro", "mkt_items" to items))

        verify(exactly = 1) {
            core.track("subscribe", mapOf("plan" to "pro", "mkt_items" to items, "mkt_revenue" to 1000.0))
        }
    }

    @Test
    fun `trackPurchase 는 속성 없이 호출해도 매출을 싣는다`() {
        Marketap.trackPurchase(1000.0)

        verify(exactly = 1) { core.track("mkt_purchase", mapOf("mkt_revenue" to 1000.0)) }
    }
}
