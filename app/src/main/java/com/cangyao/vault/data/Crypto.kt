package com.cangyao.vault.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.util.Base64

/**
 * 所有密钥都在 Android Keystore 里，不可导出。
 * - db_key：SQLCipher 的库口令（随机 32 字节，Base64 后当 passphrase）
 * - field_key：每条记录的 secret 做 AES-GCM
 * - backup_key：备份文件做 AES-GCM（设备绑定，换机解不开）
 */
object Crypto {

    private const val PROV = "AndroidKeyStore"
    private const val ALIAS_DB = "cangyao_db_key"
    private const val ALIAS_FIELD = "cangyao_field_key"
    private const val ALIAS_BACKUP = "cangyao_backup_key"
    private const val GCM_TAG_BITS = 128
    private const val DB_PASSPHRASE_SEED = "cangyao-db-passphrase-v1"

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROV).apply { load(null) }

    private fun ensure(alias: String): SecretKey {
        val ks = keyStore()
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROV)
        kg.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return kg.generateKey()
    }

    /**
     * SQLCipher 的库口令。
     *
     * 必须**每次启动都得到同一串字节**，否则库打不开。
     * 所以不能用 AES-GCM（IV 随机，结果每次都不一样），改用 Keystore 里的
     * HMAC-SHA256 密钥对固定输入做 MAC —— HMAC 是确定性的，且密钥不可导出。
     */
    fun dbPassphrase(): ByteArray {
        val key = ensureHmac(ALIAS_DB)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        val raw = mac.doFinal(DB_PASSPHRASE_SEED.toByteArray(Charsets.UTF_8))
        return Base64.encode(raw, Base64.NO_WRAP)
    }

    private fun ensureHmac(alias: String): SecretKey {
        val ks = keyStore()
        val existing = (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
        // 旧版本可能用同一个别名建过 AES 密钥，算法不符就删掉重建，
        // 否则 Mac.init 会报 Incompatible purpose。
        if (existing != null && existing.algorithm == "HmacSHA256") return existing
        if (existing != null) ks.deleteEntry(alias)
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, PROV)
        kg.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
        )
        return kg.generateKey()
    }

    fun encryptField(plain: String): ByteArray {
        val key = ensure(ALIAS_FIELD)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        val iv = c.iv
        val body = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return iv + body
    }

    fun decryptField(blob: ByteArray): String {
        // B-03: 坏密文绝不抛异常到调用方（否则经 reveal → 协程冒泡直接闪退）。
        // 签名保持非 null String，因为 VaultRepository.reveal 依赖该类型。
        if (blob.size <= 12) return ""
        return runCatching {
            val key = ensure(ALIAS_FIELD)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, blob, 0, 12))
            String(c.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun encryptBackup(bytes: ByteArray): ByteArray {
        val key = ensure(ALIAS_BACKUP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        return c.iv + c.doFinal(bytes)
    }

    fun decryptBackup(blob: ByteArray): ByteArray {
        // B-03: 同上，签名保持非 null ByteArray（SettingsScreen.restore 依赖该类型）。
        if (blob.size <= 12) return ByteArray(0)
        return runCatching {
            val key = ensure(ALIAS_BACKUP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, blob, 0, 12))
            c.doFinal(blob, 12, blob.size - 12)
        }.getOrDefault(ByteArray(0))
    }

    fun mask(secret: String): String {
        if (secret.isEmpty()) return ""
        if (secret.length <= 8) return "••••"
        return secret.take(4) + "****" + secret.takeLast(4)
    }
}
