package com.cangyao.vault.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.R
import com.cangyao.vault.data.LockStore
import com.cangyao.vault.data.VaultRepository
import com.cangyao.vault.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ============================================================================
// 小工具（本文件私有，不改别的文件）
// ============================================================================

// 说明条：浅底 + 前置盾牌图标，配色全部取自 theme
@Composable
private fun NoteBox(
    text: String,
    bg: Color,
    fg: Color,
    iconRes: Int = R.drawable.ic_shield,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painterResource(iconRes),
            null,
            tint = fg,
            modifier = Modifier
                .size(18.dp)
                .padding(top = 2.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(text, color = fg, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

// Toast：延时自动清掉
@Composable
private fun ToastLine(toast: String?, onClear: () -> Unit, color: Color = Ok) {
    if (toast != null) {
        LaunchedEffect(toast) {
            delay(2200)
            onClear()
        }
        Text(
            toast,
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
        )
    }
}

// ---------------- 兜底：清空本机数据重新开始（锁屏 / 忘记密码页共用） ----------------

// 从 Compose 的 Context 里向上找到宿主的 Activity，用来重启回首次引导。
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 锁死场景的唯一兜底出口：忘了 PIN、没绑验证器、没抄恢复码时，用户可主动清空数据重来，
 * 而不是被卡死只能卸载重装。点击后弹强二次确认（必须输入「清空」二字），确认后在 IO
 * 线程删库 + 清密码锁，最后重启 Activity 回到首次引导。
 */
@Composable
private fun WipeAndRestartButton() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }

    Button(
        onClick = { confirm = ""; showDialog = true },
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Danger),
    ) { Text("清空本机数据，重新开始", color = androidx.compose.ui.graphics.Color.White) }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("清空本机数据，重新开始？") },
            text = {
                Column {
                    Text("这会删掉全部记录和密码锁，不可恢复。", color = DangerInk)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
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
                        showDialog = false
                        confirm = ""
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                VaultRepository(ctx).deleteEverything()
                                LockStore.resetForFreshInstall()
                            }
                            // 与设置页开发者重置同款：重建 Activity → App 重新读锁状态 → 回首次引导。
                            ctx.findActivity()?.recreate()
                        }
                    },
                    enabled = confirm.trim() == "清空",
                    colors = ButtonDefaults.buttonColors(containerColor = Danger),
                ) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("取消") }
            },
        )
    }
}

// ---------------- 密码强度 / 校验（照 lock-set-password.html 的 JS） ----------------

// 弱密码判定统一委托给 LockStore，保证按钮 enabled 状态与 setPin/resetPin 的最终校验完全一致
private fun isWeakPin(v: String): Boolean = LockStore.isWeakPin(v)

private fun pinStrength(v: String): Int = when {
    isWeakPin(v) -> 1
    v.length == 6 -> 3
    v.isNotEmpty() -> 1
    else -> 0
}

private fun pinValid(p1: String, p2: String): Boolean =
    p1.length == 6 && !isWeakPin(p1) && p1 == p2

private fun pin1Hint(v: String): String = when {
    v.isEmpty() -> "6 位数字，别用生日和手机尾号。"
    isWeakPin(v) -> "太好猜了，换个别的。"
    v.length < 6 -> "还差 ${6 - v.length} 位。"
    else -> "可以。"
}

private fun pin2Hint(p1: String, p2: String): String = when {
    p2.isEmpty() -> "两次要一模一样。"
    p2 == p1 && !isWeakPin(p1) -> "两次一致。"
    else -> "两次不一样。"
}

