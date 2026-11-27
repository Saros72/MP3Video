package app.mp3video

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.concurrent.thread

// ---- Pevné nastavení videa (stejné jako ve skriptu) ----
private const val W = 1280
private const val H = 720
private const val VIS_H = 200   // výška vizualizace
private const val MARGIN = 30   // odstup vizualizace od spodního okraje
private const val GLOW = 6      // síla záře kolem vlny

private val SWATCHES = intArrayOf(0x00E5FF, 0xFF3DDB, 0x9B30FF, 0x3B6CFF, 0xFFB000, 0xFFFFFF)
private val DARK = Color.parseColor("#0D0B1E")

internal enum class Vis { WAVE, SPECTRUM, NONE }

private const val BG_FILTER =
    "scale=$W:$H:force_original_aspect_ratio=decrease," +
    "pad=$W:$H:(ow-iw)/2:(oh-ih)/2:black,format=yuv420p"

private fun visSource(vis: Vis, fps: Int) = when (vis) {
    Vis.WAVE -> "showwaves=s=${W}x$VIS_H:mode=cline:scale=sqrt:colors=white:rate=$fps"
    Vis.SPECTRUM -> "showfreqs=s=${W}x$VIS_H:mode=bar:fscale=log:ascale=sqrt:colors=white|white:rate=$fps"
    Vis.NONE -> ""
}

// Vlna je maska, kterou obarví jednobarevný zdroj; pak záře a položení na cover
private fun graph(vis: Vis, rgb: Int, fps: Int, finalFormat: Boolean): String {
    val hex = "0x%06X".format(rgb and 0xFFFFFF)
    val end = if (finalFormat) ",format=yuv420p" else ""
    return "[0:v]$BG_FILTER[bg];" +
        "[1:a]${visSource(vis, fps)},format=gray[mask];" +
        "color=c=$hex:s=${W}x$VIS_H:r=$fps,format=rgba[col];" +
        "[col][mask]alphamerge,split[w1][w2];" +
        "[w1]gblur=sigma=$GLOW[glow];" +
        "[glow][w2]overlay[vis];" +
        "[bg][vis]overlay=0:H-h-$MARGIN$end[v]"
}

private fun audioArgs(a: File) =
    if (a.extension.equals("mp3", ignoreCase = true)) "-c:a copy" else "-c:a aac -b:a 192k"

private fun renderCommand(a: File, c: File, out: File, vis: Vis, rgb: Int): String =
    if (vis == Vis.NONE) {
        "-y -loop 1 -framerate 10 -i ${c.path} -i ${a.path} -vf \"$BG_FILTER\" " +
            "-map 0:v:0 -map 1:a:0 -c:v h264_mediacodec -b:v 1M -g 20 -r 10 " +
            "${audioArgs(a)} -shortest -movflags +faststart ${out.path}"
    } else {
        "-y -loop 1 -framerate 25 -i ${c.path} -i ${a.path} " +
            "-filter_complex \"${graph(vis, rgb, 25, true)}\" -map \"[v]\" -map 1:a:0 " +
            "-c:v h264_mediacodec -b:v 4M -g 50 -r 25 " +
            "${audioArgs(a)} -shortest -movflags +faststart ${out.path}"
    }

// Náhled = jeden skutečný snímek z videa (vlna z místa ve skladbě)
private fun previewCommand(a: File, c: File, out: File, vis: Vis, rgb: Int, ss: Double): String {
    val start = String.format(Locale.US, "%.2f", ss)
    return "-y -loop 1 -framerate 25 -i ${c.path} -ss $start -t 2 -i ${a.path} " +
        "-filter_complex \"${graph(vis, rgb, 25, false)}\" -map \"[v]\" -frames:v 1 -update 1 ${out.path}"
}

class MainActivity : ComponentActivity() {

    private var audioFile: File? = null
    private var audioBase = ""
    private var audioTitle: String? = null
    private var durationSec = 0.0
    private var embedded: Bitmap? = null
    private var userCover: Bitmap? = null

