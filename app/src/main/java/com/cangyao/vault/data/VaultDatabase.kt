package com.cangyao.vault.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

enum class Kind(val label: String) {
    WIFI("WiFi"), KEY("密钥"), ACCOUNT("账号"), BLUETOOTH("蓝牙"), OTHER("其他");

    companion object {
        fun of(v: String): Kind = entries.firstOrNull { it.name == v } ?: OTHER
    }
}

@Entity(tableName = "items")
data class VaultItem(
    @PrimaryKey val id: String,
    val kind: String,
    val name: String,
    val secretCipher: ByteArray,
    val fieldsJson: String = "{}",
    val note: String = "",
    val tags: String = "",
    val source: String = "MANUAL",
    val createdAt: Long,
    val lastUsedAt: Long,
    val deletedAt: Long? = null,
    val photoPath: String? = null,
) {
    override fun equals(other: Any?): Boolean = other is VaultItem && other.id == id
    override fun hashCode(): Int = id.hashCode()
}

@Dao
interface VaultDao {
    @Query("SELECT * FROM items WHERE deletedAt IS NULL ORDER BY lastUsedAt DESC")
    fun observeAll(): Flow<List<VaultItem>>

    @Query("SELECT * FROM items WHERE deletedAt IS NULL AND kind = :kind ORDER BY lastUsedAt DESC")
    fun observeByKind(kind: String): Flow<List<VaultItem>>

    /** 搜索永远不带 secretCipher —— 明文不参与检索 */
    @Query(
        "SELECT * FROM items WHERE deletedAt IS NULL AND (" +
            "name LIKE '%' || :q || '%' OR fieldsJson LIKE '%' || :q || '%' OR " +
            "note LIKE '%' || :q || '%' OR tags LIKE '%' || :q || '%') " +
            "ORDER BY lastUsedAt DESC"
    )
    fun search(q: String): Flow<List<VaultItem>>

    @Query("SELECT * FROM items WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): VaultItem?

    @Query("SELECT * FROM items WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrash(): Flow<List<VaultItem>>

    @Query("SELECT COUNT(*) FROM items WHERE deletedAt IS NULL")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: VaultItem)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<VaultItem>)

    @Query("UPDATE items SET deletedAt = :at WHERE id = :id")
    suspend fun softDelete(id: String, at: Long = System.currentTimeMillis())

    @Query("UPDATE items SET deletedAt = NULL WHERE id = :id")
    suspend fun restore(id: String)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun hardDelete(id: String)

    @Query("DELETE FROM items WHERE deletedAt IS NOT NULL")
    suspend fun emptyTrash()

    @Query("DELETE FROM items")
    suspend fun deleteAll()

    @Query("UPDATE items SET lastUsedAt = :at WHERE id = :id")
    suspend fun touch(id: String, at: Long = System.currentTimeMillis())

    @Query("SELECT * FROM items WHERE deletedAt IS NOT NULL AND deletedAt < :before")
    suspend fun expired(before: Long): List<VaultItem>

    @Query("SELECT * FROM items WHERE deletedAt IS NOT NULL ORDER BY deletedAt ASC")
    suspend fun allTrashed(): List<VaultItem>

    @Query("SELECT * FROM items")
    suspend fun allForBackup(): List<VaultItem>
}

@Database(entities = [VaultItem::class], version = 1, exportSchema = false)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun dao(): VaultDao

    companion object {
        @Volatile private var inst: VaultDatabase? = null

        fun get(context: android.content.Context): VaultDatabase = inst ?: synchronized(this) {
            inst ?: open(context).also { inst = it }
        }

        /**
         * 彻底关掉并清空单例。开发者「一键重置」删除数据库文件和 Keystore 密钥后必须调用，
         * 否则缓存的旧句柄会用已删除的密钥口令重建库，导致下次冷启动打不开。
         */
        fun closeAndReset() = synchronized(this) {
            inst?.close()
            inst = null
        }

        private fun open(context: android.content.Context): VaultDatabase {
            // P0 冷启动黑屏：Keystore 密钥失效（KeyStoreException INVALIDATED）或 Room 构建失败时，
            // 原样冒泡到底层会黑屏且无任何提示。这里统一转成带明确中文原因的 IllegalStateException，
            // 调用方（ViewModel 的 CoroutineExceptionHandler / Activity）可据此展示可读提示。
            return runCatching {
                val passphrase = Crypto.dbPassphrase()
                val factory = net.sqlcipher.database.SupportFactory(passphrase)
                androidx.room.Room.databaseBuilder(context, VaultDatabase::class.java, "vault.db")
                    .openHelperFactory(factory)
                    .fallbackToDestructiveMigration()
                    .build()
            }.getOrElse { e ->
                throw IllegalStateException(
                    "本机安全密钥已失效，无法打开记录。可以在设置里连点版本号 7 次进开发者模式，点「清空一切」重新开始（会丢数据）",
                    e,
                )
            }
        }
    }
}
