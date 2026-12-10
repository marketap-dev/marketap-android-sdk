package com.marketap.sdk

import android.app.Activity
import android.app.Application
import com.marketap.sdk.client.SharedPreferenceInternalStorage
import com.marketap.sdk.client.inapp.floating.FloatingInAppView
import com.marketap.sdk.domain.service.event.ClickIdStore
import com.marketap.sdk.domain.service.event.SessionAdClickStore
import com.marketap.sdk.domain.service.event.SessionUtmStore
import com.marketap.sdk.model.MarketapConfig
import com.marketap.sdk.model.external.EventProperty
import com.marketap.sdk.model.external.MarketapClickHandler
import com.marketap.sdk.model.external.MarketapLogLevel
import com.marketap.sdk.model.internal.SdkIntegrationState
import com.marketap.sdk.presentation.CustomHandlerStore
import com.marketap.sdk.presentation.Dependency.initializeCore
import com.marketap.sdk.presentation.MarketapRegistry
import com.marketap.sdk.presentation.MarketapRegistry.marketapCore
import com.marketap.sdk.utils.logger


object Marketap {
    /**
     * SDK를 초기화합니다. Android의 가장 상단 Application 클래스에서 onCreate 메서드 내부에서 호출해야 합니다.
     *
     * @param application Android Application 인스턴스
     * @param projectId 프로젝트 ID
     */
    @JvmStatic
    fun initialize(application: Application, projectId: String) {
        initialize(application, projectId, null)
    }

    @JvmStatic
    fun initialize(application: Application, projectId: String, clientKey: String?) {
        logger.v { "Marketap SDK start initializing with projectId $projectId" }
        initialize(application, SdkMetadataProvider.createNativeConfig(projectId), clientKey)
    }

    internal fun initialize(application: Application, config: MarketapConfig, rawClientKey: String? = null) {
        val clientKey = SdkMetadataProvider.normalizeClientKey(rawClientKey)
        if (!MarketapRegistry.isInitialized || MarketapRegistry.config?.projectId != config.projectId || application !== MarketapRegistry.application) {
            marketapCore = try {
                MarketapRegistry.config = config
                MarketapRegistry.clientKey = clientKey
                MarketapRegistry.application = application
                initializeCore(config, application).also {
                    SdkMetadataProvider.saveIntegrationInfo(application, config, clientKey)
                    MarketapRegistry.isInitialized = true
                }
            } catch (t: Throwable) {
                logger.e(t) { "Marketap SDK initialization failed with projectId  ${config.projectId}" }
                null
            }
            synchronized(MarketapRegistry) {
                val core = if (MarketapRegistry.isInitialized) MarketapRegistry.marketapCore else null
                MarketapRegistry.clickIdBeforeInit?.let { (clickId, receivedAt) ->
                    if (core != null) {
                        core.setClickId(clickId, receivedAt)
                        MarketapRegistry.clickIdBeforeInit = null
                    }
                }
                MarketapRegistry.adClickBeforeInit?.let {
                    if (core != null) {
                        core.setAdClick(it)
                        MarketapRegistry.adClickBeforeInit = null
                    }
                }
            }
        } else {
            MarketapRegistry.clientKey = clientKey
            SdkMetadataProvider.saveClientKey(SharedPreferenceInternalStorage(application), config.projectId, clientKey)
        }
    }

    /**
     * 사용자를 로그인합니다.
     * 해당 함수에서는 로그인 이벤트와 함께 내부적으로 user Id를 설정합니다.
     * track + identify와 동일한 동작을 수행합니다.
     *
     * @param userId 사용자 ID
     * @param userProperties 사용자 속성 정보 (선택 사항)
     * @param eventProperties 이벤트 속성 정보 (선택 사항)
     */
    @JvmOverloads
    @JvmStatic
    fun login(
        userId: String,
        userProperties: Map<String, Any>? = null,
        eventProperties: Map<String, Any>? = null
    ) {
        logger.d {
            "Marketap SDK login with " +
                    "userId: $userId, " +
                    "userProperties: ${userProperties}, " +
                    "eventProperties: ${eventProperties}"
        }
        marketapCore?.identify(userId, userProperties)
        marketapCore?.track("mkt_login", eventProperties)
    }

