package com.example.usbmediaplayer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Resolution-independent pale blue technology wallpaper for the home screen.
 * Drawn as vector paths so it stays crisp on 1280x800 panels and larger displays.
 */
class HomeTechBackgroundDrawable : Drawable() {
    private var drawableAlpha: Int = 255
    private var drawableColorFilter: ColorFilter? = null

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(b.width() / 1600f, b.height() / 1000f)

        val base = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, 1000f,
                intArrayOf(
                    Color.rgb(239, 247, 255),
                    Color.rgb(220, 237, 255),
                    Color.rgb(190, 220, 250)
                ),
                floatArrayOf(0f, 0.54f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = drawableAlpha
            colorFilter = drawableColorFilter
        }
        canvas.drawRect(0f, 0f, 1600f, 1000f, base)

        val centerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                790f, 405f, 930f,
                intArrayOf(
                    Color.argb(185, 255, 255, 255),
                    Color.argb(72, 245, 251, 255),
                    Color.argb(0, 240, 249, 255)
                ),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = drawableAlpha
            colorFilter = drawableColorFilter
        }
        canvas.drawRect(0f, 0f, 1600f, 1000f, centerGlow)

        val upperGlassRibbon = Path().apply {
            moveTo(-120f, 86f)
            cubicTo(85f, 118f, 185f, 83f, 330f, -34f)
            cubicTo(414f, -98f, 502f, -91f, 625f, -110f)
            lineTo(654f, -48f)
            cubicTo(490f, 2f, 405f, 77f, 294f, 160f)
            cubicTo(155f, 262f, 15f, 239f, -120f, 210f)
            close()
        }
        fillPath(
            canvas, upperGlassRibbon,
            intArrayOf(
                Color.argb(168, 255, 255, 255),
                Color.argb(92, 177, 220, 255),
                Color.argb(28, 70, 159, 244)
            ),
            0f, 0f, 610f, 245f
        )

        val upperRim = Path().apply {
            moveTo(-80f, 164f)
            cubicTo(110f, 184f, 207f, 127f, 365f, 12f)
            cubicTo(438f, -40f, 510f, -48f, 612f, -58f)
        }
        strokePath(
            canvas, upperRim,
            intArrayOf(
                Color.argb(220, 255, 255, 255),
                Color.argb(185, 80, 190, 255),
                Color.argb(90, 0, 133, 235)
            ),
            0f, 0f, 640f, 220f, 3.2f
        )

        val upperFineLine = Path().apply {
            moveTo(-80f, 205f)
            cubicTo(110f, 235f, 245f, 168f, 395f, 62f)
            cubicTo(475f, 5f, 545f, -5f, 650f, -8f)
        }
        strokePath(
            canvas, upperFineLine,
            intArrayOf(
                Color.argb(95, 255, 255, 255),
                Color.argb(155, 80, 205, 255),
                Color.argb(45, 0, 120, 230)
            ),
            0f, 0f, 650f, 230f, 1.8f
        )

        val bottomRibbon = Path().apply {
            moveTo(-120f, 590f)
            cubicTo(145f, 608f, 238f, 748f, 505f, 805f)
            cubicTo(830f, 878f, 1140f, 810f, 1715f, 590f)
            lineTo(1715f, 790f)
            cubicTo(1175f, 976f, 800f, 1002f, 410f, 900f)
            cubicTo(142f, 830f, -20f, 735f, -120f, 705f)
            close()
        }
        fillPath(
            canvas, bottomRibbon,
            intArrayOf(
                Color.argb(90, 255, 255, 255),
                Color.argb(112, 164, 215, 255),
                Color.argb(78, 73, 160, 236)
            ),
            0f, 580f, 1600f, 960f
        )

        val lowerGlassBand = Path().apply {
            moveTo(-100f, 680f)
            cubicTo(210f, 755f, 265f, 850f, 585f, 875f)
            cubicTo(925f, 905f, 1260f, 795f, 1690f, 650f)
            lineTo(1690f, 710f)
            cubicTo(1220f, 905f, 850f, 980f, 500f, 925f)
            cubicTo(205f, 875f, 70f, 780f, -100f, 755f)
            close()
        }
        fillPath(
            canvas, lowerGlassBand,
            intArrayOf(
                Color.argb(115, 255, 255, 255),
                Color.argb(55, 203, 235, 255),
                Color.argb(18, 37, 145, 232)
            ),
            0f, 650f, 1600f, 960f
        )

        val cyanWave = Path().apply {
            moveTo(-80f, 745f)
            cubicTo(230f, 815f, 350f, 855f, 620f, 855f)
            cubicTo(990f, 855f, 1290f, 790f, 1690f, 650f)
        }
        strokePath(
            canvas, cyanWave,
            intArrayOf(
                Color.argb(80, 255, 255, 255),
                Color.argb(210, 80, 224, 255),
                Color.argb(110, 0, 119, 235)
            ),
            0f, 650f, 1600f, 870f, 3.0f
        )

        val rightGlassSweep = Path().apply {
            moveTo(1110f, 1015f)
            cubicTo(1195f, 790f, 1300f, 555f, 1645f, 410f)
            lineTo(1645f, 560f)
            cubicTo(1395f, 690f, 1315f, 840f, 1265f, 1015f)
            close()
        }
        fillPath(
            canvas, rightGlassSweep,
            intArrayOf(
                Color.argb(12, 255, 255, 255),
                Color.argb(82, 159, 213, 255),
                Color.argb(26, 35, 133, 225)
            ),
            1120f, 420f, 1600f, 1000f
        )

        for (i in 0..11) {
            val offset = i * 25f
            val fine = Path().apply {
                moveTo(1050f + offset, -35f)
                cubicTo(1215f + offset * 0.45f, 85f, 1300f + offset * 0.6f, 225f, 1665f, 405f + offset * 0.75f)
            }
            strokePath(
                canvas, fine,
                intArrayOf(
                    Color.argb(72, 255, 255, 255),
                    Color.argb(55, 68, 163, 244),
                    Color.argb(25, 0, 105, 220)
                ),
                1040f, -30f, 1665f, 450f, 1.25f
            )
        }

        for (i in 0..8) {
            val offset = i * 22f
            val fine = Path().apply {
                moveTo(-95f, 425f + offset)
                cubicTo(85f, 495f + offset, 145f, 680f + offset * 0.65f, 410f, 795f + offset * 0.4f)
            }
            strokePath(
                canvas, fine,
                intArrayOf(
                    Color.argb(72, 255, 255, 255),
                    Color.argb(55, 70, 171, 248),
                    Color.argb(20, 0, 112, 230)
                ),
                -80f, 420f, 430f, 820f, 1.15f
            )
        }

        val bottomHighlight = Path().apply {
            moveTo(-60f, 905f)
            cubicTo(330f, 890f, 565f, 960f, 880f, 944f)
            cubicTo(1190f, 930f, 1410f, 840f, 1670f, 805f)
        }
        strokePath(
            canvas, bottomHighlight,
            intArrayOf(
                Color.argb(55, 255, 255, 255),
                Color.argb(150, 90, 200, 255),
                Color.argb(45, 0, 118, 225)
            ),
            0f, 870f, 1600f, 960f, 2.0f
        )

        canvas.restoreToCount(save)
    }

    private fun fillPath(
        canvas: Canvas,
        path: Path,
        colors: IntArray,
        x0: Float, y0: Float, x1: Float, y1: Float
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(x0, y0, x1, y1, colors, null, Shader.TileMode.CLAMP)
            alpha = drawableAlpha
            colorFilter = drawableColorFilter
        }
        canvas.drawPath(path, paint)
    }

    private fun strokePath(
        canvas: Canvas,
        path: Path,
        colors: IntArray,
        x0: Float, y0: Float, x1: Float, y1: Float,
        width: Float
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = width
            shader = LinearGradient(x0, y0, x1, y1, colors, null, Shader.TileMode.CLAMP)
            alpha = drawableAlpha
            colorFilter = drawableColorFilter
        }
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        drawableColorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
