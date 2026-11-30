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
import android.webkit.MimeTypeMap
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
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback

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

    private var sessionId = -1L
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

    // Výstup se renderuje do mezipaměti aplikace a po úspěšném dokončení se zkopíruje do pracovní složky
    private class PendingOutput(val temp: File, val parentUri: Uri, val fileName: String)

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
        return convertedCommand to PendingOutput(temp, parentUri, fileName)
    }

    // Zkopíruje hotový soubor z mezipaměti do pracovní složky a vrátí výsledný název
    private fun saveToWorkingFolder(out: PendingOutput): String {
        if (!out.temp.exists() || out.temp.length() == 0L) {
            throw IllegalStateException(getString(R.string.cli_output_empty))
        }
        val name = findAvailableFileName(out.parentUri, out.fileName)
        val uri = DocumentsContract.createDocument(
            contentResolver,
            out.parentUri,
            getMimeType(name),
            name
        ) ?: throw IllegalStateException(getString(R.string.cli_create_failed, name))

        try {
            contentResolver.openOutputStream(uri, "wt")!!.use { target ->
                out.temp.inputStream().use { it.copyTo(target) }
            }
        } catch (t: Throwable) {
            try {
                DocumentsContract.deleteDocument(contentResolver, uri)
            } catch (_: Throwable) {
            }
            throw t
        }
        return name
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

    private fun findAvailableFileName(parentUri: Uri, requestedName: String): String {
        val existingNames = mutableSetOf<String>()
        val parentDocumentId = DocumentsContract.getDocumentId(parentUri)
        val treeUri = selectedFolderUri
            ?: throw IllegalStateException(getString(R.string.cli_no_folder))

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            parentDocumentId
        )
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)

        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            while (cursor.moveToNext()) {
                existingNames.add(cursor.getString(nameColumn))
            }
        }

        if (requestedName !in existingNames) return requestedName

        val dot = requestedName.lastIndexOf('.')
        val base = if (dot > 0) requestedName.substring(0, dot) else requestedName
        val extension = if (dot > 0) requestedName.substring(dot) else ""

        var index = 1
        while (true) {
            val candidate = "$base ($index)$extension"
            if (candidate !in existingNames) return candidate
            index++
        }
    }

    private fun getMimeType(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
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

        setRunning(true)

        var pending: PendingOutput? = null
        val command = try {
            val inputConverted = convertInputPaths(rawCommand)
            val (outputConverted, created) = convertOutputPath(inputConverted)
            pending = created
            outputConverted
        } catch (t: Throwable) {
            setRunning(false)
            append(getString(R.string.cli_prepare_error, t.message ?: "") + "\n\n")
            return
        }

        append("> ffmpeg $rawCommand\n")
        if (command != rawCommand) {
            append(getString(R.string.cli_modified_command, command) + "\n")
        }
        val out = pending
        append("\n")

        try {
            val session = FFmpegKit.executeAsync(
                command,
                FFmpegSessionCompleteCallback { s ->
                    val rc = s.returnCode
                    var savedName: String? = null
                    var saveError: String? = null
                    if (ReturnCode.isSuccess(rc) && out != null) {
                        try {
                            savedName = saveToWorkingFolder(out)
                        } catch (t: Throwable) {
                            saveError = t.message ?: t.toString()
                        }
                    }
                    out?.temp?.delete()

                    val message = when {
                        saveError != null ->
                            "\n" + getString(R.string.cli_save_error, saveError) + "\n\n"
                        ReturnCode.isSuccess(rc) ->
                            "\n${getString(R.string.cli_done)}" +
                                (if (savedName != null) " – " +
                                    getString(R.string.cli_saved, savedName) else "") + "\n\n"
                        ReturnCode.isCancel(rc) ->
                            "\n${getString(R.string.cli_cancelled)}\n\n"
                        else ->
                            "\n${getString(R.string.cli_error, rc.toString())}\n\n"
                    }
                    runOnUiThread {
                        flush()
                        setRunning(false)
                        append(message)
                    }
                },
                LogCallback { l -> queue(l.message) },
                StatisticsCallback { }
            )
            sessionId = session.sessionId
        } catch (t: Throwable) {
            out?.temp?.delete()
            setRunning(false)
            append(
                getString(R.string.cli_exception, t.stackTraceToString().take(1500)) + "\n"
            )
        }
    }
}
