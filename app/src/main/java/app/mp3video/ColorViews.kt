package app.mp3video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View

// Čtverec pro výběr sytosti (zleva doprava) a jasu (shora dolů) pro zvolený odstín
class SatValView(context: Context) : View(context) {

    var onChange: ((Float, Float) -> Unit)? = null

    private var hue = 0f
    private var sat = 1f
    private var value = 1f
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val ringLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
        color = Color.WHITE
    }
    private val ringDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * d
        color = Color.argb(90, 0, 0, 0)
    }

    fun updateHue(h: Float) {
        hue = h
        rebuildShader()
        invalidate()
    }

    fun updateSatValue(s: Float, v: Float) {
        sat = s
        value = v
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        rebuildShader()
    }

    private fun rebuildShader() {
        if (width == 0 || height == 0) return
        val hueColor = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        val satShader = LinearGradient(0f, 0f, width.toFloat(), 0f, Color.WHITE, hueColor, Shader.TileMode.CLAMP)
        val darkShader = LinearGradient(0f, 0f, 0f, height.toFloat(), Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP)
        paint.shader = ComposeShader(darkShader, satShader, PorterDuff.Mode.MULTIPLY)
    }

    override fun onDraw(canvas: Canvas) {
        val r = 10f * d
        canvas.drawRoundRect(rect, r, r, paint)
        val x = sat * width
        val y = (1f - value) * height
        canvas.drawCircle(x, y, 9f * d, ringDark)
        canvas.drawCircle(x, y, 9f * d, ringLight)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width == 0 || height == 0) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                // Posuvný seznam kolem nesmí tažení prstem převzít
                parent?.requestDisallowInterceptTouchEvent(true)
                sat = (e.x / width).coerceIn(0f, 1f)
                value = 1f - (e.y / height).coerceIn(0f, 1f)
                invalidate()
                onChange?.invoke(sat, value)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}

// Pruh s odstíny (duha) a jezdcem
class HueBarView(context: Context) : View(context) {

    var onChange: ((Float) -> Unit)? = null

    private var hue = 0f
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
        color = Color.WHITE
    }

    fun updateHue(h: Float) {
        hue = h
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        val stops = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, stops, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        canvas.drawRoundRect(rect, r, r, paint)
        val cx = (hue / 360f * width).coerceIn(r, width - r)
        thumbFill.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        canvas.drawCircle(cx, r, r - 1.5f * d, thumbFill)
        canvas.drawCircle(cx, r, r - 1.5f * d, thumbRing)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width == 0) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                hue = (e.x / width).coerceIn(0f, 1f) * 359.9f
                invalidate()
                onChange?.invoke(hue)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
