package com.mekha.app

/** Records what the app shares, and answers pickers with `nextPick`. */
class FakeFiles : Files {
    val shared = mutableListOf<String>()
    val pdfs = mutableListOf<Pair<String, String>>()
    val copied = mutableListOf<String>()
    var nextPick: String? = null
    var nextPhoto: ByteArray? = null

    override fun share(path: String) { shared += path }
    override fun sharePdf(html: String, name: String, paper: Paper) { pdfs += name to html }
    override fun pickPhoto(onPicked: (ByteArray?) -> Unit) = onPicked(nextPhoto)
    override fun pick(kind: FileKind, onPicked: (String?) -> Unit) = onPicked(nextPick)
    override fun copyText(text: String) { copied += text }
}
