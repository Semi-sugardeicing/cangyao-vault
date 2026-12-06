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
 * 弱的只标低置信，交给用户确认。
 *
 * 两条路要同时认：
 *  - 同一行里写「密码：xxx」（表单、聊天记录）
 *  - 标签一行、值在下一行（几乎所有系统设置页、登录页都是这样）
 * 后者以前完全没处理，导致最常见的截图一张都认不出来。
 */
object RuleExtractor {

    private enum class Tag { PASSWORD, ACCOUNT, WIFI, KEY }

    private data class Kv(val label: String, val value: String, val tag: Tag)

    private val passwordKeys = listOf("密码", "口令", "password", "passwd", "pwd", "PIN", "配对码", "开锁码") +
        listOf("密碼", "通行碼", "配對碼", "開鎖碼")
    private val accountKeys = listOf("账号", "帐号", "用户名", "username", "user", "email", "邮箱", "手机号")
    private val wifiKeys = listOf("SSID", "WiFi", "wifi", "无线网络")

    /** 标签行的判定：整行就是「密码」「账号」「网络名称」「API Key」这类词（允许带冒号）。 */
    private val labelOf: Map<Tag, Regex> = mapOf(
        Tag.PASSWORD to Regex("""(?i)^(?:密码|密碼|口令|通行碼|password|passwd|pwd|pin|配对码|配對碼|開鎖碼)$"""),
        Tag.ACCOUNT to Regex("""(?i)^(?:账号|帐号|賬號|账户|帳戶|賬戶|用户名|用戶名|使用者名稱|使用者|登录名|登入名稱|username|user|email|邮箱|郵箱|手机号|手機號|账号名)$"""),
        Tag.WIFI to Regex("""(?i)^(?:网络名称|網路名稱|ssid|wifi|wi-?fi|无线网络|無線網路|wifi 名称|wifi 名稱)$"""),
        Tag.KEY to Regex("""(?i)^(?:密钥|密鑰|金鑰|api\s*key|apikey|api密钥|api金鑰|token|權杖|access\s*token|accesskey)$"""),
    )

    /** 按钮/状态字，长得像值但不是值——纵向配对时要跳过它们。 */
    private val uiWords = setOf(
        "登录", "登陆", "确定", "取消", "保存", "显示", "隐藏", "显示密码", "复制", "返回", "下一步",
        "提交", "获取验证码", "忘记密码", "已连接", "连接", "搜索", "删除", "添加", "完成", "跳过",
        "同意", "重试", "编辑", "设置", "帮助中心", "更多", "关闭", "打开", "发送", "刷新",
    )

    /** 同一行里的「标签：值」，值截到下一个标签之前，所以一行写两条也能拆开。 */
    private val inlineRe = Regex(
        """(账号名|账号|帐号|账户|用户名|登录名|密码|口令|password|passwd|pwd|PIN|配对码|token|Token|TOKEN|密钥|API\s*Key|apikey|SSID|WiFi|wifi|无线网络|网络名称|邮箱|email)\s*[:：=]\s*""",
        RegexOption.IGNORE_CASE,
    )

    private val wifiName = Regex("""(?i)\b(?:SSID|wifi)\b\s*[:：=]?\s*([\w\-.@ ]{2,32})""")

    /** 密钥允许中间带空格：OCR 会把长串按视觉断成几段。 */
    private val skLike = Regex("""\b(sk-[A-Za-z0-9_\-]{12,}|ghp_[A-Za-z0-9][A-Za-z0-9 ]{15,}|Bearer\s+[A-Za-z0-9\-._~+/][A-Za-z0-9\-._~+/ ]{15,})""")
    private val pairingCode = Regex("""(?i)(?:配对码|配對碼|pin)\s*[:：=]?\s*(\d{4,8})""")
    private val phone = Regex("""\b1[3-9]\d{9}\b""")
    private val email = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
    private val cjk = Regex("[\u4e00-\u9fff]")

    private fun tagOf(line: String): Tag? {
        var s = line.trim()
        s = s.replace(Regex("""^\d+\s*[.、)）]\s*"""), "")       // 去掉 "1." "2、" 这类序号
        s = s.replace(Regex("""^[「『\[(（<"'“”]+|[」』\])）>"'“”：:、。，,]+$"""), "")
        s = s.trim()
        if (s.isEmpty() || s.length > 12) return null
        return labelOf.entries.firstOrNull { it.value.matches(s) }?.key
    }

    /** 值看起来像不像「真的值」，不像就跳过（避免把按钮文字、说明句当密码）。 */
    private fun looksLikeValue(raw: String, tag: Tag): Boolean {
        val v = raw.trim()
        if (v.length !in 2..64) return false
        if (tagOf(v) != null) return false
        if (v.lowercase() in uiWords) return false
        if (v.endsWith("。") || v.endsWith("！") || v.endsWith("？")) return false
        if (v.contains("，") || v.contains("。") || v.contains("的")) return false
        val ascii = v.count { it.code in 33..126 }
        if (tag == Tag.KEY && ascii < 8) return false
        if (ascii == 0 && v.length > 24) return false
        if (v.count { it == ' ' } > 2) return false
        return true
    }

    /** 值尾部粘上中文按钮字时（"sk-xxx复制"）截掉中文，只留真的密钥主体。 */
    private fun sanitize(raw: String, tag: Tag): String {
        var v = raw.trim()
        if (tag == Tag.KEY || tag == Tag.PASSWORD) {
            val cut = cjk.find(v)
            if (cut != null && cut.range.first >= 6) v = v.substring(0, cut.range.first).trim()
        }
        if (tag == Tag.KEY) v = v.replace(" ", "")
        return v
    }

