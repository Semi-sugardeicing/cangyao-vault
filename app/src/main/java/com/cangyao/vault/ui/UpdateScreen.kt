package com.cangyao.vault.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.data.UpdateChecker
import com.cangyao.vault.ui.theme.*
import kotlinx.coroutines.launch

private sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Done(val r: UpdateChecker.Result) : UpdateState
    data class Failed(val msg: String) : UpdateState
}

/**
 * 检查更新。整页只有这一个网络行为：问 GitHub 最新版本号。
 * 不给下载器、不自动下载——想装新版就点按钮去浏览器里拿，安装仍由系统确认。
 */
@Composable
fun UpdateScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    val current = remember { UpdateChecker.currentVersion(ctx) }

    fun runCheck() {
        if (state is UpdateState.Checking) return
        state = UpdateState.Checking
        scope.launch {
            state = try {
                UpdateState.Done(UpdateChecker.check(ctx))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e   // 退页面导致的取消不算「检查失败」
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: "检查失败，等会儿再试")
            }
        }
    }

    // 进来就自动查一次：用户点的就是这个入口，不用再点一下
    LaunchedEffect(Unit) { if (state is UpdateState.Idle) runCheck() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
    ) {
        TopBar("检查更新", onBack = onBack)

        when (val s = state) {
            UpdateState.Idle, UpdateState.Checking -> Group {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Primary)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("正在看有没有新版本…", fontWeight = FontWeight.SemiBold)
                        Text("只问一句 GitHub 现在最新是哪个版本", color = Muted, fontSize = 12.sp)
                    }
                }
            }

            is UpdateState.Failed -> {
                Group {
                    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                        Text("没查成", fontWeight = FontWeight.SemiBold, color = Danger)
                        Spacer(Modifier.height(6.dp))
                        Text(s.msg, color = Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = { runCheck() },
                            colors = ButtonDefaults.buttonColors(containerColor = Primary),
                        ) { Text("再试一次") }
                    }
                }
                Group("说明") {
                    Text(
                        "这个功能只在你点它的时候联网，问完就结束。检查不到新版本不影响任何已有功能。",
                        fontSize = 12.sp, color = Muted, modifier = Modifier.padding(vertical = 10.dp),
                    )
                }
            }

            is UpdateState.Done -> {
                val r = s.r
                if (!r.hasNew) {
                    Group {
                        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                            Text("已经是最新的", fontWeight = FontWeight.SemiBold, color = Ok)
                            Spacer(Modifier.height(6.dp))
                            Text("你现在用的是 ${r.current}，GitHub 上最新是 ${r.latest}。", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(14.dp))
                            OutlinedButton(onClick = { runCheck() }) { Text("再查一次") }
                        }
                    }
                } else {
                    Group {
                        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                            Text("有新版本 ${r.latest}", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text("你现在用的是 ${r.current}。", color = Muted, fontSize = 13.sp)
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    val target = r.apkUrl ?: r.pageUrl
                                    try {
                                        ctx.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(target))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    } catch (e: Exception) {
                                        state = UpdateState.Failed("这台手机上没找到能打开浏览器的应用，可以去 GitHub 手动下载")
                                    }
                                },
                                Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Primary),
                            ) { Text("去下载新版") }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "会打开浏览器。装的时候系统还会再问你一次；覆盖安装不会丢记录。",
                                color = Muted, fontSize = 12.sp,
                            )
                        }
                    }
                    if (r.notes.isNotBlank()) {
                        Group("这一版改了什么") {
                            Text(
                                r.notes,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Bg)
                                    .padding(12.dp),
                            )
                        }
                    }
                }
                Group("关于联网") {
                    Text(
                        "藏钥平时不联网。这一页是唯一会发请求的地方，而且只在你点「检查更新」时发生；" +
                            "请求里没有你的记录、没有账号、没有设备号。",
                        fontSize = 12.sp, color = Muted, modifier = Modifier.padding(vertical = 10.dp),
                    )
                }
            }
        }
    }
}
