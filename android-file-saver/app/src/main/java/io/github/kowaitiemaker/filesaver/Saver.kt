package io.github.kowaitiemaker.filesaver

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A file that was written to storage. [uri] can be handed to other apps to open it. */
class SavedFile(val uri: Uri, val name: String, val mime: String)

/** The sending app's file could not be read (as opposed to our side failing to write). */
class ReadFailed(cause: Throwable) : Exception(cause)

object Saver {

    /** Copies [item] into [destination]. Calls [onProgress] with the bytes written so far. Runs on a background thread. */
    fun save(context: Context, destination: Destination, item: IncomingItem, onProgress: (Long) -> Unit): SavedFile {
        val input = try {
            item.openInput(context)
        } catch (e: Exception) {
            throw ReadFailed(e)
        }
        input.use {
            val mime = FileNames.mimeOf(item.name)
            return when (destination) {
                Destination.Downloads ->
                    if (Build.VERSION.SDK_INT >= 29) toDownloads(context, item.name, mime, it, onProgress)
                    else toLegacyDownloads(context, item.name, mime, it, onProgress)
                is Destination.Folder -> toFolder(context, destination.treeUri, item.name, mime, it, onProgress)
            }
        }
    }

    /** Android 10+: the Download folder through MediaStore, which needs no permission and renames duplicates. */
    @RequiresApi(29)
    private fun toDownloads(context: Context, name: String, mime: String, input: InputStream, onProgress: (Long) -> Unit): SavedFile {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("Could not create the file in Download")
        try {
            write(resolver, uri, input, onProgress)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return SavedFile(uri, displayName(resolver, uri) ?: name, mime)
    }

    /** Android 8 and 9: write the file directly (needs the storage permission). */
    @Suppress("DEPRECATION")
    private fun toLegacyDownloads(context: Context, name: String, mime: String, input: InputStream, onProgress: (Long) -> Unit): SavedFile {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create $dir")
        val file = uniqueFile(dir, name)
        try {
            FileOutputStream(file).use { copy(input, it, onProgress) }
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
        MediaScannerConnection.scanFile(context.applicationContext, arrayOf(file.absolutePath), arrayOf(mime), null)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        return SavedFile(uri, file.name, mime)
    }

    /** A folder the user chose. The storage provider adds " (1)" when the name is taken. */
    private fun toFolder(context: Context, tree: Uri, name: String, mime: String, input: InputStream, onProgress: (Long) -> Unit): SavedFile {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val uri = DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException("Could not create the file in the chosen folder")
        try {
            write(resolver, uri, input, onProgress)
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw t
        }
        return SavedFile(uri, displayName(resolver, uri) ?: name, mime)
    }

    private fun write(resolver: ContentResolver, uri: Uri, input: InputStream, onProgress: (Long) -> Unit) {
        val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Could not open $uri for writing")
        output.use { copy(input, it, onProgress) }
    }

    private fun copy(input: InputStream, output: OutputStream, onProgress: (Long) -> Unit) {
        val buffer = ByteArray(128 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            total += read
            onProgress(total)
        }
        output.flush()
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    /** "name.ext", or "name (1).ext", "name (2).ext"... when taken. */
    private fun uniqueFile(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val ext = FileNames.extension(name)
        val base = FileNames.baseName(name)
        val suffix = if (ext.isEmpty()) "" else ".$ext"
        for (i in 1..9999) {
            val candidate = File(dir, "$base ($i)$suffix")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "$base (${System.currentTimeMillis()})$suffix")
    }
}
