package com.example.agentpad.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 基线版本使用 SharedPreferences + JSON 持久化；
 * API Key 字段在 [ProviderProfile.toJson] 中已经由 [KeyVault] 加密，落盘不是明文。
 */
class AppStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("agentpad_store", Context.MODE_PRIVATE)

    fun loadProfiles(): List<ProviderProfile> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_PROFILES, "[]") ?: "[]")
        val out = mutableListOf<ProviderProfile>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(ProviderProfile.fromJson(it)) }
        }
        out
    }.getOrDefault(emptyList())

    fun saveProfiles(profiles: List<ProviderProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun loadConversations(): List<Conversation> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_CONVERSATIONS, "[]") ?: "[]")
        val out = mutableListOf<Conversation>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(Conversation.fromJson(it)) }
        }
        out.sortedByDescending { it.updatedAt }
    }.getOrDefault(emptyList())

    fun saveConversations(conversations: List<Conversation>) {
        val arr = JSONArray()
        conversations.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_CONVERSATIONS, arr.toString()).apply()
    }

    fun loadSettings(): AppSettings = runCatching {
        val raw = prefs.getString(KEY_SETTINGS, null)
        if (raw.isNullOrBlank()) AppSettings() else AppSettings.fromJson(JSONObject(raw))
    }.getOrDefault(AppSettings())

    fun saveSettings(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, settings.toJson().toString()).apply()
    }

    fun loadFiles(): List<AttachmentRef> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_FILES, "[]") ?: "[]")
        val out = mutableListOf<AttachmentRef>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(AttachmentRef.fromJson(it)) }
        out
    }.getOrDefault(emptyList())

    fun saveFiles(files: List<AttachmentRef>) {
        val arr = JSONArray()
        files.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_FILES, arr.toString()).apply()
    }

    fun loadTasks(): List<ScheduledTask> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_TASKS, "[]") ?: "[]")
        val out = mutableListOf<ScheduledTask>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(ScheduledTask.fromJson(it)) }
        out
    }.getOrDefault(emptyList())

    fun saveTasks(tasks: List<ScheduledTask>) {
        val arr = JSONArray()
        tasks.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_TASKS, arr.toString()).apply()
    }

    fun loadProjects(): List<String> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_PROJECTS, "[]") ?: "[]")
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        out.distinct()
    }.getOrDefault(emptyList())

    fun saveProjects(projects: List<String>) {
        prefs.edit().putString(KEY_PROJECTS, JSONArray(projects.distinct()).toString()).apply()
    }

    fun loadCustomSkills(): List<Skill> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_CUSTOM_SKILLS, "[]") ?: "[]")
        val out = mutableListOf<Skill>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> Skill.fromJson(o)?.let { out.add(it) } }
        out
    }.getOrDefault(emptyList())

    fun saveCustomSkills(skills: List<Skill>) {
        val arr = JSONArray()
        skills.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_CUSTOM_SKILLS, arr.toString()).apply()
    }

    fun loadConnectors(): List<Connector> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_CONNECTORS, "[]") ?: "[]")
        val out = mutableListOf<Connector>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> Connector.fromJson(o)?.let { out.add(it) } }
        out
    }.getOrDefault(emptyList())

    fun saveConnectors(connectors: List<Connector>) {
        val arr = JSONArray()
        connectors.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_CONNECTORS, arr.toString()).apply()
    }

    private companion object {
        const val KEY_PROFILES = "profiles_v1"
        const val KEY_CONVERSATIONS = "conversations_v1"
        const val KEY_SETTINGS = "settings_v1"
        const val KEY_FILES = "files_v1"
        const val KEY_TASKS = "tasks_v1"
        const val KEY_PROJECTS = "projects_v1"
        const val KEY_CUSTOM_SKILLS = "custom_skills_v1"
        const val KEY_CONNECTORS = "connectors_v1"
    }
}
