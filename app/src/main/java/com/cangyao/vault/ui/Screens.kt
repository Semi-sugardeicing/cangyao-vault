package com.cangyao.vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.R
import com.cangyao.vault.data.Kind
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.cangyao.vault.data.VaultItem
import com.cangyao.vault.ui.theme.*

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "返回") }
            Spacer(Modifier.width(4.dp))
        }
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun AllScreen(vm: MainViewModel, onOpen: (String) -> Unit, onlyKey: Boolean = false, onEdit: (() -> Unit)? = null) {
    val items by vm.items.collectAsState()
    val list = if (onlyKey) items.filter { Kind.of(it.kind) == Kind.KEY } else items

    Column(Modifier.fillMaxSize()) {
        TopBar(if (onlyKey) "密钥 · ${list.size} 把" else "全部记录 · ${items.size} 条") {
            if (onEdit != null) {
                TextButton(onClick = onEdit) { Text("+ 新增", color = Primary) }
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(list, key = { it.id }) { it -> ItemRow(it) { onOpen(it.id) } }
            if (list.isEmpty()) {
                item { Text("还没有记录。点右上角「+ 新增」，或底栏「截图识别」开始。", color = Muted, modifier = Modifier.padding(24.dp)) }
            }
        }
    }
}

@Composable
fun SearchScreen(vm: MainViewModel, onOpen: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    val all by vm.items.collectAsState()
    val hits = remember(q, all) {
        if (q.isBlank()) emptyList()
        else all.filter {
            // 只搜名字/其它字段/备注/标签 —— 密码密文(secretCipher)不参与搜索
            it.name.contains(q, true) || it.fieldsJson.contains(q, true) ||
                it.note.contains(q, true) || it.tags.contains(q, true)
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("搜索")
        OutlinedTextField(
            value = q,
            onValueChange = { q = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            placeholder = { Text("名字、账号、WiFi、备注都能搜") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
        LazyColumn(
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (q.isNotBlank()) {
                item { Text("找到 ${hits.size} 条", color = Muted, fontSize = 12.sp) }
            }
            items(hits, key = { it.id }) { it -> ItemRow(it) { onOpen(it.id) } }
            if (q.isNotBlank() && hits.isEmpty()) {
                item { Text("换成名字、账号、WiFi 名或者备注里的词试试。密钥的明文不参与搜索。", color = Muted) }
            }
        }
    }
}

@Composable
fun DetailScreen(vm: MainViewModel, id: String, onBack: () -> Unit, onEdit: (VaultItem?) -> Unit) {
    var item by remember(id) { mutableStateOf<VaultItem?>(null) }
    var loadFailed by remember(id) { mutableStateOf(false) }
    var secret by remember(id) { mutableStateOf<String?>(null) }
    var showPlain by remember(id) { mutableStateOf(false) }
    var fields by remember(id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var toast by remember { mutableStateOf<String?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(id) {
        // load 返回 null 或抛异常都走「记录不存在」出口，不再永久转圈。
        val it = runCatching { vm.load(id) }.getOrNull()
        if (it == null) {
            loadFailed = true
        } else {
            item = it
            fields = runCatching { vm.fields(it) }.getOrDefault(emptyMap())
        }
    }

    // 显示 10 秒后自动盖回：连内存里的明文一起清掉，彻底回到全遮蔽
    LaunchedEffect(showPlain) {
        if (showPlain) {
            delay(10_000)
            showPlain = false
            secret = null
        }
    }

    val cur = item
    if (loadFailed || cur == null) {
        // 有出口的错误页，不再无期限转圈。
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("这条记录不存在，可能已被删除", color = Muted, fontSize = 16.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onBack) { Text("返回") }
            }
        }
        return
    }
    val k = Kind.of(cur.kind)

    Column(Modifier.fillMaxSize()) {
        TopBar(cur.name, onBack = onBack, action = {
            TextButton(onClick = { onEdit(cur) }) { Text("编辑") }
        })
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text("${k.label} · ${cur.source}", color = kindColor(k), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(cur.name, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            item {
                GlassCard {
                    Column(Modifier.padding(vertical = 14.dp)) {
                        Text("密钥 · 默认脱敏", color = Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        val plain = secret
                        val shown = showPlain && plain != null
                        Text(
                            when {
                                shown -> plain!!
                                plain == null -> "••••••••"
                                else -> com.cangyao.vault.data.Crypto.mask(plain)
                            },
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        // 复制只读解密一次，不写回 secret，避免明文在内存里多留一份
                                        val p = plain ?: runCatching { vm.reveal(cur) }.getOrNull()
                                        if (p.isNullOrEmpty()) {
                                            toast = "这条记录解密失败，可能数据损坏"
                                            return@launch
                                        }
                                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        val clip = android.content.ClipData.newPlainText("藏钥", p)
                                        // 系统在 Android 13+ 会按这个标记隐藏剪贴板预览（不然明文直接飘在屏幕顶上）
                                        clip.description.extras = android.os.PersistableBundle().apply {
                                            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                                        }
                                        cm.setPrimaryClip(clip)
                                        // 30 秒后自己清掉；期间要是用户复制了别的，就不动它
                                        vm.clearClipboardLater(clip)
                                        toast = "已复制"
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                            ) { Text("复制密钥") }
                            OutlinedButton(
                                onClick = {
                                    if (showPlain) {
                                        // 手动盖回也清掉内存里的明文
                                        showPlain = false
                                        secret = null
                                    } else {
                                        scope.launch {
                                            if (secret == null) {
                                                val p = runCatching { vm.reveal(cur) }.getOrNull()
                                                if (p.isNullOrEmpty()) {
                                                    toast = "这条记录解密失败，可能数据损坏"
                                                    return@launch
                                                }
                                                secret = p
                                            }
                                            showPlain = true
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (showPlain) "盖回去" else "显示明文") }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("显示后 10 秒自动盖回去，不用手动关", color = Muted, fontSize = 12.sp)
                    }
                }
            }
            item {
                GlassCard {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        fields.forEach { (kk, vv) -> KeyValueRow(kk, vv) }
                        KeyValueRow("怎么来的", if (cur.source == "OCR") "发图识别" else "手动新增")
                        cur.note.takeIf { it.isNotBlank() }?.let { KeyValueRow("备注", it) }
                    }
                }
            }
            item {
                var askDelete by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                if (askDelete) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { askDelete = false },
                        title = { Text("把这条移到回收站？") },
                        text = { Text("30 天内都能找回（最多留 60 条），回收站里也可以直接彻底删掉。") },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                askDelete = false
                                vm.delete(cur.id); toast = "已移到回收站，30 天内、最多留 60 条"; onBack()
                            }) { Text("移进去", color = Danger) }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { askDelete = false }) { Text("先不删") }
                        },
                    )
                }
                TextButton(onClick = { askDelete = true }) {
                    Icon(painterResource(R.drawable.ic_trash), null, tint = Danger)
                    Spacer(Modifier.width(8.dp))
                    Text("删除这条记录", color = Danger)
                }
                Text("删了先进回收站，30 天内连原图一起能找回。", color = Muted, fontSize = 12.sp)
            }
        }
        toast?.let {
            LaunchedEffect(it) { delay(2500); toast = null }
            Text(it, modifier = Modifier.fillMaxWidth().padding(16.dp), color = Ok)
        }
    }
}
