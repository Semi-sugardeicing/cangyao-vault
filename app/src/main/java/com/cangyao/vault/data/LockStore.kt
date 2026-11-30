package com.cangyao.vault.data

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import kotlin.math.abs

/**
 * 打开密码（只锁界面，不参与数据加密）的本地校验 + 恢复方式。
 *
 * 硬约束（用户拍板，别推翻）：
 * - 打开密码只锁 UI，绝不派生/包裹数据密钥；忘密码不丢数据。
 * - 恢复码 / 验证器动态码只是"进门的钥匙"，是认证因子，不碰加密。
 * - 设备绑定（Keystore）与恢复码是并列路径，不互斥。
 *
 * 存储：SharedPreferences 私有目录；pin 用 PBKDF2(200k) + Keystore HMAC pepper；
 * 恢复码只存 HMAC 摘要（Keystore 密钥），匹配即删行（一次性、Room 式事务语义用 synchronized 保证）。
 */
object LockStore {

    private const val PREF = "cangyao_lock"
    private const val ALIAS_HMAC = "cangyao_lock_hmac_key"   // SIGN/VERIFY，独立于字段/库/备份密钥
    private const val PBKDF2_ITER = 200_000
    private const val PIN_LEN = 6
    private const val MAX_FAIL = 5
    private const val LOCK_MS = 60_000L
    private const val TOTP_STEP = 30_000L
    private const val GCM_TAG_BITS = 128
    private const val PEPPER_SEED = "cangyao-lock-pepper-v1"