// 两次输入 + 明文切换 + 三格强度条。SetPinScreen 与 ResetScreen 共用。
@Composable
private fun PinFields(
    pin1: String,
    pin2: String,
    show: Boolean,
    onPin1: (String) -> Unit,
    onPin2: (String) -> Unit,
    onToggle: () -> Unit,
) {
    val digitsOnly: (String) -> String = { it.filter(Char::isDigit).take(6) }

    GlassCard {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 第一遍
            Column {
                Text("密码", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = pin1,
                    onValueChange = { onPin1(digitsOnly(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("6 位数字") },
                    singleLine = true,
                    maxLines = 1,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = onToggle) {
                            Text(if (show) "藏起来" else "显示", color = Accent)
                        }
                    },
                )
                // 三格强度条
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val on = pinStrength(pin1)
                    repeat(3) { i ->
                        Box(
                            Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (i < on) Ok else Line),
                        )
                    }
                }
                val bad = pin1.isNotEmpty() && isWeakPin(pin1)
                Text(
                    pin1Hint(pin1),
                    color = if (bad) DangerInk else Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            // 第二遍
            Column {
                Text("再输一遍", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = pin2,
                    onValueChange = { onPin2(digitsOnly(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("再输一遍 6 位") },
                    singleLine = true,
                    maxLines = 1,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = onToggle) {
                            Text(if (show) "藏起来" else "显示", color = Accent)
                        }
                    },
                )
                val mismatch = pin2.isNotEmpty() && pin2 != pin1
                Text(
                    pin2Hint(pin1, pin2),
                    color = if (mismatch) DangerInk else Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

// ============================================================================
// 1. 设置引导底部 sheet
// ============================================================================

@Composable
fun SetupPromptSheet(onSetup: () -> Unit, onLater: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(TextMain.copy(alpha = 0.44f)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(SurfaceStrong)
                .border(1.dp, GlassBorder, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .padding(horizontal = 20.dp, vertical = 24.dp),
        ) {
            // 锁形图标（工程里没有 ic_lock，用 ic_key 代替，配色照设计稿的 key 色块）
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(KeyBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_key), null, tint = Key, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text("给藏钥加一道门？", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "设一个打开密码，别人拿到你手机也翻不开。密码只用来开锁，不参与加密——真忘了，用恢复码也能进，记录不会丢。",
                color = Muted,
                fontSize = 14.sp,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onSetup,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
            ) { Text("现在设一个", color = OnPrimary, fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onLater,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) { Text("以后再说", color = Muted) }
            Spacer(Modifier.height(12.dp))
            Text(
                "随时能在设置里改",
                color = Muted,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().wrapContentSize(Alignment.Center),
            )
        }
    }
}

// ============================================================================
// 2. 设密码
// ============================================================================

@Composable
fun SetPinScreen(onDone: () -> Unit, onBack: () -> Unit) {
    var pin1 by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        TopBar("设密码", onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text("给自己设一道门", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "设 6 位数字，只用来开锁，不用它加密——忘了也不会丢数据。",
                    color = Muted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            }
            PinFields(pin1, pin2, show, { pin1 = it }, { pin2 = it }, { show = !show })
            NoteBox(
                "密码只锁住界面。真正的加密还是靠这台手机的 Keystore，换手机或用工具读数据库都绕不过这道锁。",
                bg = AccentSoft,
                fg = AccentDeep,
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) { Text("先不设") }
            Button(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { LockStore.setPin(pin1) }
                        onDone()
                    }
                },
                modifier = Modifier
                    .weight(2f)
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                enabled = pinValid(pin1, pin2),
            ) { Text("设好，下一步", color = OnPrimary) }
        }
    }
}

// ============================================================================
// 3. 绑验证器（示意二维码，不用外部库）
// ============================================================================

// 用种子派生一个 21x21 的示意点阵（含三个定位角），仅作视觉示意，不是可扫描的真码
private fun qrMatrix(seed: String): List<List<Boolean>> {
    val n = 21
    val m = Array(n) { BooleanArray(n) }
    var h = 2166136261
    for (c in seed) h = h * 31 + c.code
    for (y in 0 until n) {
        for (x in 0 until n) {
            var v = h + x * 73856093 + y * 19349663
            v = v xor (v shr 13)
            v *= 1274126177
            m[y][x] = ((v xor (v shr 16)) and 1L) == 0L
        }
    }
    fun finder(ox: Int, oy: Int) {
        for (dy in -1..7) {
            for (dx in -1..7) {
                val x = ox + dx
                val y = oy + dy
                if (x in 0 until n && y in 0 until n) {
                    val ring = dx in 0..6 && dy in 0..6 && (dx == 0 || dx == 6 || dy == 0 || dy == 6)
                    val core = dx in 2..4 && dy in 2..4
                    m[y][x] = ring || core
                }
            }
        }
    }
    finder(0, 0)
    finder(14, 0)
    finder(0, 14)
    return m.map { it.toList() }
}

@Composable
private fun QrSketch(seed: String) {
    val cells = remember(seed) { qrMatrix(seed) }
    Box(
        Modifier
            .size(180.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceStrong)
            .border(1.dp, Line, RoundedCornerShape(14.dp))
            .padding(10.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cell = size.width / cells.size
            drawRect(color = SurfaceStrong, topLeft = Offset.Zero, size = Size(size.width, size.height))
            cells.forEachIndexed { y, row ->
                row.forEachIndexed { x, on ->
                    if (on) {
                        drawRect(
                            color = TextMain,
                            topLeft = Offset(x * cell, y * cell),
                            size = Size(cell, cell),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun Bind2faScreen(onDone: () -> Unit, onSkip: () -> Unit) {
    val seed = remember { LockStore.newTotpSecret() }
    var toast by remember { mutableStateOf<String?>(null) }
    var codeInput by remember { mutableStateOf("") }
    var bindError by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        TopBar("绑个验证器", action = {
            TextButton(onClick = onSkip) { Text("跳过", color = Accent) }
        })
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text("忘了密码也能进", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "演示提示：真机版请用微软 Authenticator 扫真二维码。当前这张只是视觉示意、扫不出东西；请改用下面这串种子在验证器里手动添加，别以为扫了就绑好了。",
                    color = Warn,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            }

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrSketch(seed) }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val steps = listOf(
                    "真机版：打开微软 Authenticator，选「扫一扫」扫真二维码。本演示版二维码是示意图，请用下面的种子手动添加。",
                    "添加一条「藏钥」后，打开它看 6 位动态码。",
                    "把下面这串种子抄一份，换手机验证器时能用。",
                )
                steps.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Key),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${i + 1}",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(s, fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
                    }
                }
            }

            // 种子文本 + 复制
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AccentSoft)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    seed.chunked(4).joinToString(" "),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    color = AccentDeep,
                )
            }
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("藏钥", seed))
                    toast = "种子已复制"
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_copy),
                    null,
                    tint = Accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("复制种子", color = Accent)
            }

            NoteBox(
                "种子只存在另一台设备的验证器里，藏钥自己不留。谁拿到它都能生成动态码，别截图发人。",
                bg = Surface,
                fg = Warn,
            )

            // 绑定必须回传一条真实动态码才算数：二维码是示意图，光点「已绑好」等于没绑。
            Text("输入验证器上现在的 6 位码，确认已经绑好：", color = Muted, fontSize = 13.sp)
            OutlinedTextField(
                value = codeInput,
                onValueChange = { codeInput = it.filter(Char::isDigit).take(6); bindError = null },
                label = { Text("6 位动态码") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (bindError != null) {
                Text(bindError!!, color = DangerInk, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onSkip,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) { Text("暂时不绑") }
            Button(
                onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            LockStore.bind2fa(seed)          // 先落种子，verifyTotp 才有 secret 可校验
                            LockStore.verifyTotp(codeInput.trim()) // 必须拿到真机验证器发来的动态码才算绑好
                        }
                        if (ok) onDone()
                        else bindError = "动态码不对，确认种子已经加到验证器里，再看它显示的最新 6 位码"
                    }
                },
                modifier = Modifier
                    .weight(2f)
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                enabled = codeInput.length == 6,
            ) { Text("验证动态码，下一步", color = OnPrimary) }
        }
        ToastLine(toast, { toast = null })
    }
}

