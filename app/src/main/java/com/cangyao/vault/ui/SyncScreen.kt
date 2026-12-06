package com.cangyao.vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.data.LanTransfer
import com.cangyao.vault.ui.theme.AccentSoft
import com.cangyao.vault.ui.theme.Muted
import com.cangyao.vault.ui.theme.Primary
import kotlinx.coroutines.launch

/**
 * 换新手机：同一个 WiFi 下，把老手机的数据搬过来。
 * 不经过任何服务器；搬完两台各自还有自己的打开密码。
 */
@Composable
fun SyncScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sendStatus by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var recvCode by remember { mutableStateOf("") }
    var recvStatus by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var receiving by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("换新手机", onBack = onBack)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                "两台手机连同一个 WiFi，记录直接在这两台之间走，不经过服务器。只搬条目本身（名称、账号、密码、备注），不搬原图和备份文件。搬完以后，两台各自用自己设的打开密码。",
                color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))

            Group("这台是老手机：把数据传过去") {
                Text("点一下会得到 6 位码，5 分钟内有效。让对方在那台手机上输这个码。", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                if (code.isNotEmpty()) {
                    Text(
                        code,
                        Modifier.fillMaxWidth().background(AccentSoft, RoundedCornerShape(14.dp)).padding(vertical = 16.dp),
                        fontSize = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, letterSpacing = 8.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (sendStatus.isNotEmpty()) {
                    Text(sendStatus, color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                }
                Button(
                    onClick = {
                        sending = true
                        sendStatus = "准备中…"
                        scope.launch {
                            try {
                                LanTransfer.serve(
                                    ctx,
                                    onStatus = { st ->
                                        scope.launch {
                                            sendStatus = st
                                            if (st.startsWith("码是 ")) code = st.removePrefix("码是 ").take(6)
                                        }
                                    },
                                    onDone = { n -> sendStatus = "传完了，$n 条。这台手机上的记录不会自动删，要删请在设置里清空。" },
                                )
                            } catch (e: Exception) {
                                sendStatus = e.message ?: "传输失败"
                            } finally {
                                sending = false
                            }
                        }
                    },
                    enabled = !sending && !receiving,
                    colors = ButtonDefaults.buttonColors(containerColor = Primary),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (sending) "正在等对方…" else "生成 6 位码") }
            }

            Spacer(Modifier.height(16.dp))

            Group("这台是新手机：接收数据") {
                Text("输对方手机上的 6 位码。收到的东西会追加进本机，不动已有的记录。", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = recvCode,
                    onValueChange = { v -> recvCode = v.filter { it.isDigit() }.take(6) },
                    label = { Text("6 位码") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                if (recvStatus.isNotEmpty()) {
                    Text(recvStatus, color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedButton(
                    onClick = {
                        receiving = true
                        recvStatus = "接收中…"
                        scope.launch {
                            try {
                                val n = LanTransfer.receive(ctx, recvCode, onStatus = { st -> scope.launch { recvStatus = st } })
                                recvStatus = "收到 $n 条，已经存进本机。"
                            } catch (e: Exception) {
                                recvStatus = e.message ?: "接收失败"
                            } finally {
                                receiving = false
                            }
                        }
                    },
                    enabled = !sending && !receiving && recvCode.length == 6,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (receiving) "正在接收…" else "开始接收") }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "只连局域网：不在同一个 WiFi 里找不到对方。码只用来配对，真正的密钥由两台机连上之后当场算出来，没参与配对的设备拿不到。码 5 分钟作废。",
                color = Muted, fontSize = 12.sp, lineHeight = 18.sp,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}