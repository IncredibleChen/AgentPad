package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 多搜索服务设置：默认双通道、旧配置迁移、Key 就绪判断、请求引擎列表与序列化往返。 */
class SearchEnginesSettingsTest {

    @Test
    fun defaultsToBingPlus360DualChannel() {
        val s = AppSettings()
        assertEquals(listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360), s.enabledSearchProviders())
        assertTrue(s.searchReady())
        assertEquals(SearchProvider.BING_DIRECT, s.searchProvider)
        val engines = s.searchEnginesForRequest()
        assertEquals(listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360), engines.map { it.provider })
        assertTrue(engines.all { it.apiKey.isEmpty() })
    }

    @Test
    fun legacySingleProviderMigrates() {
        // 旧版默认的必应直连升级为「必应 + 360」双通道
        val migrated = AppSettings.fromJson(JSONObject().put("searchProvider", "BING_DIRECT"))
        assertEquals(listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360), migrated.enabledSearchProviders())
        // 旧版 API 服务保持不变，未填 Key 时不算就绪
        val tavily = AppSettings.fromJson(JSONObject().put("searchProvider", "TAVILY"))
        assertEquals(listOf(SearchProvider.TAVILY), tavily.enabledSearchProviders())
        assertFalse(tavily.searchReady())
        assertEquals(listOf("Tavily"), tavily.missingSearchKeyLabels())
    }

    @Test
    fun roundTripsMultipleEngines() {
        val s = AppSettings().copy(
            searchEngines = listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360, SearchProvider.TAVILY),
        )
        val parsed = AppSettings.fromJson(JSONObject(s.toJson().toString()))
        assertEquals(
            listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360, SearchProvider.TAVILY),
            parsed.enabledSearchProviders(),
        )
        // 单元测试环境没有 Android Keystore，Tavily Key 不会被写入 → 仍显示缺 Key
        assertFalse(parsed.searchReady())
        assertEquals(listOf("Tavily"), parsed.missingSearchKeyLabels())
    }

    @Test
    fun onlyEnabledKeyProvidersBlockReadiness() {
        val withKey = AppSettings()
            .copy(searchEngines = listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360, SearchProvider.TAVILY))
            .withSearchKey(SearchProvider.TAVILY, "tvly-test")
        assertTrue(withKey.searchReady())
        assertEquals(listOf(SearchProvider.TAVILY to "tvly-test"), withKey.searchEnginesForRequest().filter { it.apiKey.isNotBlank() }.map { it.provider to it.apiKey })
        // 未启用的 API 服务缺少 Key 不影响就绪
        assertTrue(AppSettings().copy(searchEngines = listOf(SearchProvider.BING_DIRECT)).searchReady())
    }

    @Test
    fun baiduQianfanUsesOwnKeyAndBlocksWhenMissing() {
        val s = AppSettings().copy(searchEngines = listOf(SearchProvider.BING_DIRECT, SearchProvider.BAIDU_QIANFAN))
        assertFalse(s.searchReady())
        assertEquals(listOf("百度千帆"), s.missingSearchKeyLabels())

        val withKey = s.withSearchKey(SearchProvider.BAIDU_QIANFAN, "bce-v3/test")
        assertTrue(withKey.searchReady())
        assertEquals("bce-v3/test", withKey.searchKeyFor(SearchProvider.BAIDU_QIANFAN))
        assertEquals(
            listOf(SearchProvider.BING_DIRECT, SearchProvider.BAIDU_QIANFAN),
            withKey.searchEnginesForRequest().map { it.provider },
        )
        assertEquals("bce-v3/test", withKey.searchEnginesForRequest().last().apiKey)

        // 其它 API 服务的 Key 不会串用到百度千帆
        val wrongKey = s.withSearchKey(SearchProvider.TAVILY, "tvly-x")
        assertFalse(wrongKey.searchReady())
        assertEquals(listOf("百度千帆"), wrongKey.missingSearchKeyLabels())

        // 序列化仍保留启用项；单元测试无 Keystore，Key 不会落盘 → 仍显示缺 Key
        val parsed = AppSettings.fromJson(JSONObject(withKey.toJson().toString()))
        assertEquals(
            listOf(SearchProvider.BING_DIRECT, SearchProvider.BAIDU_QIANFAN),
            parsed.enabledSearchProviders(),
        )
        assertFalse(parsed.searchReady())
        assertEquals(listOf("百度千帆"), parsed.missingSearchKeyLabels())
    }

    @Test
    fun baiduWebViewIsFreeAndNeedsNoKey() {
        val s = AppSettings().copy(searchEngines = listOf(SearchProvider.BING_DIRECT, SearchProvider.BAIDU_WEBVIEW))
        assertTrue(SearchProvider.BAIDU_WEBVIEW.free)
        assertTrue(s.searchReady())
        assertTrue(s.missingSearchKeyLabels().isEmpty())
        assertEquals("", s.searchKeyFor(SearchProvider.BAIDU_WEBVIEW))
        val engine = s.searchEnginesForRequest().first { it.provider == SearchProvider.BAIDU_WEBVIEW }
        assertEquals("", engine.apiKey)
        // 免费引擎不保存 Key，传入 Key 不改变设置
        assertEquals(s, s.withSearchKey(SearchProvider.BAIDU_WEBVIEW, "ignored"))
        // 与 API 服务混用：缺 Key 的只有 API 服务
        val mixed = s.copy(searchEngines = listOf(SearchProvider.BAIDU_WEBVIEW, SearchProvider.TAVILY))
        assertFalse(mixed.searchReady())
        assertEquals(listOf("Tavily"), mixed.missingSearchKeyLabels())
    }
}
