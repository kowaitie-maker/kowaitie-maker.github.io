package io.github.kowaitiemaker.filesaver

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import java.util.Locale

/** A rough kind of file, for the colored badge and the label under the name. */
enum class FileKind(@StringRes val label: Int, @ColorInt val color: Int) {
    IMAGE(R.string.kind_image, 0xFF8E24AA.toInt()),
    VIDEO(R.string.kind_video, 0xFFD81B60.toInt()),
    AUDIO(R.string.kind_audio, 0xFFEF6C00.toInt()),
    PDF(R.string.kind_pdf, 0xFFE53935.toInt()),
    DOCUMENT(R.string.kind_document, 0xFF1E88E5.toInt()),
    SHEET(R.string.kind_sheet, 0xFF43A047.toInt()),
    SLIDES(R.string.kind_slides, 0xFFF4511E.toInt()),
    ARCHIVE(R.string.kind_archive, 0xFF6D4C41.toInt()),
    APP(R.string.kind_app, 0xFF2E7D32.toInt()),
    TEXT(R.string.kind_text, 0xFF546E7A.toInt()),
    OTHER(R.string.kind_other, 0xFF757575.toInt());

    companion object {
        private val archives = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz")
        private val sheets = setOf("xls", "xlsx", "csv", "ods", "numbers")
        private val slides = setOf("ppt", "pptx", "odp", "key")
        private val documents = setOf("doc", "docx", "odt", "rtf", "pages", "epub")
        private val texts = setOf("txt", "md", "json", "xml", "html", "htm", "log", "vcf")

        fun of(name: String, mimeType: String?): FileKind {
            val mime = (mimeType ?: FileNames.mimeOf(name)).lowercase(Locale.ROOT)
            val ext = FileNames.extension(name).lowercase(Locale.ROOT)
            return when {
                mime.startsWith("image/") -> IMAGE
                mime.startsWith("video/") -> VIDEO
                mime.startsWith("audio/") -> AUDIO
                ext == "pdf" || mime == "application/pdf" -> PDF
                ext == "apk" || mime == "application/vnd.android.package-archive" -> APP
                ext in archives -> ARCHIVE
                ext in sheets -> SHEET
                ext in slides -> SLIDES
                ext in documents -> DOCUMENT
                ext in texts || mime.startsWith("text/") -> TEXT
                else -> OTHER
            }
        }
    }
}

object Texts {
    /** "ملف واحد", "ملفان", "3 ملفات", "11 ملفًا", "100 ملف": Arabic number agreement, whatever the phone's language. */
    fun files(context: Context, n: Int): String = when {
        n == 1 -> context.getString(R.string.files_1)
        n == 2 -> context.getString(R.string.files_2)
        n % 100 in 3..10 -> context.getString(R.string.files_few, n)
        n % 100 in 11..99 -> context.getString(R.string.files_many, n)
        else -> context.getString(R.string.files_other, n)
    }

    /** "2.3 MB", kept in reading order inside Arabic text (otherwise it shows as "MB 2.3"). */
    fun size(context: Context, bytes: Long): String = "⁦${Formatter.formatShortFileSize(context, bytes)}⁩"
}
