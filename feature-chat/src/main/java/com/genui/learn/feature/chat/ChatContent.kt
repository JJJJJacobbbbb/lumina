package com.genui.learn.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.genui.learn.core.data.AttachmentEntity
import com.genui.learn.core.data.MessageEntity
import com.genui.learn.core.design.IvoryTideBackground
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.OrbState
import com.genui.learn.core.design.ThinkingOrb
import com.genui.learn.core.design.LuminaIcons
import com.genui.learn.core.design.TideState
import com.genui.learn.core.design.luminaSoftShadow
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.text.style.TextOverflow
import com.genui.learn.core.genui.*
import com.genui.learn.core.llm.TokenUsage
import com.genui.learn.core.llm.WebSearchClassifier
import com.genui.learn.core.llm.WebSearchResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private enum class AutoScrollMode {
    IDLE,
    FOLLOW_TURN,
    PINNED_AT_TURN_TOP,
    USER_INTERRUPTED,
}

private data class StreamScrollSnapshot(
    val tick: Int,
    val contentEnd: Int,
    val bottomEdge: Int?,
    val anchorOffset: Int?,
    val lastVisibleIndex: Int,
    val sentinelIndex: Int,
)

private data class CachedMsgParse(
    val content: String,
    val status: String,
    val segments: List<MessageSegment>,
    val mdBlocksBySegId: Map<String, List<MdBlock>>,
)

private sealed interface ChatDisplayItem {
    val key: String
    val messageId: String
    val contentType: String
    val topGapDp: Int

    data class UserMsg(
        override val key: String,
        override val messageId: String,
        val message: MessageEntity,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "user"
    }

    data class Reasoning(
        override val key: String,
        override val messageId: String,
        val reasoning: String,
        val isThinkingNow: Boolean,
        val isLastMessage: Boolean,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "reasoning"
    }

    data class StreamingDot(
        override val key: String,
        override val messageId: String,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "dot"
    }

    data class MarkdownBlock(
        override val key: String,
        override val messageId: String,
        val block: MdBlock,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String
            get() = when (block) {
                is MdBlock.Math -> "md_math"
                is MdBlock.Code -> "md_code"
                is MdBlock.Table -> "md_table"
                else -> "md_text"
            }
    }

    data class PendingComp(
        override val key: String,
        override val messageId: String,
        override val topGapDp: Int,
        val previewTitle: String? = null,
    ) : ChatDisplayItem {
        override val contentType: String get() = "genui_pending"
    }

    data class DeclarativeComp(
        override val key: String,
        override val messageId: String,
        val scopeKey: String,
        val spec: GenUiSpec,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "genui_decl"
    }

    data class DynamicComp(
        override val key: String,
        override val messageId: String,
        val htmlBundle: String,
        val title: String?,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "genui_dyn"
    }

    data class CompError(
        override val key: String,
        override val messageId: String,
        val message: MessageEntity,
        val reason: String,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "genui_err"
    }

    data class AssistantFooter(
        override val key: String,
        override val messageId: String,
        val message: MessageEntity,
        override val topGapDp: Int,
    ) : ChatDisplayItem {
        override val contentType: String get() = "footer"
    }
}