    /**
     * 사용자를 로그인합니다.
     * 해당 함수에서는 로그인 이벤트와 함께 내부적으로 user Id를 설정합니다.
     * track + identify와 동일한 동작을 수행합니다.
     *
     * @param userId 사용자 ID
     * @param userProperties 사용자 속성 정보 (선택 사항)
     * @param eventProperties 이벤트 속성 정보 (선택 사항)
     * @param persistUser 사용자의 로그인 상태를 지속적으로 유지할지 여부 (기본값: true)
     */
    @JvmOverloads
    @JvmStatic
    fun signup(
        userId: String,
        userProperties: Map<String, Any>? = null,
        eventProperties: Map<String, Any>? = null,
        persistUser: Boolean = true
    ) {
        logger.d {
            "Marketap SDK signup with " +
                    "userId: $userId, " +
                    "userProperties: ${userProperties}, " +
                    "eventProperties: ${eventProperties}"
        }
        marketapCore?.identify(userId, userProperties)
        marketapCore?.track("mkt_signup", eventProperties)
        if (!persistUser) {
            logger.d { "Marketap SDK signup with persistUser = false, resetting identity" }
            marketapCore?.resetIdentity()
        } else {
            logger.d { "Marketap SDK signup with persistUser = true, identity will be retained" }
        }
    }

    /**
     * 사용자를 로그아웃합니다.
     * 해당 함수에서는 로그아웃 이벤트와 함께 내부적으로 user Id를 초기화 합니다.
     * track + resetIdentity와 동일한 동작을 수행합니다.
     *
     * @param properties 로그아웃 시 이벤트에 추가할 속성
     */
    @JvmOverloads
    @JvmStatic
    fun logout(properties: Map<String, Any>? = null) {
        logger.d {
            "Marketap SDK logout with properties: ${properties}"
        }
        marketapCore?.track("mkt_logout", properties)
        marketapCore?.resetIdentity()

    }

    /**
     * 특정 이벤트를 추적합니다.
     *
     * @param name 이벤트 이름
     * @param properties 이벤트 속성 정보 (선택 사항)
     */
    @JvmOverloads
    @JvmStatic
    fun track(
        name: String,
        properties: Map<String, Any>? = null
    ) {
        logger.d {
            "Marketap SDK track event with name: $name, " +
                    "properties: ${properties}"
        }
        marketapCore?.track(name, properties)
    }

    /**
     * 구매 이벤트를 추적합니다.
     * track("mkt_purchase")와 동일한 동작을 수행합니다.
     *
     * @param revenue 구매 금액
     * @param properties 추가적인 구매 속성 (선택 사항)
     */
    @JvmOverloads
    @JvmStatic
    fun trackPurchase(revenue: Double, properties: Map<String, Any>? = null) {
        logger.d {
            "Marketap SDK track purchase" +
                    "revenue: $revenue, properties: ${properties}"
        }
        marketapCore?.track(
            "mkt_purchase",
            mapOf("mkt_revenue" to revenue) + (properties ?: emptyMap()),
        )
    }

    /**
     * 특정 수익 이벤트를 추적합니다.
     *
     * @param name 이벤트 이름
     * @param revenue 수익 금액
     * @param properties 추가적인 이벤트 속성 (선택 사항)
     */
    @JvmOverloads
    @JvmStatic
    fun trackRevenue(name: String, revenue: Double, properties: Map<String, Any>? = null) {
        logger.d {
            "Marketap SDK track revenue event with name: $name, " +
                    "revenue: $revenue, properties: ${properties}"
        }
        marketapCore?.track(
            name,
            properties?.plus(EventProperty.Builder().setRevenue(revenue).build()),
        )
    }

    /**
     * 페이지 뷰를 추적합니다.
     * track("mkt_page_view")와 동일한 동작을 수행합니다.
     *
     * @param properties 추가적인 속성 정보 (선택 사항)
     */
    @JvmOverloads
    @JvmStatic
    fun trackPageView(properties: Map<String, Any>? = null) {
        logger.d {
            "Marketap SDK track page view with properties: ${properties}"
        }
        marketapCore?.track("mkt_page_view", properties)
    }

    /**
     * 광고·메시지 링크의 UTM을 세션 UTM(`mkt_session_utm_*`)으로 넘깁니다. 링크를 받는 곳에서 호출합니다.
     * 이벤트를 보내지 않고, 다음 이벤트부터 같은 세션의 이벤트에 붙습니다. 30분 안에 이벤트가 없으면 버립니다.
     * SDK 초기화 전에 호출해도 됩니다.
     *
     * @param url `utm_source`, `utm_medium`, `utm_campaign`, `utm_term`, `utm_content` 쿼리 파라미터가 있는 링크
     */
    @Deprecated(
        "링크를 받는 곳에서는 processDeepLink 를 쓴다. UTM 처리는 같고 메시지 클릭 ID 도 함께 기록한다.",
        ReplaceWith("processDeepLink(url)"),
    )
    @JvmStatic
    fun setUtmFromUrl(url: String) {
        logger.d { "Marketap SDK set utm from url: $url" }
        setUtmValues(SessionUtmStore.utmFromUrl(url))
    }

