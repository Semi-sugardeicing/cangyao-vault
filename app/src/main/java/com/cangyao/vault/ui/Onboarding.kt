package com.cangyao.vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.ui.theme.Primary
import com.cangyao.vault.ui.theme.TextMain

private data class ObStep(
    val title: String,
    val desc: String,
    val topFrac: Float,
    val hFrac: Float,
)

/**
 * 首次使用引导：半透明暗幕 + 白框高亮 + 说明气泡。
 * 三步都点「跳过」也能进 App，绝不把用户锁在外面。
 */
@Composable
fun OnboardingOverlay(onDone: () -> Unit) {
    var idx by remember { mutableIntStateOf(0) }
    val steps = listOf(
        ObStep(
            "第 1 步 · 发张截图",
            "点这里，把账号密码的截图发进来。App 自己认，认出来后逐条给你确认，你点头才存。",
            0.23f, 0.09f,
        ),
        ObStep(
            "第 2 步 · 说出来也行",
            "这张蓝色麦克风卡：说一句「我的淘宝密码是 123456」，自动拆好填进去，一样要你确认。",
            0.34f, 0.09f,
        ),
        ObStep(
            "第 3 步 · 随时找得到",
            "底部「全部」和搜索，存过的东西一句话就能翻出来；删除的先进回收站，能救回来。",
            0.88f, 0.06f,
        ),
    )
    val s = steps[idx.coerceIn(0, steps.lastIndex)]
    val isLast = idx == steps.lastIndex

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val holeTop = maxHeight * s.topFrac
        val holeH = maxHeight * s.hFrac

        // 暗幕：点击吞掉，不穿透到底下的首页
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xC40B1016))
                .clickable { /* 吞点击 */ },
        )

        // 白框高亮
        Box(
            Modifier
                .fillMaxWidth()
                .height(holeH)
                .offset(y = holeTop)
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(3.dp, Color.White, RoundedCornerShape(18.dp)),
        )

        // 气泡：目标在上半屏放下面，目标在底部导航放上面
        val bubbleY = if (s.topFrac < 0.5f) holeTop + holeH + 16.dp else holeTop - 220.dp - 16.dp
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .offset(y = bubbleY)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(20.dp),
        ) {
            Text(s.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(8.dp))
            Text(s.desc, fontSize = 14.sp, color = Color(0xFF4F5B69))
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "第 ${idx + 1} / ${steps.size} 步",
                    color = Color(0xFF8A94A2),
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "跳过",
                    color = Color(0xFF4F5B69),
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clickable { onDone() }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Primary)
                        .clickable { if (isLast) onDone() else idx++ }
                        .padding(horizontal = 18.dp, vertical = 13.dp),
                ) {
                    Text(
                        if (isLast) "开始用" else "下一步",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
