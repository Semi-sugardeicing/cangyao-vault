package com.cangyao.vault.data

import android.content.Context
import java.io.File

/**
 * 原图都放 App 私有目录：filesDir/photos/{id}.jpg
 * 识别时的临时图放 cacheDir/ocr/，用完即删。
 */
object PhotoStore {

    fun dir(ctx: Context): File = File(ctx.filesDir, "photos").apply { if (!exists()) mkdirs() }

    fun tmpDir(ctx: Context): File = File(ctx.cacheDir, "ocr").apply { if (!exists()) mkdirs() }

    fun fileOf(ctx: Context, id: String): File = File(dir(ctx), "$id.jpg")

    fun save(ctx: Context, id: String, src: File): String? = runCatching {
        val dst = fileOf(ctx, id)
        src.copyTo(dst, overwrite = true)
        dst.absolutePath
    }.getOrNull()

    /** 删除记录时把图挪到回收站目录，恢复时再挪回来 */
    fun keep(ctx: Context, id: String) {
        val f = fileOf(ctx, id)
        if (f.exists()) f.renameTo(File(dir(ctx), "$id.trash"))
    }

    fun unkeep(ctx: Context, id: String) {
        val f = File(dir(ctx), "$id.trash")
        if (f.exists()) f.renameTo(fileOf(ctx, id))
    }

    fun delete(ctx: Context, id: String) {
        fileOf(ctx, id).delete()
        File(dir(ctx), "$id.trash").delete()
    }

    fun clearAll(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
        tmpDir(ctx).listFiles()?.forEach { it.delete() }
    }

    fun sweepTmp(ctx: Context) {
        tmpDir(ctx).listFiles()?.forEach { it.delete() }
    }
}
