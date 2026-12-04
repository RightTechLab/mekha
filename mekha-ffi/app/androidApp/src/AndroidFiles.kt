package com.mekha.pos

import android.content.Intent
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.mekha.app.FileKind
import com.mekha.app.Files
import com.mekha.app.Paper
import java.io.File

/** Sharing through a FileProvider, picking with the system picker, PDFs through the print dialog (Save as PDF). */
class AndroidFiles(private val activity: ComponentActivity) : Files {
    private var onPicked: ((String?) -> Unit)? = null
    private var printing: WebView? = null

    /** Registered while the activity is created, as the result API requires. */
    private val picker = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val done = onPicked ?: return@registerForActivityResult
        onPicked = null
        done(uri?.let { copyIn(it) })
    }

    private var onPhoto: ((ByteArray?) -> Unit)? = null

    private val photoPicker = activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        val done = onPhoto ?: return@registerForActivityResult
        onPhoto = null
        done(uri?.let { activity.contentResolver.openInputStream(it)?.use { s -> s.readBytes() } })
    }

    override fun pickPhoto(onPicked: (ByteArray?) -> Unit) {
        onPhoto = onPicked
        photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun copyIn(uri: Uri): String? {
        val out = File(activity.cacheDir, "picked").apply { delete() }
        val input = activity.contentResolver.openInputStream(uri) ?: return null
        input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        return out.absolutePath
    }

    override fun share(path: String) {
        val file = File(path)
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(if (file.extension == "csv") "text/csv" else if (file.extension == "json") "application/json" else "application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, file.name))
    }

    override fun sharePdf(html: String, name: String, paper: Paper) {
        val view = WebView(activity)
        printing = view
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String?) {
                val manager = activity.getSystemService(PrintManager::class.java)
                manager.print(name, v.createPrintDocumentAdapter(name), PrintAttributes.Builder().setMediaSize(if (paper == Paper.A4) PrintAttributes.MediaSize.ISO_A4 else PrintAttributes.MediaSize("receipt80", "80 mm", 3150, 11693)).build())
                printing = null
            }
        }
        view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    override fun pick(kind: FileKind, onPicked: (String?) -> Unit) {
        this.onPicked = onPicked
        picker.launch(if (kind == FileKind.Json) arrayOf("application/json", "text/plain") else arrayOf("*/*"))
    }
}