@Composable
fun ChatBody(
    coordinator: ChatCoordinator,
    compactMode: Boolean = false,
    topOverlayPadding: Dp = 0.dp,
    onTakePhoto: (() -> Unit)? = null,
    onPickImage: (() -> Unit)? = null,
    onPickFile: (() -> Unit)? = null,
    onRequestRegionCapture: (() -> Unit)? = null,
    onMessageSent: (() -> Unit)? = null,
    floatingActionDock: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val context = LocalContext.current
    val density = LocalDensity.current

    LaunchedEffect(Unit) {
        delay(350)
        KatexWebViewPool.prewarm(context, count = 2)
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val activeConvId by coordinator.activeSessionId.collectAsStateWithLifecycle()
    val isTemporaryChat by coordinator.isTemporaryChat.collectAsStateWithLifecycle()
    val messages by coordinator.messages.collectAsStateWithLifecycle()
    val pendingAttachments by coordinator.pendingAttachments.collectAsStateWithLifecycle()
    val pendingFiles by coordinator.pendingFiles.collectAsStateWithLifecycle()
    val isGenerating by coordinator.isGenerating.collectAsStateWithLifecycle()
    val errorBanner by coordinator.errorBanner.collectAsStateWithLifecycle()
    val searchingMessageId by coordinator.searchingMessageId.collectAsStateWithLifecycle()
    val webSourcesByMessage by coordinator.webSourcesByMessage.collectAsStateWithLifecycle()
    val cacheUsageByMessage by coordinator.cacheUsageByMessage.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var previewImagePath by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var snappedConvId by remember { mutableStateOf<String?>(null) }
    var autoScrollMode by remember { mutableStateOf(AutoScrollMode.IDLE) }
    var activeStreamMsgId by remember { mutableStateOf<String?>(null) }
    var settlingStreamId by remember { mutableStateOf<String?>(null) }
    var turnAnchorMsgId by remember { mutableStateOf<String?>(null) }
    var programmaticScrollJob by remember { mutableStateOf<Job?>(null) }
    var lastAlignedStreamId by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val rawNavBottomPx = WindowInsets.navigationBars.getBottom(density)
    var stableNavBottomPx by remember { mutableIntStateOf(rawNavBottomPx) }
    if (rawNavBottomPx > 0) {
        stableNavBottomPx = rawNavBottomPx
    }
    val navBottomPx = if (rawNavBottomPx > 0) rawNavBottomPx else stableNavBottomPx
    val latestImeBottomPx by rememberUpdatedState(imeBottomPx)

    val dismissKeyboard: () -> Unit = {
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    val parseCache = remember(activeConvId) { HashMap<String, CachedMsgParse>() }
    val displayItems = remember(messages, compactMode) {
        val out = ArrayList<ChatDisplayItem>(messages.size * 4)
        val lastMsgId = messages.lastOrNull()?.id
        val turnGap = if (compactMode) 14 else 22
        val blockGap = if (compactMode) 7 else 12
        messages.forEachIndexed { msgIdx, msg ->
            val msgTopGap = if (msgIdx == 0) 0 else turnGap
            if (msg.role == "USER") {
                out.add(ChatDisplayItem.UserMsg("u:${msg.id}", msg.id, msg, msgTopGap))
            } else {
                val isStreaming = msg.status == "STREAMING"
                var isFirstInMsg = true
                fun nextGap(innerGap: Int): Int {
                    val g = if (isFirstInMsg) msgTopGap else innerGap
                    isFirstInMsg = false
                    return g
                }

                if (msg.reasoning.isNotBlank()) {
                    out.add(
                        ChatDisplayItem.Reasoning(
                            key = "r:${msg.id}",
                            messageId = msg.id,
                            reasoning = msg.reasoning,
                            isThinkingNow = isStreaming && msg.content.isBlank(),
                            isLastMessage = msg.id == lastMsgId,
                            topGapDp = nextGap(8),
                        ),
                    )
                }

                val cached = parseCache[msg.id]
                val parsed = if (cached != null && cached.content == msg.content && cached.status == msg.status) {
                    cached
                } else {
                    val segs = GenUiStreamParser.parse(msg.content, isStreaming)
                    val blocksMap = HashMap<String, List<MdBlock>>()
                    segs.forEachIndexed { sIdx, seg ->
                        if (seg is MessageSegment.Markdown) {
                            val isLastSeg = sIdx == segs.lastIndex
                            blocksMap[seg.id] = parseMdBlocks(seg.content, isStreaming = isStreaming && isLastSeg)
                        }
                    }
                    CachedMsgParse(msg.content, msg.status, segs, blocksMap).also {
                        parseCache[msg.id] = it
                    }
                }

                if (parsed.segments.isEmpty() && isStreaming) {
                    if (msg.reasoning.isBlank()) {
                        out.add(ChatDisplayItem.StreamingDot("dot:${msg.id}", msg.id, nextGap(8)))
                    }
                } else {
                    parsed.segments.forEach { seg ->
                        when (seg) {
                            is MessageSegment.Markdown -> {
                                val blocks = parsed.mdBlocksBySegId[seg.id].orEmpty()
                                blocks.forEachIndexed { bIdx, block ->
                                    val prevBlock = if (bIdx > 0) blocks[bIdx - 1] else null
                                    val gap = mdBlockSpacingDp(prevBlock, block, compact = compactMode)
                                    out.add(
                                        ChatDisplayItem.MarkdownBlock(
                                            key = "b:${msg.id}:${seg.id}:$bIdx",
                                            messageId = msg.id,
                                            block = block,
                                            topGapDp = nextGap(gap),
                                        ),
                                    )
                                }
                            }
                            is MessageSegment.PendingComponent -> {
                                out.add(ChatDisplayItem.PendingComp("c:${msg.id}:${seg.id}", msg.id, nextGap(10), seg.previewTitle))
                            }
                            is MessageSegment.DeclarativeComponent -> {
                                out.add(
                                    ChatDisplayItem.DeclarativeComp(
                                        key = "c:${msg.id}:${seg.id}",
                                        messageId = msg.id,
                                        scopeKey = "${msg.id}:${seg.id}",
                                        spec = seg.spec,
                                        topGapDp = nextGap(12),
                                    ),
                                )
                            }
                            is MessageSegment.DynamicComponent -> {
                                out.add(
                                    ChatDisplayItem.DynamicComp(
                                        key = "c:${msg.id}:${seg.id}",
                                        messageId = msg.id,
                                        htmlBundle = seg.htmlBundle,
                                        title = seg.title,
                                        topGapDp = nextGap(12),
                                    ),
                                )
                            }
                            is MessageSegment.ComponentError -> {
                                out.add(
                                    ChatDisplayItem.CompError(
                                        key = "c:${msg.id}:${seg.id}",
                                        messageId = msg.id,
                                        message = msg,
                                        reason = seg.reason,
                                        topGapDp = nextGap(10),
                                    ),
                                )
                            }
                        }
                    }
                }

                val hasError = msg.status == "ERROR" && !msg.errorMessage.isNullOrBlank()
                if (!isStreaming || hasError) {
                    out.add(ChatDisplayItem.AssistantFooter("f:${msg.id}", msg.id, msg, nextGap(8)))
                }
            }
        }
        out
    }

    val currentStreamingMsg = messages.lastOrNull()?.takeIf { it.role == "ASSISTANT" && it.status == "STREAMING" }
    val streamContentTick by rememberUpdatedState(
        currentStreamingMsg?.let { it.content.length + it.reasoning.length } ?: 0,
    )
    val latestDisplayItems by rememberUpdatedState(displayItems)
    val latestMessagesCount by rememberUpdatedState(displayItems.size)
    val latestTurnAnchorMsgId by rememberUpdatedState(turnAnchorMsgId)

    // Determine Ivory Tide conversation state:
    // Error -> Sand (IDLE), Generating -> Terracotta Blush (SPEAKING), Ready -> Powder Blue (LISTENING)
    val hasLastError = errorBanner != null || messages.lastOrNull()?.status == "ERROR"
    val tideState = when {
        isGenerating -> TideState.SPEAKING
        hasLastError -> TideState.IDLE
        else -> TideState.LISTENING
    }

    // 0. Preserve exact-bottom scroll position across background/foreground transitions
    // (prevents transient inset/WebView remeasure on ON_RESUME from nudging the list up by a few dp)
    var wasAtBottomOnPause by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    wasAtBottomOnPause = !listState.canScrollForward && activeStreamMsgId == null
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasAtBottomOnPause && activeStreamMsgId == null && latestMessagesCount > 0) {
                        wasAtBottomOnPause = false
                        coroutineScope.launch {
                            withFrameNanos { }
                            withFrameNanos { }
                            if (activeStreamMsgId == null && listState.canScrollForward && latestMessagesCount > 0) {
                                listState.scrollToItem(
                                    index = latestMessagesCount - 1,
                                    scrollOffset = Int.MAX_VALUE / 2,
                                )
                            }
                        }
                    } else {
                        wasAtBottomOnPause = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 1. Instant snap to bottom on initial load or conversation switch
    LaunchedEffect(activeConvId, messages.isEmpty()) {
        if (activeConvId == null) {
            snappedConvId = null
            autoScrollMode = AutoScrollMode.IDLE
            return@LaunchedEffect
        }
        if (snappedConvId != activeConvId) {
            programmaticScrollJob?.cancel()
            autoScrollMode = AutoScrollMode.IDLE
            activeStreamMsgId = null
            settlingStreamId = null
            if (displayItems.isNotEmpty()) {
                val lastIdx = displayItems.lastIndex
                listState.scrollToItem(index = lastIdx, scrollOffset = Int.MAX_VALUE / 2)
                withFrameNanos { }
                if (listState.canScrollForward) {
                    listState.scrollToItem(index = lastIdx, scrollOffset = Int.MAX_VALUE / 2)
                }
                snappedConvId = activeConvId
            }
        }
    }

    // 2. When a new turn begins streaming (with a brief post-stream settle window for async GenUI WebView height)
    LaunchedEffect(currentStreamingMsg?.id) {
        val streamId = currentStreamingMsg?.id
        if (streamId != null && streamId != activeStreamMsgId) {
            activeStreamMsgId = streamId
            settlingStreamId = streamId
            snappedConvId = activeConvId
            val anchorMsgId = if (messages.size >= 2 && messages[messages.lastIndex - 1].role == "USER") {
                messages[messages.lastIndex - 1].id
            } else {
                streamId
            }
            turnAnchorMsgId = anchorMsgId
            autoScrollMode = AutoScrollMode.FOLLOW_TURN
        } else if (streamId == null) {
            activeStreamMsgId = null
            // Keep auto-scroll alive for 900ms while DynamicGenUiWebView finishes measuring DOM height
            if (settlingStreamId != null) {
                delay(900)
                settlingStreamId = null
                lastAlignedStreamId = null
                if (autoScrollMode != AutoScrollMode.IDLE) {
                    autoScrollMode = AutoScrollMode.IDLE
                }
            }
        }
    }

    // 3. Real-time streaming auto-scroll: ONLY pushes up until the user's prompt reaches the top,
    // then locks in PINNED_AT_TURN_TOP and NEVER scrolls past it to the bottom.
    val effectiveStreamId = currentStreamingMsg?.id ?: settlingStreamId
    LaunchedEffect(effectiveStreamId, autoScrollMode) {
        val streamId = effectiveStreamId ?: return@LaunchedEffect
        if (autoScrollMode != AutoScrollMode.FOLLOW_TURN) {
            return@LaunchedEffect
        }

        if (lastAlignedStreamId != streamId) {
            lastAlignedStreamId = streamId
            programmaticScrollJob?.cancel()
            withFrameNanos { }
            val itemsSnapshot = latestDisplayItems
            val lastIdx = itemsSnapshot.lastIndex
            val anchorId = latestTurnAnchorMsgId
            val anchorIdx = if (anchorId != null) {
                itemsSnapshot.indexOfFirst { it.messageId == anchorId }
            } else {
                -1
            }
            if (lastIdx >= 0) {
                val info = listState.layoutInfo
                val visible = info.visibleItemsInfo
                val lastItem = visible.find { it.index == lastIdx }
                val anchorItem = if (anchorIdx >= 0) visible.find { it.index == anchorIdx } else null
                val contentEnd = info.viewportEndOffset - info.afterContentPadding
                if (anchorItem != null) {
                    val maxStep = (anchorItem.offset - 8).coerceAtLeast(0)
                    if (maxStep == 0) {
                        autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                        return@LaunchedEffect
                    }
                    val overshoot = if (lastItem != null) {
                        (lastItem.offset + lastItem.size) - contentEnd
                    } else {
                        maxStep
                    }
                    val step = overshoot.coerceAtMost(maxStep)
                    if (step > 2) {
                        listState.animateScrollBy(step.toFloat())
                    }
                    if (anchorItem.offset - step <= 8) {
                        autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                        return@LaunchedEffect
                    }
                } else if (anchorIdx >= 0) {
                    // User was scrolled far up in history when sending: bring the new question cleanly to the top
                    listState.animateScrollToItem(index = anchorIdx, scrollOffset = 0)
                    autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                    return@LaunchedEffect
                }
            }
        }

        snapshotFlow {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            val itemsSnapshot = latestDisplayItems
            val lastIdx = itemsSnapshot.lastIndex
            val anchorId = latestTurnAnchorMsgId
            val aIdx = if (anchorId != null) {
                itemsSnapshot.indexOfFirst { it.messageId == anchorId }
            } else {
                -1
            }
            val contentEnd = info.viewportEndOffset - info.afterContentPadding
            val lastItem = visible.find { it.index == lastIdx }
            val bottomEdge = lastItem?.let { it.offset + it.size }
            val anchor = if (aIdx >= 0) visible.find { it.index == aIdx } else null
            StreamScrollSnapshot(
                tick = streamContentTick,
                contentEnd = contentEnd,
                bottomEdge = bottomEdge,
                anchorOffset = anchor?.offset,
                lastVisibleIndex = visible.lastOrNull()?.index ?: -1,
                sentinelIndex = lastIdx,
            )
        }
            .distinctUntilChanged()
            .collect { snap ->
                if (snap.sentinelIndex < 0 || autoScrollMode != AutoScrollMode.FOLLOW_TURN) return@collect
                val anchorOffset = snap.anchorOffset
                val bottomEdge = snap.bottomEdge
                val hasOverflow = (bottomEdge != null && bottomEdge > snap.contentEnd + 2) ||
                    (snap.lastVisibleIndex in 0 until snap.sentinelIndex)

                if (!hasOverflow) return@collect

                if (anchorOffset == null || anchorOffset <= 8) {
                    autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                    return@collect
                }

                val maxStep = (anchorOffset - 8).toFloat().coerceAtLeast(0f)
                if (maxStep <= 0f) {
                    autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                    return@collect
                }

                if (bottomEdge != null) {
                    val overshoot = bottomEdge - snap.contentEnd
                    if (overshoot > 2) {
                        val step = overshoot.toFloat().coerceAtMost(maxStep)
                        if (step > 0f) {
                            listState.scrollBy(step)
                        }
                        if (anchorOffset - step <= 10f) {
                            autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                        }
                    }
                } else {
                    // A tall GenUI component pushed the tail below the viewport:
                    // only advance up to the user's prompt at top, then pin and stop.
                    val scrolled = listState.scrollBy(maxStep)
                    if (anchorOffset - scrolled <= 10f) {
                        autoScrollMode = AutoScrollMode.PINNED_AT_TURN_TOP
                    }
                }
            }
    }

    // 4. Unified keyboard (IME) push-up logic
    LaunchedEffect(Unit) {
        var lastIme = 0
        var followIme = false
        snapshotFlow { latestImeBottomPx }
            .distinctUntilChanged()
            .collect { curIme ->
                if (curIme > lastIme) {
                    if (lastIme == 0) {
                        val info = listState.layoutInfo
                        val sentinel = info.visibleItemsInfo.find { it.index == latestMessagesCount - 1 }
                        val contentEnd = info.viewportEndOffset - info.afterContentPadding
                        followIme = sentinel != null && (sentinel.offset + sentinel.size) <= contentEnd + 96
                    }
                    val deltaIme = curIme - lastIme
                    lastIme = curIme
                    if (followIme && latestMessagesCount > 0) {
                        withFrameNanos { }
                        val info = listState.layoutInfo
                        val sentinel = info.visibleItemsInfo.find { it.index == latestMessagesCount - 1 }
                        val contentEnd = info.viewportEndOffset - info.afterContentPadding
                        if (sentinel != null) {
                            val coveredPx = (sentinel.offset + sentinel.size) - contentEnd
                            if (coveredPx > 0) {
                                listState.scrollBy(coveredPx.toFloat())
                            }
                        } else if (deltaIme > 0) {
                            listState.scrollBy(deltaIme.toFloat())
                        }
                    }
                } else {
                    if (curIme == 0) followIme = false
                    lastIme = curIme
                }
            }
    }

    // 5. Once user scrolls manually, never force-follow bottom during streaming

    // 6. Non-consuming NestedScrollConnection
    val chatNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    if (abs(available.y) > 4f) {
                        dismissKeyboard()
                    }
                    if (autoScrollMode == AutoScrollMode.FOLLOW_TURN) {
                        if (available.y > 2f || abs(available.y) > 12f) {
                            autoScrollMode = AutoScrollMode.USER_INTERRUPTED
                            programmaticScrollJob?.cancel()
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvas)
            .pointerInput(touchSlop) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    val up = waitForUpOrCancellation(pass = PointerEventPass.Final)
                    if (up != null && !up.isConsumed && (up.position - down.position).getDistance() < touchSlop) {
                        dismissKeyboard()
                    }
                }
            },
    ) {

        val rawStatusTopPx = WindowInsets.statusBars.getTop(density)
        var stableStatusTopPx by remember { mutableIntStateOf(rawStatusTopPx) }
        if (rawStatusTopPx > 0) {
            stableStatusTopPx = rawStatusTopPx
        }
        val statusTop = if (!compactMode && topOverlayPadding > 0.dp) {
            with(density) { (if (rawStatusTopPx > 0) rawStatusTopPx else stableStatusTopPx).toDp() } + topOverlayPadding
        } else {
            if (compactMode) 6.dp else 18.dp
        }
        val dynamicBottomInsetDp = with(density) { maxOf(imeBottomPx, navBottomPx).toDp() }
        val listBottomPadding = if (!compactMode) {
            dynamicBottomInsetDp + 132.dp
        } else {
            62.dp
        }
        val pageMargin = if (compactMode) 14.dp else 26.dp

        if (messages.isEmpty()) {
            IvoryPromptStackHome(
                compactMode = compactMode,
                topPadding = statusTop + if (compactMode) 6.dp else 26.dp,
                bottomPadding = listBottomPadding,
                pageMargin = pageMargin,
                onRequestRegionCapture = onRequestRegionCapture,
                onPickSuggestion = { prompt ->
                    dismissKeyboard()
                    coordinator.sendMessage(prompt)
                },
            )
        } else {
            val isReadyToShow = messages.isEmpty() || snappedConvId == activeConvId
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = if (isReadyToShow) 1f else 0f
                    }
                    .nestedScroll(chatNestedScroll),
                contentPadding = PaddingValues(
                    start = pageMargin,
                    end = pageMargin,
                    top = statusTop + 8.dp,
                    bottom = listBottomPadding,
                ),
                verticalArrangement = Arrangement.Top,
            ) {
                items(
                    items = displayItems,
                    key = { it.key },
                    contentType = { it.contentType },
                ) { item ->
                    val topPad = item.topGapDp.dp
                    when (item) {
                        is ChatDisplayItem.UserMsg -> {
                            UserMessageRow(
                                message = item.message,
                                coordinator = coordinator,
                                modifier = Modifier.padding(top = topPad),
                                onPreviewImage = { previewImagePath = it },
                                onEditUserMessage = {
                                    dismissKeyboard()
                                    editingMessage = it
                                },
                            )
                        }
                        is ChatDisplayItem.Reasoning -> {
                            AssistantReasoningBlock(
                                messageId = item.messageId,
                                reasoning = item.reasoning,
                                isThinkingNow = item.isThinkingNow,
                                modifier = Modifier.padding(top = topPad),
                                onReasoningExpanded = {
                                    if (item.isLastMessage && autoScrollMode == AutoScrollMode.IDLE) {
                                        coroutineScope.launch {
                                            withFrameNanos { }
                                            val info = listState.layoutInfo
                                            val lastItemInfo = info.visibleItemsInfo.find { it.index == latestMessagesCount - 1 }
                                            val contentEnd = info.viewportEndOffset - info.afterContentPadding
                                            if (lastItemInfo != null) {
                                                val overshoot = (lastItemInfo.offset + lastItemInfo.size) - contentEnd
                                                if (overshoot > 2) {
                                                    listState.scrollBy(overshoot.toFloat())
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        is ChatDisplayItem.StreamingDot -> {
                            StreamingPulseIndicator(
                                label = if (searchingMessageId == item.messageId) "正在联网检索…" else "正在思考…",
                                modifier = Modifier.padding(top = topPad + 4.dp, bottom = 4.dp),
                            )
                        }
                        is ChatDisplayItem.MarkdownBlock -> {
                            MarkdownBlockItem(
                                block = item.block,
                                modifier = Modifier.padding(top = topPad),
                            )
                        }
                        is ChatDisplayItem.PendingComp -> {
                            Row(
                                modifier = Modifier.padding(top = topPad + 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThinkingOrb(
                                    state = OrbState.WEAVING,
                                    size = 18.dp,
                                    color = palette.textPrimary,
                                )
                                Text(
                                    text = if (!item.previewTitle.isNullOrBlank()) "正在构建 · ${item.previewTitle}…" else "正在生成交互图解…",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        is ChatDisplayItem.DeclarativeComp -> {
                            DeclarativeGenUiView(
                                scopeKey = item.scopeKey,
                                spec = item.spec,
                                stateStore = coordinator.genUiStateStore,
                                modifier = Modifier.padding(top = topPad),
                            )
                        }
                        is ChatDisplayItem.DynamicComp -> {
                            DynamicGenUiWebView(
                                htmlBundle = item.htmlBundle,
                                title = item.title,
                                modifier = Modifier.padding(top = topPad),
                            )
                        }
                        is ChatDisplayItem.CompError -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = topPad + 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = item.reason,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "重试",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.textSecondary,
                                    modifier = Modifier
                                        .clickable { coordinator.regenerateFrom(item.message) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        is ChatDisplayItem.AssistantFooter -> {
                            AssistantFooterRow(
                                message = item.message,
                                coordinator = coordinator,
                                sources = webSourcesByMessage[item.message.id].orEmpty(),
                                cacheUsage = cacheUsageByMessage[item.message.id],
                                modifier = Modifier.padding(top = topPad),
                            )
                        }
                    }
                }
            }
        }

        // Plain serif error note in Ink (no red alert box — Ivory Tide rule)
        AnimatedVisibility(
            visible = errorBanner != null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = statusTop + 4.dp, start = pageMargin, end = pageMargin),
        ) {
            errorBanner?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.canvas.copy(alpha = 0.94f))
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = coordinator::clearError, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.glyph, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Continuous bottom canvas fade gliding in lockstep with the composer (zero IME-close flash)
        if (messages.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (compactMode) 76.dp else 118.dp)
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.45f to palette.canvas.copy(alpha = 0.78f),
                                0.82f to palette.canvas,
                                1.0f to palette.canvas,
                            ),
                        ),
                )
                if (!compactMode && dynamicBottomInsetDp > 0.dp) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(dynamicBottomInsetDp)
                            .background(palette.canvas),
                    )
                }
            }
        }

        // Floating bottom region: scroll pill + attachments + status caption + translucent Ivory Tide capsule
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(if (compactMode) Modifier else Modifier.imePadding().navigationBarsPadding()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = pageMargin),
                contentAlignment = Alignment.CenterEnd,
            ) {
                ScrollToBottomPill(
                    listState = listState,
                lastIndex = displayItems.lastIndex,
                hasMessages = displayItems.isNotEmpty(),
                compactMode = compactMode,
                onClick = {
                    programmaticScrollJob?.cancel()
                    if (isGenerating) {
                        autoScrollMode = AutoScrollMode.USER_INTERRUPTED
                    }
                    programmaticScrollJob = coroutineScope.launch {
                        val lastIdx = latestMessagesCount - 1
                        if (lastIdx < 0) return@launch
                        val info = listState.layoutInfo
                        val lastItem = info.visibleItemsInfo.find { it.index == lastIdx }
                        val contentEnd = info.viewportEndOffset - info.afterContentPadding
                        if (lastItem != null) {
                            val overshoot = (lastItem.offset + lastItem.size) - contentEnd
                            if (overshoot > 2) listState.animateScrollBy(overshoot.toFloat())
                        } else {
                            listState.animateScrollToItem(index = lastIdx, scrollOffset = 0)
                            withFrameNanos { }
                            val afterInfo = listState.layoutInfo
                            val afterItem = afterInfo.visibleItemsInfo.find { it.index == lastIdx }
                            val afterEnd = afterInfo.viewportEndOffset - afterInfo.afterContentPadding
                            if (afterItem != null) {
                                val rem = (afterItem.offset + afterItem.size) - afterEnd
                                if (rem > 2) listState.animateScrollBy(rem.toFloat())
                            }
                        }
                    }
                },
            )
            }

            AnimatedVisibility(visible = pendingAttachments.isNotEmpty() || pendingFiles.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = pageMargin, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(pendingFiles, key = { it.id }) { pf ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.floatingSurface,
                            border = BorderStroke(0.75.dp, palette.hairline),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AttachFile,
                                    contentDescription = null,
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = pf.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    modifier = Modifier.widthIn(max = 140.dp),
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "移除文件",
                                    tint = palette.textSecondary,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clickable { coordinator.removePendingFile(pf.id) },
                                )
                            }
                        }
                    }
                    items(pendingAttachments, key = { it.sha256 }) { att ->
                        Box(modifier = Modifier.size(54.dp)) {
                            AsyncImage(
                                model = File(att.localPath),
                                contentDescription = "预览图片",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(0.75.dp, palette.hairline, RoundedCornerShape(10.dp))
                                    .clickable { previewImagePath = att.localPath },
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 4.dp, y = (-4).dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(palette.floatingSurface)
                                    .border(0.75.dp, palette.hairline, CircleShape)
                                    .clickable { coordinator.removePendingAttachment(att.sha256) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(11.dp))
                            }
                        }
                    }
                }
            }

            // Quiet centered error caption above the capsule
            if (!compactMode && imeBottomPx == 0 && hasLastError) {
                Text(
                    text = "连接中断，请检查接口或重试",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 14.dp),
                )
            }

            if (floatingActionDock != null) {
                floatingActionDock()
            } else {
                IvoryTideCapsuleComposer(
                    text = inputText,
                    onTextChange = { inputText = it },
                    isGenerating = isGenerating,
                    canSend = inputText.isNotBlank() || pendingAttachments.isNotEmpty() || pendingFiles.isNotEmpty(),
                    compactMode = compactMode,
                    isTemporaryChat = isTemporaryChat,
                    onTakePhoto = onTakePhoto,
                    onPickImage = onPickImage,
                    onPickFile = onPickFile,
                    onRequestRegionCapture = onRequestRegionCapture,
                    onSend = {
                        val payload = inputText
                        inputText = ""
                        dismissKeyboard()
                        onMessageSent?.invoke()
                        coordinator.sendMessage(payload)
                    },
                    onStop = coordinator::stopGeneration,
                )
            }
        }
    }

    previewImagePath?.let { path ->
        ImagePreviewDialog(
            localPath = path,
            onDismiss = { previewImagePath = null },
        )
    }

    editingMessage?.let { msg ->
        var draft by remember(msg.id) { mutableStateOf(msg.content) }
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            containerColor = palette.floatingSurface,
            shape = RoundedCornerShape(18.dp),
            title = { Text("修改提问", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 6,
                    shape = RoundedCornerShape(10.dp),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        coordinator.editAndResend(msg, draft)
                        editingMessage = null
                    },
                ) { Text("重新发送", color = palette.textPrimary) }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) { Text("取消", color = palette.textSecondary) }
            },
        )
    }
}

