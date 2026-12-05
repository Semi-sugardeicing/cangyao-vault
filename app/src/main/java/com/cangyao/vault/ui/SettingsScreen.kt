package com.cangyao.vault.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.cangyao.vault.R
import com.cangyao.vault.data.Crypto
import com.cangyao.vault.data.Kind
import com.cangyao.vault.data.LockStore
import com.cangyao.vault.data.VaultDatabase
import com.cangyao.vault.data.VaultItem
import com.cangyao.vault.data.VaultRepository
import com.cangyao.vault.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    onChangePin: () -> Unit,
    onBind2fa: () -> Unit,
    onRecovery: () -> Unit,
    onTrash: () -> Unit,
    onBackup: () -> Unit,
    onClear: () -> Unit,
    onUpdate: () -> Unit,
    onDevReset: () -> Unit,
) {
    val trash by vm.trash.collectAsState()
    val count by vm.count.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var resetError by remember { mutableStateOf<String?>(null) }

    // 开发者模式：版本号 1.5 秒内连点 7 次展开（前 6 次不给任何提示）
    var devClicks by remember { mutableIntStateOf(0) }
    var lastClickAt by remember { mutableLongStateOf(0L) }
    var devOpen by remember { mutableStateOf(false) }
    var showDevResetDialog by remember { mutableStateOf(false) }
    var devResetConfirm by remember { mutableStateOf("") }
    // 版本号每次组合只问一次 PackageManager，别在重组里反复走 IPC
    val appVersion = remember { com.cangyao.vault.data.UpdateChecker.currentVersion(ctx) }
    fun onVersionTap() {
        val now = System.currentTimeMillis()
        devClicks = if (now - lastClickAt <= 1500L) devClicks + 1 else 1
        lastClickAt = now
        if (devClicks >= 7 && !devOpen) { devOpen = true; devClicks = 0 }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        TopBar("设置")
        Group("识别") {
            SettingRow("认字和判断", "认字用系统自带的，判断用内置小模型；这条链路不联网", pill = "内置")
            SettingRow("只用规则、不跑模型", "老手机卡就打开；判断会退一步", switch = true, checked = false)
            SettingRow("密钥默认脱敏", "要看明文要点一下，10 秒自己盖回去", switch = true, checked = true)
        }
        Group("识别要花多少内存和时间") {
            Text("给模型留多少内存", fontWeight = FontWeight.SemiBold)
            Text("4 GB 内存的机器建议留在「平衡」。", color = Muted, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((t, sub, on) in listOf(
                    Triple("省内存", "约 300 MB", false),
                    Triple("平衡", "约 480 MB", true),
                    Triple("快一点", "约 700 MB", false),
                )) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (on) AccentSoft else Color.Transparent)
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(t, fontSize = 14.sp)
                        Text(sub, color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        Group("安全") {
            SettingRow("改打开密码", "6 位数字，只锁界面；忘了用验证器或恢复码进", onClick = onChangePin)
            SettingRow("验证器", if (LockStore.is2faBound()) "已绑定，用动态码进门" else "还没绑，建议绑一个", onClick = onBind2fa)
            SettingRow("恢复码", "一次性，用一张少一张；抄在纸上收好", pill = "还剩 ${LockStore.remainingRecoveryCodes()} 张", onClick = onRecovery)
        }
        Group("数据") {
            SettingRow("回收站", "删掉的先放这儿 30 天，图和字都还在", pill = "${trash.size} 条", onClick = onTrash)
            SettingRow("备份与恢复", "导出、导入；文件由你自己保管", onClick = onBackup)
            SettingRow("云同步", "没有这个功能，也不打算加", pill = "不需要")
            SettingRow("清空全部记录", "$count 条都会删掉，清完不能恢复", onClick = onClear, danger = true)
        }
        Group("关于") {
            SettingRow(
                "检查更新",
                "只在你点它时联网问一次 GitHub，不下载、不上传记录",
                pill = "v$appVersion",
                onClick = onUpdate,
            )
            SettingRow("隐私", "没有账号、没有统计，记录只在 /data 里加密放着")
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "藏钥 $appVersion · 数据只在这台手机上",
            Modifier.fillMaxWidth().clickable(onClick = ::onVersionTap),
            color = Muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Text("没有账号，记录只存本机；语音识别用系统服务", Modifier.fillMaxWidth(), color = Muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        resetError?.let {
            Text(it, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), color = Danger, fontSize = 12.sp)
        }

        if (devOpen) {
            Spacer(Modifier.height(16.dp))
            Group("开发者模式（测试用）") {
                Text("一键变新用户：清空全部记录 + 密码锁，回到首次安装的样子。", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Button(
                    onClick = { devResetConfirm = ""; showDevResetDialog = true },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Danger),
                ) { Text("清空一切，像刚下载一样") }
                Text("点完会回到首次引导，可以重新试设密码、恢复码、语音输入。", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }

        if (showDevResetDialog) {
            AlertDialog(
                onDismissRequest = { showDevResetDialog = false },
                title = { Text("清空一切，像刚下载一样？") },
                text = {
                    Column {
                        Text("这会删掉全部记录、备份、原图和密码锁，且不可恢复。")
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = devResetConfirm,
                            onValueChange = { devResetConfirm = it },
                            label = { Text("输入「清空」两个字确认") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            // 闸门不变：只有输入「清空」才允许触发。
                            showDevResetDialog = false
                            devResetConfirm = ""
                            // 先等清库真正做完再跳转/重置状态，避免新记录被后台清理抹掉。
                            scope.launch {
                                val ok = try {
                                    withContext(Dispatchers.IO) {
                                        VaultRepository(ctx).deleteEverything()
                                        LockStore.resetForFreshInstall()
                                    }
                                    true
                                } catch (e: Exception) {
                                    resetError = "清空失败：${e.message}"
                                    false
                                }
                                if (ok) onDevReset()
                            }
                        },
                        enabled = devResetConfirm.trim() == "清空",
                        colors = ButtonDefaults.buttonColors(containerColor = Danger),
                    ) { Text("确认清空") }
                },
                dismissButton = {
                    TextButton(onClick = { showDevResetDialog = false }) { Text("取消") }
                },
            )
        }
    }
}

@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        if (title != null) Text(title, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        GlassCard { Column(Modifier.padding(vertical = 6.dp), content = content) }
    }
}

@Composable
fun SettingRow(
    title: String,
    sub: String,
    pill: String? = null,
    switch: Boolean = false,
    checked: Boolean = false,
    onClick: (() -> Unit)? = null,
    danger: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = if (danger) Danger else TextMain)
            Text(sub, color = Muted, fontSize = 12.sp)
        }
        when {
            pill != null -> Text(pill, color = Muted, fontSize = 12.sp)
            switch -> Switch(checked = checked, onCheckedChange = null)
            onClick != null -> Icon(painterResource(R.drawable.ic_chevron), null, tint = Muted)
        }
    }
}

// ---------------- 备份 ----------------

@Composable
fun BackupScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        TopBar("备份与恢复", onBack = onBack)
        Group {
            Text(
                "备份文件用这台手机的密钥加密：别人拿到打不开，换手机也用不了。它的作用只有一个——这台手机上的记录被误删、被清空时，还能翻回来。",
                fontSize = 12.sp, color = Muted, modifier = Modifier.padding(vertical = 10.dp),
            )
        }
        Group("导出") {
            Button(
                onClick = {
                    scope.launch {
                        msg = try {
                            withContext(Dispatchers.IO) { Backup.export(ctx) }
                            "已导出，存在 App 的「备份」目录里"
                        } catch (e: Exception) {
                            "导出失败：${e.message}"
                        }
                    }
                },
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
            ) { Text("导出备份文件") }
        }
        Group("导入") {
            Text("只在这台手机上恢复。导入不会删掉现在的记录；和现有记录撞上同一条时，备份里那份会作为新记录加进来，两条都留着。", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(vertical = 6.dp))
            val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) scope.launch {
                    msg = try {
                        val st = withContext(Dispatchers.IO) { Backup.restore(ctx, uri) }
                        buildString {
                            append("导入完成：新增 ${st.added} 条")
                            if (st.deleted > 0) append("，其中 ${st.deleted} 条放进了回收站")
                            if (st.skipped > 0) append("；${st.skipped} 条库里已经有，跳过了")
                        }
                    } catch (e: Backup.InvalidBackupException) {
                        "备份文件内容不对，已拒绝导入：${e.message}"
                    } catch (e: Exception) {
                        "这个备份不是在这台手机上导出的，或文件已损坏。"
                    }
                }
            }
            Button(
                onClick = { launcher.launch(arrayOf("*/*")) },
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) { Text("从文件恢复") }
        }
        msg?.let {
            Text(it, Modifier.fillMaxWidth().padding(20.dp), color = Ok, fontSize = 14.sp)
        }
    }
}

