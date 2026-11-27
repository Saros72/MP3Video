package app.mp3video

import android.content.ContentValues
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import java.io.File
import kotlin.concurrent.thread

// Stejný filtr jako ve skriptu mp3video.py (vlna s barevným přechodem a září)
private const val GRAPH =
    "[0:v]scale=1280:720:force_original_aspect_ratio=decrease," +
    "pad=1280:720:(ow-iw)/2:(oh-ih)/2:black,format=yuv420p[bg];" +
    "[1:a]showwaves=s=1280x200:mode=cline:scale=sqrt:colors=white:rate=25,format=gray[mask];" +
    "gradients=s=1280x200:r=25:c0=0xFF3DDB:c1=0x9B30FF:c2=0x3B6CFF:c3=0x00E5FF:" +
    "nb_colors=4:x0=0:y0=0:x1=1280:y1=0:speed=0,format=rgba[col];" +
    "[col][mask]alphamerge,split[w1][w2];" +
    "[w1]gblur=sigma=6[glow];" +
    "[glow][w2]overlay[vis];" +
    "[bg][vis]overlay=0:H-h-30,format=yuv420p[v]"

// {AUDIO}, {COVER} a {OUT} se při spuštění nahradí cestami k souborům. -t 10 = jen 10 s pro rychlý test
private fun template(encoder: String) =
    "-y -loop 1 -framerate 25 -i {COVER} -i {AUDIO} " +
    "-filter_complex \"$GRAPH\" -map \"[v]\" -map 1:a " +
    "$encoder -r 25 -c:a copy -t 10 -shortest -movflags +faststart {OUT}"

private val TEST_HW = template("-c:v h264_mediacodec -b:v 4M")
private val TEST_X264 = template("-c:v libx264 -preset veryfast -crf 23")

class TestActivity : ComponentActivity() {

    private var audioFile: File? = null
    private var coverFile: File? = null
    private lateinit var audioBtn: Button
    private lateinit var coverBtn: Button
    private lateinit var cmd: EditText
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView

    private val outFile: File get() = File(cacheDir, "out.mp4")

