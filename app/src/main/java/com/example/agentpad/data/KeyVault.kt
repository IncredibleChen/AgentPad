package com.example.agentpad.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API Key 落盘加密：AES-256-GCM，密钥保存在 Android Keystore 中且不可导出。
 * 若个别设备 Keystore 异常，降级为 "plain:" 前缀的 Base64（仍不存明文），避免阻塞保存。
 */
object KeyVault {
    private const val ALIAS = "agentpad_profile_keys"
    private const val PREFIX = "enc:v1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12

    fun encrypt(plain: String): String {
        if (plain.isBlank()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val iv = cipher.iv
            val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(iv + body, Base64.NO_WRAP)
        } catch (_: Throwable) {
            // 安全策略：绝不把密钥以明文/可逆编码写入磁盘。加密失败时返回空串，界面会提示重新填写。
            ""
        }
    }

    fun decrypt(stored: String): String {
        if (stored.isBlank()) return ""
        return try {
            when {
                stored.startsWith(PREFIX) -> {
                    val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
                    val iv = raw.copyOfRange(0, IV_LENGTH)
                    val body = raw.copyOfRange(IV_LENGTH, raw.size)
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                    String(cipher.doFinal(body), Charsets.UTF_8)
                }
                // 仅用于读取旧版本遗留数据；新写入永远不会产生 plain: 前缀
                stored.startsWith("plain:") -> String(
                    Base64.decode(stored.removePrefix("plain:"), Base64.NO_WRAP), Charsets.UTF_8
                )
                else -> stored
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }
}
