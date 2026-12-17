package com.knox.app.tools

import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * Pure line diff used by the write/edit tool rows. No Android dependencies:
 * it takes two strings and produces hunks that [com.knox.app.ui.chat.DiffView]
 * renders. The JSON it emits is UI-only and never leaves the message row.
 */
enum class DiffKind { NEW, MODIFIED, UNCHANGED, SKIPPED }

enum class DiffType { ADD, DEL, CTX }

data class DiffLine(
    val type: DiffType,
    /** null for an added line. */
    val oldNo: Int?,
    /** null for a removed line. */
    val newNo: Int?,
    val text: String,
)

data class DiffHunk(
    val oldStart: Int,
    val oldLines: Int,
    val newStart: Int,
    val newLines: Int,
    val lines: List<DiffLine>,
)

data class FileDiff(
    val kind: DiffKind,
    val added: Int,
    val removed: Int,
    val hunks: List<DiffHunk>,
    val note: String? = null,
    /** Number of diff lines that were omitted from [hunks]. */
    val truncated: Int = 0,
)

/** Header-only summary of a diff, stored next to the JSON for collapsed rows. */
data class DiffSummary(
    val kind: DiffKind,
    val added: Int,
    val removed: Int,
    val note: String? = null,
)

object LineDiff {

    const val MAX_LINES = 5_000

    /**
     * Myers' trace is kept only up to this edit distance. Above it the caller
     * falls back to the prefix/suffix comparison, so memory stays bounded on
     * large or very different files.
     */
    const val MAX_EDITS = 500
    const val MAX_LINE_CHARS = 500
    const val MAX_DIFF_LINES = 400
    const val MAX_OLD_BYTES = 200 * 1024
    const val MAX_JSON_CHARS = 100_000
    private const val CONTEXT = 3

    /** write: oldText is null when the file did not exist before. */
    fun write(oldText: String?, newText: String): FileDiff {
        if (oldText == null) return newFile(newText)
        if (oldText == newText) {
            return FileDiff(DiffKind.UNCHANGED, 0, 0, emptyList(), "No changes")
        }
        return edit(oldText, newText)
    }

    fun edit(oldText: String, newText: String): FileDiff {
        if (oldText == newText) {
            return FileDiff(DiffKind.UNCHANGED, 0, 0, emptyList(), "No changes")
        }
        val oldLines = splitLines(oldText)
        val newLines = splitLines(newText)
        if (oldLines.size > MAX_LINES || newLines.size > MAX_LINES) {
            return simplified(oldLines, newLines)
        }
        val ops = myers(oldLines, newLines) ?: return simplified(oldLines, newLines)
        return fromOps(ops, oldLines.size, newLines.size)
    }

    fun skipped(): FileDiff =
        FileDiff(DiffKind.SKIPPED, 0, 0, emptyList(), "Diff not shown: large or binary file")

    /** Compact header summary written together with the diff JSON. */
    fun summarize(diff: FileDiff): String {
        val root = JSONObject()
        root.put("k", diff.kind.name.lowercase())
        root.put("a", diff.added)
        root.put("r", diff.removed)
        diff.note?.takeIf { it.isNotBlank() }?.let { root.put("n", it) }
        return root.toString()
    }

    fun parseSummary(json: String?): DiffSummary? {
        if (json.isNullOrBlank()) return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val kind = when (root.optString("k")) {
            "new" -> DiffKind.NEW
            "modified" -> DiffKind.MODIFIED
            "unchanged" -> DiffKind.UNCHANGED
            "skipped" -> DiffKind.SKIPPED
            else -> return null
        }
        return DiffSummary(
            kind = kind,
            added = root.optInt("a"),
            removed = root.optInt("r"),
            note = root.optString("n").takeIf { it.isNotBlank() },
        )
    }

    /**
     * Fallback for rows stored before toolMetaJson existed: edit arguments have
     * no context and no line numbers.
     */
    fun fromEditArgs(oldText: String, newText: String): FileDiff {
        val oldLines = splitLines(oldText)
        val newLines = splitLines(newText)
        val lines = buildList {
            oldLines.forEach { add(DiffLine(DiffType.DEL, null, null, cutLine(it))) }
            newLines.forEach { add(DiffLine(DiffType.ADD, null, null, cutLine(it))) }
        }
        return capLines(
            FileDiff(
                kind = DiffKind.MODIFIED,
                added = newLines.size,
                removed = oldLines.size,
                hunks = listOf(DiffHunk(0, 0, 0, 0, lines)),
            ),
        )
    }