    /**
     * 링크로 앱이 열렸을 때 받은 링크를 넘긴다. 링크를 받는 곳에서 화면 이동보다 먼저 호출한다.
     * 링크의 UTM 은 [setUtmFromUrl] 과 같이 처리하고, 메시지 클릭 ID(`mkt_clid`)도 세션 UTM 과 같은 규칙으로 같은 세션의 이벤트에 붙인다.
     * 링크에 광고 클릭 파라미터(fbclid, gclid 등)가 있으면 매체와 캠페인 ID 를 `mkt_session_ad_click`·`mkt_session_ad_campaign_id` 로 같은 세션의 이벤트에 붙인다.
     * 최근 앱 목록에서 다시 연 Intent(`Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`)의 링크는 넘기지 않는다. 예전 클릭이 새 세션에 다시 붙는다.
     * 이벤트를 보내거나 화면을 이동하지 않는다. SDK 초기화 전에 호출해도 된다.
     *
     * @param url 앱이 받은 링크. https 주소와 앱 스킴 주소 모두 된다.
     */
    @JvmStatic
    fun processDeepLink(url: String) {
        logger.d { "Marketap SDK process deep link: $url" }
        setUtmValues(SessionUtmStore.utmFromUrl(url))
        setAdClickValues(SessionAdClickStore.fromUrl(url))
        val clickId = ClickIdStore.clickIdFromUrl(url) ?: return
        val receivedAt = System.currentTimeMillis()
        synchronized(MarketapRegistry) {
            val core = if (MarketapRegistry.isInitialized) MarketapRegistry.marketapCore else null
            if (core == null) MarketapRegistry.clickIdBeforeInit = clickId to receivedAt else core.setClickId(clickId, receivedAt)
        }
    }

    /**
     * UTM 값을 세션 UTM(`mkt_session_utm_*`)으로 넘깁니다. [setAttribution] 에 UTM 만 넘기는 것과 같습니다.
     */
    @JvmOverloads
    @JvmStatic
    fun setUtm(
        source: String?,
        medium: String? = null,
        campaign: String? = null,
        term: String? = null,
        content: String? = null,
    ) {
        setAttribution(utmSource = source, utmMedium = medium, utmCampaign = campaign, utmTerm = term, utmContent = content)
    }

    /**
     * 링크 없이 받은 유입 정보를 넘깁니다. MMP(AppsFlyer 등) 콜백처럼 값만 받을 때 씁니다.
     * 광고 클릭은 [processDeepLink] 의 광고 클릭 처리와, UTM 은 세션 UTM 처리와 같게 다룹니다.
     * 넘긴 쪽만 반영합니다. 빈 값과 null 은 없는 것으로 봅니다. SDK 초기화 전에 호출해도 됩니다.
     *
     * @param media 광고 클릭 매체. `meta`, `google`, `naver_sa`, `tiktok`, `criteo`, `kakao` 중 하나이고 그 외 값은 무시합니다.
     * @param campaignId 그 매체의 캠페인 ID(네이버는 광고그룹 ID). 형식이 맞지 않으면 매체만 기록합니다.
     */
    @JvmOverloads
    @JvmStatic
    fun setAttribution(
        media: String? = null,
        campaignId: String? = null,
        utmSource: String? = null,
        utmMedium: String? = null,
        utmCampaign: String? = null,
        utmTerm: String? = null,
        utmContent: String? = null,
    ) {
        logger.d {
            "Marketap SDK set attribution media=$media campaignId=$campaignId utmSource=$utmSource " +
                "utmMedium=$utmMedium utmCampaign=$utmCampaign utmTerm=$utmTerm utmContent=$utmContent"
        }
        setUtmValues(
            SessionUtmStore.UTM_KEYS.zip(listOf(utmSource, utmMedium, utmCampaign, utmTerm, utmContent))
                .mapNotNull { (key, value) -> value?.takeIf { it.isNotEmpty() }?.let { key to it } }
                .toMap()
        )
        setAdClickValues(SessionAdClickStore.fromValues(media, campaignId))
    }

    private fun setAdClickValues(click: Map<String, String>) {
        if (click.isEmpty()) return
        synchronized(MarketapRegistry) {
            val core = if (MarketapRegistry.isInitialized) MarketapRegistry.marketapCore else null
            if (core == null) MarketapRegistry.adClickBeforeInit = click else core.setAdClick(click)
        }
    }

