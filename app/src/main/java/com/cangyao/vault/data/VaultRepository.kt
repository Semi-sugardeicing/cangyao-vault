package com.cangyao.vault.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore

class VaultRepository(private val ctx: Context) {

    private val dao get() = VaultDatabase.get(ctx).dao()

    fun observeAll(): Flow<List<VaultItem>> = dao.observeAll()
    fun observeByKind(kind: Kind): Flow<List<VaultItem>> = dao.observeByKind(kind.name)
    fun observeTrash(): Flow<List<VaultItem>> = dao.observeTrash()
    fun observeCount(): Flow<Int> = dao.observeCount()
    fun search(q: String): Flow<List<VaultItem>> = dao.search(q)

    suspend fun get(id: String): VaultItem? = dao.byId(id)

    suspend fun reveal(item: VaultItem): String = withContext(Dispatchers.IO) {
        Crypto.decryptField(item.secretCipher)
    }

    suspend fun save(
        existing: VaultItem?,
        kind: Kind,
        name: String,
        secret: String,
        fields: Map<String, String>,
        note: String,
        tags: List<String>,
        photoPath: String?,
        source: String = "MANUAL",
    ): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val id = existing?.id ?: java.util.UUID.randomUUID().toString()
        val json = JSONObject().apply { fields.forEach { (k, v) -> put(k, v) } }.toString()
        dao.upsert(
            VaultItem(
                id = id,
                kind = kind.name,
                name = name.ifBlank { "未命名" },
                secretCipher = Crypto.encryptField(secret),
                fieldsJson = json,
                note = note,
                tags = tags.joinToString(","),
                source = source,
                createdAt = existing?.createdAt ?: now,
                lastUsedAt = now,
                deletedAt = null,
                photoPath = photoPath,
            )
        )
        id
    }

    suspend fun touch(id: String) = dao.touch(id)

    suspend fun softDelete(id: String) = withContext(Dispatchers.IO) {
        dao.softDelete(id)
        PhotoStore.keep(ctx, id) // 原图跟着进回收站
    }

    suspend fun restore(id: String) = withContext(Dispatchers.IO) {
        dao.restore(id)
        PhotoStore.unkeep(ctx, id) // 原图从回收站挪回来
    }

    suspend fun hardDelete(item: VaultItem) = withContext(Dispatchers.IO) {
        dao.hardDelete(item.id)
        PhotoStore.delete(ctx, item.id)
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        dao.allTrashed().forEach { PhotoStore.delete(ctx, it.id) }
        dao.emptyTrash()
    }

    /**
     * 开发者「清空一切」：关库 + 清记录 + 删备份/原图/密钥/库文件。
     *
     * 顺序是安全关键：必须先 closeAndReset() 关掉并清空 Room 单例，让后续任何
     * 写入都无法落到旧句柄上（再写会重建一个全新的空库），然后再做清理。
     * 否则「dao.deleteAll() 在先、closeAndReset() 在后」的窗口里，用户新建的
     * 记录会被随后的关库 + 删库文件抹掉——不可恢复的数据丢失。
     *
     * Keystore 别名删除失败绝不吞：留在里面的旧密钥会让重置后的新数据复用旧
     * 口令/旧字段密钥，状态不干净，调用方有责任把失败显示出来。库文件删除
     * 本身失败可容忍（文件已经失去密钥，打不开，等同清空）。
     */
    suspend fun deleteEverything() = withContext(Dispatchers.IO) {
        // 1) 先关库并清空 Room 单例：这一步之后不再有可用的写句柄。
        //    任何在清库期间发起的新建都会落在之后重建的全新空库上，不会被抹掉。
        VaultDatabase.closeAndReset()

        // 2) 备份文件：filesDir/backups/*.vaultbak
        runCatching {
            File(ctx.filesDir, "backups").listFiles { f -> f.isFile && f.name.endsWith(".vaultbak") }
                ?.forEach { runCatching { it.delete() } }
        }

        // 3) Keystore：本 App 建的全部别名（含 LockStore 的锁密钥）。
        //    任一别名删除失败就抛，通知调用方重置没有干净完成。
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        listOf(
            "cangyao_db_key",
            "cangyao_field_key",
            "cangyao_backup_key",
            "cangyao_lock_hmac_key",
        ).forEach { alias -> ks.deleteEntry(alias) }

        // 4) 删库文件本体（关库之后才安全；删不掉也容忍，密钥已删，库已不可用）。
        //    不要再通过 dao.deleteAll() 清记录：那会重新打开刚清空的库，
        //    在 keystore 密钥删除后再建库反而留下一个带新口令的空库文件。
        val dbDir = ctx.getDatabasePath("vault.db").parentFile ?: ctx.filesDir
        listOf("vault.db", "vault.db-wal", "vault.db-shm").forEach { name ->
            runCatching {
                val f = File(dbDir, name)
                if (f.exists()) f.delete()
            }
        }

        // 5) 原图/临时图
        runCatching { PhotoStore.clearAll(ctx) }
    }

    /** 启动时清理：30 天前、超出 60 条 */
    suspend fun sweepTrash() = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        dao.expired(cutoff).forEach {
            dao.hardDelete(it.id)
            PhotoStore.delete(ctx, it.id)
        }
        val all = dao.allTrashed()
        if (all.size > 60) {
            all.take(all.size - 60).forEach {
                dao.hardDelete(it.id)
                PhotoStore.delete(ctx, it.id)
            }
        }
    }

    suspend fun fieldsOf(item: VaultItem): Map<String, String> = withContext(Dispatchers.Default) {
        runCatching {
            val o = JSONObject(item.fieldsJson)
            o.keys().asSequence().associateWith { o.optString(it) }
        }.getOrDefault(emptyMap())
    }
}
