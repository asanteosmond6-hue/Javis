package com.vyren.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * VYREN's holographic robot companion: a projector base and light beam, the robot with a glowing
 * energy-core eye, soft scan lines and rising light particles. Calm by design: no shaking or bouncing.
 * mode: 0 idle, 1 listening, 2 speaking, 3 playful.
 */
class OrbView(context: Context) : View(context) {
    @Volatile var mode = 0
    private val bot: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.vyren_bot)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val scan = Paint().apply {
        style = Paint.Style.STROKE
        color = Color.argb(38, 215, 190, 255)
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }
    private val dest = RectF()
    private val baseOval = RectF()
    private val innerOval = RectF()
    private val beam = Path()
    private var beamShader: LinearGradient? = null
    private var glowShader: RadialGradient? = null
    private var eyeShader: RadialGradient? = null
    private var eyeRadius = 10f
    private var flashLevel = 0f
    private var rot = 0f

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 12000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            rot = it.animatedValue as Float
            if (flashLevel > 0f) flashLevel = (flashLevel - 0.015f).coerceAtLeast(0f)
            invalidate()
        }
    }

    fun flash() { flashLevel = 1f }
    fun laugh() { mode = 3; flash() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = min(w, h).toFloat()
        val cx = w / 2f
        val botSize = size * 0.70f
        val botCy = h * 0.42f
        val botBottom = botCy + botSize * 0.40f
        val baseY = h * 0.90f
        baseOval.set(cx - size * 0.31f, baseY - size * 0.055f, cx + size * 0.31f, baseY + size * 0.055f)
        innerOval.set(cx - size * 0.21f, baseY - size * 0.036f, cx + size * 0.21f, baseY + size * 0.036f)
        beam.reset()
        beam.moveTo(cx - botSize * 0.24f, botBottom)
        beam.lineTo(cx + botSize * 0.24f, botBottom)
        beam.lineTo(cx + size * 0.27f, baseY)
        beam.lineTo(cx - size * 0.27f, baseY)
        beam.close()
        beamShader = LinearGradient(
            0f, botBottom, 0f, baseY,
            intArrayOf(Color.argb(120, 150, 100, 255), Color.argb(30, 140, 90, 255)),
            null, Shader.TileMode.CLAMP
        )
        glowShader = RadialGradient(
            cx, botCy, size * 0.52f,
            intArrayOf(Color.argb(130, 140, 90, 255), Color.argb(0, 140, 90, 255)),
            null, Shader.TileMode.CLAMP
        )
        eyeRadius = botSize * 0.10f
        eyeShader = RadialGradient(
            0f, 0f, eyeRadius,
            intArrayOf(Color.argb(255, 245, 225, 255), Color.argb(150, 170, 90, 255), Color.argb(0, 150, 70, 255)),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = SystemClock.uptimeMillis() / 1000f
        val size = min(w, h)
        val energy = when (mode) { 1 -> 1.0f; 2 -> 1.3f; 3 -> 1.3f; else -> 0.7f }
        val breathe = 0.5f + 0.5f * sin(t * (if (mode == 2 || mode == 3) 5.0f else 1.4f))
        val glowAlpha = ((110f + 80f * breathe) * energy + 60f * flashLevel).toInt().coerceIn(0, 255)
        val cx = w / 2f
        val bob = sin(t * 1.1f) * size * 0.012f
        val botSize = size * 0.70f
        val botCy = h * 0.42f + bob
        val baseY = h * 0.90f
        val botBottom = botCy + botSize * 0.40f

        // Soft energy aura behind the robot.
        fill.shader = glowShader
        fill.alpha = glowAlpha
        canvas.drawCircle(cx, h * 0.42f, size * 0.52f, fill)

        // Projector beam from the robot down to the hologram base.
        fill.shader = beamShader
        fill.alpha = (150f + 70f * breathe * energy).toInt().coerceIn(0, 255)
        canvas.drawPath(beam, fill)
        fill.shader = null

        // Hologram base: two rings with slow sweeping arcs.
        stroke.strokeWidth = max(1.5f, size * 0.008f)
        stroke.color = Color.argb(200, 170, 120, 255)
        canvas.drawOval(baseOval, stroke)
        stroke.color = Color.argb(150, 170, 100, 255)
        canvas.drawOval(innerOval, stroke)
        stroke.color = Color.argb(235, 235, 220, 255)
        canvas.drawArc(baseOval, rot * (if (mode == 1) 4f else 2f), 55f, false, stroke)
        canvas.drawArc(innerOval, -rot * 3f, 40f, false, stroke)

        // Light particles rising through the beam.
        fill.color = Color.argb(255, 200, 190, 255)
        for (i in 0 until 7) {
            val phase = (t * 0.22f + i / 7f) % 1f
            val px = cx + sin(i * 2.3f + t * 0.6f) * size * 0.11f * (1f - phase * 0.5f)
            val py = baseY - phase * (baseY - botBottom)
            fill.alpha = ((1f - phase) * 190f).toInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, max(1.2f, size * 0.007f), fill)
        }
        fill.alpha = 255

        // The robot, with scan lines restricted to its own pixels.
        dest.set(cx - botSize / 2f, botCy - botSize / 2f, cx + botSize / 2f, botCy + botSize / 2f)
        val layer = canvas.saveLayer(0f, 0f, w, h, null)
        val flicker = if ((t * 9f).toInt() % 61 == 0) 215 else 255
        paint.alpha = flicker
        canvas.drawBitmap(bot, null, dest, paint)
        scan.strokeWidth = max(1f, size * 0.005f)
        val gap = max(4f, size * 0.035f)
        var y = dest.top + (t * size * 0.10f) % gap
        while (y < dest.bottom) {
            canvas.drawLine(dest.left, y, dest.right, y, scan)
            y += gap
        }
        canvas.restoreToCount(layer)
        paint.alpha = 255

        // Purple glow in Vee's two eyes and chest core.
        for ((fx, fy) in listOf(Pair(0.396f, 0.518f), Pair(0.604f, 0.518f), Pair(0.5f, 0.79f))) {
            canvas.save()
            canvas.translate(dest.left + botSize * fx, dest.top + botSize * fy)
            fill.shader = eyeShader
            fill.alpha = ((90f + 100f * breathe) * energy + 70f * flashLevel).toInt().coerceIn(0, 255)
            canvas.drawCircle(0f, 0f, eyeRadius * (1f + 0.12f * breathe * energy), fill)
            fill.shader = null
            canvas.restore()
        }

        // Listening: a calm ripple expanding from the robot.
        if (mode == 1) {
            val p = (t * 0.9f) % 1f
            stroke.strokeWidth = max(1.5f, size * 0.006f)
            stroke.color = Color.argb(((1f - p) * 170f).toInt().coerceIn(0, 255), 190, 150, 255)
            canvas.drawCircle(cx, botCy, botSize * (0.42f + 0.28f * p), stroke)
        }
    }
}