    /** Fallback for old write rows: the previous content is unknown. */
    fun fromWriteArgs(content: String): FileDiff {
        val newLines = splitLines(content)
        val lines = newLines.map { DiffLine(DiffType.ADD, null, null, cutLine(it)) }
        return capLines(
            FileDiff(
                kind = DiffKind.MODIFIED,
                added = newLines.size,
                removed = 0,
                hunks = listOf(DiffHunk(0, 0, 0, 0, lines)),
                note = "Previous content unknown",
            ),
        )
    }

    // ------------------------------------------------------------- encoding

    fun encode(diff: FileDiff): String {
        val all = diff.hunks.flatMap { it.lines }
        var keep = minOf(MAX_DIFF_LINES, all.size)
        // Escaping can double a line, so budget conservatively; this keeps the
        // final JSON under MAX_JSON_CHARS even for quote-heavy content.
        fun cost(text: String) = text.length * 2 + 60
        var used = minOf(diff.hunks.size, 400) * 120
        for (i in 0 until keep) used += cost(all[i].text)
        while (keep > 0 && used > MAX_JSON_CHARS - 8_192) {
            keep--
            used -= cost(all[keep].text)
        }
        val omitted = diff.truncated + (all.size - keep)

        val root = JSONObject()
        root.put("kind", diff.kind.name.lowercase())
        root.put("added", diff.added)
        root.put("removed", diff.removed)
        if (diff.note != null) root.put("note", diff.note)
        root.put("truncated", omitted)
        val hunksJson = JSONArray()
        var remaining = keep
        for (hunk in diff.hunks) {
            if (remaining <= 0) break
            val linesJson = JSONArray()
            for (line in hunk.lines) {
                if (remaining <= 0) break
                val array = JSONArray()
                array.put(
                    when (line.type) {
                        DiffType.ADD -> "a"
                        DiffType.DEL -> "d"
                        DiffType.CTX -> "c"
                    },
                )
                array.put(line.oldNo ?: JSONObject.NULL)
                array.put(line.newNo ?: JSONObject.NULL)
                array.put(line.text)
                linesJson.put(array)
                remaining--
            }
            if (linesJson.length() > 0) {
                val hunkJson = JSONObject()
                hunkJson.put("os", hunk.oldStart)
                hunkJson.put("ol", hunk.oldLines)
                hunkJson.put("ns", hunk.newStart)
                hunkJson.put("nl", hunk.newLines)
                hunkJson.put("lines", linesJson)
                hunksJson.put(hunkJson)
            }
        }
        root.put("hunks", hunksJson)
        return root.toString()
    }

    fun decode(json: String?): FileDiff? {
        if (json.isNullOrBlank()) return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val kind = when (root.optString("kind")) {
            "new" -> DiffKind.NEW
            "modified" -> DiffKind.MODIFIED
            "unchanged" -> DiffKind.UNCHANGED
            "skipped" -> DiffKind.SKIPPED
            else -> return null
        }
        val hunks = mutableListOf<DiffHunk>()
        val hunksJson = root.optJSONArray("hunks") ?: JSONArray()
        for (h in 0 until hunksJson.length()) {
            val obj = hunksJson.optJSONObject(h) ?: continue
            val linesJson = obj.optJSONArray("lines") ?: JSONArray()
            val lines = mutableListOf<DiffLine>()
            for (i in 0 until linesJson.length()) {
                val line = linesJson.optJSONArray(i) ?: continue
                val type = when (line.optString(0)) {
                    "a" -> DiffType.ADD
                    "d" -> DiffType.DEL
                    "c" -> DiffType.CTX
                    else -> continue
                }
                lines.add(
                    DiffLine(
                        type = type,
                        oldNo = if (line.isNull(1)) null else line.optInt(1),
                        newNo = if (line.isNull(2)) null else line.optInt(2),
                        text = line.optString(3),
                    ),
                )
            }
            hunks.add(
                DiffHunk(
                    oldStart = obj.optInt("os"),
                    oldLines = obj.optInt("ol"),
                    newStart = obj.optInt("ns"),
                    newLines = obj.optInt("nl"),
                    lines = lines,
                ),
            )
        }
        return FileDiff(
            kind = kind,
            added = root.optInt("added"),
            removed = root.optInt("removed"),
            hunks = hunks,
            note = root.optString("note").takeIf { it.isNotBlank() },
            truncated = root.optInt("truncated"),
        )
    }

