package com.cangyao.vault.recognize

import android.content.Context
import android.graphics.Bitmap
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

    suspend fun readLines(uri: Uri): List<String> = readBoxes(uri).map { it.text }

    /** 已经解码好的位图直接认。测试用，将来做「拍照去摩尔纹」的预处理也走这条。 */
    suspend fun readLines(bitmap: Bitmap): List<String> = readBoxes(bitmap).map { it.text }

    /** 带坐标的识别结果：配「标签 → 值」要靠位置，光有文字顺序不够。 */
    suspend fun readBoxes(uri: Uri): List<OcrLine> {
        val image = try {
            InputImage.fromFilePath(ctx, uri)
        } catch (e: Exception) {
            recognizer.close()
            throw e
        }
        return recognize(image)
    }

    suspend fun readBoxes(bitmap: Bitmap): List<OcrLine> = recognize(InputImage.fromBitmap(bitmap, 0))

    private suspend fun recognize(image: InputImage): List<OcrLine> = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { text ->
                val lines = text.textBlocks
                    .flatMap { it.lines }
                    .map { line ->
                        val b = line.boundingBox
                        OcrLine(
                            text = line.text.trim(),
                            left = b?.left ?: 0,
                            top = b?.top ?: 0,
                            right = b?.right ?: 0,
                            bottom = b?.bottom ?: 0,
                        )
                    }
                    .filter { it.text.isNotEmpty() }
                cont.resume(lines)
            }
            .addOnFailureListener { cont.resumeWithException(it) }
            // 每次识别都新建一个 Ocr，用完在 Task 真正结束（而不是协程被取消）时释放，
            // 避免把还在跑的识别器关掉。
            .addOnCompleteListener { runCatching { recognizer.close() } }
    }
}