package io.github.kowaitiemaker.filesaver

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Log
import android.util.Size
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.FileNotFoundException
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * The sheet that opens from "Share" or "Open with": shows what arrived, where it will go, and saves it.
 */
class SaveActivity : AppCompatActivity() {

    private lateinit var scrim: View
    private lateinit var sheet: View
    private lateinit var header: View
    private lateinit var subtitle: TextView
    private lateinit var closeButton: View
    private lateinit var form: View
    private lateinit var filesList: LinearLayout
    private lateinit var nameLayout: TextInputLayout
    private lateinit var nameInput: TextInputEditText
    private lateinit var destinationLabel: View
    private lateinit var destinationCard: View
    private lateinit var destName: TextView
    private lateinit var destDetail: TextView
    private lateinit var progressBox: View
    private lateinit var progressText: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var errorText: TextView
    private lateinit var cancelButton: MaterialButton
    private lateinit var saveButton: MaterialButton
    private lateinit var done: View
    private lateinit var doneName: TextView
    private lateinit var doneDetail: TextView
    private lateinit var doneError: TextView
    private lateinit var openButton: MaterialButton
    private lateinit var openOtherButton: MaterialButton

    private val main = Handler(Looper.getMainLooper())
    private val thumbnails: ExecutorService = Executors.newSingleThreadExecutor()

