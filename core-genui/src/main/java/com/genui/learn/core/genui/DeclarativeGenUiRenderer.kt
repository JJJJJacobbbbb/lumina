package com.genui.learn.core.genui

import android.graphics.Paint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.genui.learn.core.design.LocalCompactMode
import com.genui.learn.core.design.LocalDrawerGestureLock
import com.genui.learn.core.design.LocalLuminaPalette
import com.genui.learn.core.design.LuminaPalette
import com.genui.learn.core.design.MathRichText
import com.genui.learn.core.design.drawMathCanvasText
import com.genui.learn.core.design.formatMathToPlainUnicode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.*

@Composable
fun DeclarativeGenUiView(
    scopeKey: String,
    spec: GenUiSpec,
    stateStore: GenUiStateStore,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val compactMode = LocalCompactMode.current
    val stateMap by stateStore.scopeFlow(scopeKey, spec).collectAsStateWithLifecycle()
    val fullEnv = remember(stateMap, spec) { GenUiStateStore.computeFullEnv(spec, stateMap) }

    // Visibility-aware finite animation ticker: stops on viewport exit, duration cap, or stopWhen
    val timer = spec.timer
    if (timer != null) {
        val playKey = remember(spec, timer.enabled) { resolveTimerPlayKey(spec, timer.enabled) }
        DisposableEffect(scopeKey, playKey) {
            onDispose {
                if (playKey != null) {
                    stateStore.update(scopeKey, spec, playKey, ExprValue.Bool(false))
                }
            }
        }
        val isRunning = remember(fullEnv, timer.enabled) {
            try {
                SafeExpressionEngine.evaluate(timer.enabled, fullEnv).asBool()
            } catch (_: Exception) {
                false
            }
        }
        LaunchedEffect(scopeKey, isRunning, timer) {
            if (!isRunning) return@LaunchedEffect
            val minFrameMs = (1000L / timer.fps.coerceIn(5, 60))
            val maxDurationSec = (timer.duration ?: DEFAULT_PLAYBACK_DURATION_SEC).coerceIn(0.5, MAX_PLAYBACK_DURATION_SEC)
            var lastNanos = 0L
            var elapsedPlaySec = 0.0
            var shouldStop = false
            while (isActive && !shouldStop) {
                withFrameNanos { frameNanos ->
                    if (lastNanos == 0L) {
                        lastNanos = frameNanos
                    } else {
                        val elapsedMs = (frameNanos - lastNanos) / 1_000_000L
                        if (elapsedMs >= minFrameMs) {
                            val dt = (elapsedMs / 1000.0).coerceAtMost(0.1)
                            lastNanos = frameNanos
                            elapsedPlaySec += dt
                            stateStore.applyAction(
                                scopeKey = scopeKey,
                                spec = spec,
                                action = ActionDef(set = timer.onTick.mapValues { JsonPrimitive(it.value) }),
                                dtSeconds = dt,
                            )
                            val reachedStop = timer.stopWhen?.takeIf { it.isNotBlank() }?.let { expr ->
                                val latestEnv = GenUiStateStore.computeFullEnv(spec, stateStore.scopeFlow(scopeKey, spec).value)
                                try {
                                    SafeExpressionEngine.evaluate(expr, latestEnv).asBool()
                                } catch (_: Exception) {
                                    false
                                }
                            } ?: false
                            if (elapsedPlaySec >= maxDurationSec || reachedStop) {
                                shouldStop = true
                                if (playKey != null) {
                                    stateStore.update(scopeKey, spec, playKey, ExprValue.Bool(false))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    var showFullscreen by remember(scopeKey) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!spec.title.isNullOrBlank() || spec.state.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    spec.title?.takeIf { it.isNotBlank() }?.let {
                        MathRichText(
                            text = it,
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                        )
                    }
                    spec.subtitle?.takeIf { it.isNotBlank() }?.let {
                        MathRichText(
                            text = it,
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                            color = palette.textSecondary,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (spec.state.isNotEmpty()) {
                        Text(
                            text = "重置",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                            color = palette.textMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { stateStore.reset(scopeKey, spec) }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                    if (!compactMode) {
                        Text(
                            text = "全屏",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                            color = palette.textMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showFullscreen = true }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        val effectiveRoot = remember(spec) { stripRedundantLeadingHeading(spec) }
        RenderNode(
            node = effectiveRoot,
            spec = spec,
            scopeKey = scopeKey,
            env = fullEnv,
            stateStore = stateStore,
            palette = palette,
        )
    }

    if (showFullscreen && !compactMode) {
        Dialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = palette.canvas,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MathRichText(
                            text = spec.title ?: "交互实验",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (spec.state.isNotEmpty()) {
                                Text(
                                    text = "重置",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                                    color = palette.textSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { stateStore.reset(scopeKey, spec) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            IconButton(onClick = { showFullscreen = false }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭全屏",
                                    tint = palette.textPrimary,
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RenderNode(
                            node = spec.root,
                            spec = spec,
                            scopeKey = scopeKey,
                            env = fullEnv,
                            stateStore = stateStore,
                            palette = palette,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderNode(
    node: GenUiNode,
    spec: GenUiSpec,
    scopeKey: String,
    env: Map<String, ExprValue>,
    stateStore: GenUiStateStore,
    palette: LuminaPalette,
) {
    if (!node.visibleIf.isNullOrBlank()) {
        val visible = try {
            SafeExpressionEngine.evaluate(node.visibleIf, env).asBool()
        } catch (_: Exception) {
            true
        }
        if (!visible) return
    }

    when (node.type) {
        "column" -> {
            val hasPlotWithLabels = node.children.any { c -> c.type == "plot" && c.series.any { !it.label.isNullOrBlank() } }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy((node.gap ?: 10).dp),
            ) {
                node.children.forEach { child ->
                    if (child.type == "legend" && hasPlotWithLabels) return@forEach
                    RenderNode(child, spec, scopeKey, env, stateStore, palette)
                }
            }
        }
        "row" -> {
            val isNarrow = LocalConfiguration.current.screenWidthDp < 520
            val sliderCount = node.children.count { it.type == "slider" }
            val allCompactInline = node.children.isNotEmpty() &&
                node.children.all { it.type in setOf("badge", "button", "checkbox", "caption") }
            val gap = (node.gap ?: 8).dp
            when {
                allCompactInline -> {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        node.children.forEach { child ->
                            RenderNode(child, spec, scopeKey, env, stateStore, palette)
                        }
                    }
                }
                sliderCount == 1 && node.children.size == 2 && node.children.any { it.type in setOf("button", "playback", "badge", "checkbox") } -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        node.children.forEach { child ->
                            if (child.type == "slider") {
                                Box(modifier = Modifier.weight(1f)) {
                                    RenderNode(child, spec, scopeKey, env, stateStore, palette)
                                }
                            } else {
                                RenderNode(child, spec, scopeKey, env, stateStore, palette)
                            }
                        }
                    }
                }
                isNarrow && sliderCount >= 2 -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        node.children.forEach { child ->
                            RenderNode(child, spec, scopeKey, env, stateStore, palette)
                        }
                    }
                }
                isNarrow && node.children.size >= 3 -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        node.children.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(gap),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                pair.forEach { child ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        RenderNode(child, spec, scopeKey, env, stateStore, palette)
                                    }
                                }
                                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        node.children.forEach { child ->
                            Box(modifier = Modifier.weight(1f)) {
                                RenderNode(child, spec, scopeKey, env, stateStore, palette)
                            }
                        }
                    }
                }
            }
        }
        "grid" -> {
            val isNarrow = LocalConfiguration.current.screenWidthDp < 520
            val rawCols = (node.columns ?: 2).coerceIn(1, 4)
            val cols = if (isNarrow && rawCols > 2) 2 else rawCols
            val gap = (node.gap ?: 8).dp
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                node.children.chunked(cols).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        rowItems.forEach { child ->
                            Box(modifier = Modifier.weight(1f)) {
                                RenderNode(child, spec, scopeKey, env, stateStore, palette)
                            }
                        }
                        repeat(cols - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
        "card" -> {
            val cardBody = node.resolvedText()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceSubtle)
                    .border(0.75.dp, palette.hairline, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy((node.gap ?: 8).dp),
            ) {
                node.title?.takeIf { it.isNotBlank() }?.let {
                    Text(interpolateText(it, env), style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                }
                if (cardBody.isNotBlank()) {
                    Text(
                        text = interpolateText(cardBody, env),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                        color = palette.textSecondary,
                    )
                }
                node.children.forEach { child ->
                    RenderNode(child, spec, scopeKey, env, stateStore, palette)
                }
            }
        }
        "collapsible" -> {
            var expanded by remember { mutableStateOf(node.expanded) }
            val inlineBody = node.resolvedText()
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MathRichText(
                        text = interpolateRaw(node.title ?: node.label ?: "展开详情", env),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = palette.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (inlineBody.isNotBlank()) {
                            MathRichText(
                                text = interpolateRaw(inlineBody, env),
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                                color = palette.textSecondary,
                            )
                        }
                        node.children.forEach { child ->
                            RenderNode(child, spec, scopeKey, env, stateStore, palette)
                        }
                    }
                }
            }
        }
        "divider" -> HorizontalDivider(thickness = 0.75.dp, color = palette.hairline)
        "spacer" -> Spacer(modifier = Modifier.height((node.height ?: 8).dp))
        "heading" -> {
            val headingText = interpolateRaw(node.text ?: node.title ?: node.resolvedText(), env)
            if (headingText.isNotBlank()) {
                MathRichText(
                    text = headingText,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        "text" -> {
            val bodyText = interpolateRaw(node.resolvedText().ifBlank { node.value ?: node.label.orEmpty() }, env)
            if (bodyText.isNotBlank()) {
                MathRichText(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 22.sp),
                    color = palette.textPrimary,
                )
            }
        }
        "caption" -> {
            val captionText = interpolateRaw(node.resolvedText().ifBlank { node.value ?: node.label.orEmpty() }, env)
            if (captionText.isNotBlank()) {
                MathRichText(
                    text = captionText,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, lineHeight = 19.sp),
                    color = palette.textMuted,
                )
            }
        }
        "callout" -> {
            val titleText = node.title?.takeIf { it.isNotBlank() }?.let { interpolateRaw(it, env) }
            val bodyText = node.resolvedText().ifBlank { node.value.orEmpty() }.takeIf { it.isNotBlank() }?.let { interpolateRaw(it, env) }
            if (titleText != null || bodyText != null || node.children.isNotEmpty()) {
                val accent = toneColor(node.tone, palette)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .defaultMinSize(minHeight = 18.dp)
                            .background(accent, RoundedCornerShape(2.dp)),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        titleText?.let {
                            MathRichText(
                                text = it,
                                style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary,
                            )
                        }
                        bodyText?.let {
                            MathRichText(
                                text = it,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 22.sp),
                                color = palette.textSecondary,
                            )
                        }
                        node.children.forEach { child ->
                            RenderNode(child, spec, scopeKey, env, stateStore, palette)
                        }
                    }
                }
            }
        }
        "badge" -> {
            val badgeText = interpolateRaw(node.resolvedText().ifBlank { node.label ?: node.value.orEmpty() }, env)
            if (badgeText.isNotBlank()) {
                val accent = toneColor(node.tone, palette)
                MathRichText(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        "metric" -> {
            val evaluatedRaw = evalDisplayRaw(node.value, env)
            val evaluatedPlain = formatComponentMath(evaluatedRaw)
            val hasTone = !node.tone.isNullOrBlank() && node.tone.lowercase() != "neutral"
            val toneTint = if (hasTone) toneColor(node.tone, palette) else palette.textPrimary
            val cardBorder = if (hasTone) toneTint.copy(alpha = 0.35f) else palette.hairline
            val valFontSize = when {
                evaluatedPlain.length > 11 -> 14.5.sp
                evaluatedPlain.length > 7 -> 16.sp
                else -> 18.sp
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surfaceSubtle)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                MathRichText(
                    text = node.label.orEmpty(),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                    color = palette.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MathRichText(
                        text = evaluatedRaw,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = valFontSize,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (hasTone) toneTint else palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    node.unit?.takeIf { it.isNotBlank() }?.let {
                        MathRichText(
                            text = it,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                            color = palette.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        "code" -> {
            val codeText = interpolateText(node.resolvedText().ifBlank { node.value.orEmpty() }, env)
            if (codeText.isNotBlank()) Text(
                text = codeText,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.codeBackground)
                    .padding(10.dp),
            )
        }
        "table" -> RenderTableNode(node, env, palette)
        "legend" -> {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                node.options.forEachIndexed { idx, rawItem ->
                    val item = rawItem.toResolvedOption().label
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(palette.chartSeries[idx % palette.chartSeries.size], CircleShape),
                        )
                        MathRichText(interpolateRaw(item, env), style = MaterialTheme.typography.labelMedium, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        "plot" -> RenderPlotNode(node, env, palette)
        "plot3d" -> RenderPlot3DNode(node, spec, scopeKey, env, stateStore, palette)
        "canvas", "svg" -> RenderCanvasNode(node, env, palette)
        "slider" -> RenderSliderNode(node, spec, scopeKey, env, stateStore, palette)
        "button" -> {
            val btnTone = (node.variant ?: node.tone)?.lowercase()
            val isPrimary = btnTone in setOf("primary", "accent", "solid")
            val isSemantic = btnTone in setOf("blue", "amber", "orange", "warning", "green", "positive", "success", "red", "danger", "error", "violet", "purple")
            val semColor = if (isSemantic) toneColor(btnTone, palette) else palette.textPrimary
            val bgColor = when {
                isPrimary -> palette.textPrimary
                isSemantic -> semColor.copy(alpha = 0.12f)
                else -> palette.surfaceSubtle
            }
            val borderColor = when {
                isPrimary -> palette.textPrimary
                isSemantic -> semColor.copy(alpha = 0.38f)
                else -> palette.hairline
            }
            val textColor = when {
                isPrimary -> palette.canvas
                isSemantic -> semColor
                else -> palette.textPrimary
            }
            val btnText = interpolateRaw(node.label ?: node.text ?: "执行", env)
            Surface(
                onClick = {
                    node.onClick?.let { stateStore.applyAction(scopeKey, spec, it) }
                },
                shape = RoundedCornerShape(999.dp),
                color = bgColor,
                border = BorderStroke(0.75.dp, borderColor),
            ) {
                MathRichText(
                    text = btnText,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = if (isPrimary) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        "checkbox" -> {
            val key = node.bind ?: return
            val checked = env[key]?.asBool() ?: false
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { stateStore.update(scopeKey, spec, key, ExprValue.Bool(!checked)) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (checked) palette.textPrimary else Color.Transparent)
                        .border(
                            width = 1.5.dp,
                            color = if (checked) palette.textPrimary else palette.textMuted,
                            shape = RoundedCornerShape(5.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = palette.canvas,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                MathRichText(
                    text = interpolateRaw(node.label.orEmpty(), env),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                )
            }
        }
        "select" -> {
            val key = node.bind ?: return
            val resolvedOptions = remember(node.options) { node.options.map { it.toResolvedOption() } }
            val currentVal = env[key]?.asDisplayString() ?: resolvedOptions.firstOrNull()?.value.orEmpty()
            val currentLabel = resolvedOptions.firstOrNull { it.value == currentVal }?.label ?: currentVal
            var expanded by remember(key) { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.label?.takeIf { it.isNotBlank() }?.let {
                    MathRichText(interpolateRaw(it, env), style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp), color = palette.textSecondary)
                }
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.surfaceSubtle)
                            .border(0.75.dp, palette.hairline, RoundedCornerShape(999.dp))
                            .clickable { expanded = true }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MathRichText(
                            text = interpolateRaw(currentLabel, env),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        modifier = Modifier.background(palette.surface),
                    ) {
                        resolvedOptions.forEach { opt ->
                            val selected = opt.value == currentVal
                            DropdownMenuItem(
                                text = {
                                    MathRichText(
                                        text = interpolateRaw(opt.label, env),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                        color = if (selected) palette.accent else palette.textPrimary,
                                    )
                                },
                                onClick = {
                                    expanded = false
                                    val asNum = opt.value.toDoubleOrNull()
                                    val v = if (spec.state[key]?.type == "number" && asNum != null) {
                                        ExprValue.Num(asNum)
                                    } else {
                                        ExprValue.Str(opt.value)
                                    }
                                    stateStore.update(scopeKey, spec, key, v)
                                },
                            )
                        }
                    }
                }
            }
        }
        "segmented", "radio" -> {
            val key = node.bind ?: return
            val resolvedOptions = remember(node.options) { node.options.map { it.toResolvedOption() } }
            val currentVal = env[key]?.asDisplayString() ?: resolvedOptions.firstOrNull()?.value.orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.label?.takeIf { it.isNotBlank() }?.let {
                    MathRichText(interpolateRaw(it, env), style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp), color = palette.textSecondary)
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    resolvedOptions.forEach { opt ->
                        val selected = opt.value == currentVal
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) palette.textPrimary else palette.surfaceSubtle)
                                .border(
                                    width = 0.75.dp,
                                    color = if (selected) palette.textPrimary else palette.hairline,
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .clickable {
                                    val asNum = opt.value.toDoubleOrNull()
                                    val v = if (spec.state[key]?.type == "number" && asNum != null) {
                                        ExprValue.Num(asNum)
                                    } else {
                                        ExprValue.Str(opt.value)
                                    }
                                    stateStore.update(scopeKey, spec, key, v)
                                }
                                .padding(vertical = 7.dp, horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            MathRichText(
                                text = interpolateRaw(opt.label, env),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
        "input" -> {
            val key = node.bind ?: return
            val current = env[key]?.asDisplayString().orEmpty()
            OutlinedTextField(
                value = current,
                onValueChange = { raw ->
                    val def = spec.state[key]
                    if (def?.type == "number") {
                        raw.toDoubleOrNull()?.let { stateStore.update(scopeKey, spec, key, ExprValue.Num(it)) }
                    } else {
                        stateStore.update(scopeKey, spec, key, ExprValue.Str(raw))
                    }
                },
                label = node.label?.let { { Text(it, style = MaterialTheme.typography.labelMedium) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
            )
        }
        "playback" -> {
            val playKey = node.bindPlaying ?: "playing"
            val playing = env[playKey]?.asBool() ?: false
            val effectiveStopWhen = node.stopWhen ?: spec.timer?.stopWhen
            val maxDurationSec = (node.duration ?: spec.timer?.duration ?: DEFAULT_PLAYBACK_DURATION_SEC)
                .coerceIn(0.5, MAX_PLAYBACK_DURATION_SEC)

            // Auto-pause when scrolled off-screen or leaving composition
            DisposableEffect(scopeKey, playKey) {
                onDispose {
                    stateStore.update(scopeKey, spec, playKey, ExprValue.Bool(false))
                }
            }

            // Finite fallback ticker when playback defines onStep without a top-level spec.timer
            LaunchedEffect(scopeKey, playing, node.onStep, spec.timer, maxDurationSec, effectiveStopWhen) {
                val stepAct = node.onStep ?: return@LaunchedEffect
                if (!playing || spec.timer != null) return@LaunchedEffect
                var elapsedPlaySec = 0.0
                while (isActive) {
                    delay(120L)
                    elapsedPlaySec += 0.12
                    stateStore.applyAction(scopeKey, spec, stepAct, dtSeconds = 0.12)
                    val reachedStop = effectiveStopWhen?.takeIf { it.isNotBlank() }?.let { expr ->
                        val latestEnv = GenUiStateStore.computeFullEnv(spec, stateStore.scopeFlow(scopeKey, spec).value)
                        try {
                            SafeExpressionEngine.evaluate(expr, latestEnv).asBool()
                        } catch (_: Exception) {
                            false
                        }
                    } ?: false
                    if (elapsedPlaySec >= maxDurationSec || reachedStop) {
                        stateStore.update(scopeKey, spec, playKey, ExprValue.Bool(false))
                        break
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (playing) palette.textPrimary else palette.surfaceSubtle)
                        .border(
                            width = 0.75.dp,
                            color = if (playing) palette.textPrimary else palette.hairline,
                            shape = RoundedCornerShape(999.dp),
                        )
                        .clickable {
                            if (!playing) {
                                val alreadyAtEnd = effectiveStopWhen?.takeIf { it.isNotBlank() }?.let { expr ->
                                    try {
                                        SafeExpressionEngine.evaluate(expr, env).asBool()
                                    } catch (_: Exception) {
                                        false
                                    }
                                } ?: false
                                if (alreadyAtEnd) {
                                    node.onReset?.let { resetAct ->
                                        stateStore.applyAction(scopeKey, spec, resetAct)
                                    }
                                }
                            }
                            stateStore.update(scopeKey, spec, playKey, ExprValue.Bool(!playing))
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (playing) palette.canvas else palette.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (playing) (node.pauseLabel ?: "暂停") else (node.playLabel ?: "播放"),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                        color = if (playing) palette.canvas else palette.textPrimary,
                    )
                }
                node.onStep?.let { stepAction ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.surfaceSubtle)
                            .border(0.75.dp, palette.hairline, RoundedCornerShape(999.dp))
                            .clickable { stateStore.applyAction(scopeKey, spec, stepAction, dtSeconds = 0.05) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "步进",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, RoundedCornerShape(999.dp))
                        .clickable {
                            val resetAct = node.onReset ?: ActionDef(resetAll = true)
                            stateStore.applyAction(scopeKey, spec, resetAct)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Replay,
                        contentDescription = "重置",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderSliderNode(
    node: GenUiNode,
    spec: GenUiSpec,
    scopeKey: String,
    env: Map<String, ExprValue>,
    stateStore: GenUiStateStore,
    palette: LuminaPalette,
) {
    val key = node.bind ?: return
    val drawerLock = LocalDrawerGestureLock.current
    val haptic = LocalHapticFeedback.current
    val def = spec.state[key]
    val minV = (node.min ?: def?.min ?: 0.0).toFloat()
    val maxV = (node.max ?: def?.max ?: 10.0).toFloat().coerceAtLeast(minV + 0.001f)
    val curV = (env[key]?.asDouble() ?: minV.toDouble()).toFloat().coerceIn(minV, maxV)
    val stepV = (node.step ?: def?.step ?: 0.0).toFloat()

    var isDragging by remember { mutableStateOf(false) }
    var dragValue by remember(key) { mutableFloatStateOf(curV) }
    var lockHeld by remember { mutableStateOf(false) }

    DisposableEffect(drawerLock) {
        onDispose {
            if (lockHeld) {
                lockHeld = false
                drawerLock?.release()
            }
        }
    }

    val displayV = if (isDragging) dragValue else curV
    val fraction = ((displayV - minV) / (maxV - minV)).coerceIn(0f, 1f)
    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 9.5.dp else 7.5.dp,
        animationSpec = tween(durationMillis = 120),
        label = "genui_slider_thumb",
    )

    val labelText = remember(node.label, key, env) { interpolateRaw(node.label ?: key, env) }
    val unitSuffix = remember(node.unit) { node.unit?.takeIf { it.isNotBlank() }?.let { " $it" } ?: "" }
    val shownNum = if (isDragging && stepV > 0f) {
        (round((dragValue - minV) / stepV) * stepV + minV).coerceIn(minV, maxV)
    } else {
        displayV
    }

    val latestStateStore by rememberUpdatedState(stateStore)
    val latestSpec by rememberUpdatedState(spec)
    val latestScopeKey by rememberUpdatedState(scopeKey)
    val latestDrawerLock by rememberUpdatedState(drawerLock)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MathRichText(
                text = labelText,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            MathRichText(
                text = "${formatCompactValue(ExprValue.Num(shownNum.toDouble()))}$unitSuffix",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .pointerInput(key, minV, maxV, stepV) {
                    val thumbPadPx = 10.dp.toPx()
                    fun xToRaw(x: Float): Float {
                        val usable = (size.width - thumbPadPx * 2f).coerceAtLeast(1f)
                        val f = ((x - thumbPadPx) / usable).coerceIn(0f, 1f)
                        return minV + f * (maxV - minV)
                    }
                    fun snap(raw: Float): Float = if (stepV > 0f) {
                        (round((raw - minV) / stepV) * stepV + minV).coerceIn(minV, maxV)
                    } else {
                        raw.coerceIn(minV, maxV)
                    }
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!lockHeld) {
                            lockHeld = true
                            latestDrawerLock?.acquire()
                        }
                        var claimedHorizontal = false
                        var movedPastSlop = false
                        var lastEmitted = Float.NaN
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!movedPastSlop) {
                                        // Clean tap on track -> seek immediately
                                        val tapRaw = xToRaw(change.position.x)
                                        dragValue = tapRaw
                                        val tapSnapped = snap(tapRaw)
                                        latestStateStore.update(latestScopeKey, latestSpec, key, ExprValue.Num(tapSnapped.toDouble()))
                                        change.consume()
                                    } else if (claimedHorizontal) {
                                        change.consume()
                                    }
                                    break
                                }
                                val dx = abs(change.position.x - down.position.x)
                                val dy = abs(change.position.y - down.position.y)
                                if (!claimedHorizontal) {
                                    if (dy > slop * 0.85f && dy > dx * 1.1f) {
                                        // Clearly vertical scroll -> yield immediately to parent LazyColumn
                                        movedPastSlop = true
                                        break
                                    }
                                    if (dx > slop * 0.45f && dx >= dy) {
                                        claimedHorizontal = true
                                        movedPastSlop = true
                                        isDragging = true
                                    }
                                }
                                if (claimedHorizontal) {
                                    change.consume()
                                    val raw = xToRaw(change.position.x)
                                    dragValue = raw
                                    val snapped = snap(raw)
                                    if (lastEmitted.isNaN() || abs(snapped - lastEmitted) > 1e-6f) {
                                        if (!lastEmitted.isNaN() && stepV > 0f && ((maxV - minV) / stepV) <= 40f) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        lastEmitted = snapped
                                        latestStateStore.update(latestScopeKey, latestSpec, key, ExprValue.Num(snapped.toDouble()))
                                    }
                                }
                            }
                        } finally {
                            isDragging = false
                            if (lockHeld) {
                                lockHeld = false
                                latestDrawerLock?.release()
                            }
                        }
                    }
                },
        ) {
            val pad = 10.dp.toPx()
            val trackY = size.height / 2f
            val trackStart = pad
            val trackEnd = (size.width - pad).coerceAtLeast(trackStart + 1f)
            val thumbX = trackStart + fraction * (trackEnd - trackStart)
            val trackH = 2.dp.toPx()

            // Minimalist ChatGPT-style hairline track
            drawLine(
                color = palette.hairline,
                start = Offset(trackStart, trackY),
                end = Offset(trackEnd, trackY),
                strokeWidth = trackH,
                cap = StrokeCap.Round,
            )
            // Subtle discrete step ticks when step count is small (2..10)
            if (stepV > 0f) {
                val steps = ((maxV - minV) / stepV).roundToInt()
                if (steps in 2..10) {
                    for (si in 0..steps) {
                        val tx = trackStart + (si / steps.toFloat()) * (trackEnd - trackStart)
                        drawCircle(
                            color = palette.textMuted.copy(alpha = 0.35f),
                            radius = 1.6.dp.toPx(),
                            center = Offset(tx, trackY),
                        )
                    }
                }
            }
            if (thumbX > trackStart + 0.5f) {
                drawLine(
                    color = palette.textSecondary.copy(alpha = 0.75f),
                    start = Offset(trackStart, trackY),
                    end = Offset(thumbX, trackY),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
            }
            val r = thumbRadius.toPx()
            if (isDragging) {
                drawCircle(
                    color = palette.textPrimary.copy(alpha = 0.14f),
                    radius = r + 5.dp.toPx(),
                    center = Offset(thumbX, trackY),
                )
            }
            drawCircle(
                color = palette.textPrimary,
                radius = r,
                center = Offset(thumbX, trackY),
            )
        }
    }
}

@Composable
private fun RenderTableNode(node: GenUiNode, env: Map<String, ExprValue>, palette: LuminaPalette) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(0.75.dp, palette.hairline, RoundedCornerShape(12.dp)),
    ) {
        if (node.headers.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceSubtle)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                node.headers.forEach { h ->
                    MathRichText(
                        text = h,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        node.rows.forEachIndexed { rowIdx, r ->
            if (rowIdx > 0 || node.headers.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (rowIdx % 2 == 1) palette.surfaceSubtle.copy(alpha = 0.32f) else Color.Transparent)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                r.forEach { cell ->
                    MathRichText(
                        text = interpolateRaw(cell, env),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun evalFunctionSeries(
    fn: String,
    xMin: Double,
    xMax: Double,
    samples: Int,
    env: Map<String, ExprValue>,
): List<Pair<Double, Double>> {
    val n = samples.coerceIn(32, 480)
    if (!xMin.isFinite() || !xMax.isFinite() || xMax <= xMin) return emptyList()
    val step = (xMax - xMin) / (n - 1).toDouble()
    val localEnv = HashMap<String, ExprValue>(env.size + 1).apply { putAll(env) }
    val out = ArrayList<Pair<Double, Double>>(n)
    for (i in 0 until n) {
        val xv = xMin + step * i
        localEnv["x"] = ExprValue.Num(xv)
        val yv = try {
            SafeExpressionEngine.evaluate(fn, localEnv).asDouble()
        } catch (_: Exception) {
            Double.NaN
        }
        out.add(xv to yv)
    }
    return out
}

@Composable
private fun RenderPlotNode(node: GenUiNode, env: Map<String, ExprValue>, palette: LuminaPalette) {
    val baseStaticSeries = remember(node.series, env) {
        val hasAnyFn = node.series.any { !it.fn.isNullOrBlank() }
        val initFnMin = node.xAxis?.min ?: if (hasAnyFn) -6.283185307179586 else 0.0
        val initFnMax = (node.xAxis?.max ?: if (hasAnyFn) 6.283185307179586 else 1.0).let {
            if (it <= initFnMin) initFnMin + 1.0 else it
        }
        node.series.mapIndexed { idx, s ->
            val pts = if (!s.fn.isNullOrBlank()) {
                evalFunctionSeries(s.fn, initFnMin, initFnMax, s.samples ?: 160, env)
            } else {
                val xs = s.x?.let { evalArray(it, env) }.orEmpty()
                val ys = s.y?.let { evalArray(it, env) }.orEmpty()
                val count = minOf(xs.size, ys.size)
                List(count) { i -> xs[i] to ys[i] }
            }
            Triple(s, pts, resolveSeriesColor(s.color, idx, palette))
        }
    }

    val allPts = baseStaticSeries.flatMap { it.second }.filter { it.first.isFinite() && it.second.isFinite() }
    val baseXMin = node.xAxis?.min ?: allPts.minOfOrNull { it.first } ?: 0.0
    val baseXMax = (node.xAxis?.max ?: allPts.maxOfOrNull { it.first } ?: 1.0).let { if (it <= baseXMin) baseXMin + 1.0 else it }
    val yMinRaw = node.yAxis?.min ?: allPts.minOfOrNull { it.second } ?: -1.0
    val yMaxRaw = node.yAxis?.max ?: allPts.maxOfOrNull { it.second } ?: 1.0
    val ySpan = (yMaxRaw - yMinRaw).takeIf { it > 1e-9 } ?: 2.0
    val (baseYMin, yMaxRawGuarded) = if (node.yAxis?.min != null || node.yAxis?.max != null) {
        (node.yAxis?.min ?: (yMinRaw - ySpan * 0.08)) to (node.yAxis?.max ?: (yMaxRaw + ySpan * 0.08))
    } else {
        niceAxisBounds(yMinRaw, yMaxRaw)
    }
    val baseYMax = if (yMaxRawGuarded <= baseYMin) baseYMin + 1.0 else yMaxRawGuarded

    var zoomScale by remember(node) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(node) { mutableDoubleStateOf(0.0) }
    var panOffsetY by remember(node) { mutableDoubleStateOf(0.0) }

    val xCenter = (baseXMin + baseXMax) * 0.5 + if (node.panZoom) panOffsetX else 0.0
    val yCenter = (baseYMin + baseYMax) * 0.5 + if (node.panZoom) panOffsetY else 0.0
    val xHalfSpan = (baseXMax - baseXMin) * 0.5 / if (node.panZoom) zoomScale.toDouble() else 1.0
    val yHalfSpan = (baseYMax - baseYMin) * 0.5 / if (node.panZoom) zoomScale.toDouble() else 1.0
    val xMin = xCenter - xHalfSpan
    val xMax = xCenter + xHalfSpan
    val yMin = yCenter - yHalfSpan
    val yMax = yCenter + yHalfSpan

    val hasDynamicFn = remember(node.series) { node.series.any { !it.fn.isNullOrBlank() } }
    val parsedSeries = remember(baseStaticSeries, hasDynamicFn, env, xMin, xMax, node.panZoom) {
        if (!hasDynamicFn || !node.panZoom) {
            baseStaticSeries
        } else {
            val viewSpan = (xMax - xMin).coerceAtLeast(1e-6)
            val pad = viewSpan * 0.04
            baseStaticSeries.map { (s, staticPts, color) ->
                if (!s.fn.isNullOrBlank()) {
                    Triple(s, evalFunctionSeries(s.fn, xMin - pad, xMax + pad, s.samples ?: 180, env), color)
                } else {
                    Triple(s, staticPts, color)
                }
            }
        }
    }

    val latestZoom by rememberUpdatedState(zoomScale)
    val latestXSpan by rememberUpdatedState(xMax - xMin)
    val latestYSpan by rememberUpdatedState(yMax - yMin)

    val drawerLock = LocalDrawerGestureLock.current
    var inspectNormX by remember { mutableStateOf<Float?>(null) }
    var plotLockHeld by remember { mutableStateOf(false) }

    DisposableEffect(drawerLock) {
        onDispose {
            if (plotLockHeld) {
                plotLockHeld = false
                drawerLock?.release()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
        node.title?.takeIf { it.isNotBlank() }?.let { plotTitle ->
            MathRichText(
                text = interpolateRaw(plotTitle, env),
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                color = palette.textPrimary,
            )
        }
        if (parsedSeries.any { !it.first.label.isNullOrBlank() }) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                parsedSeries.forEach { (s, _, color) ->
                    s.label?.takeIf { it.isNotBlank() }?.let { lbl ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            when (s.kind.lowercase()) {
                                "line", "area" -> Box(Modifier.width(12.dp).height(2.dp).background(color, RoundedCornerShape(1.dp)))
                                "dashed" -> Text("---", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = color)
                                "cross", "plus" -> Text("+", style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = color)
                                "bar" -> Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
                                else -> Box(Modifier.size(7.dp).background(color, CircleShape))
                            }
                            MathRichText(lbl, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        val yAxisLabelText = remember(node.yAxis?.label) { node.yAxis?.label?.takeIf { it.isNotBlank() } }
        val xAxisLabelText = remember(node.xAxis?.label) { node.xAxis?.label?.takeIf { it.isNotBlank() } }
        val hasYLabel = yAxisLabelText != null
        val hasXLabel = xAxisLabelText != null
        val plotHeight = (node.height ?: 208).coerceIn(140, 420).dp + if (hasXLabel) 14.dp else 0.dp
        val isAutoConstellation = parsedSeries.isNotEmpty() &&
            parsedSeries.all { it.first.kind.lowercase() in setOf("scatter", "points", "marker", "cross", "plus") } &&
            abs(xMin + xMax) < 0.05 * (xMax - xMin) &&
            abs(yMin + yMax) < 0.05 * (yMax - yMin) &&
            abs((xMax - xMin) - (yMax - yMin)) < 0.15 * maxOf(xMax - xMin, yMax - yMin)
        val useSquareLayout = node.square || node.aspectRatio != null || isAutoConstellation
        val targetAspect = (node.aspectRatio ?: 1f).coerceIn(0.65f, 2.2f)
        val evaluatedRegions = remember(node.regions, env, palette) {
            node.regions.mapIndexed { rIdx, reg ->
                val rxMin = evalOptionalNum(reg.xMin, env)
                val rxMax = evalOptionalNum(reg.xMax, env)
                val ryMin = evalOptionalNum(reg.yMin, env)
                val ryMax = evalOptionalNum(reg.yMax, env)
                val col = resolveSeriesColor(reg.color ?: "green", rIdx + 2, palette)
                val lbl = reg.label?.takeIf { it.isNotBlank() }?.let { interpolateText(it, env) }
                val alpha = (reg.alpha ?: 0.11f).coerceIn(0.04f, 0.35f)
                ResolvedPlotRegion(rxMin, rxMax, ryMin, ryMax, col, lbl, alpha)
            }
        }
        val seriesLabels = remember(node.series, env) {
            node.series.map { ser -> evalOptionalStringList(ser.labels, env) }
        }
        val evaluatedRefLines = remember(node.refLines, env, palette) {
            node.refLines.mapIndexedNotNull { idx, ref ->
                val v = evalOptionalNum(ref.value, env) ?: return@mapIndexedNotNull null
                val col = resolveSeriesColor(ref.color ?: "amber", idx + 1, palette)
                val lbl = ref.label?.takeIf { it.isNotBlank() }?.let { interpolateRaw(it, env) }
                ResolvedPlotRefLine(ref.axis.lowercase(), v, col, lbl, ref.dashed)
            }
        }
        val showGridLines = remember(node.showGrid, node.grid, env) {
            evalOptionalBoolean(node.showGrid ?: node.grid, env, default = true)
        }
        val sizeModifier = if (useSquareLayout) {
            Modifier
                .widthIn(max = 312.dp)
                .fillMaxWidth()
                .aspectRatio(targetAspect)
                .align(Alignment.CenterHorizontally)
        } else {
            Modifier
                .fillMaxWidth()
                .height(plotHeight)
        }

        val interactionModifier = if (node.panZoom) {
            sizeModifier.pointerInput(drawerLock, hasYLabel, hasXLabel) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    if (!plotLockHeld) {
                        plotLockHeld = true
                        drawerLock?.acquire()
                    }
                    var prevPinchDist = 0f
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            val padL = (if (hasYLabel) 52.dp else 38.dp).toPx()
                            val padR = 14.dp.toPx()
                            val padT = 12.dp.toPx()
                            val padB = (if (hasXLabel) 36.dp else 22.dp).toPx()
                            val pw = (size.width - padL - padR).coerceAtLeast(1f)
                            val ph = (size.height - padT - padB).coerceAtLeast(1f)
                            if (pressed.size >= 2) {
                                val p0 = pressed[0].position
                                val p1 = pressed[1].position
                                val dist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                if (prevPinchDist > 10f && dist > 10f) {
                                    val factor = (dist / prevPinchDist).coerceIn(0.85f, 1.18f)
                                    zoomScale = (latestZoom * factor).coerceIn(0.25f, 8f)
                                }
                                prevPinchDist = dist
                                pressed.forEach { if (it.positionChanged()) it.consume() }
                            } else {
                                prevPinchDist = 0f
                                val c = pressed[0]
                                val delta = c.position - c.previousPosition
                                if (delta.x != 0f || delta.y != 0f) {
                                    panOffsetX -= (delta.x / pw) * latestXSpan
                                    panOffsetY += (delta.y / ph) * latestYSpan
                                    c.consume()
                                }
                            }
                        }
                    } finally {
                        if (plotLockHeld) {
                            plotLockHeld = false
                            drawerLock?.release()
                        }
                    }
                }
            }
        } else {
            sizeModifier
                .pointerInput(hasYLabel) {
                    detectTapGestures { offset ->
                        val padL = (if (hasYLabel) 52.dp else 38.dp).toPx()
                        val padR = 14.dp.toPx()
                        val w = (size.width - padL - padR).coerceAtLeast(1f)
                        val tapped = ((offset.x - padL) / w).coerceIn(0f, 1f)
                        val prev = inspectNormX
                        inspectNormX = if (prev != null && abs(prev - tapped) < 0.04f) null else tapped
                    }
                }
                .pointerInput(drawerLock, hasYLabel) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            if (!plotLockHeld) {
                                plotLockHeld = true
                                drawerLock?.acquire()
                            }
                        },
                        onDragEnd = {
                            inspectNormX = null
                            if (plotLockHeld) {
                                plotLockHeld = false
                                drawerLock?.release()
                            }
                        },
                        onDragCancel = {
                            inspectNormX = null
                            if (plotLockHeld) {
                                plotLockHeld = false
                                drawerLock?.release()
                            }
                        },
                    ) { change, _ ->
                        change.consume()
                        val padL = (if (hasYLabel) 52.dp else 38.dp).toPx()
                        val padR = 14.dp.toPx()
                        val w = (size.width - padL - padR).coerceAtLeast(1f)
                        inspectNormX = ((change.position.x - padL) / w).coerceIn(0f, 1f)
                    }
                }
        }

        Canvas(modifier = interactionModifier) {
            val padL = (if (hasYLabel) 52.dp else 38.dp).toPx()
            val padR = 14.dp.toPx()
            val padT = 14.dp.toPx()
            val padB = (if (hasXLabel) 38.dp else 22.dp).toPx()
            val plotW = (size.width - padL - padR).coerceAtLeast(1f)
            val plotH = (size.height - padT - padB).coerceAtLeast(1f)

            fun mapX(x: Double): Float = padL + ((x - xMin) / (xMax - xMin)).toFloat() * plotW
            fun mapY(y: Double): Float = padT + (1f - ((y - yMin) / (yMax - yMin)).toFloat()) * plotH

            val yTickPaint = Paint().apply {
                isAntiAlias = true
                color = palette.textMuted.toArgb()
                textSize = 10.sp.toPx()
                textAlign = Paint.Align.RIGHT
            }
            val xTickPaint = Paint().apply {
                isAntiAlias = true
                color = palette.textMuted.toArgb()
                textSize = 10.sp.toPx()
                textAlign = Paint.Align.CENTER
            }
            val axisLabelPaint = Paint().apply {
                isAntiAlias = true
                color = palette.textMuted.toArgb()
                textSize = 10.5.sp.toPx()
                textAlign = Paint.Align.CENTER
            }

            // Gridlines & pixel-aligned ticks
            val gridSteps = 4
            if (!showGridLines) {
                // Crisp outer L-axis when gridlines are toggled off
                drawLine(palette.hairline.copy(alpha = 0.85f), Offset(padL, padT), Offset(padL, padT + plotH), strokeWidth = 1.2f)
                drawLine(palette.hairline.copy(alpha = 0.85f), Offset(padL, padT + plotH), Offset(padL + plotW, padT + plotH), strokeWidth = 1.2f)
            }
            for (i in 0..gridSteps) {
                val frac = i / gridSteps.toFloat()
                val gy = padT + frac * plotH
                if (showGridLines) {
                    drawLine(palette.hairline.copy(alpha = 0.72f), Offset(padL, gy), Offset(padL + plotW, gy), strokeWidth = 1f)
                }
                val yVal = yMax - frac * (yMax - yMin)
                drawContext.canvas.nativeCanvas.drawText(
                    formatTick(yVal),
                    padL - 7.dp.toPx(),
                    gy + 3.5.dp.toPx(),
                    yTickPaint,
                )

                val gx = padL + frac * plotW
                if (showGridLines) {
                    drawLine(palette.hairline.copy(alpha = 0.55f), Offset(gx, padT), Offset(gx, padT + plotH), strokeWidth = 1f)
                }
                val xVal = xMin + frac * (xMax - xMin)
                drawContext.canvas.nativeCanvas.drawText(
                    formatTick(xVal),
                    gx,
                    padT + plotH + 14.dp.toPx(),
                    xTickPaint,
                )
            }

            // Centered X-axis label directly below ticks
            xAxisLabelText?.let { xl ->
                drawMathCanvasText(
                    drawContext.canvas.nativeCanvas,
                    xl,
                    padL + plotW / 2f,
                    size.height - 4.dp.toPx(),
                    axisLabelPaint,
                )
            }

            // Rotated vertical Y-axis label on far left
            yAxisLabelText?.let { yl ->
                val nc = drawContext.canvas.nativeCanvas
                nc.save()
                val cx = 11.dp.toPx()
                val cy = padT + plotH / 2f
                nc.rotate(-90f, cx, cy)
                drawMathCanvasText(nc, yl, cx, cy + 3.5.dp.toPx(), axisLabelPaint)
                nc.restore()
            }

            // Translucent shaded regions / Nyquist baseband highlights
            if (evaluatedRegions.isNotEmpty()) {
                val regionLabelPaint = Paint().apply {
                    isAntiAlias = true
                    color = palette.textSecondary.toArgb()
                    textSize = 9.5.sp.toPx()
                    textAlign = Paint.Align.CENTER
                }
                evaluatedRegions.forEach { reg ->
                    val rx1 = (reg.xMin?.let { mapX(it) } ?: padL).coerceIn(padL, padL + plotW)
                    val rx2 = (reg.xMax?.let { mapX(it) } ?: (padL + plotW)).coerceIn(padL, padL + plotW)
                    val ry1 = (reg.yMax?.let { mapY(it) } ?: padT).coerceIn(padT, padT + plotH)
                    val ry2 = (reg.yMin?.let { mapY(it) } ?: (padT + plotH)).coerceIn(padT, padT + plotH)
                    val left = minOf(rx1, rx2)
                    val right = maxOf(rx1, rx2)
                    val top = minOf(ry1, ry2)
                    val bottom = maxOf(ry1, ry2)
                    if (right - left > 1f && bottom - top > 1f) {
                        drawRect(
                            color = reg.color.copy(alpha = reg.alpha),
                            topLeft = Offset(left, top),
                            size = Size(right - left, bottom - top),
                        )
                        val edgeColor = reg.color.copy(alpha = (reg.alpha * 2.8f).coerceAtMost(0.45f))
                        if (reg.xMin != null) drawLine(edgeColor, Offset(left, top), Offset(left, bottom), strokeWidth = 1f)
                        if (reg.xMax != null) drawLine(edgeColor, Offset(right, top), Offset(right, bottom), strokeWidth = 1f)
                        if (reg.yMax != null) drawLine(edgeColor, Offset(left, top), Offset(right, top), strokeWidth = 1f)
                        if (reg.yMin != null) drawLine(edgeColor, Offset(left, bottom), Offset(right, bottom), strokeWidth = 1f)
                        reg.label?.let { lbl ->
                            drawContext.canvas.nativeCanvas.drawText(
                                lbl,
                                (left + right) / 2f,
                                top + 12.dp.toPx(),
                                regionLabelPaint,
                            )
                        }
                    }
                }
            }

            // Reference threshold lines (e.g. Nyquist frequency, cutoff, asymptote)
            if (evaluatedRefLines.isNotEmpty()) {
                val refDash = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f)
                val refLabelPaint = Paint().apply {
                    isAntiAlias = true
                    textSize = 9.5.sp.toPx()
                }
                evaluatedRefLines.forEach { ref ->
                    val pe = if (ref.dashed) refDash else null
                    refLabelPaint.color = ref.color.toArgb()
                    if (ref.axis == "y") {
                        if (ref.value in yMin..yMax) {
                            val ry = mapY(ref.value)
                            drawLine(
                                color = ref.color.copy(alpha = 0.78f),
                                start = Offset(padL, ry),
                                end = Offset(padL + plotW, ry),
                                strokeWidth = 1.25.dp.toPx(),
                                pathEffect = pe,
                            )
                            ref.label?.let { lbl ->
                                refLabelPaint.textAlign = Paint.Align.RIGHT
                                drawMathCanvasText(
                                    drawContext.canvas.nativeCanvas,
                                    lbl,
                                    padL + plotW - 4.dp.toPx(),
                                    (ry - 4.dp.toPx()).coerceAtLeast(padT + 10.dp.toPx()),
                                    refLabelPaint,
                                )
                            }
                        }
                    } else {
                        if (ref.value in xMin..xMax) {
                            val rx = mapX(ref.value)
                            drawLine(
                                color = ref.color.copy(alpha = 0.78f),
                                start = Offset(rx, padT),
                                end = Offset(rx, padT + plotH),
                                strokeWidth = 1.25.dp.toPx(),
                                pathEffect = pe,
                            )
                            ref.label?.let { lbl ->
                                val nearRight = rx > padL + plotW * 0.72f
                                refLabelPaint.textAlign = if (nearRight) Paint.Align.RIGHT else Paint.Align.LEFT
                                drawMathCanvasText(
                                    drawContext.canvas.nativeCanvas,
                                    lbl,
                                    if (nearRight) rx - 4.dp.toPx() else rx + 4.dp.toPx(),
                                    padT + 12.dp.toPx(),
                                    refLabelPaint,
                                )
                            }
                        }
                    }
                }
            }

            // Subtle dashed zero axes when inside interior
            val zeroDash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
            if (0.0 in yMin..yMax) {
                val zy = mapY(0.0)
                val isEdge = abs(zy - (padT + plotH)) < 2f || abs(zy - padT) < 2f
                drawLine(
                    color = palette.textMuted.copy(alpha = if (isEdge) 0.45f else 0.55f),
                    start = Offset(padL, zy),
                    end = Offset(padL + plotW, zy),
                    strokeWidth = 1.25f,
                    pathEffect = if (isEdge) null else zeroDash,
                )
            }
            if (0.0 in xMin..xMax) {
                val zx = mapX(0.0)
                val isEdge = abs(zx - padL) < 2f || abs(zx - (padL + plotW)) < 2f
                drawLine(
                    color = palette.textMuted.copy(alpha = if (isEdge) 0.45f else 0.55f),
                    start = Offset(zx, padT),
                    end = Offset(zx, padT + plotH),
                    strokeWidth = 1.25f,
                    pathEffect = if (isEdge) null else zeroDash,
                )
            }

            // Series
            val peakLabelPaint = Paint().apply {
                isAntiAlias = true
                color = palette.textSecondary.toArgb()
                textSize = 9.5.sp.toPx()
                textAlign = Paint.Align.CENTER
            }
            clipRect(left = padL, top = padT, right = padL + plotW, bottom = padT + plotH) {
            parsedSeries.forEachIndexed { sIdx, (s, pts, color) ->
                if (pts.isEmpty()) return@forEachIndexed
                val customLabels = seriesLabels.getOrNull(sIdx)
                val drawPeakLabels = s.showLabels || customLabels != null
                when (s.kind.lowercase()) {
                    "bar" -> {
                        val barW = (plotW / pts.size.coerceAtLeast(1) * 0.65f).coerceIn(2f, 24.dp.toPx())
                        val baseY = mapY(0.0.coerceIn(yMin, yMax))
                        pts.forEach { (x, y) ->
                            if (!x.isFinite() || !y.isFinite()) return@forEach
                            val px = mapX(x)
                            val py = mapY(y)
                            val top = minOf(py, baseY)
                            val h = abs(baseY - py).coerceAtLeast(1f)
                            drawRoundRect(
                                color = color.copy(alpha = 0.85f),
                                topLeft = Offset(px - barW / 2f, top),
                                size = Size(barW, h),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                            )
                        }
                    }
                    "stem" -> {
                        val baseY = mapY(0.0.coerceIn(yMin, yMax))
                        pts.forEach { (x, y) ->
                            if (x.isFinite() && y.isFinite()) {
                                val px = mapX(x).coerceIn(padL, padL + plotW)
                                val py = mapY(y).coerceIn(padT, padT + plotH)
                                drawLine(color = color, start = Offset(px, baseY), end = Offset(px, py), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                                drawCircle(color = color, radius = 3.5.dp.toPx(), center = Offset(px, py))
                            }
                        }
                    }
                    "cross", "plus" -> {
                        val arm = 4.5.dp.toPx()
                        val sw = 1.8.dp.toPx()
                        pts.forEach { (x, y) ->
                            if (x.isFinite() && y.isFinite()) {
                                val px = mapX(x)
                                val py = mapY(y)
                                drawLine(color = color, start = Offset(px - arm, py), end = Offset(px + arm, py), strokeWidth = sw, cap = StrokeCap.Round)
                                drawLine(color = color, start = Offset(px, py - arm), end = Offset(px, py + arm), strokeWidth = sw, cap = StrokeCap.Round)
                            }
                        }
                    }
                    "scatter", "points", "marker" -> {
                        val alpha = if (pts.size > 40) 0.62f else 0.92f
                        val radius = if (pts.size > 80) 2.5.dp.toPx() else 3.5.dp.toPx()
                        pts.forEach { (x, y) ->
                            if (x.isFinite() && y.isFinite()) {
                                val px = mapX(x)
                                val py = mapY(y)
                                drawCircle(color = color.copy(alpha = alpha), radius = radius, center = Offset(px, py))
                            }
                        }
                    }
                    "area" -> {
                        val baseY = mapY(0.0.coerceIn(yMin, yMax))
                        val linePath = Path()
                        val fillPath = Path()
                        var started = false
                        var firstX = padL
                        var lastX = padL
                        pts.forEach { (x, y) ->
                            if (!x.isFinite() || !y.isFinite()) {
                                started = false
                                return@forEach
                            }
                            val px = mapX(x)
                            val py = mapY(y)
                            if (!started) {
                                linePath.moveTo(px, py)
                                fillPath.moveTo(px, baseY)
                                fillPath.lineTo(px, py)
                                firstX = px
                                started = true
                            } else {
                                linePath.lineTo(px, py)
                                fillPath.lineTo(px, py)
                            }
                            lastX = px
                        }
                        if (started) {
                            fillPath.lineTo(lastX, baseY)
                            fillPath.lineTo(firstX, baseY)
                            fillPath.close()
                            drawPath(path = fillPath, color = color.copy(alpha = 0.16f))
                            drawPath(path = linePath, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    "dashed" -> {
                        val path = Path()
                        var started = false
                        pts.forEach { (x, y) ->
                            if (!x.isFinite() || !y.isFinite()) {
                                started = false
                                return@forEach
                            }
                            val px = mapX(x)
                            val py = mapY(y)
                            if (!started) {
                                path.moveTo(px, py)
                                started = true
                            } else {
                                path.lineTo(px, py)
                            }
                        }
                        drawPath(
                            path = path,
                            color = color,
                            style = Stroke(
                                width = 1.75.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                            ),
                        )
                    }
                    else -> {
                        val path = Path()
                        var started = false
                        pts.forEach { (x, y) ->
                            if (!x.isFinite() || !y.isFinite()) {
                                started = false
                                return@forEach
                            }
                            val px = mapX(x)
                            val py = mapY(y)
                            if (!started) {
                                path.moveTo(px, py)
                                started = true
                            } else {
                                path.lineTo(px, py)
                            }
                        }
                        drawPath(path = path, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                if (drawPeakLabels && pts.size <= 32) {
                    val minGapPx = 22.dp.toPx()
                    var lastLabelX = Float.NEGATIVE_INFINITY
                    val kindLower = s.kind.lowercase()
                    pts.forEachIndexed { ptIdx, (x, y) ->
                        if (!x.isFinite() || !y.isFinite()) return@forEachIndexed
                        val px = mapX(x).coerceIn(padL, padL + plotW)
                        if (abs(px - lastLabelX) < minGapPx) return@forEachIndexed
                        val py = mapY(y).coerceIn(padT, padT + plotH)
                        val lblText = customLabels?.getOrNull(ptIdx)?.takeIf { it.isNotBlank() }
                            ?: if (kindLower == "stem") formatTick(x) else formatTick(y)
                        val ly = (py - 7.dp.toPx()).coerceAtLeast(padT + 9.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(lblText, px, ly, peakLabelPaint)
                        lastLabelX = px
                    }
                }
            }
            }

            // Multi-series touch inspection crosshair + auto-flipping glass tooltip
            inspectNormX?.let { nx ->
                val ix = padL + nx * plotW
                drawLine(
                    color = palette.accent.copy(alpha = 0.55f),
                    start = Offset(ix, padT),
                    end = Offset(ix, padT + plotH),
                    strokeWidth = 1.25.dp.toPx(),
                    pathEffect = zeroDash,
                )
                val targetX = xMin + nx * (xMax - xMin)
                val hits = parsedSeries.mapNotNull { (s, pts, color) ->
                    val nearest = pts.minByOrNull { abs(it.first - targetX) } ?: return@mapNotNull null
                    Triple(s.label?.takeIf { it.isNotBlank() }?.let { formatComponentMath(it) }, nearest, color)
                }
                if (hits.isNotEmpty()) {
                    hits.forEach { (_, pt, color) ->
                        val px = mapX(pt.first).coerceIn(padL, padL + plotW)
                        val py = mapY(pt.second).coerceIn(padT, padT + plotH)
                        drawCircle(palette.canvas, radius = 5.dp.toPx(), center = Offset(px, py))
                        drawCircle(color, radius = 3.4.dp.toPx(), center = Offset(px, py))
                    }
                    val tipPaint = Paint().apply {
                        isAntiAlias = true
                        color = palette.textPrimary.toArgb()
                        textSize = 10.sp.toPx()
                    }
                    val tipMutedPaint = Paint(tipPaint).apply {
                        color = palette.textMuted.toArgb()
                    }
                    val headerLine = "x = ${formatTick(hits.first().second.first)}"
                    val rows = hits.take(4).map { (lbl, pt, color) ->
                        val rowText = if (lbl != null) "${lbl.take(12)}: ${formatTick(pt.second)}" else "y = ${formatTick(pt.second)}"
                        color to rowText
                    }
                    val padH = 8.dp.toPx()
                    val padV = 6.dp.toPx()
                    val dotSpace = 10.dp.toPx()
                    val lineH = 14.dp.toPx()
                    val maxRowW = maxOf(
                        tipMutedPaint.measureText(headerLine),
                        rows.maxOfOrNull { tipPaint.measureText(it.second) + dotSpace } ?: 0f,
                    )
                    val boxW = maxRowW + padH * 2f
                    val boxH = padV * 2f + lineH * (1 + rows.size)
                    val preferredRight = ix + 8.dp.toPx()
                    val pillX = if (preferredRight + boxW <= size.width - padR) {
                        preferredRight
                    } else {
                        (ix - 8.dp.toPx() - boxW).coerceAtLeast(padL)
                    }
                    val pillY = padT + 4.dp.toPx()
                    drawRoundRect(
                        color = palette.surface.copy(alpha = 0.94f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(boxW, boxH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                    )
                    drawRoundRect(
                        color = palette.hairline,
                        topLeft = Offset(pillX, pillY),
                        size = Size(boxW, boxH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                        style = Stroke(width = 0.75.dp.toPx()),
                    )
                    val nc = drawContext.canvas.nativeCanvas
                    nc.drawText(headerLine, pillX + padH, pillY + padV + 10.dp.toPx(), tipMutedPaint)
                    rows.forEachIndexed { rIdx, (color, text) ->
                        val rowBaseline = pillY + padV + lineH * (rIdx + 1) + 10.dp.toPx()
                        drawCircle(color = color, radius = 3.dp.toPx(), center = Offset(pillX + padH + 3.dp.toPx(), rowBaseline - 3.5.dp.toPx()))
                        nc.drawText(text, pillX + padH + dotSpace, rowBaseline, tipPaint)
                    }
                }
            }
        }
        if (node.panZoom) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, CircleShape)
                        .clickable { zoomScale = (zoomScale / 1.35f).coerceIn(0.25f, 8f) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("−", style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                }
                Text(
                    text = "${(zoomScale * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                    color = palette.textSecondary,
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, CircleShape)
                        .clickable { zoomScale = (zoomScale * 1.35f).coerceIn(0.25f, 8f) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.surfaceSubtle)
                        .border(0.75.dp, palette.hairline, RoundedCornerShape(999.dp))
                        .clickable {
                            zoomScale = 1f
                            panOffsetX = 0.0
                            panOffsetY = 0.0
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("回到原点", style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = palette.textPrimary)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "拖动平移 · 双指缩放",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = palette.textMuted,
                )
            }
        }
    }
}

@Composable
private fun RenderCanvasNode(node: GenUiNode, env: Map<String, ExprValue>, palette: LuminaPalette) {
    val vb = node.viewBox
    val vx = vb.getOrElse(0) { 0.0 }
    val vy = vb.getOrElse(1) { 0.0 }
    val vw = vb.getOrElse(2) { 100.0 }.coerceAtLeast(1.0)
    val vh = vb.getOrElse(3) { 100.0 }.coerceAtLeast(1.0)
    val hDp = (node.height ?: 208).coerceIn(110, 420).dp

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        node.title?.takeIf { it.isNotBlank() }?.let { canvasTitle ->
            Text(
                text = interpolateText(canvasTitle, env),
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                color = palette.textPrimary,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(hDp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surfaceSubtle.copy(alpha = 0.35f)),
        ) {
            // Uniform aspect-preserving scaling (xMidYMid meet) so circles/phasors never stretch
            val padPx = 8.dp.toPx()
            val availW = (size.width - padPx * 2f).coerceAtLeast(1f)
            val availH = (size.height - padPx * 2f).coerceAtLeast(1f)
            val scale = minOf(availW / vw.toFloat(), availH / vh.toFloat())
            val offsetX = (size.width - vw.toFloat() * scale) * 0.5f
            val offsetY = (size.height - vh.toFloat() * scale) * 0.5f
            fun tx(v: Double) = offsetX + ((v - vx) * scale).toFloat()
            fun ty(v: Double) = offsetY + ((v - vy) * scale).toFloat()

            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f)
            val textPaint = Paint().apply {
                isAntiAlias = true
                color = palette.textPrimary.toArgb()
                textSize = 11.sp.toPx()
            }

            node.shapes.forEachIndexed { idx, shape ->
                val color = resolveSeriesColor(shape.color, idx, palette)
                val pathEffect = if (shape.dashed) dashEffect else null
                val stroke = Stroke(width = shape.strokeWidth.dp.toPx(), cap = StrokeCap.Round, pathEffect = pathEffect)
                fun ev(elem: JsonElement?, fallback: Double = 0.0): Double {
                    if (elem == null) return fallback
                    val prim = elem as? JsonPrimitive ?: return fallback
                    prim.doubleOrNull?.let { return it }
                    val raw = prim.content.trim()
                    if (raw.isEmpty()) return fallback
                    val expr = if (raw.startsWith("{{") && raw.endsWith("}}")) raw.substring(2, raw.length - 2).trim() else raw
                    return try {
                        SafeExpressionEngine.evaluate(expr, env).asDouble().takeIf { it.isFinite() } ?: fallback
                    } catch (_: Exception) {
                        fallback
                    }
                }
                fun evArr(elem: JsonElement?): List<Double> = when (elem) {
                    null -> emptyList()
                    is JsonArray -> elem.map { ev(it, 0.0) }
                    is JsonPrimitive -> evalArray(elem.content, env)
                    else -> emptyList()
                }

                when (shape.kind.lowercase()) {
                    "line" -> drawLine(
                        color = color,
                        start = Offset(tx(ev(shape.x)), ty(ev(shape.y))),
                        end = Offset(tx(ev(shape.x2)), ty(ev(shape.y2))),
                        strokeWidth = stroke.width,
                        cap = StrokeCap.Round,
                        pathEffect = pathEffect,
                    )
                    "arrow" -> {
                        val p1 = Offset(tx(ev(shape.x)), ty(ev(shape.y)))
                        val p2 = Offset(tx(ev(shape.x2)), ty(ev(shape.y2)))
                        drawLine(color, p1, p2, strokeWidth = stroke.width, cap = StrokeCap.Round, pathEffect = pathEffect)
                        val angle = atan2((p2.y - p1.y).toDouble(), (p2.x - p1.x).toDouble())
                        val headLen = 9.dp.toPx()
                        val a1 = Offset((p2.x - headLen * cos(angle - 0.45)).toFloat(), (p2.y - headLen * sin(angle - 0.45)).toFloat())
                        val a2 = Offset((p2.x - headLen * cos(angle + 0.45)).toFloat(), (p2.y - headLen * sin(angle + 0.45)).toFloat())
                        drawLine(color, p2, a1, strokeWidth = stroke.width, cap = StrokeCap.Round)
                        drawLine(color, p2, a2, strokeWidth = stroke.width, cap = StrokeCap.Round)
                    }
                    "circle" -> {
                        val r = (ev(shape.r, 5.0) * scale).toFloat().coerceAtLeast(1f)
                        val c = Offset(tx(ev(shape.x)), ty(ev(shape.y)))
                        if (shape.fill) drawCircle(color.copy(alpha = 0.22f), r, c)
                        drawCircle(color, r, c, style = stroke)
                    }
                    "arc" -> {
                        val r = (ev(shape.r, 12.0) * scale).toFloat().coerceAtLeast(1f)
                        val cx = tx(ev(shape.x))
                        val cy = ty(ev(shape.y))
                        val startA = ev(shape.startAngle, 0.0).toFloat()
                        val sweepA = ev(shape.sweepAngle, 90.0).toFloat()
                        drawArc(
                            color = color,
                            startAngle = startA,
                            sweepAngle = sweepA,
                            useCenter = false,
                            topLeft = Offset(cx - r, cy - r),
                            size = Size(r * 2f, r * 2f),
                            style = stroke,
                        )
                    }
                    "point" -> {
                        val r = (shape.strokeWidth.coerceIn(2.5f, 7f)).dp.toPx()
                        drawCircle(color, radius = r, center = Offset(tx(ev(shape.x)), ty(ev(shape.y))))
                    }
                    "rect" -> {
                        val tl = Offset(tx(ev(shape.x)), ty(ev(shape.y)))
                        val sz = Size((ev(shape.w, 10.0) * scale).toFloat(), (ev(shape.h, 10.0) * scale).toFloat())
                        if (shape.fill) drawRect(color.copy(alpha = 0.2f), tl, sz)
                        drawRect(color, tl, sz, style = stroke)
                    }
                    "polyline", "polygon" -> {
                        val xs = evArr(shape.xs)
                        val ys = evArr(shape.ys)
                        val count = minOf(xs.size, ys.size)
                        if (count >= 2) {
                            val path = Path().apply {
                                moveTo(tx(xs[0]), ty(ys[0]))
                                for (i in 1 until count) lineTo(tx(xs[i]), ty(ys[i]))
                                if (shape.kind.equals("polygon", ignoreCase = true)) close()
                            }
                            if (shape.fill) drawPath(path, color.copy(alpha = 0.18f))
                            drawPath(path, color, style = stroke)
                        }
                    }
                    "label" -> {
                        textPaint.color = color.toArgb()
                        textPaint.textAlign = when (shape.align?.lowercase()) {
                            "center" -> Paint.Align.CENTER
                            "right" -> Paint.Align.RIGHT
                            else -> Paint.Align.LEFT
                        }
                        drawMathCanvasText(
                            drawContext.canvas.nativeCanvas,
                            interpolateRaw(shape.text.orEmpty(), env),
                            tx(ev(shape.x)),
                            ty(ev(shape.y)),
                            textPaint,
                        )
                    }
                }
            }
        }
    }
}

internal fun evalOptionalBoolean(
    elem: JsonElement?,
    env: Map<String, ExprValue>,
    default: Boolean = true,
): Boolean {
    if (elem == null) return default
    val prim = elem as? JsonPrimitive ?: return default
    prim.booleanOrNull?.let { return it }
    val raw = prim.content.trim()
    if (raw.isEmpty()) return default
    if (raw.equals("true", ignoreCase = true)) return true
    if (raw.equals("false", ignoreCase = true)) return false
    val expr = if (raw.startsWith("{{") && raw.endsWith("}}")) {
        raw.substring(2, raw.length - 2).trim()
    } else {
        raw
    }
    return try {
        SafeExpressionEngine.evaluate(expr, env).asBool()
    } catch (_: Exception) {
        default
    }
}

private fun evalDisplayRaw(expr: String?, env: Map<String, ExprValue>): String {
    if (expr.isNullOrBlank()) return "—"
    val trimmed = expr.trim()
    if (trimmed.contains("{{")) {
        return interpolateRaw(trimmed, env)
    }
    return try {
        formatCompactValue(SafeExpressionEngine.evaluate(trimmed, env))
    } catch (_: Exception) {
        trimmed
    }
}

private fun formatCompactValue(v: ExprValue): String = when (v) {
    is ExprValue.Num -> {
        val d = v.asDouble()
        when {
            !d.isFinite() -> "—"
            abs(d) < 1e-9 -> "0"
            abs(d - round(d)) < 1e-6 -> round(d).toLong().toString()
            abs(d) >= 10000 || abs(d) < 0.0001 -> String.format(java.util.Locale.US, "%.2e", d)
            abs(d) < 0.01 -> String.format(java.util.Locale.US, "%.4f", d).trimEnd('0').trimEnd('.')
            else -> String.format(java.util.Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')
        }
    }
    else -> v.asDisplayString()
}

private fun niceAxisBounds(minRaw: Double, maxRaw: Double): Pair<Double, Double> {
    val span = (maxRaw - minRaw).takeIf { it > 1e-9 } ?: return (minRaw - 1.0) to (maxRaw + 1.0)
    val rawStep = span / 4.0
    val mag = 10.0.pow(floor(log10(rawStep)))
    val norm = rawStep / mag
    val niceStep = when {
        norm <= 1.0 -> 1.0 * mag
        norm <= 2.0 -> 2.0 * mag
        norm <= 2.5 -> 2.5 * mag
        norm <= 5.0 -> 5.0 * mag
        else -> 10.0 * mag
    }
    val lo = floor(minRaw / niceStep) * niceStep
    val hi = ceil(maxRaw / niceStep) * niceStep
    return lo to if (hi > lo) hi else lo + niceStep * 4.0
}

internal fun stripRedundantLeadingHeading(spec: GenUiSpec): GenUiNode {
    if (spec.title.isNullOrBlank()) return spec.root
    if (spec.root.type != "column" || spec.root.children.isEmpty()) return spec.root
    val first = spec.root.children.first()
    if (first.type != "heading") return spec.root
    if (!first.visibleIf.isNullOrBlank()) return spec.root
    if (first.text?.contains("{{") == true) return spec.root
    return spec.root.copy(children = spec.root.children.drop(1))
}

internal fun formatComponentMath(raw: String): String = formatMathToPlainUnicode(raw)

private data class ResolvedPlotRegion(
    val xMin: Double?,
    val xMax: Double?,
    val yMin: Double?,
    val yMax: Double?,
    val color: Color,
    val label: String?,
    val alpha: Float,
)

private fun evalOptionalNum(elem: JsonElement?, env: Map<String, ExprValue>): Double? {
    if (elem == null) return null
    val prim = elem as? JsonPrimitive ?: return null
    if (!prim.isString) return prim.doubleOrNull
    val raw = prim.content.trim()
    if (raw.isEmpty()) return null
    raw.toDoubleOrNull()?.let { return it }
    return try {
        SafeExpressionEngine.evaluate(raw, env).asDouble().takeIf { it.isFinite() }
    } catch (_: Exception) {
        null
    }
}

private fun evalOptionalStringList(elem: JsonElement?, env: Map<String, ExprValue>): List<String>? {
    if (elem == null) return null
    return when (elem) {
        is JsonArray -> elem.map { (it as? JsonPrimitive)?.content ?: it.toString() }
        is JsonPrimitive -> {
            val raw = elem.content.trim()
            if (raw.isEmpty()) return null
            try {
                when (val v = SafeExpressionEngine.evaluate(raw, env)) {
                    is ExprValue.Arr -> v.items.map { it.asDisplayString() }
                    else -> listOf(v.asDisplayString())
                }
            } catch (_: Exception) {
                null
            }
        }
        else -> null
    }
}

private fun evalArray(expr: String, env: Map<String, ExprValue>): List<Double> =
    evalArray(JsonPrimitive(expr), env)

internal fun evalArray(exprElem: JsonElement, env: Map<String, ExprValue>): List<Double> {
    if (exprElem is JsonArray) {
        return exprElem.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
    }
    val clean = ((exprElem as? JsonPrimitive)?.content ?: exprElem.toString()).trim()
    val res = try {
        if (clean.startsWith("$") && !clean.contains(" ")) {
            env[clean.removePrefix("$")]
        } else {
            SafeExpressionEngine.evaluate(clean, env)
        }
    } catch (_: Exception) {
        null
    }
    return when (res) {
        is ExprValue.Arr -> res.items.map { it.asDouble() }
        else -> emptyList()
    }
}

private val interpRegex = Regex("""\{\{(.+?)\}\}""")
internal fun interpolateRaw(template: String, env: Map<String, ExprValue>): String =
    interpRegex.replace(template) { m ->
        try {
            formatCompactValue(SafeExpressionEngine.evaluate(m.groupValues[1], env))
        } catch (_: Exception) {
            m.value
        }
    }

internal fun interpolateText(template: String, env: Map<String, ExprValue>): String =
    formatComponentMath(interpolateRaw(template, env))

private fun formatTick(v: Double): String = when {
    abs(v) < 1e-9 -> "0"
    abs(v) >= 1000 || abs(v) < 0.01 -> String.format(java.util.Locale.US, "%.1e", v)
    abs(v - round(v)) < 1e-6 -> round(v).toLong().toString()
    else -> String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
}

private fun GenUiNode.resolvedText(): String =
    listOfNotNull(text, content, body, message, description, subtitle)
        .firstOrNull { it.isNotBlank() }
        .orEmpty()

private fun toneColor(tone: String?, palette: LuminaPalette): Color = when (tone?.lowercase()) {
    "accent", "primary", "info", "blue" -> if (palette.isDark) Color(0xFF5B9CF6) else Color(0xFF2563EB)
    "warning", "amber", "orange" -> if (palette.isDark) Color(0xFFE88D4F) else Color(0xFFD97706)
    "positive", "success", "green" -> if (palette.isDark) Color(0xFF5EC485) else Color(0xFF16A34A)
    "danger", "error", "red" -> if (palette.isDark) Color(0xFFE57373) else Color(0xFFDC2626)
    "violet", "purple" -> if (palette.isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
    else -> palette.textSecondary
}

private fun resolveSeriesColor(colorSpec: String?, index: Int, palette: LuminaPalette): Color = when (colorSpec?.lowercase()) {
    "primary", "accent", "blue" -> if (palette.isDark) Color(0xFF5B9CF6) else Color(0xFF2563EB)
    "warning", "amber", "orange" -> if (palette.isDark) Color(0xFFE88D4F) else Color(0xFFD97706)
    "positive", "green" -> if (palette.isDark) Color(0xFF5EC485) else Color(0xFF16A34A)
    "danger", "red" -> if (palette.isDark) Color(0xFFE57373) else Color(0xFFDC2626)
    "violet", "purple" -> if (palette.isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
    "muted", "gray" -> palette.textMuted
    else -> {
        if (colorSpec != null && colorSpec.startsWith("#") && (colorSpec.length == 7 || colorSpec.length == 9)) {
            try {
                Color(android.graphics.Color.parseColor(colorSpec))
            } catch (_: Exception) {
                palette.chartSeries[index % palette.chartSeries.size]
            }
        } else {
            palette.chartSeries[index % palette.chartSeries.size]
        }
    }
}

private const val DEFAULT_PLAYBACK_DURATION_SEC = 10.0
private const val MAX_PLAYBACK_DURATION_SEC = 60.0

private fun resolveTimerPlayKey(spec: GenUiSpec, enabledExpr: String): String? {
    val trimmed = enabledExpr.trim()
    if (trimmed in spec.state) return trimmed
    if ("playing" in spec.state) return "playing"
    return null
}

private data class ResolvedPlotRefLine(
    val axis: String,
    val value: Double,
    val color: Color,
    val label: String?,
    val dashed: Boolean,
)