    // Crockford Base32：去掉 I L O U，抄写不易混
    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    // RFC4648 Base32：验证器种子格式， Authenticator 认这个
    private const val RFC4648 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val rnd = SecureRandom()

    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (!::prefs.isInitialized) {
            prefs = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        }
    }

    private fun sp(): SharedPreferences {
        if (!::prefs.isInitialized) throw IllegalStateException("LockStore.init(ctx) 未调用")
        return prefs
    }

    // ---------- Keystore HMAC 密钥（SIGN/VERIFY，一密钥一用途）----------

    private fun hmacKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS_HMAC, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS_HMAC, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun hmac(data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(hmacKey()) }.doFinal(data)

    /** 不可导出的设备 pepper，拼进 PBKDF2 输入；拿到 SP 文件也爆破不了。 */
    private fun pepper(): ByteArray = hmac(PEPPER_SEED.toByteArray(Charsets.UTF_8))

    // ---------- 状态 ----------

    fun isEnabled(): Boolean = sp().contains("pin_hash")
    fun hasPin(): Boolean = sp().getString("pin_hash", null) != null
    fun is2faBound(): Boolean = sp().getString("totp_secret", null) != null
    fun onboardingSeen(): Boolean = sp().getBoolean("onboarding_seen", false)
    fun markOnboardingSeen() = sp().edit().putBoolean("onboarding_seen", true).apply()

    fun askedSetup(): Boolean = sp().getBoolean("asked_setup", false)
    fun markAskedSetup() = sp().edit().putBoolean("asked_setup", true).apply()

    /** 锁定的单调截止时刻（elapsedRealtime 时基），改系统时间绕不过。 */
    private fun lockedUntilRaw(): Long {
        val raw = sp().getLong("locked_until", 0L)
        if (raw <= 0L) return 0L
        // 升级兼容：旧版本把墙钟时间戳（约 1.7e12）写进了 locked_until。
        // 新逻辑按 elapsedRealtime（开机毫秒数，远小于墙钟）解读会误判为「永久锁定」。
        // 超过一个合理窗口的值视为旧格式的过期残留，直接作废。
        // 合法新锁 = elapsedRealtime(锁定时) + LOCK_MS，永远不可能大于「当前 elapsedRealtime + LOCK_MS + 5s」。
        if (raw > SystemClock.elapsedRealtime() + LOCK_MS + 5_000L) return 0L
        return raw
    }

    /**
     * 给 UI 倒计时用的墙钟截止时刻。
     * 底层仍是单调时基；这里只换算成 System.currentTimeMillis() 时基，
     * 让现有 LockScreen 的倒计时代码不用改就能继续工作。
     */
    fun lockedUntil(): Long {
        val raw = lockedUntilRaw()
        return if (raw <= 0L) 0L else raw - SystemClock.elapsedRealtime() + System.currentTimeMillis()
    }

    fun isLocked(): Boolean = lockedUntilRaw() > SystemClock.elapsedRealtime()
    fun failedCount(): Int = sp().getInt("failed", 0)

    // ---------- 打开密码：设置 / 校验 ----------

    /**
     * 弱密码判定（UI 的强度提示/按钮可用性与 setPin/resetPin 的最终校验共用这一处）。
     * 覆盖：常见码 + 全同 + 5 位连续（递增/递减）+ 循环增减。
     * 必须是 object LockStore 的公开成员，UI 通过 LockStore.isWeakPin(...) 调用。
     */
    fun isWeakPin(pin: String): Boolean {
        if (pin in COMMON_PINS) return true
        if (pin.length != PIN_LEN || !pin.all { it in '0'..'9' }) return true
        if (pin.toSet().size == 1) return true                     // 111111
        // 5 位连续：01234..56789 / 98765..32109，出现在任意位置（含 6 位连续）
        if (SEQ_PINS.any { pin.contains(it) }) return true
        val d = pin.map { it - '0' }
        val inc = d.zip(d.drop(1)).all { (a, b) -> (b - a + 10) % 10 == 1 }
        val dec = d.zip(d.drop(1)).all { (a, b) -> (a - b + 10) % 10 == 1 }
        // 循环增减：789012 / 890123 / 901234 / 098765 / 210987 等
        return inc || dec
    }

    /** 常见码（与旧 UI 的 COMMON_PINS 一致，避免两套判定不一致）。 */
    private val COMMON_PINS = setOf(
        "123456", "000000", "111111", "222222", "333333",
        "444444", "555555", "666666", "777777", "888888",
        "999999", "123123", "654321", "5201314",
    )

    /** 5 位连续片段（递增/递减），命中任意一段即弱。 */
    private val SEQ_PINS = listOf(
        "01234", "12345", "23456", "34567", "45678", "56789",
        "98765", "87654", "76543", "65432", "54321", "43210", "32109",
    )

    /**
     * 设置打开密码。弱密码温和拒绝（返回 false），不再 require 抛异常——
     * 抛异常在 IO 协程里未捕获会让设密码/重置密码两条路径闪退。
     * 返回 true 表示写入成功；Kotlin 允许调用方忽略返回值，现有调用点无需改。
     */
    fun setPin(pin: String): Boolean {
        if (isWeakPin(pin)) return false
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val hash = pbkdf2(pin, salt)
        sp().edit()
            .putString("pin_salt", b64(salt))
            .putString("pin_hash", b64(hash))
            .putInt("failed", 0)
            .putLong("locked_until", 0L)
            .apply()
        return true
    }

    enum class VerifyResult { OK, WRONG, LOCKED, NO_PIN }

    @Synchronized
    fun verifyPin(pin: String): VerifyResult {
        val saltS = sp().getString("pin_salt", null) ?: return VerifyResult.NO_PIN
        val hashS = sp().getString("pin_hash", null) ?: return VerifyResult.NO_PIN
        if (isLocked()) return VerifyResult.LOCKED
        val salt = unb64(saltS)
        val ok = constantEq(pbkdf2(pin, salt), unb64(hashS))
        if (ok) {
            sp().edit().putInt("failed", 0).putLong("locked_until", 0L).apply()
            return VerifyResult.OK
        }
        noteFailureLocked()
        return if (isLocked()) VerifyResult.LOCKED else VerifyResult.WRONG
    }

    @Synchronized
    fun noteFailure() = noteFailureLocked()

    private fun noteFailureLocked() {
        // 已处于锁定期：不再累加失败次数、不再续锁，避免每次错误都把锁再续 60 秒（无限续锁）。
        if (isLocked()) return
        val n = sp().getInt("failed", 0) + 1
        val ed = sp().edit()
        if (n >= MAX_FAIL) {
            // 进锁定时清零计数：锁到期后重新从第 1 次开始数，而不是一旦锁过就每次错都立刻重锁。
            // 截止时刻用 elapsedRealtime（单调时钟），改系统时间绕不过。
            ed.putInt("failed", 0).putLong("locked_until", SystemClock.elapsedRealtime() + LOCK_MS)
        } else {
            ed.putInt("failed", n)
        }
        ed.apply()
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val peppered = pepper() + pin.toByteArray(Charsets.UTF_8)
        val spec = PBEKeySpec(
            String(peppered, Charsets.ISO_8859_1).toCharArray(),
            salt, PBKDF2_ITER, 256
        )
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    // ---------- 验证器 TOTP（RFC 6238，纯本地，零依赖）----------

    /** 生成 RFC4648 Base32 种子（16 字符 = 80 bit）。 */
    fun newTotpSecret(): String {
        val bytes = ByteArray(10).also { rnd.nextBytes(it) }
        return bytesToBase32(bytes, RFC4648)
    }

    /** 绑定；返回 otpauth:// 供 UI 显示/生成二维码。 */
    fun bind2fa(secretBase32: String): String {
        // 清掉旧的重放游标：时钟偏差写入未来 step 后会误拒新动态码；重新绑定必须从头校验。
        sp().edit()
            .putString("totp_secret", secretBase32.trim().uppercase())
            .remove("totp_last_step")
            .apply()
        val label = "Cangyao"
        return "otpauth://totp/$label?secret=$secretBase32&issuer=Cangyao&algorithm=SHA1&digits=6&period=30"
    }

    fun totpSecretBase32(): String? = sp().getString("totp_secret", null)

    /**
     * 校验 6 位动态码，接受 ±1 时间窗，且同一时间步只能用一次（防重放）。
     * TOTP 的时间步按标准用 Unix 时间（System.currentTimeMillis）计算，这是协议要求，不是锁定时钟。
     * 锁定期内直接拒绝；失败计入 noteFailure()，与 PIN 共用同一套 5 次锁 1 分钟策略。
     */
    @Synchronized
    fun verifyTotp(code: String): Boolean {
        if (isLocked()) return false
        val secret = totpSecretBase32() ?: return false
        if (code.length != 6 || !code.all { it in '0'..'9' }) {
            noteFailureLocked()
            return false
        }
        val step = System.currentTimeMillis() / TOTP_STEP
        val last = sp().getLong("totp_last_step", -1L)
        for (delta in longOf(-1, 0, 1)) {
            val s = step + delta
            if (s <= last) continue
            val expect = totpAt(base32ToBytes(secret, RFC4648), s)
            if (constantEqDigit(code, expect)) {
                sp().edit().putLong("totp_last_step", s).apply()
                return true
            }
        }
        noteFailureLocked()
        return false
    }

    private fun totpAt(secret: ByteArray, step: Long): String {
        val msg = ByteArray(8) { i -> ((step shr (8 * (7 - i))) and 0xFF).toByte() }
        val mac = Mac.getInstance("HmacSHA1").apply {
            init(javax.crypto.spec.SecretKeySpec(secret, "HmacSHA1"))
        }.doFinal(msg)
        val off = (mac[mac.size - 1].toInt() and 0x0F)
        val bin = ((mac[off].toInt() and 0x7F) shl 24) or
                  ((mac[off + 1].toInt() and 0xFF) shl 16) or
                  ((mac[off + 2].toInt() and 0xFF) shl 8) or
                  (mac[off + 3].toInt() and 0xFF)
        return (bin % 1_000_000).toString().padStart(6, '0')
    }

    private fun longOf(vararg v: Long) = v

    // ---------- 一次性恢复码 ----------

    /** 生成 10 个 13 字符 Crockford Base32 码（约 65 bit），只存 HMAC 摘要。 */
    @Synchronized
    fun generateRecoveryCodes(): List<String> {
        val codes = (0 until 10).map { randomCrockford(13) }
        storeRecoveryCodes(codes)
        return codes
    }

    fun remainingRecoveryCodes(): Int = sp().getStringSet("recovery_hashes", emptySet())?.size ?: 0

    /** 匹配即用掉一个；规范化输入（去空格、连字符、I→1、L→1、O→0、U→V、大写）。 */
    @Synchronized
    fun verifyAndBurnRecoveryCode(code: String): Boolean {
        val norm = normalize(code)
        if (norm.length != 13) return false
        val target = b64(hmac(norm.toByteArray(Charsets.UTF_8)))
        val set = sp().getStringSet("recovery_hashes", emptySet())?.toMutableSet() ?: return false
        if (!set.remove(target)) return false
        sp().edit().putStringSet("recovery_hashes", set).apply()
        return true
    }

    private fun storeRecoveryCodes(codes: List<String>) {
        val hashes = codes.map { b64(hmac(normalize(it).toByteArray(Charsets.UTF_8))) }.toSet()
        sp().edit().putStringSet("recovery_hashes", hashes).apply()
    }

    private fun normalize(s: String): String = s.trim().uppercase()
        .replace("-", "").replace(" ", "")
        .replace('I', '1').replace('L', '1').replace('O', '0').replace('U', 'V')

    // ---------- 重置 / 关闭 ----------

    /** 忘密码进门后设新密码：清失败计数、换一组新恢复码（旧码全作废），2FA 保留。 */
    @Synchronized
    fun resetPin(newPin: String): List<String> {
        // 弱密码温和拒绝：不写入、也不换码，避免旧码白废掉却没设成新密码。
        if (isWeakPin(newPin)) return emptyList()
        setPin(newPin)                    // 内部已清 failed / locked_until
        // 重置后清掉 TOTP 重放游标：时钟偏差写入未来 step 后会误拒新动态码。
        sp().edit().remove("totp_last_step").apply()
        return generateRecoveryCodes()
    }

    /** 开发者模式「一键变新用户」：连 asked_setup 一起清，冷启动会重新弹首次引导。 */
    fun resetForFreshInstall() {
        sp().edit().clear().apply()
    }

    fun disableLock() {
        sp().edit()
            .remove("pin_salt").remove("pin_hash")
            .remove("totp_secret").remove("recovery_hashes")
            .remove("failed").remove("locked_until").remove("totp_last_step")
            .apply()
    }

    // ---------- 编解码 / 常量时间比较 ----------

    private fun randomCrockford(n: Int): String =
        (0 until n).map { CROCKFORD[rnd.nextInt(CROCKFORD.length)] }.joinToString("")
            .also { /* 每 4 位一组便于抄写，由 UI 自己排版 */ }

    private fun bytesToBase32(bytes: ByteArray, alphabet: String): String {
        val sb = StringBuilder()
        var bits = 0; var acc = 0
        for (b in bytes) {
            acc = (acc shl 8) or (b.toInt() and 0xFF); bits += 8
            while (bits >= 5) { bits -= 5; sb.append(alphabet[(acc shr bits) and 0x1F]) }
        }
        if (bits > 0) sb.append(alphabet[(acc shl (5 - bits)) and 0x1F])
        return sb.toString()
    }

    private fun base32ToBytes(s: String, alphabet: String): ByteArray {
        var bits = 0; var acc = 0
        val out = mutableListOf<Byte>()
        for (ch in s.trim().uppercase()) {
            val v = alphabet.indexOf(ch); if (v < 0) continue
            acc = (acc shl 5) or v; bits += 5
            if (bits >= 8) { bits -= 8; out.add(((acc shr bits) and 0xFF).toByte()) }
        }
        return out.toByteArray()
    }

    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    private fun constantEq(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var d = 0
        for (i in a.indices) d = d or (a[i].toInt() xor b[i].toInt())
        return d == 0
    }

    private fun constantEqDigit(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var d = 0
        for (i in a.indices) d = d or (a[i].code xor b[i].code)
        return d == 0
    }
}
