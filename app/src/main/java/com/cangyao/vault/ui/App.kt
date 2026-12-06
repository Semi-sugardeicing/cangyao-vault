package com.cangyao.vault.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.MutableState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cangyao.vault.R
import com.cangyao.vault.data.Kind
import com.cangyao.vault.data.LockStore
import com.cangyao.vault.data.PhotoStore
import com.cangyao.vault.data.VaultItem
import com.cangyao.vault.data.VaultRepository
import com.cangyao.vault.recognize.Candidate
import com.cangyao.vault.recognize.Ocr
import com.cangyao.vault.recognize.LayoutRuleExtractor
import com.cangyao.vault.recognize.RuleExtractor
import com.cangyao.vault.recognize.VoiceExtractor
import com.cangyao.vault.ui.theme.*
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------------- ViewModel ----------------

class MainViewModel(app: android.app.Application) : AndroidViewModel(app) {
    private val repo = VaultRepository(app)

    // 统一协程异常兜底：所有 viewModelScope.launch 都带上它，
    // 让 Keystore / DB / 解密异常转成 UI 错误态，而不是冒泡到主线程闪退。
    var errorText by mutableStateOf<String?>(null)
        private set

    private val exceptionHandler = CoroutineExceptionHandler { _, t ->
        errorText = t.message?.let { "操作失败：$it" } ?: "操作失败，请重试"
    }

    fun clearError() { errorText = null }

    // 库打不开（Keystore 密钥失效、文件损坏）时不能整块崩：转成一句人话 + 空列表，
    // 让用户还能进设置页去「清空一切」自救。stateIn 里的协程不走上面的 handler，
    // 所以这里每个流都必须自己 catch。
    private fun <T> Flow<T>.safeRead(fallback: T): Flow<T> = catch { e ->
        errorText = "记录读不出来：${e.message ?: "未知错误"}。先强制停止再打开；仍然不行就在设置页底部清空重来"
        emit(fallback)
    }

    val items: StateFlow<List<VaultItem>> = repo.observeAll().safeRead(emptyList())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val count: StateFlow<Int> = repo.observeCount().safeRead(0)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val trash: StateFlow<List<VaultItem>> = repo.observeTrash().safeRead(emptyList())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var query by mutableStateOf("")
        private set

    var candidates: List<Candidate> by mutableStateOf(emptyList())
        private set
    var picked: Set<Int> by mutableStateOf(emptySet())
        private set
    var rawLines: List<String> by mutableStateOf(emptyList())
        internal set
    var recognizing by mutableStateOf(false)
        private set
    var recognizeError: String? by mutableStateOf(null)
        private set

    init {
        viewModelScope.launch(exceptionHandler + Dispatchers.IO) {
            repo.sweepTrash()
            PhotoStore.sweepTmp(getApplication())
        }
    }

    fun submitQuery(q: String) {
        query = q
    }

    suspend fun load(id: String) = repo.get(id)
    suspend fun reveal(item: VaultItem) = repo.reveal(item)
    suspend fun fields(item: VaultItem) = repo.fieldsOf(item)

    fun startRecognize(uri: Uri) {
        recognizing = true
        recognizeError = null
        candidates = emptyList()
        rawLines = emptyList()
        viewModelScope.launch(exceptionHandler) {
            val app = getApplication<android.app.Application>()
            try {
                val lines = withContext(Dispatchers.IO) {
                    // 引擎卡住时不能让「识别中」永远转下去。
                    // 释放交给 Ocr 自己在 Task 结束时做，这里不强关（在途 close 会伤到正在跑的 Task）。
                    kotlinx.coroutines.withTimeout(45_000) { Ocr(app).readBoxes(uri) }
                }
                rawLines = lines.map { it.text }
                candidates = withContext(Dispatchers.Default) { LayoutRuleExtractor.extract(lines) }
                if (candidates.isEmpty()) recognizeError = "empty"
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                recognizeError = "等了 45 秒还没认完，换一张图或手动加一条"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e   // 离开页面导致的取消不算失败，别写进错误态
            } catch (e: Exception) {
                recognizeError = e.message ?: "识别失败"
            } finally {
                recognizing = false
            }
        }
    }