    /** Null while the incoming files are still being looked at. */
    private var items: List<IncomingItem>? = null
    private var destination: Destination = Destination.Downloads
    private var saved: List<SavedFile> = emptyList()
    private var saving = false
    private var closing = false
    private var shown = false
    private val showSheet = Runnable { animateIn() }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                Destinations.chooseFolder(this, uri)
                errorText.isVisible = false
            } catch (e: SecurityException) {
                showError(getString(R.string.err_folder_permission))
            }
            refreshDestination()
        }
    }

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.isNotEmpty() && result.values.all { it }) save() else showError(getString(R.string.err_permission_denied))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_save)
        bindViews()
        applyInsets()

        val maxWidth = dp(560f).toInt()
        if (resources.displayMetrics.widthPixels > maxWidth) sheet.updateLayoutParams<ViewGroup.LayoutParams> { width = maxWidth }

        scrim.setOnClickListener { close() }
        closeButton.setOnClickListener { close() }
        cancelButton.setOnClickListener { close() }
        findViewById<View>(R.id.finish).setOnClickListener { close() }
        openButton.setOnClickListener { if (saved.size == 1) openSaved(saved[0]) else openFolder() }
        openOtherButton.setOnClickListener { openIncomingElsewhere() }
        destinationCard.setOnClickListener {
            if (!saving) pickFolder.launch((destination as? Destination.Folder)?.let(Destinations::folderDocument))
        }
        saveButton.setOnClickListener { save() }
        nameInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                save()
                true
            } else {
                false
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (saving) toast(R.string.wait_saving) else close()
            }
        })

        refreshDestination()
        saveButton.isEnabled = false
        subtitle.setText(R.string.loading)

        // Looking at the files asks the sending app about each one, so do it off the main thread.
        // The sheet slides in once they are listed, or after a short wait if that takes long.
        val incoming = intent
        val appContext = applicationContext
        thread(name = "read-incoming") {
            // Opened from "Open with": if the phone was told to "always" use this app for this type,
            // undo that so the next tap goes to the phone's own player or viewer again.
            if (openedToView()) OpenWith.clearDefaults(appContext)
            val list = runCatching { IncomingReader.read(appContext, incoming) }
                .onFailure { Log.w(TAG, "Could not read the incoming intent", it) }
                .getOrDefault(emptyList())
            main.post {
                if (isDestroyed) return@post
                showItems(list)
                animateIn()
            }
        }
        main.postDelayed(showSheet, 250)
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacks(showSheet)
        thumbnails.shutdownNow()
    }

    private fun bindViews() {
        scrim = findViewById(R.id.scrim)
        sheet = findViewById(R.id.sheet)
        header = findViewById(R.id.header)
        subtitle = findViewById(R.id.subtitle)
        closeButton = findViewById(R.id.close)
        form = findViewById(R.id.form)
        filesList = findViewById(R.id.files)
        nameLayout = findViewById(R.id.name_layout)
        nameInput = findViewById(R.id.name_input)
        destinationLabel = findViewById(R.id.destination_label)
        destinationCard = findViewById(R.id.destination)
        destName = findViewById(R.id.dest_name)
        destDetail = findViewById(R.id.dest_detail)
        progressBox = findViewById(R.id.progress_box)
        progressText = findViewById(R.id.progress_text)
        progress = findViewById(R.id.progress)
        errorText = findViewById(R.id.error)
        cancelButton = findViewById(R.id.cancel)
        saveButton = findViewById(R.id.save)
        done = findViewById(R.id.done)
        doneName = findViewById(R.id.done_name)
        doneDetail = findViewById(R.id.done_detail)
        doneError = findViewById(R.id.done_error)
        openButton = findViewById(R.id.open)
        openOtherButton = findViewById(R.id.open_other)
    }

    private fun openedToView() = intent.action == Intent.ACTION_VIEW

    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        val padLeft = sheet.paddingLeft
        val padRight = sheet.paddingRight
        val padBottom = sheet.paddingBottom
        val topGap = dp(24f).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            sheet.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = bars.top + topGap }
            sheet.updatePadding(
                left = padLeft + bars.left,
                right = padRight + bars.right,
                bottom = padBottom + max(bars.bottom, ime.bottom),
            )
            insets
        }
    }

    private fun animateIn() {
        main.removeCallbacks(showSheet)
        if (shown) return
        shown = true
        sheet.doOnPreDraw {
            sheet.translationY = sheet.height.toFloat()
            sheet.visibility = View.VISIBLE
            sheet.animate().translationY(0f).setDuration(260).setInterpolator(DecelerateInterpolator(2f)).start()
            scrim.animate().alpha(1f).setDuration(220).start()
        }
        // An invisible view does not redraw on its own, so ask for a layout pass to trigger the listener.
        sheet.requestLayout()
    }

    private fun close() {
        if (saving || closing) return
        closing = true
        hideKeyboard()
        scrim.animate().alpha(0f).setDuration(180).start()
        sheet.animate().translationY(sheet.height.toFloat()).setDuration(200)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction { finish() }
            .start()
    }

    // ---- What arrived ----

    private fun showItems(list: List<IncomingItem>) {
        items = list
        if (list.isEmpty()) {
            findViewById<TextView>(R.id.title).setText(R.string.nothing_title)
            subtitle.setText(R.string.nothing_detail)
            filesList.isVisible = false
            nameLayout.isVisible = false
            destinationLabel.isVisible = false
            destinationCard.isVisible = false
            saveButton.isVisible = false
            cancelButton.setText(R.string.close)
            return
        }

        val sizes = list.map { it.size }
        val count = Texts.files(this, list.size)
        subtitle.text = if (sizes.all { it >= 0 }) getString(R.string.count_and_size, count, Texts.size(this, sizes.sum())) else count

        filesList.removeAllViews()
        list.take(MAX_ROWS).forEach { filesList.addView(fileRow(it)) }
        if (list.size > MAX_ROWS) {
            val more = LayoutInflater.from(this).inflate(R.layout.item_more, filesList, false) as TextView
            more.text = getString(R.string.more_files, list.size - MAX_ROWS)
            filesList.addView(more)
        }

        if (list.size == 1) {
            val original = list[0].originalName
            val ext = FileNames.extension(original)
            // The extension stays fixed so a rename cannot break the file. LRM keeps ".pdf" from flipping in RTL.
            nameLayout.suffixText = if (ext.isEmpty()) null else "‎.$ext"
            if (nameInput.text.isNullOrEmpty()) nameInput.setText(FileNames.baseName(original))
            nameLayout.isVisible = true
        }
        // Opened with "Open with" (maybe by mistake): offer to open the file in another app instead.
        openOtherButton.isVisible = openedToView() && list.size == 1 && list[0].uri != null
        saveButton.isEnabled = true
    }

    private fun openIncomingElsewhere() {
        val item = items?.singleOrNull() ?: return
        val uri = item.uri ?: return
        val mime = item.mimeType ?: intent.type?.takeIf { !it.contains('*') } ?: FileNames.mimeOf(item.originalName)
        if (OpenWith.openElsewhere(this, uri, mime)) finish() else toast(R.string.err_no_app)
    }

    private fun fileRow(item: IncomingItem): View {
        val row = LayoutInflater.from(this).inflate(R.layout.item_file, filesList, false)
        val kind = FileKind.of(item.originalName, item.mimeType)
        row.findViewById<TextView>(R.id.badge).apply {
            text = FileNames.extension(item.originalName).uppercase(Locale.ROOT).take(4).ifEmpty { "•••" }
            background = GradientDrawable().apply {
                cornerRadius = dp(12f)
                setColor(kind.color)
            }
        }
        row.findViewById<TextView>(R.id.name).text = item.originalName
        row.findViewById<TextView>(R.id.meta).text =
            if (item.size >= 0) getString(R.string.kind_and_size, getString(kind.label), Texts.size(this, item.size))
            else getString(kind.label)
        if (kind == FileKind.IMAGE || kind == FileKind.VIDEO) {
            val thumb = row.findViewById<ImageView>(R.id.thumb)
            thumb.clipToOutline = true
            loadThumbnail(item, thumb)
        }
        return row
    }

    private fun loadThumbnail(item: IncomingItem, target: ImageView) {
        val uri = item.uri ?: return
        val px = dp(96f).toInt()
        thumbnails.execute {
            val bitmap = try {
                if (Build.VERSION.SDK_INT >= 29) contentResolver.loadThumbnail(uri, Size(px, px), null)
                else decodeSampled(uri, px)
            } catch (t: Throwable) {
                null
            }
            if (bitmap != null) {
                main.post {
                    if (!isDestroyed) {
                        target.setImageBitmap(bitmap)
                        target.isVisible = true
                    }
                }
            }
        }
    }

    private fun decodeSampled(uri: Uri, px: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    // ---- Where it goes ----

    private fun refreshDestination() {
        destination = Destinations.current(this)
        val (name, detail) = Destinations.describe(this, destination)
        destName.text = name
        destDetail.text = detail
        destDetail.isVisible = detail.isNotEmpty()
    }

    private fun missingPermissions(list: List<IncomingItem>): List<String> {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT < 29 && destination is Destination.Downloads) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= 32 && list.any { it.isFileUri }) add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        return wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
    }

    // ---- Saving ----

    private fun save() {
        val list = items ?: return
        if (saving || list.isEmpty()) return
        val missing = missingPermissions(list)
        if (missing.isNotEmpty()) {
            askPermissions.launch(missing.toTypedArray())
            return
        }
        if (list.size == 1) list[0].name = FileNames.rename(nameInput.text?.toString().orEmpty(), list[0].originalName)
        hideKeyboard()

        val target = destination
        val sizesKnown = list.all { it.size >= 0 }
        val total = list.sumOf { max(it.size, 0L) }
        val determinate = sizesKnown && total > 0
        // Switch the bar's mode while it is hidden; it may not change mode while showing.
        progress.isIndeterminate = !determinate
        progress.setProgressCompat(0, false)
        progressText.text = stepText(0, list.size)
        setSaving(true)

        val appContext = applicationContext
        thread(name = "save-files") {
            val ok = ArrayList<SavedFile>()
            val failed = ArrayList<Pair<IncomingItem, Throwable>>()
            var before = 0L
            var lastUpdate = 0L
            list.forEachIndexed { index, item ->
                if (index > 0) main.post { progressText.text = stepText(index, list.size) }
                try {
                    ok += Saver.save(appContext, target, item) { written ->
                        val now = SystemClock.uptimeMillis()
                        if (determinate && now - lastUpdate >= 100) {
                            lastUpdate = now
                            val percent = ((before + written) * 100 / total).toInt().coerceIn(0, 100)
                            main.post { progress.setProgressCompat(percent, true) }
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not save ${item.name}", t)
                    failed += item to t
                }
                before += max(item.size, 0L)
            }
            main.post { if (!isDestroyed) finished(ok, failed) }
        }
    }

    private fun stepText(index: Int, count: Int): String =
        if (count == 1) getString(R.string.saving) else getString(R.string.saving_count, index + 1, count)

    private fun setSaving(on: Boolean) {
        saving = on
        saveButton.isEnabled = !on
        cancelButton.isEnabled = !on
        closeButton.isEnabled = !on
        destinationCard.isEnabled = !on
        nameInput.isEnabled = !on
        if (on) errorText.isVisible = false
        progressBox.isVisible = on
    }

    private fun finished(ok: List<SavedFile>, failed: List<Pair<IncomingItem, Throwable>>) {
        setSaving(false)
        if (ok.isEmpty()) {
            showError(errorMessage(failed.firstOrNull()?.second))
            return
        }
        saved = ok
        val where = Destinations.describe(this, destination).first
        doneName.text = if (ok.size == 1) ok[0].name else Texts.files(this, ok.size)
        doneDetail.text = getString(R.string.done_in, where)
        if (failed.isNotEmpty()) {
            doneError.text = getString(R.string.done_partial, failed.joinToString("، ") { it.first.name })
            doneError.isVisible = true
        }
        if (ok.size == 1) {
            openButton.setText(R.string.open_file)
            openButton.setIconResource(R.drawable.ic_open)
        } else {
            openButton.setText(R.string.show_folder)
            openButton.setIconResource(R.drawable.ic_folder)
            openButton.isVisible = folderIntent() != null
        }
        header.isVisible = false
        form.isVisible = false
        done.isVisible = true
        done.announceForAccessibility(getString(R.string.done_title))
    }

    private fun showError(message: String) {
        errorText.text = message
        errorText.isVisible = true
    }

    private fun errorMessage(error: Throwable?): String {
        if (error == null) return getString(R.string.err_generic, "?")
        val cause = (if (error is ReadFailed) error.cause else error) ?: error
        val messages = generateSequence(error) { it.cause }.take(8).joinToString(" ") { it.message.orEmpty() }
        return when {
            error is ReadFailed && cause is SecurityException -> getString(R.string.err_read_permission)
            error is ReadFailed -> getString(R.string.err_read)
            messages.contains("ENOSPC") || messages.contains("No space", ignoreCase = true) -> getString(R.string.err_no_space)
            destination is Destination.Folder && (cause is SecurityException || cause is FileNotFoundException ||
                cause is IllegalArgumentException || cause is IllegalStateException) -> getString(R.string.err_folder_gone)
            else -> getString(R.string.err_generic, cause.message ?: cause.javaClass.simpleName)
        }
    }

    // ---- After saving ----

    private fun openSaved(file: SavedFile) {
        if (OpenWith.openElsewhere(this, file.uri, file.mime)) finish() else toast(R.string.err_no_app)
    }

    private fun folderIntent(): Intent? = when (val target = destination) {
        Destination.Downloads ->
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).takeIf { it.resolveActivity(packageManager) != null }
        is Destination.Folder -> Destinations.folderDocument(target)?.let { doc ->
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(view, 0)
                .firstOrNull { it.activityInfo.packageName != packageName }
                ?.let { view.setClassName(it.activityInfo.packageName, it.activityInfo.name) }
        }
    }

    private fun openFolder() {
        val intent = folderIntent() ?: return toast(R.string.err_no_app)
        try {
            startActivity(intent)
            finish()
        } catch (e: Exception) {
            toast(R.string.err_no_app)
        }
    }

    // ---- Small helpers ----

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(nameInput.windowToken, 0)
        nameInput.clearFocus()
    }

    private fun toast(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private companion object {
        const val TAG = "FileSaver"
        const val MAX_ROWS = 5
    }
}
