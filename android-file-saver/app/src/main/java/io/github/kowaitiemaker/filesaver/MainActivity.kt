package io.github.kowaitiemaker.filesaver

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.CompoundButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding

/** The home screen: how to use the app, and which folder files are saved to. */
class MainActivity : AppCompatActivity() {

    private lateinit var destName: TextView
    private lateinit var destDetail: TextView
    private lateinit var useDownloads: View

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                Destinations.chooseFolder(this, uri)
            } catch (e: SecurityException) {
                Toast.makeText(this, R.string.err_folder_permission, Toast.LENGTH_LONG).show()
            }
            refresh()
        }
    }

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) startActivity(saveIntent(uris))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val content = findViewById<View>(R.id.content)
        val left = content.paddingLeft
        val top = content.paddingTop
        val right = content.paddingRight
        val bottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
            insets
        }

        destName = findViewById(R.id.dest_name)
        destDetail = findViewById(R.id.dest_detail)
        useDownloads = findViewById(R.id.use_downloads)

        findViewById<View>(R.id.change_folder).setOnClickListener {
            pickFolder.launch((Destinations.current(this) as? Destination.Folder)?.let(Destinations::folderDocument))
        }
        useDownloads.setOnClickListener {
            Destinations.useDownloads(this)
            refresh()
        }
        findViewById<View>(R.id.pick_files).setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
        findViewById<TextView>(R.id.version).text = getString(R.string.version, BuildConfig.VERSION_NAME)

        val openWithSwitch = findViewById<CompoundButton>(R.id.open_with_switch)
        openWithSwitch.isChecked = OpenWith.isEnabled(this)
        openWithSwitch.setOnCheckedChangeListener { _, checked -> OpenWith.setEnabled(this, checked) }

        // If the phone was told to "always" open some file type with this app, opening the app undoes it.
        OpenWith.clearDefaults(this)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val destination = Destinations.current(this)
        val (name, detail) = Destinations.describe(this, destination)
        destName.text = name
        destDetail.text = detail
        destDetail.isVisible = detail.isNotEmpty()
        useDownloads.isVisible = destination is Destination.Folder
    }

    /** Hands files picked here to the same save sheet that "Share" opens. */
    private fun saveIntent(uris: List<Uri>): Intent {
        val clip = ClipData.newRawUri(null, uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        return Intent(this, SaveActivity::class.java)
            .setAction(Intent.ACTION_SEND_MULTIPLE)
            .setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .also { it.clipData = clip }
    }
}
