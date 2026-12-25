package com.genui.learn.feature.overlay

import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.LuminaIcons
import com.genui.learn.core.design.luminaSoftShadow
import com.genui.learn.feature.chat.ChatBody
import com.genui.learn.feature.chat.ChatCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class OverlayMode { BALL, PANEL }



@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.rawWindowDrag(
    onDragStart: () -> Unit = {},
    onDragBy: (totalDx: Float, totalDy: Float) -> Unit,
    onDragEnd: () -> Unit = {},
    onTap: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
): Modifier {
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragBy by rememberUpdatedState(onDragBy)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    var downRawX by remember { mutableFloatStateOf(0f) }
    var downRawY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var longPressTriggered by remember { mutableStateOf(false) }
    var longPressJob by remember { mutableStateOf<Job?>(null) }
    var singleTapJob by remember { mutableStateOf<Job?>(null) }
    var lastTapRawX by remember { mutableFloatStateOf(0f) }
    var lastTapRawY by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        onDispose {
            longPressJob?.cancel()
            singleTapJob?.cancel()
            longPressJob = null
            singleTapJob = null
        }
    }

    return this.pointerInteropFilter { ev ->
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                dragging = false
                longPressTriggered = false
                currentOnDragStart()
                longPressJob?.cancel()
                if (currentOnLongPress != null) {
                    longPressJob = scope.launch {
                        delay(ViewConfiguration.getLongPressTimeout().toLong())
                        if (!dragging) {
                            singleTapJob?.cancel()
                            singleTapJob = null
                            longPressTriggered = true
                            currentOnLongPress?.invoke()
                        }
                    }
                }
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging && !longPressTriggered && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragging = true
                    longPressJob?.cancel()
                    singleTapJob?.cancel()
                    singleTapJob = null
                }
                if (dragging) {
                    currentOnDragBy(dx, dy)
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                longPressJob?.cancel()
                if (dragging) {
                    dragging = false
                    currentOnDragEnd()
                } else if (!longPressTriggered) {
                    if (currentOnDoubleTap != null) {
                        val pending = singleTapJob
                        val nearLast = abs(ev.rawX - lastTapRawX) < touchSlop * 2.5f &&
                            abs(ev.rawY - lastTapRawY) < touchSlop * 2.5f
                        if (pending != null && pending.isActive && nearLast) {
                            pending.cancel()
                            singleTapJob = null
                            currentOnDoubleTap?.invoke()
                        } else {
                            lastTapRawX = ev.rawX
                            lastTapRawY = ev.rawY
                            singleTapJob?.cancel()
                            singleTapJob = scope.launch {
                                delay(180L)
                                singleTapJob = null
                                currentOnTap?.invoke()
                            }
                        }
                    } else {
                        currentOnTap?.invoke()
                    }
                }
                longPressTriggered = false
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                longPressJob?.cancel()
                if (dragging) {
                    dragging = false
                    currentOnDragEnd()
                }
                longPressTriggered = false
                true
            }
            else -> false
        }
    }
}

@Composable
private fun LuminaToggleStarButton(
    rotationDegrees: Float,
    contentDescription: String,
    size: Dp = 34.dp,
    iconSize: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(palette.textPrimary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LuminaIcons.LuminaMark,
            contentDescription = contentDescription,
            tint = if (palette.isDark) Color(0xFF1F1E1B) else Color.White,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer { rotationZ = rotationDegrees },
        )
    }
}

@Composable
internal fun FloatingBallView(
    contentAlpha: Float = 1f,
    onDragStart: () -> Unit,
    onDragBy: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = contentAlpha }
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .luminaSoftShadow(elevation = 10.dp, shape = CircleShape, isDark = palette.isDark)
                .clip(CircleShape)
                .background(palette.floatingSurface.copy(alpha = 0.97f))
                .border(0.75.dp, palette.capsuleStroke, CircleShape)
                .rawWindowDrag(
                    onDragStart = onDragStart,
                    onDragBy = onDragBy,
                    onDragEnd = onDragEnd,
                    onTap = onTap,
                    onDoubleTap = onDoubleTap,
                    onLongPress = onLongPress,
                ),
            contentAlignment = Alignment.Center,
        ) {
            LuminaToggleStarButton(
                rotationDegrees = 0f,
                contentDescription = "单击展开，双击截屏，长按更多",
                size = 34.dp,
                iconSize = 18.dp,
            )
        }
    }
}