    /** 语音输入：系统识别出的文字 → 口语解析 → 规则提取，和截图走同一套确认页。 */
    fun startRecognizeVoice(spoken: String) {
        recognizing = true
        recognizeError = null
        candidates = emptyList()
        rawLines = emptyList()
        viewModelScope.launch(exceptionHandler) {
            try {
                candidates = withContext(Dispatchers.Default) { VoiceExtractor.extract(spoken) }
                // 只把 VoiceExtractor 提取出的标准 kv 行写进 rawLines（键名: 值 + 字段），
                // 提取失败时保持空；spoken 原文（含密码）绝不写入 rawLines、绝不上屏。
                rawLines = candidates.map { c ->
                    val key = when (c.kind) {
                        Kind.WIFI -> "密码"
                        Kind.ACCOUNT -> "密码"
                        Kind.BLUETOOTH -> "配对码"
                        else -> "密钥"
                    }
                    buildString {
                        append(key).append(": ").append(c.secret)
                        c.fields.forEach { (k, v) -> append("\n").append(k).append(": ").append(v) }
                    }
                }
                if (candidates.isEmpty()) recognizeError = "empty"
            } catch (e: Exception) {
                recognizeError = e.message ?: "识别失败"
            } finally {
                recognizing = false
            }
        }
    }

    /** 统一清空识别过程中残留的明文/候选，避免失败、放弃、保存离开后仍驻留内存。 */
    fun clearRecognize() {
        rawLines = emptyList()
        candidates = emptyList()
        picked = emptySet()
    }

    /** 确认页上「拿不准」的候选被选中时，就地替换那条的密钥。 */
    /** 复制完 30 秒把剪贴板清掉；中途用户复制了别的东西就不动它。 */
    fun clearClipboardLater(clip: android.content.ClipData) {
        viewModelScope.launch {
            kotlinx.coroutines.delay(30_000)
            val cm = getApplication<android.app.Application>()
                .getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val now = cm.primaryClip
            val same = now != null && now.itemCount > 0 && now.getItemAt(0).text?.toString() == clip.getItemAt(0).text?.toString()
            if (!same) return@launch
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                cm.clearPrimaryClip()
            } else {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
            }
        }
    }

    fun setSecret(i: Int, value: String) {
        candidates = candidates.mapIndexed { idx, c -> if (idx == i) c.copy(secret = value) else c }
    }

    fun togglePick(i: Int) {
        picked = if (picked.contains(i)) picked - i else picked + i
    }

    /** 用户在「从文字里挑」里自己标的行，直接当候选，默认全选。 */
    fun adoptCandidates(list: List<Candidate>) {
        candidates = list
        picked = list.indices.toSet()
        recognizeError = null
    }

    fun pickAll(on: Boolean) {
        picked = if (on) candidates.indices.toSet() else emptySet()
    }

    fun savePicked(onDone: () -> Unit) {
        viewModelScope.launch(exceptionHandler) {
            picked.forEach { i ->
                val c = candidates.getOrNull(i) ?: return@forEach
                repo.save(null, c.kind, c.name, c.secret, c.fields, "", emptyList(), null, "OCR")
            }
            clearRecognize()
            onDone()
        }
    }

    fun save(id: String?, kind: Kind, name: String, secret: String, extra: Map<String, String>, note: String, done: (String) -> Unit) {
        viewModelScope.launch(exceptionHandler) {
            val existing = id?.let { repo.get(it) }
            val newId = repo.save(existing, kind, name, secret, extra, note, emptyList(), existing?.photoPath)
            done(newId)
        }
    }

    fun touch(id: String) {
        viewModelScope.launch(exceptionHandler) { repo.touch(id) }
    }

    fun delete(id: String) {
        viewModelScope.launch(exceptionHandler) { repo.softDelete(id) }
    }

    fun restore(id: String) {
        viewModelScope.launch(exceptionHandler) { repo.restore(id) }
    }

    fun hardDelete(item: VaultItem) {
        viewModelScope.launch(exceptionHandler) { repo.hardDelete(item) }
    }

    fun emptyTrash() {
        viewModelScope.launch(exceptionHandler) { repo.emptyTrash() }
    }

    fun deleteAll() {
        viewModelScope.launch(exceptionHandler) { repo.deleteEverything() }
    }
}

