package com.genui.learn.feature.chat

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.genui.learn.core.data.ConversationEntity
import com.genui.learn.core.data.ProviderEntity
import com.genui.learn.core.design.DrawerGestureLock
import com.genui.learn.core.design.LocalDrawerGestureLock
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.LuminaIcons
import com.genui.learn.core.design.luminaSoftShadow
import com.genui.learn.core.llm.LlmProviderType
import com.genui.learn.core.llm.ReasoningCapabilityResolver
import com.genui.learn.core.llm.ReasoningEffort
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class IvoryScreen {
    CHAT,
    SETTINGS,
}

private enum class HistoryFilter(val label: String) {
    ALL("全部"),
    TODAY("今天"),
    RECENT("近 7 天"),
    EARLIER("更早"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainChatScreen(
    coordinator: ChatCoordinator,
    onToggleFloatingWindow: (Boolean) -> Unit,
    onRequestRegionCapture: () -> Unit,
    isAccessibilityCaptureEnabled: () -> Boolean = { false },
    onOpenAccessibilitySettings: () -> Unit = {},
    isBackgroundKeepAliveReady: () -> Boolean = { true },
    onRequestBackgroundKeepAlive: () -> Unit = {},
) {
    val palette = LocalLuminaPalette.current
    val scope = rememberCoroutineScope()
    val conversations by coordinator.conversations.collectAsStateWithLifecycle()
    val activeConvId by coordinator.activeConversationId.collectAsStateWithLifecycle()
    val isTemporaryChat by coordinator.isTemporaryChat.collectAsStateWithLifecycle()
    val providers by coordinator.providers.collectAsStateWithLifecycle()
    val settings by coordinator.settings.collectAsStateWithLifecycle()
    val searchQuery by coordinator.searchQuery.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var screen by remember { mutableStateOf(IvoryScreen.CHAT) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showInlineCamera by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerWidth = minOf((configuration.smallestScreenWidthDp * 0.84f).dp, 340.dp)
    var lastOrientation by remember { mutableIntStateOf(configuration.orientation) }
    var drawerClosedBeforeRotate by remember { mutableStateOf(true) }
    SideEffect {
        if (configuration.orientation == lastOrientation) {
            drawerClosedBeforeRotate = drawerState.isClosed
        }
    }
    LaunchedEffect(configuration.orientation, configuration.screenWidthDp) {
        if (configuration.orientation != lastOrientation) {
            lastOrientation = configuration.orientation
            if (drawerClosedBeforeRotate) {
                drawerState.snapTo(DrawerValue.Closed)
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 5),
    ) { uris ->
        uris.forEach { coordinator.addImageUri(it) }
    }
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) coordinator.addDocumentUri(context, uri)
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showInlineCamera = true
        } else {
            Toast.makeText(context, "需要相机权限才能拍照提问", Toast.LENGTH_SHORT).show()
        }
    }
    val openInlineCamera: () -> Unit = {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            showInlineCamera = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    BackHandler(enabled = drawerState.isOpen || screen != IvoryScreen.CHAT) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            screen != IvoryScreen.CHAT -> screen = IvoryScreen.CHAT
        }
    }