/**
 * Single unified floating panel overlay:
 * - Kept pre-composed (NEVER torn down on BALL mode) so expand has ZERO cold-composition stutter.
 * - Pure RenderThread GPU scale/alpha transform from the exact ball anchor corner.
 * - Supports live Compose-level resize inside a single-commit WindowManager canvas so
 *   dragging bottom-left locks the top & right edges pixel-perfectly.
 */
@Composable
internal fun UnifiedPanelOverlay(
    coordinator: ChatCoordinator?,
    isResizing: Boolean,
    isInputActive: Boolean,
    onInputActiveChange: (Boolean) -> Unit,
    onHeaderDragStart: () -> Unit,
    onHeaderDragBy: (Float, Float) -> Unit,
    onRequestRegionCapture: () -> Unit,
    onCollapseToBall: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val shellShape = RoundedCornerShape(18.dp)
    val borderColor by animateColorAsState(
        targetValue = if (isResizing) palette.textPrimary.copy(alpha = 0.45f) else palette.hairline,
        animationSpec = tween(120),
        label = "shell_border",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .luminaSoftShadow(
                        elevation = 14.dp,
                        shape = shellShape,
                        isDark = palette.isDark,
                    )
                    .clip(shellShape)
                    .background(palette.canvas)
                    .border(if (isResizing) 1.25.dp else 0.75.dp, borderColor, shellShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                if (coordinator != null) {
                    FloatingUnifiedCardInner(
                        coordinator = coordinator,
                        isResizing = isResizing,
                        isInputActive = isInputActive,
                        onInputActiveChange = onInputActiveChange,
                        onHeaderDragStart = onHeaderDragStart,
                        onHeaderDragBy = onHeaderDragBy,
                        onRequestRegionCapture = onRequestRegionCapture,
                    )
                }

                LuminaToggleStarButton(
                    rotationDegrees = 45f,
                    contentDescription = "收起为悬浮球",
                    size = 30.dp,
                    iconSize = 15.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 8.dp)
                        .rawWindowDrag(
                            onDragStart = onHeaderDragStart,
                            onDragBy = onHeaderDragBy,
                            onTap = onCollapseToBall,
                        ),
                )
            }
        }
    }
}

