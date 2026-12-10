package com.marketap.sdk.domain.service.event

import com.marketap.sdk.domain.repository.InternalStorage
import com.marketap.sdk.utils.longAdapter
import com.marketap.sdk.utils.mapAdapter

/**
 * 세션에서 마지막으로 들어온 광고 클릭의 매체와 캠페인 ID.
 *
 * [setPending] 으로 받은 광고 클릭을 다음 이벤트가 속한 세션에 묶고, 같은 세션의 이후 이벤트에
 * `mkt_session_ad_click`·`mkt_session_ad_campaign_id` 로 붙인다. 클릭 ID 값 자체는 저장하지 않는다.
 * 세션이 바뀌면 이전 클릭은 쓰지 않는다. 판정 규칙은 웹 SDK 와 같다.
 *
 * @param enabled 원격 정책 sessionAdClick 이 중지면 false. 그동안은 저장도 부착도 하지 않는다.
 */
internal class SessionAdClickStore(
    private val storage: InternalStorage,
    private val now: () -> Long = System::currentTimeMillis,
    private val enabled: () -> Boolean = { true },
) {
    /** 다음 이벤트에 넘길 광고 클릭으로 보관한다. 이벤트를 보내지 않는다. */
    @Synchronized
    fun setPending(click: Map<String, String>) {
        if (!enabled()) return
        val picked = pick(click)
        if (picked.isEmpty()) return
        storage.setItem(PENDING_KEY, picked, clickAdapter)
        storage.setItem(PENDING_AT_KEY, now(), longAdapter)
    }

    /** 세션을 여는 이벤트가 세션 시작 이벤트에 넘겨줄 광고 클릭. 보관 중인 값을 소비하지 않는다. */
    @Synchronized
    fun opening(): Map<String, String> {
        if (!enabled()) return emptyMap()
        return readPending()
    }

    @Synchronized
    fun apply(properties: Map<String, Any>, sessionId: String): Map<String, Any> {
        if (!enabled()) return properties
        val incoming = readPending()
        if (incoming.isNotEmpty()) {
            // 세션 ID 와 클릭을 한 값으로 저장해, 다른 인스턴스(푸시 클릭)가 둘이 어긋난 상태를 읽지 않게 한다
            storage.setItem(STORED_KEY, incoming + (STORED_SESSION_ID to sessionId), clickAdapter)
            clearPending()
            return properties + incoming
        }
        return properties + stored(sessionId)
    }

    /** 이 세션에 저장된 광고 클릭. 보관 중인 값을 소비하지 않는다. */
    @Synchronized
    fun stored(sessionId: String): Map<String, String> {
        if (!enabled()) return emptyMap()
        val stored = storage.getItem(STORED_KEY, clickAdapter) ?: return emptyMap()
        if (stored[STORED_SESSION_ID] != sessionId) return emptyMap()
        return pick(stored)
    }

    private fun readPending(): Map<String, String> {
        val at = storage.getItem(PENDING_AT_KEY, longAdapter) ?: return emptyMap()
        if (now() - at > PENDING_TTL_MS) {
            clearPending()
            return emptyMap()
        }
        return storage.getItem(PENDING_KEY, clickAdapter)?.let { pick(it) }.orEmpty()
    }

    private fun clearPending() {
        storage.removeItem(PENDING_KEY)
        storage.removeItem(PENDING_AT_KEY)
    }

    private class Rule(
        val media: String,
        /** 이 중 하나라도 링크에 있으면 이 매체 클릭 */
        val clickParams: List<String>,
        /** 캠페인 ID 를 담는 파라미터 */
        val campaignParam: String? = null,
        /** 파라미터 값에서 캠페인 ID 를 꺼낸다. 형식이 아니면 null */
        val campaignId: ((String) -> String?)? = null,
    )

    companion object {
        /** 세션에서 마지막으로 들어온 광고 클릭의 매체. 서버의 사전 정의 이벤트 속성 이름과 같다. */
        const val AD_CLICK_KEY = "mkt_session_ad_click"

        /** 그 광고 클릭의 캠페인(네이버는 광고그룹) ID. 매체가 링크에 붙여 줄 때만 있다. */
        const val AD_CAMPAIGN_ID_KEY = "mkt_session_ad_campaign_id"

        /** 보관한 광고 클릭을 다음 이벤트에 넘길 수 있는 시간. 세션 만료 시간과 같다. */
        private const val PENDING_TTL_MS = 30 * 60 * 1000L

        private const val STORED_KEY = "marketap_session_ad_click"
        private const val STORED_SESSION_ID = "session_id"
        private const val PENDING_KEY = "marketap_session_ad_click_pending"
        private const val PENDING_AT_KEY = "marketap_session_ad_click_pending_at"
        private val clickAdapter = mapAdapter<String, String>()

        /**
         * 매체가 광고 클릭 링크에 자동으로 붙이는 파라미터. 위에서부터 판정한다. 웹 SDK 와 같은 규칙이다.
         * 메타 fbclid 는 오가닉 게시물·공유 링크에도 붙어 meta 에는 오가닉 유입이 섞인다.
         * 카카오 kclid 는 광고주가 캠페인에서 '카카오 클릭 ID' 를 켰을 때만 붙는다.
         * 캠페인 ID 형식은 ASCII 로만 받는다. Android 런타임의 `\w`·`\d` 는 유니코드 문자도 받기 때문이다.
         */
        private val RULES = listOf(
            Rule("meta", listOf("fbclid"), "utm_id", ::metaCampaignId),
            Rule("google", listOf("gclid", "gbraid", "wbraid", "gad_source"), "gad_campaignid", matchWhole(Regex("^[0-9]{1,30}$"))),
            Rule("naver_sa", listOf("n_media"), "n_ad_group", matchWhole(Regex("^[A-Za-z0-9_-]{1,64}$"))),
            Rule("tiktok", listOf("ttclid")),
            Rule("criteo", listOf("cto_pld")),
            Rule("kakao", listOf("kclid")),
        )

        private fun matchWhole(pattern: Regex): (String) -> String? = { value -> value.takeIf { pattern.matches(it) } }

        private val META_ID = Regex("^[0-9]{1,30}$")
        private val META_ID_WITH_SUFFIX = Regex("^([0-9]{15,30})_")

        /**
         * 메타 utm_id 는 숫자 캠페인 ID 이거나, 캠페인 ID 뒤에 '_' 와 다른 값을 이어 붙인 형식이다(예 120248788348160418_v2_s02).
         * 뒤에 붙은 형식은 광고주 값(예 2024_spring)과 구분하려고 앞 숫자가 메타 ID 길이(15자리 이상)일 때만 쓴다.
         */
        private fun metaCampaignId(value: String): String? {
            if (META_ID.matches(value)) return value
            return META_ID_WITH_SUFFIX.find(value)?.groupValues?.get(1)
        }

        /** 링크의 쿼리 파라미터로 광고 클릭을 판정한다. 광고 클릭이 아니거나 해석할 수 없는 링크면 빈 값이다. */
        fun fromUrl(url: String): Map<String, String> {
            val params = SessionUtmStore.queryParams(url)
            // 같은 키가 여러 번 오면(빈 값 뒤에 실제 값 등) 비어 있지 않은 첫 값을 쓴다
            fun firstValue(name: String): String? =
                params.firstOrNull { it.first == name && it.second.isNotEmpty() }?.second

            val rule = RULES.firstOrNull { rule -> rule.clickParams.any { firstValue(it) != null } }
                ?: return emptyMap()
            return click(rule, rule.campaignParam?.let { firstValue(it) })
        }

        /**
         * 링크 없이 받은 매체와 캠페인 ID 로 광고 클릭을 만든다. 정해진 매체가 아니면 빈 값이고,
         * 캠페인 ID 는 그 매체의 형식에 맞을 때만 남긴다.
         */
        fun fromValues(media: String?, campaignId: String?): Map<String, String> {
            val rule = RULES.firstOrNull { it.media == media } ?: return emptyMap()
            return click(rule, campaignId)
        }

        private fun click(rule: Rule, campaignId: String?): Map<String, String> {
            val validId = campaignId?.let { rule.campaignId?.invoke(it) }
            return if (validId == null) {
                mapOf(AD_CLICK_KEY to rule.media)
            } else {
                mapOf(AD_CLICK_KEY to rule.media, AD_CAMPAIGN_ID_KEY to validId)
            }
        }

        private fun pick(source: Map<String, Any?>): Map<String, String> {
            val media = (source[AD_CLICK_KEY] as? String)?.takeIf { it.isNotEmpty() } ?: return emptyMap()
            val campaignId = (source[AD_CAMPAIGN_ID_KEY] as? String)?.takeIf { it.isNotEmpty() }
            return if (campaignId == null) {
                mapOf(AD_CLICK_KEY to media)
            } else {
                mapOf(AD_CLICK_KEY to media, AD_CAMPAIGN_ID_KEY to campaignId)
            }
        }
    }
}
