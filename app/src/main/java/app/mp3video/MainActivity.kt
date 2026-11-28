package app.mp3video

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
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
import android.text.InputType
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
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
import kotlin.concurrent.thread
import kotlin.math.roundToInt

// ---------- Nastavení videa ----------
private const val GLOW = 6   // síla záře kolem vizualizace

private val DARK = Color.parseColor("#0D0B1E")
private val DEFAULT_COLORS = intArrayOf(0xFF3DDB, 0x9B30FF, 0x3B6CFF, 0x00E5FF)

private val PALETTE = intArrayOf(
    0xFF3DDB, 0xFF1E56, 0xFF4D4D, 0xFF7A00, 0xFFB000, 0xFFE600,
    0xB6FF00, 0x39FF14, 0x00FF9C, 0x00E5FF, 0x00B8FF, 0x3B6CFF,
    0x5A3BFF, 0x9B30FF, 0xC13BFF, 0xFF69B4, 0xFF9AA2, 0x7DF9FF,
    0xFFFFFF, 0xD9D9D9, 0xA0A0A0, 0xFFD700, 0xFF6F00, 0x2EE6A6,
)

// Rozměry jsou pro 720p; u jiného rozlišení se přepočítají
internal enum class Vis(val label: String, val height: Int, val margin: Int) {
    WAVE("Vlna", 200, 30),
    SPECTRUM("Spektrum", 200, 0),   // sloupce od spodního okraje
    MIRROR("Zrcadlo", 220, 0),
    NONE("Žádná", 0, 0),
}

internal class Res(val w: Int, val h: Int, val label: String)

private val VIS_LIST = listOf(Vis.WAVE, Vis.SPECTRUM, Vis.MIRROR, Vis.NONE)
private val RESOLUTIONS = listOf(Res(848, 480, "480p"), Res(1280, 720, "720p"))

private fun even(base: Int, h: Int): Int = ((base * h / 720.0) / 2).roundToInt() * 2

private fun bgFilter(r: Res) =
    "scale=${r.w}:${r.h}:force_original_aspect_ratio=decrease," +
    "pad=${r.w}:${r.h}:(ow-iw)/2:(oh-ih)/2:black,format=yuv420p"

// Vizualizace je maska, kterou obarví barevný přechod; pak záře a položení na cover
private fun graph(vis: Vis, r: Res, colors: IntArray): String {
    val vh = even(vis.height, r.h)
    val margin = even(vis.margin, r.h)
    val mask = when (vis) {
        Vis.WAVE ->
            "[1:a]showwaves=s=${r.w}x$vh:mode=cline:scale=sqrt:colors=white:rate=25,format=gray[mask]"
        Vis.SPECTRUM ->
            "[1:a]showfreqs=s=${r.w}x$vh:mode=bar:fscale=log:ascale=sqrt:colors=white|white:rate=25,format=gray[mask]"
        else ->
            "[1:a]showcqt=s=${r.w / 2}x$vh:r=25:axis=0:sono_h=0:bar_g=4:sono_g=4:endfreq=10000:" +
                "bar_v='12*(0.8+f/4000)',format=gray,split[l][r];[l]hflip[l_flip];[r][l_flip]hstack[mask]"
    }
    val stops = colors.indices.joinToString(":") { String.format("c%d=0x%06X", it, colors[it] and 0xFFFFFF) }
    return "[0:v]${bgFilter(r)}[bg];" +
        "$mask;" +
        "gradients=s=${r.w}x$vh:r=25:$stops:nb_colors=${colors.size}:x0=0:y0=0:x1=${r.w}:y1=0:speed=0,format=rgba[col];" +
        "[col][mask]alphamerge,split[w1][w2];" +
        "[w1]gblur=sigma=$GLOW[glow];" +
        "[glow][w2]overlay[vis];" +
        "[bg][vis]overlay=0:H-h-$margin,format=yuv420p[v]"
}

private fun audioArgs(a: File) =
    if (a.extension.equals("mp3", ignoreCase = true)) "-c:a copy" else "-c:a aac -b:a 192k"

