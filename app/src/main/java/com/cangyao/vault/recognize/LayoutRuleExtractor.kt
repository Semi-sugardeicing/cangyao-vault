package com.cangyao.vault.recognize

import com.cangyao.vault.data.Kind

/** 认出来的一行字，带它在图上的位置（像素）。位置用来判断哪个值配哪个标签。 */
data class OcrLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f
    val h: Int get() = bottom - top
}

/**
 * 带版式的规则归类。
 *
 * 只按「文字顺序」猜是不行的：手机上大量页面是「左列标签、右列值」或「表头 + 若干行」，
 * ML Kit 按阅读顺序返回时会先把一整列标签吐完、再吐一整列值。所以这里用坐标来判断：
 *
 *  1. 先按 y 把字聚成行
 *  2. 同一行里「标签 + 右边的值」直接配（表格、两栏详情）
 *  3. 表头标签记住列位置，下面的行按列取值（密码表格）
 *  4. 单列版式：标签在上、值在下，按列对齐往下找
 *  5. 实在不在同一行也不在正下方（标签一坨、值一坨），按顺序一一配
 */
object LayoutRuleExtractor {

    private enum class Tag { PASSWORD, ACCOUNT, WIFI, KEY }

    private data class Cell(val text: String, val line: OcrLine, val tag: Tag?)

    private data class Kv(val label: String, val value: String, val tag: Tag)

    private val labelOf: Map<Tag, Regex> = mapOf(
        Tag.PASSWORD to Regex("(?i)^(?:.*(?:密码|密碼|口令|通行码|通行碼)|password|passwd|pwd|pin|配对码|配對碼|开锁码|開鎖碼)$"),
        Tag.ACCOUNT to Regex("(?i)^(?:账号|帐号|賬號|账号名|账户|帐户|賬戶|帳戶|用户名|用戶名|使用者名称|使用者名稱|使用者|登录名|登入名稱|username|user|email|邮箱|郵箱|手机号|手機號)$"),
        Tag.WIFI to Regex("(?i)^(?:网络名称|網路名稱|无线名称|無線名稱|ssid|wifi|wi-?fi|无线网络|無線網路|wifi 名称|wifi 名稱)$"),
        Tag.KEY to Regex("(?i)^(?:密钥|密鑰|金钥|金鑰|api\\s*key|apikey|api密钥|api金鑰|token|權杖|access\\s*token|accesskey)$"),
    )

    private val uiWords = setOf(
        "登录", "登陆", "确定", "取消", "保存", "显示", "隐藏", "显示密码", "复制", "返回", "下一步",
        "提交", "获取验证码", "忘记密码", "已连接", "连接", "搜索", "删除", "添加", "完成", "跳过",
        "同意", "重试", "编辑", "设置", "帮助中心", "更多", "关闭", "打开", "发送", "刷新", "已保存",
        "登入", "確定", "取消", "儲存", "顯示", "隱藏", "顯示密碼", "複製", "返回", "下一步", "提交",
        "取得驗證碼", "忘記密碼", "已連線", "連線", "搜尋", "刪除", "新增", "完成", "跳過", "編輯",
        "設定", "關閉", "開啟", "傳送", "重新整理", "已儲存", "記住我",
    )

    private val inlineRe = Regex(
        "(账号名|账号|帐号|賬號|账户|帐户|賬戶|帳戶|用户名|用戶名|使用者名称|使用者名稱|使用者|登录名|登入名稱|密码|密碼|口令|通行码|通行碼|password|passwd|pwd|PIN|配对码|配對碼|token|權杖|密钥|密鑰|金钥|金鑰|API\\s*Key|apikey|SSID|WiFi|无线网络|無線網路|网络名称|網路名稱|邮箱|郵箱|email)\\s*[:：=]\\s*",
        RegexOption.IGNORE_CASE,
    )

