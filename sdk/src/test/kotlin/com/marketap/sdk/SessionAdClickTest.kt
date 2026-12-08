package com.marketap.sdk

import com.marketap.sdk.client.policy.RemotePolicyStore
import com.marketap.sdk.domain.repository.InternalStorage
import com.marketap.sdk.domain.service.event.SessionAdClickStore
import com.squareup.moshi.JsonAdapter
import org.junit.Assert.assertEquals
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
}
