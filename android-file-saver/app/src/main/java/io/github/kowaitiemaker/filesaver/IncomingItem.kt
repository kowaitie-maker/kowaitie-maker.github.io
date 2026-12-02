package io.github.kowaitiemaker.filesaver

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** One thing another app handed over: a file (by uri) or a piece of shared text. */
class IncomingItem(
    val uri: Uri?,
    private val text: String?,
    /** The name the file arrived with, already cleaned and with an extension when one could be found. */
    val originalName: String,
    /** Size in bytes, or -1 when the sending app does not say. */
    val size: Long,
    val mimeType: String?,
) {
    /** The name to save under; the user may change it for a single file. */
    var name: String = originalName

    val isFileUri: Boolean get() = uri?.scheme == ContentResolver.SCHEME_FILE

    fun openInput(context: Context): InputStream =
        if (uri != null) {
            context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
        } else {
            ByteArrayInputStream(text.orEmpty().toByteArray(Charsets.UTF_8))
        }
}

/** Reads what was shared or opened from an incoming intent. */
object IncomingReader {

    private val singleLink = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

    fun read(context: Context, intent: Intent): List<IncomingItem> {
        val uris = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> uris += streams(intent)
            else -> intent.data?.let { uris += it }
        }
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
        }

        if (uris.isNotEmpty()) {
            // The intent's type describes the file only when a single one was sent.
            val type = intent.type?.takeIf { uris.size == 1 && !it.contains('*') }
            return uris.map { describe(context, it, type) }
        }

        val text = sharedText(intent) ?: return emptyList()
        val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()?.takeIf { it.isNotBlank() }
        val prefix = context.getString(if (singleLink.matches(text.trim())) R.string.link_prefix else R.string.text_prefix)
        val name = FileNames.complete(subject, "text/plain") { "$prefix ${FileNames.timestamp()}" }
        return listOf(IncomingItem(null, text, name, text.toByteArray(Charsets.UTF_8).size.toLong(), "text/plain"))
    }

    private fun streams(intent: Intent): List<Uri> {
        val out = ArrayList<Uri>()
        runCatching { IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }
            .getOrNull()?.let { out += it }
        runCatching { IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }
            .getOrNull()?.let { list -> out += list.filterNotNull() }
        if (out.isEmpty()) {
            // A few apps put the stream in an unusual form (a string, or a list for a single file).
            @Suppress("DEPRECATION")
            val raw = runCatching { intent.extras?.get(Intent.EXTRA_STREAM) }.getOrNull()
            val entries: List<Any?> = if (raw is Iterable<*>) raw.toList() else listOf(raw)
            for (entry in entries) {
                when (entry) {
                    is Uri -> out.add(entry)
                    is String -> if (entry.isNotBlank()) out.add(Uri.parse(entry))
                }
            }
        }
        return out
    }

    private fun sharedText(intent: Intent): String? {
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return null
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
        val clip = intent.clipData ?: return null
        val parts = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).text?.toString() }.filter { it.isNotEmpty() }
        return parts.joinToString("\n").takeIf { it.isNotEmpty() }
    }

    private fun describe(context: Context, uri: Uri, intentType: String?): IncomingItem {
        val resolver = context.contentResolver
        var name: String? = null
        var size = -1L
        when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                    }
                }
            }
            ContentResolver.SCHEME_FILE -> uri.path?.let { File(it) }?.let { file ->
                name = file.name
                if (file.isFile) size = file.length()
            }
        }
        if (name.isNullOrBlank()) name = uri.lastPathSegment?.substringAfterLast('/')
        val mime = runCatching { resolver.getType(uri) }.getOrNull()?.takeIf { it.isNotBlank() } ?: intentType
        val prefix = context.getString(R.string.file_prefix)
        val finalName = FileNames.complete(name, mime) { "$prefix ${FileNames.timestamp()}" }
        return IncomingItem(uri, null, finalName, size, mime)
    }
}
