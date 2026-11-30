package app.mp3video

import android.app.Activity
import android.graphics.Color
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

// "#RRGGBB" nebo "RRGGBB" na číslo, jinak null
private fun parseHex(raw: String): Int? {
    val t = raw.trim().removePrefix("#")
    if (t.length != 6) return null
    return t.toIntOrNull(16)
}

// Výběr barvy: čtverec sytosti a jasu, pruh odstínu a pole s hex kódem. Vše je navzájem propojené.
fun showColorPicker(activity: Activity, initial: Int, onPick: (Int) -> Unit) {
    val ctx = activity
    val hsv = FloatArray(3)
    Color.colorToHSV(0xFF000000.toInt() or (initial and 0xFFFFFF), hsv)

    val satVal = SatValView(ctx)
    val hueBar = HueBarView(ctx)
    val preview = View(ctx)
    val hex = EditText(ctx).apply {
        hint = "#RRGGBB"
        textSize = 15f
        setSingleLine()
        setTextColor(Theme.TEXT)
        setHintTextColor(Theme.TEXT_MUTED)
        background = ctx.box(Theme.BG, Theme.STROKE, 10)
        setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        filters = arrayOf(InputFilter.LengthFilter(7))
    }
    val error = TextView(ctx).apply {
        textSize = 12f
        setTextColor(Theme.ERROR)
        visibility = View.GONE
    }
    var updatingHex = false

    // Po změně z čtverce nebo pruhu se přepíše náhled a hex kód
    fun applyHsv(updateHexText: Boolean) {
        val rgb = Color.HSVToColor(hsv) and 0xFFFFFF
        preview.background = ctx.dotDrawable(rgb)
        if (updateHexText) {
            updatingHex = true
            hex.setText(String.format("#%06X", rgb))
            updatingHex = false
        }
        error.visibility = View.GONE
    }

    satVal.onChange = { s, v ->
        hsv[1] = s
        hsv[2] = v
        applyHsv(true)
    }
    hueBar.onChange = { h ->
        hsv[0] = h
        satVal.updateHue(h)
        applyHsv(true)
    }
    // Ruční zadání hex kódu přepne čtverec i pruh, jakmile je kód úplný
    hex.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

        override fun afterTextChanged(s: Editable?) {
            if (updatingHex) return
            val rgb = parseHex(s?.toString() ?: "") ?: return
            Color.colorToHSV(0xFF000000.toInt() or rgb, hsv)
            satVal.updateHue(hsv[0])
            satVal.updateSatValue(hsv[1], hsv[2])
            hueBar.updateHue(hsv[0])
            applyHsv(false)
        }
    })

    satVal.updateHue(hsv[0])
    satVal.updateSatValue(hsv[1], hsv[2])
    hueBar.updateHue(hsv[0])
    applyHsv(true)

    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    box.addView(satVal, LinearLayout.LayoutParams(MATCH_PARENT, ctx.dp(200)))
    box.addView(hueBar, LinearLayout.LayoutParams(MATCH_PARENT, ctx.dp(28)).apply { topMargin = ctx.dp(14) })
    val hexRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    hexRow.addView(preview, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply { rightMargin = ctx.dp(12) })
    hexRow.addView(hex, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    box.addView(hexRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ctx.dp(14) })
    box.addView(error)

    AppDialog(activity)
        .title(ctx.getString(R.string.pick_color))
        .content(box)
        .negative(ctx.getString(R.string.cancel))
        .positive(ctx.getString(R.string.use_color)) {
            val parsed = parseHex(hex.text.toString())
            if (parsed == null) {
                error.text = ctx.getString(R.string.invalid_color, hex.text.toString())
                error.visibility = View.VISIBLE
                false
            } else {
                onPick(parsed and 0xFFFFFF)
                true
            }
        }
        .show()
}