    private val skLike = Regex("(sk-[A-Za-z0-9_\\-]{12,}|ghp_[A-Za-z0-9]{20,}|Bearer\\s+[A-Za-z0-9\\-._~+/]{20,})")
    private val ghpLike = Regex("ghp_[A-Za-z0-9 ]{15,}")
    private val skSpace = Regex("sk-[A-Za-z0-9_\\- ]{12,}")
    private val phone = Regex("\\b1[3-9]\\d{9}\\b")
    private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val cjk = Regex("[\u4e00-\u9fff]")
    private val codeLike = Regex("^\\d{4,8}$")

    // ------------------------------------------------------------ 标签与值

    private fun tagOf(raw: String): Tag? {
        var s = raw.trim()
        s = s.replace(Regex("^\\d+\\s*[.、)）]\\s*"), "")
        s = s.replace(Regex("^[「『\\[(（<\"'“”]+|[」』\\])）>\"'“”：:、。，,]+$"), "")
        s = s.trim()
        if (s.isEmpty() || s.length > 14) return null
        if (s.lowercase() in uiWords) return null
        return labelOf.entries.firstOrNull { it.value.matches(s) }?.key
    }

    private fun looksLikeValue(raw: String, tag: Tag): Boolean {
        val v = raw.trim()
        if (v.length !in 2..64) return false
        if (tagOf(v) != null) return false
        if (v.lowercase() in uiWords) return false
        if (v.last() in "。！？") return false
        if (v.contains("，") || v.contains("。") || v.contains("的")) return false
        if (tag == Tag.KEY && v.count { it.code in 33..126 } < 8) return false
        if (tag == Tag.PASSWORD && v.count { it == ' ' } > 2) return false
        return true
    }

    private fun sanitize(raw: String, tag: Tag): String {
        var v = raw.trim()
        if (tag == Tag.KEY) {
            v = v.replace(" ", "")
        } else if (tag == Tag.PASSWORD) {
            val cut = cjk.find(v)
            if (cut != null && cut.range.first >= 6) v = v.substring(0, cut.range.first).trim()
        }
        return v
    }

    // ------------------------------------------------------------ 行 / 列

    private fun rows(lines: List<OcrLine>): List<List<OcrLine>> {
        if (lines.isEmpty()) return emptyList()
        val sorted = lines.sortedBy { it.cy }
        val medH = sorted.map { it.h }.sorted()[sorted.size / 2].coerceAtLeast(8)
        val tol = medH * 0.65f
        val out = mutableListOf<MutableList<OcrLine>>()
        var cur = mutableListOf(sorted.first())
        var curY = sorted.first().cy
        for (l in sorted.drop(1)) {
            if (kotlin.math.abs(l.cy - curY) <= tol) {
                cur += l
                curY = (curY * (cur.size - 1) + l.cy) / cur.size
            } else {
                out += cur
                cur = mutableListOf(l)
                curY = l.cy
            }
        }
        out += cur
        return out.map { it.sortedBy { l -> l.left } }
    }

    private fun cellsOf(row: List<OcrLine>): List<Cell> = row.map { Cell(it.text.trim(), it, tagOf(it.text)) }