    /** Unified diff text for the copy button. */
    fun unified(diff: FileDiff, path: String): String = buildString {
        appendLine("--- a/$path")
        appendLine("+++ b/$path")
        diff.hunks.forEach { hunk ->
            appendLine("@@ -${hunk.oldStart},${hunk.oldLines} +${hunk.newStart},${hunk.newLines} @@")
            hunk.lines.forEach { line ->
                append(
                    when (line.type) {
                        DiffType.ADD -> "+"
                        DiffType.DEL -> "-"
                        DiffType.CTX -> " "
                    },
                )
                appendLine(line.text)
            }
        }
        if (diff.truncated > 0) appendLine("... ${diff.truncated} more lines not shown")
    }

    // ------------------------------------------------------------ internals

    private fun newFile(text: String): FileDiff {
        val lines = splitLines(text).mapIndexed { index, line ->
            DiffLine(DiffType.ADD, null, index + 1, cutLine(line))
        }
        val capped = capLines(
            FileDiff(
                kind = DiffKind.NEW,
                added = lines.size,
                removed = 0,
                hunks = listOf(DiffHunk(0, 0, 1, lines.size, lines)),
                note = "New file",
            ),
        )
        return capped.copy(kind = DiffKind.NEW, note = "New file")
    }

    private fun simplified(oldLines: List<String>, newLines: List<String>): FileDiff {
        var prefix = 0
        while (prefix < oldLines.size && prefix < newLines.size &&
            oldLines[prefix] == newLines[prefix]
        ) {
            prefix++
        }
        var suffix = 0
        while (suffix < oldLines.size - prefix && suffix < newLines.size - prefix &&
            oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
        ) {
            suffix++
        }
        val oldMiddle = oldLines.subList(prefix, oldLines.size - suffix)
        val newMiddle = newLines.subList(prefix, newLines.size - suffix)
        val lines = mutableListOf<DiffLine>()
        val contextStart = (prefix - CONTEXT).coerceAtLeast(0)
        for (i in contextStart until prefix) {
            lines.add(DiffLine(DiffType.CTX, i + 1, i + 1, cutLine(oldLines[i])))
        }
        oldMiddle.forEachIndexed { index, line ->
            lines.add(DiffLine(DiffType.DEL, prefix + index + 1, null, cutLine(line)))
        }
        newMiddle.forEachIndexed { index, line ->
            lines.add(DiffLine(DiffType.ADD, null, prefix + index + 1, cutLine(line)))
        }
        val suffixEnd = (suffix).coerceAtMost(CONTEXT)
        for (i in 0 until suffixEnd) {
            val oldIndex = oldLines.size - suffix + i
            val newIndex = newLines.size - suffix + i
            lines.add(DiffLine(DiffType.CTX, oldIndex + 1, newIndex + 1, cutLine(oldLines[oldIndex])))
        }
        val hunk = DiffHunk(
            oldStart = contextStart + 1,
            oldLines = lines.count { it.type != DiffType.ADD },
            newStart = contextStart + 1,
            newLines = lines.count { it.type != DiffType.DEL },
            lines = lines,
        )
        return capLines(
            FileDiff(DiffKind.MODIFIED, newMiddle.size, oldMiddle.size, listOf(hunk)),
        )
    }

    private fun fromOps(ops: List<Op>, oldSize: Int, newSize: Int): FileDiff {
        val changed = ops.indices.filter { ops[it].type != DiffType.CTX }
        if (changed.isEmpty()) {
            return FileDiff(DiffKind.UNCHANGED, 0, 0, emptyList(), "No changes")
        }
        val windows = mutableListOf<IntRange>()
        changed.forEach { index ->
            val start = (index - CONTEXT).coerceAtLeast(0)
            val end = (index + CONTEXT).coerceAtMost(ops.lastIndex)
            val last = windows.lastOrNull()
            if (last != null && start <= last.last + 1) {
                windows[windows.lastIndex] = last.first..maxOf(last.last, end)
            } else {
                windows.add(start..end)
            }
        }
        val added = ops.count { it.type == DiffType.ADD }
        val removed = ops.count { it.type == DiffType.DEL }
        val hunks = windows.map { window ->
            val lines = window.map { index ->
                val op = ops[index]
                val text = when (op.type) {
                    DiffType.ADD -> cutLine(op.newText ?: "")
                    DiffType.DEL -> cutLine(op.oldText ?: "")
                    DiffType.CTX -> cutLine(op.oldText ?: "")
                }
                DiffLine(
                    type = op.type,
                    oldNo = if (op.type == DiffType.ADD) null else op.oldIndex + 1,
                    newNo = if (op.type == DiffType.DEL) null else op.newIndex + 1,
                    text = text,
                )
            }
            DiffHunk(
                oldStart = lines.firstNotNullOfOrNull { it.oldNo } ?: (oldSize + 1),
                oldLines = lines.count { it.type != DiffType.ADD },
                newStart = lines.firstNotNullOfOrNull { it.newNo } ?: (newSize + 1),
                newLines = lines.count { it.type != DiffType.DEL },
                lines = lines,
            )
        }
        return capLines(FileDiff(DiffKind.MODIFIED, added, removed, hunks))
    }

