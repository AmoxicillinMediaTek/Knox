package com.knox.app.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorDiagnosticTooltipWindow
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import io.github.rosemoe.sora.widget.style.DiagnosticIndicatorStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Last values applied to one editor view, so recomposition never re-applies them. */
internal class EditorApplied {
    var fontSize = Float.NaN
    var wordWrap: Boolean? = null
    var tabWidth = -1
    var lineNumbers: Boolean? = null
    var indentGuides: Boolean? = null
    var editable: Boolean? = null
    var markersSet = false
    var lastMarkers: IntArray? = null
    var diagnosticsSet = false
    var lastDiagnostics: DiagnosticsContainer? = null
}

/**
 * Sora CodeEditor with a dedicated left gutter column for error/warning
 * markers. Markers are drawn inside the editor's own coordinate space after
 * the editor drew itself, using cached Paints and no per-draw allocations.
 * With word wrap on, the marker is drawn on the first row of the line only.
 */
class KnoxSoraEditor(context: Context) : CodeEditor(context) {

    internal val applied = EditorApplied()

    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val warningPath = Path()

    /** 0 = none, 2 = warning, 3 = error, indexed by 0-based line. */
    @Volatile
    private var gutterMarkers: IntArray? = null

    var onMarkerTap: ((line: Int) -> Unit)? = null

    fun setGutterMarkers(markers: IntArray?) {
        gutterMarkers = markers
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawGutterMarkers(canvas)
    }