// ============================================================================
// 4. 收好恢复码
// ============================================================================

@Composable
fun RecoveryCodeScreen(codes: List<String>, onDone: () -> Unit) {
    var wrote by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBar("收好恢复码")
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text("抄在纸上，收起来", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "忘了密码又没绑验证器，靠它们进来。一个只能用一次，用完这张就作废；下次改密码会给新的。",
                    color = Muted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            }

            GlassCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    codes.chunked(2).forEach { pair ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEach { code ->
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceStrong)
                                        .border(1.dp, Line, RoundedCornerShape(10.dp))
                                        .padding(vertical = 12.dp, horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        code,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 14.sp,
                                        color = TextMain,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            NoteBox(
                "这些码不加密你的数据，只用来开锁。别存手机里——手机丢了它们也跟着丢了。截图发云端等于没藏。",
                bg = WarnTint,
                fg = Warn,
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { wrote = !wrote },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = wrote, onCheckedChange = { wrote = it })
                Spacer(Modifier.width(6.dp))
                Text("我已经抄下来了", color = Ok, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onDone,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) { Text("稍后再说") }
            Button(
                onClick = onDone,
                modifier = Modifier
                    .weight(2f)
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                enabled = wrote,
            ) { Text("收好，开始用", color = OnPrimary) }
        }
    }
}

