package com.cangyao.vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.R
import com.cangyao.vault.data.Kind
import com.cangyao.vault.data.VaultItem
import com.cangyao.vault.recognize.Candidate
import com.cangyao.vault.ui.theme.*
import kotlinx.coroutines.delay

// ---------------- 新增 / 编辑 ----------------

data class FieldSpec(val key: String, val label: String, val secret: Boolean = false, val hint: String = "")

fun fieldsFor(k: Kind): List<FieldSpec> = when (k) {
    Kind.WIFI -> listOf(
        FieldSpec("name", "WiFi 名字", hint = "路由器上写的那串，大小写要一样"),
        FieldSpec("secret", "密码", secret = true),
        FieldSpec("用在哪", "用在哪", hint = "可选，比如「家里客厅」"),
    )
    Kind.KEY -> listOf(
        FieldSpec("name", "名字", hint = "搜索就按这个名字找，随便起"),
        FieldSpec("secret", "密钥", secret = true),
        FieldSpec("用在哪", "用在哪", hint = "可选"),
    )
    Kind.ACCOUNT -> listOf(
        FieldSpec("name", "站名 / App", hint = "搜索就按这个名字找"),
        FieldSpec("账号", "账号"),
        FieldSpec("secret", "密码", secret = true),
    )
    Kind.BLUETOOTH -> listOf(
        FieldSpec("name", "设备名"),
        FieldSpec("secret", "配对码", secret = true),
        FieldSpec("硬件地址", "硬件地址", hint = "可选"),
    )
    Kind.OTHER -> listOf(
        FieldSpec("name", "名字"),
        FieldSpec("secret", "码", secret = true),
        FieldSpec("用在哪", "用在哪", hint = "可选"),
    )
}

