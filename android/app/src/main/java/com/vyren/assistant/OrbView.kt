package com.vyren.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.sin

/** The floating purple orb. mode: 0 idle, 1 listening, 2 speaking. Always purple. */
class OrbView(context: Context) : View(context) {
    @Volatile var mode = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var core: RadialGradient? = null
    private var flashLevel = 0f
    private var rot = 0f

    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 7000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            rot = it.animatedValue as Float
            if (flashLevel > 0f) flashLevel = (flashLevel - 0.012f).coerceAtLeast(0f)
            invalidate()
        }
    }

    fun flash() { flashLevel = 1f }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); spinner.start() }
    override fun onDetachedFromWindow() { spinner.cancel(); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val r = min(w, h) / 2f
        core = RadialGradient(
            w / 2f, h / 2f, r * 0.5f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFB56AFF.toInt(), 0x00A855F7),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f
        val t = SystemClock.uptimeMillis() / 1000f
        val speed = when (mode) { 1 -> 7f; 2 -> 11f; else -> 2.4f }
        val depth = if (mode == 0) 0.07f else 0.16f
        val beat = 1f + depth * sin(t * speed) + flashLevel * 0.25f

        paint.style = Paint.Style.FILL
        paint.pathEffect = null
        paint.shader = core
        canvas.save()
        canvas.scale(beat, beat, cx, cy)
        canvas.drawCircle(cx, cy, r * 0.5f, paint)
        canvas.restore()
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.03f
        paint.color = 0x99B56AFF.toInt()
        paint.pathEffect = DashPathEffect(floatArrayOf(r * 0.05f, r * 0.09f), 0f)
        canvas.drawCircle(cx, cy, r * 0.92f, paint)
        paint.pathEffect = null

        paint.color = 0xCCA855F7.toInt()
        rect.set(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f)
        canvas.drawArc(rect, rot, 100f, false, paint)
        canvas.drawArc(rect, rot + 180f, 100f, false, paint)

        paint.color = 0x88D8B4FE.toInt()
        rect.set(cx - r * 0.55f, cy - r * 0.55f, cx + r * 0.55f, cy + r * 0.55f)
        canvas.drawArc(rect, -rot * 1.6f, 70f, false, paint)
    }
}