    private val pickAudio =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) safe {
                importFile(uri, "audio") { f ->
                    audioFile = f
                    audioBtn.text = "Hudba: ${displayName(uri)}"
                }
            }
        }

    private val pickCover =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) safe {
                importFile(uri, "cover") { f ->
                    coverFile = f
                    coverBtn.text = "Cover: ${displayName(uri)}"
                }
            }
        }

    private val crashFile: File get() = File(cacheDir, "crash.txt")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { crashFile.writeText(e.stackTraceToString()) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        audioBtn = button("Vybrat hudbu") { pickAudio.launch(arrayOf("audio/*")) }
        coverBtn = button("Vybrat cover") { pickCover.launch(arrayOf("image/*")) }

        cmd = EditText(this).apply {
            setText(TEST_HW)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP
            minLines = 6
            maxLines = 10
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }

        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply { addView(logView) }

        root.addView(audioBtn)
        root.addView(coverBtn)
        root.addView(cmd)
        root.addView(row(
            button("Kontrola") { check() },
            button("Encodery") { run("-hide_banner -encoders") },
            button("Filtry") { run("-hide_banner -filters") },
        ))
        root.addView(row(
            button("Vložit test HW H.264") { cmd.setText(TEST_HW) },
            button("Vložit test x264") { cmd.setText(TEST_X264) },
        ))
        root.addView(row(
            button("Spustit") { run(cmd.text.toString()) },
            button("Zrušit") { FFmpegKit.cancel() },
        ))
        root.addView(button("Uložit výsledek do Filmů") { saveToMovies() })
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        setContentView(root)

        if (crashFile.exists()) {
            append("POSLEDNÍ PÁD APLIKACE:\n${crashFile.readText().take(3000)}\n\n")
            crashFile.delete()
        }
    }

    // Chyby se vypíšou do logu místo pádu aplikace
    private fun safe(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            append("CHYBA: ${t.stackTraceToString().take(2000)}\n")
        }
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
    }

    private fun append(s: String) {
        logView.append(s)
        if (logView.length() > 30000) logView.text = logView.text.takeLast(20000)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "soubor"

    // FFmpegKit pracuje s cestami, ne s content:// adresami, proto soubor zkopírujeme do cache
    private fun importFile(uri: Uri, base: String, done: (File) -> Unit) {
        val ext = displayName(uri).substringAfterLast('.', "").lowercase().ifEmpty { "bin" }
        val dest = File(cacheDir, "$base.$ext")
        thread {
            try {
                contentResolver.openInputStream(uri)!!.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                runOnUiThread { safe { done(dest) } }
            } catch (e: Throwable) {
                runOnUiThread { append("Chyba kopírování: $e\n") }
            }
        }
    }

    private fun run(template: String) = safe {
        val audio = audioFile
        val cover = coverFile
        if (template.contains("{AUDIO}") && audio == null) { append("Nejdřív vyber hudbu.\n"); return@safe }
        if (template.contains("{COVER}") && cover == null) { append("Nejdřív vyber cover.\n"); return@safe }

        val command = template
            .replace("{AUDIO}", audio?.absolutePath ?: "")
            .replace("{COVER}", cover?.absolutePath ?: "")
            .replace("{OUT}", outFile.absolutePath)

        outFile.delete()
        logView.text = ""
        append("> ffmpeg $command\n\n")

        FFmpegKit.executeAsync(
            command,
            FFmpegSessionCompleteCallback { session ->
                val rc = session.returnCode
                runOnUiThread {
                    append(
                        when {
                            ReturnCode.isSuccess(rc) -> "\nHOTOVO\n"
                            ReturnCode.isCancel(rc) -> "\nZRUŠENO\n"
                            else -> "\nCHYBA (kód $rc)\n"
                        }
                    )
                }
            },
            LogCallback { l -> runOnUiThread { append(l.message) } },
            StatisticsCallback { },
        )
    }

    // Krátký přehled: co z potřebného ffmpeg v aplikaci opravdu má
    private fun check() = safe {
        logView.text = ""
        append("Kontrola, chvilku strpení…\n")
        thread {
            val report = try {
                val version = FFmpegKit.execute("-version").output.orEmpty()
                    .lineSequence().firstOrNull() ?: "?"
                val enc = FFmpegKit.execute("-hide_banner -encoders").output.orEmpty()
                val fil = FFmpegKit.execute("-hide_banner -filters").output.orEmpty()

                fun item(text: String, name: String): String {
                    val found = Regex("\\s" + Regex.escape(name) + "\\s").containsMatchIn(text)
                    return (if (found) "ANO  " else "NE   ") + name + "\n"
                }

                val sb = StringBuilder()
                sb.append(version).append("\n\nEncodery:\n")
                listOf("h264_mediacodec", "libx264", "libopenh264", "mpeg4", "aac", "libvpx-vp9")
                    .forEach { sb.append(item(enc, it)) }
                sb.append("\nFiltry:\n")
                listOf("showwaves", "showfreqs", "gradients", "alphamerge", "gblur", "overlay", "scale", "pad")
                    .forEach { sb.append(item(fil, it)) }
                sb.toString()
            } catch (t: Throwable) {
                "CHYBA: ${t.stackTraceToString().take(1500)}"
            }
            runOnUiThread { append(report + "\n") }
        }
    }

    private fun saveToMovies() = safe {
        if (!outFile.exists()) { append("Není co uložit (out.mp4 neexistuje).\n"); return@safe }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "mp3video_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Mp3Video")
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) { append("Nepodařilo se vytvořit soubor ve Filmech.\n"); return@safe }
        thread {
            try {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    outFile.inputStream().use { it.copyTo(out) }
                }
                runOnUiThread { append("Uloženo do Filmy/Mp3Video.\n") }
            } catch (e: Exception) {
                runOnUiThread { append("Chyba ukládání: ${e.message}\n") }
            }
        }
    }
}
