package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 本地模型总开关（关闭=停用不卸载）的序列化与过滤逻辑测试。 */
class LocalModelEnableTest {

    private fun remote(id: String) = ProviderProfile(id = id, name = "远程$id", model = "gpt-$id")
    private fun local(id: String) = ProviderProfile(id = id, name = "本地$id", localModelId = "model-$id")

    @Test
    fun settingsRoundTripKeepsLocalModelEnabled() {
        // 默认开启
        assertTrue(AppSettings().localModelEnabled)
        val json = AppSettings().toJson().toString()
        assertTrue(AppSettings.fromJson(JSONObject(json)).localModelEnabled)

        // 关闭后往返保留
        val off = AppSettings().copy(localModelEnabled = false)
        assertFalse(off.localModelEnabled)
        val off2 = AppSettings.fromJson(JSONObject(off.toJson().toString()))
        assertFalse(off2.localModelEnabled)
    }

    @Test
    fun usableWhenEnabledKeepsAllProfiles() {
        val list = listOf(remote("r1"), local("l1"), remote("r2"))
        val usable = list.usableWhen(localEnabled = true)
        assertEquals(3, usable.size)
        assertEquals(list.map { it.id }, usable.map { it.id })
    }

    @Test
    fun usableWhenDisabledDropsLocalProfilesOnly() {
        val list = listOf(remote("r1"), local("l1"), remote("r2"), local("l2"))
        val usable = list.usableWhen(localEnabled = false)
        assertEquals(listOf("r1", "r2"), usable.map { it.id })
        assertTrue(usable.none { it.isLocal })
    }

    @Test
    fun usableWhenDisabledWithOnlyLocalProfilesIsEmpty() {
        assertTrue(listOf(local("l1"), local("l2")).usableWhen(localEnabled = false).isEmpty())
        assertTrue(emptyList<ProviderProfile>().usableWhen(localEnabled = false).isEmpty())
    }
}
