package com.genui.learn.feature.chat

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.genui.learn.core.data.AppPreferences
import com.genui.learn.core.data.ChatRepository
import com.genui.learn.core.data.ProviderEntity
import com.genui.learn.core.data.UserMemoryEntity
import com.genui.learn.core.design.IvoryTideBackground
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.TideState
import com.genui.learn.core.llm.LlmModelFetcher
import com.genui.learn.core.genui.GenUiSystemPrompt
import com.genui.learn.core.llm.LlmProviderType
import com.genui.learn.core.llm.WebSearchMode
import com.genui.learn.core.llm.WebSearchProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    coordinator: ChatCoordinator,
    onBack: () -> Unit,
    onToggleFloatingWindow: (Boolean) -> Unit,
    isAccessibilityCaptureEnabled: () -> Boolean = { false },
    onOpenAccessibilitySettings: () -> Unit = {},
    isBackgroundKeepAliveReady: () -> Boolean = { true },
    onRequestBackgroundKeepAlive: () -> Unit = {},
) {
    val palette = LocalLuminaPalette.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val providers by coordinator.providers.collectAsStateWithLifecycle()
    val settings by coordinator.settings.collectAsStateWithLifecycle()
    val userMemories by coordinator.userMemories.collectAsStateWithLifecycle()
    var editingMemory by remember { mutableStateOf<UserMemoryEntity?>(null) }
    var showAddMemoryDialog by remember { mutableStateOf(false) }
    var showClearMemoriesConfirm by remember { mutableStateOf(false) }
    var compactThresholdInput by remember(settings.contextCompactThreshold) {
        mutableStateOf(settings.contextCompactThreshold.toString())
    }
    var compactSavedFeedback by remember { mutableStateOf(false) }

    var editingProviderId by remember { mutableStateOf<String?>(null) }
    var creatingNew by remember { mutableStateOf(false) }
    val effectiveSavedPrompt = remember(settings.customSystemPrompt) {
        settings.customSystemPrompt.ifBlank { GenUiSystemPrompt.DEFAULT_PERSONA_PROMPT }
    }
    var customPrompt by remember(effectiveSavedPrompt) { mutableStateOf(effectiveSavedPrompt) }
    var promptFeedback by remember { mutableStateOf<String?>(null) }
    var showResetPromptConfirm by remember { mutableStateOf(false) }
    var a11yEnabled by remember { mutableStateOf(isAccessibilityCaptureEnabled()) }
    val context = LocalContext.current
    var bgKeepAliveReady by remember { mutableStateOf(isBackgroundKeepAliveReady()) }
    var showBgKeepAliveGuide by remember { mutableStateOf(false) }

    val webSearchMode = remember(settings.webSearchMode) { WebSearchMode.fromWire(settings.webSearchMode) }
    val webSearchProvider = remember(settings.webSearchProvider) { WebSearchProvider.fromWire(settings.webSearchProvider) }
    var webSearchApiKey by remember(webSearchProvider) {
        mutableStateOf(coordinator.getWebSearchApiKey(webSearchProvider))
    }
    var showWebSearchKey by remember(webSearchProvider) { mutableStateOf(false) }
    var webSearchBaseUrl by remember(settings.webSearchBaseUrl) { mutableStateOf(settings.webSearchBaseUrl) }
    var webSearchKeySaved by remember { mutableStateOf(false) }
    var testingWebSearch by remember { mutableStateOf(false) }
    var webSearchTestSuccess by remember { mutableStateOf<Boolean?>(null) }
    var webSearchTestMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner, isAccessibilityCaptureEnabled, isBackgroundKeepAliveReady) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                a11yEnabled = isAccessibilityCaptureEnabled()
                bgKeepAliveReady = isBackgroundKeepAliveReady()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val editingEntity = providers.find { it.id == editingProviderId }
    val inEditor = creatingNew || editingEntity != null

    BackHandler(enabled = inEditor) {
        focusManager.clearFocus()
        keyboardController?.hide()
        creatingNew = false
        editingProviderId = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvas)
            .pointerInput(Unit) {
                detectTapGestures(onTap = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                })
            },
    ) {
        // Low sand tide (16% height) along bottom edge — Ivory Tide browsing archetype
        IvoryTideBackground(
            state = TideState.IDLE,
            heightFraction = 0.16f,
            modifier = Modifier.matchParentSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Bare 48dp top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        if (inEditor) {
                            creatingNew = false
                            editingProviderId = null
                        } else {
                            onBack()
                        }
                    },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "返回",
                        tint = palette.glyph,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.size(44.dp))
            }

            AnimatedContent(
                targetState = inEditor,
                transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(350)) },
                label = "settings_editor_crossfade",
                modifier = Modifier.weight(1f),
            ) { showEditor ->
                if (showEditor) {
                    ProviderEditorPane(
                        existing = editingEntity,
                        existingApiKey = editingEntity?.id?.let { coordinator.repository.secureKeyStore.getApiKey(it) } ?: "",
                        onSave = { entity, key ->
                            coordinator.saveProvider(entity, key)
                            coordinator.switchModel(entity.id, entity.defaultModel)
                            creatingNew = false
                            editingProviderId = null
                        },
                        onDelete = editingEntity?.let { ent ->
                            {
                                coordinator.deleteProvider(ent.id)
                                editingProviderId = null
                            }
                        },
                    )
                } else {
                    val settingsScrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(settingsScrollState)
                            .padding(horizontal = 22.dp),
                    ) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "设置",
                            style = MaterialTheme.typography.displaySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )

                        // ── 1. 模型接口 ──
                        Spacer(Modifier.height(24.dp))
                        SettingsSectionHeader(
                            title = "模型接口",
                            actionLabel = "+ 添加",
                            onAction = { creatingNew = true },
                        )
                        Spacer(Modifier.height(8.dp))
                        SettingsGroupCard {
                            if (providers.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { creatingNew = true }
                                        .padding(horizontal = 16.dp, vertical = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "配置首个 API 接口",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                providers.forEachIndexed { index, p ->
                                    val isActive = settings.activeProviderId == p.id
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { editingProviderId = p.id }
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = p.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = p.defaultModel.ifBlank { p.baseUrl },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = palette.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (isActive) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(palette.tideListeningDeep),
                                                )
                                                Text("当前", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                                            }
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = palette.textMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    if (index < providers.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            thickness = 0.75.dp,
                                            color = palette.hairline,
                                        )
                                    }
                                }
                            }
                        }

                        // ── 2. 联网搜索 ──
                        Spacer(Modifier.height(22.dp))
                        SettingsSectionHeader(
                            title = "联网搜索",
                            actionLabel = if (webSearchMode == WebSearchMode.OFF) {
                                null
                            } else if (testingWebSearch) {
                                "测试中…"
                            } else {
                                "测试连接"
                            },
                            onAction = if (webSearchMode == WebSearchMode.OFF || testingWebSearch) {
                                null
                            } else {
                                {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    if (webSearchProvider.needsApiKey && webSearchApiKey.isNotBlank()) {
                                        coordinator.saveWebSearchApiKey(webSearchProvider, webSearchApiKey)
                                    } else if (webSearchProvider.needsBaseUrl && webSearchBaseUrl.isNotBlank()) {
                                        coordinator.setWebSearchBaseUrl(webSearchBaseUrl.trim())
                                    }
                                    testingWebSearch = true
                                    webSearchTestMessage = null
                                    webSearchTestSuccess = null
                                    scope.launch {
                                        val res = coordinator.testWebSearch(
                                            provider = webSearchProvider,
                                            apiKey = webSearchApiKey,
                                            customBaseUrl = webSearchBaseUrl,
                                        )
                                        testingWebSearch = false
                                        res.onSuccess { items ->
                                            webSearchTestSuccess = items.isNotEmpty()
                                            webSearchTestMessage = if (items.isNotEmpty()) {
                                                "连接正常 · 返回 ${items.size} 条网页结果"
                                            } else {
                                                "接口可达，但未返回结果"
                                            }
                                        }.onFailure { err ->
                                            webSearchTestSuccess = false
                                            webSearchTestMessage = err.message?.take(72) ?: "连接失败，请检查网络或配置"
                                        }
                                    }
                                }
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                        SettingsGroupCard {
                            // 触发方式
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("触发方式", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    WebSearchMode.entries.forEach { mode ->
                                        val selected = webSearchMode == mode
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) palette.textPrimary else palette.canvas)
                                                .border(
                                                    width = 0.75.dp,
                                                    color = if (selected) palette.textPrimary else palette.hairline,
                                                    shape = RoundedCornerShape(10.dp),
                                                )
                                                .clickable {
                                                    coordinator.setWebSearchMode(mode.wireValue)
                                                    webSearchTestMessage = null
                                                }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = mode.label,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                ),
                                                color = if (selected) palette.canvas else palette.textSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }

                            }

                            AnimatedVisibility(
                                visible = webSearchMode != WebSearchMode.OFF,
                                enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                                exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        thickness = 0.75.dp,
                                        color = palette.hairline,
                                    )

                                    // 搜索引擎 2×3 对称网格
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text("搜索引擎", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)

                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            WebSearchProvider.entries.chunked(3).forEach { rowProviders ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    rowProviders.forEach { p ->
                                                        val selected = webSearchProvider == p
                                                        Box(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(if (selected) palette.textPrimary else palette.canvas)
                                                                .border(
                                                                    width = 0.75.dp,
                                                                    color = if (selected) palette.textPrimary else palette.hairline,
                                                                    shape = RoundedCornerShape(10.dp),
                                                                )
                                                                .clickable {
                                                                    coordinator.setWebSearchProvider(p.wireValue)
                                                                    webSearchTestMessage = null
                                                                    webSearchKeySaved = false
                                                                }
                                                                .padding(horizontal = 4.dp, vertical = 8.dp),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Text(
                                                                text = p.shortLabel,
                                                                style = MaterialTheme.typography.labelMedium.copy(
                                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                                ),
                                                                color = if (selected) palette.canvas else palette.textSecondary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }


                                    }

                                    // 条件展开：API Key 或 SearXNG 实例地址
                                    AnimatedVisibility(
                                        visible = webSearchProvider.needsApiKey || webSearchProvider.needsBaseUrl,
                                        enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                                        exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                thickness = 0.75.dp,
                                                color = palette.hairline,
                                            )
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                if (webSearchProvider.needsApiKey) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            text = "${webSearchProvider.shortLabel} API Key",
                                                            style = MaterialTheme.typography.titleSmall,
                                                            color = palette.textPrimary,
                                                        )
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Text(
                                                                text = if (showWebSearchKey) "隐藏" else "显示",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                color = palette.textSecondary,
                                                                modifier = Modifier.clickable { showWebSearchKey = !showWebSearchKey },
                                                            )
                                                            Text(
                                                                text = if (webSearchKeySaved) "已保存" else "保存",
                                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                                                color = palette.textPrimary,
                                                                modifier = Modifier.clickable {
                                                                    focusManager.clearFocus()
                                                                    keyboardController?.hide()
                                                                    coordinator.saveWebSearchApiKey(webSearchProvider, webSearchApiKey)
                                                                    webSearchKeySaved = true
                                                                    scope.launch {
                                                                        delay(1500)
                                                                        webSearchKeySaved = false
                                                                    }
                                                                },
                                                            )
                                                        }
                                                    }
                                                    PaperLineField(
                                                        value = webSearchApiKey,
                                                        onValueChange = {
                                                            webSearchApiKey = it
                                                            webSearchKeySaved = false
                                                        },
                                                        placeholder = webSearchProvider.keyPlaceholder,
                                                        password = !showWebSearchKey,
                                                    )
                                                } else if (webSearchProvider.needsBaseUrl) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            text = "SearXNG 实例地址",
                                                            style = MaterialTheme.typography.titleSmall,
                                                            color = palette.textPrimary,
                                                        )
                                                        Text(
                                                            text = if (webSearchKeySaved) "已保存" else "保存",
                                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                                            color = palette.textPrimary,
                                                            modifier = Modifier.clickable {
                                                                focusManager.clearFocus()
                                                                keyboardController?.hide()
                                                                coordinator.setWebSearchBaseUrl(webSearchBaseUrl.trim())
                                                                webSearchKeySaved = true
                                                                scope.launch {
                                                                    delay(1500)
                                                                    webSearchKeySaved = false
                                                                }
                                                            },
                                                        )
                                                    }
                                                    PaperLineField(
                                                        value = webSearchBaseUrl,
                                                        onValueChange = {
                                                            webSearchBaseUrl = it
                                                            webSearchKeySaved = false
                                                        },
                                                        placeholder = webSearchProvider.keyPlaceholder,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // 测试连接状态行
                                    AnimatedVisibility(
                                        visible = webSearchTestMessage != null,
                                        enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                                        exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                thickness = 0.75.dp,
                                                color = palette.hairline,
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            if (webSearchTestSuccess == true) palette.tideListeningDeep else palette.textMuted,
                                                        ),
                                                )
                                                Text(
                                                    text = webSearchTestMessage.orEmpty(),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (webSearchTestSuccess == true) palette.textPrimary else palette.textSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ── 3. 外观与阅读 ──
                        Spacer(Modifier.height(22.dp))
                        SettingsSectionHeader(title = "外观与阅读")
                        Spacer(Modifier.height(8.dp))
                        SettingsGroupCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("主题", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    listOf("SYSTEM" to "跟随系统", "LIGHT" to "浅色象牙", "DARK" to "夜纸深色").forEach { (key, label) ->
                                        val selected = settings.themeMode == key
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) palette.textPrimary else palette.canvas)
                                                .border(
                                                    width = 0.75.dp,
                                                    color = if (selected) palette.textPrimary else palette.hairline,
                                                    shape = RoundedCornerShape(10.dp),
                                                )
                                                .clickable { coordinator.setThemeMode(key) }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                ),
                                                color = if (selected) palette.canvas else palette.textSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.75.dp,
                                color = palette.hairline,
                            )

                            val currentScale = settings.fontScale.coerceIn(0.80f, 1.30f)
                            val scalePercent = (currentScale * 100f).roundToInt()
                            val scaleLabel = when {
                                scalePercent <= 85 -> "超小"
                                scalePercent <= 95 -> "偏小"
                                scalePercent <= 105 -> "标准"
                                scalePercent <= 115 -> "偏大"
                                scalePercent <= 125 -> "大"
                                else -> "超大"
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("字体大小", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "$scaleLabel · $scalePercent%",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textSecondary,
                                        )
                                        if (abs(currentScale - 1.0f) >= 0.02f) {
                                            Text(
                                                text = "重置",
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                                color = palette.textPrimary,
                                                modifier = Modifier.clickable { coordinator.setFontScale(1.0f) },
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "A",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        color = if (currentScale > 0.81f) palette.textPrimary else palette.textMuted,
                                        modifier = Modifier
                                            .clickable(enabled = currentScale > 0.81f) {
                                                val next = ((currentScale * 10f).roundToInt() - 1) / 10f
                                                coordinator.setFontScale(next.coerceIn(0.80f, 1.30f))
                                            }
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                    )
                                    Slider(
                                        value = currentScale,
                                        onValueChange = { raw ->
                                            val snapped = ((raw * 10f).roundToInt() / 10f).coerceIn(0.80f, 1.30f)
                                            if (abs(snapped - currentScale) >= 0.01f) {
                                                coordinator.setFontScale(snapped)
                                            }
                                        },
                                        valueRange = 0.80f..1.30f,
                                        steps = 4,
                                        colors = SliderDefaults.colors(
                                            thumbColor = palette.textPrimary,
                                            activeTrackColor = palette.textPrimary,
                                            inactiveTrackColor = palette.hairline,
                                            activeTickColor = palette.canvas.copy(alpha = 0.65f),
                                            inactiveTickColor = palette.textMuted.copy(alpha = 0.6f),
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "A",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = if (currentScale < 1.29f) palette.textPrimary else palette.textMuted,
                                        modifier = Modifier
                                            .clickable(enabled = currentScale < 1.29f) {
                                                val next = ((currentScale * 10f).roundToInt() + 1) / 10f
                                                coordinator.setFontScale(next.coerceIn(0.80f, 1.30f))
                                            }
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                    )
                                }
                                Text(
                                    text = "学而不思则罔，思而不学则殆。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textReply,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // ── 4. 系统与后台 ──
                        Spacer(Modifier.height(22.dp))
                        SettingsSectionHeader(title = "系统与后台")
                        Spacer(Modifier.height(8.dp))
                        SettingsGroupCard {
                            SettingsActionRow(
                                title = "全局悬浮窗",
                                statusLabel = "启动",
                                isActive = false,
                                onClick = { onToggleFloatingWindow(true) },
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.75.dp,
                                    color = palette.hairline,
                                )
                                SettingsActionRow(
                                    title = "免弹窗一键截屏",
                                    statusLabel = if (a11yEnabled) "已开启" else "去开启",
                                    isActive = a11yEnabled,
                                    onClick = onOpenAccessibilitySettings,
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.75.dp,
                                color = palette.hairline,
                            )
                            SettingsActionRow(
                                title = "后台持续生成",
                                statusLabel = if (bgKeepAliveReady) "已放行" else "去设置",
                                isActive = bgKeepAliveReady,
                                onClick = { showBgKeepAliveGuide = true },
                            )
                        }

                        // ── 4. 人格指令 ──
                        Spacer(Modifier.height(22.dp))
                        val isDefaultPersona = customPrompt.trim() == GenUiSystemPrompt.DEFAULT_PERSONA_PROMPT.trim() &&
                            settings.customSystemPrompt.isBlank()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "人格指令",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.sectionAccent,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "恢复默认",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isDefaultPersona) palette.textMuted else palette.textSecondary,
                                    modifier = Modifier.clickable(enabled = !isDefaultPersona) {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        showResetPromptConfirm = true
                                    },
                                )
                                Text(
                                    text = promptFeedback ?: "保存",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = palette.textPrimary,
                                    modifier = Modifier.clickable {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        val trimmed = customPrompt.trim()
                                        if (trimmed.isBlank() || trimmed == GenUiSystemPrompt.DEFAULT_PERSONA_PROMPT.trim()) {
                                            customPrompt = GenUiSystemPrompt.DEFAULT_PERSONA_PROMPT
                                            coordinator.setCustomSystemPrompt("")
                                        } else {
                                            coordinator.setCustomSystemPrompt(trimmed)
                                        }
                                        promptFeedback = "已保存"
                                        scope.launch {
                                            delay(1500)
                                            if (promptFeedback == "已保存") promptFeedback = null
                                        }
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SettingsGroupCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PaperLineField(
                                    value = customPrompt,
                                    onValueChange = {
                                        customPrompt = it
                                        if (promptFeedback != null) promptFeedback = null
                                    },
                                    placeholder = "输入自定义人格与讲解风格指令",
                                    singleLine = false,
                                    onFocused = {
                                        scope.launch {
                                            delay(260)
                                            settingsScrollState.animateScrollTo(settingsScrollState.maxValue)
                                        }
                                    },
                                )

                            }
                        }

                        // ── 5. 记忆与上下文 ──
                        Spacer(Modifier.height(22.dp))
                        SettingsSectionHeader(
                            title = "记忆与上下文",
                            actionLabel = if (userMemories.size < ChatRepository.MAX_MEMORIES) "+ 添加记忆" else null,
                            onAction = if (userMemories.size < ChatRepository.MAX_MEMORIES) {
                                { showAddMemoryDialog = true }
                            } else {
                                null
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                        SettingsGroupCard {
                            // 上下文自动压缩（总开关 + 单格可填写阈值 + 恢复默认）
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { coordinator.setContextCompactEnabled(!settings.contextCompactEnabled) },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "上下文自动压缩",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                    )
                                    Switch(
                                        checked = settings.contextCompactEnabled,
                                        onCheckedChange = { coordinator.setContextCompactEnabled(it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = palette.canvas,
                                            checkedTrackColor = palette.textPrimary,
                                            uncheckedThumbColor = palette.textSecondary,
                                            uncheckedTrackColor = palette.canvas,
                                            uncheckedBorderColor = palette.hairline,
                                        ),
                                    )
                                }
                                AnimatedVisibility(
                                    visible = settings.contextCompactEnabled,
                                    enter = expandVertically(tween(200)) + fadeIn(tween(160)),
                                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                                ) {
                                    val isDefaultThreshold = settings.contextCompactThreshold == AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD &&
                                        compactThresholdInput.trim() == AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD.toString()
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "触发阈值（Tokens）",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = palette.textSecondary,
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "恢复默认",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (isDefaultThreshold) palette.textMuted else palette.textSecondary,
                                                    modifier = Modifier.clickable(enabled = !isDefaultThreshold) {
                                                        focusManager.clearFocus()
                                                        keyboardController?.hide()
                                                        compactThresholdInput = AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD.toString()
                                                        coordinator.setContextCompactThreshold(AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD)
                                                        compactSavedFeedback = true
                                                        scope.launch {
                                                            delay(1200)
                                                            compactSavedFeedback = false
                                                        }
                                                    },
                                                )
                                                Text(
                                                    text = if (compactSavedFeedback) "已保存" else "保存",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                                    color = palette.textPrimary,
                                                    modifier = Modifier.clickable {
                                                        focusManager.clearFocus()
                                                        keyboardController?.hide()
                                                        val parsed = compactThresholdInput.trim().toIntOrNull()
                                                            ?: AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD
                                                        val clamped = parsed.coerceIn(4000, 1_000_000)
                                                        compactThresholdInput = clamped.toString()
                                                        coordinator.setContextCompactThreshold(clamped)
                                                        compactSavedFeedback = true
                                                        scope.launch {
                                                            delay(1200)
                                                            compactSavedFeedback = false
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                        PaperLineField(
                                            value = compactThresholdInput,
                                            onValueChange = { raw ->
                                                compactThresholdInput = raw.filter { it.isDigit() }.take(7)
                                                compactSavedFeedback = false
                                            },
                                            placeholder = "默认 ${AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD}",
                                            keyboardType = KeyboardType.Number,
                                            onFocused = {
                                                scope.launch {
                                                    delay(260)
                                                    settingsScrollState.animateScrollTo(settingsScrollState.maxValue)
                                                }
                                            },
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.75.dp,
                                color = palette.hairline,
                            )

                            // 记忆开关
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { coordinator.setLongTermMemoryEnabled(!settings.longTermMemoryEnabled) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "记忆（${userMemories.size}/${ChatRepository.MAX_MEMORIES}）",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary,
                                )
                                Switch(
                                    checked = settings.longTermMemoryEnabled,
                                    onCheckedChange = { coordinator.setLongTermMemoryEnabled(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = palette.canvas,
                                        checkedTrackColor = palette.textPrimary,
                                        uncheckedThumbColor = palette.textSecondary,
                                        uncheckedTrackColor = palette.canvas,
                                        uncheckedBorderColor = palette.hairline,
                                    ),
                                )
                            }

                            if (userMemories.isNotEmpty()) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.75.dp,
                                    color = palette.hairline,
                                )
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "已保存记忆",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textMuted,
                                        )
                                        Text(
                                            text = "清空全部",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.danger,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { showClearMemoriesConfirm = true }
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                        )
                                    }
                                    userMemories.forEach { mem ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(palette.canvas)
                                                .border(0.75.dp, palette.hairline, RoundedCornerShape(10.dp))
                                                .clickable { editingMemory = mem }
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = mem.content,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = palette.textPrimary,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "删除记忆",
                                                tint = palette.textMuted,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable { coordinator.deleteUserMemory(mem.id) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(28.dp))
                        Text(
                            text = "Lumina v2.9.2 · Ivory Tide · AGPL-3.0",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textMuted,
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(bottom = 28.dp),
                        )
                    }
                }
            }
        }
    }

    if (showAddMemoryDialog || editingMemory != null) {
        val target = editingMemory
        var draft by remember(target?.id, showAddMemoryDialog) { mutableStateOf(target?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = {
                showAddMemoryDialog = false
                editingMemory = null
            },
            containerColor = palette.floatingSurface,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = if (target == null) "添加记忆" else "编辑记忆",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(ChatRepository.MAX_MEMORY_CHARS) },
                        placeholder = { Text("例如：自动化大三，偏好先讲物理直觉再推公式") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4,
                        shape = RoundedCornerShape(10.dp),
                    )
                    Text(
                        text = "${draft.length}/${ChatRepository.MAX_MEMORY_CHARS}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draft.trim().isNotEmpty(),
                    onClick = {
                        if (target == null) {
                            coordinator.addUserMemory(draft)
                        } else {
                            coordinator.updateUserMemory(target.id, draft)
                        }
                        showAddMemoryDialog = false
                        editingMemory = null
                    },
                ) { Text("保存", color = palette.textPrimary) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAddMemoryDialog = false
                        editingMemory = null
                    },
                ) { Text("取消", color = palette.textSecondary) }
            },
        )
    }

    if (showClearMemoriesConfirm) {
        AlertDialog(
            onDismissRequest = { showClearMemoriesConfirm = false },
            containerColor = palette.floatingSurface,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text("清空全部记忆？", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
            },
            text = {
                Text(
                    text = "将删除已记录的 ${userMemories.size} 条记忆，不会影响历史聊天记录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        coordinator.clearUserMemories()
                        showClearMemoriesConfirm = false
                    },
                ) { Text("清空", color = palette.danger) }
            },
            dismissButton = {
                TextButton(onClick = { showClearMemoriesConfirm = false }) {
                    Text("取消", color = palette.textSecondary)
                }
            },
        )
    }

    if (showResetPromptConfirm) {
        AlertDialog(
            onDismissRequest = { showResetPromptConfirm = false },
            containerColor = palette.floatingSurface,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "恢复默认人格指令",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                )
            },
            text = {
                Text(
                    text = "确定将人格指令恢复为默认的学习助手设定吗？当前修改的内容将被覆盖。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetPromptConfirm = false
                        customPrompt = GenUiSystemPrompt.DEFAULT_PERSONA_PROMPT
                        coordinator.setCustomSystemPrompt("")
                        promptFeedback = "已恢复"
                        scope.launch {
                            delay(1500)
                            if (promptFeedback == "已恢复") promptFeedback = null
                        }
                    },
                ) {
                    Text("确认恢复", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetPromptConfirm = false }) {
                    Text("取消", color = palette.textSecondary)
                }
            },
        )
    }

    if (showBgKeepAliveGuide) {
        BackgroundKeepAliveGuideDialog(
            isBasicReady = bgKeepAliveReady,
            onDismiss = { showBgKeepAliveGuide = false },
            onRequestSystemExemption = {
                showBgKeepAliveGuide = false
                onRequestBackgroundKeepAlive()
            },
            onOpenAppDetails = {
                showBgKeepAliveGuide = false
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
                runCatching { context.startActivity(intent) }
            },
        )
    }
}