    private fun drawGutterMarkers(canvas: Canvas) {
        val markers = gutterMarkers ?: return
        val layout = getLayout() ?: return
        val rowCount = layout.getRowCount()
        if (rowCount <= 0) return
        val firstRow = getFirstVisibleRow().coerceAtLeast(0)
        val lastRow = minOf(getLastVisibleRow(), rowCount - 1)
        if (lastRow < firstRow) return
        val rowHeight = getRowHeight().toFloat()
        val offsetY = getOffsetY()
        val unit = getDpUnit()
        val radius = 5f * unit
        val centerX = 8f * unit
        var row = firstRow
        while (row <= lastRow) {
            val line = layout.getLineNumberForRow(row)
            if (line in markers.indices) {
                val severity = markers[line]
                if ((severity == 2 || severity == 3) &&
                    (row == 0 || layout.getLineNumberForRow(row - 1) != line)
                ) {
                    val cy = getRowTop(row) - offsetY + rowHeight / 2f
                    if (severity == 3) {
                        markerFill.color = 0xFFFF5C5C.toInt()
                        canvas.drawCircle(centerX, cy, radius, markerFill)
                        markerText.color = android.graphics.Color.WHITE
                        markerText.textSize = 7.5f * unit
                        val baseline = cy - (markerText.descent() + markerText.ascent()) / 2f
                        canvas.drawText("!", centerX, baseline, markerText)
                    } else {
                        markerFill.color = 0xFFFBBF24.toInt()
                        warningPath.reset()
                        warningPath.moveTo(centerX, cy - radius)
                        warningPath.lineTo(centerX + radius, cy + radius * 0.85f)
                        warningPath.lineTo(centerX - radius, cy + radius * 0.85f)
                        warningPath.close()
                        canvas.drawPath(warningPath, markerFill)
                    }
                }
            }
            row++
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val markers = gutterMarkers
            val layout = getLayout()
            if (markers != null && layout != null && event.x <= 18f * getDpUnit()) {
                val rowCount = layout.getRowCount()
                if (rowCount > 0) {
                    val docY = event.y + getOffsetY()
                    val row = (docY / getRowHeight().toFloat()).toInt().coerceIn(0, rowCount - 1)
                    val line = layout.getLineNumberForRow(row)
                    if (line in markers.indices && (markers[line] == 2 || markers[line] == 3)) {
                        onMarkerTap?.invoke(line)
                        return true
                    }
                }
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * The one shared Sora editor host used by the file viewer and the IDE. It
 * creates the view once, applies the shared theme/language and view options,
 * switches between per-tab [Content] objects and releases the editor when it
 * leaves composition. Owners keep their own effects for selection, search and
 * document syncing on the editor reference handed out by [onEditorReady].
 */
@Composable
fun KnoxCodeEditor(
    fileName: String,
    fontSize: Float,
    wordWrap: Boolean,
    light: Boolean,
    editable: Boolean,
    onEditorReady: (KnoxSoraEditor) -> Unit,
    modifier: Modifier = Modifier,
    autoComplete: Boolean = false,
    tabWidth: Int = 4,
    lineNumbers: Boolean = true,
    indentGuides: Boolean = true,
    initialText: String = "",
    content: Content? = null,
    gutterMarkers: IntArray? = null,
    diagnostics: DiagnosticsContainer? = null,
    onMarkerTap: ((Int) -> Unit)? = null,
) {
    val context = LocalContext.current
    val markerTapState = rememberUpdatedState(onMarkerTap)
    val readyState = remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<KnoxSoraEditor?>(null) }

    LaunchedEffect(context) {
        EditorLanguages.ensureInitialized(context)
        readyState.value = true
    }

    LaunchedEffect(readyState.value, light, fileName, autoComplete, tabWidth, editor) {
        val current = editor ?: return@LaunchedEffect
        if (!readyState.value) return@LaunchedEffect
        current.setBackgroundColor(
            if (light) android.graphics.Color.WHITE else 0xFF1C1C1C.toInt(),
        )
        val scheme = withContext(Dispatchers.Default) {
            EditorLanguages.colorScheme(light) ?: EditorColorScheme()
        }
        current.setColorScheme(scheme)
        EditorLanguages.applyColors(scheme, light)
        val language = withContext(Dispatchers.Default) {
            EditorLanguages.languageFor(fileName, autoComplete)
        }
        runCatching {
            language?.setTabSize(tabWidth)
            language?.useTab(false)
            current.setEditorLanguage(language)
        }
        if (language == null) {
            // Plain text: spaces for Tab, same as TextMateLanguage useTab=false.
            runCatching { current.setEditorLanguage(null) }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            KnoxSoraEditor(ctx).apply {
                setTypefaceText(Typeface.MONOSPACE)
                setTypefaceLineNumber(Typeface.MONOSPACE)
                setScalable(true)
                setScaleTextSizes(10f, 28f)
                setUndoEnabled(true)
                setHighlightCurrentLine(true)
                setHighlightBracketPair(true)
                setDiagnosticIndicatorStyle(DiagnosticIndicatorStyle.WAVY_LINE)
                setLineNumberMarginLeft(18f * getDpUnit())
                setTabWidth(tabWidth)
                setWordwrap(wordWrap)
                setLineNumberEnabled(lineNumbers)
                setBlockLineEnabled(indentGuides)
                setEditable(editable)
                runCatching {
                    getComponent(EditorDiagnosticTooltipWindow::class.java).setEnabled(true)
                }
                this.onMarkerTap = { line -> markerTapState.value?.invoke(line) }
                if (content != null) setText(content, true, null) else setText(initialText)
                editor = this
                onEditorReady(this)
            }
        },
        update = { view ->
            val applied = view.applied
            if (applied.fontSize != fontSize) {
                view.setTextSize(fontSize)
                applied.fontSize = fontSize
            }
            if (applied.wordWrap != wordWrap) {
                view.setWordwrap(wordWrap)
                applied.wordWrap = wordWrap
            }
            if (applied.tabWidth != tabWidth) {
                view.setTabWidth(tabWidth)
                applied.tabWidth = tabWidth
            }
            if (applied.lineNumbers != lineNumbers) {
                view.setLineNumberEnabled(lineNumbers)
                applied.lineNumbers = lineNumbers
            }
            if (applied.indentGuides != indentGuides) {
                view.setBlockLineEnabled(indentGuides)
                applied.indentGuides = indentGuides
            }
            if (applied.editable != editable) {
                view.setEditable(editable)
                applied.editable = editable
            }
            // The IDE applies diagnostics and gutter markers imperatively
            // from its problems effect. A null parameter means "not owned by
            // this call site", so recomposition must not wipe them.
            if (gutterMarkers != null && (!applied.markersSet || applied.lastMarkers !== gutterMarkers)) {
                view.setGutterMarkers(gutterMarkers)
                applied.markersSet = true
                applied.lastMarkers = gutterMarkers
            }
            if (diagnostics != null &&
                (!applied.diagnosticsSet || applied.lastDiagnostics !== diagnostics)
            ) {
                view.setDiagnostics(diagnostics)
                applied.diagnosticsSet = true
                applied.lastDiagnostics = diagnostics
            }
            view.onMarkerTap = { line -> markerTapState.value?.invoke(line) }
            if (content != null && view.getText() !== content) {
                view.setText(content, true, null)
            }
        },
        onRelease = { view ->
            runCatching { view.release() }
        },
    )
}
