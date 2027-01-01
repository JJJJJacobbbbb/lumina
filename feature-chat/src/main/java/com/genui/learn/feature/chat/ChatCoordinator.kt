package com.genui.learn.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import com.genui.learn.core.data.*
import com.genui.learn.core.genui.GenUiStateStore
import com.genui.learn.core.genui.GenUiSystemPrompt
import com.genui.learn.core.llm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class ChatCoordinator(
    val repository: ChatRepository,
    private val llmRouter: LlmProvider = LlmRouter(),
    private val onGenerationActiveChanged: (Boolean) -> Unit = {},
    private val isAppInForeground: StateFlow<Boolean> = MutableStateFlow(true),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json { ignoreUnknownKeys = true }
    val genUiStateStore = GenUiStateStore()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    // Pure in-memory Temporary Chat state (never persisted to Room, never reads/writes memories)
    private val _isTemporaryChat = MutableStateFlow(false)
    val isTemporaryChat: StateFlow<Boolean> = _isTemporaryChat.asStateFlow()

    private val _tempSessionId = MutableStateFlow("temp_${UUID.randomUUID()}")
    private val _tempMessages = MutableStateFlow<List<MessageEntity>>(emptyList())
    private val _tempSummaryText = MutableStateFlow("")
    private val _tempSummaryUpToMsgId = MutableStateFlow<String?>(null)

    val activeSessionId: StateFlow<String?> = combine(
        _isTemporaryChat,
        _tempSessionId,
        _activeConversationId,
    ) { isTemp, tempId, convId ->
        if (isTemp) tempId else convId
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val _pendingAttachments = MutableStateFlow<List<AttachmentEntity>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachmentEntity>> = _pendingAttachments.asStateFlow()

    private val _pendingFiles = MutableStateFlow<List<PendingFileAttachment>>(emptyList())
    val pendingFiles: StateFlow<List<PendingFileAttachment>> = _pendingFiles.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _isCompacting = MutableStateFlow(false)
    val isCompacting: StateFlow<Boolean> = _isCompacting.asStateFlow()

    private val _errorBanner = MutableStateFlow<String?>(null)
    val errorBanner: StateFlow<String?> = _errorBanner.asStateFlow()

    private val _searchingMessageId = MutableStateFlow<String?>(null)
    val searchingMessageId: StateFlow<String?> = _searchingMessageId.asStateFlow()

    private val _webSourcesByMessage = MutableStateFlow<Map<String, List<WebSearchResult>>>(emptyMap())
    val webSourcesByMessage: StateFlow<Map<String, List<WebSearchResult>>> = _webSourcesByMessage.asStateFlow()

    private val _cacheUsageByMessage = MutableStateFlow<Map<String, TokenUsage>>(emptyMap())
    val cacheUsageByMessage: StateFlow<Map<String, TokenUsage>> = _cacheUsageByMessage.asStateFlow()

    // Preserves byte-identical web-search context on prior user turns within the active session
    // so multi-turn follow-ups stay KV-cache prefix aligned without bloating Room DB.
    private val webSearchContextByUserMsgId = java.util.concurrent.ConcurrentHashMap<String, String>()

    val settings: StateFlow<UserSettings> = repository.preferences.settingsFlow
        .stateIn(scope, SharingStarted.Eagerly, UserSettings())

    val providers: StateFlow<List<ProviderEntity>> = repository.observeProviders()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val userMemories: StateFlow<List<UserMemoryEntity>> = repository.observeMemories()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val conversations: StateFlow<List<ConversationEntity>> = _searchQuery
        .flatMapLatest { q -> repository.observeConversations(q) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val activeConversationSummary: StateFlow<String> = combine(
        _isTemporaryChat,
        _tempSummaryText,
        _activeConversationId,
        conversations,
    ) { isTemp, tempSummary, convId, convList ->
        if (isTemp) {
            tempSummary
        } else {
            convList.firstOrNull { it.id == convId }?.summaryText.orEmpty()
        }
    }.stateIn(scope, SharingStarted.Eagerly, "")

    private data class StreamingPatch(
        val messageId: String,
        val content: String,
        val reasoning: String,
        val promptTokens: Int,
        val completionTokens: Int,
    )

    private val _streamingPatch = MutableStateFlow<StreamingPatch?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = combine(
        _isTemporaryChat.flatMapLatest { isTemp ->
            if (isTemp) {
                _tempMessages
            } else {
                _activeConversationId.flatMapLatest { id ->
                    if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
                }
            }
        },
        _streamingPatch,
    ) { list, patch ->
        if (patch == null) {
            list
        } else {
            list.map { m ->
                if (m.id == patch.messageId) {
                    m.copy(
                        content = patch.content,
                        reasoning = patch.reasoning,
                        status = "STREAMING",
                        promptTokens = patch.promptTokens,
                        completionTokens = patch.completionTokens,
                    )
                } else {
                    m
                }
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val activeContextTokens: StateFlow<Int> = messages
        .map { list -> list.lastOrNull { it.role == "ASSISTANT" && it.promptTokens > 0 }?.promptTokens ?: 0 }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    private var streamJob: Job? = null
    private var compactJob: Job? = null
    private val conversationMutex = Mutex()
    private val compactMutex = Mutex()
    private val memoryMutex = Mutex()
    private val turnsSinceMemoryExtract = java.util.concurrent.ConcurrentHashMap<String, Int>()

    init {
        scope.launch {
            conversationMutex.withLock {
                repository.deduplicateEmptyConversations()
                val list = repository.observeConversations().first()
                if (list.isNotEmpty() && _activeConversationId.value == null) {
                    _activeConversationId.value = list.first().id
                }
            }
        }
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun clearError() {
        _errorBanner.value = null
    }

    fun enterTemporaryChat() {
        val leavingConvId = if (!_isTemporaryChat.value) _activeConversationId.value else null
        if (leavingConvId != null) {
            scheduleMemoryExtractionIfNeeded(leavingConvId, minTurns = 2)
        }
        stopGeneration()
        compactJob?.cancel()
        _isCompacting.value = false
        _errorBanner.value = null
        _pendingAttachments.value = emptyList()
        _pendingFiles.value = emptyList()
        _tempMessages.value = emptyList()
        _tempSummaryText.value = ""
        _tempSummaryUpToMsgId.value = null
        _tempSessionId.value = "temp_${UUID.randomUUID()}"
        _isTemporaryChat.value = true
        scope.launch(Dispatchers.IO) {
            runCatching { repository.attachmentStore.clearEphemeralAttachments() }
        }
    }

    fun exitTemporaryChat() {
        if (!_isTemporaryChat.value) return
        stopGeneration()
        compactJob?.cancel()
        _isCompacting.value = false
        _errorBanner.value = null
        val oldTempIds = _tempMessages.value.map { it.id }
        oldTempIds.forEach { webSearchContextByUserMsgId.remove(it) }
        _tempMessages.value = emptyList()
        _tempSummaryText.value = ""
        _tempSummaryUpToMsgId.value = null
        _pendingAttachments.value = emptyList()
        _pendingFiles.value = emptyList()
        _isTemporaryChat.value = false
        scope.launch(Dispatchers.IO) {
            runCatching { repository.attachmentStore.clearEphemeralAttachments() }
        }
    }

    fun toggleTemporaryChat() {
        if (_isTemporaryChat.value) exitTemporaryChat() else enterTemporaryChat()
    }

    fun selectConversation(id: String) {
        val leavingConvId = if (!_isTemporaryChat.value && _activeConversationId.value != id) {
            _activeConversationId.value
        } else {
            null
        }
        if (_isTemporaryChat.value) {
            exitTemporaryChat()
        }
        if (leavingConvId != null) {
            scheduleMemoryExtractionIfNeeded(leavingConvId, minTurns = 2)
        }
        if (_activeConversationId.value != id) {
            stopGeneration()
            _activeConversationId.value = id
        }
    }

    fun newConversation() {
        val leavingConvId = if (!_isTemporaryChat.value) _activeConversationId.value else null
        if (_isTemporaryChat.value) {
            exitTemporaryChat()
        }
        if (leavingConvId != null) {
            scheduleMemoryExtractionIfNeeded(leavingConvId, minTurns = 2)
        }
        stopGeneration()
        scope.launch {
            conversationMutex.withLock {
                val conv = repository.getOrCreateEmptyConversation("新对话")
                _activeConversationId.value = conv.id
                _pendingAttachments.value = emptyList()
                _pendingFiles.value = emptyList()
            }
        }
    }

    fun renameConversation(id: String, title: String) {
        scope.launch { repository.renameConversation(id, title) }
    }

    fun deleteConversation(id: String) {
        scope.launch {
            repository.deleteConversation(id)
            if (_activeConversationId.value == id) {
                val remaining = conversations.value.filter { it.id != id }
                _activeConversationId.value = remaining.firstOrNull()?.id
            }
        }
    }

    fun addImageUri(uri: Uri) {
        val ephemeral = _isTemporaryChat.value
        scope.launch {
            val att = runCatching { repository.attachmentStore.saveFromUri(uri, ephemeral = ephemeral) }.getOrNull()
            if (att == null) {
                _errorBanner.value = "图片读取失败，请重试或换一张图片"
                return@launch
            }
            if (_pendingAttachments.value.none { it.sha256 == att.sha256 }) {
                _pendingAttachments.value = _pendingAttachments.value + att
            }
        }
    }

    fun addBitmapAttachment(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val ephemeral = _isTemporaryChat.value
        scope.launch {
            val att = runCatching { repository.attachmentStore.saveBitmap(bitmap, ephemeral = ephemeral) }.getOrNull() ?: return@launch
            if (_pendingAttachments.value.none { it.sha256 == att.sha256 }) {
                _pendingAttachments.value = _pendingAttachments.value + att
            }
        }
    }

    fun removePendingAttachment(sha256: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.sha256 == sha256 }
    }

    fun removePendingFile(id: String) {
        _pendingFiles.value = _pendingFiles.value.filterNot { it.id == id }
    }

    fun addDocumentUri(context: Context, uri: Uri) {
        scope.launch {
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (mime.startsWith("image/")) {
                addImageUri(uri)
                return@launch
            }
            val parsed = withContext(Dispatchers.IO) { parseDocument(context, uri) }
            when (parsed) {
                is DocumentParse.Text -> {
                    if (_pendingFiles.value.none { it.id == parsed.attachment.id }) {
                        _pendingFiles.value = _pendingFiles.value + parsed.attachment
                    }
                }
                is DocumentParse.Unreadable ->
                    Toast.makeText(context, "无法读取该文件", Toast.LENGTH_SHORT).show()
                is DocumentParse.UnsupportedBinary -> Toast.makeText(
                    context,
                    "暂支持文本/代码/PDF 与图片（${parsed.name} 为二进制文件）",
                    Toast.LENGTH_SHORT,
                ).show()
                is DocumentParse.Empty -> Toast.makeText(
                    context,
                    "${parsed.name} 未能提取到可读文本（可能是扫描版 ${parsed.kind}）",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun parseDocument(context: Context, uri: Uri): DocumentParse {
        val name = runCatching {
            var value = "未命名文件"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { value = it }
                }
            }
            value
        }.getOrDefault("未命名文件")

        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(8192)
                val out = java.io.ByteArrayOutputStream()
                while (out.size() < MAX_DOCUMENT_BYTES) {
                    val remain = MAX_DOCUMENT_BYTES - out.size()
                    val n = input.read(buffer, 0, minOf(buffer.size, remain))
                    if (n <= 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return DocumentParse.Unreadable(name)
        if (bytes.isEmpty()) return DocumentParse.Unreadable(name)

        if (PdfTextExtractor.isPdf(bytes)) {
            val text = runCatching { PdfTextExtractor.extract(bytes) }.getOrNull().orEmpty().trim()
            if (text.isEmpty()) return DocumentParse.Empty(name, "PDF")
            return DocumentParse.Text(buildFileAttachment(uri, name, text, bytes.size))
        }

        val text = decodeDocumentText(bytes) ?: return DocumentParse.UnsupportedBinary(name)
        if (text.isBlank()) return DocumentParse.Empty(name, "文件")
        return DocumentParse.Text(buildFileAttachment(uri, name, text, bytes.size))
    }

    private fun buildFileAttachment(uri: Uri, name: String, text: String, size: Int) =
        PendingFileAttachment(
            id = "${uri.hashCode()}_${System.currentTimeMillis()}",
            displayName = name,
            contentText = text.take(MAX_DOCUMENT_TEXT_CHARS),
            sizeBytes = size.toLong(),
        )

    /** Decodes UTF-8 text, or returns null when the payload is clearly binary / not UTF-8. */
    private fun decodeDocumentText(bytes: ByteArray): String? {
        val sample = minOf(bytes.size, 8192)
        var control = 0
        for (i in 0 until sample) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return null
            if (b < 0x09 || b in 0x0E..0x1F) control++
        }
        if (control * 100 > sample * 5) return null
        val text = bytes.toString(Charsets.UTF_8)
        val replacements = text.count { it == '\uFFFD' }
        if (replacements * 50 > text.length.coerceAtLeast(1)) return null
        return text
    }

    fun switchModel(providerId: String, model: String) {
        scope.launch { repository.preferences.setActiveModel(providerId, model) }
    }

    fun setReasoningEffort(effort: String?) {
        scope.launch { repository.preferences.setReasoningEffort(effort) }
    }

    fun setThemeMode(mode: String) {
        scope.launch { repository.preferences.setThemeMode(mode) }
    }

    fun setFontScale(scale: Float) {
        scope.launch { repository.preferences.setFontScale(scale) }
    }

    fun setCustomSystemPrompt(prompt: String) {
        scope.launch { repository.preferences.setCustomSystemPrompt(prompt) }
    }

    fun setContextCompactEnabled(enabled: Boolean) {
        scope.launch { repository.preferences.setContextCompactEnabled(enabled) }
    }

    fun setContextCompactThreshold(threshold: Int) {
        scope.launch { repository.preferences.setContextCompactThreshold(threshold) }
    }

    fun setLongTermMemoryEnabled(enabled: Boolean) {
        scope.launch { repository.preferences.setLongTermMemoryEnabled(enabled) }
    }

    fun addUserMemory(content: String) {
        scope.launch { repository.addMemory(content) }
    }

    fun updateUserMemory(id: String, content: String) {
        scope.launch { repository.updateMemory(id, content) }
    }

    fun deleteUserMemory(id: String) {
        scope.launch { repository.deleteMemory(id) }
    }

    fun clearUserMemories() {
        scope.launch { repository.clearMemories() }
    }

    fun setWebSearchMode(mode: String) {
        scope.launch { repository.preferences.setWebSearchMode(mode) }
    }

    fun setWebSearchProvider(provider: String) {
        scope.launch { repository.preferences.setWebSearchProvider(provider) }
    }

    fun setWebSearchBaseUrl(url: String) {
        scope.launch { repository.preferences.setWebSearchBaseUrl(url) }
    }

    fun getWebSearchApiKey(provider: WebSearchProvider): String =
        repository.secureKeyStore.getApiKey("web_search_${provider.wireValue}")

    fun saveWebSearchApiKey(provider: WebSearchProvider, apiKey: String) {
        repository.secureKeyStore.putApiKey("web_search_${provider.wireValue}", apiKey.trim())
    }

    suspend fun testWebSearch(
        provider: WebSearchProvider,
        apiKey: String,
        customBaseUrl: String,
    ): Result<List<WebSearchResult>> {
        val config = WebSearchConfig(
            mode = WebSearchMode.ALWAYS,
            provider = provider,
            apiKey = apiKey.trim(),
            customBaseUrl = customBaseUrl.trim(),
            maxResults = 3,
        )
        return WebSearchClient.search("Android Kotlin latest", config)
    }

    fun saveProvider(entity: ProviderEntity, apiKey: String) {
        scope.launch {
            repository.saveProvider(entity, apiKey)
            if (settings.value.activeProviderId == null) {
                repository.preferences.setActiveModel(entity.id, entity.defaultModel)
            }
        }
    }

    fun deleteProvider(id: String) {
        scope.launch {
            repository.deleteProvider(id)
            if (settings.value.activeProviderId == id) {
                val fallback = providers.value.firstOrNull { it.id != id }
                if (fallback != null) {
                    repository.preferences.setActiveModel(fallback.id, fallback.defaultModel)
                } else {
                    repository.preferences.clearActiveModel()
                }
            }
        }
    }

    fun stopGeneration() {
        streamJob?.cancel()
        streamJob = null
        if (_isGenerating.value) {
            _isGenerating.value = false
            onGenerationActiveChanged(false)
        }
    }

    fun compactActiveConversation() {
        if (_isGenerating.value || _isCompacting.value) return
        val isTemp = _isTemporaryChat.value
        val convId = if (isTemp) _tempSessionId.value else _activeConversationId.value ?: return
        compactJob?.cancel()
        compactJob = scope.launch {
            compactConversationInternal(convId, isTemp = isTemp, manual = true)
        }
    }

    fun sendMessage(rawText: String) {
        val userText = rawText.trim()
        val attachments = _pendingAttachments.value
        val files = _pendingFiles.value
        if (userText.isEmpty() && attachments.isEmpty() && files.isEmpty()) return

        val combinedText = buildString {
            if (files.isNotEmpty()) {
                files.forEach { f ->
                    val fence = fileFenceFor(f.contentText)
                    append(FILE_HEADER_PREFIX).append(f.displayName).append("]\n")
                    append(fence).append('\n')
                    append(f.contentText).append('\n')
                    append(fence).append("\n\n")
                }
            }
            append(userText)
        }.trim()

        val titleHint = userText.ifBlank { files.firstOrNull()?.displayName ?: "图片提问" }
        val isTemp = _isTemporaryChat.value

        scope.launch {
            if (isTemp) {
                val tempId = _tempSessionId.value
                val now = System.currentTimeMillis()
                val userEntity = MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = tempId,
                    role = "USER",
                    content = combinedText,
                    attachmentHashesJson = json.encodeToString(attachments.map { it.sha256 }),
                    status = "COMPLETED",
                    createdAt = now,
                    updatedAt = now,
                )
                _tempMessages.value = _tempMessages.value + userEntity
                _pendingAttachments.value = emptyList()
                _pendingFiles.value = emptyList()
                triggerAssistantResponse(tempId, isTemp = true)
            } else {
                val convId = conversationMutex.withLock {
                    _activeConversationId.value ?: repository.getOrCreateEmptyConversation(
                        title = titleHint.take(24),
                    ).also { _activeConversationId.value = it.id }.id
                }

                // Auto-title first message
                val existing = repository.listMessages(convId)
                if (existing.isEmpty() && titleHint.isNotBlank()) {
                    repository.renameConversation(convId, titleHint.replace("\n", " ").take(26))
                }

                repository.insertMessage(
                    conversationId = convId,
                    role = "USER",
                    content = combinedText,
                    attachmentHashes = attachments.map { it.sha256 },
                )
                _pendingAttachments.value = emptyList()
                _pendingFiles.value = emptyList()
                triggerAssistantResponse(convId, isTemp = false)
            }
        }
    }

    fun editAndResend(message: MessageEntity, newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return
        stopGeneration()
        val isTemp = _isTemporaryChat.value
        scope.launch {
            if (isTemp) {
                val tempId = _tempSessionId.value
                val kept = _tempMessages.value.filter { it.createdAt < message.createdAt }
                if (_tempSummaryUpToMsgId.value != null && kept.none { it.id == _tempSummaryUpToMsgId.value }) {
                    _tempSummaryText.value = ""
                    _tempSummaryUpToMsgId.value = null
                }
                val now = System.currentTimeMillis()
                val updated = MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = tempId,
                    role = "USER",
                    content = trimmed,
                    attachmentHashesJson = message.attachmentHashesJson,
                    status = "COMPLETED",
                    createdAt = now,
                    updatedAt = now,
                )
                _tempMessages.value = kept + updated
                triggerAssistantResponse(tempId, isTemp = true)
            } else {
                val convId = message.conversationId
                val oldHashes = repository.decodeAttachmentHashes(message.attachmentHashesJson)
                repository.softDeleteMessagesFrom(convId, message.createdAt)
                invalidateStaleSummaryIfNeeded(convId)
                repository.insertMessage(
                    conversationId = convId,
                    role = "USER",
                    content = trimmed,
                    attachmentHashes = oldHashes,
                )
                triggerAssistantResponse(convId, isTemp = false)
            }
        }
    }

    fun regenerateFrom(assistantMessage: MessageEntity) {
        stopGeneration()
        val isTemp = _isTemporaryChat.value
        scope.launch {
            if (isTemp) {
                val tempId = _tempSessionId.value
                val kept = _tempMessages.value.filter { it.createdAt < assistantMessage.createdAt }
                if (_tempSummaryUpToMsgId.value != null && kept.none { it.id == _tempSummaryUpToMsgId.value }) {
                    _tempSummaryText.value = ""
                    _tempSummaryUpToMsgId.value = null
                }
                _tempMessages.value = kept
                triggerAssistantResponse(tempId, isTemp = true)
            } else {
                val convId = assistantMessage.conversationId
                repository.softDeleteMessagesFrom(convId, assistantMessage.createdAt)
                invalidateStaleSummaryIfNeeded(convId)
                triggerAssistantResponse(convId, isTemp = false)
            }
        }
    }

    private suspend fun invalidateStaleSummaryIfNeeded(conversationId: String) {
        val conv = repository.getConversation(conversationId) ?: return
        val anchorId = conv.summaryUpToMsgId ?: return
        val remaining = repository.listMessages(conversationId)
        if (remaining.none { it.id == anchorId }) {
            repository.updateConversationSummary(conversationId, "", null)
        }
    }

    private suspend fun compactConversationInternal(
        conversationId: String,
        isTemp: Boolean,
        manual: Boolean,
    ) {
        compactMutex.withLock {
            val curSettings = settings.value
            val providerId = curSettings.activeProviderId ?: providers.value.firstOrNull()?.id ?: return
            val runtimeConfig = repository.buildRuntimeProviderConfig(
                providerId = providerId,
                modelOverride = curSettings.activeModel,
                reasoningEffortOverride = "none",
            ) ?: return
            if (runtimeConfig.apiKey.isBlank()) return

            val allMessages = if (isTemp) _tempMessages.value else repository.listMessages(conversationId)
            val (curSummary, curAnchor) = if (isTemp) {
                _tempSummaryText.value to _tempSummaryUpToMsgId.value
            } else {
                val conv = repository.getConversation(conversationId)
                (conv?.summaryText.orEmpty()) to conv?.summaryUpToMsgId
            }

            val minMsgs = if (manual) {
                ContextWindowManager.MANUAL_COMPACT_MIN_MESSAGES
            } else {
                ContextWindowManager.AUTO_COMPACT_MIN_MESSAGES
            }
            val slice = ContextWindowManager.selectMessagesToCompact(
                allMessages = allMessages,
                summaryText = curSummary,
                summaryUpToMsgId = curAnchor,
                keepRecentTurns = ContextWindowManager.DEFAULT_KEEP_RECENT_TURNS,
                minMessagesAfterAnchor = minMsgs,
            ) ?: return

            _isCompacting.value = true
            try {
                val promptText = ContextWindowManager.buildCompactionUserPrompt(curSummary, slice.messagesToSummarize)
                val req = LlmRequest(
                    config = runtimeConfig.copy(
                        temperature = 0.2,
                        maxTokens = 700,
                        reasoningEffort = null,
                    ),
                    systemPrompt = ContextWindowManager.COMPACTION_SYSTEM_PROMPT,
                    messages = listOf(LlmMessage(role = LlmRole.USER, text = promptText)),
                )
                val buf = StringBuilder()
                llmRouter.streamChat(req).collect { ev ->
                    if (ev is LlmStreamEvent.TextDelta) {
                        buf.append(ev.delta)
                    }
                }
                val newSummary = buf.toString().trim()
                if (newSummary.isNotBlank()) {
                    if (isTemp) {
                        if (_tempSessionId.value == conversationId) {
                            _tempSummaryText.value = newSummary
                            _tempSummaryUpToMsgId.value = slice.newAnchorMsgId
                        }
                    } else {
                        repository.updateConversationSummary(
                            id = conversationId,
                            summaryText = newSummary,
                            summaryUpToMsgId = slice.newAnchorMsgId,
                        )
                    }
                }
            } catch (_: Exception) {
                // Non-fatal: keep existing context untouched if compaction fails
            } finally {
                _isCompacting.value = false
            }
        }
    }

    private suspend fun triggerAssistantResponse(
        conversationId: String,
        isTemp: Boolean,
    ) {
        _errorBanner.value = null
        val curSettings = settings.value
        val providerId = curSettings.activeProviderId ?: providers.value.firstOrNull()?.id
        if (providerId == null) {
            _errorBanner.value = "请先在设置中配置模型供应商与 API Key"
            return
        }
        val runtimeConfig = repository.buildRuntimeProviderConfig(
            providerId = providerId,
            modelOverride = curSettings.activeModel,
            reasoningEffortOverride = curSettings.reasoningEffort,
        )
        if (runtimeConfig == null || runtimeConfig.apiKey.isBlank()) {
            _errorBanner.value = "当前模型未配置 API Key，请先在设置中填写"
            return
        }

        val rawHistory = if (isTemp) _tempMessages.value else repository.listMessages(conversationId)
        val (summaryText, summaryUpToMsgId) = if (isTemp) {
            _tempSummaryText.value to _tempSummaryUpToMsgId.value
        } else {
            val conv = repository.getConversation(conversationId)
            (conv?.summaryText.orEmpty()) to conv?.summaryUpToMsgId
        }

        val sanitizedHistory = ContextWindowManager.sanitizeForLlm(rawHistory)
        val anchored = ContextWindowManager.sliceAfterSummaryAnchor(
            messages = sanitizedHistory,
            summaryText = summaryText,
            summaryUpToMsgId = summaryUpToMsgId,
        )

        val recentLlmMessages = anchored.recentMessages.map { m ->
            val hashes = repository.decodeAttachmentHashes(m.attachmentHashesJson)
            val imgs = hashes.mapNotNull { h ->
                repository.attachmentStore.readBase64(h)?.let { (mime, b64) -> LlmImagePart(mime, b64) }
            }
            val savedSearchSuffix = if (m.role == "USER") webSearchContextByUserMsgId[m.id] else null
            val effectiveText = if (!savedSearchSuffix.isNullOrEmpty()) {
                "${m.content}\n\n$savedSearchSuffix"
            } else {
                m.content
            }
            LlmMessage(
                role = when (m.role) {
                    "USER" -> LlmRole.USER
                    "ASSISTANT" -> LlmRole.ASSISTANT
                    else -> LlmRole.SYSTEM
                },
                text = effectiveText,
                images = imgs,
            )
        }
        val llmMessages = ContextWindowManager.normalizeRoleAlternation(
            ContextWindowManager.buildSummaryLeadMessages(anchored.activeSummary) + recentLlmMessages,
        )

        val assistantEntity = if (isTemp) {
            val now = System.currentTimeMillis()
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                role = "ASSISTANT",
                content = "",
                modelId = runtimeConfig.model,
                status = "STREAMING",
                createdAt = now,
                updatedAt = now,
            ).also { _tempMessages.value = _tempMessages.value + it }
        } else {
            repository.insertMessage(
                conversationId = conversationId,
                role = "ASSISTANT",
                content = "",
                modelId = runtimeConfig.model,
                status = "STREAMING",
            )
        }

        // Temporary Chat NEVER reads long-term profile memories
        val activeMemories = if (!isTemp && curSettings.longTermMemoryEnabled) {
            userMemories.value.map { it.content }
        } else {
            emptyList()
        }
        val (staticSystemPrefix, _) = GenUiSystemPrompt.splitForCaching(
            userCustomPrompt = curSettings.customSystemPrompt,
            userMemories = activeMemories,
        )
        val request = LlmRequest(
            config = runtimeConfig,
            systemPrompt = GenUiSystemPrompt.build(
                userCustomPrompt = curSettings.customSystemPrompt,
                userMemories = activeMemories,
            ),
            messages = llmMessages,
            systemPromptStaticPrefix = staticSystemPrefix,
            cacheKey = conversationId,
        )

        _isGenerating.value = true
        onGenerationActiveChanged(true)
        val previousJob = streamJob
        streamJob = null
        previousJob?.cancel()
        streamJob = scope.launch {
            val textBuf = StringBuilder()
            val reasonBuf = StringBuilder()
            var pTok = 0
            var cTok = 0
            var lastUiFlushMs = 0L
            var lastDbFlushMs = 0L
            var finalStatus = "COMPLETED"
            var errMsg: String? = null

            try {
                // Automatic web search before LLM call (keeps DB user message untouched)
                var effectiveMessages = llmMessages
                val searchMode = WebSearchMode.fromWire(curSettings.webSearchMode)
                val latestUserEntity = anchored.recentMessages.lastOrNull { it.role == "USER" }
                val latestUserText = latestUserEntity?.content.orEmpty()
                val alreadyHasSearchCtx = latestUserEntity != null && webSearchContextByUserMsgId.containsKey(latestUserEntity.id)
                if (!alreadyHasSearchCtx && WebSearchClassifier.shouldSearch(latestUserText, searchMode)) {
                    val searchProvider = WebSearchProvider.fromWire(curSettings.webSearchProvider)
                    val searchApiKey = getWebSearchApiKey(searchProvider)
                    val searchBaseUrl = curSettings.webSearchBaseUrl.trim()
                    val canRunSearch = when {
                        searchProvider.needsApiKey && searchApiKey.isBlank() -> false
                        searchProvider.needsBaseUrl && searchBaseUrl.isBlank() -> false
                        else -> true
                    }
                    if (canRunSearch) {
                        val searchQuery = WebSearchClassifier.extractSearchQuery(latestUserText)
                        if (searchQuery.isNotBlank()) {
                            _searchingMessageId.value = assistantEntity.id
                            val searchConfig = WebSearchConfig(
                                mode = searchMode,
                                provider = searchProvider,
                                apiKey = searchApiKey,
                                customBaseUrl = searchBaseUrl,
                                maxResults = 5,
                            )
                            val results = WebSearchClient.search(searchQuery, searchConfig).getOrDefault(emptyList())
                            _searchingMessageId.value = null
                            if (results.isNotEmpty()) {
                                _webSourcesByMessage.value = _webSourcesByMessage.value + (assistantEntity.id to results)
                                val searchSuffix = WebSearchClassifier.formatContextForPrompt(searchQuery, results).trim()
                                if (latestUserEntity != null && searchSuffix.isNotEmpty()) {
                                    webSearchContextByUserMsgId[latestUserEntity.id] = searchSuffix
                                }
                                val lastUserIdx = effectiveMessages.indexOfLast { it.role == LlmRole.USER }
                                if (lastUserIdx >= 0 && searchSuffix.isNotEmpty()) {
                                    effectiveMessages = effectiveMessages.toMutableList().apply {
                                        val orig = this[lastUserIdx]
                                        this[lastUserIdx] = orig.copy(text = "${orig.text}\n\n$searchSuffix")
                                    }
                                }
                            }
                        }
                    }
                }
                val effectiveRequest = request.copy(messages = effectiveMessages)

                val maxRecoveries = 4
                var recoveryCount = 0
                var bgFailedOnce = false

                while (true) {
                    var recoverableError: String? = null
                    finalStatus = "COMPLETED"
                    errMsg = null

                    val currentRequest = if (textBuf.isEmpty()) {
                        effectiveRequest
                    } else {
                        // Seamless continuation when socket drops mid-answer
                        effectiveRequest.copy(
                            messages = effectiveMessages + listOf(
                                LlmMessage(role = LlmRole.ASSISTANT, text = textBuf.toString()),
                                LlmMessage(
                                    role = LlmRole.USER,
                                    text = "刚才网络意外中断，请紧接上面已输出内容的末尾继续输出，不要重复已输出的部分。",
                                ),
                            ),
                        )
                    }

                    llmRouter.streamChat(currentRequest).collect { event ->
                        when (event) {
                            is LlmStreamEvent.TextDelta -> {
                                if (_errorBanner.value != null) _errorBanner.value = null
                                if (isAppInForeground.value) bgFailedOnce = false
                                textBuf.append(event.delta)
                            }
                            is LlmStreamEvent.ReasoningDelta -> {
                                if (_errorBanner.value != null) _errorBanner.value = null
                                if (isAppInForeground.value) bgFailedOnce = false
                                reasonBuf.append(event.delta)
                            }
                            is LlmStreamEvent.Usage -> {
                                pTok = event.usage.promptTokens
                                cTok = event.usage.completionTokens
                                if (event.usage.cachedTokens > 0 || event.usage.cacheWriteTokens > 0) {
                                    _cacheUsageByMessage.value = _cacheUsageByMessage.value + (assistantEntity.id to event.usage)
                                }
                            }
                            is LlmStreamEvent.Error -> {
                                if (recoveryCount < maxRecoveries && isRecoverableNetworkError(event.httpCode, event.message)) {
                                    recoverableError = event.message
                                } else {
                                    finalStatus = "ERROR"
                                    errMsg = event.message
                                }
                            }
                            LlmStreamEvent.Completed -> Unit
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastUiFlushMs >= 60L) {
                            lastUiFlushMs = now
                            _streamingPatch.value = StreamingPatch(
                                messageId = assistantEntity.id,
                                content = textBuf.toString(),
                                reasoning = reasonBuf.toString(),
                                promptTokens = pTok,
                                completionTokens = cTok,
                            )
                        }
                        if (!isTemp && now - lastDbFlushMs >= 1800L) {
                            lastDbFlushMs = now
                            repository.updateStreamingMessage(
                                id = assistantEntity.id,
                                content = textBuf.toString(),
                                reasoning = reasonBuf.toString(),
                                status = "STREAMING",
                                promptTokens = pTok,
                                completionTokens = cTok,
                            )
                        }
                    }

                    if (recoverableError != null && recoveryCount < maxRecoveries) {
                        recoveryCount++
                        (llmRouter as? LlmRouter)?.evictIdleConnections()
                        // If only partial reasoning arrived with zero main text, reset reasoning before clean retry
                        if (textBuf.isEmpty()) {
                            reasonBuf.setLength(0)
                        }
                        _streamingPatch.value = StreamingPatch(
                            messageId = assistantEntity.id,
                            content = textBuf.toString(),
                            reasoning = reasonBuf.toString(),
                            promptTokens = pTok,
                            completionTokens = cTok,
                        )
                        if (!isTemp) {
                            repository.updateStreamingMessage(
                                id = assistantEntity.id,
                                content = textBuf.toString(),
                                reasoning = reasonBuf.toString(),
                                status = "STREAMING",
                                promptTokens = pTok,
                                completionTokens = cTok,
                            )
                        }

                        if (!isAppInForeground.value) {
                            if (!bgFailedOnce) {
                                bgFailedOnce = true
                                delay(1500)
                            } else {
                                _errorBanner.value = "后台受系统限制，请在设置中改为「允许后台高耗电 / 无限制」，切回后自动续传…"
                                isAppInForeground.first { it }
                                bgFailedOnce = false
                                recoveryCount = 0
                                (llmRouter as? LlmRouter)?.evictIdleConnections()
                                _errorBanner.value = "正在恢复连接…"
                                delay(450)
                            }
                        } else {
                            _errorBanner.value = "连接波动，正在自动重连…"
                            delay(if (recoveryCount == 1) 1200L else 2200L)
                        }
                        continue
                    }
                    break
                }
            } catch (_: CancellationException) {
                finalStatus = "STOPPED"
            } catch (e: Exception) {
                finalStatus = "ERROR"
                errMsg = e.message ?: "请求失败"
            } finally {
                withContext(NonCancellable) {
                    if (_searchingMessageId.value == assistantEntity.id) {
                        _searchingMessageId.value = null
                    }
                    if (finalStatus != "ERROR") {
                        _errorBanner.value = null
                    }
                    if (isTemp) {
                        val now = System.currentTimeMillis()
                        _tempMessages.value = _tempMessages.value.map { m ->
                            if (m.id == assistantEntity.id) {
                                m.copy(
                                    content = textBuf.toString(),
                                    reasoning = reasonBuf.toString(),
                                    status = finalStatus,
                                    errorMessage = errMsg,
                                    promptTokens = pTok,
                                    completionTokens = cTok,
                                    updatedAt = now,
                                )
                            } else {
                                m
                            }
                        }
                    } else {
                        repository.updateStreamingMessage(
                            id = assistantEntity.id,
                            content = textBuf.toString(),
                            reasoning = reasonBuf.toString(),
                            status = finalStatus,
                            error = errMsg,
                            promptTokens = pTok,
                            completionTokens = cTok,
                        )
                    }
                    _streamingPatch.value = null
                }
                if (streamJob == coroutineContext[Job]) {
                    _isGenerating.value = false
                    onGenerationActiveChanged(false)
                }
                // Auto-compact context & low-frequency long-term memory extraction
                if (finalStatus == "COMPLETED") {
                    val threshold = settings.value.contextCompactThreshold
                    if (settings.value.contextCompactEnabled && threshold > 0 && pTok >= threshold) {
                        compactJob?.cancel()
                        compactJob = scope.launch {
                            compactConversationInternal(conversationId, isTemp = isTemp, manual = false)
                        }
                    }
                    // Strictly skip Temporary Chat and when Long-Term Memory is disabled
                    if (!isTemp && settings.value.longTermMemoryEnabled) {
                        val nextCount = (turnsSinceMemoryExtract[conversationId] ?: 0) + 1
                        turnsSinceMemoryExtract[conversationId] = nextCount
                        if (nextCount >= 4) {
                            scheduleMemoryExtractionIfNeeded(conversationId, minTurns = 4)
                        }
                    }
                }
            }
        }
    }

    private fun scheduleMemoryExtractionIfNeeded(conversationId: String, minTurns: Int) {
        if (!settings.value.longTermMemoryEnabled) return
        val pendingTurns = turnsSinceMemoryExtract[conversationId] ?: 0
        if (pendingTurns < minTurns) return
        turnsSinceMemoryExtract[conversationId] = 0
        scope.launch {
            extractMemoriesInternal(conversationId)
        }
    }

    private suspend fun extractMemoriesInternal(conversationId: String) {
        memoryMutex.withLock {
            if (!settings.value.longTermMemoryEnabled) return
            val curSettings = settings.value
            val providerId = curSettings.activeProviderId ?: providers.value.firstOrNull()?.id ?: return
            val runtimeConfig = repository.buildRuntimeProviderConfig(
                providerId = providerId,
                modelOverride = curSettings.activeModel,
                reasoningEffortOverride = "none",
            ) ?: return
            if (runtimeConfig.apiKey.isBlank()) return

            val recent = ContextWindowManager.sanitizeForLlm(repository.listMessages(conversationId))
            if (recent.size < 2) return
            val existing = repository.listMemories()
            val promptText = LongTermMemoryExtractor.buildExtractionUserPrompt(existing, recent)
            val req = LlmRequest(
                config = runtimeConfig.copy(
                    temperature = 0.1,
                    maxTokens = 320,
                    reasoningEffort = null,
                ),
                systemPrompt = LongTermMemoryExtractor.EXTRACTION_SYSTEM_PROMPT,
                messages = listOf(LlmMessage(role = LlmRole.USER, text = promptText)),
            )
            try {
                val buf = StringBuilder()
                llmRouter.streamChat(req).collect { ev ->
                    if (ev is LlmStreamEvent.TextDelta) {
                        buf.append(ev.delta)
                    }
                }
                val ops = LongTermMemoryExtractor.parseOps(buf.toString())
                if (ops.isEmpty()) return
                val validIds = existing.mapTo(HashSet()) { it.id }
                ops.forEach { op ->
                    when (op) {
                        is MemoryOp.Add -> repository.addMemory(op.content)
                        is MemoryOp.Update -> {
                            if (op.id in validIds) {
                                repository.updateMemory(op.id, op.content)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Silent background failure: never disrupt user chat
            }
        }
    }

    private fun isRecoverableNetworkError(httpCode: Int?, message: String): Boolean {
        if (httpCode != null && httpCode !in 200..299) return false
        val m = message.lowercase()
        return m.isBlank() ||
            "abort" in m ||
            "reset" in m ||
            "closed" in m ||
            "eof" in m ||
            "broken pipe" in m ||
            "timeout" in m ||
            "timed out" in m ||
            "network" in m ||
            "socket" in m ||
            "stream" in m ||
            "unreachable" in m ||
            "failed to connect" in m ||
            "unexpected end" in m
    }

    private companion object {
        const val MAX_DOCUMENT_BYTES = 4 * 1024 * 1024
        const val MAX_DOCUMENT_TEXT_CHARS = 32_000
    }
}
