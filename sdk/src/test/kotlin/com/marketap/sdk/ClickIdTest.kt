package com.marketap.sdk

import com.marketap.sdk.domain.repository.DeviceManager
import com.marketap.sdk.domain.repository.InternalStorage
import com.marketap.sdk.domain.repository.MarketapBackend
import com.marketap.sdk.domain.repository.SessionManager
import com.marketap.sdk.domain.service.event.ClickIdStore
import com.marketap.sdk.domain.service.event.EventIngestionService
import com.marketap.sdk.domain.service.event.UserIngestionService
import com.marketap.sdk.domain.service.inapp.InAppService
import com.marketap.sdk.domain.service.state.ClientStateManager
import com.marketap.sdk.model.internal.api.IngestEventRequest
import com.squareup.moshi.JsonAdapter
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClickIdTest {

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

    private val clid = "8f3a1c2e-4b5d-4e6f-8a9b-0c1d2e3f4a5b"
    private val other = "11111111-2222-4333-8444-555555555555"
    private var clock = 1_000_000L

    private fun store(storage: InternalStorage = MapStorage(), enabled: () -> Boolean = { true }) =
        ClickIdStore(storage, now = { clock }, enabled = enabled)

    @Test
    fun `링크의 mkt_clid 를 https 주소와 앱 스킴 주소에서 꺼낸다`() {
        assertEquals(clid, ClickIdStore.clickIdFromUrl("https://shop.com/p/1?utm_source=kakao&mkt_clid=$clid"))
        assertEquals(clid, ClickIdStore.clickIdFromUrl("myapp://product/1?mkt_clid=$clid&id=3"))
    }

    @Test
    fun `mkt_clid 가 없거나 UUID 가 아니면 null 이다`() {
        assertNull(ClickIdStore.clickIdFromUrl("https://shop.com/p/1?utm_source=kakao"))
        assertNull(ClickIdStore.clickIdFromUrl("https://shop.com/p/1?mkt_clid="))
        assertNull(ClickIdStore.clickIdFromUrl("https://shop.com/p/1?mkt_clid=abc"))
        assertNull(ClickIdStore.clickIdFromUrl("not a url"))
    }

    @Test
    fun `보관한 클릭 ID 는 같은 세션의 이후 모든 이벤트에 붙는다`() {
        val store = store()
        store.setPending(clid)

        assertEquals(mapOf("a" to 1, "mkt_clid" to clid), store.apply(mapOf("a" to 1), "s1"))
        assertEquals(mapOf("a" to 2, "mkt_clid" to clid), store.apply(mapOf("a" to 2), "s1"))
    }

    @Test
    fun `푸시 클릭처럼 세션을 열지 않는 곳은 그 세션에 묶인 클릭 ID 만 읽는다`() {
        val store = store()
        store.setPending(clid)

        assertEquals(emptyMap<String, String>(), store.stored("s1"))
        store.apply(emptyMap(), "s1")
        assertEquals(mapOf("mkt_clid" to clid), store.stored("s1"))
        assertEquals(emptyMap<String, String>(), store.stored("s2"))
    }

    @Test
    fun `세션이 바뀌면 붙이지 않는다`() {
        val store = store()
        store.setPending(clid)
        store.apply(emptyMap(), "s1")

        assertEquals(emptyMap<String, Any>(), store.apply(emptyMap(), "s2"))
    }

    @Test
    fun `세션을 여는 이벤트의 클릭 ID 를 세션 시작 이벤트에 넘겨도 보관한 값은 남는다`() {
        val store = store()
        store.setPending(clid)

        assertEquals(mapOf("mkt_clid" to clid), store.opening(emptyMap()))
        assertEquals(mapOf("mkt_clid" to clid), store.apply(emptyMap(), "s1"))
    }

    @Test
    fun `받은 시각부터 30분이 지나면 붙이지 않는다`() {
        val store = store()
        store.setPending(clid, receivedAt = clock - 30 * 60 * 1000L - 1)

        assertEquals(mapOf("a" to 1), store.apply(mapOf("a" to 1), "s1"))
    }

    @Test
    fun `수집이 중지된 동안 받은 클릭 ID 는 저장하지 않는다`() {
        var enabled = false
        val store = store { enabled }
        store.setPending(clid)
        enabled = true

        assertEquals(mapOf("a" to 1), store.apply(mapOf("a" to 1), "s1"))
    }

    @Test
    fun `수집이 중지된 동안에는 붙이지 않고 재개되면 다시 붙인다`() {
        var enabled = true
        val store = store { enabled }
        store.setPending(clid)
        store.apply(emptyMap(), "s1")
        enabled = false

        assertEquals(mapOf("a" to 1), store.apply(mapOf("a" to 1), "s1"))
        assertEquals(emptyMap<String, String>(), store.opening(emptyMap()))
        enabled = true
        assertEquals(mapOf("a" to 1, "mkt_clid" to clid), store.apply(mapOf("a" to 1), "s1"))
    }

    @Test
    fun `이벤트에 클릭 ID 가 있으면 그 값으로 바꾸고 이후 이벤트에도 붙인다`() {
        val store = store()
        store.setPending(clid)
        store.apply(emptyMap(), "s1")

        assertEquals(mapOf("mkt_clid" to other), store.apply(mapOf("mkt_clid" to other), "s1"))
        assertEquals(mapOf("mkt_clid" to other), store.apply(emptyMap(), "s1"))
    }

    @Test
    fun `링크가 연달아 들어오면 마지막 클릭 ID 를 붙인다`() {
        val store = store()
        store.setPending(clid)
        store.setPending(other)

        assertEquals(mapOf("mkt_clid" to other), store.apply(emptyMap(), "s1"))
    }

    @Test
    fun `먼저 받은 링크가 늦게 넘어와도 나중에 받은 클릭 ID 를 덮어쓰지 않는다`() {
        val store = store()
        store.setPending(other, receivedAt = clock)
        store.setPending(clid, receivedAt = clock - 1)

        assertEquals(mapOf("mkt_clid" to other), store.apply(emptyMap(), "s1"))
    }

    @Test
    fun `세션 시작과 이후 이벤트에 클릭 ID 를 싣는다`() {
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
            clickIdStore = store(),
        )

        service.setPendingClickId(clid, clock)
        service.trackEvent("mkt_page_view", mapOf("a" to 1))
        service.trackEvent("mkt_add_to_cart", emptyMap())

        assertEquals(listOf("mkt_session_start", "mkt_page_view", "mkt_add_to_cart"), sent.map { it.name })
        assertEquals(listOf(clid, clid, clid), sent.map { it.properties?.get("mkt_clid") })
    }
}
