package io.github.kowaitiemaker.filesaver

import android.webkit.MimeTypeMap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** File name helpers: cleaning, extensions and MIME types. */
object FileNames {

    private const val OCTET_STREAM = "application/octet-stream"

    /** Storage on Android allows 255 bytes per name; leave room for " (12)" that may be added for duplicates. */
    private const val MAX_BYTES = 180

    private val illegal = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val spaces = Regex("\\s+")

    /** "report.PDF" -> "PDF"; "" when the name has no real extension. */
    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        val ext = name.substring(dot + 1)
        return if (ext.length <= 10 && ext.none { it.isWhitespace() }) ext else ""
    }

    /** The name without its extension. */
    fun baseName(name: String): String {
        val ext = extension(name)
        return if (ext.isEmpty()) name else name.substring(0, name.length - ext.length - 1)
    }

    /** Replaces characters that file systems refuse and trims dots and spaces at the ends. */
    fun clean(raw: String): String =
        raw.replace(illegal, "_").replace(spaces, " ").trim().trim('.').trim()

    /** The MIME type that matches the name's extension, so storage keeps the name exactly as given. */
    fun mimeOf(name: String): String {
        val ext = extension(name).lowercase(Locale.ROOT)
        if (ext.isEmpty()) return OCTET_STREAM
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: OCTET_STREAM
    }

    /**
     * Turns whatever name a sharing app gave (maybe none) into a safe file name,
     * adding an extension from the MIME type when the name has none.
     */
    fun complete(raw: String?, mimeType: String?, fallback: () -> String): String {
        var name = clean(raw.orEmpty())
        if (name.isEmpty()) name = clean(fallback())
        if (extension(name).isEmpty() && mimeType != null && mimeType != OCTET_STREAM) {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType.lowercase(Locale.ROOT))
            if (!ext.isNullOrEmpty()) name = "$name.$ext"
        }
        return fit(name)
    }

    /**
     * The name the user typed, keeping the original extension (it is shown separately and is not editable).
     * An empty entry keeps the original name.
     */
    fun rename(typed: String, original: String): String {
        val base = clean(typed)
        if (base.isEmpty()) return original
        val ext = extension(original)
        return fit(if (ext.isEmpty()) base else "$base.$ext")
    }

    /** Shortens a long name to [MAX_BYTES] UTF-8 bytes without losing its extension. */
    fun fit(name: String): String {
        if (name.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) return name
        val ext = extension(name)
        val suffix = if (ext.isEmpty()) "" else ".$ext"
        var base = name.substring(0, name.length - suffix.length)
        while (base.isNotEmpty() && (base + suffix).toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            base = base.substring(0, base.length - 1)
            if (base.isNotEmpty() && Character.isHighSurrogate(base.last())) base = base.substring(0, base.length - 1)
        }
        return base.trimEnd() + suffix
    }

    /** "2026-12-02 14.30.05", for things that arrive without a name. */
    fun timestamp(): String = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
}
