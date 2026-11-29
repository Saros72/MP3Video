package app.mp3video

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

// Společný vzhled aplikace: barvy a malé stavební prvky (tlačítka, popisky, pozadí)

object Theme {
    val BG = Color.parseColor("#0D0B1E")
    val CARD = Color.parseColor("#1A1738")
    val STROKE = Color.parseColor("#3A3566")
    val TEXT = Color.WHITE
    val TEXT_DIM = Color.parseColor("#C9C6E8")
    val TEXT_MUTED = Color.parseColor("#9A97B8")
    val ERROR = Color.parseColor("#FF8A8A")
    val ACCENT = 0xFF9B30FF.toInt()
    val ACCENT2 = 0xFF3B6CFF.toInt()
    val SECONDARY = 0xFF2A2650.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

// Zaoblený obdélník s volitelným obrysem
fun Context.box(fill: Int, stroke: Int = Color.TRANSPARENT, radiusDp: Int = 12): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }

fun Context.pill(c1: Int, c2: Int, radiusDp: Int = 12): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
        cornerRadius = dp(radiusDp).toFloat()
    }

// Pruh s barevným přechodem zleva doprava
fun Context.gradientDrawable(colors: IntArray, radiusDp: Int = 6): GradientDrawable =
    GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        // jedna barva se zdvojí, GradientDrawable potřebuje aspoň dvě
        IntArray(maxOf(colors.size, 2)) { 0xFF000000.toInt() or colors[minOf(it, colors.lastIndex)] }
    ).apply { cornerRadius = dp(radiusDp).toFloat() }

fun Context.dotDrawable(rgb: Int): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(0xFF000000.toInt() or rgb)
    setStroke(dp(2), Color.argb(120, 255, 255, 255))
}

fun Context.appButton(
    label: String,
    primary: Boolean,
    textSizeSp: Float = 15f,
    onClick: () -> Unit,
): Button = Button(this).apply {
    text = label
    isAllCaps = false
    textSize = textSizeSp
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    setTextColor(Color.WHITE)
    background = if (primary) pill(Theme.ACCENT, Theme.ACCENT2) else pill(Theme.SECONDARY, Theme.SECONDARY)
    setOnClickListener { onClick() }
}

fun Context.appLabel(text: String): TextView = TextView(this).apply {
    this.text = text
    textSize = 13f
    setTextColor(Theme.TEXT_DIM)
    setPadding(0, dp(16), 0, dp(4))
}

fun Context.labeledColumn(title: String, view: View): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    addView(appLabel(title))
    addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

fun Context.rowParams(topDp: Int): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(topDp) }

// Tmavé systémové lišty (stavový řádek i navigační tlačítka); volat před super.onCreate
fun ComponentActivity.enableDarkEdgeToEdge() {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
    )
}

// Obsah se posune pod výřez kamery a systémové lišty
fun View.applySystemBarInsets(pad: Int = 0) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val i = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        v.setPadding(pad + i.left, pad + i.top, pad + i.right, pad + i.bottom)
        WindowInsetsCompat.CONSUMED
    }
}

// Ikona menu se třemi tečkami (menší a ostřejší než textový znak), s kruhovým efektem při klepnutí
class MenuDotsView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.TEXT }

    init {
        isClickable = true
        background = RippleDrawable(
            ColorStateList.valueOf(Color.argb(60, 255, 255, 255)),
            null,
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        )
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val radius = 2f * d
        val gap = 6f * d
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy - gap, radius, paint)
        canvas.drawCircle(cx, cy, radius, paint)
        canvas.drawCircle(cx, cy + gap, radius, paint)
    }
}

// Malé kulaté tlačítko se znakem (− / +)
fun Context.roundButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
    text = label
    textSize = 20f
    gravity = android.view.Gravity.CENTER
    setTextColor(Theme.TEXT)
    background = box(Theme.SECONDARY, Color.TRANSPARENT, 18)
    setOnClickListener { onClick() }
}
