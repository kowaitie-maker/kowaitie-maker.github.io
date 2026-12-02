package io.github.kowaitiemaker.filesaver

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract

/** Where files get saved. */
sealed interface Destination {
    /** The phone's Download folder (the default). */
    data object Downloads : Destination

    /** A folder the user picked once; the app keeps permission to write there. */
    data class Folder(val treeUri: Uri) : Destination
}

object Destinations {

    private const val PREFS = "settings"
    private const val KEY_FOLDER = "folder_tree_uri"
    private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The chosen folder, or Downloads when none was chosen or its permission is gone. */
    fun current(context: Context): Destination {
        val saved = prefs(context).getString(KEY_FOLDER, null) ?: return Destination.Downloads
        val uri = Uri.parse(saved)
        val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        return if (granted) Destination.Folder(uri) else Destination.Downloads
    }

    /** Remembers [tree] (from the folder picker) for every later save. Throws SecurityException if it cannot be kept. */
    fun chooseFolder(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, READ_WRITE)
        val old = prefs(context).getString(KEY_FOLDER, null)
        prefs(context).edit().putString(KEY_FOLDER, tree.toString()).apply()
        if (old != null && old != tree.toString()) release(context, Uri.parse(old))
    }

    fun useDownloads(context: Context) {
        prefs(context).getString(KEY_FOLDER, null)?.let { release(context, Uri.parse(it)) }
        prefs(context).edit().remove(KEY_FOLDER).apply()
    }

    private fun release(context: Context, uri: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, READ_WRITE) }
    }

    /** The folder's document uri, for opening the picker there or showing it in a file manager. */
    fun folderDocument(destination: Destination.Folder): Uri? = runCatching {
        DocumentsContract.buildDocumentUriUsingTree(destination.treeUri, DocumentsContract.getTreeDocumentId(destination.treeUri))
    }.getOrNull()

    /** A name to show for the destination, and a second line with its path (may be empty). */
    fun describe(context: Context, destination: Destination): Pair<String, String> = when (destination) {
        Destination.Downloads -> context.getString(R.string.dest_downloads) to isolate("Download")
        is Destination.Folder -> describeFolder(context, destination)
    }

    private fun describeFolder(context: Context, folder: Destination.Folder): Pair<String, String> {
        val tree = folder.treeUri
        val docId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull().orEmpty()
        var title: String? = null
        runCatching {
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
            context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) title = it.getString(0) }
        }
        var detail = ""
        if (tree.authority == EXTERNAL_STORAGE && docId.contains(':')) {
            // Ids look like "primary:Documents/Saved" (phone storage) or "1A2B-3C4D:Saved" (memory card).
            val volume = docId.substringBefore(':')
            val path = docId.substringAfter(':')
            val root = context.getString(if (volume == "primary") R.string.internal_storage else R.string.sd_card)
            detail = when {
                path.isEmpty() -> root
                volume == "primary" -> isolate(path)
                else -> "$root · ${isolate(path)}"
            }
            if (path.isEmpty()) title = root
            if (title.isNullOrBlank()) title = path.substringAfterLast('/')
        }
        return (title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.dest_folder)) to detail
    }

    /** Keeps a Latin path like "Documents/Saved" in reading order inside Arabic text. */
    private fun isolate(path: String) = "⁦$path⁩"
}
