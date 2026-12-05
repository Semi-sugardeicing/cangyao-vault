package com.cangyao.vault.recognize

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 离线中文认字，ML Kit，不联网。 */
class Ocr(private val ctx: Context) {

    private val recognizer =
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())

    suspend fun readLines(uri: Uri): List<String> = suspendCancellableCoroutine { cont ->
        val image = try {
            InputImage.fromFilePath(ctx, uri)
        } catch (e: Exception) {
            cont.resumeWithException(e)
            return@suspendCancellableCoroutine
        }
        recognizer.process(image)
            .addOnSuccessListener { text ->
                val lines = text.textBlocks
                    .flatMap { it.lines }
                    .map { it.text.trim() }
                    .filter { it.isNotEmpty() }
                cont.resume(lines)
            }
            .addOnFailureListener { cont.resumeWithException(it) }
            // 每次识别都新建一个 Ocr，用完在 Task 真正结束（而不是协程被取消）时释放，
            // 避免把还在跑的识别器关掉。
            .addOnCompleteListener { runCatching { recognizer.close() } }
    }
}
