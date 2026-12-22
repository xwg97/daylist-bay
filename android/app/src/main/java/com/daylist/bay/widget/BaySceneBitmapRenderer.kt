package com.daylist.bay.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.random.Random

/**
 * Renders the Bay Sunrise or Moonlit Harbor header artwork onto a Bitmap for the Glance widget.
 * Sun/moon and sailboat are positioned clear of top-right action buttons, and the bottom edge
 * fades smoothly to full transparency so no seam appears on translucent cards.
 */
object BaySceneBitmapRenderer {
    fun renderHeader(widthPx: Int, heightPx: Int, opacityPercent: Int, dark: Boolean = false): Bitmap {
        val w = widthPx.coerceIn(240, 1100)
        val h = heightPx.coerceIn(96, 360)
        val alpha = ((opacityPercent.coerceIn(60, 100) / 100f) * 255f).toInt().coerceIn(150, 255)
        fun withAlpha(rgb: Int): Int = Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb))

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sx = w / 372f
        val sy = h / 157f
        fun x(v: Float) = v * sx
        fun y(v: Float) = v * sy

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL

        if (!dark) {
            paint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    withAlpha(0xC9E8F2),
                    withAlpha(0xF0F7F5),
                    withAlpha(0xFFEACA),
                    withAlpha(0xFBFDFE)
                ),
                floatArrayOf(0f, 0.45f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            paint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    withAlpha(0x0A1622),
                    withAlpha(0x132638),
                    withAlpha(0x1B3548),
                    withAlpha(0x0F1B24)
                ),
                floatArrayOf(0f, 0.45f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null

        val rng = Random(71)
        if (dark) {
            for (i in 0 until 16) {
                val stx = rng.nextInt(130, 360).toFloat()
                val sty = rng.nextInt(10, 68).toFloat()
                val r = (0.6f + rng.nextFloat() * 0.7f) * minOf(sx, sy).coerceAtLeast(sy * 0.85f)
                paint.color = Color.argb((alpha * (0.3f + rng.nextFloat() * 0.45f)).toInt(), 225, 240, 250)
                c.drawCircle(x(stx), y(sty), r, paint)
            }
        }

        // Sun / Moon shifted left so top-right refresh / '+' buttons never overlap it
        val orbX = x(228f)
        val orbY = y(74f)
        val glowR = 54f * minOf(sx, sy).coerceAtLeast(sy * 0.88f)
        if (!dark) {
            paint.shader = RadialGradient(
                orbX, orbY, glowR,
                Color.argb(alpha, 0xFF, 0xF2, 0xC6),
                Color.argb(0, 0xFF, 0xE7, 0xB7),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(orbX, orbY, glowR, paint)
            paint.shader = null
            paint.color = withAlpha(0xFFB476)
            c.drawCircle(orbX, orbY, 16f * minOf(sx, sy).coerceAtLeast(sy * 0.88f), paint)
        } else {
            paint.shader = RadialGradient(
                orbX, orbY, glowR,
                Color.argb((alpha * 0.34f).toInt(), 0xDD, 0xF0, 0xFA),
                Color.argb(0, 0xDD, 0xF0, 0xFA),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(orbX, orbY, glowR, paint)
            paint.shader = null
            paint.color = withAlpha(0xEAF4FA)
            c.drawCircle(orbX, orbY, 14.5f * minOf(sx, sy).coerceAtLeast(sy * 0.88f), paint)
        }

        fun drawRidge(nodes: List<Pair<Float, Float>>, baseY: Float, color: Int) {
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
            paint.color = color
            c.drawPath(path, paint)
        }

        drawRidge(
            listOf(
                0f to 104f, 74f to 101f, 125f to 94f, 144f to 97f, 172f to 85f,
                183f to 87f, 207f to 76f, 223f to 83f, 238f to 83f, 264f to 96f,
                304f to 84f, 332f to 70f, 344f to 73f, 372f to 55f
            ),
            109f,
            withAlpha(if (dark) 0x1E3A4A else 0xB4D3D6)
        )
        drawRidge(
            listOf(
                0f to 108f, 111f to 106f, 159f to 98f, 177f to 94f, 199f to 96f,
                212f to 89f, 224f to 92f, 259f to 103f, 286f to 101f, 311f to 89f,
                330f to 91f, 372f to 70f
            ),
            108f,
            withAlpha(if (dark) 0x183040 else 0x81B8C4)
        )

        paint.shader = if (!dark) {
            LinearGradient(
                0f, y(104f), 0f, h.toFloat(),
                intArrayOf(withAlpha(0x7CBCCA), withAlpha(0xB4DADE), withAlpha(0xFBFDFE)),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                0f, y(104f), 0f, h.toFloat(),
                intArrayOf(withAlpha(0x153042), withAlpha(0x122634), withAlpha(0x0F1B24)),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, y(104f), w.toFloat(), h.toFloat(), paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = if (!dark) {
            Color.argb((alpha * 0.9f).toInt(), 0xFF, 0xF2, 0xCB)
        } else {
            Color.argb((alpha * 0.55f).toInt(), 0xCF, 0xE8, 0xF2)
        }
        paint.strokeWidth = 1.4f * sy
        for (i in 0 until 12) {
            val ry = 106f + i * 2.1f
            val rx = 228f + (rng.nextFloat() * 14f - 7f)
            val half = 2f + rng.nextFloat() * 11f
            c.drawLine(x(rx - half), y(ry), x(rx + half), y(ry), paint)
        }
        paint.style = Paint.Style.FILL

        drawRidge(
            listOf(289f to 110f, 310f to 104f, 321f to 102f, 337f to 93f, 352f to 92f, 372f to 80f),
            111f,
            withAlpha(if (dark) 0x112534 else 0x387E90)
        )
        drawRidge(
            listOf(312f to 115f, 326f to 110f, 341f to 108f, 361f to 98f, 372f to 97f),
            116f,
            withAlpha(if (dark) 0x0B1A26 else 0x20586C)
        )

        val washRgb = if (dark) 0x0F1B24 else 0xEFF8FB
        paint.shader = LinearGradient(
            0f, 0f, x(182f), 0f,
            intArrayOf(
                withAlpha(washRgb),
                Color.argb((alpha * 0.88f).toInt(), Color.red(washRgb), Color.green(washRgb), Color.blue(washRgb)),
                Color.argb(0, Color.red(washRgb), Color.green(washRgb), Color.blue(washRgb))
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, x(182f), h.toFloat(), paint)
        paint.shader = null

        fun drawPoly(color: Int, vararg pts: Pair<Float, Float>) {
            val p = Path()
            p.moveTo(x(pts[0].first), y(pts[0].second))
            for (i in 1 until pts.size) p.lineTo(x(pts[i].first), y(pts[i].second))
            p.close()
            paint.color = color
            c.drawPath(p, paint)
        }
        drawPoly(withAlpha(if (dark) 0xB9D5E0 else 0xFFFFFF), 186f to 88f, 186f to 117f, 173f to 117f)
        drawPoly(withAlpha(if (dark) 0x8FB6C6 else 0xFFFDF0), 188f to 94f, 188f to 117f, 198f to 117f)
        drawPoly(withAlpha(if (dark) 0x091722 else 0x24566C), 170f to 119f, 201f to 119f, 196f to 123f, 176f to 123f)

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(
                0f, y(116f), 0f, h.toFloat(),
                intArrayOf(Color.argb(255, 0, 0, 0), Color.argb(0, 0, 0, 0)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, y(116f), w.toFloat(), h.toFloat(), maskPaint)
        return bmp
    }
}