    /** 收集所有「标签→值」对，按四种版式依次尝试。 */
    private fun collectPairs(lines: List<OcrLine>): List<Kv> {
        val out = mutableListOf<Kv>()
        val rs = rows(lines)

        fun add(label: String, value: String, tag: Tag) {
            if (looksLikeValue(value, tag)) out += Kv(label.trim(), sanitize(value, tag), tag)
        }

        // 0a. 「标签  值」用空格隔开（表格里很常见，没有冒号）
        for (l in lines) {
            val m = Regex(
                "^(账号名|账号|帐号|账户|用户名|登录名|密码|口令|password|passwd|pwd|PIN|配对码|token|密钥|API\\s*Key|apikey|SSID|WiFi|无线网络|网络名称|无线名称|邮箱|email)\\s{2,}(\\S.*)$",
                RegexOption.IGNORE_CASE,
            ).find(l.text.trim()) ?: continue
            val tag = tagOf(m.groupValues[1]) ?: continue
            add(m.groupValues[1], m.groupValues[2], tag)
        }

        // 0b. 同一串里的「标签：值」，值截到下一个标签之前
        for (l in lines) {
            val hits = inlineRe.findAll(l.text).toList()
            hits.forEachIndexed { i, m ->
                val start = m.range.last + 1
                val end = if (i + 1 < hits.size) hits[i + 1].range.first else l.text.length
                if (end <= start) return@forEachIndexed
                val tag = tagOf(m.groupValues[1]) ?: return@forEachIndexed
                add(m.groupValues[1], l.text.substring(start, end), tag)
            }
        }

        // 1. 同一行：标签在左、值在右
        for (row in rs) {
            val cells = cellsOf(row)
            cells.forEachIndexed { i, c ->
                val tag = c.tag ?: return@forEachIndexed
                // 紧邻右边的非标签单元格
                for (j in i + 1 until cells.size) {
                    val v = cells[j]
                    if (v.tag != null) continue
                    if (looksLikeValue(v.text, tag)) { add(c.text, v.text, tag); break }
                    if (v.text.isNotBlank() && cells.drop(j + 1).none { it.tag == null }) break
                }
                // 同一行写成「标签 值」但被 OCR 拆成一格的情况：取标签后面的部分
                val after = c.text.replace(Regex("(?i)^.*?(?:密码|口令|账号|帐号|用户名|ssid|token|密钥|api\\s*key|password)\\s*[:：]?\\s*"), "")
                if (after.length in 2..64 && after != c.text) add(c.text, after, tag)
            }
        }

        // 2. 表头行：一整行全是标签（SSID | 密码），下面的行按列对齐取值
        rs.forEachIndexed { ri, row ->
            val cells = cellsOf(row)
            if (cells.size < 2 || cells.any { it.tag == null }) return@forEachIndexed
            for (t in ri + 1 until rs.size) {
                val data = cellsOf(rs[t])
                if (data.size != cells.size) continue
                cells.forEachIndexed { ci, head ->
                    val v = data[ci]
                    if (v.tag != null) return@forEachIndexed
                    add(head.text, v.text, head.tag!!)
                }
            }
        }

        // 3. 单列版式：标签在上，值在下面同一列
        for (i in rs.indices) {
            if (rs[i].size != 1) continue
            val c = cellsOf(rs[i]).first()
            val tag = c.tag ?: continue
            for (j in i + 1 until minOf(i + 4, rs.size)) {
                val cells = cellsOf(rs[j]).filter { it.tag == null }
                val near = cells.minByOrNull { kotlin.math.abs(it.line.cx - c.line.cx) } ?: continue
                if (kotlin.math.abs(near.line.cx - c.line.cx) > 260f) continue
                add(c.text, near.text, tag)
                break
            }
        }

        // 4. 标签一坨、值一坨（阅读顺序会把两列分开吐）：按位置一一对齐
        fun labelish(t: String): Boolean {
            val x = t.trim()
            if (x.length !in 1..14) return false
            if (x.any { it in "，。！？" }) return false
            if (x.any { it.isDigit() } && tagOf(x) == null) return false
            return true
        }
        var i = 0
        while (i < rs.size) {
            if (rs[i].size != 1 || !labelish(rs[i][0].text)) { i++; continue }
            val labels = mutableListOf<Cell>()
            var k = i
            while (k < rs.size && rs[k].size == 1 && labelish(rs[k][0].text)) {
                labels += cellsOf(rs[k]).first(); k++
            }
            if (labels.size >= 2) {
                val values = mutableListOf<Cell>()
                var m = k
                while (m < rs.size && rs[m].size == 1) { values += cellsOf(rs[m]).first(); m++ }
                if (values.size == labels.size) {
                    labels.forEachIndexed { idx, lab ->
                        val tag = lab.tag ?: return@forEachIndexed
                        add(lab.text, values[idx].text, tag)
                    }
                    i = m; continue
                }
            }
            i++
        }

        // 5. 卡片列表：名字一行、密码一行，两行都没有标签
        for (idx in 0 until rs.size - 1) {
            if (rs[idx].size != 1 || rs[idx + 1].size != 1) continue
            val a = cellsOf(rs[idx]).first()
            val b = cellsOf(rs[idx + 1]).first()
            if (a.tag != null || b.tag != null) continue
            if (kotlin.math.abs(a.line.cx - b.line.cx) > 120) continue
            val gap = b.line.top - a.line.bottom
            if (gap < 0 || gap > a.line.h * 2.6f) continue
            val name = a.text.trim()
            val sec = b.text.trim()
            if (name.length !in 2..12 || name.any { it.isDigit() } || !cjk.containsMatchIn(name)) continue
            if (sec.length !in 6..64 || sec.contains(' ') || cjk.containsMatchIn(sec)) continue
            if (!sec.any { it.isDigit() } || !sec.any { it.isLetter() }) continue
            if (skLike.containsMatchIn(sec) || ghpLike.containsMatchIn(sec)) continue
            add(name, sec, Tag.PASSWORD)
        }

        return out.distinctBy { it.tag.name + "|" + it.value }
    }