    private fun collectPairs(lines: List<String>): List<Kv> {
        val out = mutableListOf<Kv>()

        // 一、同一行里的「标签：值」，值到下一个标签之前为止
        for (line in lines) {
            val hits = inlineRe.findAll(line).toList()
            if (hits.isEmpty()) continue
            hits.forEachIndexed { i, m ->
                val start = m.range.last + 1
                val end = if (i + 1 < hits.size) hits[i + 1].range.first else line.length
                if (end <= start) return@forEachIndexed
                val label = m.groupValues[1]
                val tag = tagOf(label) ?: return@forEachIndexed
                val value = line.substring(start, end).trim()
                if (looksLikeValue(value, tag)) out += Kv(label.trim(), sanitize(value, tag), tag)
            }
        }

        // 二、标签一行、值在下面一到三行之内（跳过按钮/状态字）
        for (i in lines.indices) {
            val tag = tagOf(lines[i]) ?: continue
            var j = i + 1
            var hop = 0
            while (j < lines.size && hop < 3) {
                val v = lines[j].trim()
                if (v.isEmpty()) { j++; hop++; continue }
                if (tagOf(v) != null) break                   // 下一个标签顶上来，说明这个标签没值
                if (looksLikeValue(v, tag)) {
                    out += Kv(lines[i].trim(), sanitize(v, tag), tag)
                    break
                }
                j++; hop++
            }
        }
        return out.distinctBy { it.tag.name + "|" + it.value }
    }

    private fun keysOf(tag: Tag): List<String> = when (tag) {
        Tag.PASSWORD -> passwordKeys
        Tag.ACCOUNT -> accountKeys
        Tag.WIFI -> wifiKeys
        Tag.KEY -> listOf("key", "token", "密钥")
    }

    fun extract(lines: List<String>): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val pairs = collectPairs(lines)
        val joined = lines.joinToString("\n")

        fun first(tag: Tag): Kv? = pairs.firstOrNull { it.tag == tag }

        // 1. 密钥（sk-/ghp_/Bearer）。名字优先用同一处的标签（「API Key」），没有才叫「API 密钥」。
        lines.forEach { line ->
            skLike.find(line)?.let { m ->
                var token = m.value.removePrefix("Bearer").trim().replace(" ", "")
                // OCR 把长串断到下一行：当前段明显还没写满、下一行又是纯字母数字时才接上
                val idx = lines.indexOf(line)
                val need = if (token.startsWith("ghp_")) 34 else 29
                if (idx >= 0 && idx + 1 < lines.size && token.length < need) {
                    val next = lines[idx + 1].trim()
                    if (Regex("^[A-Za-z0-9]{4,}$").matches(next)) token += next
                }
                val label = pairs.firstOrNull { it.tag == Tag.KEY }?.label
                    ?: pairs.firstOrNull { it.tag != Tag.PASSWORD && it.tag != Tag.ACCOUNT }?.label
                out += Candidate(
                    kind = Kind.KEY,
                    name = label?.trim()?.ifBlank { null } ?: "API 密钥",
                    secret = token,
                    fields = emptyMap(),
                    confidence = 0.95f,
                    reason = "开头的 ${token.take(3)} 和长度像 API key。",
                )
            }
        }

        // 2. WiFi：名字 + 密码
        val ssid = first(Tag.WIFI)?.value ?: wifiName.find(joined)?.groupValues?.get(1)?.trim()
        val wifiPwd = first(Tag.PASSWORD)?.value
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
        val pwd = wifiPwd
        val user = first(Tag.ACCOUNT)?.value
            ?: lines.firstOrNull { email.containsMatchIn(it) || phone.containsMatchIn(it) }
        if (pwd != null && user != null) {
            val site = siteGuess(lines, pairs)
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
        // 已经认出 WiFi 的不要再造一条账号——那种页面的「密码」就是 WiFi 密码。
        val wifiMade = out.any { it.kind == Kind.WIFI }
        if (!wifiMade && out.none { it.kind == Kind.ACCOUNT } && pwd != null) {
            val hint = pairs.firstOrNull { it.tag != Tag.PASSWORD && it.tag != Tag.ACCOUNT }?.value
            out += Candidate(
                kind = Kind.ACCOUNT,
                name = hint?.takeIf { it.isNotBlank() } ?: siteGuess(lines, pairs),
                secret = pwd,
                fields = emptyMap(),
                confidence = 0.6f,
                reason = "只认到一条密码，名字可以自己改。",
            )
        }

        // 4. 配对码
        pairingCode.find(joined)?.let { m ->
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

    /** 从页面标题里猜名字：第一个不像标签、不像值、不含数字的短行。 */
    private fun siteGuess(lines: List<String>, pairs: List<Kv>): String {
        val used = pairs.map { it.value.trim() }.toSet()
        for (raw in lines) {
            var s = raw.trim().trimStart('|', '｜', '-', '·').trim()
            // 「站名: 淘宝」这种带前缀的，取冒号后面那段
            val colon = s.indexOfFirst { it == ':' || it == '：' }
            if (colon in 1 until s.length - 1) s = s.substring(colon + 1).trim()
            if (s.length !in 2..12) continue
            if (tagOf(s) != null) continue
            if (s in used) continue
            if (s.lowercase() in uiWords) continue
            if (s.count { it.isDigit() } > 0) continue
            if (s.contains("，") || s.contains("。")) continue
            return s
        }
        return "账号"
    }
}