@Composable
private fun ScrollToBottomPill(
    listState: LazyListState,
    lastIndex: Int,
    hasMessages: Boolean,
    compactMode: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val thresholdPx = with(LocalDensity.current) { 72.dp.roundToPx() }

    val showButton by remember(lastIndex, hasMessages, thresholdPx) {
        derivedStateOf {
            if (!hasMessages) return@derivedStateOf false
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf false
            val lastVisible = visible.last()
            if (lastVisible.index < lastIndex) return@derivedStateOf true
            val contentEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
            (lastVisible.offset + lastVisible.size) - contentEnd > thresholdPx
        }
    }

    AnimatedVisibility(
        visible = showButton,
        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.88f, animationSpec = tween(180)),
        exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.88f, animationSpec = tween(140)),
    ) {
        Surface(
            shape = CircleShape,
            color = palette.floatingSurface.copy(alpha = 0.92f),
            shadowElevation = 0.dp,
            border = BorderStroke(0.75.dp, palette.capsuleStroke),
            modifier = Modifier
                .padding(bottom = if (compactMode) 6.dp else 10.dp)
                .size(if (compactMode) 30.dp else 36.dp)
                .luminaSoftShadow(elevation = if (compactMode) 6.dp else 10.dp, shape = CircleShape, isDark = palette.isDark)
                .clip(CircleShape)
                .clickable(onClick = onClick),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = "回到底部",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(if (compactMode) 15.dp else 18.dp),
                )
            }
        }
    }
}