object Backup {
    private fun dir(ctx: Context): File = File(ctx.filesDir, "backups").apply { mkdirs() }

    fun export(ctx: Context): String {
        val dao = VaultDatabase.get(ctx).dao()
        val arr = JSONArray()
        // Room 的同步查询在这里用 runBlocking 包一层
        val items = kotlinx.coroutines.runBlocking { dao.allForBackup() }
        items.forEach { i ->
            arr.put(JSONObject().apply {
                put("id", i.id); put("kind", i.kind); put("name", i.name)
                put("secret", android.util.Base64.encodeToString(i.secretCipher, android.util.Base64.NO_WRAP))
                put("fields", i.fieldsJson); put("note", i.note); put("tags", i.tags)
                put("source", i.source); put("createdAt", i.createdAt)
                put("lastUsedAt", i.lastUsedAt); put("deletedAt", i.deletedAt ?: JSONObject.NULL)
                put("photoPath", i.photoPath ?: JSONObject.NULL)
            })
        }
        val body = arr.toString().toByteArray(Charsets.UTF_8)
        val enc = Crypto.encryptBackup(body)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val f = File(dir(ctx), "藏钥-$stamp.vaultbak")
        f.writeBytes(enc)
        return f.absolutePath
    }

    /** 备份内容不合法（结构/字段/数量/重复 id）——与「密钥不对/文件损坏」区分开。 */
    class InvalidBackupException(message: String) : IllegalArgumentException(message)

