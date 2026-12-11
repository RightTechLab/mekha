package com.mekha.app

import androidx.compose.runtime.staticCompositionLocalOf

enum class FileKind { Json, Backup }

/** Page size of a PDF: A4 for reports, an 80 mm roll for receipts. */
enum class Paper { A4, Receipt }

/** What the platform does with files the shop gives away or takes in. */
interface Files {
    /** Opens the share sheet for a file already written. */
    fun share(path: String)

    /** Turns `html` into a PDF named `name` on `paper` and offers it to share or print. */
    fun sharePdf(html: String, name: String, paper: Paper)

    /** Lets the user choose one photo from their library. `onPicked` gets its bytes as stored, or null. */
    fun pickPhoto(onPicked: (ByteArray?) -> Unit)

    /** Lets the user choose one file. `onPicked` gets a readable local path, or null if they cancel. */
    fun pick(kind: FileKind, onPicked: (String?) -> Unit)

    /** Copies plain text to the system clipboard. */
    fun copyText(text: String)
}

val LocalFiles = staticCompositionLocalOf<Files> { error("App provides Files") }

/** Where exports are written before sharing, and where backups are kept. */
val AppDirs.exports get() = "$data/exports"
val AppDirs.backups get() = "$data/backups"