@Composable
private fun SettingsSectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = LocalLuminaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = palette.sectionAccent,
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = palette.textPrimary,
                modifier = Modifier.clickable(onClick = onAction),
            )
        }
    }
}

@Composable
private fun SettingsGroupCard(
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalLuminaPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.userBubble.copy(alpha = 0.72f))
            .border(0.75.dp, palette.hairline, RoundedCornerShape(16.dp)),
        content = content,
    )
}

@Composable
private fun SettingsActionRow(
    title: String,
    statusLabel: String,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isActive) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(palette.tideListeningDeep),
                )
            }
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (isActive) palette.textPrimary else palette.textSecondary,
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun BackgroundKeepAliveGuideDialog(
    isBasicReady: Boolean,
    onDismiss: () -> Unit,
    onRequestSystemExemption: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val brandKey = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
    val (oemTitle, oemPath) = remember(brandKey) {
        when {
            "vivo" in brandKey || "iqoo" in brandKey ->
                "vivo / iQOO" to "应用详情 → 电量 → 后台耗电管理 → 选「允许后台高耗电」（不要选「智能控制」），并关闭「暂停闲置应用的活动」。"
            "xiaomi" in brandKey || "redmi" in brandKey || "poco" in brandKey ->
                "小米 / Redmi" to "应用详情 → 省电策略 → 选「无限制」（不要选「智能限制」），并开启「自启动」。"
            "oppo" in brandKey || "oneplus" in brandKey || "realme" in brandKey ->
                "OPPO / 一加 / 真我" to "应用详情 → 耗电管理 → 开启「允许完全后台行为」，并开启「允许自启动」。"
            "honor" in brandKey || "huawei" in brandKey ->
                "荣耀 / 华为" to "应用详情 → 耗电详情 → 应用启动管理 → 关闭「自动管理」，打开「允许后台活动」与「自启动」。"
            "samsung" in brandKey ->
                "三星" to "应用详情 → 电池 → 选「不受限制」（不要选「已优化」）。"
            else ->
                "通用设置" to "应用详情 → 电池 / 耗电管理 → 选「允许后台高耗电」或「无限制」（不要保留在「智能控制 / 优化」）。"
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(palette.surface)
                .border(0.75.dp, palette.hairline, RoundedCornerShape(22.dp))
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "后台持续生成",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary,
            )
            Text(
                text = "系统默认的「智能后台耗电」会在切后台几秒后断网，请按以下两步放行：",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.userBubble)
                    .border(0.75.dp, palette.hairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "1. 开启通知与系统电池豁免",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary,
                )
                Text(
                    text = if (isBasicReady) "已完成基础放行，退后台时通知栏会显示生成状态。" else "点击下方「去授权」先放行基础权限。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
                Text(
                    text = "2. 允许后台高耗电（$oemTitle）",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary,
                )
                Text(
                    text = oemPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isBasicReady) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .border(0.75.dp, palette.hairline, RoundedCornerShape(12.dp))
                            .clickable { onOpenAppDetails() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "去设置",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textPrimary,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.textPrimary)
                            .clickable { onRequestSystemExemption() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "去授权",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.canvas,
                            maxLines = 1,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .border(0.75.dp, palette.hairline, RoundedCornerShape(12.dp))
                            .clickable { onDismiss() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "关闭",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textSecondary,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.textPrimary)
                            .clickable { onOpenAppDetails() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "去设置",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.canvas,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderEditorPane(
    existing: ProviderEntity?,
    existingApiKey: String,
    onSave: (ProviderEntity, String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val palette = LocalLuminaPalette.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val initialType = when (existing?.type) {
        LlmProviderType.ANTHROPIC.name -> LlmProviderType.ANTHROPIC.name
        LlmProviderType.GEMINI.name -> LlmProviderType.GEMINI.name
        else -> LlmProviderType.OPENAI.name
    }

    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var type by remember(existing?.id) { mutableStateOf(initialType) }
    var baseUrl by remember(existing?.id) { mutableStateOf(existing?.baseUrl ?: "") }
    var apiKey by remember(existing?.id) { mutableStateOf(existingApiKey) }
    var modelsCsv by remember(existing?.id) { mutableStateOf(existing?.modelsCsv ?: "") }
    var temperature by remember(existing?.id) { mutableStateOf(existing?.temperature?.toString() ?: "0.7") }
    var maxTokensText by remember(existing?.id) { mutableStateOf(existing?.maxTokens?.toString() ?: "") }

    var fetchedModels by remember(existing?.id) { mutableStateOf<List<String>>(emptyList()) }
    var modelSearch by remember(existing?.id) { mutableStateOf("") }
    var isFetching by remember(existing?.id) { mutableStateOf(false) }
    var fetchError by remember(existing?.id) { mutableStateOf<String?>(null) }

    val selectedModelSet = remember(modelsCsv) {
        modelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
    }
    val canSave = baseUrl.isNotBlank() && selectedModelSet.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = if (existing == null) "添加模型接口" else "编辑模型接口",
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 28.sp),
            color = palette.textPrimary,
        )

        // Plain-word protocol selector with Ink underline
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("接口协议", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = palette.sectionAccent)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                listOf(
                    LlmProviderType.OPENAI.name to "OpenAI",
                    LlmProviderType.ANTHROPIC.name to "Anthropic",
                    LlmProviderType.GEMINI.name to "Gemini",
                ).forEach { (code, label) ->
                    val sel = type == code
                    Column(
                        modifier = Modifier.clickable { type = code },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (sel) palette.textPrimary else palette.textSecondary,
                        )
                        Spacer(Modifier.height(5.dp))
                        Box(
                            modifier = Modifier
                                .width(if (sel) 24.dp else 0.dp)
                                .height(1.5.dp)
                                .background(if (sel) palette.textPrimary else Color.Transparent),
                        )
                    }
                }
            }
        }

        PaperLabeledField("名称", name, { name = it }, "自定义名称（可选）")
        PaperLabeledField("Base URL", baseUrl, { baseUrl = it }, "https://...")
        PaperLabeledField("API Key", apiKey, { apiKey = it }, "sk-...", password = true)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("模型", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = palette.sectionAccent)
                Text(
                    text = if (isFetching) "获取中…" else "获取模型列表",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (baseUrl.isNotBlank() && !isFetching) palette.textPrimary else palette.textMuted,
                    modifier = Modifier.clickable(enabled = !isFetching && baseUrl.isNotBlank()) {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        isFetching = true
                        fetchError = null
                        scope.launch {
                            val result = LlmModelFetcher.fetchModels(
                                type = LlmProviderType.valueOf(type),
                                baseUrl = baseUrl,
                                apiKey = apiKey.trim(),
                            )
                            isFetching = false
                            result.onSuccess { list ->
                                if (list.isEmpty()) {
                                    fetchError = "接口未返回可用模型，请手动输入"
                                } else {
                                    fetchedModels = list
                                    if (modelsCsv.isBlank()) {
                                        modelsCsv = list.first()
                                    }
                                }
                            }.onFailure { err ->
                                fetchError = err.message ?: "获取模型失败"
                            }
                        }
                    },
                )
            }

            fetchError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
            }

            if (fetchedModels.isNotEmpty()) {
                if (fetchedModels.size > 6) {
                    PaperLineField(
                        value = modelSearch,
                        onValueChange = { modelSearch = it },
                        placeholder = "筛选模型 (${fetchedModels.size})",
                    )
                }
                val filtered = remember(fetchedModels, modelSearch) {
                    val q = modelSearch.trim().lowercase()
                    if (q.isEmpty()) fetchedModels else fetchedModels.filter { it.lowercase().contains(q) }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    filtered.forEach { modelId ->
                        val checked = modelId in selectedModelSet
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val next = selectedModelSet.toMutableList()
                                    if (checked) next.remove(modelId) else next.add(modelId)
                                    modelsCsv = next.joinToString(",")
                                }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (checked) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(18.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(palette.tideListening, palette.tideListeningDeep),
                                            ),
                                        ),
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (checked) palette.textPrimary else palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
                    }
                }
            }

            PaperLineField(
                value = modelsCsv,
                onValueChange = { modelsCsv = it },
                placeholder = "点击上方获取模型，或手动输入模型 ID（逗号分隔）",
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(modifier = Modifier.weight(1f)) {
                PaperLabeledField("Temperature", temperature, { temperature = it }, "0.7")
            }
            Box(modifier = Modifier.weight(1f)) {
                PaperLabeledField("Max Tokens", maxTokensText, { maxTokensText = it }, "留空不限制")
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onDelete != null) {
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(CircleShape)
                        .border(1.dp, palette.hairline, CircleShape)
                        .clickable { onDelete() }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("删除", style = MaterialTheme.typography.labelLarge, color = palette.textSecondary)
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(if (canSave) palette.textPrimary else palette.hairline)
                    .clickable(enabled = canSave) {
                        val parsedModels = modelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        val firstModel = parsedModels.firstOrNull().orEmpty()
                        val entity = ProviderEntity(
                            id = existing?.id ?: UUID.randomUUID().toString(),
                            name = name.trim().ifBlank { firstModel.ifBlank { "API" } },
                            type = type,
                            baseUrl = baseUrl.trim(),
                            modelsCsv = parsedModels.joinToString(","),
                            defaultModel = firstModel,
                            temperature = temperature.toDoubleOrNull() ?: 0.7,
                            maxTokens = maxTokensText.trim().toIntOrNull(),
                            updatedAt = System.currentTimeMillis(),
                        )
                        onSave(entity, apiKey.trim())
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "保存",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = if (canSave) {
                        if (palette.isDark) Color(0xFF1F1E1B) else Color.White
                    } else {
                        palette.textMuted
                    },
                )
            }
        }
    }
}

@Composable
private fun PaperLabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    password: Boolean = false,
) {
    val palette = LocalLuminaPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
        PaperLineField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            password = password,
        )
    }
}

@Composable
private fun PaperLineField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = true,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    onFocused: (() -> Unit)? = null,
) {
    val palette = LocalLuminaPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 42.dp else 72.dp)
                .padding(vertical = 8.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                cursorBrush = SolidColor(palette.textPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        if (state.isFocused) onFocused?.invoke()
                    },
            )
        }
        HorizontalDivider(thickness = 1.dp, color = palette.hairline)
    }
}
