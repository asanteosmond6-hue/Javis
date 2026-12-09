package com.vyren.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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
        val speed = when (mode) { 1 -> 9f; 2 -> 13f; 3 -> 16f; else -> 2.4f }
        val bob = sin(t * speed) * when (mode) { 0 -> h * .035f; 3 -> h * .11f; else -> h * .065f }
        val pulse = if (mode == 0) .025f else if (mode == 3) .19f else .12f
        val scale = 1f + sin(t * speed) * pulse + flashLevel * .06f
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

        dest.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        canvas.save()
        canvas.rotate(sin(t * if (mode == 3) 5.5f else 1.6f) * if (mode == 0) 1.5f else if (mode == 3) 7f else 2.5f, cx, cy)
        paint.alpha = 255
        canvas.drawBitmap(bot, null, dest, paint)
        canvas.restore()
    }
}