    // ------------------------------------------------------------ 出候选

    fun extract(lines: List<OcrLine>): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val pairs = collectPairs(lines)
        val joined = lines.joinToString("\n") { it.text }

        fun first(tag: Tag): Kv? = pairs.firstOrNull { it.tag == tag }
        fun all(tag: Tag): List<Kv> = pairs.filter { it.tag == tag }

        // 1. 密钥：sk- / ghp_ / Bearer。OCR 会把长串按视觉折断，这里允许中间有空格。
        val keyTexts = mutableListOf<String>()
        lines.forEach { l -> keyTexts += l.text }
        for (text in keyTexts) {
            val m = skLike.find(text.replace(" ", "")) ?: skLike.find(text)
            var token = m?.value?.removePrefix("Bearer")?.trim()?.replace(" ", "") ?: continue
            if (token.length < 20) {
                val probe = ghpLike.find(text.replace(" ", "")) ?: skSpace.find(text)
                if (probe != null) token = probe.value.replace(" ", "")
            }
            val label = all(Tag.KEY).firstOrNull()?.label
            out += Candidate(
                kind = Kind.KEY,
                name = label?.ifBlank { "API 密钥" } ?: "API 密钥",
                secret = token,
                fields = emptyMap(),
                confidence = 0.95f,
                reason = "开头的 ${token.take(3)} 和长度像 API key。",
            )
        }

        // 2. WiFi：名字 + 密码
        val ssid = first(Tag.WIFI)?.value
        val pwdPair = first(Tag.PASSWORD)
        val wifiPwd = pwdPair?.value
        if (ssid != null && wifiPwd != null) {
            out += Candidate(
                kind = Kind.WIFI,
                name = ssid,
                secret = wifiPwd,
                fields = mapOf("WiFi 名字" to ssid),
                confidence = 0.9f,
                reason = "找到 WiFi 名字，配到了密码。",
            )
        }

        // 3. 账号 + 密码（可能多条）
        val users = all(Tag.ACCOUNT)
        val pwds = all(Tag.PASSWORD)
        val user = users.firstOrNull()?.value
            ?: lines.firstOrNull { email.containsMatchIn(it.text) || phone.containsMatchIn(it.text) }?.text
        if (wifiPwd != null && user != null && out.none { it.kind == Kind.WIFI }) {
            val site = siteGuess(lines, pairs)
            out += Candidate(
                kind = Kind.ACCOUNT,
                name = site,
                secret = wifiPwd,
                fields = mapOf("账号" to user),
                confidence = 0.85f,
                reason = "「$site」下面同时有账号和密码。",
            )
        } else if (wifiPwd != null && user != null && out.any { it.kind == Kind.WIFI }) {
            // WiFi 页的密码不算账号密码；但如果页面同时有明确的账号标签，就再来一条
            if (users.isNotEmpty()) {
                val site = siteGuess(lines, pairs)
                out += Candidate(
                    kind = Kind.ACCOUNT,
                    name = site,
                    secret = wifiPwd,
                    fields = mapOf("账号" to user),
                    confidence = 0.8f,
                    reason = "「$site」下面同时有账号和密码。",
                )
            }
        }

