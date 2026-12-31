package com.example.agentpad.data

import java.net.URI

/**
 * 出站网络安全策略：
 * - 仅允许 https:// 访问任意主机；
 * - 明文 http:// 只允许本机回环地址（与 res/xml/network_security_config.xml 保持一致），
 *   避免 API Key、对话内容与 Bearer Token 在局域网/公网被明文窃听；
 * - 禁止在 URL 中内嵌用户名/密码，凭据必须走 API Key 字段（Keystore 加密存储）。
 */
object NetworkGuard {
    private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]", "10.0.2.2")

    fun isLoopbackHost(host: String): Boolean =
        host.trim().trimEnd('.').lowercase() in LOOPBACK_HOSTS

    fun validateBaseUrl(raw: String, label: String = "接口地址"): String? {
        val url = raw.trim()
        if (url.isBlank()) return "$label 不能为空"
        val uri = runCatching { URI(url) }.getOrNull() ?: return "$label 格式不正确"
        val scheme = uri.scheme?.lowercase() ?: return "$label 需以 https:// 或 http:// 开头"
        if (scheme != "https" && scheme != "http") return "$label 仅支持 https:// 或 http://"
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return "$label 缺少有效主机名"
        if (uri.userInfo != null) return "$label 不应包含用户名或密码，请将凭据填入 API Key"
        if (uri.fragment != null) return "$label 不应包含 # 片段"
        if (scheme == "http" && !isLoopbackHost(host)) {
            return "出于安全考虑，仅允许本机地址（127.0.0.1 / localhost）使用 http://；请改用 https://，或对局域网 llama-server 使用 adb reverse tcp:18181 tcp:18181 映射到本机"
        }
        return null
    }

    /**
     * 自定义 HTTP 工具 / 连接器目标地址校验：复用 [validateBaseUrl]（仅 https，明文 http 只允许回环），
     * 并拒绝链路本地、未指定地址与云元数据端点，降低模型诱导工具访问内网元数据服务的风险。
     */
    fun validateToolUrl(raw: String, label: String = "工具地址"): String? {
        validateBaseUrl(raw, label)?.let { return it }
        val host = runCatching { URI(raw.trim()).host }.getOrNull()?.trim()?.trimEnd('.')?.lowercase().orEmpty()
        val blocked = host.isEmpty() || host == "0.0.0.0" || host == "::" || host == "[::]" ||
            host.startsWith("169.254.") || host.startsWith("fe80:") || host.startsWith("[fe80:") ||
            host == "100.100.100.200" || host == "metadata.google.internal" || host.endsWith(".metadata.google.internal")
        if (blocked) return "$label 不允许访问链路本地或云元数据地址"
        return null
    }
}