private fun renderCommand(a: File, c: File, out: File, vis: Vis, r: Res, colors: IntArray): String =
    if (vis == Vis.NONE) {
        "-y -loop 1 -framerate 10 -i ${c.path} -i ${a.path} -vf \"${bgFilter(r)}\" " +
            "-map 0:v:0 -map 1:a:0 -c:v h264_mediacodec -b:v 1M -g 20 -r 10 " +
            "${audioArgs(a)} -shortest -movflags +faststart ${out.path}"
    } else {
        "-y -loop 1 -framerate 25 -i ${c.path} -i ${a.path} " +
            "-filter_complex \"${graph(vis, r, colors)}\" -map \"[v]\" -map 1:a:0 " +
            "-c:v h264_mediacodec -b:v 4M -g 50 -r 25 " +
            "${audioArgs(a)} -shortest -movflags +faststart -f mp4 ${out.path}"
    }

class MainActivity : ComponentActivity() {

    private var audioFile: File? = null
    private var audioBase = ""
    private var audioTitle: String? = null
    private var durationSec = 0.0
    private var embedded: Bitmap? = null
    private var userCover: Bitmap? = null

    private var vis = Vis.WAVE
    private var res = RESOLUTIONS[1]
    private val colors = DEFAULT_COLORS.copyOf()

    private var renderId = -1L
    private var lastUri: Uri? = null
    private val lastLog = StringBuilder()

    private lateinit var previewView: ImageView
    private lateinit var audioBtn: Button
    private lateinit var coverBtn: Button
    private lateinit var gradBar: View
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var startBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var playBtn: Button
    private val controls = mutableListOf<View>()
    private val dots = mutableListOf<View>()