        // 3b. 只认到密码、没配到账号
        val wifiMade = out.any { it.kind == Kind.WIFI }
        if (!wifiMade && out.none { it.kind == Kind.ACCOUNT } && wifiPwd != null) {
            val hint = all(Tag.KEY).firstOrNull()?.value
            out += Candidate(
                kind = Kind.ACCOUNT,
                name = hint?.takeIf { it.isNotBlank() } ?: siteGuess(lines, pairs),
                secret = wifiPwd,
                fields = emptyMap(),
                confidence = 0.6f,
                reason = "只认到一条密码，名字可以自己改。",
            )
        }

        // 4. 多密码 / 多账号（卡片列表、三行账号）
        if (pwds.size >= 2 || users.size >= 2) {
            val n = maxOf(pwds.size, users.size)
            for (i in 0 until n) {
                val p = pwds.getOrNull(i) ?: continue
                val name = users.getOrNull(i)?.label?.let { siteGuess(lines, pairs) } ?: siteGuess(lines, pairs)
                if (out.any { it.secret == p.value }) continue
                if (out.any { it.kind == Kind.ACCOUNT && it.secret == p.value }) continue
                out += Candidate(
                    kind = Kind.ACCOUNT,
                    name = name,
                    secret = p.value,
                    fields = users.getOrNull(i)?.value?.let { mapOf("账号" to it) } ?: emptyMap(),
                    confidence = 0.8f,
                    reason = "同一页里认出多条账号密码。",
                )
            }
        }

        // 5. 配对码：单独一行的 4~8 位数字，且页面上有「配对码 / PIN」标签
        if (pairs.any { it.tag == Tag.PASSWORD && codeLike.matches(it.value) }) {
            val code = pairs.first { it.tag == Tag.PASSWORD && codeLike.matches(it.value) }.value
            if (out.none { it.secret == code }) {
                out += Candidate(
                    kind = Kind.BLUETOOTH,
                    name = "蓝牙设备",
                    secret = code,
                    fields = emptyMap(),
                    confidence = 0.75f,
                    reason = "写着「配对码」或 PIN，后面跟了一串数字。",
                )
            }
        } else if (joined.contains("配对码") || joined.contains("PIN")) {
            val code = lines.map { it.text.trim() }.firstOrNull { codeLike.matches(it) }
            if (code != null && out.none { it.secret == code }) {
                out += Candidate(
                    kind = Kind.BLUETOOTH,
                    name = "蓝牙设备",
                    secret = code,
                    fields = emptyMap(),
                    confidence = 0.7f,
                    reason = "页面上有「配对码」，另外独立出现过一串数字。",
                )
            }
        }

        return out.distinctBy { it.kind.name + it.secret }
    }

    /** 从页面标题猜名字：第一个不像标签、不像值、不含数字的短行。 */
    private fun siteGuess(lines: List<OcrLine>, pairs: List<Kv>): String {
        val used = pairs.map { it.value.trim() }.toSet()
        for (l in lines) {
            var s = l.text.trim().trimStart('|', '｜', '-', '·').trim()
            val colon = s.indexOfFirst { it == ':' || it == '：' }
            if (colon in 1 until s.length - 1) s = s.substring(colon + 1).trim()
            if (s.length !in 2..12) continue
            if (tagOf(s) != null) continue
            if (s in used) continue
            if (s.lowercase() in uiWords) continue
            if (s.any { it.isDigit() }) continue
            if (s.contains("，") || s.contains("。")) continue
            return s
        }
        return "账号"
    }
}