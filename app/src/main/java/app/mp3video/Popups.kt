package app.mp3video

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

// Vlastní vyskakovací seznam ve stylu aplikace (používá menu se třemi tečkami i výběrová pole)
fun showPopupList(
    anchor: View,
    items: List<String>,
    selected: Int,
    matchAnchorWidth: Boolean,
    alignEnd: Boolean,
    onSelect: (Int) -> Unit,
) {
    val ctx = anchor.context
    val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = ctx.box(Theme.CARD, Theme.STROKE, 12)
        setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
    }
    val width = if (matchAnchorWidth) anchor.width else WRAP_CONTENT
    val popup = PopupWindow(card, width, WRAP_CONTENT, true)
    popup.elevation = ctx.dp(8).toFloat()
    popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    popup.isOutsideTouchable = true

    items.forEachIndexed { index, itemLabel ->
        val row = TextView(ctx).apply {
            text = itemLabel
            textSize = 16f
            minWidth = ctx.dp(if (matchAnchorWidth) 0 else 180)
            setTextColor(Theme.TEXT)
            setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12))
            if (index == selected) background = ctx.box(Theme.SECONDARY, Color.TRANSPARENT, 8)
            setOnClickListener {
                popup.dismiss()
                onSelect(index)
            }
        }
        card.addView(row)
    }

    if (alignEnd) popup.showAsDropDown(anchor, 0, 0, Gravity.END)
    else popup.showAsDropDown(anchor, 0, ctx.dp(4))
}

// Výběrové pole (místo systémového Spinneru): zobrazí vybranou hodnotu a po klepnutí seznam
class DropdownField(context: Context) : LinearLayout(context) {

    private val valueView = TextView(context)
    private var items: List<String> = emptyList()
    private var selected = 0
    private var listener: (Int) -> Unit = {}

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = context.box(Theme.CARD, Theme.STROKE, 10)
        setPadding(context.dp(14), context.dp(12), context.dp(12), context.dp(12))

        valueView.apply {
            textSize = 16f
            setTextColor(Theme.TEXT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        addView(valueView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(context).apply {
            text = "▾"
            textSize = 16f
            setTextColor(Theme.TEXT_MUTED)
        })

        setOnClickListener {
            showPopupList(this, items, selected, matchAnchorWidth = true, alignEnd = false) { index ->
                select(index)
                listener(index)
            }
        }
    }

    fun setItems(newItems: List<String>, selectedIndex: Int, onSelected: (Int) -> Unit) {
        items = newItems
        listener = onSelected
        select(selectedIndex)
    }

    private fun select(index: Int) {
        selected = index
        valueView.text = items.getOrNull(index) ?: ""
    }
}