    private val pickAudio =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importAudio(uri)
        }

    private val pickCover =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importCover(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }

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

        // Titulek a menu s třemi tečkami
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = "MP3Video"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setOnLongClickListener {
                startActivity(Intent(this@MainActivity, TestActivity::class.java))
                true
            }
        }
        val menuBtn = TextView(this).apply {
            text = "⋮"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { showMenu(this) }
        }
        titleRow.addView(titleView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        titleRow.addView(menuBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(titleRow)

        // Náhled coveru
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

        // Vizualizace a rozlišení vedle sebe
        val visSpinner = spinner(VIS_LIST.map { it.label }, VIS_LIST.indexOf(vis)) { vis = VIS_LIST[it] }
        val resSpinner = spinner(RESOLUTIONS.map { it.label }, RESOLUTIONS.indexOf(res)) { res = RESOLUTIONS[it] }
        controls += visSpinner
        controls += resSpinner
        val pickers = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pickers.addView(
            column("Vizualizace", visSpinner),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        pickers.addView(column("Rozlišení", resSpinner), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(pickers)

        // Barvy přechodu: čtyři kolečka, klepnutím se vybere konkrétní barva
        content.addView(label("Barvy přechodu (klepni na kolečko)"))
        val dotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        colors.indices.forEach { i ->
            val dot = View(this)
            dot.background = dotDrawable(colors[i])
            dot.setOnClickListener { pickColor(i) }
            dots += dot
            controls += dot
            dotRow.addView(dot, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
        }
        content.addView(dotRow)
        gradBar = View(this)
        gradBar.background = gradientDrawable()
        content.addView(gradBar, rowParams(top = 10).apply { height = dp(14) })

        // Tlačítka jsou nad ukazatelem, takže se při spuštění nic neposouvá
        startBtn = button("Spustit", true) { start() }
        cancelBtn = button("Zrušit", false) {
            if (renderId >= 0) FFmpegKit.cancel(renderId)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(startBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        buttons.addView(cancelBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(buttons, rowParams(top = 20))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#9B30FF"))
        }
        content.addView(progress, rowParams(top = 12))

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#C9C6E8"))
            setTextIsSelectable(true)
            text = "Připraveno."
        }
        content.addView(status, rowParams(top = 8))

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

    // ---------- Menu a O aplikaci ----------

    private fun showMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Příkazový řádek ffmpeg")
        menu.menu.add(0, 2, 1, "O aplikaci")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> startActivity(Intent(this, TestActivity::class.java))
                2 -> showAbout()
            }
            true
        }
        menu.show()
    }

    private fun showAbout() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (t: Throwable) {
            ""
        }
        val text = "MP3Video $version\n\n" +
            "Vytvoří video z hudby (mp3) a obrázku, volitelně s animovanou vizualizací zvuku, " +
            "například pro nahrání na YouTube. Všechno se počítá přímo v telefonu.\n\n" +
            "Použité součásti a licence\n" +
            "• FFmpeg, licence LGPL v3 (ffmpeg.org/legal.html)\n" +
            "• FFmpegKit, komunitní fork dev.ffmpegkit-maintained, licence LGPL v3\n" +
            "• Další knihovny uvnitř FFmpegu (např. LAME, Opus, libvpx, OpenH264) mají své vlastní licence.\n\n" +
            "FFmpeg je ochranná známka Fabrice Bellarda. Aplikace není spojena s projektem FFmpeg ani se službou YouTube."
        AlertDialog.Builder(this)
            .setTitle("O aplikaci")
            .setMessage(text)
            .setPositiveButton("Zavřít", null)
            .show()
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

    private fun column(title: String, view: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title))
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun spinner(items: List<String>, selected: Int, onSelect: (Int) -> Unit) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        setSelection(selected)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                onSelect(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun dotDrawable(rgb: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFF000000.toInt() or rgb)
        setStroke(dp(2), Color.argb(120, 255, 255, 255))
    }

    private fun gradientDrawable() = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        IntArray(colors.size) { 0xFF000000.toInt() or colors[it] }
    ).apply { cornerRadius = dp(6).toFloat() }

    private fun setColor(index: Int, rgb: Int) {
        colors[index] = rgb and 0xFFFFFF
        dots[index].background = dotDrawable(colors[index])
        gradBar.background = gradientDrawable()
    }

    // Výběr barvy: paleta a možnost zadat vlastní hex kód
    private fun pickColor(index: Int) {
        var dialog: AlertDialog? = null
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        PALETTE.toList().chunked(6).forEach { rowColors ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowColors.forEach { rgb ->
                val v = View(this)
                v.background = dotDrawable(rgb)
                v.setOnClickListener {
                    setColor(index, rgb)
                    dialog?.dismiss()
                }
                row.addView(v, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            box.addView(row)
        }
        val hex = EditText(this).apply {
            hint = "Vlastní barva, např. #FF8800"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        box.addView(hex)

        dialog = AlertDialog.Builder(this)
            .setTitle("Vyber barvu")
            .setView(box)
            .setPositiveButton("Použít hex") { _, _ ->
                val raw = hex.text.toString().trim().let { if (it.startsWith("#")) it else "#$it" }
                try {
                    setColor(index, Color.parseColor(raw))
                } catch (e: IllegalArgumentException) {
                    showError("Neplatný kód barvy: $raw")
                }
            }
            .setNegativeButton("Zrušit", null)
            .create()
        dialog?.show()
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

    // Vlastní cover > obrázek z mp3 > vygenerovaná karta s názvem
    private fun coverBitmap(): Bitmap =
        userCover ?: embedded ?: generatedCover(audioTitle ?: audioBase.ifEmpty { "MP3Video" })

    private fun coverFile(): File {
        val f = File(cacheDir, "cover.jpg")
        f.outputStream().use { coverBitmap().compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return f
    }

    private fun refreshPreview() {
        previewView.setImageBitmap(coverBitmap())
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

    // ---------- Renderování ----------

    private fun start() {
        val a = audioFile
        if (a == null) {
            showStatus("Nejdřív vyber hudbu.")
            return
        }
        setRunningUi(true)
        progress.progress = 0
        showStatus("Renderuji…")
        lastLog.setLength(0)

        val cover = coverFile()
        val out = File(cacheDir, "out.mp4")
        out.delete()
        val cmd = renderCommand(a, cover, out, vis, res, colors)

        val session = FFmpegKit.executeAsync(
            cmd,
            FFmpegSessionCompleteCallback { s ->
                val rc = s.returnCode
                runOnUiThread {
                    setRunningUi(false)
                    when {
                        ReturnCode.isSuccess(rc) -> saveToMovies(out)
                        ReturnCode.isCancel(rc) -> {
                            progress.progress = 0
                            showStatus("Zrušeno.")
                        }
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
                    progress.progress = 1000
                    playBtn.visibility = View.VISIBLE
                    showStatus("Hotovo. Uloženo do Filmy/Mp3Video.")
                }
            } catch (t: Throwable) {
                runOnUiThread { showError("Chyba ukládání: ${t.message}") }
            }
        }
    }
}
