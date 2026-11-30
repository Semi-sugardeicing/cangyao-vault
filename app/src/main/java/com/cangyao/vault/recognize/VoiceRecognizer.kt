package com.cangyao.vault.recognize

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * 语音输入：借系统自带的语音识别（很多手机支持离线引擎，不联网也能用）。
 * 我们只负责发一个 RecognizeIntent、把识别出来的文字取回来，
 * 不自己录音、不上传音频、不落盘——识别完即丢。
 */
object VoiceRecognizer {

    /** 构造「说一段」的 Intent。RESULT 走 ActivityResultContracts.StartActivityForResult。 */
    fun intent(ctx: Context): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString())
        putExtra(RecognizerIntent.EXTRA_PROMPT, "说出来，比如：我的淘宝密码是 123456")
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        // 有离线引擎时优先用离线，避免必须联网
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    /**
     * 设备上是否装有「可离线工作」的语音识别引擎，供调用方做诚实提示。
     *
     * Android 没有公开 API 能直接判断离线语言包是否已下载，因此这里用保守策略：
     * 1) 系统里必须有能处理 ACTION_RECOGNIZE_SPEECH 的活动；
     * 2) SpeechRecognizer 框架必须报告有识别引擎；
     * 3) 上述活动或已安装包里至少有一个已知的设备端离线引擎。
     * 任一环查不到就返回 false。本函数不发网络请求，也不启动识别。
     */
    fun hasOfflineEngine(ctx: Context): Boolean {
        val pm = ctx.packageManager
        val activities = pm.queryIntentActivities(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0
        )
        if (activities.isEmpty()) return false
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return false

        // 已知的设备端离线识别引擎；纯云端引擎（如 Google 语音搜索，离线包需另下且
        // 没有公开 API 可查）按保守口径不计入，避免误报「确定离线」。
        val offlineEnginePackages = listOf(
            "com.svox.pico",               // AOSP Pico 离线识别
            "com.iflytek.speechcloud",     // 讯飞离线
            "com.iflytek.inputmethod",
            "com.baidu.input",             // 百度离线
            "com.samsung.android.svoice",  // 三星离线
            "com.samsung.android.bixby.agent"
        )
        if (activities.any { info ->
                offlineEnginePackages.any { it == info.activityInfo.packageName }
            }) return true
        return offlineEnginePackages.any { pkg ->
            try {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0) != null
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    /** 从系统返回的 Intent 里取识别文字；取不到返回 null。 */
    fun result(data: Intent?): String? {
        val extras: Bundle = data?.extras ?: return null
        @Suppress("UNCHECKED_CAST")
        val results = extras.getStringArrayList(RecognizerIntent.EXTRA_RESULTS) as? List<String>
        return results?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
}