    private fun capLines(diff: FileDiff): FileDiff {
        val totalLines = diff.hunks.sumOf { it.lines.size }
        var remaining = MAX_DIFF_LINES
        val kept = mutableListOf<DiffHunk>()
        for (hunk in diff.hunks) {
            if (remaining <= 0) break
            val lines = if (hunk.lines.size <= remaining) {
                hunk.lines
            } else {
                hunk.lines.subList(0, remaining)
            }
            remaining -= lines.size
            kept.add(hunk.copy(lines = lines))
        }
        val keptLines = kept.sumOf { it.lines.size }
        return diff.copy(hunks = kept, truncated = diff.truncated + (totalLines - keptLines))
    }

    private data class Op(
        val type: DiffType,
        val oldIndex: Int,
        val newIndex: Int,
        val oldText: String?,
        val newText: String?,
    )

    private fun splitLines(text: String): List<String> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        if (normalized.isEmpty()) return emptyList()
        val split = normalized.split('\n')
        return if (split.last().isEmpty()) split.dropLast(1) else split
    }

    private fun cutLine(line: String): String =
        if (line.length <= MAX_LINE_CHARS) line else line.take(MAX_LINE_CHARS) + "…"

    /**
     * Myers O(ND). Returns null when D would pass the cap, so the caller can
     * fall back to the prefix/suffix comparison.
     */
    private fun myers(old: List<String>, new: List<String>): List<Op>? {
        val n = old.size
        val m = new.size
        if (n == 0 && m == 0) return emptyList()
        val max = n + m
        val offset = max
        val v = IntArray(2 * max + 1)
        val trace = ArrayList<IntArray>()
        var finalD = -1
        for (d in 0..max) {
            if (d > MAX_EDITS) return null
            trace.add(v.copyOfRange(offset - d, offset + d + 1))
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) {
                    v[offset + k + 1]
                } else {
                    v[offset + k - 1] + 1
                }
                var y = x - k
                while (x < n && y < m && old[x] == new[y]) {
                    x++
                    y++
                }
                v[offset + k] = x
                if (x >= n && y >= m) {
                    finalD = d
                    break
                }
                k += 2
            }
            if (finalD >= 0) break
        }
        if (finalD < 0) return null

        val ops = ArrayList<Op>()
        var x = n
        var y = m
        for (d in finalD downTo 0) {
            if (d == 0) {
                while (x > 0 && y > 0) {
                    ops.add(Op(DiffType.CTX, x - 1, y - 1, old[x - 1], new[y - 1]))
                    x--
                    y--
                }
                continue
            }
            val vd = trace[d]
            val k = x - y
            val prevK = if (k == -d || (k != d && vd[k - 1 + d] < vd[k + 1 + d])) k + 1 else k - 1
            val prevX = vd[prevK + d]
            val prevY = prevX - prevK
            while (x > prevX && y > prevY) {
                ops.add(Op(DiffType.CTX, x - 1, y - 1, old[x - 1], new[y - 1]))
                x--
                y--
            }
            if (d > 0) {
                if (x == prevX) {
                    ops.add(Op(DiffType.ADD, x, y - 1, null, new[y - 1]))
                    y--
                } else {
                    ops.add(Op(DiffType.DEL, x - 1, y, old[x - 1], null))
                    x--
                }
            }
        }
        ops.reverse()
        return ops
    }
}

/** True when the bytes look binary (a NUL in the first 8 KB). */
fun looksBinary(bytes: ByteArray): Boolean {
    val limit = minOf(bytes.size, 8_000)
    for (i in 0 until limit) {
        if (bytes[i] == 0.toByte()) return true
    }
    return false
}

/** Reads a small UTF-8 text file, or returns null when it is too large/binary. */
fun readDiffableText(bytes: ByteArray): String? {
    if (bytes.size > LineDiff.MAX_OLD_BYTES) return null
    if (looksBinary(bytes)) return null
    return String(bytes, StandardCharsets.UTF_8)
}