package com.genui.learn.core.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

enum class TideState {
    LISTENING, // Powder blue (#BFD3EA / #9DB9DC) — ready / awaiting user
    SPEAKING,  // Terracotta blush (#E9A48E / #DE8C73) — AI streaming / responding
    IDLE,      // Sand (#E6D7B8 / #D9C59C) — browsing, history, settings, or error fallback
}

/**
 * The signature Ivory Tide luminous bottom gradient + breathing elliptical deep swell.
 * Cross-fades smoothly across states over 600ms; renders at 70% opacity on dark night paper.
 */
@Composable
fun IvoryTideBackground(
    state: TideState,
    heightFraction: Float = 0.44f,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLuminaPalette.current
    val alphaScale = if (palette.isDark) 0.88f else 1.0f

    val targetCrest = when (state) {
        TideState.LISTENING -> palette.tideListening
        TideState.SPEAKING -> palette.tideSpeaking
        TideState.IDLE -> palette.tideIdle
    }
    val targetDeep = when (state) {
        TideState.LISTENING -> palette.tideListeningDeep
        TideState.SPEAKING -> palette.tideSpeakingDeep
        TideState.IDLE -> palette.tideIdleDeep
    }

    val crestColor by animateColorAsState(
        targetValue = targetCrest,
        animationSpec = tween(durationMillis = 600),
        label = "tide_crest",
    )
    val deepColor by animateColorAsState(
        targetValue = targetDeep,
        animationSpec = tween(durationMillis = 600),
        label = "tide_deep",
    )

    val breatheTransition = rememberInfiniteTransition(label = "tide_breathe")
    val breatheScale by breatheTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4000, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "tide_swell_height",
    )
    val swellMultiplier = if (state == TideState.LISTENING) breatheScale else 1.0f

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val tideH = (h * heightFraction.coerceIn(0.10f, 0.48f)) * swellMultiplier
        val tideTop = h - tideH

        // 1. Soft vertical tide rising from bottom edge
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.32f to crestColor.copy(alpha = 0.28f * alphaScale),
                    0.72f to crestColor.copy(alpha = 0.74f * alphaScale),
                    1.0f to deepColor.copy(alpha = 0.92f * alphaScale),
                ),
                startY = tideTop,
                endY = h,
            ),
            topLeft = Offset(0f, tideTop),
            size = Size(w, tideH),
        )

        // 2. Diffused elliptical deep swell glowing from bottom-center
        val swellRadius = maxOf(w * 0.68f, tideH * 0.95f)
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to deepColor.copy(alpha = 0.62f * alphaScale),
                    0.52f to crestColor.copy(alpha = 0.24f * alphaScale),
                    1.0f to Color.Transparent,
                ),
                center = Offset(w * 0.5f, h + tideH * 0.12f),
                radius = swellRadius,
            ),
            radius = swellRadius,
            center = Offset(w * 0.5f, h + tideH * 0.12f),
        )
    }
}
