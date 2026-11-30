package com.marketap.sdk.domain.service.event

import com.marketap.sdk.domain.repository.InternalStorage
import com.marketap.sdk.utils.longAdapter
import com.marketap.sdk.utils.stringAdapter

internal class ClickIdStore(
    private val storage: InternalStorage,
    private val now: () -> Long = System::currentTimeMillis,
    private val enabled: () -> Boolean = { true },
) {
    @Synchronized
    fun setPending(clickId: String, receivedAt: Long = now()) {
        if (!enabled()) return
        val storedAt = storage.getItem(PENDING_AT_KEY, longAdapter)
        if (storedAt != null && storedAt > receivedAt && storedAt <= now()) return
        storage.setItem(PENDING_KEY, clickId, stringAdapter)
        storage.setItem(PENDING_AT_KEY, receivedAt, longAdapter)
    }

    @Synchronized
    fun opening(properties: Map<String, Any>): Map<String, String> {
        if (!enabled()) return emptyMap()
        val clickId = eventClickId(properties) ?: readPending() ?: return emptyMap()
        return mapOf(KEY to clickId)
    }

    @Synchronized
    fun apply(properties: Map<String, Any>, sessionId: String): Map<String, Any> {
        if (!enabled()) return properties
        val incoming = eventClickId(properties) ?: readPending()
        if (incoming != null) {
            if (stored(sessionId)[KEY] != incoming) {
                storage.setItem(SESSION_KEY, sessionId, stringAdapter)
                storage.setItem(CLICK_ID_KEY, incoming, stringAdapter)
            }
            if (storage.getItem(PENDING_AT_KEY, longAdapter) != null) clearPending()
            return properties + (KEY to incoming)
        }
        val stored = stored(sessionId)
        return if (stored.isEmpty()) properties else properties + stored
    }

    @Synchronized
    fun stored(sessionId: String): Map<String, String> {
        if (!enabled()) return emptyMap()
        if (storage.getItem(SESSION_KEY, stringAdapter) != sessionId) return emptyMap()
        val clickId = storage.getItem(CLICK_ID_KEY, stringAdapter) ?: return emptyMap()
        return mapOf(KEY to clickId)
    }

    private fun eventClickId(properties: Map<String, Any>): String? =
        (properties[KEY] as? String)?.takeIf { it.isNotEmpty() }

    private fun readPending(): String? {
        val at = storage.getItem(PENDING_AT_KEY, longAdapter) ?: return null
        if (now() - at > PENDING_TTL_MS) {
            clearPending()
            return null
        }
        return storage.getItem(PENDING_KEY, stringAdapter)
    }

    private fun clearPending() {
        storage.removeItem(PENDING_KEY)
        storage.removeItem(PENDING_AT_KEY)
    }

    companion object {
        const val KEY = "mkt_clid"

        private const val PENDING_TTL_MS = 30 * 60 * 1000L
        private const val PENDING_KEY = "marketap_click_id_pending"
        private const val PENDING_AT_KEY = "marketap_click_id_pending_at"
        private const val SESSION_KEY = "marketap_click_id_session_id"
        private const val CLICK_ID_KEY = "marketap_click_id"
        private val UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun clickIdFromUrl(url: String): String? =
            SessionUtmStore.queryParams(url).firstOrNull { it.first == KEY }?.second?.takeIf { UUID.matches(it) }
    }
}