    val activeProvider = providers.find { it.id == settings.activeProviderId } ?: providers.firstOrNull()
    val activeModelLabel = settings.activeModel?.takeIf { it.isNotBlank() }
        ?: activeProvider?.defaultModel?.takeIf { it.isNotBlank() }
        ?: "配置模型"
    val activeProviderType = remember(activeProvider?.type) {
        runCatching { LlmProviderType.valueOf(activeProvider?.type ?: "") }
            .getOrDefault(LlmProviderType.OPENAI)
    }
    val requestedEffort = remember(settings.reasoningEffort) {
        ReasoningEffort.fromWire(settings.reasoningEffort)
    }
    val effectiveEffort = remember(activeProviderType, activeModelLabel, requestedEffort) {
        ReasoningCapabilityResolver.resolveEffective(activeProviderType, activeModelLabel, requestedEffort)
    }

    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            fadeIn(tween(260)) togetherWith fadeOut(tween(220))
        },
        label = "ivory_screen_crossfade",
        modifier = Modifier.fillMaxSize().background(palette.canvas),
    ) { currentScreen ->
        when (currentScreen) {
            IvoryScreen.SETTINGS -> {
                SettingsScreen(
                    coordinator = coordinator,
                    onBack = { screen = IvoryScreen.CHAT },
                    onToggleFloatingWindow = onToggleFloatingWindow,
                    isAccessibilityCaptureEnabled = isAccessibilityCaptureEnabled,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    isBackgroundKeepAliveReady = isBackgroundKeepAliveReady,
                    onRequestBackgroundKeepAlive = onRequestBackgroundKeepAlive,
                )
            }
            IvoryScreen.CHAT -> {
                val drawerGestureLock = remember { DrawerGestureLock() }
                CompositionLocalProvider(LocalDrawerGestureLock provides drawerGestureLock) {
                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        gesturesEnabled = drawerState.isOpen || !drawerGestureLock.isLocked,
                    scrimColor = Color.Black.copy(alpha = if (palette.isDark) 0.52f else 0.28f),
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerContainerColor = palette.canvas,
                            drawerContentColor = palette.textPrimary,
                            drawerShape = RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp),
                            windowInsets = WindowInsets(0),
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(drawerWidth),
                        ) {
                            HistoryDrawerContent(
                                conversations = conversations,
                                activeId = activeConvId,
                                searchQuery = searchQuery,
                                onSearchChange = coordinator::setSearchQuery,
                                onClose = { scope.launch { drawerState.close() } },
                                onNewChat = {
                                    coordinator.newConversation()
                                    scope.launch { drawerState.close() }
                                },
                                onSelect = { id ->
                                    coordinator.selectConversation(id)
                                    scope.launch { drawerState.close() }
                                },
                                onRename = coordinator::renameConversation,
                                onDelete = coordinator::deleteConversation,
                            )
                        }
                    },
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            ChatBody(
                                coordinator = coordinator,
                                compactMode = false,
                                topOverlayPadding = 60.dp,
                                onTakePhoto = openInlineCamera,
                                onPickImage = {
                                    imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                onPickFile = {
                                    filePicker.launch(arrayOf("*/*"))
                                },
                                onRequestRegionCapture = null,
                                modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
                            )
                        }

                        // Ivory Tide Top Bar: History (left) | Model Picker (center) | Floating + Settings Gear (right)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0.0f to palette.canvas,
                                            0.62f to palette.canvas,
                                            0.84f to palette.canvas.copy(alpha = 0.55f),
                                            1.0f to Color.Transparent,
                                        ),
                                    ),
                                )
                                .statusBarsPadding()
                                .padding(top = 4.dp, bottom = 24.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                // Left: History glyph (also opens via swipe-right anywhere)
                                IconButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = LuminaIcons.History,
                                        contentDescription = "历史对话",
                                        tint = palette.glyph,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }

                                // Center: Model name only (clean tap target to switch model)
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable {
                                                if (providers.isEmpty()) screen = IvoryScreen.SETTINGS else showModelSheet = true
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = activeModelLabel,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontSize = 15.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 185.dp),
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = "切换模型",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    if (showModelSheet) {
                                        IvoryModelPickerDropdown(
                                            providers = providers,
                                            activeProviderId = settings.activeProviderId ?: activeProvider?.id,
                                            activeModel = activeModelLabel,
                                            activeProviderType = activeProviderType,
                                            selectedEffort = requestedEffort,
                                            onSelectEffort = { effort ->
                                                coordinator.setReasoningEffort(effort.wireValue)
                                            },
                                            onSelectModel = { provId, model ->
                                                coordinator.switchModel(provId, model)
                                                val targetProv = providers.find { it.id == provId }
                                                val targetType = runCatching { LlmProviderType.valueOf(targetProv?.type ?: "") }
                                                    .getOrDefault(LlmProviderType.OPENAI)
                                                val clamped = ReasoningCapabilityResolver.resolveEffective(targetType, model, requestedEffort)
                                                if (requestedEffort != ReasoningEffort.DEFAULT && clamped != requestedEffort) {
                                                    coordinator.setReasoningEffort(clamped?.wireValue)
                                                }
                                                showModelSheet = false
                                            },
                                            onManageProviders = {
                                                showModelSheet = false
                                                screen = IvoryScreen.SETTINGS
                                            },
                                            onDismiss = { showModelSheet = false },
                                        )
                                    }
                                }

                                // Right: Temporary Chat + Floating Window + Settings Gear
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { coordinator.toggleTemporaryChat() },
                                        modifier = Modifier.size(42.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(if (isTemporaryChat) palette.textPrimary else Color.Transparent),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.VisibilityOff,
                                                contentDescription = if (isTemporaryChat) "退出临时聊天" else "临时聊天",
                                                tint = if (isTemporaryChat) palette.canvas else palette.glyph,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onToggleFloatingWindow(true) },
                                        modifier = Modifier.size(42.dp),
                                    ) {
                                        Icon(
                                            imageVector = LuminaIcons.FloatingWindow,
                                            contentDescription = "悬浮窗",
                                            tint = palette.glyph,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { screen = IvoryScreen.SETTINGS },
                                        modifier = Modifier.size(42.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Settings,
                                            contentDescription = "设置",
                                            tint = palette.glyph,
                                            modifier = Modifier.size(23.dp),
                                        )
                                    }
                                }
                            }
                        }

                        // ChatGPT-style bottom-sheet inline camera overlay
                        InlineCameraSheet(
                            visible = showInlineCamera,
                            onCaptured = { bitmap ->
                                coordinator.addBitmapAttachment(bitmap)
                            },
                            onDismiss = { showInlineCamera = false },
                        )
                    }
                }
                }
            }
        }
    }


}