// ---------------- 根 ----------------

@Composable
fun App(
    onPickImage: () -> Unit,
    pendingUri: MutableState<Uri?>,
    pendingVoice: MutableState<String?>,
    onVoice: () -> Unit,
    onDevReset: () -> Unit,
    hasReadPermission: () -> Boolean,
    requestPermission: () -> Unit,
    finishApp: () -> Unit,
) {
    val vm: MainViewModel = viewModel()
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var detailBack by remember { mutableStateOf(Screen.Home) } // 详情页从哪来，返回就回哪
    var editorKind by remember { mutableStateOf(Kind.KEY) }
    var editorId by remember { mutableStateOf<String?>(null) }
    // 本次识别来自语音还是截图，决定失败页用哪套文案；进识别时置位
    var recognizeVoice by remember { mutableStateOf(false) }

    // 首次使用引导（高亮框指引三个入口），看完就不再弹；开发者重置后会重看。
    // 引导优先于密码设置弹窗：先看引导，看完再问要不要设密码。
    var showOnboarding by remember {
        mutableStateOf(!LockStore.onboardingSeen() && !LockStore.isEnabled())
    }
    // 密码锁流程状态：已设密码→锁屏；首次→问要不要设；否则不拦
    var lockStep by remember {
        mutableStateOf(
            when {
                LockStore.isEnabled() -> LockStep.Locked
                showOnboarding -> LockStep.None   // 先看引导，看完再弹密码框
                !LockStore.askedSetup() -> LockStep.SetupPrompt
                else -> LockStep.None
            }
        )
    }
    // 解锁完成后要接着做的事（例如从设置里进「改密码」，先解锁再改）
    var afterUnlock by remember { mutableStateOf(LockStep.None) }

    // 系统返回键：锁屏时交给锁屏自己处理；二级页逐级返回，只有根 tab 才退出 App
    BackHandler(enabled = !screen.isTab && lockStep == LockStep.None) {
        if (screen in setOf(Screen.Recognizing, Screen.Review, Screen.Failed)) vm.clearRecognize()
        screen = when (screen) {
            Screen.Detail -> detailBack
            Screen.Trash, Screen.Backup, Screen.Clear, Screen.Update -> Screen.Settings
            Screen.Editor, Screen.Category, Screen.Search,
            Screen.Recognizing, Screen.Review, Screen.Failed -> Screen.Home
            else -> Screen.Home
        }
    }

    // 选完图 → 进识别。锁屏期不许消费 pendingUri，避免进程恢复时把识别明文带进确认页。
    LaunchedEffect(pendingUri.value) {
        if (lockStep != LockStep.None) return@LaunchedEffect
        val u = pendingUri.value
        if (u != null) {
            pendingUri.value = null
            recognizeVoice = false
            screen = Screen.Recognizing
            vm.startRecognize(u)
        }
    }

    // 说完话 → 语音识别文字 → 进识别。同样只在非锁屏期消费 pendingVoice。
    LaunchedEffect(pendingVoice.value) {
        if (lockStep != LockStep.None) return@LaunchedEffect
        val spoken = pendingVoice.value
        if (spoken != null) {
            pendingVoice.value = null
            recognizeVoice = true
            screen = Screen.Recognizing
            vm.startRecognizeVoice(spoken)
        }
    }

    fun goDetail(id: String) {
        if (screen != Screen.Detail) detailBack = screen // 记住从哪进详情
        detailId = id
        vm.touch(id)
        screen = Screen.Detail
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Bg, Color(0xFFF3F7FB), Bg)))) {
        // 把兜底错误显示出来，点一下即可关闭，不阻断主流程。
        vm.errorText?.let { err ->
            androidx.compose.material3.Snackbar(
                modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                dismissAction = {
                    TextButton(onClick = { vm.clearError() }) { Text("关闭", color = Color.White) }
                },
            ) { Text(err) }
        }
        LockFlowHost(
            step = lockStep,
            onStep = { lockStep = it },
            onFinished = {
                if (afterUnlock != LockStep.None) {
                    lockStep = afterUnlock
                    afterUnlock = LockStep.None
                } else {
                    lockStep = LockStep.None
                }
            },
            onCancel = {
                // 从首次引导点「现在设一个」又返回时，别下次冷启动又弹一次引导
                if (!LockStore.isEnabled()) LockStore.markAskedSetup()
                lockStep = if (LockStore.isEnabled()) LockStep.Locked else LockStep.None
            },
            recoveryFresh = false,
        ) {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                if (screen.isTab) {
                    BottomBar(
                        current = screen,
                        onPick = {
                            if (!hasReadPermission()) requestPermission() else onPickImage()
                        },
                        onGo = { screen = it },
                    )
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).statusBarsPadding()) {
                when (screen) {
                    Screen.Home -> HomeScreen(
                        vm = vm,
                        onOpen = ::goDetail,
                        onPick = {
                            if (!hasReadPermission()) requestPermission() else onPickImage()
                        },
                        onVoice = onVoice,
                        onAll = { screen = Screen.All },
                        onKind = { k ->
                            if (k == Kind.BLUETOOTH || k == Kind.OTHER) screen = Screen.All
                            else { vm.submitQuery(""); screen = if (k == Kind.KEY) Screen.Category else Screen.All }
                        },
                        onPending = { screen = Screen.Review },
                        onSearch = { screen = Screen.Search },
                        onAdd = {
                            editorId = null; editorKind = Kind.KEY; screen = Screen.Editor
                        },
                    )
                    Screen.All -> AllScreen(vm, ::goDetail, onEdit = {
                        editorId = null; editorKind = Kind.KEY; screen = Screen.Editor
                    })
                    Screen.Category -> AllScreen(vm, ::goDetail, onlyKey = true)
                    Screen.Search -> SearchScreen(vm, ::goDetail)
                    Screen.Detail -> {
                        val id = detailId
                        if (id == null) screen = Screen.Home else DetailScreen(
                            vm, id,
                            onBack = { screen = detailBack },
                            onEdit = { item ->
                                editorId = item?.id
                                editorKind = item?.let { Kind.of(it.kind) } ?: Kind.KEY
                                screen = Screen.Editor
                            },
                        )
                    }
                    Screen.Editor -> EditorScreen(
                        vm, editorId, editorKind,
                        onDone = { id -> vm.clearRecognize(); screen = Screen.Home; goDetail(id) },
                        onCancel = { screen = Screen.Home; vm.clearRecognize() },
                    )
                    Screen.Recognizing -> RecognizingScreen(vm, onCancel = { vm.clearRecognize(); screen = Screen.Home })
                    Screen.Review -> ReviewScreen(vm, onDone = { vm.clearRecognize(); screen = Screen.Home })
                    Screen.Failed -> FailedScreen(
                        vm,
                        fromVoice = recognizeVoice,
                        onRetry = { vm.clearRecognize(); if (recognizeVoice) onVoice() else onPickImage() },
                        onManual = {
                            // 手动填必须开新条目，别带上次编辑过的 editorId 覆盖旧记录
                            vm.clearRecognize()
                            editorId = null; editorKind = Kind.KEY; screen = Screen.Editor
                        },
                        onPickLines = { screen = Screen.PickLines },
                    )
                    Screen.PickLines -> PickLinesScreen(
                        vm,
                        onBack = { screen = Screen.Failed },
                        onContinue = { screen = Screen.Review },
                    )
                    Screen.Sync -> SyncScreen(vm, onBack = { screen = Screen.Settings })
                    Screen.Settings -> SettingsScreen(
                        vm,
                        onSync = { screen = Screen.Sync },
                        onChangePin = {
                            if (LockStore.isEnabled()) { afterUnlock = LockStep.SetPin; lockStep = LockStep.Locked }
                            else lockStep = LockStep.SetPin
                        },
                        onBind2fa = {
                            if (LockStore.isEnabled()) { afterUnlock = LockStep.Bind2fa; lockStep = LockStep.Locked }
                            else lockStep = LockStep.Bind2fa
                        },
                        onRecovery = {
                            if (LockStore.isEnabled()) { afterUnlock = LockStep.Recovery; lockStep = LockStep.Locked }
                            else { /* 没设密码就没恢复码，提示由设置页文案解释 */ }
                        },
                        onTrash = { screen = Screen.Trash },
                        onBackup = { screen = Screen.Backup },
                        onClear = { screen = Screen.Clear },
                        onUpdate = { screen = Screen.Update },
                        onDevReset = onDevReset,
                    )
                    Screen.Trash -> TrashScreen(vm, onBack = { screen = Screen.Settings })
                    Screen.Backup -> BackupScreen(vm, onBack = { screen = Screen.Settings })
                    Screen.Clear -> ClearScreen(vm, onBack = { screen = Screen.Settings }, onDone = { screen = Screen.Home })
                    Screen.Update -> UpdateScreen(onBack = { screen = Screen.Settings })
                }
            }
        }
        } // LockFlowHost
        if (showOnboarding && lockStep == LockStep.None) {
            OnboardingOverlay(onDone = {
                showOnboarding = false
                LockStore.markOnboardingSeen()
                // 引导看完后，若还没问过设密码，接着弹密码设置框
                if (!LockStore.isEnabled() && !LockStore.askedSetup()) {
                    lockStep = LockStep.SetupPrompt
                }
            })
        }
    } // Box

    // 识别完成后自动跳到结果页
    LaunchedEffect(vm.recognizing, vm.recognizeError, screen) {
        if (screen == Screen.Recognizing && !vm.recognizing) {
            // 超时/异常/一条都没认出，都要落到失败页；只有真的认出了东西才去确认页
            screen = if (vm.recognizeError != null || vm.candidates.isEmpty()) Screen.Failed else Screen.Review
        }
    }
}

