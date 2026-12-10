package com.tracepad.ui.history

import com.tracepad.data.local.NoteVersionEntity

// Side by side. The older side keeps removed text (red). The newer side keeps added text (green).
// A word diff, like the web's `diffWords` from jsdiff: words and the spaces between them are
// compared as whole pieces. Color is not text, so it is never compared.

enum class DiffMark { SAME, ADDED, REMOVED }

data class DiffPiece(val text: String, val mark: DiffMark)

data class SideBySideDiff(val older: List<DiffPiece>, val newer: List<DiffPiece>)

data class VersionDiff(val title: SideBySideDiff, val body: SideBySideDiff)

/** Older on the left, newer on the right, by the version's own time. */
fun orderVersions(a: NoteVersionEntity, b: NoteVersionEntity): Pair<NoteVersionEntity, NoteVersionEntity> = when {
    a.createdAt != b.createdAt -> if (a.createdAt < b.createdAt) a to b else b to a
    else -> if (a.id <= b.id) a to b else b to a
}

fun compareVersions(older: NoteVersionEntity, newer: NoteVersionEntity): VersionDiff {
    val left = versionText(older)
    val right = versionText(newer)
    return VersionDiff(title = compareText(left.title, right.title), body = compareText(left.body, right.body))
}

private val TOKEN = Regex("\\s+|[^\\s]+")

private fun tokens(text: String): List<String> = TOKEN.findAll(text).map { it.value }.toList()

/** Past this many changed pieces the two texts share little, so each side is marked whole. */
private const val MAX_EDIT_DISTANCE = 1_000

fun compareText(older: String, newer: String): SideBySideDiff {
    val olderPieces = mutableListOf<DiffPiece>()
    val newerPieces = mutableListOf<DiffPiece>()
    fun add(list: MutableList<DiffPiece>, text: String, mark: DiffMark) {
        val last = list.lastOrNull()
        if (last != null && last.mark == mark) list[list.lastIndex] = last.copy(text = last.text + text)
        else list.add(DiffPiece(text, mark))
    }
    for ((op, text) in diffTokens(tokens(older), tokens(newer))) {
        when (op) {
            DiffMark.SAME -> {
                add(olderPieces, text, DiffMark.SAME)
                add(newerPieces, text, DiffMark.SAME)
            }
            DiffMark.REMOVED -> add(olderPieces, text, DiffMark.REMOVED)
            DiffMark.ADDED -> add(newerPieces, text, DiffMark.ADDED)
        }
    }
    return SideBySideDiff(olderPieces, newerPieces)
}

/** Myers' O(ND) diff over tokens, after trimming the shared start and end. */
private fun diffTokens(a: List<String>, b: List<String>): List<Pair<DiffMark, String>> {
    var start = 0
    while (start < a.size && start < b.size && a[start] == b[start]) start++
    var endA = a.size
    var endB = b.size
    while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
        endA--
        endB--
    }
    val head = a.subList(0, start).map { DiffMark.SAME to it }
    val tail = a.subList(endA, a.size).map { DiffMark.SAME to it }
    val midA = a.subList(start, endA)
    val midB = b.subList(start, endB)
    return head + myers(midA, midB) + tail
}

private fun myers(a: List<String>, b: List<String>): List<Pair<DiffMark, String>> {
    val n = a.size
    val m = b.size
    if (n == 0) return b.map { DiffMark.ADDED to it }
    if (m == 0) return a.map { DiffMark.REMOVED to it }
    val max = minOf(n + m, MAX_EDIT_DISTANCE)
    val offset = max + 1
    val v = IntArray(2 * max + 3)
    // trace[d] holds v as it was before step d, for the walk back.
    val trace = ArrayList<IntArray>()
    var found = -1
    search@ for (d in 0..max) {
        trace.add(v.copyOf())
        for (k in -d..d step 2) {
            var x = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) {
                v[offset + k + 1]
            } else {
                v[offset + k - 1] + 1
            }
            var y = x - k
            while (x < n && y < m && a[x] == b[y]) {
                x++
                y++
            }
            v[offset + k] = x
            if (x >= n && y >= m) {
                found = d
                break@search
            }
        }
    }
    if (found < 0) return a.map { DiffMark.REMOVED to it } + b.map { DiffMark.ADDED to it }

    val out = ArrayList<Pair<DiffMark, String>>()
    var x = n
    var y = m
    for (d in found downTo 0) {
        val prev = trace[d]
        val k = x - y
        val prevK = if (k == -d || (k != d && prev[offset + k - 1] < prev[offset + k + 1])) k + 1 else k - 1
        val prevX = prev[offset + prevK]
        val prevY = prevX - prevK
        while (x > prevX && y > prevY) {
            out.add(DiffMark.SAME to a[x - 1])
            x--
            y--
        }
        if (d > 0) {
            if (x == prevX) out.add(DiffMark.ADDED to b[y - 1]) else out.add(DiffMark.REMOVED to a[x - 1])
        }
        x = prevX
        y = prevY
    }
    return out.asReversed()
}