    private var vis = Vis.WAVE
    private var color = SWATCHES[0]

    private var rendering = false
    private var previewRunning = false
    private var previewDirty = false
    private var renderId = -1L
    private var lastUri: Uri? = null
    private val lastLog = StringBuilder()

    private lateinit var previewView: ImageView
    private lateinit var audioBtn: Button
    private lateinit var coverBtn: Button
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var startBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var playBtn: Button
    private val controls = mutableListOf<View>()
    private val swatches = mutableListOf<Pair<Int, View>>()

    private val pickAudio =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importAudio(uri)
        }

    private val pickCover =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importCover(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(cacheDir, "crash.txt").writeText(e.stackTraceToString()) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }

        val pad = dp(16)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(DARK)
            addView(content)
        }
        // Obsah se posune pod výřez kamery a stavový řádek
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val i = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // Titulek (dlouhý stisk otevře testovací obrazovku s příkazy)
        content.addView(TextView(this).apply {
            text = "MP3 → MP4"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setOnLongClickListener {
                startActivity(Intent(this@MainActivity, TestActivity::class.java))
                true
            }
        })

        previewView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                val h = (r - l) * 9 / 16
                if (h > 0 && v.layoutParams.height != h) {
                    v.layoutParams.height = h
                    v.requestLayout()
                }
            }
        }
        content.addView(previewView, LinearLayout.LayoutParams(MATCH_PARENT, dp(200)).apply {
            topMargin = dp(12)
        })

        audioBtn = button("Vybrat hudbu", false) { pickAudio.launch(arrayOf("audio/*")) }
        coverBtn = button("Vybrat cover (volitelné)", false) { pickCover.launch(arrayOf("image/*")) }
        coverBtn.setOnLongClickListener {
            // Dlouhý stisk zruší vybraný cover a vrátí automatický
            userCover = null
            coverBtn.text = "Vybrat cover (volitelné)"
            refreshPreview()
            true
        }
        content.addView(audioBtn, rowParams(top = 12))
        content.addView(coverBtn, rowParams(top = 8))
        controls += audioBtn
        controls += coverBtn

        // Typ vizualizace
        content.addView(label("Vizualizace"))
        val group = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val ids = mapOf(
            Vis.WAVE to View.generateViewId(),
            Vis.SPECTRUM to View.generateViewId(),
            Vis.NONE to View.generateViewId(),
        )
        listOf(Vis.WAVE to "Vlna", Vis.SPECTRUM to "Spektrum", Vis.NONE to "Žádná").forEach { (v, text) ->
            val rb = RadioButton(this).apply {
                id = ids.getValue(v)
                this.text = text
                setTextColor(Color.WHITE)
            }
            group.addView(rb, RadioGroup.LayoutParams(0, WRAP_CONTENT, 1f))
            controls += rb
        }
        group.check(ids.getValue(Vis.WAVE))
        group.setOnCheckedChangeListener { _, checked ->
            vis = ids.entries.first { it.value == checked }.key
            refreshPreview()
        }
        content.addView(group)

        // Jedna barva
        content.addView(label("Barva"))
        val swatchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        SWATCHES.forEach { rgb ->
            val sw = View(this)
            sw.background = swatchDrawable(rgb, rgb == color)
            sw.setOnClickListener {
                color = rgb
                swatches.forEach { (c, view) -> view.background = swatchDrawable(c, c == rgb) }
                refreshPreview()
            }
            swatches += rgb to sw
            controls += sw
            swatchRow.addView(sw, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
        }
        content.addView(swatchRow, rowParams(top = 4))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            visibility = View.GONE
        }
        content.addView(progress, rowParams(top = 20))

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#C9C6E8"))
            setTextIsSelectable(true)
        }
        content.addView(status, rowParams(top = 8))

        startBtn = button("Spustit", true) { start() }
        cancelBtn = button("Zrušit", false) {
            if (renderId >= 0) FFmpegKit.cancel(renderId)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(startBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        buttons.addView(cancelBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(buttons, rowParams(top = 12))

        playBtn = button("Přehrát výsledek", false) {
            val uri = lastUri
            if (uri != null) {
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "video/mp4")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                } catch (t: Throwable) {
                    showError("Nenašel jsem přehrávač: ${t.message}")
                }
            }
        }
        playBtn.visibility = View.GONE
        content.addView(playBtn, rowParams(top = 8))

        setContentView(scroll)
        setRunningUi(false)
        refreshPreview()

        val crash = File(cacheDir, "crash.txt")
        if (crash.exists()) {
            showError("Poslední pád aplikace:\n${crash.readText().take(1500)}")
            crash.delete()
        }
    }

    // ---------- UI pomůcky ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rowParams(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = dp(top)
    }

    private fun pill(c1: Int, c2: Int) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
            cornerRadius = dp(12).toFloat()
        }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.WHITE)
        background = if (primary) pill(0xFF9B30FF.toInt(), 0xFF3B6CFF.toInt())
        else pill(0xFF2A2650.toInt(), 0xFF2A2650.toInt())
        setOnClickListener { onClick() }
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(Color.parseColor("#C9C6E8"))
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun swatchDrawable(rgb: Int, selected: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFF000000.toInt() or rgb)
        setStroke(dp(3), if (selected) Color.WHITE else Color.TRANSPARENT)
    }

    private fun showStatus(s: String) {
        status.setTextColor(Color.parseColor("#C9C6E8"))
        status.text = s
    }

    private fun showError(s: String) {
        status.setTextColor(Color.parseColor("#FF8A8A"))
        status.text = s
    }

    private fun setRunningUi(running: Boolean) {
        startBtn.isEnabled = !running
        cancelBtn.isEnabled = running
        listOf(startBtn, cancelBtn).forEach { it.alpha = if (it.isEnabled) 1f else 0.4f }
        controls.forEach {
            it.isEnabled = !running
            it.alpha = if (running) 0.4f else 1f
        }
        progress.visibility = if (running) View.VISIBLE else View.GONE
        if (running) playBtn.visibility = View.GONE
    }

    // ---------- Soubory a cover ----------

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "soubor"

    // Načte obrázek zmenšený na rozumnou velikost
    private fun decodeScaled(open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return open()?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun generatedCover(text: String): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, H.toFloat(),
                Color.parseColor("#2B1055"), Color.parseColor("#0D0B1E"), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), paint)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 72f
            typeface = Typeface.DEFAULT_BOLD
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, W - 160)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        canvas.save()
        canvas.translate(80f, (H - layout.height) / 2f - 60f)
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    // Vlastní cover > obrázek z mp3 > vygenerovaná karta s názvem
    private fun coverBitmap(): Bitmap =
        userCover ?: embedded ?: generatedCover(audioTitle ?: audioBase.ifEmpty { "MP3 → MP4" })

    private fun coverFile(): File {
        val f = File(cacheDir, "cover.jpg")
        f.outputStream().use { coverBitmap().compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return f
    }

    private fun importAudio(uri: Uri) {
        audioBtn.text = "Načítám…"
        thread {
            try {
                val name = displayName(uri)
                val ext = name.substringAfterLast('.', "mp3").lowercase()
                val dest = File(cacheDir, "audio.$ext")
                contentResolver.openInputStream(uri)!!.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                var title: String? = null
                var dur = 0.0
                var pic: Bitmap? = null
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(dest.path)
                    title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    dur = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toDoubleOrNull() ?: 0.0) / 1000.0
                    pic = mmr.embeddedPicture?.let { bytes ->
                        decodeScaled { ByteArrayInputStream(bytes) }
                    }
                } finally {
                    mmr.release()
                }
                runOnUiThread {
                    audioFile = dest
                    audioBase = name.substringBeforeLast('.')
                    audioTitle = title?.takeIf { it.isNotBlank() }
                    durationSec = dur
                    embedded = pic
                    audioBtn.text = "Hudba: $name"
                    refreshPreview()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    audioBtn.text = "Vybrat hudbu"
                    showError("Hudbu se nepodařilo načíst: ${t.message}")
                }
            }
        }
    }

    private fun importCover(uri: Uri) {
        thread {
            val bmp = try {
                decodeScaled { contentResolver.openInputStream(uri) }
            } catch (t: Throwable) {
                null
            }
            runOnUiThread {
                if (bmp == null) {
                    showError("Obrázek se nepodařilo načíst.")
                } else {
                    userCover = bmp
                    coverBtn.text = "Cover: ${displayName(uri)}"
                    refreshPreview()
                }
            }
        }
    }

    // ---------- Náhled ----------

    private fun refreshPreview() {
        previewView.setImageBitmap(coverBitmap())
        requestPreview()
    }

    // Vyrenderuje jeden snímek přes ffmpeg; změny během renderu se spojí do jednoho dalšího
    private fun requestPreview() {
        val a = audioFile
        if (rendering || a == null || vis == Vis.NONE) return
        if (previewRunning) {
            previewDirty = true
            return
        }
        previewRunning = true
        val out = File(cacheDir, "preview.png")
        out.delete()
        val cmd = previewCommand(a, coverFile(), out, vis, color, durationSec * 0.3)
        FFmpegKit.executeAsync(cmd, FFmpegSessionCompleteCallback { s ->
            val bmp = if (ReturnCode.isSuccess(s.returnCode) && out.exists())
                BitmapFactory.decodeFile(out.path) else null
            runOnUiThread {
                previewRunning = false
                if (previewDirty) {
                    previewDirty = false
                    requestPreview()
                } else if (bmp != null && !rendering && vis != Vis.NONE) {
                    previewView.setImageBitmap(bmp)
                }
            }
        })
    }

    // ---------- Renderování ----------

    private fun start() {
        val a = audioFile
        if (a == null) {
            showStatus("Nejdřív vyber hudbu.")
            return
        }
        rendering = true
        setRunningUi(true)
        progress.progress = 0
        showStatus("Renderuji…")
        lastLog.setLength(0)

        val cover = coverFile()
        val out = File(cacheDir, "out.mp4")
        out.delete()
        val cmd = renderCommand(a, cover, out, vis, color)

        val session = FFmpegKit.executeAsync(
            cmd,
            FFmpegSessionCompleteCallback { s ->
                val rc = s.returnCode
                runOnUiThread {
                    rendering = false
                    setRunningUi(false)
                    when {
                        ReturnCode.isSuccess(rc) -> saveToMovies(out)
                        ReturnCode.isCancel(rc) -> showStatus("Zrušeno.")
                        else -> showError(
                            "Renderování selhalo.\n" + synchronized(lastLog) { lastLog.takeLast(600) }
                        )
                    }
                }
            },
            LogCallback { l ->
                synchronized(lastLog) {
                    lastLog.append(l.message)
                    if (lastLog.length > 4000) lastLog.delete(0, lastLog.length - 3000)
                }
            },
            StatisticsCallback { st ->
                if (durationSec > 0) {
                    val p = (st.time.toDouble() / 1000.0 / durationSec).coerceIn(0.0, 1.0)
                    runOnUiThread {
                        progress.progress = (p * 1000).toInt()
                        status.text = "Renderuji… ${(p * 100).toInt()} %"
                    }
                }
            },
        )
        renderId = session.sessionId
    }

    private fun saveToMovies(out: File) {
        showStatus("Ukládám…")
        thread {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, audioBase.ifEmpty { "mp3video" } + ".mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Mp3Video")
                }
                val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Nepodařilo se vytvořit soubor ve Filmech.")
                contentResolver.openOutputStream(uri)!!.use { o ->
                    out.inputStream().use { it.copyTo(o) }
                }
                runOnUiThread {
                    lastUri = uri
                    playBtn.visibility = View.VISIBLE
                    showStatus("Hotovo. Uloženo do Filmy/Mp3Video.")
                }
            } catch (t: Throwable) {
                runOnUiThread { showError("Chyba ukládání: ${t.message}") }
            }
        }
    }
}
