package com.cangyao.vault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.data.Kind
import com.cangyao.vault.recognize.Candidate
import com.cangyao.vault.ui.theme.Muted

private const val TAG_SECRET = "密码"
private const val TAG_ACCOUNT = "账号"
private const val TAG_NAME = "名称"

/**
 * 从文字里挑：规则一条都没凑成时，把 OCR 读到的行原样列出来，让用户自己标哪行是什么。
 *
 * 只在「认不出」之后出现，所以这里不做任何猜测：用户不标就没有候选。
 */
@Composable
fun PickLinesScreen(vm: MainViewModel, onBack: () -> Unit, onContinue: () -> Unit) {
    val lines = vm.rawLines
    val marks = remember { mutableStateMapOf<Int, String>() }

    val secretIdx = marks.entries.firstOrNull { it.value == TAG_SECRET }?.key
    val accountIdx = marks.entries.firstOrNull { it.value == TAG_ACCOUNT }?.key
    val nameIdx = marks.entries.firstOrNull { it.value == TAG_NAME }?.key

    Column(Modifier.fillMaxSize()) {
        TopBar("从文字里挑", action = { OutlinedButton(onClick = onBack) { Text("返回") } })

        Text(
            "这张截图读出来的字都在下面。哪行是密码、哪行是账号、哪行是名称，点一下标上；标了「密码」才算一条。",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            color = Muted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )

        Text(
            "已标 ${marks.size} 行 · 读出 ${lines.size} 行",
            Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        )

        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(lines) { i, line ->
                val mark = marks[i]
                GlassCard {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(line, fontSize = 15.sp, lineHeight = 21.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(TAG_SECRET, TAG_ACCOUNT, TAG_NAME).forEach { tag ->
                                FilterChip(
                                    modifier = Modifier.testTag("tag-$i-$tag"),
                                    selected = mark == tag,
                                    onClick = {
                                        if (marks[i] == tag) marks.remove(i) else marks[i] = tag
                                    },
                                    label = { Text(tag, fontSize = 13.sp) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (lines.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("这张图没读出字", color = Muted, fontSize = 13.sp)
            }
        }

        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("换一张") }
            Button(
                onClick = {
                    val built = buildCandidates(lines, secretIdx, accountIdx, nameIdx)
                    if (built.isNotEmpty()) {
                        vm.adoptCandidates(built)
                        onContinue()
                    }
                },
                enabled = secretIdx != null,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (secretIdx == null) "先标一行密码" else "用这几行继续")
            }
        }
    }
}

/** OCR 常见的形近字：只在第一个可疑位置换一个字符，最多给 3 个候选（含原值）。 */
fun confusableVariants(secret: String): List<String> {
    val out = mutableListOf(secret)
    val pairs = listOf('0' to 'O', 'O' to '0', 'o' to '0', '0' to 'o', '1' to 'l', 'l' to '1', '8' to 'B', 'B' to '8', '5' to 'S', 'S' to '5')
    for ((from, to) in pairs) {
        val at = secret.indexOf(from)
        if (at < 0) continue
        val v = secret.substring(0, at) + to + secret.substring(at + 1)
        if (v !in out) out += v
        if (out.size >= 3) break
    }
    return out
}

private fun buildCandidates(
    lines: List<String>,
    secretIdx: Int?,
    accountIdx: Int?,
    nameIdx: Int?,
): List<Candidate> {
    val secret = secretIdx?.let { lines.getOrNull(it) }?.trim().orEmpty()
    if (secret.isEmpty()) return emptyList()

    val account = accountIdx?.let { lines.getOrNull(it) }?.trim().orEmpty()
    val name = nameIdx?.let { lines.getOrNull(it) }?.trim().orEmpty()

    val kind = if (account.isNotEmpty() || name.isEmpty()) Kind.ACCOUNT else Kind.WIFI
    val title = account.ifEmpty { name }.ifEmpty { "未命名" }
    val fields = if (account.isNotEmpty() && name.isNotEmpty()) mapOf("名称" to name) else emptyMap()

    return listOf(
        Candidate(
            kind = kind,
            name = title,
            secret = secret,
            fields = fields,
            confidence = 0.99f,
            reason = "这几行是你自己标的。",
        )
    )
}