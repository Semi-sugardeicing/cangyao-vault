package com.cangyao.vault.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cangyao.vault.data.LockStore
import com.cangyao.vault.ui.theme.Muted
import com.cangyao.vault.ui.theme.OnPrimary
import com.cangyao.vault.ui.theme.Primary
import com.cangyao.vault.ui.theme.TextMain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 密码锁的界面流程状态。由 App 持有；None 表示没有锁流程在跑。 */
enum class LockStep {
    None,
    SetupPrompt,   // 首次问「要不要设密码」
    SetPin,        // 设/改 6 位数字密码
    Bind2fa,       // 绑验证器
    Recovery,      // 展示一次性恢复码
    Locked,        // 锁屏
    Forgot,        // 忘记密码：选验证器还是恢复码
    Reset2fa,      // 用动态码进门重置
    ResetCode,     // 用恢复码进门重置
}

/**
 * 锁流程罩层。step==None 时原样显示 content；否则盖住整个 App 显示对应锁屏。
 * 所有跳转由这里驱动，各个 Screen 只负责各自界面和回调。
 */
@Composable
fun LockFlowHost(
    step: LockStep,
    onStep: (LockStep) -> Unit,
    onFinished: () -> Unit,   // 解锁/设置完成 → 回到主界面
    onCancel: () -> Unit,     // 取消 → 回锁屏或主界面
    // 仅「显式换一组恢复码」路径传 true：进入 Recovery 时生成新码。
    // 默认 false = 重看已缓存明文，绝不自动生成（否则纸上旧码全废）。
    recoveryFresh: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var codes by remember { mutableStateOf<List<String>>(emptyList()) }

    // 只有显式「换一组」才在进入 Recovery 时生成新码。重看（false）不生成——
    // 恢复码只存摘要、没有明文可重看，codes 为空时就显示提示，绝不造新码作废旧码。
    // 重新进入锁屏时清掉上一轮缓存的明文：密码重置会换新码，残留缓存会被当成「重看」抄到失效码。
    LaunchedEffect(step, recoveryFresh) {
        when (step) {
            LockStep.Locked -> if (codes.isNotEmpty()) codes = emptyList()
            LockStep.Recovery -> if (recoveryFresh) {
                codes = withContext(Dispatchers.IO) { LockStore.generateRecoveryCodes() }
            }
            else -> Unit
        }
    }

    // 首次设密码完成：先生成恢复码缓存起来，再进 Bind2fa。
    // 绑完 2FA 后直接进 Recovery 展示这批码，不在绑 2FA 时重新生成（否则旧码白白作废）。
    fun freshCodesThen(next: LockStep) {
        scope.launch {
            val c = withContext(Dispatchers.IO) { LockStore.generateRecoveryCodes() }
            codes = c
            onStep(next)
        }
    }

    when (step) {
        LockStep.None -> content()

        LockStep.SetupPrompt -> SetupPromptSheet(
            onSetup = { onStep(LockStep.SetPin) },
            onLater = {
                scope.launch { withContext(Dispatchers.IO) { LockStore.markAskedSetup() } }
                onFinished()
            },
        )

        LockStep.SetPin -> SetPinScreen(
            // 首次设密码完成：此时生成恢复码并缓存，绑完 2FA 后直接展示这批码。
            onDone = { freshCodesThen(LockStep.Bind2fa) },
            onBack = onCancel,
        )

        LockStep.Bind2fa -> Bind2faScreen(
            // 绑定 2FA 不再重新生成码（否则作废旧 10 张码且无提示），直接进 Recovery 看当前 codes。
            onDone = { onStep(LockStep.Recovery) },
            onSkip = { onStep(LockStep.Recovery) },
        )

        LockStep.Recovery -> {
            if (codes.isEmpty()) {
                // 本地没有已存明文：恢复码只存摘要，无法重看。绝不自动生成新码作废旧码。
                NoCachedCodesScreen(onBack = onCancel)
            } else {
                RecoveryCodeScreen(
                    codes = codes,
                    onDone = onFinished,
                )
            }
        }

        LockStep.Locked -> LockScreen(
            onUnlocked = onFinished,
            onForgot = { onStep(LockStep.Forgot) },
        )

        LockStep.Forgot -> ForgotScreen(
            onBy2fa = { onStep(LockStep.Reset2fa) },
            onByCode = { onStep(LockStep.ResetCode) },
            onBack = { onStep(LockStep.Locked) },
        )

        LockStep.Reset2fa -> ResetScreen(
            byCode = false,
            onDone = { onStep(LockStep.Locked) },  // 重置完回锁屏，用新密码亲自登一次
            onBack = { onStep(LockStep.Forgot) },
        )

        LockStep.ResetCode -> ResetScreen(
            byCode = true,
            onDone = { onStep(LockStep.Locked) },
            onBack = { onStep(LockStep.Forgot) },
        )
    }
}

/**
 * 重看恢复码但本地没有缓存明文时的提示页。
 * 恢复码只存 HMAC 摘要，无法还原明文；这里绝不重新生成，否则纸上旧码全废。
 */
@Composable
private fun NoCachedCodesScreen(onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(20.dp),
    ) {
        Spacer(Modifier.height(56.dp))
        Text("收好恢复码", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(16.dp))
        Text(
            "为了安全，恢复码只在设密码时展示一次，本机只存摘要、没法重看，也没有「换一组恢复码」的入口。如果密码、验证器和手抄的恢复码都用不了，回到锁屏页用底部「清空本机数据，重新开始」——这会删掉全部记录和密码锁，不可恢复。",
            fontSize = 14.sp,
            lineHeight = 22.sp,
            color = Muted,
        )
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Primary),
        ) { Text("返回", color = OnPrimary) }
    }
}