enum class Screen(val isTab: Boolean) {
    Home(true), All(true), Category(false), Search(false), Detail(false), Editor(false),
    Recognizing(false), Review(false), Failed(false), PickLines(false), Settings(true), Trash(false), Backup(false),
    Clear(false), Update(false), Sync(false)
}

// ---------------- 组件 ----------------

@Composable
fun BottomBar(current: Screen, onPick: () -> Unit, onGo: (Screen) -> Unit) {
    NavigationBar(containerColor = Color(0xF2FAFCFE), tonalElevation = 0.dp) {
        NavigationBarItem(
            selected = current == Screen.Home,
            onClick = { onGo(Screen.Home) },
            icon = { Icon(painterResource(R.drawable.ic_home), null) },
            label = { Text("首页") },
        )
        NavigationBarItem(
            selected = current == Screen.All,
            onClick = { onGo(Screen.All) },
            icon = { Icon(painterResource(R.drawable.ic_grid), null) },
            label = { Text("全部") },
        )
        NavigationBarItem(
            selected = false,
            onClick = onPick,
            icon = { Icon(painterResource(R.drawable.ic_scan), null) },
            label = { Text("截图识别") },
        )
        NavigationBarItem(
            selected = current == Screen.Settings,
            onClick = { onGo(Screen.Settings) },
            icon = { Icon(painterResource(R.drawable.ic_gear), null) },
            label = { Text("设置") },
        )
    }
}

@Composable
fun KeyValueRow(k: String, v: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(k, modifier = Modifier.width(88.dp), color = Muted, fontSize = 14.sp)
        Text(
            v,
            modifier = Modifier.weight(1f),
            fontSize = if (mono) 18.sp else 16.sp,
            fontWeight = if (mono) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
