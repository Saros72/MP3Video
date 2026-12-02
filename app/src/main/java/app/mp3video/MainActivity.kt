package app.mp3video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.concurrent.thread

// Hlavní obrazovka: výběr souborů, volby, spuštění renderu. Vzhled vizualizací je ve Visualizations.kt,
// sestavení příkazu v RenderCommand.kt, společné prvky UI v Ui.kt, Popups.kt a AppDialog.kt.
class MainActivity : ComponentActivity() {

    private var audioFile: File? = null
    private var audioBase = ""
    private var audioTitle: String? = null
    private var durationSec = 0.0
    private var embedded: Bitmap? = null
    private var userCover: Bitmap? = null

    private var vis = Vis.WAVE
    private var res = RESOLUTIONS[1]
    private val colors = DEFAULT_COLORS.toMutableList()
    private var isRunning = false

    private var lastUri: Uri? = null

    private lateinit var previewView: ImageView
    private lateinit var audioBtn: Button
    private lateinit var coverBtn: Button
    private lateinit var gradBar: View
    private lateinit var dotRow: LinearLayout
    private lateinit var minusBtn: TextView
    private lateinit var plusBtn: TextView
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var keepOpenHint: TextView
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
        enableDarkEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(cacheDir, "crash.txt").writeText(e.stackTraceToString()) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }

        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
        }
        root.applySystemBarInsets()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, pad)
        }
        val scroll = ScrollView(this).apply { addView(content) }

        // Pevná hlavička: titulek a menu se třemi tečkami zůstávají na místě, posouvá se jen obsah pod nimi
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, dp(4), dp(8), 0)
        }
        val titleView = TextView(this).apply {
            text = "MP3Video"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.TEXT)
            setOnLongClickListener {
                startActivity(Intent(this@MainActivity, TestActivity::class.java))
                true
            }
        }
        val menuBtn = MenuDotsView(this)
        menuBtn.setOnClickListener { showMenu(menuBtn) }
        titleRow.addView(titleView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        titleRow.addView(menuBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(titleRow)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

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
        content.addView(previewView, LinearLayout.LayoutParams(MATCH_PARENT, dp(200)))

        audioBtn = appButton(getString(R.string.pick_audio), false) { pickAudio.launch(arrayOf("audio/*")) }
        coverBtn = appButton(getString(R.string.pick_cover), false) { pickCover.launch(arrayOf("image/*")) }
        coverBtn.setOnLongClickListener {
            // Dlouhý stisk zruší vybraný cover a vrátí automatický
            userCover = null
            coverBtn.text = getString(R.string.pick_cover)
            refreshPreview()
            true
        }
        content.addView(audioBtn, rowParams(12))
        content.addView(coverBtn, rowParams(8))
        controls += audioBtn
        controls += coverBtn

        // Vizualizace a rozlišení vedle sebe
        val visField = DropdownField(this).apply {
            setItems(VIS_LIST.map { getString(it.labelRes) }, VIS_LIST.indexOf(vis)) { vis = VIS_LIST[it] }
        }
        val resField = DropdownField(this).apply {
            setItems(RESOLUTIONS.map { it.label }, RESOLUTIONS.indexOf(res)) { res = RESOLUTIONS[it] }
        }
        controls += visField
        controls += resField
        val pickers = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pickers.addView(
            labeledColumn(getString(R.string.label_visualization), visField),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
        )
        pickers.addView(
            labeledColumn(getString(R.string.label_resolution), resField),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        )
        content.addView(pickers)

        // Barvy přechodu: kolečka (klepnutím se vybere barva) a tlačítka − / + pro počet barev
        val colorsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        colorsHeader.addView(appLabel(getString(R.string.label_colors)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        minusBtn = roundButton("−") {
            if (colors.size > MIN_COLORS) {
                colors.removeAt(colors.lastIndex)
                rebuildColors()
            }
        }
        plusBtn = roundButton("+") {
            if (colors.size < MAX_COLORS) {
                colors.add(colors.last())   // nová barva začne jako kopie poslední, pak ji lze změnit
                rebuildColors()
            }
        }
        colorsHeader.addView(minusBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(8) })
        colorsHeader.addView(plusBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        content.addView(colorsHeader)

        dotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(dotRow)
        gradBar = View(this)
        content.addView(gradBar, rowParams(10).apply { height = dp(14) })
        rebuildColors()

        // Tlačítka jsou nad ukazatelem, takže se při spuštění nic neposouvá
        startBtn = appButton(getString(R.string.btn_start), true) { start() }
        cancelBtn = appButton(getString(R.string.btn_cancel), false) { RenderService.cancel() }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(startBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        buttons.addView(cancelBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        content.addView(buttons, rowParams(20))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressTintList = ColorStateList.valueOf(Theme.ACCENT)
        }
        content.addView(progress, rowParams(12))

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Theme.TEXT_DIM)
            text = getString(R.string.status_ready)
            setOnLongClickListener {
                copyStatus()
                true
            }
        }
        content.addView(status, rowParams(8))

        // Upozornění, které je vidět jen během renderu
        keepOpenHint = TextView(this).apply {
            textSize = 12f
            setTextColor(Theme.TEXT_MUTED)
            text = getString(R.string.render_keep_open)
            visibility = View.GONE
        }
        content.addView(keepOpenHint, rowParams(4))

        playBtn = appButton(getString(R.string.btn_play), false) {
            val uri = lastUri
            if (uri != null) {
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "video/mp4")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                } catch (t: Throwable) {
                    showError(getString(R.string.err_no_player, t.message ?: ""))
                }
            }
        }
        playBtn.visibility = View.GONE
        content.addView(playBtn, rowParams(8))

        setContentView(root)
        setRunningUi(false)
        refreshPreview()

        val crash = File(cacheDir, "crash.txt")
        if (crash.exists()) {
            showError(getString(R.string.last_crash, crash.readText().take(1500)))
            crash.delete()
        }
    }

    // Po návratu do aplikace se obrazovka napojí na úlohu, která mezitím běžela ve službě
    override fun onResume() {
        super.onResume()
        JobState.listener = { runOnUiThread { sync() } }
        sync()
    }

    override fun onPause() {
        JobState.listener = null
        super.onPause()
    }

    private fun sync() {
        if (JobState.kind != JobState.Kind.RENDER) return
        val p = JobState.progress
        when (JobState.phase) {
            JobState.Phase.RUNNING, JobState.Phase.SAVING -> {
                if (!isRunning) setRunningUi(true)
                if (p >= 0) progress.progress = (p * 1000).toInt()
                when {
                    JobState.phase == JobState.Phase.SAVING -> showStatus(getString(R.string.status_saving))
                    p >= 0 -> showStatus(getString(R.string.status_rendering_pct, (p * 100).toInt()))
                    else -> showStatus(getString(R.string.status_rendering))
                }
            }
            JobState.Phase.DONE -> {
                if (isRunning) setRunningUi(false)
                progress.progress = 1000
                lastUri = JobState.resultUri
                playBtn.visibility = if (lastUri != null) View.VISIBLE else View.GONE
                showStatus(JobState.message ?: "")
            }
            JobState.Phase.FAILED -> {
                if (isRunning) setRunningUi(false)
                showError(JobState.message ?: "")
            }
            JobState.Phase.CANCELLED -> {
                if (isRunning) setRunningUi(false)
                progress.progress = 0
                showStatus(JobState.message ?: "")
            }
            JobState.Phase.IDLE -> {}
        }
    }

    // ---------- Menu ----------

    private fun showMenu(anchor: View) {
        val items = listOf(getString(R.string.menu_cli), getString(R.string.menu_about))
        showPopupList(anchor, items, -1, matchAnchorWidth = false, alignEnd = true) { index ->
            when (index) {
                0 -> startActivity(Intent(this, TestActivity::class.java))
                1 -> showAbout(this)
            }
        }
    }

    // ---------- Barvy ----------

    private fun setColor(index: Int, rgb: Int) {
        colors[index] = rgb and 0xFFFFFF
        dots[index].background = dotDrawable(colors[index])
        gradBar.background = gradientDrawable(colors.toIntArray())
    }

    // Znovu vytvoří kolečka podle aktuálního počtu barev
    private fun rebuildColors() {
        controls.removeAll(dots)
        dots.clear()
        dotRow.removeAllViews()
        colors.forEachIndexed { i, rgb ->
            val dot = View(this)
            dot.background = dotDrawable(rgb)
            dot.setOnClickListener { showColorPicker(this, colors[i]) { picked -> setColor(i, picked) } }
            dots += dot
            controls += dot
            dotRow.addView(dot, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(8) })
        }
        gradBar.background = gradientDrawable(colors.toIntArray())
        updateColorButtons()
    }

    // Tlačítka − a + jsou aktivní jen v povoleném rozsahu a když neběží render
    private fun updateColorButtons() {
        val canRemove = !isRunning && colors.size > MIN_COLORS
        val canAdd = !isRunning && colors.size < MAX_COLORS
        minusBtn.isEnabled = canRemove
        minusBtn.alpha = if (canRemove) 1f else 0.4f
        plusBtn.isEnabled = canAdd
        plusBtn.alpha = if (canAdd) 1f else 0.4f
        dots.forEach {
            it.isEnabled = !isRunning
            it.alpha = if (isRunning) 0.4f else 1f
        }
    }

    // Dlouhý stisk na stavu zkopíruje text do schránky (užitečné u chybových hlášek)
    private fun copyStatus() {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("status", status.text))
        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    // ---------- Stav ----------

    private fun showStatus(s: String) {
        status.setTextColor(Theme.TEXT_DIM)
        status.text = s
    }

    private fun showError(s: String) {
        status.setTextColor(Theme.ERROR)
        status.text = s
    }

    private fun setRunningUi(running: Boolean) {
        isRunning = running
        startBtn.isEnabled = !running
        cancelBtn.isEnabled = running
        listOf(startBtn, cancelBtn).forEach { it.alpha = if (it.isEnabled) 1f else 0.4f }
        controls.forEach {
            it.isEnabled = !running
            it.alpha = if (running) 0.4f else 1f
        }
        if (running) playBtn.visibility = View.GONE
        keepOpenHint.visibility = if (running) View.VISIBLE else View.GONE
        updateColorButtons()
    }

    // ---------- Soubory a cover ----------

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "?"

    // Obrázek res/drawable-nodpi/cover.png, který se ukáže, dokud není vybraná hudba
    private val defaultCover: Bitmap by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.cover)
    }

    // Vlastní cover > obrázek z mp3 > (bez hudby) výchozí obrázek > karta s názvem písně
    private fun coverBitmap(): Bitmap =
        userCover ?: embedded
            ?: if (audioFile == null) defaultCover
            else generatedCover(audioTitle ?: audioBase.ifEmpty { getString(R.string.cover_placeholder) })

    private fun coverFile(): File {
        val f = File(cacheDir, "cover.jpg")
        f.outputStream().use { coverBitmap().compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return f
    }

    private fun refreshPreview() {
        previewView.setImageBitmap(coverBitmap())
    }

    private fun importAudio(uri: Uri) {
        audioBtn.text = getString(R.string.audio_loading)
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
                    // Vlastní cover patřil k předchozí hudbě, u nové se vrací automatický
                    userCover = null
                    coverBtn.text = getString(R.string.pick_cover)
                    audioBtn.text = getString(R.string.audio_selected, name)
                    refreshPreview()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    audioBtn.text = getString(R.string.pick_audio)
                    showError(getString(R.string.err_audio_load, t.message ?: ""))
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
                    showError(getString(R.string.err_cover_load))
                } else {
                    userCover = bmp
                    coverBtn.text = getString(R.string.cover_selected, displayName(uri))
                    refreshPreview()
                }
            }
        }
    }

    // ---------- Renderování ----------

    // Render běží ve službě, aby ho Android nezabil po odchodu z aplikace
    private fun start() {
        val a = audioFile
        if (a == null) {
            showStatus(getString(R.string.status_pick_audio_first))
            return
        }
        if (JobState.active) {
            showStatus(getString(R.string.job_busy))
            return
        }

        val cover = coverFile()
        val out = File(cacheDir, "out.mp4")
        out.delete()
        val grad = File(cacheDir, "grad.png")
        if (vis != Vis.NONE) writeGradientPng(grad, res.w, even(vis.height, res.h), colors.toIntArray())
        val cmd = renderCommand(a, cover, out, vis, res, grad)
        val fileName = audioBase.ifEmpty { "mp3video" } + ".mp4"

        if (!JobState.begin(JobState.Kind.RENDER)) {
            showStatus(getString(R.string.job_busy))
            return
        }
        askNotificationPermissionOnce(this)
        setRunningUi(true)
        progress.progress = 0
        showStatus(getString(R.string.status_rendering))

        RenderService.start(
            this,
            RenderJob(
                kind = JobState.Kind.RENDER,
                title = "MP3Video",
                command = cmd,
                durationSec = durationSec,
                target = MainActivity::class.java,
                tempFile = out,
                runningText = getString(R.string.status_rendering),
                cancelText = getString(R.string.status_cancelled),
                failText = { ctx, _, tail -> ctx.getString(R.string.err_render_failed) + "\n" + tail },
                save = { ctx ->
                    SaveResult(ctx.getString(R.string.status_saved), saveVideoToMovies(ctx, out, fileName))
                }
            )
        )
    }
}
