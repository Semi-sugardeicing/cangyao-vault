package com.cangyao.vault.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * 检查更新。
 *
 * 藏钥只有这一处会联网，而且要用户**主动点**才发生：
 * 发一个 GET 到 GitHub 的 releases/latest，读版本号和更新说明，别的什么都不发。
 * 没有账号、没有设备号、没有使用统计，请求体是空的。
 */
object UpdateChecker {

    private const val API =
        "https://api.github.com/repos/Semi-sugardeicing/cangyao-vault/releases/latest"

    private const val REPO_PAGE = "https://github.com/Semi-sugardeicing/cangyao-vault/releases"

    data class Result(
        val current: String,
        val latest: String,
        val hasNew: Boolean,
        val notes: String,
        val pageUrl: String,
        val apkUrl: String?,
    )

    /** 应用自己声明的 versionName，比如 "1.2.0"。 */
    fun currentVersion(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    /** 比较 "1.2.0" / "v1.2.0" 这类版本号；b 比 a 新就返回 true。 */
    fun isNewer(latest: String, current: String): Boolean {
        // 带 -beta / +build 的一侧按「更旧」处理，避免 1.3.0-beta 被判得比 1.3.0 新
        val lp = isPre(latest)
        val cp = isPre(current)
        if (lp != cp) return cp
        val a = nums(current)
        val b = nums(latest)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (y != x) return y > x
        }
        return false
    }

    private fun isPre(v: String): Boolean {
        val t = v.trim().removePrefix("v").removePrefix("V")
        return t.contains('-') || t.contains('+')
    }

    private fun nums(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.')
            .map { s -> s.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /**
     * 只在用户点「检查更新」时调用（设置页 → 关于）。
     * 任何失败都转成中文说明抛给界面，不静默吞掉。
     */
    suspend fun check(ctx: Context): Result = withContext(Dispatchers.IO) {
        val current = currentVersion(ctx)
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 12_000
            useCaches = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "cangyao-android-update-check")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val code = conn.responseCode
            if (code == 404) {
                throw IOException("这个版本还没发布到 GitHub")
            }
            if (code == 403 || code == 429) {
                throw IOException("问得太频繁了，过一会儿再看")
            }
            if (code !in 200..299) {
                throw IOException("GitHub 回了 $code")
            }
            val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val o = JSONObject(text)
            val latest = (o.optString("tag_name").ifBlank {
                o.optString("name")
            }).ifBlank { throw IOException("没读到版本号") }
            val notes = o.optString("body")
                .lineSequence()
                .take(12)
                .joinToString("\n")
                .trim()
            val page = o.optString("html_url").ifBlank { REPO_PAGE }
            val apk = o.optJSONArray("assets")
                ?.let { arr ->
                    (0 until arr.length())
                        .mapNotNull { arr.optJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".apk", true) }
                        ?.optString("browser_download_url")
                        ?.ifBlank { null }
                }
            Result(
                current = current,
                latest = latest,
                hasNew = isNewer(latest, current),
                notes = notes,
                pageUrl = page,
                apkUrl = apk,
            )
        } catch (e: UnknownHostException) {
            throw IOException("连不上 GitHub，可能没有网络", e)
        } catch (e: SocketTimeoutException) {
            throw IOException("等太久了，网络可能不稳", e)
        } finally {
            conn.disconnect()
        }
    }
}
