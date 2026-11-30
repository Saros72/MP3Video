package app.mp3video

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// Dialog ve stylu aplikace (tmavá zaoblená karta) místo systémového AlertDialogu
class AppDialog(private val activity: Activity) {

    private var title: CharSequence? = null
    private var message: CharSequence? = null
    private var content: View? = null
    private var positiveText: String? = null
    private var positiveAction: () -> Boolean = { true }
    private var negativeText: String? = null
    private var dialog: Dialog? = null

    fun title(t: CharSequence) = apply { title = t }

    fun message(m: CharSequence) = apply { message = m }

    fun content(v: View) = apply { content = v }

    // Akce vrací true = dialog se zavře, false = zůstane otevřený (např. při chybě ve formuláři)
    fun positive(text: String, action: () -> Boolean = { true }) = apply {
        positiveText = text
        positiveAction = action
    }

    fun negative(text: String) = apply { negativeText = text }

    fun dismiss() {
        dialog?.dismiss()
    }

    fun show() {
        val ctx = activity
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ctx.box(Theme.CARD, Theme.STROKE, 16)
            setPadding(ctx.dp(20), ctx.dp(20), ctx.dp(20), ctx.dp(14))
        }

        title?.let { t ->
            card.addView(TextView(ctx).apply {
                text = t
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Theme.TEXT)
            })
        }

        message?.let { m ->
            val body = TextView(ctx).apply {
                text = m
                textSize = 14f
                setTextColor(Theme.TEXT_DIM)
                setLineSpacing(0f, 1.15f)
            }
            val maxHeight = (ctx.resources.displayMetrics.heightPixels * 0.55).toInt()
            val scroll = MaxHeightScrollView(ctx, maxHeight).apply { addView(body) }
            card.addView(scroll, ctx.rowParams(12))
        }

        content?.let { v ->
            val maxHeight = (ctx.resources.displayMetrics.heightPixels * 0.6).toInt()
            card.addView(MaxHeightScrollView(ctx, maxHeight).apply { addView(v) }, ctx.rowParams(12))
        }

        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        negativeText?.let { t ->
            buttons.addView(
                ctx.appButton(t, false) { d.dismiss() },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = ctx.dp(8) }
            )
        }
        positiveText?.let { t ->
            buttons.addView(
                ctx.appButton(t, true) { if (positiveAction()) d.dismiss() },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            )
        }
        card.addView(buttons, ctx.rowParams(16))

        d.setContentView(card)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((ctx.resources.displayMetrics.widthPixels * 0.9).toInt(), WRAP_CONTENT)
        }
        dialog = d
        d.show()
    }
}

// Posuvný text, který nepřeroste zadanou výšku (dlouhé texty se v dialogu rolují)
private class MaxHeightScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        )
    }
}