    private fun setUtmValues(utm: Map<String, String>) {
        if (utm.isEmpty()) return
        val core = if (MarketapRegistry.isInitialized) marketapCore else null
        if (core == null) MarketapRegistry.utmBeforeInit = utm else core.setUtm(utm)
    }

    /**
     * 앱 화면이 바뀔 때마다(탭 전환, 전체 화면·모달을 닫고 돌아올 때 포함) 호출합니다.
     * "이 페이지에서만" 플로팅과 팝업을 닫습니다. 서버로 이벤트를 보내지 않습니다.
     */
    @JvmStatic
    fun screenChanged() {
        logger.d { "Marketap SDK screen changed" }
        marketapCore?.screenChanged()
    }


    /**
     * 사용자 정보를 업데이트합니다.
     * 해당 함수에서는 사용자 정보 업데이트 요청과 함께 내부적으로 user Id를 설정합니다.
     *
     * @param userId 사용자 ID
     * @param properties 사용자 속성 정보 (선택 사항)
     */
    @JvmOverloads
    @JvmStatic
    fun identify(userId: String, properties: Map<String, Any>? = null) {
        logger.d {
            "Marketap SDK identify user with userId: $userId, " +
                    "properties: ${properties}"
        }
        marketapCore?.identify(userId, properties)
    }


    /**
     * 사용자 ID 및 속성을 초기화합니다.
     * SDK에 저장된 사용자 ID 및 속성 정보를 초기화합니다.
     *
     */
    @JvmStatic
    fun resetIdentity() {
        logger.d {
            "Marketap SDK reset identity"
        }
        marketapCore?.resetIdentity()
    }


    @JvmStatic
    fun setClickHandler(clickHandler: MarketapClickHandler) {
        logger.i { "setClickHandler: ${clickHandler::class.java.name}" }
        CustomHandlerStore.setClickHandler(clickHandler)
        SdkIntegrationState.isClickHandlerSet = true
    }

    @JvmStatic
    fun setLogLevel(logLevel: MarketapLogLevel) {
        logger.i {
            "setLogLevel: ${logLevel.name}"
        }
        MarketapRegistry.logLevel = logLevel
    }

    /**
     * 디바이스의 푸시 수신동의 여부를 설정합니다.
     *
     * @param optIn 수신동의 여부 (`true`, `false`, 또는 `null`)
     */
    @JvmStatic
    fun setDeviceOptIn(optIn: Boolean?) {
        logger.d { "Marketap SDK setDeviceOptIn: $optIn" }
        marketapCore?.setDeviceOptIn(optIn)
    }

    @JvmStatic
    fun requestAuthorizationForPushNotifications(activity: Activity) {
        logger.i { "requestAuthorizationForPushNotifications on ${activity::class.java.name}" }
        marketapCore?.requestAuthorizationForPushNotifications(activity)
    }
}

/**
 * 인앱 이벤트 속성 빌더
 */
internal object InAppEventBuilder {

    @JvmOverloads
    fun impressionEventProperties(
        campaignId: String,
        messageId: String,
        layoutSubType: String?,
        sessionId: String? = null
    ): Map<String, Any> {
        val props = mutableMapOf<String, Any>(
            "mkt_campaign_id" to campaignId,
            "mkt_campaign_category" to "ON_SITE",
            "mkt_channel_type" to "IN_APP_MESSAGE",
            "mkt_sub_channel_type" to (layoutSubType ?: "MODAL"),
            "mkt_result_status" to 200000,
            "mkt_result_message" to "SUCCESS",
            "mkt_is_success" to true,
            "mkt_message_id" to messageId
        )
        if (sessionId != null) {
            props["mkt_session_id"] = sessionId
        }
        return props
    }

    @JvmOverloads
    fun clickEventProperties(
        campaignId: String,
        messageId: String,
        locationId: String,
        url: String?,
        layoutSubType: String?,
        sessionId: String? = null
    ): Map<String, Any> {
        val props = mutableMapOf<String, Any>(
            "mkt_campaign_id" to campaignId,
            "mkt_campaign_category" to "ON_SITE",
            "mkt_channel_type" to "IN_APP_MESSAGE",
            "mkt_sub_channel_type" to (layoutSubType ?: "MODAL"),
            "mkt_result_status" to 200000,
            "mkt_result_message" to "SUCCESS",
            "mkt_is_success" to true,
            "mkt_message_id" to messageId,
            "mkt_location_id" to locationId
        )
        if (url != null) {
            props["mkt_url"] = url
        }
        if (sessionId != null) {
            props["mkt_session_id"] = sessionId
        }
        return props
    }
}
