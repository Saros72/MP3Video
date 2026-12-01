package app.mp3video

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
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
import java.io.File
import com.arthenica.ffmpegkit.FFmpegKitConfig
import java.util.concurrent.atomic.AtomicBoolean

// Jednoduchý příkazový řádek FFmpeg s pracovní složkou vybranou přes SAF.
class TestActivity : ComponentActivity() {

    private lateinit var cmd: EditText
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var runBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var folderBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var folderView: TextView

    private var selectedFolderUri: Uri? = null

    private val prefs by lazy {
        getSharedPreferences("ffmpeg_cli_settings", MODE_PRIVATE)
    }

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
                } catch (t: Throwable) {
                    append(getString(R.string.cli_folder_perm_error, t.message ?: "") + "\n\n")
                }
            }
        }

    private val handler = Handler(Looper.getMainLooper())
    private val syncScheduled = AtomicBoolean(false)
    private var shown = 0L   // kolik znaků logu ze služby už je na obrazovce

    override fun onCreate(savedInstanceState: Bundle?) {
        enableDarkEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        restoreWorkingFolder()
        // Zbytky po výstupu, který nebyl dokončen (např. když Android aplikaci zabil)
        if (!JobState.active) {
            cacheDir.listFiles { f -> f.name.startsWith("cli_out.") }?.forEach { it.delete() }
        }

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
            text = getString(R.string.cli_hint)
            textSize = 12f
            setTextColor(Theme.TEXT_MUTED)
            setTextIsSelectable(true)
        }, rowParams(6))

        folderBtn = appButton(getString(R.string.cli_grant_access), false) {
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
            RenderService.cancel()
        }
        clearBtn = appButton(getString(R.string.cli_clear), false, 14f) {
            logView.text = ""
            JobState.clearLog()
            shown = JobState.logTotal()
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
            getString(R.string.cli_folder_none)
        } else {
            val path = try {
                folderPath(uri)
            } catch (_: Throwable) {
                null
            } ?: uri.lastPathSegment ?: ""
            getString(R.string.cli_folder_current, path)
        }
    }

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

    // Log a stav běžící úlohy se berou ze služby; po návratu do obrazovky se doplní to, co mezitím vzniklo
    override fun onResume() {
        super.onResume()
        JobState.listener = { scheduleSync() }
        sync()
    }

    override fun onPause() {
        JobState.listener = null
        handler.removeCallbacksAndMessages(null)
        syncScheduled.set(false)
        super.onPause()
    }

    private fun scheduleSync() {
        if (syncScheduled.compareAndSet(false, true)) {
            handler.postDelayed({
                syncScheduled.set(false)
                sync()
            }, 100)
        }
    }

    private fun sync() {
        if (JobState.kind == JobState.Kind.CLI) {
            val (text, total) = JobState.logSince(shown)
            shown = total
            if (text.isNotEmpty()) append(text)
            setRunning(JobState.active)
        } else {
            setRunning(false)
        }
    }

    private fun append(s: String) {
        logView.append(s)
        if (logView.length() > 60000) {
            logView.text = logView.text.takeLast(40000)
        }
        updateClearButton()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private data class WorkingTree(
        val treeUri: Uri,
        val rootDocumentId: String,
        val rootPath: String
    )

    // Skutečná cesta vybrané složky, např. /storage/emulated/0/Download/mp4
    private fun folderPath(treeUri: Uri): String? {
        val id = DocumentsContract.getTreeDocumentId(treeUri)
        val separator = id.indexOf(':')
        if (separator <= 0) return null

        val volume = id.substring(0, separator)
        val relative = id.substring(separator + 1).trim('/')
        val base = if (volume == "primary") {
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            "/storage/$volume"
        }
        return if (relative.isEmpty()) base else "$base/$relative"
    }

    private fun getWorkingTree(): WorkingTree? {
        val treeUri = selectedFolderUri ?: return null
        val rootPath = folderPath(treeUri)
            ?: throw IllegalStateException(getString(R.string.cli_folder_unknown))
        return WorkingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri), rootPath)
    }

    private fun toRelativePath(path: String, rootPath: String): String? {
        val normalizedPath = path.trimEnd('/')
        return if (normalizedPath.startsWith("/")) {
            val rootPrefix = rootPath.trimEnd('/') + "/"
            when {
                normalizedPath == rootPath -> ""
                normalizedPath.startsWith(rootPrefix) ->
                    normalizedPath.removePrefix(rootPrefix)
                else -> null
            }
        } else {
            normalizedPath
        }
    }

    /*
     * Převede vstupy -i na SAF parametry FFmpegKitu.
     * Relativní názvy se hledají od kořene vybrané pracovní složky.
     */
    private fun convertInputPaths(command: String): String {
        val tree = getWorkingTree() ?: return command
        val inputPattern = Regex("""(?i)(?<!\S)(-i\s+)("[^"]+"|'[^']+'|[^\s]+)""")

        return inputPattern.replace(command) { match ->
            val rawArgument = match.groupValues[2]
            val path = rawArgument.removeSurrounding("\"").removeSurrounding("'")

            if (path.contains("://") || path.startsWith("pipe:") ||
                path.startsWith("data:") || path == "-" || path.startsWith("saf:")
            ) {
                match.value
            } else {
                val relativePath = toRelativePath(path, tree.rootPath)
                    ?: return@replace match.value

                if (relativePath.isEmpty()) {
                    throw IllegalArgumentException(getString(R.string.cli_input_outside))
                }

                val documentUri = findDocumentUri(
                    tree.treeUri,
                    tree.rootDocumentId,
                    relativePath
                ) ?: throw IllegalArgumentException(
                    getString(R.string.cli_input_missing, path)
                )

                val safParameter = FFmpegKitConfig.getSafParameterForRead(
                    applicationContext,
                    documentUri
                )
                if (safParameter.isNullOrBlank()) {
                    throw IllegalStateException(getString(R.string.cli_saf_failed, path))
                }

                match.groupValues[1] + "\"$safParameter\""
            }
        }
    }

    /*
     * Výstup se renderuje do mezipaměti aplikace, kde ffmpeg může soubor po dokončení znovu číst a přepisovat
     * (to potřebuje MP4 s -movflags +faststart), a po úspěšném dokončení se zkopíruje do pracovní složky.
     * Pokud název už existuje, použije se další volný: video.mp4, video (1).mp4, ...
     * Původní soubory se nikdy nepřepisují, ani když příkaz obsahuje -y.
     */
    private fun convertOutputPath(command: String): Pair<String, PendingOutput?> {
        val tree = getWorkingTree() ?: return command to null

        // Ve FFmpegu bývá výstup poslední argument příkazu.
        val outputPattern = Regex("""(\s+)("[^"]+"|'[^']+'|[^\s]+)\s*$""")
        val match = outputPattern.find(command) ?: return command to null

        val rawArgument = match.groupValues[2]
        val outputPath = rawArgument.removeSurrounding("\"").removeSurrounding("'")

        // Volby (např. -encoders), speciální výstupy a už převedené adresy necháme beze změny.
        // Výstup musí mít příponu a příkaz musí obsahovat vstup (-i).
        val hasExtension = Regex("""\.[A-Za-z0-9]{2,5}$""").containsMatchIn(outputPath)
        val hasInput = Regex("""(?<!\S)-i\s""").containsMatchIn(command)
        if (outputPath.startsWith("-") || outputPath.contains("://") ||
            outputPath.startsWith("pipe:") || outputPath.startsWith("saf:") ||
            outputPath.contains("%") || !hasExtension || !hasInput
        ) {
            return command to null
        }

        val relativePath = toRelativePath(outputPath, tree.rootPath)
            ?: return command to null

        val parts = relativePath.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == "." || it == ".." }) {
            throw IllegalArgumentException(getString(R.string.cli_output_invalid, outputPath))
        }

        val fileName = parts.last()
        val parentRelativePath = parts.dropLast(1).joinToString("/")

        val parentUri = if (parentRelativePath.isEmpty()) {
            DocumentsContract.buildDocumentUriUsingTree(tree.treeUri, tree.rootDocumentId)
        } else {
            findDocumentUri(tree.treeUri, tree.rootDocumentId, parentRelativePath)
                ?: throw IllegalArgumentException(
                    getString(R.string.cli_output_dir_missing, parentRelativePath)
                )
        }

        if (!isDirectory(parentUri)) {
            throw IllegalArgumentException(getString(R.string.cli_output_not_dir, parentRelativePath))
        }

        // Přípona zůstává, podle ní ffmpeg vybere formát
        val temp = File(cacheDir, "cli_out." + fileName.substringAfterLast('.'))
        temp.delete()

        val replacement = match.groupValues[1] + "\"${temp.absolutePath}\""
        val convertedCommand = command.replaceRange(match.range, replacement)
        return convertedCommand to PendingOutput(temp, tree.treeUri, parentUri, fileName)
    }

    private fun isDirectory(documentUri: Uri): Boolean {
        val projection = arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE)
        contentResolver.query(documentUri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                return cursor.getString(column) == DocumentsContract.Document.MIME_TYPE_DIR
            }
        }
        return false
    }

    // Projde podsložky SAF stromu a vrátí URI požadovaného souboru nebo složky.
    private fun findDocumentUri(
        treeUri: Uri,
        rootDocumentId: String,
        relativePath: String
    ): Uri? {
        val parts = relativePath.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == "." || it == ".." }) return null

        var parentDocumentId = rootDocumentId
        var foundUri: Uri? = null

        for ((index, part) in parts.withIndex()) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                parentDocumentId
            )
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            var nextDocumentId: String? = null
            var nextMimeType: String? = null

            contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID
                )
                val nameColumn = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                )
                val mimeColumn = cursor.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )

                while (cursor.moveToNext()) {
                    if (cursor.getString(nameColumn) == part) {
                        nextDocumentId = cursor.getString(idColumn)
                        nextMimeType = cursor.getString(mimeColumn)
                        break
                    }
                }
            }

            val documentId = nextDocumentId ?: return null
            if (index < parts.lastIndex &&
                nextMimeType != DocumentsContract.Document.MIME_TYPE_DIR
            ) {
                return null
            }

            parentDocumentId = documentId
            foundUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        }

        return foundUri
    }

    private fun run() {
        val rawCommand = cmd.text.toString().trim()
        if (rawCommand.isEmpty()) return
        if (JobState.active) {
            append(getString(R.string.job_busy) + "\n\n")
            return
        }

        var created: PendingOutput? = null
        val command = try {
            val inputConverted = convertInputPaths(rawCommand)
            val (outputConverted, output) = convertOutputPath(inputConverted)
            created = output
            outputConverted
        } catch (t: Throwable) {
            append(getString(R.string.cli_prepare_error, t.message ?: "") + "\n\n")
            return
        }
        val out = created

        if (!JobState.begin(JobState.Kind.CLI)) {
            append(getString(R.string.job_busy) + "\n\n")
            return
        }
        shown = JobState.logTotal()
        askNotificationPermissionOnce(this)

        JobState.appendLog("> ffmpeg $rawCommand\n", notify = false)
        if (command != rawCommand) {
            JobState.appendLog(getString(R.string.cli_modified_command, command) + "\n", notify = false)
        }
        JobState.appendLog("\n", notify = false)
        setRunning(true)

        // Služba ffmpeg spustí, po dokončení zkopíruje výstup do pracovní složky a smaže dočasný soubor
        RenderService.start(
            this,
            RenderJob(
                kind = JobState.Kind.CLI,
                title = getString(R.string.menu_cli),
                command = command,
                durationSec = 0.0,
                target = TestActivity::class.java,
                tempFile = out?.temp,
                runningText = getString(R.string.cli_running),
                cancelText = getString(R.string.cli_cancelled),
                failText = { ctx, rc, _ -> ctx.getString(R.string.cli_error, rc.toString()) },
                save = { ctx ->
                    val done = ctx.getString(R.string.cli_done)
                    if (out == null) {
                        SaveResult(done)
                    } else {
                        SaveResult(done + " – " + ctx.getString(R.string.cli_saved, saveToFolder(ctx, out)))
                    }
                }
            )
        )
        scheduleSync()
    }
}
