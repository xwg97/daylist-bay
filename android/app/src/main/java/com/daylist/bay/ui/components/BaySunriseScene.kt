package com.daylist.bay.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.daylist.bay.ui.theme.BayColors
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Faithfully reproduces the Bay Sunrise / Moonlit Harbor header artwork from Windows DayListBay2.
 * Cached into an offscreen ImageBitmap once per (size, cornerWashLeft, isDark) so scrolling and
 * redraws cost a single GPU texture blit (< 0.1 ms) with zero per-frame Path allocations.
 */
@Composable
fun BaySunriseHeaderArt(
    modifier: Modifier = Modifier,
    cornerWashLeft: Boolean = true,
    darkTheme: Boolean = BayColors.isDark
) {
    key(cornerWashLeft, darkTheme) {
        Spacer(
            modifier = modifier.drawWithCache {
                val w = size.width.roundToInt().coerceAtLeast(1)
                val h = size.height.roundToInt().coerceAtLeast(1)
                val cached = ImageBitmap(w, h)
                val canvas = Canvas(cached)
                CanvasDrawScope().draw(
                    density = this,
                    layoutDirection = layoutDirection,
                    canvas = canvas,
                    size = Size(w.toFloat(), h.toFloat())
                ) {
                    if (darkTheme) {
                        drawBayNightScene(cornerWashLeft = cornerWashLeft)
                    } else {
                        drawBaySunriseScene(cornerWashLeft = cornerWashLeft)
                    }
                }
                onDrawBehind {
                    drawImage(cached)
                }
            }
        )
    }
}

private fun DrawScope.drawBaySunriseScene(cornerWashLeft: Boolean) {
    val sx = size.width / 372f
    val sy = size.height / 157f
    fun x(v: Float) = v * sx
    fun y(v: Float) = v * sy

    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(0xFFC9E8F2),
            0.45f to Color(0xFFF0F7F5),
            0.68f to Color(0xFFFFEACA),
            1f to Color(0xFFFBFDFE),
            startY = 0f,
            endY = size.height
        ),
        size = size
    )

    val sunCenter = Offset(x(264f), y(81f))
    val glowRadius = 58f * minOf(sx, sy).coerceAtLeast(sx * 0.85f)
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0xFFFFF2C6),
            1f to Color(0x00FFE7B7),
            center = sunCenter,
            radius = glowRadius
        ),
        radius = glowRadius,
        center = sunCenter
    )
    drawCircle(
        color = Color(0xFFFFB476),
        radius = 18f * minOf(sx, sy).coerceAtLeast(sy * 0.9f),
        center = sunCenter
    )

    val rng = Random(71)
    fun drawRidge(nodes: List<Pair<Float, Float>>, baseY: Float, color: Color) {
        val path = Path()
        path.moveTo(x(nodes.first().first), y(baseY))
        for (idx in 0 until nodes.lastIndex) {
            val (x1, y1) = nodes[idx]
            val (x2, y2) = nodes[idx + 1]
            var cur = x1
            while (cur < x2) {
                val t = (cur - x1) / (x2 - x1)
                val jitter = (rng.nextFloat() * 1.7f) - 0.85f
                path.lineTo(x(cur), y(y1 + (y2 - y1) * t + jitter))
                cur += 2f
            }
        }
        path.lineTo(x(nodes.last().first), y(nodes.last().second))
        path.lineTo(x(nodes.last().first), y(baseY))
        path.close()
        drawPath(path, color = color)
    }

    drawRidge(
        listOf(
            0f to 104f, 74f to 101f, 125f to 94f, 144f to 97f, 172f to 85f,
            183f to 87f, 207f to 76f, 223f to 83f, 238f to 83f, 264f to 96f,
            304f to 84f, 332f to 70f, 344f to 73f, 372f to 55f
        ),
        109f,
        Color(0xFFB4D3D6)
    )
    drawRidge(
        listOf(
            0f to 108f, 111f to 106f, 159f to 98f, 177f to 94f, 199f to 96f,
            212f to 89f, 224f to 92f, 259f to 103f, 286f to 101f, 311f to 89f,
            330f to 91f, 372f to 70f
        ),
        108f,
        Color(0xFF81B8C4)
    )

    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(0xFF7CBCCA),
            0.42f to Color(0xFFB4DADE),
            1f to Color(0xFFFBFDFE),
            startY = y(104f),
            endY = size.height
        ),
        topLeft = Offset(0f, y(104f)),
        size = Size(size.width, size.height - y(104f))
    )

    for (i in 0 until 69) {
        val rx = rng.nextInt(0, 370).toFloat()
        val ry = rng.nextInt(105, 143).toFloat()
        val w = rng.nextInt(4, 29).toFloat()
        val sw = (0.5f + rng.nextFloat() * 0.9f) * sy
        drawLine(
            color = Color(0x70FFFFFF),
            start = Offset(x(rx), y(ry)),
            end = Offset(x(rx + w), y(ry)),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }

    for (i in 0 until 16) {
        val ry = 105f + i * 1.9f
        val rx = 264f + (rng.nextFloat() * 16f - 8f)
        val half = 2f + rng.nextFloat() * 13f
        drawLine(
            color = Color(0xFFFFF2CB),
            start = Offset(x(rx - half), y(ry)),
            end = Offset(x(rx + half), y(ry)),
            strokeWidth = 1.4f * sy,
            cap = StrokeCap.Round
        )
    }

    drawRidge(
        listOf(289f to 110f, 310f to 104f, 321f to 102f, 337f to 93f, 352f to 92f, 372f to 80f),
        111f,
        Color(0xFF387E90)
    )
    drawRidge(
        listOf(312f to 115f, 326f to 110f, 341f to 108f, 361f to 98f, 372f to 97f),
        116f,
        Color(0xFF20586C)
    )

    if (cornerWashLeft) {
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color(0xFFEFF8FB),
                0.52f to Color(0xE2EFF8FB),
                1f to Color(0x00EFF8FB),
                startX = 0f,
                endX = x(205f)
            ),
            topLeft = Offset.Zero,
            size = Size(x(205f), size.height)
        )
    }

    fun poly(color: Color, vararg pts: Pair<Float, Float>) {
        val p = Path()
        p.moveTo(x(pts[0].first), y(pts[0].second))
        for (i in 1 until pts.size) p.lineTo(x(pts[i].first), y(pts[i].second))
        p.close()
        drawPath(p, color = color)
    }
    poly(Color.White, 219f to 91f, 219f to 119f, 206f to 119f)
    poly(Color(0xFFFFFDF0), 221f to 97f, 221f to 119f, 231f to 119f)
    poly(Color(0xFF24566C), 203f to 121f, 234f to 121f, 229f to 125f, 209f to 125f)
    drawLine(
        color = Color(0xFF458699),
        start = Offset(x(220f), y(91f)),
        end = Offset(x(220f), y(120f)),
        strokeWidth = 1f * sx
    )

    val gulls = listOf(Triple(187f, 57f, 6f), Triple(207f, 47f, 4f), Triple(218f, 60f, 3f))
    val gullStroke = Stroke(width = 1.35f * minOf(sx, sy), cap = StrokeCap.Round, join = StrokeJoin.Round)
    for ((gx, gy, a) in gulls) {
        val p = Path().apply {
            moveTo(x(gx - a), y(gy - a * 0.4f))
            quadraticTo(x(gx - 2f), y(gy - 2f), x(gx), y(gy + 1f))
            quadraticTo(x(gx + 2f), y(gy - 3f), x(gx + a), y(gy - a * 0.7f))
        }
        drawPath(p, color = Color(0xFF386377), style = gullStroke)
    }

    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(0x00FBFDFE),
            1f to Color(0xFFFBFDFE),
            startY = y(124f),
            endY = size.height
        ),
        topLeft = Offset(0f, y(124f)),
        size = Size(size.width, size.height - y(124f))
    )
}

