package com.cangyao.vault

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cangyao.vault.data.LockStore
import com.cangyao.vault.recognize.VoiceRecognizer
import com.cangyao.vault.ui.App
import com.cangyao.vault.ui.theme.CangyaoTheme

class MainActivity : ComponentActivity() {

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        pendingUri.value = uri
    }

    private var pendingUri = mutableStateOf<android.net.Uri?>(null)

    // 语音识别：系统 RecognizeIntent 的结果文字
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = VoiceRecognizer.result(result.data)
        if (text != null) {
            pendingVoice.value = text
        } else if (result.resultCode == android.app.Activity.RESULT_OK) {
            Toast.makeText(this, "没听清，再说一遍试试", Toast.LENGTH_SHORT).show()
        }
    }
    private var pendingVoice = mutableStateOf<String?>(null)

    private val askAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) doLaunchVoice() else Toast.makeText(this, "不给录音权限就没法听，改用手动添加吧", Toast.LENGTH_SHORT).show()
    }

    private fun startVoice() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            askAudio.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        // 诚实提示：没有可靠的离线语音包时，系统服务可能把音频送云处理。
        // 不禁用入口（用户明确要语音），但让用户知道，避免"什么都不联网"的承诺被打破。
        if (!VoiceRecognizer.hasOfflineEngine(this)) {
            Toast.makeText(
                this,
                "没检测到离线语音包，说的话可能由系统服务识别；涉及密码建议手动输入",
                Toast.LENGTH_LONG,
            ).show()
        }
        doLaunchVoice()
    }

    private fun doLaunchVoice() {
        try {
            voiceLauncher.launch(VoiceRecognizer.intent(this))
        } catch (e: Exception) {
            Toast.makeText(this, "这台手机没有语音识别，改用手动添加吧", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LockStore.init(applicationContext)
        // 正式包：截屏与最近任务里不显示内容。调试包放开，否则真机没法截图排查。
        val debuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        window.statusBarColor = Color.TRANSPARENT

        setContent {
            CangyaoTheme {
                App(
                    onPickImage = { pickImage.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    ) },
                    pendingUri = pendingUri,
                    pendingVoice = pendingVoice,
                    onVoice = { startVoice() },
                    onDevReset = {
                        // 开发者模式：清库 + 清密码锁 + 回首次引导，等于刚重装。
                        // 用协程在 IO 清理，避免主线程 runBlocking 卡界面导致 ANR。
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                com.cangyao.vault.data.VaultRepository(this@MainActivity).deleteEverything()
                                LockStore.resetForFreshInstall()
                            }
                            recreate()
                        }
                    },
                    hasReadPermission = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                        } else true
                    },
                    requestPermission = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES), 42)
                        }
                    },
                    finishApp = { finish() },
                )
            }
        }
    }

    fun pickAnother() {
        pickImage.launch(
            androidx.activity.result.PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageOnly
            )
        )
    }
}
