package com.mekha.app

/** Records what the app shares, and answers pickers with `nextPick`. */
class FakeFiles : Files {
    val shared = mutableListOf<String>()
    val pdfs = mutableListOf<Pair<String, String>>()
    var nextPick: String? = null

    override fun share(path: String) { shared += path }
    override fun sharePdf(html: String, name: String, paper: Paper) { pdfs += name to html }
    override fun pick(kind: FileKind, onPicked: (String?) -> Unit) = onPicked(nextPick)
}
