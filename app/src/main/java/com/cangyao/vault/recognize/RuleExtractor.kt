package com.cangyao.vault.recognize

import com.cangyao.vault.data.Kind

data class Candidate(
    val kind: Kind,
    val name: String,
    val secret: String,
    val fields: Map<String, String>,
    val confidence: Float,
    val reason: String,
)

/**
 * 规则优先：认出「密码/账号/SSID/密钥」这类线索，评分 >= 0.8 直接进候选，
 * 弱的留给小模型判断。
 */
object RuleExtractor {

    private val passwordKeys = listOf("密码", "口令", "password", "passwd", "pwd", "PIN", "配对码", "开锁码")
    private val accountKeys = listOf("账号", "用户名", "帐号", "username", "user", "email", "邮箱", "手机号")
    private val wifiKeys = listOf("SSID", "WiFi", "wifi", "无线网络")

    private val kv = Regex("""^\s*([^:=：\s]{1,16})\s*[:=：]\s*(.+?)\s*$""")
    private val wifiName = Regex("""(?i)\b(?:SSID|wifi)\b\s*[:：=]?\s*([\w\-.@ ]{2,32})""")
    private val skLike = Regex("""\b(sk-[A-Za-z0-9_\-]{16,}|ghp_[A-Za-z0-9]{20,}|Bearer\s+[A-Za-z0-9\-._~+/]{20,})""")
    private val pairingCode = Regex("""(?i)(?:配对码|pin)\s*[:：=]?\s*(\d{4,8})""")
    private val phone = Regex("""\b1[3-9]\d{9}\b""")
    private val email = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")

    fun extract(lines: List<String>): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val pairs = mutableMapOf<String, String>()
        for (raw in lines) {
            val line = raw.trim()
            kv.matchEntire(line)?.let { m ->
                pairs[m.groupValues[1].trim()] = m.groupValues[2].trim()
            }
        }

        // 1. 密钥（sk-/ghp_/Bearer）
        lines.forEach { line ->
            skLike.find(line)?.let { m ->
                val token = m.value.removePrefix("Bearer").trim()
                val where = pairs.keys.firstOrNull { k -> k !in passwordKeys && k.length in 2..12 } ?: ""
                out += Candidate(
                    kind = Kind.KEY,
                    name = (where.ifBlank { "API 密钥" }) + " " + token.take(3),
                    secret = token,
                    fields = if (where.isBlank()) emptyMap() else mapOf("用在哪" to where),
                    confidence = 0.95f,
                    reason = "开头的 ${token.take(3)} 和长度像 API key。",
                )
            }
        }

        // 2. WiFi：SSID + 密码
        val ssid = wifiName.find(lines.joinToString("\n"))?.groupValues?.get(1)?.trim()
        val wifiPwd = pairs.entries.firstOrNull { (k, _) -> passwordKeys.any { it in k } }?.value
        if (ssid != null && wifiPwd != null) {
            out += Candidate(
                kind = Kind.WIFI,
                name = ssid,
                secret = wifiPwd,
                fields = mapOf("WiFi 名字" to ssid),
                confidence = 0.9f,
                reason = "找到 WiFi 名字，下面紧跟着「密码」那一项。",
            )
        }

        // 3. 账号 + 密码
        val pwd = pairs.entries.firstOrNull { (k, _) -> passwordKeys.any { it.equals(k, true) || k.contains("密码") } }?.value
        val user = pairs.entries.firstOrNull { (k, _) -> accountKeys.any { k.contains(it, true) } }?.value
            ?: lines.firstOrNull { email.containsMatchIn(it) || phone.containsMatchIn(it) }
        if (pwd != null && user != null) {
            val site = pairs.keys.firstOrNull { k -> accountKeys.none { k.contains(it, true) } && passwordKeys.none { k.contains(it, true) } } ?: "账号"
            out += Candidate(
                kind = Kind.ACCOUNT,
                name = site,
                secret = pwd,
                fields = mapOf("账号" to user),
                confidence = 0.85f,
                reason = "「$site」下面同时有账号和密码。",
            )
        }

        // 3b. 只认到密码、没配到账号：语音里很常见（「我的淘宝密码是 xxx」），
        // 不能因为凑不齐「账号 + 密码」两条就当没认出来。名字取句子里给的线索。
        if (out.none { it.kind == Kind.ACCOUNT } && pwd != null) {
            val hint = pairs.entries.firstOrNull { (k, _) ->
                k.length in 1..12 &&
                    passwordKeys.none { k.contains(it, true) } &&
                    accountKeys.none { k.contains(it, true) }
            }?.value
            out += Candidate(
                kind = Kind.ACCOUNT,
                name = hint?.takeIf { it.isNotBlank() } ?: "未命名",
                secret = pwd,
                fields = emptyMap(),
                confidence = 0.6f,
                reason = "只认到一条密码，名字可以自己改。",
            )
        }

        // 4. 配对码
        pairingCode.find(lines.joinToString("\n"))?.let { m ->
            out += Candidate(
                kind = Kind.BLUETOOTH,
                name = "蓝牙设备",
                secret = m.groupValues[1],
                fields = emptyMap(),
                confidence = 0.75f,
                reason = "写着「配对码」或 PIN，后面跟了一串数字。",
            )
        }

        return out.distinctBy { it.kind.name + it.secret }
    }
}
