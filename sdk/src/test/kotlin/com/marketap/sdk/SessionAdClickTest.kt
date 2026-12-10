package com.marketap.sdk

import com.marketap.sdk.client.policy.RemotePolicyStore
import com.marketap.sdk.domain.repository.DeviceManager
import com.marketap.sdk.domain.repository.InternalStorage
import com.marketap.sdk.domain.repository.MarketapBackend
import com.marketap.sdk.domain.repository.SessionManager
import com.marketap.sdk.domain.service.event.EventIngestionService
import com.marketap.sdk.domain.service.event.SessionAdClickStore
import com.marketap.sdk.domain.service.event.UserIngestionService
import com.marketap.sdk.domain.service.inapp.InAppService
import com.marketap.sdk.domain.service.state.ClientStateManager
import com.marketap.sdk.model.internal.api.IngestEventRequest
import com.marketap.sdk.presentation.MarketapRegistry
import com.squareup.moshi.JsonAdapter
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionAdClickTest {

    private class MapStorage : InternalStorage {
        val items = mutableMapOf<String, String>()
        override fun <T> setItem(key: String, value: T?, adapter: JsonAdapter<T>) {
            if (value == null) items.remove(key) else items[key] = adapter.toJson(value)
        }
        override fun <T> getItem(key: String, adapter: JsonAdapter<T>): T? = items[key]?.let { adapter.fromJson(it) }
        override fun <T> cacheAndGetItem(key: String, value: () -> T, adapter: JsonAdapter<T>, invalidationTime: Long): T? = value()
        override fun <T> queueItem(key: String, value: T, adapter: JsonAdapter<T>) = throw UnsupportedOperationException()
        override fun <T> getItemList(key: String, adapter: JsonAdapter<T>): List<T> = throw UnsupportedOperationException()
        override fun <T> popItems(key: String, adapter: JsonAdapter<T>, count: Int): List<T> = throw UnsupportedOperationException()
        override fun removeItem(key: String) { items.remove(key) }
    }

    private var clock = 1_000_000L

    private fun store(storage: InternalStorage = MapStorage(), enabled: () -> Boolean = { true }) =
        SessionAdClickStore(storage, now = { clock }, enabled = enabled)

    private val none = emptyMap<String, String>()

    @Test
    fun `매체별 클릭 파라미터로 매체와 캠페인 ID 를 판정한다`() {
        assertEquals(
            mapOf("mkt_session_ad_click" to "meta", "mkt_session_ad_campaign_id" to "120200000001"),
            SessionAdClickStore.fromUrl("https://shop.com/p/1?fbclid=IwAR0&utm_id=120200000001"),
        )
        assertEquals(
            mapOf("mkt_session_ad_click" to "google", "mkt_session_ad_campaign_id" to "2233"),
            SessionAdClickStore.fromUrl("myapp://product/1?gad_source=1&gad_campaignid=2233&gbraid=abc"),
        )
        assertEquals(
            mapOf("mkt_session_ad_click" to "naver_sa", "mkt_session_ad_campaign_id" to "grp-a0000001"),
            SessionAdClickStore.fromUrl("https://shop.com/?n_media=27758&n_ad_group=grp-a0000001"),
        )
        assertEquals(mapOf("mkt_session_ad_click" to "tiktok"), SessionAdClickStore.fromUrl("https://shop.com/?ttclid=x"))
        assertEquals(mapOf("mkt_session_ad_click" to "criteo"), SessionAdClickStore.fromUrl("https://shop.com/?cto_pld=x"))
        assertEquals(mapOf("mkt_session_ad_click" to "kakao"), SessionAdClickStore.fromUrl("https://shop.com/?kclid=a1B2-c_3"))
    }

    @Test
    fun `여러 매체 파라미터가 있으면 정해진 순서의 앞 매체를 쓴다`() {
        assertEquals(
            mapOf("mkt_session_ad_click" to "meta"),
            SessionAdClickStore.fromUrl("https://shop.com/?gclid=g&fbclid=f"),
        )
    }

    @Test
    fun `광고 클릭이 아니면 빈 값이다`() {
        assertEquals(none, SessionAdClickStore.fromUrl("https://shop.com/?utm_source=meta&utm_id=123"))
        assertEquals(none, SessionAdClickStore.fromUrl("https://shop.com/?NaPm=ct%3Dabc"))
        assertEquals(none, SessionAdClickStore.fromUrl("https://shop.com/?fbclid="))
        assertEquals(none, SessionAdClickStore.fromUrl("not a url"))
    }

    @Test
    fun `같은 키가 여러 번 오면 비어 있지 않은 첫 값을 쓴다`() {
        assertEquals(
            mapOf("mkt_session_ad_click" to "meta", "mkt_session_ad_campaign_id" to "77"),
            SessionAdClickStore.fromUrl("https://shop.com/?fbclid=&fbclid=f&utm_id=&utm_id=77"),
        )
    }

    @Test
    fun `캠페인 ID 형식이 맞지 않으면 매체만 남긴다`() {
        assertEquals(
            mapOf("mkt_session_ad_click" to "meta"),
            SessionAdClickStore.fromUrl("https://shop.com/?fbclid=f&utm_id=abc"),
        )
        assertEquals(
            mapOf("mkt_session_ad_click" to "naver_sa"),
            SessionAdClickStore.fromUrl("https://shop.com/?n_media=1&n_ad_group=%EA%B0%80"),
        )
    }

    @Test
    fun `인코딩된 값 안의 클릭 파라미터는 판정하지 않는다`() {
        assertEquals(
            none,
            SessionAdClickStore.fromUrl("https://shop.com/login?returnUrl=%2Fp%3Fgclid%3Dabc"),
        )
    }

    @Test
    fun `보관한 광고 클릭은 다음 이벤트의 세션에 묶여 같은 세션의 이후 이벤트에 붙는다`() {
        val store = store()
        store.setPending(SessionAdClickStore.fromUrl("myapp://p/1?fbclid=f&utm_id=99"))

        val expected = mapOf("a" to 1, "mkt_session_ad_click" to "meta", "mkt_session_ad_campaign_id" to "99")
        assertEquals(expected, store.apply(mapOf("a" to 1), "s1"))
        assertEquals(expected, store.apply(mapOf("a" to 1), "s1"))
        assertEquals(mapOf("a" to 1), store.apply(mapOf("a" to 1), "s2"))
    }

    @Test
    fun `새 광고 클릭이 오면 통째로 교체한다`() {
        val store = store()
        store.setPending(SessionAdClickStore.fromUrl("myapp://p?fbclid=f&utm_id=99"))
        store.apply(emptyMap(), "s1")
        store.setPending(SessionAdClickStore.fromUrl("myapp://p?gclid=g"))

        assertEquals(mapOf("mkt_session_ad_click" to "google"), store.apply(emptyMap(), "s1"))
    }

    @Test
    fun `세션 시작 이벤트용 값은 보관 중인 값을 소비하지 않는다`() {
        val store = store()
        store.setPending(mapOf("mkt_session_ad_click" to "meta"))

        assertEquals(mapOf("mkt_session_ad_click" to "meta"), store.opening())
        assertEquals(mapOf("mkt_session_ad_click" to "meta"), store.apply(emptyMap(), "s1"))
        assertEquals(none, store.opening())
    }

    @Test
    fun `푸시 클릭처럼 세션을 열지 않는 곳은 그 세션에 묶인 값만 읽는다`() {
        val store = store()
        store.setPending(mapOf("mkt_session_ad_click" to "meta"))

        assertEquals(none, store.stored("s1"))
        store.apply(emptyMap(), "s1")
        assertEquals(mapOf("mkt_session_ad_click" to "meta"), store.stored("s1"))
        assertEquals(none, store.stored("s2"))
    }

    @Test
    fun `30분 안에 이벤트가 없으면 보관한 광고 클릭을 버린다`() {
        val store = store()
        store.setPending(mapOf("mkt_session_ad_click" to "meta"))
        clock += 30 * 60 * 1000L + 1

        assertEquals(emptyMap<String, Any>(), store.apply(emptyMap(), "s1"))
    }

    @Test
    fun `원격 정책 sessionAdClick 중지를 받으면 저장도 부착도 하지 않는다`() {
        val storage = MapStorage()
        val policy = RemotePolicyStore(storage, now = { clock })
        val store = store(storage) { policy.currentlyAllowed("p1", "sessionAdClick") }
        store.setPending(mapOf("mkt_session_ad_click" to "meta"))
        store.apply(emptyMap(), "s1")

        policy.accept("p1", mapOf("version" to 1.0, "revision" to 2.0, "sessionAdClick" to mapOf("mode" to "stop")))

        assertEquals(emptyMap<String, Any>(), store.apply(emptyMap(), "s1"))
        store.setPending(mapOf("mkt_session_ad_click" to "google"))
        assertEquals(none, store.opening())
    }

    @Test
    fun `링크 없이 받은 값은 정해진 매체만 받고 캠페인 ID 는 형식이 맞을 때만 남긴다`() {
        assertEquals(
            mapOf("mkt_session_ad_click" to "google", "mkt_session_ad_campaign_id" to "2233"),
            SessionAdClickStore.fromValues("google", "2233"),
        )
        assertEquals(mapOf("mkt_session_ad_click" to "meta"), SessionAdClickStore.fromValues("meta", "abc"))
        assertEquals(mapOf("mkt_session_ad_click" to "tiktok"), SessionAdClickStore.fromValues("tiktok", "123"))
        assertEquals(mapOf("mkt_session_ad_click" to "kakao"), SessionAdClickStore.fromValues("kakao", "123"))
        assertEquals(none, SessionAdClickStore.fromValues("naver_gfa", "123"))
        assertEquals(
            mapOf("mkt_session_ad_click" to "meta", "mkt_session_ad_campaign_id" to "120248788348160418"),
            SessionAdClickStore.fromValues("meta", "120248788348160418_v2_s02"),
        )
        assertEquals(none, SessionAdClickStore.fromValues(null, null))
    }

    @Test
    fun `세션 시작과 이후 이벤트에 광고 클릭을 싣는다`() {
        val sent = mutableListOf<IngestEventRequest>()
        val backend = mockk<MarketapBackend>(relaxed = true)
        val req = slot<IngestEventRequest>()
        every { backend.track(any(), capture(req)) } answers { sent.add(req.captured) }
        val state = mockk<ClientStateManager>(relaxed = true)
        every { state.getUserId() } returns null
        every { state.getProjectId() } returns "p1"
        var started = false
        val sessionManager = object : SessionManager {
            override fun updateActivity() {}
            override fun getSessionId(onSessionStart: (sessionId: String) -> Unit): String {
                if (!started) { started = true; onSessionStart("s1") }
                return "s1"
            }
        }
        val service = EventIngestionService(
            backend,
            mockk<InAppService>(relaxed = true),
            state,
            sessionManager,
            mockk<DeviceManager>(relaxed = true),
            mockk<UserIngestionService>(relaxed = true),
            sessionAdClickStore = store(),
        )

        service.setPendingAdClick(SessionAdClickStore.fromUrl("myapp://p?gclid=g&gad_campaignid=2233"))
        service.trackEvent("mkt_page_view", mapOf("a" to 1))
        service.trackEvent("mkt_add_to_cart", emptyMap())

        assertEquals(listOf("mkt_session_start", "mkt_page_view", "mkt_add_to_cart"), sent.map { it.name })
        assertEquals(listOf("google", "google", "google"), sent.map { it.properties?.get("mkt_session_ad_click") })
        assertEquals(listOf("2233", "2233", "2233"), sent.map { it.properties?.get("mkt_session_ad_campaign_id") })
    }

    @Test
    fun `setAttribution 은 넘긴 광고 클릭과 UTM 만 반영한다`() {
        MarketapRegistry.isInitialized = false
        MarketapRegistry.utmBeforeInit = null
        MarketapRegistry.adClickBeforeInit = null
        try {
            Marketap.setAttribution(media = "google", campaignId = "2233", utmSource = "google", utmCampaign = "winter", utmTerm = "")
            assertEquals(
                mapOf("mkt_session_ad_click" to "google", "mkt_session_ad_campaign_id" to "2233"),
                MarketapRegistry.adClickBeforeInit,
            )
            assertEquals(
                mapOf("mkt_utm_source" to "google", "mkt_utm_campaign" to "winter"),
                MarketapRegistry.utmBeforeInit,
            )

            MarketapRegistry.utmBeforeInit = null
            MarketapRegistry.adClickBeforeInit = null
            Marketap.setAttribution(media = "naver_gfa", utmMedium = "cpc")
            assertNull(MarketapRegistry.adClickBeforeInit)
            assertEquals(mapOf("mkt_utm_medium" to "cpc"), MarketapRegistry.utmBeforeInit)

            MarketapRegistry.utmBeforeInit = null
            Marketap.setUtm("naver")
            assertEquals(mapOf("mkt_utm_source" to "naver"), MarketapRegistry.utmBeforeInit)
            assertNull(MarketapRegistry.adClickBeforeInit)
        } finally {
            MarketapRegistry.utmBeforeInit = null
            MarketapRegistry.adClickBeforeInit = null
        }
    }

    @Test
    fun `메타 utm_id 가 15자리 이상 숫자 뒤에 '_' 로 이어지면 앞 숫자만 캠페인 ID 로 쓴다`() {
        assertEquals(
            mapOf("mkt_session_ad_click" to "meta", "mkt_session_ad_campaign_id" to "120248788348160418"),
            SessionAdClickStore.fromUrl("https://shop.com/?fbclid=f&utm_id=120248788348160418_v2_s02_i97938973_af2"),
        )
        val metaOnly = mapOf("mkt_session_ad_click" to "meta")
        assertEquals(metaOnly, SessionAdClickStore.fromUrl("https://shop.com/?fbclid=f&utm_id=2024_spring"))
        assertEquals(metaOnly, SessionAdClickStore.fromUrl("https://shop.com/?fbclid=f&utm_id=120248788348160418-v2"))
        assertEquals(metaOnly, SessionAdClickStore.fromUrl("https://shop.com/?fbclid=f&utm_id=" + "1".repeat(31) + "_v2"))
        assertEquals(metaOnly, SessionAdClickStore.fromUrl("https://shop.com/?fbclid=f&utm_id=" + "\u0661".repeat(18) + "_v2"))
    }
}
