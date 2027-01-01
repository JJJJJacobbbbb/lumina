package com.genui.learn.core.data

import com.genui.learn.core.llm.LlmProviderConfig
import com.genui.learn.core.llm.LlmProviderType
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

class ChatRepository(
    private val db: AppDatabase,
    val secureKeyStore: SecureKeyStore,
    val attachmentStore: AttachmentStore,
    val preferences: AppPreferences,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun observeConversations(query: String = ""): Flow<List<ConversationEntity>> =
        if (query.isBlank()) db.conversationDao().observeAll()
        else db.conversationDao().search(query.trim())

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        db.messageDao().observeByConversation(conversationId)

    fun observeProviders(): Flow<List<ProviderEntity>> = db.providerDao().observeAll()

    fun observeMemories(): Flow<List<UserMemoryEntity>> = db.userMemoryDao().observeAll()

    suspend fun listMemories(): List<UserMemoryEntity> = db.userMemoryDao().listAll()

    suspend fun addMemory(content: String): UserMemoryEntity? {
        val cleaned = content.trim().take(MAX_MEMORY_CHARS)
        if (cleaned.isEmpty()) return null
        val existing = db.userMemoryDao().listAll()
        if (existing.any { it.content.equals(cleaned, ignoreCase = true) }) {
            return existing.first { it.content.equals(cleaned, ignoreCase = true) }
        }
        val entity = UserMemoryEntity(
            id = UUID.randomUUID().toString(),
            content = cleaned,
            updatedAt = System.currentTimeMillis(),
        )
        db.userMemoryDao().upsert(entity)
        pruneMemoriesIfNeeded()
        return entity
    }

    suspend fun updateMemory(id: String, content: String): Boolean {
        val cleaned = content.trim().take(MAX_MEMORY_CHARS)
        if (cleaned.isEmpty()) return false
        db.userMemoryDao().upsert(
            UserMemoryEntity(
                id = id,
                content = cleaned,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return true
    }

    suspend fun deleteMemory(id: String) {
        db.userMemoryDao().deleteById(id)
    }

    suspend fun clearMemories() {
        db.userMemoryDao().deleteAll()
    }

    private suspend fun pruneMemoriesIfNeeded() {
        val all = db.userMemoryDao().listAll()
        if (all.size > MAX_MEMORIES) {
            all.drop(MAX_MEMORIES).forEach { stale ->
                db.userMemoryDao().deleteById(stale.id)
            }
        }
    }

    suspend fun getConversation(id: String): ConversationEntity? = db.conversationDao().getById(id)

    suspend fun updateConversationSummary(
        id: String,
        summaryText: String,
        summaryUpToMsgId: String?,
    ) {
        db.conversationDao().updateSummary(
            id = id,
            summaryText = summaryText.trim(),
            summaryUpToMsgId = summaryUpToMsgId,
            now = System.currentTimeMillis(),
        )
    }

    suspend fun createConversation(title: String = "新对话"): ConversationEntity {
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            createdAt = now,
            updatedAt = now,
        )
        db.conversationDao().upsert(entity)
        return entity
    }

    suspend fun deduplicateEmptyConversations(): ConversationEntity? {
        val empties = db.conversationDao().listEmptyConversations()
        if (empties.size > 1) {
            val now = System.currentTimeMillis()
            empties.drop(1).forEach { duplicate ->
                db.conversationDao().softDelete(duplicate.id, now)
            }
        }
        return empties.firstOrNull()
    }

    suspend fun getOrCreateEmptyConversation(title: String = "新对话"): ConversationEntity {
        val existing = deduplicateEmptyConversations()
        if (existing != null) {
            val now = System.currentTimeMillis()
            db.conversationDao().touch(existing.id, now)
            return existing.copy(updatedAt = now)
        }
        return createConversation(title)
    }

    suspend fun renameConversation(id: String, title: String) {
        db.conversationDao().rename(id, title.trim().ifBlank { "新对话" }, System.currentTimeMillis())
    }

    suspend fun deleteConversation(id: String) {
        val now = System.currentTimeMillis()
        val messages = db.messageDao().listByConversation(id)
        db.conversationDao().softDelete(id, now)
        db.messageDao().softDeleteByConversation(id, now)
        releaseAttachmentsIfUnused(collectAttachmentHashes(messages))
    }

    suspend fun listMessages(conversationId: String): List<MessageEntity> =
        db.messageDao().listByConversation(conversationId)

    suspend fun insertMessage(
        conversationId: String,
        role: String,
        content: String,
        attachmentHashes: List<String> = emptyList(),
        modelId: String? = null,
        status: String = "COMPLETED",
    ): MessageEntity {
        val now = System.currentTimeMillis()
        val entity = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = role,
            content = content,
            attachmentHashesJson = json.encodeToString(attachmentHashes),
            modelId = modelId,
            status = status,
            createdAt = now,
            updatedAt = now,
        )
        db.messageDao().upsert(entity)
        db.conversationDao().touch(conversationId, now)
        return entity
    }

    suspend fun updateStreamingMessage(
        id: String,
        content: String,
        reasoning: String,
        status: String,
        error: String? = null,
        promptTokens: Int = 0,
        completionTokens: Int = 0,
    ) {
        db.messageDao().updateStreaming(
            id = id,
            content = content,
            reasoning = reasoning,
            status = status,
            error = error,
            pTok = promptTokens,
            cTok = completionTokens,
            now = System.currentTimeMillis(),
        )
    }

    suspend fun softDeleteMessagesFrom(conversationId: String, fromCreatedAt: Long) {
        val now = System.currentTimeMillis()
        val messages = db.messageDao().listByConversation(conversationId).filter { it.createdAt >= fromCreatedAt }
        db.messageDao().softDeleteFrom(conversationId, fromCreatedAt, now)
        releaseAttachmentsIfUnused(collectAttachmentHashes(messages))
    }

    private fun collectAttachmentHashes(messages: List<MessageEntity>): Set<String> =
        messages.flatMapTo(HashSet()) { decodeAttachmentHashes(it.attachmentHashesJson) }

    private suspend fun releaseAttachmentsIfUnused(candidates: Set<String>) {
        if (candidates.isEmpty()) return
        val stillReferenced = db.messageDao().listActiveAttachmentHashesJson()
            .flatMapTo(HashSet()) { decodeAttachmentHashes(it) }
        candidates.filterNot { it in stillReferenced }
            .forEach { attachmentStore.deleteAttachment(it) }
    }

    suspend fun saveProvider(entity: ProviderEntity, apiKey: String) {
        db.providerDao().upsert(entity.copy(updatedAt = System.currentTimeMillis()))
        secureKeyStore.putApiKey(entity.id, apiKey)
    }

    suspend fun deleteProvider(id: String) {
        db.providerDao().softDelete(id, System.currentTimeMillis())
        secureKeyStore.deleteApiKey(id)
    }

    suspend fun buildRuntimeProviderConfig(
        providerId: String,
        modelOverride: String? = null,
        reasoningEffortOverride: String? = null,
    ): LlmProviderConfig? {
        val entity = db.providerDao().getById(providerId) ?: return null
        val apiKey = secureKeyStore.getApiKey(providerId)
        val extra = entity.extraParamsJson?.takeIf { it.isNotBlank() }?.let {
            try { json.parseToJsonElement(it) as? JsonObject } catch (_: Exception) { null }
        }
        return LlmProviderConfig(
            id = entity.id,
            name = entity.name,
            type = LlmProviderType.valueOf(entity.type),
            baseUrl = entity.baseUrl,
            apiKey = apiKey,
            model = modelOverride?.takeIf { it.isNotBlank() } ?: entity.defaultModel,
            temperature = entity.temperature,
            maxTokens = entity.maxTokens,
            reasoningEffort = reasoningEffortOverride?.takeIf { it.isNotBlank() } ?: entity.reasoningEffort,
            extraParams = extra,
        )
    }

    suspend fun getAttachments(hashes: List<String>): List<AttachmentEntity> {
        if (hashes.isEmpty()) return emptyList()
        val ephemeral = attachmentStore.getEphemeralAttachments(hashes)
        val foundHashes = ephemeral.mapTo(HashSet()) { it.sha256 }
        val missing = hashes.filterNot { it in foundHashes }
        val persisted = if (missing.isEmpty()) emptyList() else db.attachmentDao().getByHashes(missing)
        val byHash = (ephemeral + persisted).associateBy { it.sha256 }
        return hashes.mapNotNull { byHash[it] }
    }

    fun decodeAttachmentHashes(rawJson: String): List<String> = try {
        json.decodeFromString(rawJson)
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        const val MAX_MEMORIES = 30
        const val MAX_MEMORY_CHARS = 120
    }
}