// ============================================================================
// 5. 锁屏
// ============================================================================

@Composable
private fun RowScope.KeyButton(label: String, fn: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .weight(1f)
            .height(56.dp)
            .background(GlassBg, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (fn) Muted else TextMain),
    ) {
        Text(
            label,
            fontFamily = if (fn) FontFamily.Default else FontFamily.Monospace,
            fontSize = if (fn) 14.sp else 20.sp,
            fontWeight = if (fn) FontWeight.Normal else FontWeight.SemiBold,
        )
    }
}

@Composable
fun LockScreen(onUnlocked: () -> Unit, onForgot: () -> Unit) {
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var lockedUntil by remember { mutableStateOf(LockStore.lockedUntil()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    // 锁屏时吞掉返回键，退不出去
    BackHandler(enabled = true) { }

    // 倒计时：锁定期内每秒刷一次，到点自动解锁
    LaunchedEffect(lockedUntil) {
        if (lockedUntil > 0L) {
            while (true) {
                now = System.currentTimeMillis()
                if (now >= lockedUntil) break
                delay(1000)
            }
            lockedUntil = 0L
        }
    }
    val secsLeft = ((lockedUntil - now) / 1000).coerceAtLeast(0L).toInt()
    val locked = secsLeft > 0

    // 输满 6 位自动校验；PBKDF2 放 IO，避免卡主线程
    LaunchedEffect(input) {
        if (input.length == 6 && !locked) {
            val pin = input
            val (result, until) = withContext(Dispatchers.IO) {
                LockStore.verifyPin(pin) to LockStore.lockedUntil()
            }
            when (result) {
                LockStore.VerifyResult.OK -> onUnlocked()
                LockStore.VerifyResult.WRONG -> {
                    // noteFailure 已由 verifyPin 内部处理，这里只清空 + 提示
                    error = "密码不对，再试一次"
                    input = ""
                }
                LockStore.VerifyResult.LOCKED -> {
                    lockedUntil = until
                    error = null
                    input = ""
                }
                LockStore.VerifyResult.NO_PIN -> {
                    error = "还没设密码，请用其他方式进入"
                    input = ""
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        // 头部
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 48.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(KeyBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_key), null, tint = Key, modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text("藏钥", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (locked) "试得太多次，等一会儿" else "输密码接着用",
                color = Muted,
                fontSize = 14.sp,
            )
        }

        // 圆点：显示已输入位数
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            repeat(6) { i ->
                Box(
                    Modifier
                        .padding(horizontal = 6.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (i < input.length) Primary else Line),
                )
            }
        }

        // 错误 / 倒计时提示
        Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
            when {
                locked -> Text(
                    "试得太多次，$secsLeft 秒后再试",
                    color = DangerInk,
                    fontSize = 12.sp,
                )
                error != null -> Text(error!!, color = DangerInk, fontSize = 12.sp)
            }
        }

        // 数字键盘
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyButton("1", enabled = !locked) { if (!locked) { error = null; input += "1" } }
                KeyButton("2", enabled = !locked) { if (!locked) { error = null; input += "2" } }
                KeyButton("3", enabled = !locked) { if (!locked) { error = null; input += "3" } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyButton("4", enabled = !locked) { if (!locked) { error = null; input += "4" } }
                KeyButton("5", enabled = !locked) { if (!locked) { error = null; input += "5" } }
                KeyButton("6", enabled = !locked) { if (!locked) { error = null; input += "6" } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyButton("7", enabled = !locked) { if (!locked) { error = null; input += "7" } }
                KeyButton("8", enabled = !locked) { if (!locked) { error = null; input += "8" } }
                KeyButton("9", enabled = !locked) { if (!locked) { error = null; input += "9" } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyButton("忘记密码", fn = true) { onForgot() }
                KeyButton("0", enabled = !locked) { if (!locked) { error = null; input += "0" } }
                KeyButton("⌫", fn = true, enabled = !locked) {
                    if (!locked) input = input.dropLast(1)
                }
            }
        }

        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                "用验证器或恢复码进 →",
                color = Accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .wrapContentSize(Alignment.Center)
                    .clickable { onForgot() },
            )
        }

        // 兜底：忘了 PIN、没绑验证器、没抄恢复码时，不再只能卸载重装。
        Spacer(Modifier.height(8.dp))
        Text(
            "上面的路都走不通？",
            color = Muted,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Text(
            "清空会删掉全部记录和密码锁，不可恢复。",
            color = DangerInk,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(6.dp))
        WipeAndRestartButton()
        Spacer(Modifier.height(24.dp))
    }
}

// ============================================================================
// 6. 忘记密码
// ============================================================================

@Composable
private fun WayCard(
    iconRes: Int,
    title: String,
    desc: String,
    badge: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(GlassBg)
            .border(1.dp, GlassLine, RoundedCornerShape(18.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(AccentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(iconRes), null, tint = AccentDeep, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) TextMain else Muted,
            )
            Spacer(Modifier.height(2.dp))
            Text(desc, color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
            if (badge != null) {
                Spacer(Modifier.height(4.dp))
                Text(badge, color = Danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Icon(
            painterResource(R.drawable.ic_chevron),
            null,
            tint = Muted,
            modifier = Modifier
                .size(20.dp)
                .padding(top = 10.dp),
        )
    }
}

@Composable
fun ForgotScreen(onBy2fa: () -> Unit, onByCode: () -> Unit, onBack: () -> Unit) {
    val bound2fa = LockStore.is2faBound()

    Column(Modifier.fillMaxSize()) {
        TopBar("忘了密码", onBack = onBack, action = {
            TextButton(onClick = onBack) { Text("返回解锁", color = Accent) }
        })
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text("两条路，选一条进", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "记录不会丢——密码只锁界面，加密靠的是这台手机。认出是你就行。",
                    color = Muted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            }
            WayCard(
                iconRes = R.drawable.ic_scan,
                title = "验证器动态码",
                desc = "打开绑定的验证器，输它现在显示的 6 位码。长期有效。",
                badge = if (bound2fa) null else "未绑定验证器，先用恢复码",
                enabled = bound2fa,
                onClick = onBy2fa,
            )
            WayCard(
                iconRes = R.drawable.ic_key,
                title = "一次性恢复码",
                desc = "输入你抄在纸上的那串码。一个只能用一次，用完作废。",
                onClick = onByCode,
            )
            NoteBox(
                "两条都没设过？不用卸载重装。用下面的「清空本机数据，重新开始」也能回到首次引导，但全部记录会一起删掉。",
                bg = DangerSoft,
                fg = DangerInk,
            )
            // 兜底：两条后路都没留时，直接在锁流程里清数据重来，不必卸载 App。
            Text(
                "这会删掉全部记录和密码锁，不可恢复。",
                color = DangerInk,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(6.dp))
            WipeAndRestartButton()
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ============================================================================
// 7. 重置密码：验证 → 设新密码 → 展示新恢复码
// ============================================================================

@Composable
fun ResetScreen(byCode: Boolean, onDone: () -> Unit, onBack: () -> Unit) {
    var step by remember { mutableStateOf(0) } // 0 验证，1 设新密码，2 新恢复码
    var codeInput by remember { mutableStateOf("") }
    var pin1 by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var newCodes by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()

    if (step == 2) {
        RecoveryCodeScreen(codes = newCodes, onDone = onDone)
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("重置密码", onBack = onBack, action = {
            TextButton(onClick = onBack) { Text("取消", color = Accent) }
        })
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (step == 0) {
                Column {
                    Text(if (byCode) "输入恢复码" else "验证是你", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (byCode) "抄在纸上的那串码，一个只能用一次。输对后就能设新密码。"
                        else "输验证器上现在显示的 6 位码。验证通过就能设新密码。",
                        color = Muted,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                }

                GlassCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Text(if (byCode) "一次性恢复码" else "6 位动态码", color = Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = {
                                codeInput = if (byCode) it.trim().take(20) else it.filter(Char::isDigit).take(6)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(if (byCode) "XXXXXXXXXXXXX" else "000000") },
                            singleLine = true,
                            maxLines = 1,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (byCode) KeyboardType.Text else KeyboardType.Number,
                            ),
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (byCode) "用过的码会作废，下次重置给新的。"
                            else "每 30 秒换一次 · 输错 5 次会锁 1 分钟",
                            color = Muted,
                            fontSize = 12.sp,
                        )
                    }
                }
                error?.let { Text(it, color = DangerInk, fontSize = 12.sp) }
                NoteBox(
                    "改完密码，旧恢复码立刻作废，这一页下面会给 10 个新的。验证器不用重绑。",
                    bg = DangerSoft,
                    fg = DangerInk,
                )
            } else {
                Column {
                    Text("设新密码", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "验证通过。设 6 位新数字，旧恢复码会作废。",
                        color = Muted,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                }
                PinFields(pin1, pin2, show, { pin1 = it }, { pin2 = it }, { show = !show })
                NoteBox(
                    "改完密码，旧恢复码立刻作废，下面会给新的。验证器不用重绑。",
                    bg = DangerSoft,
                    fg = DangerInk,
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 验证通过后必须真正重置出新恢复码；否则会出现「提示成功但旧码没换」的假重置。
            Button(
                onClick = {
                    scope.launch {
                        if (step == 0) {
                            val ok = withContext(Dispatchers.IO) {
                                if (byCode) LockStore.verifyAndBurnRecoveryCode(codeInput.trim())
                                else LockStore.verifyTotp(codeInput.trim())
                            }
                            if (ok) { error = null; step = 1 }
                            else error = if (byCode) "恢复码不对或已用过" else "动态码不对，看看验证器上最新的码"
                        } else if (step == 1) {
                            newCodes = withContext(Dispatchers.IO) { LockStore.resetPin(pin1) }
                            step = 2
                        } else {
                            onDone()   // 第三步：确认抄下新码 → 回锁屏用新密码登录
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                enabled = when (step) {
                    0 -> if (byCode) codeInput.count { it.isLetterOrDigit() } >= 13 else codeInput.length == 6
                    1 -> pinValid(pin1, pin2)
                    else -> true
                },
            ) {
                Text(
                    when (step) {
                        0 -> "确认验证"
                        1 -> "设好新密码"
                        else -> "收好，回锁屏登录"
                    },
                    color = OnPrimary,
                )
            }
        }
    }
}

// ============================================================================
// 8. 门卫：没开密码或已解锁就直接放行，否则显示锁屏
// ============================================================================

@Composable
fun LockGate(
    unlocked: Boolean,
    onUnlock: () -> Unit,
    onForgot: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!LockStore.isEnabled() || unlocked) {
        content()
    } else {
        LockScreen(onUnlocked = onUnlock, onForgot = onForgot)
    }
}
