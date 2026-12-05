package com.cangyao.vault.recognize

import com.cangyao.vault.recognize.Candidate
import com.cangyao.vault.recognize.RuleExtractor

/**
 * 把系统语音识别吐出的一整段中文口语，转成 RuleExtractor 认得的「键: 值」行，
 * 再交给 RuleExtractor.extract 生成 Candidate（自己不造 Candidate）。
 */
object VoiceExtractor {

    // 口语里的键名别名；英文不区分大小写。长 alias 排前面，避免 user 抢在 username 之前匹配。
    private val passwordAliases = listOf("口令", "密码", "password", "passwd", "pwd")
    private val accountAliases = listOf("用户名", "帐号", "账号", "username", "user")
    private val ssidAliases = listOf("无线网络", "wifi", "ssid")
    private val secretAliases = listOf("密钥", "token", "key")
    private val pairingAliases = listOf("配对码", "pin")

    private val aliasAlternation = (passwordAliases + accountAliases + ssidAliases
            + secretAliases + pairingAliases)
        .sortedByDescending { it.length }
        .joinToString("|") { alias ->
            // ASCII alias 加单词边界，避免 示例账号里的 user 被当成新键
            if (alias.all { it.code in 0..127 }) """\b${Regex.escape(alias)}\b""" else Regex.escape(alias)
        }

    // 键与值之间的连接词：是/为/等于/is/冒号都可省略；WiFi 常跟「名字/名称」
    private val link = """(?:\s*(?:名字|名称)?\s*(?:是|为|等于|叫|叫做|名叫|is|[:：=])?\s*)?"""

    // 口语连接词：出现即视作一句结束，避免连说两句时把后一句吞进前一句的值
    private val connectiveAlternation = listOf("另外一个", "然后", "接着", "另外", "还有")
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }

    // 先分句：中英文标点、多个空格、口语连接词，以及「空格 + 下一个已知键名」。
    // 最后一条保证「密码是 abc123 账号是 zhangsan」这种无标点连说也能拆成两条。
    private val segmentSplitRegex = Regex(
        """[，,、。！？；;!?]+|[ \t]{2,}|$connectiveAlternation|(?<=\S)[ \t]+(?=$aliasAlternation)""",
        RegexOption.IGNORE_CASE
    )

    // 值惰性匹配，遇到下一个已知键名、连接词、标点或结尾就截断，防止吞进下一句内容
    private val pairRegex = Regex(
        """(?i)(?<key>$aliasAlternation)$link(?<value>.+?)(?=$aliasAlternation|$connectiveAlternation|[。！？；;!?，,]|$)""",
        RegexOption.DOT_MATCHES_ALL
    )

    // 兜底用的 token 识别，和 RuleExtractor 的 skLike 对齐
    private val tokenRegex = Regex(
        """(?:sk-[A-Za-z0-9_\-]{16,}|ghp_[A-Za-z0-9]{20,}|Bearer\s+[A-Za-z0-9\-._~+/]{20,})""",
        RegexOption.IGNORE_CASE
    )

    // 短 token（如示例串 abc）虽不到 8 字符仍应保留，不能被「值太短」规则误杀
    private fun looksLikeToken(value: String): Boolean =
        value.startsWith("sk-", ignoreCase = true)
            || value.startsWith("ghp_", ignoreCase = true)
            || value.startsWith("Bearer", ignoreCase = true)

    // 键名前面那段口语：「我的淘宝」「我家里的路由器」——去掉虚词后当站点名用
    private val fillerPrefix = Regex("""^(?:我的|我家的|我家|家里的|我们家|这是|这个是|这个|那个|一个|公司的|公司|在|给|帮我把|把)+""")
    private val fillerSuffix = Regex("""[的了吗呀啊]+$""")

    private fun siteHint(raw: String): String? {
        var s = raw.trim().trim('，', ',', '。', '.', ' ', '、', '：', ':')
        s = fillerPrefix.replace(s, "").trim()
        s = fillerSuffix.replace(s, "").trim()
        return s.takeIf { it.length in 2..12 && it.none { c -> c.isDigit() } }
    }

    fun extract(spoken: String): List<Candidate> {
        val lines = mutableListOf<String>()
        // 先分句，再对每一句单独跑 pairRegex，惰性值不会越过分隔符吞进下一句
        val segments = segmentSplitRegex.split(spoken).map { it.trim() }.filter { it.isNotEmpty() }
        for (segment in segments) {
            for (m in pairRegex.findAll(segment)) {
                val key = m.groups["key"]?.value?.lowercase() ?: continue
                val value = m.groups["value"]?.value
                    ?.trim()
                    ?.trimEnd('。', '！', '？', '；', '，', ',', ';')
                    ?.trim()
                    ?: continue
                // 「无线网络的密码是…」会把 SSID 值截成单个「的」，这类长度≤1 的疑似值直接丢弃
                if (value.length <= 1) continue

                when (key) {
                    // 「我的淘宝密码是 xxx」：键名前面那段通常就是站点名，顺手当名字留下
                    in passwordAliases -> {
                        siteHint(segment.substring(0, m.range.first))?.let { lines += "站名: $it" }
                        lines += "密码: $value"
                    }
                    in accountAliases  -> lines += "账号: $value"
                    in ssidAliases     -> lines += "SSID: $value"
                    in pairingAliases  -> lines += "配对码: $value"
                    // 密钥/token/key：值太短且不像 token（如只截到「是」）就跳过，
                    // 交给末尾的 tokenRegex 兜底，避免把整句话当 token 存错
                    in secretAliases   -> {
                        if (value.length >= 8 || looksLikeToken(value)) lines += value
                    }
                }
            }
        }

        // 兜底：没解析出 kv 行，但句子里确实有 sk-/ghp_/Bearer token，整句丢给 RuleExtractor
        if (lines.isEmpty() && tokenRegex.containsMatchIn(spoken)) {
            lines += spoken.trim()
        }

        return RuleExtractor.extract(lines)
    }
}
