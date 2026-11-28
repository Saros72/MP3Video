package app.mp3video

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback

// Jednoduchý příkazový řádek ffmpeg: zadáš argumenty (bez slova ffmpeg), třeba -version nebo -h
class TestActivity : ComponentActivity() {

    private lateinit var cmd: EditText
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var runBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var accessBtn: Button
    private var sessionId = -1L

    // Výstup se sbírá a do okna se přidává po dávkách, aby dlouhé výpisy (-h) nezasekly aplikaci
    private val pending = StringBuilder()
    private var scheduled = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D0B1E"))
            setPadding(pad, pad, pad, pad)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(pad + i.left, pad + i.top, pad + i.right, pad + i.bottom)
            WindowInsetsCompat.CONSUMED
        }

        root.addView(TextView(this).apply {
            text = "FFmpeg CLI"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Zadej argumenty bez slova ffmpeg, např. -version nebo -h.\n" +
                "S povoleným přístupem ke všem souborům jde použít libovolná cesta, " +
                "např. /storage/emulated/0/Download/soubor.mp3"
            textSize = 12f
            setTextColor(Color.parseColor("#9A97B8"))
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

        accessBtn = button("Povolit přístup ke všem souborům", false) { openAccessSettings() }
        root.addView(accessBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        cmd = EditText(this).apply {
            hint = "-version"
            setText("-version")
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP
            minLines = 3
            maxLines = 8
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E6A92"))
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        root.addView(cmd, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        runBtn = button("Spustit", true) { run() }
        cancelBtn = button("Zrušit", false) { if (sessionId >= 0) FFmpegKit.cancel(sessionId) }
        clearBtn = button("Smazat log", false) {
            logView.text = ""
            updateClearBtn()
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(runBtn, cancelBtn, clearBtn).forEachIndexed { index, b ->
            buttons.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (index < 2) rightMargin = dp(8)
            })
        }
        root.addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#C9C6E8"))
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply { addView(logView) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })

        setContentView(root)
        setRunning(false)
        updateClearBtn()
    }

    override fun onResume() {
        super.onResume()
        accessBtn.visibility = if (hasAllFilesAccess()) View.GONE else View.VISIBLE
    }

    // Bez tohoto oprávnění Android nepustí ffmpeg ke složkám jako Download (od Androidu 11)
    private fun hasAllFilesAccess() =
        Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    private fun openAccessSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            )
        } catch (t: Throwable) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        maxLines = 1
        setTextColor(Color.WHITE)
        val c1 = if (primary) 0xFF9B30FF.toInt() else 0xFF2A2650.toInt()
        val c2 = if (primary) 0xFF3B6CFF.toInt() else 0xFF2A2650.toInt()
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
            cornerRadius = dp(12).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun setRunning(running: Boolean) {
        runBtn.isEnabled = !running
        cancelBtn.isEnabled = running
        listOf(runBtn, cancelBtn).forEach { it.alpha = if (it.isEnabled) 1f else 0.4f }
    }

    private fun updateClearBtn() {
        clearBtn.isEnabled = logView.text.isNotEmpty()
        clearBtn.alpha = if (clearBtn.isEnabled) 1f else 0.4f
    }

    // Vlákna ffmpegu sem posílají text; do okna se přidává maximálně desetkrát za sekundu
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
        if (logView.length() > 60000) logView.text = logView.text.takeLast(40000)
        updateClearBtn()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun run() {
        val command = cmd.text.toString().trim()
        if (command.isEmpty()) return
        append("> ffmpeg $command\n\n")
        setRunning(true)
        try {
            val session = FFmpegKit.executeAsync(
                command,
                FFmpegSessionCompleteCallback { s ->
                    val rc = s.returnCode
                    runOnUiThread {
                        flush()
                        setRunning(false)
                        append(
                            when {
                                ReturnCode.isSuccess(rc) -> "\nHOTOVO\n\n"
                                ReturnCode.isCancel(rc) -> "\nZRUŠENO\n\n"
                                else -> "\nCHYBA (kód $rc)\n\n"
                            }
                        )
                    }
                },
                LogCallback { l -> queue(l.message) },
                StatisticsCallback { },
            )
            sessionId = session.sessionId
        } catch (t: Throwable) {
            setRunning(false)
            append("CHYBA: ${t.stackTraceToString().take(1500)}\n")
        }
    }
}