/**
 * Swipeable Ivory Tide History Drawer:
 * Opens smoothly via swipe-right gesture or top-left History button, with clear
 * highlighted card styling on the currently active conversation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryDrawerContent(
    conversations: List<ConversationEntity>,
    activeId: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onClose: () -> Unit,
    onNewChat: () -> Unit,
    onSelect: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val palette = LocalLuminaPalette.current
    var activeFilter by remember { mutableStateOf(HistoryFilter.ALL) }
    var showSearch by remember { mutableStateOf(searchQuery.isNotEmpty()) }
    var actionTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var renamingTarget by remember { mutableStateOf<ConversationEntity?>(null) }

    val startOfToday = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val sevenDaysAgo = startOfToday - 6L * 24L * 60L * 60L * 1000L

    val filtered = remember(conversations, activeFilter) {
        when (activeFilter) {
            HistoryFilter.ALL -> conversations
            HistoryFilter.TODAY -> conversations.filter { it.updatedAt >= startOfToday }
            HistoryFilter.RECENT -> conversations.filter { it.updatedAt in sevenDaysAgo until startOfToday }
            HistoryFilter.EARLIER -> conversations.filter { it.updatedAt < sevenDaysAgo }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Top bar: title + search & close buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 10.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = LuminaIcons.LuminaMark,
                        contentDescription = "Lumina",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Lumina",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (showSearch && searchQuery.isNotEmpty()) {
                                onSearchChange("")
                            } else {
                                showSearch = !showSearch
                            }
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "搜索",
                            tint = palette.glyph,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.ChevronLeft,
                            contentDescription = "收起侧栏",
                            tint = palette.glyph,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
            ) {
                AnimatedVisibility(visible = showSearch) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                            cursorBrush = SolidColor(palette.textPrimary),
                            decorationBox = { inner ->
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                    if (searchQuery.isEmpty()) {
                                        Text("搜索对话标题…", style = MaterialTheme.typography.labelLarge, color = palette.textMuted)
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HorizontalDivider(thickness = 1.dp, color = palette.hairline)
                    }
                }

                // Plain-word filter row
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HistoryFilter.entries.forEach { filter ->
                        val selected = activeFilter == filter
                        Column(
                            modifier = Modifier
                                .clickable { activeFilter = filter }
                                .padding(bottom = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = filter.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) palette.textPrimary else palette.textSecondary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(if (selected) 20.dp else 0.dp)
                                    .height(1.5.dp)
                                    .background(if (selected) palette.textPrimary else Color.Transparent),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 40.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    Text(
                        text = if (searchQuery.isBlank()) "这里还没有对话记录。" else "没有找到匹配的对话。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 10.dp,
                        bottom = 108.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.id }) { conv ->
                        val isSelected = conv.id == activeId
                        val bucketLabel = when {
                            conv.updatedAt >= startOfToday -> "今天"
                            conv.updatedAt >= sevenDaysAgo -> "近 7 天"
                            else -> "更早"
                        }
                        val timeText = remember(conv.updatedAt, bucketLabel) {
                            val fmt = if (bucketLabel == "今天") {
                                SimpleDateFormat("HH:mm", Locale.getDefault())
                            } else {
                                SimpleDateFormat("MM月dd日", Locale.getDefault())
                            }
                            "$bucketLabel · ${fmt.format(Date(conv.updatedAt))}"
                        }

                        val rowShape = RoundedCornerShape(14.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(if (isSelected) palette.surfaceSubtle else Color.Transparent)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = palette.textPrimary.copy(alpha = 0.16f),
                                            shape = rowShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onSelect(conv.id) }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Highlighted solid Ink indicator on active conversation
                            Box(
                                modifier = Modifier
                                    .width(if (isSelected) 3.5.dp else 2.dp)
                                    .height(if (isSelected) 34.dp else 24.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) palette.textPrimary else palette.hairline),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (isSelected) palette.textPrimary else palette.textReply,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = timeText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary,
                                )
                            }
                            IconButton(
                                onClick = { actionTarget = conv },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreHoriz,
                                    contentDescription = "更多操作",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compact floating "新对话" pill at bottom of drawer
        Surface(
            shape = CircleShape,
            color = palette.floatingSurface,
            shadowElevation = 0.dp,
            border = BorderStroke(0.75.dp, palette.capsuleStroke),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
                .luminaSoftShadow(elevation = 14.dp, shape = CircleShape, isDark = palette.isDark)
                .clip(CircleShape)
                .clickable(onClick = onNewChat),
        ) {
            Row(
                modifier = Modifier.padding(start = 5.dp, top = 5.dp, bottom = 5.dp, end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.textPrimary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = if (palette.isDark) Color(0xFF1F1E1B) else Color.White,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Text(
                    text = "新对话",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = palette.textPrimary,
                )
            }
        }
    }

    actionTarget?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            containerColor = palette.canvas,
            dragHandle = { BottomSheetDefaults.DragHandle(color = palette.hairline) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 26.dp)
                    .padding(bottom = 26.dp),
            ) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            actionTarget = null
                            renamingTarget = target
                        }
                        .padding(vertical = 16.dp),
                ) {
                    Text("重命名对话", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                }
                HorizontalDivider(thickness = 1.dp, color = palette.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            actionTarget = null
                            onDelete(target.id)
                        }
                        .padding(vertical = 16.dp),
                ) {
                    Text("删除对话", style = MaterialTheme.typography.titleSmall, color = palette.textSecondary)
                }
            }
        }
    }

    renamingTarget?.let { target ->
        var newName by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renamingTarget = null },
            containerColor = palette.floatingSurface,
            shape = RoundedCornerShape(18.dp),
            title = { Text("重命名对话", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = { onRename(target.id, newName); renamingTarget = null }) {
                    Text("保存", color = palette.textPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingTarget = null }) {
                    Text("取消", color = palette.textSecondary)
                }
            },
        )
    }
}

@Composable
private fun IvoryModelPickerDropdown(
    providers: List<ProviderEntity>,
    activeProviderId: String?,
    activeModel: String,
    activeProviderType: LlmProviderType,
    selectedEffort: ReasoningEffort,
    onSelectEffort: (ReasoningEffort) -> Unit,
    onSelectModel: (String, String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onManageProviders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val density = LocalDensity.current
    val topOffsetPx = with(density) { 44.dp.roundToPx() }

    val reasoningProfile = remember(activeProviderType, activeModel) {
        ReasoningCapabilityResolver.resolve(activeProviderType, activeModel)
    }
    val effectiveSelected = remember(reasoningProfile, selectedEffort) {
        if (selectedEffort == ReasoningEffort.DEFAULT) {
            ReasoningEffort.DEFAULT
        } else {
            ReasoningCapabilityResolver.resolveEffective(activeProviderType, activeModel, selectedEffort)
                ?: ReasoningEffort.DEFAULT
        }
    }
    val nonEmptyProviders = remember(providers) {
        providers.mapNotNull { prov ->
            val models = prov.modelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (models.isNotEmpty()) prov to models else null
        }
    }
    val showProviderHeader = nonEmptyProviders.size > 1
    val hasReasoning = reasoningProfile.supportedLevels.isNotEmpty()
    val visibleLevels = remember(reasoningProfile) {
        listOf(ReasoningEffort.DEFAULT) + ReasoningEffort.entries.filter {
            it != ReasoningEffort.DEFAULT && it in reasoningProfile.supportedLevels
        }
    }

    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, topOffsetPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        val dropShape = RoundedCornerShape(18.dp)
        Row(
            modifier = Modifier
                .width(if (hasReasoning) 292.dp else 224.dp)
                .heightIn(max = 280.dp)
                .height(IntrinsicSize.Min)
                .luminaSoftShadow(elevation = 14.dp, shape = dropShape, isDark = palette.isDark)
                .clip(dropShape)
                .background(palette.floatingSurface)
                .border(0.75.dp, palette.capsuleStroke, dropShape)
                .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            // Left column: models list
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                nonEmptyProviders.forEachIndexed { idx, (prov, models) ->
                    if (showProviderHeader) {
                        Text(
                            text = prov.name,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                start = 10.dp,
                                end = 8.dp,
                                top = if (idx == 0) 4.dp else 8.dp,
                                bottom = 2.dp,
                            ),
                        )
                    }
                    models.forEach { modelId ->
                        val isSelected = prov.id == activeProviderId && modelId == activeModel
                        val rowShape = RoundedCornerShape(10.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(if (isSelected) palette.surfaceSubtle else Color.Transparent)
                                .clickable { onSelectModel(prov.id, modelId) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (isSelected) palette.textPrimary else palette.textReply,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (hasReasoning) {
                VerticalDivider(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    thickness = 0.75.dp,
                    color = palette.hairline,
                )

                // Right column: vertical reasoning effort options
                Column(
                    modifier = Modifier
                        .width(74.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    visibleLevels.forEach { level ->
                        val isActive = effectiveSelected == level
                        val rowShape = RoundedCornerShape(10.dp)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(if (isActive) palette.textPrimary else Color.Transparent)
                                .clickable { onSelectEffort(level) }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = level.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (isActive) {
                                    if (palette.isDark) Color(0xFF1F1E1B) else Color.White
                                } else {
                                    palette.textSecondary
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
