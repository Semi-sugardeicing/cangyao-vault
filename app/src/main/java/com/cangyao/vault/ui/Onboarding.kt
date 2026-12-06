package com.cangyao.vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.ui.theme.Primary
import com.cangyao.vault.ui.theme.TextMain

private data class ObStep(val title: String, val desc: String)

/**
 * 首次使用引导：三步说明卡。
 *
 * 这里**不画高亮框**——框的位置靠比例算出来的，换块屏幕就会指到别的东西上
 * （1024×600 的板子上实测框住的是空白和搜索框）。改成一张一张往下翻的说明卡，
 * 怎么都不会指错。任何一步都能「跳过」，绝不把用户锁在外面。
 */
@Composable
fun OnboardingOverlay(onDone: () -> Unit) {
    var idx by remember { mutableIntStateOf(0) }
    val steps = listOf(
        ObStep(
            "第 1 步 · 发张截图",
            "首页最上面那张「发张截图，自己认出来」。把账号密码的截图发进来，App 自己在手机上认，认完逐条给你确认，你点头才存。",
        ),
        ObStep(
            "第 2 步 · 说出来也行",
            "蓝色那张「说出来，自动填好」：说一句「我的淘宝密码是 123456」，自动拆好填进去，一样要你确认。",
        ),
        ObStep(
            "第 3 步 · 随时找得到",
            "底栏「全部」和首页的搜索，一句话就能翻出来。删掉的先进回收站，30 天内都能恢复。",
        ),
    )
    val s = steps[idx.coerceIn(0, steps.lastIndex)]
    val isLast = idx == steps.lastIndex

    Box(
        Modifier.fillMaxSize().background(Color(0xC40B1016)).clickable { },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 520.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFFFBFDFF))
                .padding(22.dp),
        ) {
            Text("第 ${idx + 1} / ${steps.size} 步", color = Primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(s.title, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(s.desc, color = Color(0xFF4F5B69), fontSize = 14.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "跳过",
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable { onDone() }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    color = Color(0xFF4F5B69), fontSize = 14.sp,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (isLast) "开始用" else "下一步",
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Primary).clickable {
                        if (isLast) onDone() else idx += 1
                    }.padding(horizontal = 22.dp, vertical = 12.dp),
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}