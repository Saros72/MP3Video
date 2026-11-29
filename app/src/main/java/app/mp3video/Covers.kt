package app.mp3video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.io.File
import java.io.InputStream

// Načte obrázek zmenšený na rozumnou velikost
fun decodeScaled(open: () -> InputStream?): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return open()?.use { BitmapFactory.decodeStream(it, null, opts) }
}

// Tmavá karta s názvem písně, použije se když chybí cover
fun generatedCover(text: String): Bitmap {
    val w = 1280
    val h = 720
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.parseColor("#2B1055"), Color.parseColor("#0D0B1E"), Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 72f
        typeface = Typeface.DEFAULT_BOLD
    }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, w - 160)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setMaxLines(3)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    canvas.save()
    canvas.translate(80f, (h - layout.height) / 2f - 60f)
    layout.draw(canvas)
    canvas.restore()
    return bmp
}

// Barevný přechod zleva doprava jako PNG (jedna barva = plná plocha). Stejný přechod je vidět pod kolečky
// v aplikaci, takže výsledek ve videu odpovídá tomu, co je nastavené.
fun writeGradientPng(file: File, w: Int, h: Int, colors: IntArray) {
    val argb = IntArray(colors.size) { 0xFF000000.toInt() or colors[it] }
    val paint = Paint().apply {
        color = argb[0]
        if (argb.size > 1) {
            shader = LinearGradient(0f, 0f, w.toFloat(), 0f, argb, null, Shader.TileMode.CLAMP)
        }
    }
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(bmp).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
