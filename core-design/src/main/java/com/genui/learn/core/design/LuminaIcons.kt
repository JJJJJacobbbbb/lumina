package com.genui.learn.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ivory Tide soft diffused shadow (#3A4250 @ 10% on light, subtle black on night paper).
 */
fun Modifier.luminaSoftShadow(
    elevation: Dp,
    shape: Shape,
    isDark: Boolean,
): Modifier {
    val ambient = if (isDark) Color.Black.copy(alpha = 0.28f) else Color(0xFF3A4250).copy(alpha = 0.10f)
    val spot = if (isDark) Color.Black.copy(alpha = 0.36f) else Color(0xFF3A4250).copy(alpha = 0.12f)
    return this.shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = ambient,
        spotColor = spot,
    )
}

/**
 * Bare hairline-weight vector glyphs matching Ivory Tide's top bar and capsule aesthetics.
 */
object LuminaIcons {
    /** Clock with counter-clockwise arrow (history / conversations) */
    val History: ImageVector by lazy {
        ImageVector.Builder(
            name = "IvoryHistory",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Open circle arc
                moveTo(4.2f, 12f)
                curveTo(4.2f, 7.7f, 7.7f, 4.2f, 12f, 4.2f)
                curveTo(16.3f, 4.2f, 19.8f, 7.7f, 19.8f, 12f)
                curveTo(19.8f, 16.3f, 16.3f, 19.8f, 12f, 19.8f)
                curveTo(9.1f, 19.8f, 6.6f, 18.2f, 5.2f, 15.8f)
                // Counter-clockwise arrowhead
                moveTo(2.6f, 9.6f)
                lineTo(4.2f, 12.2f)
                lineTo(6.8f, 10.6f)
                // Clock hands
                moveTo(12f, 8.2f)
                lineTo(12f, 12.2f)
                lineTo(14.8f, 13.8f)
            }
        }.build()
    }

    /** Horizontal 3-line sliders (settings) */
    val Sliders: ImageVector by lazy {
        ImageVector.Builder(
            name = "IvorySliders",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 7f)
                lineTo(20f, 7f)
                moveTo(4f, 12f)
                lineTo(20f, 12f)
                moveTo(4f, 17f)
                lineTo(20f, 17f)
                // Subtle tick marks
                moveTo(9f, 5.4f)
                lineTo(9f, 8.6f)
                moveTo(15.5f, 10.4f)
                lineTo(15.5f, 13.6f)
                moveTo(10.5f, 15.4f)
                lineTo(10.5f, 18.6f)
            }
        }.build()
    }

    val Menu: ImageVector by lazy {
        ImageVector.Builder(
            name = "LuminaMenu",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4.5f, 9f)
                lineTo(19.5f, 9f)
                moveTo(4.5f, 15f)
                lineTo(14.5f, 15f)
            }
        }.build()
    }

    val NewChat: ImageVector by lazy {
        ImageVector.Builder(
            name = "LuminaNewChat",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12.5f, 5f)
                lineTo(7f, 5f)
                curveTo(5.34f, 5f, 4f, 6.34f, 4f, 8f)
                lineTo(4f, 17f)
                curveTo(4f, 18.66f, 5.34f, 20f, 7f, 20f)
                lineTo(16f, 20f)
                curveTo(17.66f, 20f, 19f, 18.66f, 19f, 17f)
                lineTo(19f, 11.5f)
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(18.2f, 4.3f)
                curveTo(18.8f, 3.7f, 19.7f, 3.7f, 20.3f, 4.3f)
                curveTo(20.9f, 4.9f, 20.9f, 5.8f, 20.3f, 6.4f)
                lineTo(12.2f, 14.5f)
                lineTo(9.2f, 15.3f)
                lineTo(10f, 12.3f)
                close()
            }
        }.build()
    }

    val FloatingWindow: ImageVector by lazy {
        ImageVector.Builder(
            name = "LuminaFloatingWindow",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6f, 4.5f)
                lineTo(18f, 4.5f)
                curveTo(19.66f, 4.5f, 21f, 5.84f, 21f, 7.5f)
                lineTo(21f, 16.5f)
                curveTo(21f, 18.16f, 19.66f, 19.5f, 18f, 19.5f)
                lineTo(6f, 19.5f)
                curveTo(4.34f, 19.5f, 3f, 18.16f, 3f, 16.5f)
                lineTo(3f, 7.5f)
                curveTo(3f, 5.84f, 4.34f, 4.5f, 6f, 4.5f)
                close()
            }
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12.5f, 11.5f)
                lineTo(17.5f, 11.5f)
                curveTo(18.05f, 11.5f, 18.5f, 11.95f, 18.5f, 12.5f)
                lineTo(18.5f, 16f)
                curveTo(18.5f, 16.55f, 18.05f, 17f, 17.5f, 17f)
                lineTo(12.5f, 17f)
                curveTo(11.95f, 17f, 11.5f, 16.55f, 11.5f, 16f)
                lineTo(11.5f, 12.5f)
                curveTo(11.5f, 11.95f, 11.95f, 11.5f, 12.5f, 11.5f)
                close()
            }
        }.build()
    }

    val Sparkle: ImageVector by lazy {
        ImageVector.Builder(
            name = "LuminaSparkle",
            defaultWidth = 28.dp,
            defaultHeight = 28.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 2f)
                curveTo(12.9f, 7.4f, 16.6f, 11.1f, 22f, 12f)
                curveTo(16.6f, 12.9f, 12.9f, 16.6f, 12f, 22f)
                curveTo(11.1f, 16.6f, 7.4f, 12.9f, 2f, 12f)
                curveTo(7.4f, 11.1f, 11.1f, 7.4f, 12f, 2f)
                close()
            }
        }.build()
    }

    /** Sharp geometric faceted 4-point diamond star matching ic_lumina_launcher.xml */
    val LuminaMark: ImageVector by lazy {
        ImageVector.Builder(
            name = "LuminaMark",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 2.5f)
                lineTo(14.5f, 9.5f)
                lineTo(21.5f, 12f)
                lineTo(14.5f, 14.5f)
                lineTo(12f, 21.5f)
                lineTo(9.5f, 14.5f)
                lineTo(2.5f, 12f)
                lineTo(9.5f, 9.5f)
                close()
            }
        }.build()
    }
}