/**
 * Ivory Tide Transcript — You:
 * Right-aligned warm paper card with hairline border, cleanly separating user prompts
 * from full-width borderless AI editorial responses.
 */
@Composable
private fun UserMessageRow(
    message: MessageEntity,
    coordinator: ChatCoordinator,
    modifier: Modifier = Modifier,
    onEditUserMessage: (MessageEntity) -> Unit,
    onPreviewImage: (String) -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val hashes = remember(message.attachmentHashesJson) {
        coordinator.repository.decodeAttachmentHashes(message.attachmentHashesJson)
    }
    var attachments by remember(hashes) { mutableStateOf<List<AttachmentEntity>>(emptyList()) }
    LaunchedEffect(hashes) {
        attachments = if (hashes.isEmpty()) emptyList() else coordinator.repository.getAttachments(hashes)
    }
    val parsedContent = remember(message.content) { splitUserFileBlocks(message.content) }

    val compact = com.genui.learn.core.design.LocalCompactMode.current
    val thumbSize = if (compact) 60.dp else 88.dp
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = 18.dp,
        bottomEnd = 5.dp,
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        if (hashes.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.height(thumbSize),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp, Alignment.End),
            ) {
                items(attachments, key = { it.sha256 }) { att ->
                    AsyncImage(
                        model = File(att.localPath),
                        contentDescription = "查看原图",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(thumbSize)
                            .clip(RoundedCornerShape(10.dp))
                            .border(0.75.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .clickable { onPreviewImage(att.localPath) },
                    )
                }
            }
        }
        if (parsedContent.fileNames.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(if (compact) 0.88f else 0.82f),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            ) {
                parsedContent.fileNames.forEach { fileName ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.userBubble)
                            .border(0.75.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AttachFile,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = fileName,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 200.dp),
                        )
                    }
                }
            }
        }
        if (parsedContent.text.isNotBlank()) {
            Box(
                modifier = Modifier.fillMaxWidth(if (compact) 0.88f else 0.82f),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    shape = bubbleShape,
                    color = palette.userBubble,
                    border = BorderStroke(0.75.dp, palette.hairline),
                    modifier = Modifier
                        .clip(bubbleShape)
                        .clickable { onEditUserMessage(message) },
                ) {
                    Text(
                        text = parsedContent.text,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.Medium,
                            lineHeight = if (compact) 21.sp else 24.sp,
                        ),
                        color = palette.textPrimary,
                        modifier = Modifier.padding(
                            horizontal = if (compact) 12.dp else 15.dp,
                            vertical = if (compact) 8.dp else 10.dp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantReasoningBlock(
    messageId: String,
    reasoning: String,
    isThinkingNow: Boolean,
    modifier: Modifier = Modifier,
    onReasoningExpanded: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    var showReasoning by remember(messageId) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable {
                    val next = !showReasoning
                    showReasoning = next
                    if (next) onReasoningExpanded()
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isThinkingNow) 8.dp else 4.dp),
        ) {
            if (isThinkingNow) {
                val pulseTransition = rememberInfiniteTransition(label = "thinking_label_pulse")
                val pulseAlpha by pulseTransition.animateFloat(
                    initialValue = 0.50f,
                    targetValue = 0.92f,
                    animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
                    label = "thinking_label_alpha",
                )
                ThinkingOrb(
                    state = OrbState.WORKING,
                    size = 20.dp,
                    color = palette.textPrimary,
                )
                Text(
                    text = "正在思考…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary.copy(alpha = pulseAlpha),
                )
            } else {
                Text(
                    text = "思考过程",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
            }
            val arrowRot by animateFloatAsState(
                targetValue = if (showReasoning) 90f else 0f,
                animationSpec = tween(200),
                label = "reasoning_arrow",
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(16.dp).rotate(arrowRot),
            )
        }
        AnimatedVisibility(
            visible = showReasoning,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            val reasoningScroll = rememberScrollState()
            var followReasoningBottom by remember(messageId) { mutableStateOf(true) }

            LaunchedEffect(reasoningScroll.maxValue) {
                if (followReasoningBottom && reasoningScroll.maxValue > 0) {
                    reasoningScroll.scrollTo(reasoningScroll.maxValue)
                }
            }

            val reasoningNestedScroll = remember {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (source == NestedScrollSource.UserInput && available.y > 2f) {
                            followReasoningBottom = false
                        }
                        return Offset.Zero
                    }
                }
            }
            LaunchedEffect(reasoningScroll.isScrollInProgress) {
                if (!reasoningScroll.isScrollInProgress &&
                    !followReasoningBottom &&
                    reasoningScroll.value >= reasoningScroll.maxValue - 24
                ) {
                    followReasoningBottom = true
                }
            }

            val compact = com.genui.learn.core.design.LocalCompactMode.current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (compact) 116.dp else 190.dp)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .fillMaxHeight()
                        .background(palette.hairline),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .nestedScroll(reasoningNestedScroll)
                        .verticalScroll(reasoningScroll)
                        .padding(vertical = 4.dp),
                ) {
                    Text(
                        text = reasoning,
                        style = MaterialTheme.typography.labelMedium.copy(lineHeight = 20.sp),
                        color = palette.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantFooterRow(
    message: MessageEntity,
    coordinator: ChatCoordinator,
    sources: List<WebSearchResult> = emptyList(),
    cacheUsage: TokenUsage? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val isStreaming = message.status == "STREAMING"

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val errText = message.errorMessage
        if (message.status == "ERROR" && !errText.isNullOrBlank()) {
            Text(
                text = errText,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
            )
        }
        if (!isStreaming) {
            var copied by remember(message.id) { mutableStateOf(false) }
            var sourcesExpanded by remember(message.id) { mutableStateOf(false) }
            LaunchedEffect(copied) {
                if (copied) {
                    delay(1500)
                    copied = false
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text(
                    text = if (copied) "已复制" else "复制",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (copied) palette.textPrimary else palette.textMuted,
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(message.content))
                        copied = true
                    },
                )
                Text(
                    text = "重新生成",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textMuted,
                    modifier = Modifier.clickable { coordinator.regenerateFrom(message) },
                )
                if (sources.isNotEmpty()) {
                    Text(
                        text = if (sourcesExpanded) "参考了 ${sources.size} 个来源 ⌄" else "参考了 ${sources.size} 个来源 ›",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (sourcesExpanded) palette.textPrimary else palette.textMuted,
                        modifier = Modifier.clickable { sourcesExpanded = !sourcesExpanded },
                    )
                }
                if (cacheUsage != null && cacheUsage.cachedTokens > 0 && cacheUsage.promptTokens > 0) {
                    val pct = ((cacheUsage.cachedTokens * 100.0) / cacheUsage.promptTokens).toInt().coerceIn(1, 100)
                    Text(
                        text = "缓存命中 ${pct}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textMuted,
                    )
                }
            }
            AnimatedVisibility(
                visible = sourcesExpanded && sources.isNotEmpty(),
                enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surface)
                        .border(0.75.dp, palette.hairline, RoundedCornerShape(12.dp)),
                ) {
                    sources.forEachIndexed { idx, src ->
                        val host = src.siteName.ifBlank { WebSearchClassifier.extractHost(src.url) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val trimmedUrl = src.url.trim()
                                    if (trimmedUrl.startsWith("https://", ignoreCase = true) || trimmedUrl.startsWith("http://", ignoreCase = true)) {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(trimmedUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textMuted,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(
                                    text = src.title.ifBlank { src.url },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (host.isNotBlank()) {
                                    Text(
                                        text = host,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (idx < sources.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                thickness = 0.75.dp,
                                color = palette.hairline,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Ivory Tide Floating Translucent Capsule Composer:
 * Translucent white @ 42% shell + 1pt white @ 70% stroke, 5dp inset, soft shadow.
 * Holds pure white '+' side circle, clean inline text field, and the SINGLE solid Ink circle on the right.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IvoryTideCapsuleComposer(
    text: String,
    onTextChange: (String) -> Unit,
    isGenerating: Boolean,
    canSend: Boolean,
    compactMode: Boolean,
    isTemporaryChat: Boolean = false,
    onTakePhoto: (() -> Unit)?,
    onPickImage: (() -> Unit)?,
    onPickFile: (() -> Unit)?,
    onRequestRegionCapture: (() -> Unit)?,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showAttachMenu by remember { mutableStateOf(false) }
    val capsuleShape = CircleShape

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (compactMode) 16.dp else 22.dp,
                end = if (compactMode) 16.dp else 22.dp,
                bottom = if (compactMode) 10.dp else 18.dp,
            ),
    ) {
        val dashedBorderColor = palette.textSecondary.copy(alpha = 0.55f)
        Surface(
            shape = capsuleShape,
            color = palette.capsuleShell,
            shadowElevation = 0.dp,
            border = if (isTemporaryChat) null else BorderStroke(if (compactMode) 0.75.dp else 1.dp, palette.capsuleStroke),
            modifier = Modifier
                .fillMaxWidth()
                .luminaSoftShadow(
                    elevation = if (compactMode) 8.dp else 18.dp,
                    shape = capsuleShape,
                    isDark = palette.isDark,
                )
                .then(
                    if (isTemporaryChat) {
                        Modifier.drawWithContent {
                            drawContent()
                            val strokePx = 1.25.dp.toPx()
                            val r = size.height / 2f
                            drawRoundRect(
                                color = dashedBorderColor,
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(
                                    width = strokePx,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                                ),
                            )
                        }
                    } else {
                        Modifier
                    }
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(if (compactMode) 4.dp else 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compactMode) 6.dp else 8.dp),
            ) {
                if (onTakePhoto != null || onPickImage != null || onPickFile != null || onRequestRegionCapture != null) {
                    Box {
                        val sideSize = if (compactMode) 34.dp else 52.dp
                        Surface(
                            shape = CircleShape,
                            color = palette.floatingSurface,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .size(sideSize)
                                .luminaSoftShadow(elevation = 3.dp, shape = CircleShape, isDark = palette.isDark)
                                .clip(CircleShape)
                                .clickable {
                                    val count = if (compactMode) {
                                        listOfNotNull(onPickImage, onRequestRegionCapture).size
                                    } else {
                                        listOfNotNull(onTakePhoto, onPickImage, onPickFile).size
                                    }
                                    if (count > 1) {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        showAttachMenu = !showAttachMenu
                                    } else {
                                        onTakePhoto?.invoke() ?: onPickFile?.invoke() ?: onRequestRegionCapture?.invoke() ?: onPickImage?.invoke()
                                    }
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (compactMode && onPickImage == null && onRequestRegionCapture != null) Icons.Rounded.Crop else Icons.Rounded.Add,
                                    contentDescription = "添加图片或截屏",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(if (compactMode) 16.dp else 22.dp),
                                )
                            }
                        }

                        if (compactMode) {
                            DropdownMenu(
                                expanded = showAttachMenu,
                                onDismissRequest = { showAttachMenu = false },
                                containerColor = palette.floatingSurface,
                            ) {
                                onPickImage?.let {
                                    DropdownMenuItem(
                                        text = { Text("相册选图", style = MaterialTheme.typography.labelLarge, color = palette.textPrimary) },
                                        onClick = { showAttachMenu = false; it() },
                                    )
                                }
                                onRequestRegionCapture?.let {
                                    DropdownMenuItem(
                                        text = { Text("区域截屏", style = MaterialTheme.typography.labelLarge, color = palette.textPrimary) },
                                        onClick = { showAttachMenu = false; it() },
                                    )
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = if (compactMode) 32.dp else 46.dp, max = if (compactMode) 96.dp else 132.dp)
                        .padding(horizontal = if (compactMode) 4.dp else 6.dp, vertical = if (compactMode) 4.dp else 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = when {
                                compactMode -> "提问或截屏…"
                                isTemporaryChat -> "临时提问（不保存记录）…"
                                else -> "输入问题…"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textSecondary,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = if (compactMode) 13.5.sp else 16.sp,
                            color = palette.textPrimary,
                        ),
                        cursorBrush = SolidColor(palette.textPrimary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // The SINGLE solid Ink circle on the screen
                val active = isGenerating || canSend
                val btnBg by animateColorAsState(
                    targetValue = if (active) palette.textPrimary else palette.textPrimary.copy(alpha = if (palette.isDark) 0.30f else 0.34f),
                    animationSpec = tween(180),
                    label = "ink_circle_bg",
                )
                val inkSize = if (compactMode) 34.dp else 52.dp
                Box(
                    modifier = Modifier
                        .size(inkSize)
                        .clip(CircleShape)
                        .background(btnBg)
                        .clickable(enabled = active) {
                            if (isGenerating) onStop() else onSend()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isGenerating) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        contentDescription = if (isGenerating) "停止" else "发送",
                        tint = if (palette.isDark) Color(0xFF1F1E1B) else Color.White,
                        modifier = Modifier.size(if (compactMode) 16.dp else 20.dp),
                    )
                }
            }
        }
    }

    if (!compactMode && showAttachMenu) {
        val offsetY = with(density) { (-68).dp.roundToPx() }
        val offsetX = with(density) { 20.dp.roundToPx() }
        Popup(
            alignment = Alignment.BottomStart,
            offset = IntOffset(offsetX, offsetY),
            onDismissRequest = { showAttachMenu = false },
            properties = PopupProperties(focusable = true),
        ) {
            val menuShape = RoundedCornerShape(26.dp)
            Column(
                modifier = Modifier
                    .width(206.dp)
                    .luminaSoftShadow(elevation = 16.dp, shape = menuShape, isDark = palette.isDark)
                    .clip(menuShape)
                    .background(palette.floatingSurface)
                    .border(0.75.dp, palette.capsuleStroke, menuShape)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                onTakePhoto?.let { cam ->
                    GptAttachMenuItem(
                        icon = Icons.Outlined.PhotoCamera,
                        label = "拍照",
                        onClick = { showAttachMenu = false; cam() },
                    )
                }
                onPickImage?.let { pick ->
                    GptAttachMenuItem(
                        icon = Icons.Outlined.Image,
                        label = "照片",
                        onClick = { showAttachMenu = false; pick() },
                    )
                }
                onPickFile?.let { filePick ->
                    GptAttachMenuItem(
                        icon = Icons.Rounded.AttachFile,
                        label = "文件",
                        onClick = { showAttachMenu = false; filePick() },
                    )
                }
            }
        }
    }
}

@Composable
private fun GptAttachMenuItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(palette.surfaceSubtle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = palette.textPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Normal,
            ),
            color = palette.textPrimary,
        )
    }
}

/**
 * Ivory Tide Home Prompt Stack (Screen 1 of reference):
 * 3 left-aligned 25sp SemiBold Serif prompts, 22dp apart at 26dp page margin.
 * Tapping one dims the others to Tertiary and starts the conversation.
 * One-line 17sp Regular Serif aside 30dp below. No cards, no chips, no icons.
 */
@Composable
private fun IvoryPromptStackHome(
    compactMode: Boolean,
    topPadding: Dp,
    bottomPadding: Dp,
    pageMargin: Dp,
    onRequestRegionCapture: (() -> Unit)? = null,
    onPickSuggestion: (String) -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val prompts = remember {
        listOf(
            "用交互图解讲清傅里叶级数",
            "画一个 RC 电路充放电演示",
            "直观演示中心极限定理",
        )
    }
    var pickedIndex by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding, bottom = bottomPadding)
            .padding(horizontal = pageMargin),
        horizontalAlignment = Alignment.Start,
    ) {
        if (compactMode) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LuminaIcons.LuminaMark,
                        contentDescription = "Lumina",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "输入问题，或双击悬浮球截屏",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LuminaIcons.LuminaMark,
                        contentDescription = "Lumina",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    text = "今天想探索什么？",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = palette.textPrimary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun StreamingPulseIndicator(
    label: String = "正在思考…",
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val transition = rememberInfiniteTransition(label = "stream_pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.50f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "pulse_alpha",
    )
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ThinkingOrb(
            state = OrbState.WORKING,
            size = 20.dp,
            color = palette.textPrimary,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary.copy(alpha = pulseAlpha),
        )
    }
}


@Composable
private fun ImagePreviewDialog(
    localPath: String,
    onDismiss: () -> Unit,
) {
    var scale by remember(localPath) { mutableFloatStateOf(1f) }
    var offset by remember(localPath) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .pointerInput(localPath) {
                    detectTapGestures(
                        onTap = { onDismiss() },
                        onDoubleTap = {
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        },
                    )
                }
                .pointerInput(localPath) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale <= 1.01f) {
                            Offset.Zero
                        } else {
                            Offset(
                                x = (offset.x + pan.x).coerceIn(-1200f, 1200f),
                                y = (offset.y + pan.y).coerceIn(-1600f, 1600f),
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = File(localPath),
                contentDescription = "图片预览",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(0.75.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭预览",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
