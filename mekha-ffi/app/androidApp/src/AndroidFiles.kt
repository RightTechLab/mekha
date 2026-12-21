package com.mekha.pos

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.print.LayoutCallback
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentInfo
import android.print.WriteCallback
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.mekha.app.AppDirs
import com.mekha.app.FileKind
import com.mekha.app.Files
import com.mekha.app.Paper
import com.mekha.app.exports
import java.io.File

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
        val mime = when (file.extension.lowercase()) {
            "csv" -> "text/csv"
            "json" -> "application/json"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri(file.name, uri) }
        activity.startActivity(Intent.createChooser(send, file.name))
    }

    override fun sharePdf(html: String, name: String, paper: Paper) {
        val outFile = File(AppDirs.exports, "$name.pdf")
        outFile.parentFile?.mkdirs()
        val view = WebView(activity)
        view.settings.defaultTextEncodingName = "UTF-8"
        printing = view
        var started = false
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String?) {
                if (started) return
                started = true
                val attrs = PrintAttributes.Builder()
                    .setMediaSize(
                        if (paper == Paper.A4) PrintAttributes.MediaSize.ISO_A4
                        else PrintAttributes.MediaSize("receipt80", "80 mm", 3150, 11693)
                    )
                    .setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build()
                val adapter = v.createPrintDocumentAdapter(name)
                fun finish(pfd: ParcelFileDescriptor?, failed: Boolean) {
                    runCatching { pfd?.close() }
                    if (failed) outFile.delete()
                    if (printing === v) printing = null
                    v.destroy()
                }
                try {
                    adapter.onLayout(null, attrs, null, object : LayoutCallback() {
                        override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) {
                            var pfd: ParcelFileDescriptor? = null
                            try {
                                val fd = ParcelFileDescriptor.open(
                                    outFile,
                                    ParcelFileDescriptor.MODE_CREATE or
                                        ParcelFileDescriptor.MODE_TRUNCATE or
                                        ParcelFileDescriptor.MODE_WRITE_ONLY,
                                )
                                pfd = fd
                                adapter.onWrite(arrayOf(PageRange.ALL_PAGES), fd, null, object : WriteCallback() {
                                    override fun onWriteFinished(pages: Array<PageRange>?) {
                                        finish(fd, failed = false)
                                        share(outFile.absolutePath)
                                    }

                                    override fun onWriteFailed(error: CharSequence?) {
                                        finish(fd, failed = true)
                                    }

                                    override fun onWriteCancelled() {
                                        finish(fd, failed = true)
                                    }
                                })
                            } catch (_: Throwable) {
                                finish(pfd, failed = true)
                            }
                        }

                        override fun onLayoutFailed(error: CharSequence?) {
                            finish(null, failed = true)
                        }

                        override fun onLayoutCancelled() {
                            finish(null, failed = true)
                        }
                    }, null)
                } catch (_: Throwable) {
                    finish(null, failed = true)
                }
            }
        }
        view.loadDataWithBaseURL(null, html, "text/html; charset=utf-8", "UTF-8", null)
    }

    override fun pick(kind: FileKind, onPicked: (String?) -> Unit) {
        this.onPicked = onPicked
        picker.launch(if (kind == FileKind.Json) arrayOf("application/json", "text/plain") else arrayOf("*/*"))
    }

    override fun copyText(text: String) {
        activity.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("mekha", text))
    }
}
