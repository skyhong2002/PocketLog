package tw.skyhong.pocketlog

/** Locations count Unicode code points. EditText selections use UTF-16 offsets. */
internal data class TextChange(val start: Int, val draftStart: Int, val removed: String, val added: String)

/** A longest common subsequence separates distant edits, including on the same line. */
internal fun textChanges(original: String, draft: String): List<TextChange> {
    if (original == draft) return emptyList()
    val a = original.codePoints().toArray()
    val b = draft.codePoints().toArray()
    // Even an oversized paste must not create an unbounded comparison table.
    if (a.size > 1000 || b.size > 1000) return listOf(TextChange(0, 0, original, draft))
    val lengths = Array(a.size + 1) { ShortArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        lengths[i][j] = if (a[i] == b[j]) (lengths[i+1][j+1] + 1).toShort()
            else maxOf(lengths[i+1][j], lengths[i][j+1])
    }
    val changes = mutableListOf<TextChange>()
    var i = 0
    var j = 0
    while (i < a.size || j < b.size) {
        if (i < a.size && j < b.size && a[i] == b[j]) { i++; j++; continue }
        val start = i
        val dest = j
        while ((i < a.size || j < b.size) && (i == a.size || j == b.size || a[i] != b[j])) {
            if (j == b.size || (i < a.size && lengths[i+1][j] >= lengths[i][j+1])) i++ else j++
        }
        changes += TextChange(start, dest, String(a, start, i - start), String(b, dest, j - dest))
    }
    return changes
}
