package com.cangyao.vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.R
import com.cangyao.vault.data.Kind
import com.cangyao.vault.data.VaultItem
import com.cangyao.vault.data.Crypto
import com.cangyao.vault.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun kindColor(k: Kind): Color = when (k) {
    Kind.WIFI -> Wifi
    Kind.KEY -> Key
    Kind.ACCOUNT -> Account
    Kind.BLUETOOTH -> Bluetooth
    Kind.OTHER -> Other
}

@Composable
fun kindBg(k: Kind): Color = when (k) {
    Kind.WIFI -> WifiBg
    Kind.KEY -> KeyBg
    Kind.ACCOUNT -> AccountBg
    Kind.BLUETOOTH -> BluetoothBg
    Kind.OTHER -> OtherBg
}

@Composable
fun kindIcon(k: Kind): Int = when (k) {
    Kind.WIFI -> R.drawable.ic_wifi
    Kind.KEY -> R.drawable.ic_key
    Kind.ACCOUNT -> R.drawable.ic_note
    Kind.BLUETOOTH -> R.drawable.ic_bluetooth
    Kind.OTHER -> R.drawable.ic_note
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(GlassBg)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        content = content,
    )
}

// ---------------- 首页 ----------------

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpen: (String) -> Unit,
    onPick: () -> Unit,
    onVoice: () -> Unit,
    onAll: () -> Unit,
    onKind: (Kind) -> Unit,
    onPending: () -> Unit,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
) {
    val count by vm.count.collectAsState()
    val items by vm.items.collectAsState()

    if (count == 0) {
        EmptyHome(onPick = onPick, onVoice = onVoice, onManual = onAdd)
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("藏钥", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                    Text("今天要用的时候，直接搜一句就找得到。", color = Muted, fontSize = 14.sp)
                }
                Button(
                    onClick = onAdd,
                    colors = ButtonDefaults.buttonColors(containerColor = Primary),
                ) { Text("+ 手动加") }
            }
        }
        item { SearchPill(onSearch) }
        item {
            GlassCard {
                Row(
                    Modifier.fillMaxWidth().clickable { onPick() }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Primary), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_scan), null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("发张截图，自己认出来", fontWeight = FontWeight.Bold)
                        Text("认出密码、账号、WiFi、密钥，确认后存", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            GlassCard {
                Row(
                    Modifier.fillMaxWidth().clickable { onVoice() }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Accent), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_mic), null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("说出来，自动填好", fontWeight = FontWeight.Bold)
                        Text("比如「我的淘宝密码是 123456」，说完认出来给你确认", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        if (vm.candidates.isNotEmpty()) {
            item {
                OutlinedCard(
                    onClick = onPending,
                    modifier = Modifier.fillMaxWidth(),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Key),
                    colors = CardDefaults.outlinedCardColors(containerColor = Color(0x0D5145A6)),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("上次认出的 ${vm.candidates.size} 条还没确认", Modifier.weight(1f))
                        Text("去看", color = Primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in listOf(Kind.WIFI, Kind.KEY, Kind.ACCOUNT, Kind.BLUETOOTH)) {
                    val n = items.count { Kind.of(it.kind) == k }
                    KindTile(k, n, Modifier.weight(1f)) { onKind(k) }
                }
            }
        }
        item {
            GlassCard {
                Row(Modifier.fillMaxWidth().clickable { onKind(Kind.OTHER) }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val n = items.count { Kind.of(it.kind) == Kind.OTHER }
                    Text("$n", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Spacer(Modifier.width(8.dp))
                    Text("其他记录 · 储物柜、门禁、验证码", Modifier.weight(1f))
                    Icon(painterResource(R.drawable.ic_chevron), null, tint = Muted)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("最近用过", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = onAll) { Text("全部") }
            }
        }
        items(items.take(6), key = { it.id }) { it ->
            ItemRow(it) { onOpen(it.id) }
        }
        item {
            Text("共 $count 条，全部存在这台手机上，不上传。", Modifier.fillMaxWidth(), color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
fun EmptyHome(onPick: () -> Unit, onVoice: () -> Unit, onManual: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("还没有存过东西", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("存下第一条，下次要用的时候一搜就找得到。", color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(20.dp))
        GlassCard {
            Row(Modifier.fillMaxWidth().clickable(onClick = onPick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Primary), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_scan), null, tint = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("发张截图，自己认出来", fontWeight = FontWeight.Bold)
                    Text("认完先给你看，确认了才存", color = Muted, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) { Text("+ 手动加一条") }
        Spacer(Modifier.height(12.dp))
        GlassCard {
            Row(Modifier.fillMaxWidth().clickable(onClick = onVoice).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Accent), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_mic), null, tint = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("说出来，自动填好", fontWeight = FontWeight.Bold)
                    Text("比如「我的淘宝密码是 123456」", color = Muted, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        GlassCard {
            Text("怎么存", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
            Step("发图 / 说出来", "截图、拍照，或者直接说，认完给你看。")
            Step("它认出来", "截图在手机上认，不上传；语音用系统能力。")
            Step("你确认，存下", "认错的改一改，不要的去掉。")
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Step(t: String, d: String) {
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(AccentSoft))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(t, fontWeight = FontWeight.SemiBold)
            Text(d, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
fun SearchPill(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(GlassBg)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), null, tint = Muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text("搜名字、账号、WiFi、备注", color = Muted)
    }
}

@Composable
fun KindTile(k: Kind, n: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GlassBg)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(kindBg(k)), contentAlignment = Alignment.Center) {
            Icon(painterResource(kindIcon(k)), null, tint = kindColor(k), modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text("$n", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(k.label, fontSize = 12.sp, color = Muted)
    }
}

@Composable
fun ItemRow(item: VaultItem, onClick: () -> Unit) {
    val k = Kind.of(item.kind)
    GlassCard {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(kindBg(k)), contentAlignment = Alignment.Center) {
                Icon(painterResource(kindIcon(k)), null, tint = kindColor(k), modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("••••••••", color = Muted, fontSize = 12.sp)
            }
            Icon(painterResource(R.drawable.ic_chevron), null, tint = Muted)
        }
    }
}
