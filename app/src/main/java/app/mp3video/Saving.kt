package app.mp3video

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

// Ukládání hotových souborů. Volá je služba, takže nic tu nesmí záviset na aktivitě.

// Zkopíruje video do Movies/Mp3Video a vrátí jeho adresu
fun saveVideoToMovies(context: Context, file: File, displayName: String): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Mp3Video")
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IllegalStateException(context.getString(R.string.err_create_file))
    resolver.openOutputStream(uri)!!.use { target ->
        file.inputStream().use { it.copyTo(target) }
    }
    return uri
}

// Výstup příkazového řádku, který čeká v mezipaměti na zkopírování do pracovní složky
class PendingOutput(val temp: File, val treeUri: Uri, val parentUri: Uri, val fileName: String)

// Zkopíruje hotový soubor z mezipaměti do pracovní složky a vrátí výsledný název.
// Existující soubory se nepřepisují: video.mp4, video (1).mp4, ...
fun saveToFolder(context: Context, out: PendingOutput): String {
    if (!out.temp.exists() || out.temp.length() == 0L) {
        throw IllegalStateException(context.getString(R.string.cli_output_empty))
    }
    val resolver = context.contentResolver
    val name = findAvailableFileName(context, out.treeUri, out.parentUri, out.fileName)
    val uri = DocumentsContract.createDocument(resolver, out.parentUri, mimeTypeFor(name), name)
        ?: throw IllegalStateException(context.getString(R.string.cli_create_failed, name))

    try {
        resolver.openOutputStream(uri, "wt")!!.use { target ->
            out.temp.inputStream().use { it.copyTo(target) }
        }
    } catch (t: Throwable) {
        try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (_: Throwable) {
        }
        throw t
    }
    return name
}

private fun findAvailableFileName(
    context: Context,
    treeUri: Uri,
    parentUri: Uri,
    requestedName: String
): String {
    val existingNames = mutableSetOf<String>()
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
        treeUri,
        DocumentsContract.getDocumentId(parentUri)
    )
    val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)

    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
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

private fun mimeTypeFor(fileName: String): String {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: "application/octet-stream"
}
