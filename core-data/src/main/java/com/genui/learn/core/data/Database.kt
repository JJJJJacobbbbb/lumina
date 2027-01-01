package com.genui.learn.core.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val providerId: String? = null,
    val modelId: String? = null,
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null, // Tombstone reserved for future incremental sync
    val summaryText: String = "",
    val summaryUpToMsgId: String? = null,
)

@Entity(
    tableName = "messages",
    indices = [Index("conversationId"), Index("createdAt")],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String, // USER | ASSISTANT | SYSTEM
    val content: String,
    val reasoning: String = "",
    val attachmentHashesJson: String = "[]",
    val modelId: String? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val status: String = "COMPLETED", // STREAMING | COMPLETED | STOPPED | ERROR
    val errorMessage: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null, // Tombstone reserved for future incremental sync
)

@Entity(tableName = "attachments")
data class AttachmentEntity(
    @PrimaryKey val sha256: String,
    val mimeType: String,
    val localPath: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val createdAt: Long,
)

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String, // OPENAI | OPENAI_COMPATIBLE | ANTHROPIC | GEMINI
    val baseUrl: String,
    val modelsCsv: String,
    val defaultModel: String,
    val temperature: Double = 0.7,
    val maxTokens: Int? = null,
    val reasoningEffort: String? = null,
    val extraParamsJson: String? = null,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Entity(tableName = "user_memories")
data class UserMemoryEntity(
    @PrimaryKey val id: String,
    val content: String,
    val updatedAt: Long,
)

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE deletedAt IS NULL ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE deletedAt IS NULL AND title LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    fun search(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id AND deletedAt IS NULL LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Query(
        "SELECT c.* FROM conversations c " +
            "WHERE c.deletedAt IS NULL " +
            "AND NOT EXISTS (SELECT 1 FROM messages m WHERE m.conversationId = c.id AND m.deletedAt IS NULL) " +
            "ORDER BY c.updatedAt DESC",
    )
    suspend fun listEmptyConversations(): List<ConversationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, title: String, now: Long)

    @Query("UPDATE conversations SET summaryText = :summaryText, summaryUpToMsgId = :summaryUpToMsgId, updatedAt = :now WHERE id = :id")
    suspend fun updateSummary(id: String, summaryText: String, summaryUpToMsgId: String?, now: Long)

    @Query("UPDATE conversations SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: String, now: Long)

    @Query("UPDATE conversations SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL ORDER BY createdAt ASC")
    fun observeByConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL ORDER BY createdAt ASC")
    suspend fun listByConversation(conversationId: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MessageEntity)

    @Query("UPDATE messages SET content = :content, reasoning = :reasoning, status = :status, errorMessage = :error, promptTokens = :pTok, completionTokens = :cTok, updatedAt = :now WHERE id = :id")
    suspend fun updateStreaming(
        id: String,
        content: String,
        reasoning: String,
        status: String,
        error: String?,
        pTok: Int,
        cTok: Int,
        now: Long,
    )

    @Query("UPDATE messages SET deletedAt = :now, updatedAt = :now WHERE conversationId = :conversationId AND createdAt >= :fromCreatedAt")
    suspend fun softDeleteFrom(conversationId: String, fromCreatedAt: Long, now: Long)

    @Query("UPDATE messages SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("UPDATE messages SET deletedAt = :now, updatedAt = :now WHERE conversationId = :conversationId AND deletedAt IS NULL")
    suspend fun softDeleteByConversation(conversationId: String, now: Long)

    @Query("SELECT attachmentHashesJson FROM messages WHERE deletedAt IS NULL AND attachmentHashesJson != '[]'")
    suspend fun listActiveAttachmentHashesJson(): List<String>
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE sha256 = :hash LIMIT 1")
    suspend fun getByHash(hash: String): AttachmentEntity?

    @Query("SELECT * FROM attachments WHERE sha256 IN (:hashes)")
    suspend fun getByHashes(hashes: List<String>): List<AttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: AttachmentEntity)

    @Query("DELETE FROM attachments WHERE sha256 = :hash")
    suspend fun deleteByHash(hash: String)
}

@Dao
interface ProviderDao {
    @Query("SELECT * FROM providers WHERE deletedAt IS NULL ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers WHERE id = :id AND deletedAt IS NULL LIMIT 1")
    suspend fun getById(id: String): ProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProviderEntity)

    @Query("UPDATE providers SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)
}

@Dao
interface UserMemoryDao {
    @Query("SELECT * FROM user_memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<UserMemoryEntity>>

    @Query("SELECT * FROM user_memories ORDER BY updatedAt DESC")
    suspend fun listAll(): List<UserMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserMemoryEntity)

    @Query("DELETE FROM user_memories WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM user_memories")
    suspend fun deleteAll()
}

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        ProviderEntity::class,
        UserMemoryEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun providerDao(): ProviderDao
    abstract fun userMemoryDao(): UserMemoryDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN summaryText TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversations ADD COLUMN summaryUpToMsgId TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `user_memories` (" +
                        "`id` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
            }
        }

        fun create(context: Context): AppDatabase = Room.databaseBuilder(
            context.applicationContext,
            AppDatabase::class.java,
            "lumina_learn.db",
        ).addMigrations(MIGRATION_2_3)
            .fallbackToDestructiveMigration()
            .build()
    }
}