private fun DrawScope.drawBayNightScene(cornerWashLeft: Boolean) {
    val sx = size.width / 372f
    val sy = size.height / 157f
    fun x(v: Float) = v * sx
    fun y(v: Float) = v * sy

    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(0xFF0A1622),
            0.45f to Color(0xFF132638),
            0.72f to Color(0xFF1B3548),
            1f to Color(0xFF0F1B24),
            startY = 0f,
            endY = size.height
        ),
        size = size
    )

    val rng = Random(71)
    for (i in 0 until 22) {
        val stx = rng.nextInt(140, 366).toFloat()
        val sty = rng.nextInt(16, 70).toFloat()
        val r = (0.6f + rng.nextFloat() * 0.65f) * minOf(sx, sy).coerceAtLeast(sy * 0.85f)
        val alpha = rng.nextInt(70, 191)
        drawCircle(
            color = Color(225, 240, 250, alpha),
            radius = r,
            center = Offset(x(stx), y(sty))
        )
    }

    val moonCenter = Offset(x(264f), y(81f))
    val glowRadius = 56f * minOf(sx, sy).coerceAtLeast(sx * 0.85f)
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color(0x55DDF0FA),
            1f to Color(0x00DDF0FA),
            center = moonCenter,
            radius = glowRadius
        ),
        radius = glowRadius,
        center = moonCenter
    )
    drawCircle(
        color = Color(0xFFEAF4FA),
        radius = 16.5f * minOf(sx, sy).coerceAtLeast(sy * 0.9f),
        center = moonCenter
    )

    fun drawRidge(nodes: List<Pair<Float, Float>>, baseY: Float, color: Color) {
        val path = Path()
        path.moveTo(x(nodes.first().first), y(baseY))
        for (idx in 0 until nodes.lastIndex) {
            val (x1, y1) = nodes[idx]
            val (x2, y2) = nodes[idx + 1]
            var cur = x1
            while (cur < x2) {
                val t = (cur - x1) / (x2 - x1)
                val jitter = (rng.nextFloat() * 1.7f) - 0.85f
                path.lineTo(x(cur), y(y1 + (y2 - y1) * t + jitter))
                cur += 2f
            }
        }
        path.lineTo(x(nodes.last().first), y(nodes.last().second))
        path.lineTo(x(nodes.last().first), y(baseY))
        path.close()
        drawPath(path, color = color)
    }

    drawRidge(
        listOf(
            0f to 104f, 74f to 101f, 125f to 94f, 144f to 97f, 172f to 85f,
            183f to 87f, 207f to 76f, 223f to 83f, 238f to 83f, 264f to 96f,
            304f to 84f, 332f to 70f, 344f to 73f, 372f to 55f
        ),
        109f,
        Color(0xFF1E3A4A)
    )
    drawRidge(
        listOf(
            0f to 108f, 111f to 106f, 159f to 98f, 177f to 94f, 199f to 96f,
            212f to 89f, 224f to 92f, 259f to 103f, 286f to 101f, 311f to 89f,
            330f to 91f, 372f to 70f
        ),
        108f,
        Color(0xFF183040)
    )

    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(0xFF153042),
            0.42f to Color(0xFF122634),
            1f to Color(0xFF0F1B24),
            startY = y(104f),
            endY = size.height
        ),
        topLeft = Offset(0f, y(104f)),
        size = Size(size.width, size.height - y(104f))
    )

    for (i in 0 until 60) {
        val rx = rng.nextInt(0, 370).toFloat()
        val ry = rng.nextInt(105, 143).toFloat()
        val w = rng.nextInt(4, 24).toFloat()
        val sw = (0.5f + rng.nextFloat() * 0.75f) * sy
        drawLine(
            color = Color(0x309CC8DA),
            start = Offset(x(rx), y(ry)),
            end = Offset(x(rx + w), y(ry)),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }

    for (i in 0 until 16) {
        val ry = 105f + i * 1.9f
        val rx = 264f + (rng.nextFloat() * 16f - 8f)
        val half = 2f + rng.nextFloat() * 12f
        drawLine(
            color = Color(0x88CFE8F2),
            start = Offset(x(rx - half), y(ry)),
            end = Offset(x(rx + half), y(ry)),
            strokeWidth = 1.35f * sy,
            cap = StrokeCap.Round
        )
    }

    drawRidge(
        listOf(289f to 110f, 310f to 104f, 321f to 102f, 337f to 93f, 352f to 92f, 372f to 80f),
        111f,
        Color(0xFF112534)
    )
    drawRidge(
        listOf(312f to 115f, 326f to 110f, 341f to 108f, 361f to 98f, 372f to 97f),
        116f,
        Color(0xFF0B1A26)
    )

    if (cornerWashLeft) {
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color(0xFF0F1B24),
                0.52f to Color(0xDF0F1B24),
                1f to Color(0x000F1B24),
                startX = 0f,
                endX = x(205f)
            ),
            topLeft = Offset.Zero,
            size = Size(x(205f), size.height)
        )
    }

    fun poly(color: Color, vararg pts: Pair<Float, Float>) {
        val p = Path()
        p.moveTo(x(pts[0].first), y(pts[0].second))
        for (i in 1 until pts.size) p.lineTo(x(pts[i].first), y(pts[i].second))
        p.close()
        drawPath(p, color = color)
    }
    poly(Color(0xFFB9D5E0), 219f to 91f, 219f to 119f, 206f to 119f)
    poly(Color(0xFF8FB6C6), 221f to 97f, 221f to 119f, 231f to 119f)
    poly(Color(0xFF091722), 203f to 121f, 234f to 121f, 229f to 125f, 209f to 125f)
    drawLine(
        color = Color(0xFF4D7A8E),
        start = Offset(x(220f), y(91f)),
        end = Offset(x(220f), y(120f)),
        strokeWidth = 1f * sx
    )

    val gulls = listOf(Triple(187f, 57f, 6f), Triple(207f, 47f, 4f), Triple(218f, 60f, 3f))
    val gullStroke = Stroke(width = 1.3f * minOf(sx, sy), cap = StrokeCap.Round, join = StrokeJoin.Round)
    for ((gx, gy, a) in gulls) {
        val p = Path().apply {
            moveTo(x(gx - a), y(gy - a * 0.4f))
            quadraticTo(x(gx - 2f), y(gy - 2f), x(gx), y(gy + 1f))
            quadraticTo(x(gx + 2f), y(gy - 3f), x(gx + a), y(gy - a * 0.7f))
        }
        drawPath(p, color = Color(0xFF5F879B), style = gullStroke)
    }

    drawRect(
        brush = Brush.verticalGradient(
            0f to Color(0x000F1B24),
            1f to Color(0xFF0F1B24),
            startY = y(124f),
            endY = size.height
        ),
        topLeft = Offset(0f, y(124f)),
        size = Size(size.width, size.height - y(124f))
    )
}
