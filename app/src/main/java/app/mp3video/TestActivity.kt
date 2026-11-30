package app.mp3video

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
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

// Jednoduchý příkazový řádek FFmpeg s možností vybrat pracovní složku přes systémový SAF picker.
class TestActivity : ComponentActivity() {

    private lateinit var cmd: EditText
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var runBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var folderBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var folderView: TextView

    private var sessionId = -1L
    private var selectedFolderUri: Uri? = null

    private val prefs by lazy {
        getSharedPreferences("ffmpeg_cli_settings", MODE_PRIVATE)
    }

    // Systémový výběr pracovní složky. Oprávnění se ukládá i pro další spuštění aplikace.
    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, flags)
                    selectedFolderUri = uri
                    prefs.edit().putString("working_folder_uri", uri.toString()).apply()
                    updateFolderView()
                    append("Pracovní složka vybrána:\n$uri\n\n")
                } catch (t: Throwable) {
                    append("Nepodařilo se uložit oprávnění ke složce:\n${t.message}\n\n")
                }
            }
        }

    // Výstup se sbírá a do okna se přidává po dávkách, aby dlouhé výpisy (-h) nezasekly aplikaci.
    private val pending = StringBuilder()
    private var scheduled = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableDarkEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        restoreWorkingFolder()

        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(pad, pad, pad, pad)
        }
        root.applySystemBarInsets(pad)

        root.addView(TextView(this).apply {
            text = getString(R.string.menu_cli)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.TEXT)
        })

        root.addView(TextView(this).apply {
            text = getString(R.string.cli_hint, cacheDir.absolutePath)
            textSize = 12f
            setTextColor(Theme.TEXT_MUTED)
            setTextIsSelectable(true)
        }, rowParams(6))

        folderBtn = appButton("Vybrat pracovní složku", false) {
            folderPicker.launch(selectedFolderUri)
        }
        root.addView(folderBtn, rowParams(8))

        folderView = TextView(this).apply {
            textSize = 11f
            setTextColor(Theme.TEXT_MUTED)
            setTextIsSelectable(true)
        }
        root.addView(folderView, rowParams(8))
        updateFolderView()

        cmd = EditText(this).apply {
            hint = "-version"
            setText("-version")
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP
            minLines = 3
            maxLines = 8
            setTextColor(Theme.TEXT)
            setHintTextColor(Theme.TEXT_MUTED)
            background = box(Theme.CARD, Theme.STROKE, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        root.addView(cmd, rowParams(12))

        runBtn = appButton(getString(R.string.btn_start), true, 14f) { run() }
        cancelBtn = appButton(getString(R.string.btn_cancel), false, 14f) {
            if (sessionId >= 0) FFmpegKit.cancel(sessionId)
        }
        clearBtn = appButton(getString(R.string.cli_clear), false, 14f) {
            logView.text = ""
            updateClearButton()
        }

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(runBtn, cancelBtn, clearBtn).forEachIndexed { index, button ->
            buttons.addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (index < 2) rightMargin = dp(8)
            })
        }
        root.addView(buttons, rowParams(8))

        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Theme.TEXT_DIM)
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply { addView(logView) }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) }
        )

        setContentView(root)
        setRunning(false)
        updateClearButton()
    }

    private fun restoreWorkingFolder() {
        val saved = prefs.getString("working_folder_uri", null) ?: return
        selectedFolderUri = Uri.parse(saved)

        // Ověříme, že Android stále eviduje trvalé oprávnění.
        val hasPermission = contentResolver.persistedUriPermissions.any {
            it.uri == selectedFolderUri && (it.isReadPermission || it.isWritePermission)
        }
        if (!hasPermission) {
            selectedFolderUri = null
            prefs.edit().remove("working_folder_uri").apply()
        }
    }

    private fun updateFolderView() {
        val uri = selectedFolderUri
        folderView.text = if (uri == null) {
            "Pracovní složka: není vybrána"
        } else {
            "Pracovní složka (SAF URI):\n$uri"
        }
    }

    // Smazat log jde použít jen když je co mazat.
    private fun updateClearButton() {
        val hasLog = logView.length() > 0
        clearBtn.isEnabled = hasLog
        clearBtn.alpha = if (hasLog) 1f else 0.4f
    }

    private fun setRunning(running: Boolean) {
        runBtn.isEnabled = !running
        cancelBtn.isEnabled = running
        listOf(runBtn, cancelBtn).forEach {
            it.alpha = if (it.isEnabled) 1f else 0.4f
        }
    }

    // Vlákna FFmpegu sem posílají text; do okna se přidává maximálně desetkrát za sekundu.
    private fun queue(s: String) {
        synchronized(pending) {
            pending.append(s)
            if (scheduled) return
            scheduled = true
        }
        handler.postDelayed({ flush() }, 100)
    }

    private fun flush() {
        val text = synchronized(pending) {
            scheduled = false
            pending.toString().also { pending.setLength(0) }
        }
        append(text)
    }

    private fun append(s: String) {
        logView.append(s)
        if (logView.length() > 60000) {
            logView.text = logView.text.takeLast(40000)
        }
        updateClearButton()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun run() {
        val command = cmd.text.toString().trim()
        if (command.isEmpty()) return

        append("> ffmpeg $command\n\n")
        setRunning(true)

        try {
            // Zatím předáváme příkaz FFmpegKit beze změny.
            // Výběr složky pouze ukládá SAF oprávnění; nepřevádí automaticky běžné cesty na SAF URI.
            val session = FFmpegKit.executeAsync(
                command,
                FFmpegSessionCompleteCallback { s ->
                    val rc = s.returnCode
                    runOnUiThread {
                        flush()
                        setRunning(false)
                        append(
                            when {
                                ReturnCode.isSuccess(rc) ->
                                    "\n${getString(R.string.cli_done)}\n\n"
                                ReturnCode.isCancel(rc) ->
                                    "\n${getString(R.string.cli_cancelled)}\n\n"
                                else ->
                                    "\n${getString(R.string.cli_error, rc.toString())}\n\n"
                            }
                        )
                    }
                },
                LogCallback { l -> queue(l.message) },
                StatisticsCallback { }
            )
            sessionId = session.sessionId
        } catch (t: Throwable) {
            setRunning(false)
            append(
                getString(R.string.cli_exception, t.stackTraceToString().take(1500)) + "\n"
            )
        }
    }
}