@Composable
private fun FloatingUnifiedCardInner(
    coordinator: ChatCoordinator,
    isResizing: Boolean,
    isInputActive: Boolean,
    onInputActiveChange: (Boolean) -> Unit,
    onHeaderDragStart: () -> Unit,
    onHeaderDragBy: (Float, Float) -> Unit,
    onRequestRegionCapture: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val conversations by coordinator.conversations.collectAsStateWithLifecycle()
    val activeId by coordinator.activeConversationId.collectAsStateWithLifecycle()
    val isGenerating by coordinator.isGenerating.collectAsStateWithLifecycle()
    val pendingAttachments by coordinator.pendingAttachments.collectAsStateWithLifecycle()
    val pendingFiles by coordinator.pendingFiles.collectAsStateWithLifecycle()

    val activeTitle = remember(conversations, activeId) {
        conversations.firstOrNull { it.id == activeId }?.title?.takeIf { it.isNotBlank() } ?: "新对话"
    }
    var inputText by remember { mutableStateOf("") }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.canvas),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .rawWindowDrag(
                            onDragStart = onHeaderDragStart,
                            onDragBy = onHeaderDragBy,
                        )
                        .padding(top = 5.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(palette.hairline),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(
                        onClick = { coordinator.newConversation() },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = LuminaIcons.NewChat,
                            contentDescription = "新对话",
                            tint = palette.glyph,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .rawWindowDrag(
                                onDragStart = onHeaderDragStart,
                                onDragBy = onHeaderDragBy,
                            )
                            .padding(end = 4.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        Text(
                            text = activeTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isGenerating) {
                            Text(
                                text = "· 解答中",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                            )
                        }
                    }

                    Spacer(Modifier.size(30.dp))
                }
            }
            HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)

            Box(modifier = Modifier.weight(1f)) {
                ChatBody(
                    coordinator = coordinator,
                    compactMode = true,
                    onRequestRegionCapture = onRequestRegionCapture,
                    floatingActionDock = {
                        FloatingUnifiedComposer(
                            text = inputText,
                            onTextChange = { inputText = it },
                            isInputActive = isInputActive,
                            isGenerating = isGenerating,
                            hasAttachments = pendingAttachments.isNotEmpty() || pendingFiles.isNotEmpty(),
                            onActivateInput = { onInputActiveChange(true) },
                            onDeactivateInput = { onInputActiveChange(false) },
                            onRequestRegionCapture = {
                                onInputActiveChange(false)
                                onRequestRegionCapture()
                            },
                            onSend = {
                                val payload = inputText
                                inputText = ""
                                onInputActiveChange(false)
                                coordinator.sendMessage(payload)
                            },
                            onStop = coordinator::stopGeneration,
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val gripColor = if (isResizing) palette.textPrimary.copy(alpha = 0.72f) else palette.textMuted.copy(alpha = 0.50f)
        Canvas(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .size(16.dp),
        ) {
            drawArc(
                color = gripColor,
                startAngle = 95f,
                sweepAngle = 80f,
                useCenter = false,
                topLeft = Offset(2.dp.toPx(), -4.dp.toPx()),
                size = Size(16.dp.toPx(), 16.dp.toPx()),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Canvas(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp)
                .size(16.dp),
        ) {
            drawArc(
                color = gripColor,
                startAngle = 5f,
                sweepAngle = 80f,
                useCenter = false,
                topLeft = Offset(-4.dp.toPx(), -4.dp.toPx()),
                size = Size(16.dp.toPx(), 16.dp.toPx()),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun FloatingUnifiedComposer(
    text: String,
    onTextChange: (String) -> Unit,
    isInputActive: Boolean,
    isGenerating: Boolean,
    hasAttachments: Boolean,
    onActivateInput: () -> Unit,
    onDeactivateInput: () -> Unit,
    onRequestRegionCapture: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val palette = LocalLuminaPalette.current
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isInputActive) {
        if (isInputActive) {
            delay(45)
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    val canSend = text.isNotBlank() || hasAttachments
    val shape = RoundedCornerShape(20.dp)

    Surface(
        shape = shape,
        color = palette.floatingSurface,
        shadowElevation = 0.dp,
        border = BorderStroke(0.75.dp, palette.capsuleStroke),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
            .luminaSoftShadow(elevation = 10.dp, shape = shape, isDark = palette.isDark),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        onRequestRegionCapture()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Crop,
                    contentDescription = "区域截屏",
                    tint = palette.glyph,
                    modifier = Modifier.size(16.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 32.dp, max = 72.dp)
                    .then(
                        if (!isInputActive) {
                            Modifier.clickable { onActivateInput() }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (isInputActive) {
                    if (text.isEmpty()) {
                        Text(
                            text = if (hasAttachments) "补充问题或直接发送…" else "输入问题…",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            color = palette.textPrimary,
                        ),
                        cursorBrush = SolidColor(palette.textPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                } else {
                    Text(
                        text = when {
                            text.isNotEmpty() -> text
                            hasAttachments -> "补充问题或直接发送…"
                            else -> "输入问题…"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = if (text.isNotEmpty()) palette.textPrimary else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val active = isGenerating || canSend
            val btnBg by animateColorAsState(
                targetValue = if (active) {
                    palette.textPrimary
                } else {
                    palette.textPrimary.copy(alpha = if (palette.isDark) 0.30f else 0.34f)
                },
                animationSpec = tween(180),
                label = "floating_ink_circle_bg",
            )
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(btnBg)
                    .clickable(enabled = active) {
                        if (isGenerating) {
                            onStop()
                        } else {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            onSend()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isGenerating) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                    contentDescription = if (isGenerating) "停止" else "发送",
                    tint = if (palette.isDark) Color(0xFF1F1E1B) else Color.White,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}