    private const val MAX_BACKUP_ITEMS = 100_000

    /**
     * 备份只验 GCM 不够：同一台手机能用 Keystore 重新签一份任意 JSON。
     * 所以解密后、写库前必须按导出格式逐条校验，任何异常都不允许 upsert。
     */
    private fun validateBackupArray(arr: JSONArray): List<VaultItem> {
        if (arr.length() !in 1..MAX_BACKUP_ITEMS) {
            throw InvalidBackupException("备份条数不合理")
        }
        val knownKinds = Kind.entries.map { it.name }.toSet()
        val seenIds = HashSet<String>(arr.length() * 2)
        val list = ArrayList<VaultItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = runCatching { arr.getJSONObject(i) }
                .getOrElse { throw InvalidBackupException("第 ${i + 1} 条不是对象") }
            if (o.length() > 64) throw InvalidBackupException("第 ${i + 1} 条字段过多")

            fun reqString(key: String): String {
                val v = o.opt(key)
                if (v !is String) throw InvalidBackupException("第 ${i + 1} 条 $key 缺失或类型不对")
                return v
            }
            fun reqLong(key: String): Long {
                val v = o.opt(key)
                if (v !is Long && v !is Int) {
                    // 和原行为一致：org.json 的 optLong 会把数字字符串转成 Long。
                    if (v is String) {
                        return v.toLongOrNull()
                            ?: throw InvalidBackupException("第 ${i + 1} 条 $key 不是数字")
                    }
                    throw InvalidBackupException("第 ${i + 1} 条 $key 缺失或类型不对")
                }
                return (v as Number).toLong()
            }

            val id = reqString("id")
            if (id.isEmpty() || id.length > 200) throw InvalidBackupException("第 ${i + 1} 条 id 不合法")
            if (!seenIds.add(id)) throw InvalidBackupException("备份里有重复 id")
            val kind = reqString("kind")
            if (kind !in knownKinds) throw InvalidBackupException("第 ${i + 1} 条 kind 不合法")
            val name = reqString("name")
            if (name.isEmpty()) throw InvalidBackupException("第 ${i + 1} 条 name 为空")
            val secretB64 = reqString("secret")
            val secretCipher = runCatching {
                android.util.Base64.decode(secretB64, android.util.Base64.NO_WRAP)
            }.getOrElse { throw InvalidBackupException("第 ${i + 1} 条 secret 编码不对") }
            if (secretCipher.isEmpty()) throw InvalidBackupException("第 ${i + 1} 条 secret 为空")

            // 可选字段：类型必须正确，否则拒绝（正常备份总是写出这些字段，值为字符串或 NULL）。
            fun optString(key: String, default: String): String {
                val v = o.opt(key)
                if (v == null || v === JSONObject.NULL) return default
                if (v !is String) throw InvalidBackupException("第 ${i + 1} 条 $key 类型不对")
                return v
            }
            fun optLongOrNull(key: String): Long? {
                val v = o.opt(key)
                if (v == null || v === JSONObject.NULL) return null
                if (v !is Long && v !is Int) {
                    if (v is String) return v.toLongOrNull()
                        ?: throw InvalidBackupException("第 ${i + 1} 条 $key 不是数字")
                    throw InvalidBackupException("第 ${i + 1} 条 $key 类型不对")
                }
                return (v as Number).toLong()
            }
            fun optNullableString(key: String): String? {
                val v = o.opt(key)
                if (v == null || v === JSONObject.NULL) return null
                if (v !is String) throw InvalidBackupException("第 ${i + 1} 条 $key 类型不对")
                return v
            }

            val fieldsJson = optString("fields", "{}")
            runCatching { JSONObject(fieldsJson) }
                .getOrElse { throw InvalidBackupException("第 ${i + 1} 条 fields 不是合法 JSON") }
            val createdAt = reqLong("createdAt")
            val lastUsedAt = reqLong("lastUsedAt")
            val deletedAt = optLongOrNull("deletedAt")
            val photoPath = optNullableString("photoPath")
            val source = optString("source", "MANUAL")
            if (source.length > 64) throw InvalidBackupException("第 ${i + 1} 条 source 过长")

            list += VaultItem(
                id = id,
                kind = kind,
                name = name,
                secretCipher = secretCipher,
                fieldsJson = fieldsJson,
                note = optString("note", ""),
                tags = optString("tags", ""),
                source = source,
                createdAt = createdAt,
                lastUsedAt = lastUsedAt,
                deletedAt = deletedAt,
                photoPath = photoPath,
            )
        }
        return list
    }

    /** 导入结果：新增几条、其中几条落在回收站、几条因为库里已经有同样的内容被跳过。 */
    data class ImportStats(val added: Int, val deleted: Int, val skipped: Int)

    fun restore(ctx: Context, uri: android.net.Uri): ImportStats {
        val bytes = ctx.contentResolver.openInputStream(uri)
            ?.use { it.readBytes() }
            ?: throw java.io.IOException("无法打开备份文件")
        val plain = Crypto.decryptBackup(bytes) // 解不开就抛，调用方提示「不是这台手机导出的」
        // 内容校验放在写库之前：任何字段/数量/重复 id 异常都直接拒绝，绝不 upsert。
        val list = runCatching {
            validateBackupArray(JSONArray(String(plain, Charsets.UTF_8)))
        }.getOrElse { e ->
            if (e is InvalidBackupException) throw e
            throw InvalidBackupException("备份 JSON 结构不对：${e.message}")
        }
        val dao = VaultDatabase.get(ctx).dao()
        // V3：同 id 直接 upsert 会静默覆盖现有记录。导入是「找回来」，不该吃掉现在的东西，
        // 所以撞上的那几条换一个新 id 当新记录加进去，两条都留着。
        val existing = kotlinx.coroutines.runBlocking { dao.allForBackup() }
        val ids = existing.map { it.id }.toHashSet()
        // 同一份备份再导一次不该翻倍：内容完全一样（不看 id 和时间）就算同一条，直接跳过。
        val seen = existing.map { fingerprint(it) }.toHashSet()
        val fresh = list.filter { seen.add(fingerprint(it)) }
        val merged = fresh.map { item ->
            if (item.id in ids) item.copy(id = java.util.UUID.randomUUID().toString()) else item
        }
        kotlinx.coroutines.runBlocking { dao.upsertAll(merged) }
        return ImportStats(
            added = merged.count { it.deletedAt == null },
            deleted = merged.count { it.deletedAt != null },
            skipped = list.size - fresh.size,
        )
    }

    private fun fingerprint(i: VaultItem): String =
        listOf(
            i.kind, i.name, i.fieldsJson, i.note, i.tags,
            android.util.Base64.encodeToString(i.secretCipher, android.util.Base64.NO_WRAP),
        ).joinToString("|")
}

// ---------------- 清空 ----------------

@Composable
fun ClearScreen(vm: MainViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    val count by vm.count.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        TopBar("清空全部记录", onBack = onBack)
        GlassCard {
            Column(Modifier.padding(vertical = 16.dp)) {
                Text("清空全部记录？", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("这 $count 条会一起删掉，原图和回收站里的也一起清。清完以后不能恢复。", color = Muted)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it },
                    label = { Text("输入「清空」两个字确认") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
            }
        }
        error?.let {
            Text(it, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Danger, fontSize = 12.sp)
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = {
                // 二次确认闸门不动；清库必须等真正完成再跳转。
                // 直接 await suspend 清库（vm.deleteAll() 是 fire-and-forget，
                // 等不到它结束），避免用户立刻新建的记录被后台清理抹掉。
                scope.launch {
                    val ok = try {
                        withContext(Dispatchers.IO) { VaultRepository(ctx).deleteEverything() }
                        true
                    } catch (e: Exception) {
                        error = "清空失败：${e.message}"
                        false
                    }
                    if (ok) onDone()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = typed == "清空",
            colors = ButtonDefaults.buttonColors(containerColor = Danger),
        ) { Text("清空 $count 条") }
    }
}
