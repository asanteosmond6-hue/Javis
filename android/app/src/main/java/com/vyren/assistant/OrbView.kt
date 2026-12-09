package com.vyren.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.sin

/** VYREN's hovering robotic companion. mode: 0 idle, 1 listening, 2 speaking, 3 playful laugh. */
class OrbView(context: Context) : View(context) {
    @Volatile var mode = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bot: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.vyren_bot)
    private val dest = RectF()
    private var flashLevel = 0f
    private var rot = 0f

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 7000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            rot = it.animatedValue as Float
            if (flashLevel > 0f) flashLevel = (flashLevel - 0.018f).coerceAtLeast(0f)
            invalidate()
        }
    }

    fun flash() { flashLevel = 1f }

    fun laugh() { mode = 3; flash() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = SystemClock.uptimeMillis() / 1000f
        val speed = when (mode) { 1 -> 8.5f; 2 -> 15f; 3 -> 17f; else -> 2.8f }
        val bob = sin(t * speed) * when (mode) { 0 -> h * .045f; 1 -> h * .075f; 2 -> h * .10f; else -> h * .12f }
        val pulse = when (mode) { 1 -> .075f; 2 -> .14f; 3 -> .20f; else -> .035f }
        val scale = 1f + sin(t * speed) * pulse + flashLevel * .07f
        val size = min(w, h) * .92f * scale
        val cx = w / 2f
        val cy = h / 2f + bob

        // Signature violet-purple hover glow beneath the companion.
        glowPaint.color = when (mode) {
            1 -> 0x887A35FF.toInt()
            2 -> 0xAA9B55FF.toInt()
            3 -> 0xCCB04CFF.toInt()
            else -> 0x665B20CC.toInt()
        }
        glowPaint.setShadowLayer(min(w, h) * .12f, 0f, min(w, h) * .08f, glowPaint.color)
        canvas.drawOval(
            cx - size * .28f, cy + size * .34f,
            cx + size * .28f, cy + size * .43f, glowPaint
        )
        glowPaint.clearShadowLayer()

        // Animated violet reactor rings make state changes visible even when the bot art is static.
        val ringAlpha = when (mode) { 1 -> 220; 2 -> 245; 3 -> 255; else -> 125 }
        ringPaint.color = Color.argb(ringAlpha, 190, 132, 252)
        ringPaint.strokeWidth = min(w, h) * if (mode == 2) .012f else .008f
        val ringRect = RectF(cx - size * .43f, cy - size * .43f, cx + size * .43f, cy + size * .43f)
        canvas.save()
        canvas.rotate(rot * if (mode == 2) 2.2f else 1f, cx, cy)
        canvas.drawArc(ringRect, 18f, if (mode == 2) 292f else 238f, false, ringPaint)
        canvas.restore()
        val orbitAngle = Math.toRadians((rot * if (mode == 2) 2.8f else 1.25f).toDouble())
        val orbitRadius = size * .47f
        val ox = cx + kotlin.math.cos(orbitAngle).toFloat() * orbitRadius
        val oy = cy + kotlin.math.sin(orbitAngle).toFloat() * orbitRadius
        orbitPaint.color = if (mode == 2) Color.rgb(245, 220, 255) else Color.rgb(168, 85, 247)
        canvas.drawCircle(ox, oy, size * if (mode == 2) .027f else .019f, orbitPaint)

        dest.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        canvas.save()
        val tilt = sin(t * if (mode == 3) 6.5f else if (mode == 2) 4.5f else 1.8f) * when (mode) { 0 -> 2.5f; 1 -> 4f; 2 -> 6f; else -> 9f }
        canvas.rotate(tilt, cx, cy)
        paint.alpha = 255
        canvas.drawBitmap(bot, null, dest, paint)
        canvas.restore()
    }
}