@Composable
fun EditorScreen(
    vm: MainViewModel,
    editingId: String?,
    initialKind: Kind,
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var kind by remember { mutableStateOf(initialKind) }
    var existing by remember(editingId) { mutableStateOf<VaultItem?>(null) }
    var name by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var extra by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var note by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(editingId) {
        if (editingId != null) {
            // 加载 / 解密失败都转成 UI 提示，不让异常冒泡闪退。
            val it = runCatching { vm.load(editingId) }.getOrNull()
            existing = it
            if (it == null) {
                loadError = "这条记录不存在，可能已被删除"
            } else {
                kind = Kind.of(it.kind)
                name = it.name
                extra = runCatching { vm.fields(it) }.getOrDefault(emptyMap())
                note = it.note
                val plain = runCatching { vm.reveal(it) }.getOrDefault("")
                if (plain.isEmpty()) {
                    loadError = "这条记录解密失败，可能数据损坏"
                }
                secret = plain
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(if (editingId == null) "新增记录" else "编辑记录", onBack = onCancel)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (editingId == null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in Kind.entries) {
                        Column(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (kind == k) kindBg(k) else GlassBg)
                                .clickable { kind = k }
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(painterResource(kindIcon(k)), null, tint = kindColor(k), modifier = Modifier.size(20.dp))
                            Spacer(Modifier.height(6.dp))
                            Text(k.label, fontSize = 12.sp, color = if (kind == k) kindColor(k) else Muted)
                        }
                    }
                }
            }

            GlassCard {
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text(fieldsFor(kind).first().label) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                    )
                    OutlinedTextField(
                        value = secret, onValueChange = { secret = it },
                        label = { Text("密码 / 密钥") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showSecret = !showSecret }) {
                                Text(if (showSecret) "藏起来" else "显示")
                            }
                        },
                    )
                    for (f in fieldsFor(kind).drop(1).filter { it.key != "secret" }) {
                        OutlinedTextField(
                            value = extra[f.key] ?: "", onValueChange = { extra = extra + (f.key to it) },
                            label = { Text(f.label + if (f.hint.isNotBlank()) " · ${f.hint}" else "") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                    OutlinedTextField(
                        value = note, onValueChange = { note = it },
                        label = { Text("备注 · 可选") },
                        modifier = Modifier.fillMaxWidth(), minLines = 2,
                        shape = RoundedCornerShape(14.dp),
                    )
                    Text("密钥默认脱敏：详情页里要点一下「显示明文」。", color = Muted, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        loadError?.let { err ->
            Text(err, color = Danger, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(
                onClick = {
                    val n = name.ifBlank { extra["name"] ?: "未命名" }
                    vm.save(editingId, kind, n, secret, extra - "name" - "secret", note) { id -> onDone(id) }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                enabled = secret.isNotBlank() && name.isNotBlank(),
            ) { Text("保存") }
        }
    }
}

// ---------------- 识别中 ----------------

@Composable
fun RecognizingScreen(vm: MainViewModel, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        TopBar("正在识别", onBack = onCancel)
        Spacer(Modifier.height(40.dp))
        CircularProgressIndicator(color = Primary)
        Spacer(Modifier.height(20.dp))
        Text("正在认字、找能用的信息", fontWeight = FontWeight.SemiBold)
        Text("认完先给你看，确认了才存。", color = Muted, fontSize = 12.sp)
    }
}

// ---------------- 识别失败 ----------------

@Composable
fun FailedScreen(
    vm: MainViewModel,
    onRetry: () -> Unit,
    onManual: () -> Unit,
    fromVoice: Boolean = false,
    onPickLines: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        TopBar("识别结果")
        GlassCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (fromVoice) "没听清，再说一遍" else "这张图没认出能用的东西",
                    fontSize = 20.sp, fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (fromVoice) "这次没从你说的话里找到能存的东西，可以直接手动填"
                    else "字都认出来了，只是没凑成能存的一条。可能是截图太小，或者只截了半张。",
                    color = Muted, fontSize = 14.sp,
                )
            }
        }
        // 语音来源不再展示原文（含密码）；截图来源只展示 OCR 提取出的标准行，不展示 spoken 原文
        if (!fromVoice && vm.rawLines.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            GlassCard {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text("认出了 ${vm.rawLines.size} 行字", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    vm.rawLines.take(20).forEach { Text(it, color = Muted, fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (!fromVoice && vm.rawLines.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onPickLines, modifier = Modifier.fillMaxWidth()) {
                Text("从上面这些字里自己挑")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onManual, modifier = Modifier.weight(1f)) { Text("手动填") }
            Button(onClick = onRetry, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Primary)) {
                Text(if (fromVoice) "再说一遍" else "换一张图")
            }
        }
    }
}

// ---------------- 确认 ----------------

@Composable
fun ReviewScreen(vm: MainViewModel, onDone: () -> Unit) {
    val picked = vm.picked
    Column(Modifier.fillMaxSize()) {
        TopBar("认出 ${vm.candidates.size} 条", action = {
            TextButton(onClick = { vm.pickAll(picked.size != vm.candidates.size) }) {
                Text(if (picked.size == vm.candidates.size) "全不选" else "全选")
            }
        })
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("已选 ${picked.size} 条 · 勾上的才存", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(vm.candidates.size) { i ->
                val c = vm.candidates[i]
                val on = picked.contains(i)
                GlassCard {
                    Column(Modifier.padding(vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${c.kind.label} · 规则识别", Modifier.weight(1f), color = kindColor(c.kind), fontSize = 12.sp)
                            Checkbox(checked = on, onCheckedChange = { vm.togglePick(i) })
                        }
                        KeyValueRow("名字", c.name)
                        KeyValueRow("密钥", com.cangyao.vault.data.Crypto.mask(c.secret), mono = true)
                        val alts = confusableVariants(c.secret)
                        if (alts.size > 1) {
                            Text("拿不准，挑一个：", color = Muted, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                alts.forEach { v ->
                                    FilterChip(
                                        selected = c.secret == v,
                                        onClick = { vm.setSecret(i, v) },
                                        label = { Text(v, fontSize = 12.sp) },
                                    )
                                }
                            }
                        }
                        c.fields.forEach { (k, v) -> KeyValueRow(k, v) }
                        Text(c.reason, color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onDone, modifier = Modifier.weight(1f)) { Text("全不要") }
            Button(
                onClick = { vm.savePicked(onDone) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                enabled = picked.isNotEmpty(),
            ) { Text("存这 ${picked.size} 条") }
        }
    }
}

// ---------------- 回收站 ----------------

@Composable
fun TrashScreen(vm: MainViewModel, onBack: () -> Unit) {
    val trash by vm.trash.collectAsState()
    var confirm by remember { mutableStateOf<VaultItem?>(null) }

    Column(Modifier.fillMaxSize()) {
        TopBar("回收站", onBack = onBack)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("只留 30 天，最多 60 条；原图跟着一起留着，恢复时图也回来。", color = Muted, fontSize = 12.sp)
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(trash, key = { it.id }) { it ->
                GlassCard {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(it.name, fontWeight = FontWeight.SemiBold)
                            Text(Kind.of(it.kind).label, color = Muted, fontSize = 12.sp)
                        }
                        TextButton(onClick = { vm.restore(it.id) }) { Text("恢复") }
                        IconButton(onClick = { confirm = it }) { Icon(painterResource(R.drawable.ic_trash), null, tint = Danger) }
                    }
                }
            }
            if (trash.isEmpty()) item { Text("回收站是空的。", color = Muted) }
        }
        if (trash.isNotEmpty()) {
            TextButton(onClick = { vm.emptyTrash() }, modifier = Modifier.fillMaxWidth()) {
                Text("清空回收站 · ${trash.size} 条", color = Danger)
            }
        }
    }

    confirm?.let { item ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("彻底删除「${item.name}」？") },
            text = { Text("删掉就真没了，谁都救不回来。") },
            confirmButton = {
                TextButton(onClick = { vm.hardDelete(item); confirm = null }) { Text("彻底删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("再想想") } },
        )
    }
}
