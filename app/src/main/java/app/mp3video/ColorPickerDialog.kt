package app.mp3video

import android.app.Activity
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

// Paleta nabízených barev (RGB)
val PALETTE = intArrayOf(
    0xFF3DDB, 0xFF1E56, 0xFF4D4D, 0xFF7A00, 0xFFB000, 0xFFE600,
    0xB6FF00, 0x39FF14, 0x00FF9C, 0x00E5FF, 0x00B8FF, 0x3B6CFF,
    0x5A3BFF, 0x9B30FF, 0xC13BFF, 0xFF69B4, 0xFF9AA2, 0x7DF9FF,
    0xFFFFFF, 0xD9D9D9, 0xA0A0A0, 0xFFD700, 0xFF6F00, 0x2EE6A6,
)

// Výběr barvy: paleta a možnost zadat vlastní hex kód
fun showColorPicker(activity: Activity, onPick: (Int) -> Unit) {
    val ctx = activity
    var dialog: AppDialog? = null

    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    PALETTE.toList().chunked(6).forEach { rowColors ->
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        rowColors.forEach { rgb ->
            val swatch = View(ctx)
            swatch.background = ctx.dotDrawable(rgb)
            swatch.setOnClickListener {
                onPick(rgb)
                dialog?.dismiss()
            }
            row.addView(swatch, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply {
                setMargins(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
            })
        }
        box.addView(row)
    }

    val hex = EditText(ctx).apply {
        hint = ctx.getString(R.string.custom_color_hint)
        textSize = 15f
        setSingleLine()
        setTextColor(Theme.TEXT)
        setHintTextColor(Theme.TEXT_MUTED)
        background = ctx.box(Theme.BG, Theme.STROKE, 10)
        setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    val error = TextView(ctx).apply {
        textSize = 12f
        setTextColor(Theme.ERROR)
        visibility = View.GONE
    }
    box.addView(hex, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ctx.dp(12) })
    box.addView(error)

    dialog = AppDialog(activity)
        .title(ctx.getString(R.string.pick_color))
        .content(box)
        .negative(ctx.getString(R.string.cancel))
        .positive(ctx.getString(R.string.use_hex)) {
            val raw = hex.text.toString().trim().let { if (it.startsWith("#")) it else "#$it" }
            try {
                onPick(Color.parseColor(raw) and 0xFFFFFF)
                true
            } catch (e: IllegalArgumentException) {
                error.text = ctx.getString(R.string.invalid_color, raw)
                error.visibility = View.VISIBLE
                false
            }
        }
    dialog?.show()
}
