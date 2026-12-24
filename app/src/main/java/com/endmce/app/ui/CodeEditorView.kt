package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import androidx.compose.ui.graphics.toArgb
import com.endmce.app.core.NativeBridge
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val COMPLETION_SECTION_RE = Regex("^\\s*\\[([A-Za-z0-9_#.\\-\\u3400-\\u9fff]*)$")
private val COMPLETION_WORD_RE = Regex("([@A-Za-z_\\u3400-\\u9fff][A-Za-z0-9_.\\u3400-\\u9fff]*)$")

data class EditorMeta(
    val docId: Long,
    val revision: Long,
    val lineCount: Int,
    val cursorPos: Int,
    val cursorLine: Int,
    val cursorCol: Int,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val dirty: Boolean,
    val charCount: Int,
    val hasSelection: Boolean = false,
)

/**
 * Custom Android View that renders only the visible lines of a document owned by
 * the Rust core. The Rust side owns the text, undo stack, line index and syntax
 * tokens; this view owns scrolling, painting, cursor and IME input.
 *
 * Rendering is O(visible lines): long documents (tens of thousands of lines) cost
 * the same per frame as short ones.
 */
class CodeEditorView(context: Context) : View(context) {

    interface Listener {
        fun onMetaChanged(meta: EditorMeta)
        fun onError(message: String)
        /** Called when the user taps the text area and this view takes input focus. */
        fun onEditorTapped()
        /** Short info message for the UI toast (copied / cut / pasted …). */
        fun onMessage(message: String) {}
        /** Two-finger pinch changed the editor font size (to be persisted by the UI). */
        fun onFontSizeChanged(sp: Float) {}
        /** Single-finger swipe starting near the left edge and moving right. */
        fun onEdgeSwipeRight() {}
        /** Single-finger swipe starting near the right edge and moving left. */
        fun onEdgeSwipeLeft() {}
        /** Long press on a `ROOT:…` file reference: raw link text + relative path. */
        fun onRootLinkLongPress(rawLink: String, relative: String) {}
    }

    var listener: Listener? = null

    // ---- document state (mirrors the Rust document) ----
    private var docId: Long = -1
    private var revision = -1L
    private var lineCount = 1
    private var charCount = 0
    private var cursorPos = 0
    private var cursorLine = 0
    private var cursorRawCol = 0
    private var canUndo = false
    private var canRedo = false
    private var dirty = false

    // ---- selection (UTF-16 offsets; anchor + cursor-as-focus) ----
    private var selAnchor = -1
    private var selAnchorLine = 0
    private var selAnchorCol = 0
    private var pendingAnchor: Int? = null

    val boundDocId: Long get() = docId

    // ---- metrics (font size is adjustable at runtime) ----
    private val density = resources.displayMetrics.density
    private var fontSp = 14.5f
    private var textSizePx = 14.5f * resources.displayMetrics.scaledDensity
    /** Height of the code text row (without the inline annotation strip). */
    private var baseLineHeight = textSizePx * 1.5f
    /** Extra strip below each code line used by inline annotations (0 when off). */
    private var annotationHeight = 0f
    /** Full row pitch = code row + annotation strip. */
    private var lineHeight = baseLineHeight
    private val padH = 8f * density
    private val tabSpaces = 4
    private val cursorWidth = max(2f * density, 2.5f)
    private var gutterWidth = 0f
    /** Horizontal padding around the line-number text in the gutter. */
    private val gutterPad = 5f * density
    private var gutterDigitWidth = 0f
    private val handleRadius = 9.5f * density
    private val handleStem = 18f * density

    // ---- paints ----
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        color = Palette.TokenColors[0]
    }
    private var charWidth: Float = 0f
    private val tokenPaints: Array<Paint> = Array(14) { kind ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
            color = Palette.TokenColors[kind.coerceIn(0, 13)]
            if (kind == 6) textSkewX = -0.12f // comments slightly italic
        }
    }
    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx * 0.82f
        textAlign = Paint.Align.RIGHT
    }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx * 0.9f
    }
    private val gutterBgPaint = Paint().apply { color = Palette.Panel.toArgb() }
    private val dividerPaint = Paint().apply { color = Palette.Line.toArgb() }
    private val currentLinePaint = Paint().apply { color = 0x0DFFFFFF }
    private val cursorPaint = Paint().apply { color = Palette.Accent.toArgb() }
    // ZCode find tokens: --color-find-highlight (#542500) / --color-find-highlight-active (#ff8a30)
    private val matchPaint = Paint().apply { color = 0xB3542500.toInt() }
    private val currentMatchPaint = Paint().apply { color = 0x99FF8A30.toInt() }
    private val composingBgPaint = Paint().apply { color = Palette.PanelActive.toArgb() }
    // Inline annotation under each code line (code-table translation / logic gloss).
    private var annotationsEnabled = false
    private val annotationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 10f * resources.displayMetrics.scaledDensity
        color = Palette.TextLow.toArgb()
    }
    private val rootLinkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Accent.toArgb()
        strokeWidth = 1.35f * density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    /** Semantic error text (RW unit-code validation) — red overrides token colour. */
    private val errorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        color = Palette.Danger.toArgb()
    }
    /** 0-based line -> validation issues on that line. */
    private var rwIssuesByLine: Map<Int, List<RwIssue>> = emptyMap()
    private var macroCtx: RwDocContext? = null
    private var macroCtxRevision = -1L
    private val rootLinkRegex = Regex("(?i)(?<![A-Za-z0-9_])ROOT:([^\\s,;\"'<>|\\]\\)}]+)")
    private val composingBorderPaint = Paint().apply {
        color = Palette.Accent.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val selectionPaint = Paint().apply { color = 0x5C4099FF }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.Accent.toArgb() }
    private val handleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
    private val handleShadowSoftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
    private val handleDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt() }

    // ---- Rusted Warfare mod-code completion popup ----
    private var completionEnabled = false
    private val completionItems = ArrayList<RwItem>()
    private var completionStart = -1
    private var completionEnd = -1
    private var completionSelected = 0
    /** Row currently pressed inside the popup, -1 when the touch is not on the popup. */
    private var completionTapRow = -1
    private val completionRowH = 20f * density
    private val completionPad = 2f * density
    private val completionVisibleRows = 6
    private var completionScrollY = 0f
    private var completionTouchActive = false
    private var completionDragging = false
    private var completionDownY = 0f
    private var completionStartScrollY = 0f
    private val popupScroller = OverScroller(context)
    private var popupLeft = 0f
    private var popupTop = 0f
    private var popupWidth = 0f
    private var popupHeight = 0f
    private val popupShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    private val popupShadowRect = RectF()
    private val popupBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.PanelHi.toArgb() }
    private val popupBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.LineStrong.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val popupSelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.AccentSoft.toArgb() }
    private val popupSelBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.Accent.toArgb() }
    private val popupScrollPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80ADADAD.toInt() }
    private val popupMonoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 12f * resources.displayMetrics.scaledDensity
        color = Palette.TextHi.toArgb()
    }
    private val popupTransPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 10f * resources.displayMetrics.scaledDensity
        color = Palette.TextMid.toArgb()
    }

    // ---- scroll (named scrollPx* to avoid clashing with View.scrollX/scrollY) ----
    private var scrollPxX = 0f
    private var scrollPxY = 0f
    private val scrollMemory = HashMap<Long, Pair<Float, Float>>()

    // ---- visible window cache ----
    private var cacheFirst = -1
    private var cacheCount = 0
    private var cacheRevision = -1L
    private var cacheLines: List<DisplayLine> = emptyList()
    private var cacheTokens: Array<IntArray> = emptyArray()
    private var cacheStarts: IntArray = IntArray(0)
    private var windowMaxCells = 0
    /** Longest line display cells across the entire document (Rust side, cached per revision). */
    private var docMaxCells = 0
    private var docMaxCellsRevision = -1L

    // ---- search highlights (global UTF-16 positions, pairs) ----
    private var highlightRanges: IntArray? = null
    private var currentHighlightStart = -1

    // ---- IME ----
    private var composing = ""
    private var blinkOn = true
    private val blinkHandler = Handler(Looper.getMainLooper())
    private val blinkRunnable = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            invalidate()
            if (isFocused) blinkHandler.postDelayed(this, 530)
        }
    }

    // ---- touch ----
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val scroller = OverScroller(context)
    private val velocityTracker = VelocityTracker.obtain()
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downTime = 0L
    private var dragging = false
    private var flinging = false
    /** 0 = none, 1 = dragging the anchor handle, 2 = dragging the focus handle. */
    private var handleDrag = 0
    private var longPressRunnable: Runnable? = null
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    // two-finger pinch zoom (font size)
    private var edgeSwipeCandidate = false
    private var edgeSwipeLeftCandidate = false
    private var pinching = false
    private var pinchStartSpan = 1f
    private var pinchStartFont = 14.5f
    private var pinchDocLineF = 0f
    private var pinchDocCellF = 0f
    private var suppressDragUntilUp = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Palette.Ink.toArgb())
        applyFontMetrics(fontSp)
    }

    // =====================================================================
    // Font metrics / selection helpers
    // =====================================================================

    private fun applyFontMetrics(sp: Float) {
        fontSp = sp
        val scaled = resources.displayMetrics.scaledDensity
        textSizePx = sp * scaled
        baseLineHeight = textSizePx * 1.5f
        annotationPaint.textSize = (sp * 0.68f).coerceIn(8.5f, 13f) * scaled
        annotationHeight = if (annotationsEnabled) annotationPaint.textSize * 1.5f else 0f
        lineHeight = baseLineHeight + annotationHeight
        textPaint.textSize = textSizePx
        for (p in tokenPaints) p.textSize = textSizePx
        errorPaint.textSize = textSizePx
        gutterPaint.textSize = textSizePx * 0.82f
        gutterDigitWidth = gutterPaint.measureText("0")
        chipPaint.textSize = textSizePx * 0.9f
        charWidth = textPaint.measureText("M")
    }

    /** Adjust editor font size (sp). Persisted by the caller (AppState prefs). */
    fun setFontSize(sp: Float) {
        if (abs(sp - fontSp) < 0.01f) return
        applyFontMetrics(sp)
        invalidateCache()
        invalidate()
        if (docId >= 0) refreshFromNative(keepCursorVisible = true)
    }

    fun currentFontSize(): Float = fontSp

    /** Enable/disable Rusted Warfare mod-code completion for the bound document. */
    fun setCompletionEnabled(enabled: Boolean) {
        if (completionEnabled == enabled) return
        completionEnabled = enabled
        if (enabled) RwCompletion.ensureLoaded(context) else hideCompletion()
    }

    /** Show/hide small code-table + boolean-logic annotations under each line. */
    fun setAnnotationsEnabled(enabled: Boolean) {
        if (annotationsEnabled == enabled) return
        annotationsEnabled = enabled
        if (enabled) RwCompletion.ensureLoaded(context)
        applyFontMetrics(fontSp)
        invalidateCache()
        if (docId >= 0) refreshFromNative(keepCursorVisible = true) else invalidate()
    }

    /** Update red validation ranges for the current document (called after every edit). */
    fun setDiagnostics(issues: List<RwIssue>) {
        val next = if (issues.isEmpty()) emptyMap() else issues.groupBy { it.line }
        if (next == rwIssuesByLine) return
        rwIssuesByLine = next
        invalidate()
    }

    private fun hasSelection(): Boolean = selAnchor >= 0 && selAnchor != cursorPos

    /** Selected `[start, end)` in UTF-16 offsets, or null when there is no selection. */
    private fun selectionBounds(): Pair<Int, Int>? {
        if (!hasSelection()) return null
        val a = selAnchor
        val b = cursorPos
        return if (a < b) Pair(a, b) else Pair(b, a)
    }

    fun hasSelectionPublic(): Boolean = hasSelection()

    private fun selectRange(anchor: Int, focus: Int) {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            pendingAnchor = anchor
            NativeBridge.nativeSetCursor(docId, focus.coerceIn(0, charCount))
            refreshFromNative(keepCursorVisible = false, preserveSelection = true)
        } catch (e: Exception) {
            pendingAnchor = null
            report(e)
        }
    }

    /** Knob (circle center) of a selection handle for `(line, rawCol)` in view coordinates. */
    private fun handleKnobAt(line: Int, rawCol: Int, textLeft: Float): Pair<Float, Float>? {
        val dl = cacheLines.getOrNull(line - cacheFirst) ?: return null
        val col = rawCol.coerceIn(0, dl.rawLen)
        val disp = dl.rawToDisp[col]
        val x = textLeft + dl.cellAt[disp] * charWidth - scrollPxX
        val y = line * lineHeight - scrollPxY + baseLineHeight + handleStem
        return Pair(x, y)
    }

    // =====================================================================
    // Display model
    // =====================================================================

    private data class RootLink(
        val rawStart: Int,
        val rawEnd: Int,
        val rawLink: String,
        val relative: String,
    )

    private class DisplayLine(
        val rawLen: Int,
        val display: String,
        val rawToDisp: IntArray,
        val dispToRaw: IntArray,
        val cellAt: IntArray,
        val cells: Int,
        val annotation: String = "",
        val rootLinks: List<RootLink> = emptyList(),
    )

    private fun buildDisplayLine(raw: String): DisplayLine {
        val sb = StringBuilder(raw.length + 8)
        val rawToDisp = IntArray(raw.length + 1)
        val dispToRaw = ArrayList<Int>(raw.length + 8)
        val cellVals = ArrayList<Int>(raw.length + 8)
        var cells = 0
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val cc = Character.charCount(cp)
            if (cp == '\t'.code) {
                val startDi = sb.length
                for (k in 0 until tabSpaces) {
                    sb.append(' ')
                    dispToRaw.add(i)
                    cellVals.add(cells)
                    cells += 1
                }
                rawToDisp[i] = startDi
                if (cc > 1) rawToDisp[i + 1] = startDi + tabSpaces
            } else {
                val startDi = sb.length
                for (k in 0 until cc) rawToDisp[i + k] = startDi + k
                sb.appendCodePoint(cp)
                val w = if (isWide(cp)) 2 else 1
                dispToRaw.add(i)
                cellVals.add(cells)
                if (cc == 2) {
                    dispToRaw.add(i)
                    cellVals.add(cells)
                }
                cells += w
            }
            i += cc
        }
        rawToDisp[raw.length] = sb.length
        dispToRaw.add(raw.length)
        cellVals.add(cells)
        return DisplayLine(
            rawLen = raw.length,
            display = sb.toString(),
            rawToDisp = rawToDisp,
            dispToRaw = dispToRaw.toIntArray(),
            cellAt = cellVals.toIntArray(),
            cells = cells,
            // Inline annotations keep only the part before `·` (no trailing summary/notes).
            annotation = if (annotationsEnabled) {
                RwAnnotations.describe(raw, macroCtx).substringBefore("·").trim()
            } else "",
            rootLinks = if (annotationsEnabled) parseRootLinks(raw) else emptyList(),
        )
    }

    private fun parseRootLinks(raw: String): List<RootLink> {
        if (!raw.contains("ROOT:", ignoreCase = true)) return emptyList()
        val out = ArrayList<RootLink>()
        for (m in rootLinkRegex.findAll(raw)) {
            val rel = m.groupValues[1]
            if (rel.isNotEmpty()) {
                out.add(RootLink(m.range.first, m.range.last + 1, m.value, rel))
            }
        }
        return out
    }

    private fun isWide(cp: Int): Boolean {
        return (cp in 0x1100..0x115F) ||
            (cp in 0x2E80..0xA4CF) ||
            (cp in 0xAC00..0xD7A3) ||
            (cp in 0xF900..0xFAFF) ||
            (cp in 0xFE30..0xFE4F) ||
            (cp in 0xFF00..0xFF60) ||
            (cp in 0xFFE0..0xFFE6) ||
            (cp in 0x1F300..0x1FAFF) ||
            (cp in 0x20000..0x3FFFD)
    }

    private fun lowerBoundCells(cellAt: IntArray, target: Int): Int {
        var lo = 0
        var hi = cellAt.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cellAt[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun parseTokens(packed: IntArray, count: Int): Array<IntArray> {
        val out = Array(count) { IntArray(0) }
        var i = 0
        for (line in 0 until count) {
            if (i >= packed.size) break
            val n = packed[i]
            i += 1
            val need = n * 3
            if (n <= 0 || i + need > packed.size) {
                i += need
                continue
            }
            out[line] = packed.copyOfRange(i, i + need)
            i += need
        }
        return out
    }

    // =====================================================================
    // Window loading
    // =====================================================================

    private fun invalidateCache() {
        cacheFirst = -1
        cacheCount = 0
        cacheRevision = -1L
        cacheLines = emptyList()
        cacheTokens = emptyArray()
        cacheStarts = IntArray(0)
        windowMaxCells = 0
        macroCtx = null
        macroCtxRevision = -1L
    }

    private fun updateGutter() {
        // Size the gutter from the actual line-number string: the current digit
        // count at the gutter's (smaller) font metrics, plus tight side padding.
        val digits = max(2, lineCount.toString().length)
        if (gutterDigitWidth <= 0f) gutterDigitWidth = gutterPaint.measureText("0")
        gutterWidth = gutterPad * 2f + digits * gutterDigitWidth
        gutterPaint.color = Palette.TextLow.toArgb()
    }

    private fun ensureWindow(atScrollY: Float = scrollPxY) {
        if (docId < 0 || width == 0 || height == 0) return
        val lh = lineHeight
        val firstVisible = (atScrollY / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        val visibleLines = (height / lh).toInt().coerceAtLeast(1) + 2
        val needFirst = (firstVisible - 1).coerceAtLeast(0)
        val needEnd = (firstVisible + visibleLines + 1).coerceAtMost(lineCount)
        val count = (needEnd - needFirst).coerceAtLeast(1)
        if (cacheRevision == revision && cacheFirst == needFirst && cacheCount >= count) return
        try {
            val joined = NativeBridge.nativeGetLines(docId, needFirst, count)
            var raw = joined.split("\n", limit = count)
            raw = if (raw.size >= count) raw.take(count) else raw + List(count - raw.size) { "" }
            val packed = NativeBridge.nativeGetTokens(docId, needFirst, count)
            val starts = NativeBridge.nativeLineStarts(docId, needFirst, count)
            if (annotationsEnabled && (macroCtx == null || macroCtxRevision != revision)) {
                macroCtx = try {
                    if (charCount in 0..600_000) {
                        RwAnnotations.scanContext(NativeBridge.nativeGetText(docId, 0, charCount))
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    null
                }
                macroCtxRevision = revision
            }
            val lines = raw.map { buildDisplayLine(it) }
            cacheLines = lines
            cacheTokens = parseTokens(packed, count)
            cacheStarts = starts
            cacheFirst = needFirst
            cacheCount = count
            cacheRevision = revision
            windowMaxCells = lines.maxOfOrNull { it.cells } ?: 0
        } catch (e: Exception) {
            report(e)
        }
    }

    private fun maxScrollY(): Float = max(0f, lineCount * lineHeight - height)

    /** Widest line anywhere in the document, not just the loaded screen window. */
    private fun longestLineCells(): Int = max(docMaxCells, windowMaxCells)

    private fun maxScrollX(): Float {
        val textW = width - gutterWidth
        return max(0f, longestLineCells() * charWidth + padH * 2f - textW)
    }

    private fun clampScroll() {
        scrollPxY = scrollPxY.coerceIn(0f, maxScrollY())
        scrollPxX = scrollPxX.coerceIn(0f, maxScrollX())
    }

    // =====================================================================
    // Drawing
    // =====================================================================

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (docId >= 0) {
            invalidateCache()
            refreshFromNative(keepCursorVisible = true)
        }
    }

    override fun onDraw(canvas: Canvas) {
        // Compose's interop draw may hand us a canvas that is not clipped to this
        // view's bounds; clip explicitly so drawColor never paints over sibling UI.
        val saved = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        drawEditor(canvas)
        drawCompletion(canvas)
        canvas.restoreToCount(saved)
    }

    private fun drawEditor(canvas: Canvas) {
        canvas.drawColor(Palette.Ink.toArgb())
        if (docId < 0) return
        updateGutter()
        val w = width.toFloat()
        val h = height.toFloat()
        val lh = lineHeight
        val fm = textPaint.fontMetrics
        ensureWindow()

        // gutter background + 1px divider
        canvas.drawRect(0f, 0f, gutterWidth, h, gutterBgPaint)
        canvas.drawRect(gutterWidth - 1f, 0f, gutterWidth, h, dividerPaint)

        val first = (scrollPxY / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        val last = ((scrollPxY + h) / lh).toInt().coerceAtMost(lineCount - 1)
        if (cacheFirst < 0 || cacheLines.isEmpty()) return

        val textLeft = gutterWidth + padH

        // current line background (text area only)
        val curTop = cursorLine * lh - scrollPxY
        if (cursorLine in first..last) {
            canvas.drawRect(gutterWidth, curTop, w, curTop + lh, currentLinePaint)
        }

        // gutter line numbers (stay fixed while scrolling horizontally)
        for (lineNo in first..last) {
            val rel = lineNo - cacheFirst
            if (rel < 0 || rel >= cacheLines.size) continue
            val top = lineNo * lh - scrollPxY
            val baseline = top + (baseLineHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent
            gutterPaint.color = when {
                rwIssuesByLine[lineNo]?.isNotEmpty() == true -> Palette.Danger.toArgb()
                lineNo == cursorLine -> Palette.Accent.toArgb()
                else -> Palette.TextLow.toArgb()
            }
            canvas.drawText((lineNo + 1).toString(), gutterWidth - gutterPad, baseline, gutterPaint)
        }

        canvas.save()
        canvas.clipRect(gutterWidth, 0f, w, h)
        canvas.save()
        canvas.translate(textLeft - scrollPxX, 0f)

        val startCell = max(0, (scrollPxX / charWidth).toInt() - 1)
        val endCell = startCell + ((w - gutterWidth) / charWidth).toInt() + 3

        for (lineNo in first..last) {
            val rel = lineNo - cacheFirst
            if (rel < 0 || rel >= cacheLines.size) continue
            val dl = cacheLines[rel]
            val top = lineNo * lh - scrollPxY
            val baseline = top + (baseLineHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent

            drawSearchHighlights(canvas, dl, cacheStarts.getOrElse(rel) { -1 }, top, baseLineHeight)
            drawSelectionHighlight(canvas, dl, cacheStarts.getOrElse(rel) { -1 }, top, baseLineHeight)

            // Small inline annotation row under the code line — anchored to the
            // content's left edge (local x = 0, scrolls horizontally with the code),
            // not pinned to the screen viewport.
            if (annotationsEnabled && dl.annotation.isNotEmpty()) {
                val afm = annotationPaint.fontMetrics
                val annTop = top + baseLineHeight
                val annBase = annTop + (annotationHeight - (afm.descent - afm.ascent)) / 2f - afm.ascent
                canvas.drawText(dl.annotation, 0f, annBase, annotationPaint)
            }

            if (dl.cells == 0 || dl.display.isEmpty()) continue

            var sIdx = lowerBoundCells(dl.cellAt, startCell).coerceIn(0, dl.display.length)
            var eIdx = lowerBoundCells(dl.cellAt, endCell).coerceIn(0, dl.display.length)
            while (sIdx < eIdx && sIdx > 0 && Character.isLowSurrogate(dl.display[sIdx])) sIdx -= 1
            while (eIdx < dl.display.length && Character.isLowSurrogate(dl.display[eIdx])) eIdx += 1
            if (sIdx >= eIdx) continue

            // Draw the visible slice EXACTLY ONCE, split into plain / token runs.
            // (Drawing the whole line first and then over-drawing colored tokens made
            // Skia's per-run glyph advances disagree with our cell grid by a fraction
            // of a pixel, which showed up as ghosted / doubled glyphs.)
            val tk = cacheTokens.getOrElse(rel) { IntArray(0) }
            val errSpans = lineErrorSpans(dl, lineNo)
            var cursorIdx = sIdx
            var t = 0
            while (t + 2 < tk.size) {
                val tStart = tk[t]
                val tLen = tk[t + 1]
                val kind = tk[t + 2]
                val tEnd = min(tStart + tLen, dl.rawLen)
                if (tStart in 0..dl.rawLen && tEnd > tStart) {
                    var ds = dl.rawToDisp[tStart]
                    var de = dl.rawToDisp[tEnd]
                    if (de > sIdx && ds < eIdx) {
                        if (ds < sIdx) ds = sIdx
                        if (de > eIdx) de = eIdx
                        while (ds < de && ds > 0 && Character.isLowSurrogate(dl.display[ds])) ds -= 1
                        while (de < dl.display.length && de > ds && Character.isLowSurrogate(dl.display[de])) de += 1
                        if (ds < de) {
                            if (ds > cursorIdx) {
                                drawRunStyled(canvas, dl, cursorIdx, ds, baseline, textPaint, errSpans)
                            }
                            val runStart = max(ds, cursorIdx)
                            if (runStart < de) {
                                drawRunStyled(
                                    canvas, dl, runStart, de, baseline,
                                    tokenPaints[kind.coerceIn(0, 13)], errSpans,
                                )
                                cursorIdx = de
                            }
                        }
                    }
                }
                t += 3
            }
            if (cursorIdx < eIdx) {
                drawRunStyled(canvas, dl, cursorIdx, eIdx, baseline, textPaint, errSpans)
            }
            // Underline ROOT: file references.
            if (dl.rootLinks.isNotEmpty()) {
                val uy = baseline + 3f * density
                for (link in dl.rootLinks) {
                    if (link.rawStart < 0 || link.rawEnd > dl.rawLen || link.rawEnd <= link.rawStart) continue
                    val ds0 = dl.rawToDisp[link.rawStart]
                    val de0 = dl.rawToDisp[link.rawEnd]
                    if (de0 > sIdx && ds0 < eIdx) {
                        val x1 = dl.cellAt[ds0.coerceIn(0, dl.cellAt.size - 1)] * charWidth
                        val x2 = dl.cellAt[de0.coerceIn(0, dl.cellAt.size - 1)] * charWidth
                        if (x2 > x1) canvas.drawLine(x1, uy, x2, uy, rootLinkPaint)
                    }
                }
            }
        }

        // cursor + IME composing chip
        if (cursorLine in first..last) {
            val rel = cursorLine - cacheFirst
            if (rel in cacheLines.indices) {
                val dl = cacheLines[rel]
                val rawCol = cursorRawCol.coerceIn(0, dl.rawLen)
                val dispCol = dl.rawToDisp[rawCol]
                val cx = dl.cellAt[dispCol] * charWidth
                val top = cursorLine * lh - scrollPxY
                if (isFocused && blinkOn) {
                    canvas.drawRect(cx, top + 2f * density, cx + cursorWidth, top + baseLineHeight - 2f * density, cursorPaint)
                }
                if (composing.isNotEmpty()) {
                    drawComposing(canvas, cx, top, baseLineHeight, textLeft + (w - gutterWidth) + scrollPxX)
                }
            }
        }

        canvas.restore()
        // Selection handles live in screen coordinates (clipped to the text area).
        if (hasSelection()) drawSelectionHandles(canvas, textLeft)
        canvas.restore()
    }

    /** Draw one contiguous run of glyphs, never splitting surrogate pairs. */
    private fun drawRun(canvas: Canvas, dl: DisplayLine, start: Int, end: Int, baseline: Float, paint: Paint) {
        if (end <= start) return
        var s = start
        var e = end
        if (s > 0 && s < dl.display.length && Character.isLowSurrogate(dl.display[s])) s -= 1
        if (e < dl.display.length && Character.isLowSurrogate(dl.display[e])) e += 1
        if (e <= s) return
        canvas.drawText(dl.display, s, e, dl.cellAt[s] * charWidth, baseline, paint)
    }

    /** Display-index spans of validation errors on one line (merged, sorted). */
    private fun lineErrorSpans(dl: DisplayLine, lineNo: Int): List<Pair<Int, Int>>? {
        val issues = rwIssuesByLine[lineNo] ?: return null
        if (issues.isEmpty()) return null
        val raw = ArrayList<Pair<Int, Int>>(issues.size)
        for (issue in issues) {
            var rs = issue.startCol.coerceIn(0, dl.rawLen)
            var re = issue.endCol.coerceIn(rs, dl.rawLen)
            if (re == rs) {
                if (rs < dl.rawLen) re = rs + 1 else if (rs > 0) rs -= 1 else continue
            }
            val ds = dl.rawToDisp[rs]
            val de = dl.rawToDisp[re]
            if (de > ds) raw.add(Pair(ds, de))
        }
        if (raw.isEmpty()) return null
        raw.sortBy { it.first }
        val merged = ArrayList<Pair<Int, Int>>(raw.size)
        for (p in raw) {
            if (merged.isNotEmpty() && p.first <= merged.last().second) {
                val last = merged[merged.size - 1]
                val end = max(last.second, p.second)
                if (end != last.second) merged[merged.size - 1] = Pair(last.first, end)
            } else {
                merged.add(p)
            }
        }
        return merged
    }

    /** Draw a run split by error spans: normal text uses [paint], error slices use red. */
    private fun drawRunStyled(
        canvas: Canvas,
        dl: DisplayLine,
        start: Int,
        end: Int,
        baseline: Float,
        paint: Paint,
        errSpans: List<Pair<Int, Int>>?,
    ) {
        if (end <= start) return
        if (errSpans.isNullOrEmpty()) {
            drawRun(canvas, dl, start, end, baseline, paint)
            return
        }
        var cur = start
        for ((es, ee) in errSpans) {
            if (ee <= cur) continue
            if (es >= end) break
            if (es > cur) {
                val normalEnd = min(es, end)
                if (normalEnd > cur) drawRun(canvas, dl, cur, normalEnd, baseline, paint)
                cur = normalEnd
            }
            if (cur >= end) break
            val ovS = max(cur, es)
            val ovE = min(end, ee)
            if (ovE > ovS) {
                drawRun(canvas, dl, ovS, ovE, baseline, errorPaint)
                cur = ovE
            }
        }
        if (cur < end) drawRun(canvas, dl, cur, end, baseline, paint)
    }

    private fun drawSelectionHighlight(canvas: Canvas, dl: DisplayLine, lineStart: Int, top: Float, lh: Float) {
        val bounds = selectionBounds() ?: return
        if (lineStart < 0) return
        val lineEnd = lineStart + dl.rawLen
        val cs = max(bounds.first, lineStart)
        val ce = min(bounds.second, lineEnd)
        if (ce > cs) {
            val ds = dl.rawToDisp[(cs - lineStart).coerceIn(0, dl.rawLen)]
            val de = dl.rawToDisp[(ce - lineStart).coerceIn(0, dl.rawLen)]
            canvas.drawRect(dl.cellAt[ds] * charWidth, top, dl.cellAt[de] * charWidth, top + lh, selectionPaint)
        }
    }

    /** Teardrop selection-handle path: pointed tail at the text edge + round bulb below. */
    private fun handlePath(x: Float, tipY: Float, knobY: Float, r: Float): Path {
        val p = Path()
        p.moveTo(x, tipY)
        p.cubicTo(
            x - r * 0.14f, tipY + (knobY - tipY) * 0.56f,
            x - r, knobY - r * 0.86f,
            x - r, knobY,
        )
        p.arcTo(RectF(x - r, knobY - r, x + r, knobY + r), 180f, -180f, false)
        p.cubicTo(
            x + r, knobY - r * 0.86f,
            x + r * 0.14f, tipY + (knobY - tipY) * 0.56f,
            x, tipY,
        )
        p.close()
        return p
    }

    private fun drawSelectionHandles(canvas: Canvas, textLeft: Float) {
        val anchors = listOf(Pair(selAnchorLine, selAnchorCol), Pair(cursorLine, cursorRawCol))
        for ((line, col) in anchors) {
            val p = handleKnobAt(line, col, textLeft) ?: continue
            val (x, knobY) = p
            val tipY = knobY - handleStem
            val path = handlePath(x, tipY, knobY, handleRadius)
            // Layered flat drop shadow (two offsets, no blur filter → cheap and consistent).
            canvas.save()
            canvas.translate(0f, 3.5f * density)
            canvas.drawPath(path, handleShadowSoftPaint)
            canvas.translate(0f, -1.5f * density)
            canvas.drawPath(path, handleShadowPaint)
            canvas.restore()
            // Solid ZCode accent fill + crisp white centre pin dot.
            canvas.drawPath(path, handlePaint)
            canvas.drawCircle(x, knobY, handleRadius * 0.31f, handleDotPaint)
        }
    }

    private fun drawComposing(canvas: Canvas, cursorX: Float, top: Float, lh: Float, contentRight: Float) {
        val fm = chipPaint.fontMetrics
        val tw = chipPaint.measureText(composing)
        val chipW = tw + 12f * density
        val chipH = textSizePx + 8f * density
        var x = cursorX + 4f * density
        if (x + chipW > contentRight - 4f * density) x = (contentRight - chipW - 4f * density).coerceAtLeast(0f)
        var y = top - chipH - 2f * density
        if (y < 2f * density) y = top + lh - 2f * density
        val r = 6f * density
        canvas.drawRoundRect(x, y, x + chipW, y + chipH, r, r, composingBgPaint)
        canvas.drawRoundRect(x, y, x + chipW, y + chipH, r, r, composingBorderPaint)
        chipPaint.color = Palette.Accent.toArgb()
        canvas.drawText(composing, x + 6f * density, y + (chipH - (fm.descent - fm.ascent)) / 2f - fm.ascent, chipPaint)
    }

    private fun drawSearchHighlights(canvas: Canvas, dl: DisplayLine, lineStart: Int, top: Float, lh: Float) {
        val ranges = highlightRanges ?: return
        if (lineStart < 0 || ranges.isEmpty()) return
        val lineEnd = lineStart + dl.rawLen
        val count = ranges.size / 2
        // binary search first match whose end > lineStart
        var lo = 0
        var hi = count - 1
        var first = count
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (ranges[mid * 2 + 1] > lineStart) {
                first = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        var m = first
        while (m < count) {
            val s = ranges[m * 2]
            val e = ranges[m * 2 + 1]
            if (s >= lineEnd) break
            val cs = max(s, lineStart)
            val ce = min(e, lineEnd)
            if (ce > cs) {
                val ds = dl.rawToDisp[(cs - lineStart).coerceIn(0, dl.rawLen)]
                val de = dl.rawToDisp[(ce - lineStart).coerceIn(0, dl.rawLen)]
                val paint = if (s == currentHighlightStart) currentMatchPaint else matchPaint
                canvas.drawRect(dl.cellAt[ds] * charWidth, top, dl.cellAt[de] * charWidth, top + lh, paint)
            }
            m += 1
        }
    }

    // =====================================================================
    // Rusted Warfare mod-code completion
    // =====================================================================

    private fun isCompletionWordChar(c: Char): Boolean =
        c.isLetterOrDigit() || c == '_' || c == '.' || c in '\u3400'..'\u9fff'

    /**
     * Recompute the popup from the text before the caret on the current line.
     * Runs only after edits inside the editor (not on taps / cursor moves).
     */
    private fun updateCompletion() {
        if (!completionEnabled || docId < 0 || hasSelection()) {
            hideCompletion()
            return
        }
        try {
            val lineStart = NativeBridge.nativeLineColToPos(docId, cursorLine, 0)
            val lineEnd = NativeBridge.nativeLineColToPos(docId, cursorLine, 1 shl 30)
            if (cursorPos < lineStart || cursorPos > lineEnd) {
                hideCompletion()
                return
            }
            val line = NativeBridge.nativeGetText(docId, lineStart, lineEnd)
            val col = cursorPos - lineStart
            if (col < 0 || col > line.length) {
                hideCompletion()
                return
            }
            val prefix = line.substring(0, col)
            val suffix = line.substring(col)
            val trimmed = prefix.trimStart()
            if (trimmed.startsWith("#") || trimmed.startsWith(";") ||
                trimmed.startsWith("//") || trimmed.startsWith("--")
            ) {
                hideCompletion()
                return
            }
            // Section header: `[` or `[partial` at the start of the line.
            val sec = COMPLETION_SECTION_RE.matchEntire(prefix)
            if (sec != null) {
                val q = sec.groupValues[1]
                val bracketIdx = prefix.length - q.length - 1
                var end = cursorPos
                val rb = suffix.indexOf(']')
                if (rb >= 0) end += rb + 1
                showCompletion(RwCompletion.searchSections(q), lineStart + bracketIdx, end)
                return
            }
            val m = COMPLETION_WORD_RE.find(prefix)
            if (m == null) {
                hideCompletion()
                return
            }
            val word = m.value
            if (word.length < 2 && !RwCompletion.hasCjk(word)) {
                hideCompletion()
                return
            }
            val before = prefix.substring(0, m.range.first)
            if (before.endsWith("/") || before.endsWith("\\")) {
                hideCompletion()
                return
            }
            val bt = before.trimEnd()
            val valuePos = bt.endsWith(":") || bt.endsWith("(") || bt.endsWith(",") ||
                bt.endsWith("=") || bt.endsWith("!") || bt.endsWith("&") || bt.endsWith("|") ||
                bt.endsWith("+") || bt.endsWith("-") || bt.endsWith("*") || bt.endsWith("/") ||
                bt.endsWith("%") || bt.endsWith("<") || bt.endsWith(">")
            var extra = 0
            while (extra < suffix.length && isCompletionWordChar(suffix[extra])) extra += 1
            showCompletion(
                RwCompletion.searchCode(word, includeKeys = !valuePos),
                lineStart + m.range.first,
                cursorPos + extra,
            )
        } catch (e: Exception) {
            hideCompletion()
        }
    }

    private fun showCompletion(items: List<RwItem>, start: Int, end: Int) {
        if (items.isEmpty() || start < 0 || end < start) {
            hideCompletion()
            return
        }
        completionItems.clear()
        completionItems.addAll(items)
        completionStart = start
        completionEnd = end
        completionSelected = 0
        completionTapRow = -1
        completionScrollY = 0f
        popupScroller.forceFinished(true)
        completionTouchActive = false
        completionDragging = false
        invalidate()
    }

    private fun hideCompletion() {
        if (completionStart < 0 && completionItems.isEmpty()) return
        completionItems.clear()
        completionStart = -1
        completionEnd = -1
        completionSelected = 0
        completionTapRow = -1
        completionScrollY = 0f
        popupScroller.forceFinished(true)
        completionTouchActive = false
        completionDragging = false
        invalidate()
    }

    private fun applyCompletion(index: Int) {
        val item = completionItems.getOrNull(index) ?: return
        val start = completionStart
        val end = completionEnd
        val id = docId
        hideCompletion()
        if (id < 0 || start < 0 || end < start) return
        try {
            NativeBridge.nativeReplace(id, start, end, item.insert)
            val target = (start + item.cursor.coerceIn(0, item.insert.length)).coerceIn(0, start + item.insert.length)
            NativeBridge.nativeSetCursor(id, target)
            refreshFromNative(keepCursorVisible = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    private fun completionMaxScroll(): Float {
        val n = completionItems.size
        val visible = min(n, completionVisibleRows)
        return max(0f, (n - visible) * completionRowH)
    }

    /** Compute the popup rectangle from the caret position; false when not drawable. */
    private fun layoutCompletion(): Boolean {
        if (completionItems.isEmpty() || completionStart < 0 || width == 0 || height == 0) return false
        val n = completionItems.size
        val visible = min(n, completionVisibleRows)
        popupHeight = completionPad * 2f + visible * completionRowH
        val margin = 6f * density
        val maxW = (width - margin * 2f).coerceAtLeast(120f * density)
        val minW = 210f * density
        popupWidth = min(maxW, max(minW, width * 0.70f)).coerceAtLeast(160f * density).coerceAtMost(maxW)
        ensureWindow()
        val dl = cacheLines.getOrNull(cursorLine - cacheFirst)
        val textLeft = gutterWidth + padH
        var cx = textLeft
        if (dl != null) {
            val rawCol = cursorRawCol.coerceIn(0, dl.rawLen)
            cx += dl.cellAt[dl.rawToDisp[rawCol]] * charWidth - scrollPxX
        }
        popupLeft = (cx - 10f * density).coerceIn(margin, max(margin, width - popupWidth - margin))
        val cursorTop = cursorLine * lineHeight - scrollPxY
        val cursorBottom = cursorTop + lineHeight
        var top = cursorBottom + 2f * density
        if (top + popupHeight > height - margin) top = cursorTop - popupHeight - 2f * density
        popupTop = top.coerceIn(margin, max(margin, height - popupHeight - margin))
        completionScrollY = completionScrollY.coerceIn(0f, completionMaxScroll())
        return true
    }

    private fun completionRowAt(y: Float): Int {
        val rel = (y - popupTop - completionPad + completionScrollY) / completionRowH
        return rel.toInt().coerceIn(0, completionItems.size - 1)
    }

    private fun drawCompletion(canvas: Canvas) {
        if (completionItems.isEmpty() || completionStart < 0) return
        if (!layoutCompletion()) return
        val d = density
        val left = popupLeft
        val top = popupTop
        val w = popupWidth
        val h = popupHeight
        val r = 8f * d
        // 与对话框 / 子菜单 / 侧栏同一套外部柔和投影：12 层外扩轮廓、半径 4.5dp、向下偏移 2.16dp、
        // strong(maxAlpha 0.70)。纯黑画笔的 alpha 由 drawSoftBottomShadow 逐层改写。
        popupShadowRect.set(left, top, left + w, top + h)
        canvas.drawSoftBottomShadow(popupShadowRect, r, d, popupShadowPaint, strong = true)
        canvas.drawRoundRect(left, top, left + w, top + h, r, r, popupBgPaint)
        canvas.drawRoundRect(left + 0.5f * d, top + 0.5f * d, left + w - 0.5f * d, top + h - 0.5f * d, r, r, popupBorderPaint)

        val rowsTop = top + completionPad
        val rowsBottom = top + h - completionPad
        val rowsLeft = left + 3f * d
        val rowsRight = left + w - 3f * d
        val fmMain = popupMonoPaint.fontMetrics
        val textX = left + 10f * d
        val rightPad = left + w - 8f * d

        val saved = canvas.save()
        canvas.clipRect(left + 1f * d, rowsTop, left + w - 1f * d, rowsBottom)
        for (i in completionItems.indices) {
            val item = completionItems[i]
            val rowTop = rowsTop + i * completionRowH - completionScrollY
            if (rowTop + completionRowH <= rowsTop || rowTop >= rowsBottom) continue
            if (i == completionSelected) {
                val sr = 4f * d
                canvas.drawRoundRect(rowsLeft, rowTop + 0.5f * d, rowsRight, rowTop + completionRowH - 0.5f * d, sr, sr, popupSelPaint)
                canvas.drawRoundRect(
                    rowsLeft + 1.5f * d, rowTop + 4f * d,
                    rowsLeft + 3.5f * d, rowTop + completionRowH - 4f * d,
                    1f * d, 1f * d, popupSelBarPaint,
                )
            }
            val baseline = rowTop + (completionRowH - (fmMain.descent - fmMain.ascent)) / 2f - fmMain.ascent
            val codeW = popupMonoPaint.measureText(item.code)
            canvas.drawText(item.code, textX, baseline, popupMonoPaint)
            if (item.trans.isNotEmpty()) {
                val tx = textX + codeW + 8f * d
                if (rightPad - tx > 16f * d) {
                    val saved2 = canvas.save()
                    canvas.clipRect(tx, rowTop, rightPad, rowTop + completionRowH)
                    canvas.drawText(item.trans, tx, baseline, popupTransPaint)
                    canvas.restoreToCount(saved2)
                }
            }
        }
        canvas.restoreToCount(saved)

        // Scrollbar thumb when there are more entries than visible rows.
        val n = completionItems.size
        if (n > completionVisibleRows) {
            val trackTop = rowsTop + 3f * d
            val trackH = (rowsBottom - rowsTop) - 6f * d
            val thumbH = max(12f * d, trackH * completionVisibleRows / n)
            val maxScroll = completionMaxScroll()
            val frac = if (maxScroll > 0f) completionScrollY / maxScroll else 0f
            val thumbTop = trackTop + (trackH - thumbH) * frac
            val sx = left + w - 4.5f * d
            val sw = 2f * d
            canvas.drawRoundRect(sx, thumbTop, sx + sw, thumbTop + thumbH, sw / 2f, sw / 2f, popupScrollPaint)
        }
    }

    // =====================================================================
    // State sync
    // =====================================================================

    private fun report(e: Exception) {
        listener?.onError(e.message ?: "操作失败")
    }

    private fun emitMeta() {
        listener?.onMetaChanged(
            EditorMeta(docId, revision, lineCount, cursorPos, cursorLine, cursorRawCol, canUndo, canRedo, dirty, charCount, hasSelection())
        )
    }

    private fun resetBlink() {
        blinkOn = true
        blinkHandler.removeCallbacks(blinkRunnable)
        if (isFocused) blinkHandler.postDelayed(blinkRunnable, 530)
    }

    /** Re-read document metadata (and cursor) from the Rust core, then redraw. */
    private fun refreshFromNative(
        keepCursorVisible: Boolean,
        preserveSelection: Boolean = false,
        updateCompletion: Boolean = false,
    ) {
        if (docId < 0) return
        try {
            val newRev = NativeBridge.nativeDocRevision(docId)
            val newLineCount = NativeBridge.nativeDocLineCount(docId)
            val newCursor = NativeBridge.nativeDocCursor(docId)
            val lr = NativeBridge.nativePosToLineCol(docId, newCursor)
            revision = newRev
            lineCount = max(1, newLineCount)
            cursorPos = newCursor
            cursorLine = lr[0]
            cursorRawCol = lr[1]
            charCount = NativeBridge.nativeDocCharCount(docId)
            if (docMaxCellsRevision != newRev) {
                docMaxCells = try {
                    NativeBridge.nativeDocMaxLineCells(docId, tabSpaces)
                } catch (e: Exception) {
                    0
                }
                docMaxCellsRevision = newRev
            }
            canUndo = NativeBridge.nativeDocCanUndo(docId)
            canRedo = NativeBridge.nativeDocCanRedo(docId)
            dirty = NativeBridge.nativeDocDirty(docId)
            // Selection: cleared by ordinary edits, kept when the UI is selecting/dragging.
            if (!preserveSelection) {
                selAnchor = -1
                pendingAnchor = null
            } else {
                val anchor = pendingAnchor
                pendingAnchor = null
                if (anchor != null) selAnchor = anchor.coerceIn(0, charCount)
                if (selAnchor >= 0) {
                    selAnchor = selAnchor.coerceIn(0, charCount)
                    val alr = NativeBridge.nativePosToLineCol(docId, selAnchor)
                    selAnchorLine = alr[0]
                    selAnchorCol = alr[1]
                    if (selAnchor == cursorPos) selAnchor = -1
                }
            }
            updateGutter()
            if (keepCursorVisible && height > 0) {
                val top = cursorLine * lineHeight
                val bottom = top + lineHeight
                if (top < scrollPxY) scrollPxY = top
                else if (bottom > scrollPxY + height) scrollPxY = bottom - height
                scrollPxY = scrollPxY.coerceIn(0f, maxScrollY())
            }
            ensureWindow()
            if (keepCursorVisible) keepCursorHorizontallyVisible()
            clampScroll()
            resetBlink()
            invalidate()
            emitMeta()
            // Non-edit refreshes (keyboard resize, font change, meta sync …) keep the
            // popup alive; callers that actually move the caret / change the document
            // hide it explicitly so typing is not interrupted by incidental refreshes.
            if (updateCompletion) updateCompletion()
        } catch (e: Exception) {
            report(e)
        }
    }

    private fun keepCursorHorizontallyVisible() {
        if (width == 0) return
        val rel = cursorLine - cacheFirst
        val dl = cacheLines.getOrNull(rel) ?: return
        val rawCol = cursorRawCol.coerceIn(0, dl.rawLen)
        val dispCol = dl.rawToDisp[rawCol]
        val cx = dl.cellAt[dispCol] * charWidth
        val avail = width - gutterWidth - padH * 2f
        if (avail <= charWidth) return
        val margin = 24f * density
        if (cx < scrollPxX + padH) scrollPxX = (cx - padH).coerceAtLeast(0f)
        else if (cx > scrollPxX + avail - margin) scrollPxX = cx - avail + margin
        scrollPxX = scrollPxX.coerceIn(0f, maxScrollX())
    }

    /** Bind the view to another document (or -1 to detach). */
    fun bind(newDocId: Long) {
        if (docId == newDocId) return
        if (docId >= 0) scrollMemory[docId] = Pair(scrollPxX, scrollPxY)
        docId = newDocId
        composing = ""
        invalidateCache()
        revision = -1L
        lineCount = 1
        charCount = 0
        docMaxCells = 0
        docMaxCellsRevision = -1L
        cursorPos = 0
        cursorLine = 0
        cursorRawCol = 0
        canUndo = false
        canRedo = false
        dirty = false
        selAnchor = -1
        pendingAnchor = null
        handleDrag = 0
        pinching = false
        suppressDragUntilUp = false
        rwIssuesByLine = emptyMap()
        completionItems.clear()
        completionStart = -1
        completionEnd = -1
        completionSelected = 0
        completionTapRow = -1
        completionScrollY = 0f
        popupScroller.forceFinished(true)
        completionTouchActive = false
        completionDragging = false
        scrollPxX = 0f
        scrollPxY = 0f
        if (newDocId < 0) {
            invalidate()
            return
        }
        // Soft fade + rise whenever a document is bound / a tab is switched to.
        animate().cancel()
        alpha = 0f
        translationY = 14f * density
        animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(240)
            .setInterpolator(DecelerateInterpolator())
            .start()
        scrollMemory[newDocId]?.let { (x, y) ->
            scrollPxX = x
            scrollPxY = y
            scrollMemory.remove(newDocId)
        }
        refreshFromNative(keepCursorVisible = true)
    }

    /** Call after the language was changed externally (tokens must be re-fetched). */
    fun onLanguageChanged() {
        invalidateCache()
        invalidate()
    }

    /** Re-read metadata/cursor from the core and redraw (used after tab switches). */
    fun refreshNow() {
        hideCompletion()
        refreshFromNative(keepCursorVisible = true)
    }

    fun currentMeta(): EditorMeta =
        EditorMeta(docId, revision, lineCount, cursorPos, cursorLine, cursorRawCol, canUndo, canRedo, dirty, charCount, hasSelection())

    // =====================================================================
    // Editing API (used by IME input, accessory bar and toolbar)
    // =====================================================================

    fun insertText(text: String) {
        if (docId < 0 || text.isEmpty()) return
        composing = ""
        try {
            val bounds = selectionBounds()
            if (bounds != null) {
                NativeBridge.nativeReplace(docId, bounds.first, bounds.second, text)
            } else {
                NativeBridge.nativeInsert(docId, cursorPos, text)
            }
            refreshFromNative(keepCursorVisible = true, updateCompletion = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    fun insertNewline() {
        if (docId < 0) return
        // Enter while the completion popup is open accepts the highlighted entry.
        if (completionStart >= 0 && completionItems.isNotEmpty()) {
            applyCompletion(completionSelected)
            return
        }
        composing = ""
        try {
            val bounds = selectionBounds()
            val pos = bounds?.first ?: cursorPos
            val lr = NativeBridge.nativePosToLineCol(docId, pos)
            val lineStart = NativeBridge.nativeLineColToPos(docId, lr[0], 0)
            val prefix = NativeBridge.nativeGetText(docId, lineStart, pos)
            val indent = prefix.takeWhile { it == ' ' || it == '\t' }
            val payload = "\n$indent"
            if (bounds != null) {
                NativeBridge.nativeReplace(docId, bounds.first, bounds.second, payload)
            } else {
                NativeBridge.nativeInsert(docId, cursorPos, payload)
            }
            refreshFromNative(keepCursorVisible = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    fun insertTab() {
        insertText(" ".repeat(tabSpaces))
    }

    fun deleteBackward() {
        if (docId < 0) return
        composing = ""
        try {
            val bounds = selectionBounds()
            if (bounds != null) {
                NativeBridge.nativeDelete(docId, bounds.first, bounds.second)
                refreshFromNative(keepCursorVisible = true, updateCompletion = true)
                return
            }
            if (cursorPos <= 0) {
                hideCompletion()
                return
            }
            var start = cursorPos - 1
            if (start > 0) {
                val prev = try {
                    NativeBridge.nativeGetText(docId, start - 1, cursorPos)
                } catch (e: Exception) {
                    ""
                }
                if (prev.length == 2 && Character.isHighSurrogate(prev[0]) && Character.isLowSurrogate(prev[1])) {
                    start -= 1
                }
            }
            NativeBridge.nativeDelete(docId, start, cursorPos)
            refreshFromNative(keepCursorVisible = true, updateCompletion = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    fun deleteForward() {
        if (docId < 0) return
        composing = ""
        try {
            val bounds = selectionBounds()
            if (bounds != null) {
                NativeBridge.nativeDelete(docId, bounds.first, bounds.second)
                refreshFromNative(keepCursorVisible = true, updateCompletion = true)
                return
            }
            if (cursorPos >= charCount) return
            var end = cursorPos + 1
            val next = try {
                NativeBridge.nativeGetText(docId, cursorPos, (cursorPos + 2).coerceAtMost(charCount))
            } catch (e: Exception) {
                ""
            }
            if (next.length == 2 && Character.isHighSurrogate(next[0]) && Character.isLowSurrogate(next[1])) {
                end = cursorPos + 2
            }
            NativeBridge.nativeDelete(docId, cursorPos, end)
            refreshFromNative(keepCursorVisible = true, updateCompletion = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    // ------------------------------------------------------- clipboard / selection

    fun copySelection(): Boolean {
        val bounds = selectionBounds() ?: return false
        return try {
            val text = NativeBridge.nativeGetText(docId, bounds.first, bounds.second)
            if (text.isEmpty()) return false
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("endmce", text))
            listener?.onMessage("已复制 ${text.length} 个字符")
            true
        } catch (e: Exception) {
            report(e)
            false
        }
    }

    fun cutSelection(): Boolean {
        val bounds = selectionBounds() ?: return false
        hideCompletion()
        return try {
            val text = NativeBridge.nativeGetText(docId, bounds.first, bounds.second)
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (text.isNotEmpty() && cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("endmce", text))
            }
            NativeBridge.nativeDelete(docId, bounds.first, bounds.second)
            refreshFromNative(keepCursorVisible = true)
            listener?.onMessage("已剪切 ${text.length} 个字符")
            true
        } catch (e: Exception) {
            report(e)
            false
        }
    }

    fun paste(): Boolean {
        if (docId < 0) return false
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val clip = cm.primaryClip
            val text = if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(context)?.toString() ?: ""
            } else {
                ""
            }
            if (text.isEmpty()) {
                listener?.onMessage("剪贴板为空")
                return false
            }
            insertText(text)
            listener?.onMessage("已粘贴")
            true
        } catch (e: Exception) {
            report(e)
            false
        }
    }

    fun selectAll() {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            val end = NativeBridge.nativeDocCharCount(docId)
            pendingAnchor = 0
            NativeBridge.nativeSetCursor(docId, end)
            refreshFromNative(keepCursorVisible = false, preserveSelection = true)
            listener?.onMessage("已全选")
        } catch (e: Exception) {
            pendingAnchor = null
            report(e)
        }
    }

    private fun clearSelection() {
        if (selAnchor != -1) {
            selAnchor = -1
            pendingAnchor = null
        }
    }

    /** Called by the UI "取消" action while a selection is active. */
    fun clearSelectionPublic() {
        if (selAnchor != -1) {
            clearSelection()
            invalidate()
            emitMeta()
        }
    }

    /** Currently selected text (UTF-16 range), or "" when there is no selection. */
    fun selectedText(): String {
        if (docId < 0) return ""
        val bounds = selectionBounds() ?: return ""
        return try {
            NativeBridge.nativeGetText(docId, bounds.first, bounds.second)
        } catch (e: Exception) {
            report(e)
            ""
        }
    }

    /** Replace the active selection (or insert at the caret) with generated text, one undo step. */
    fun replaceSelectionWith(text: String): Boolean {
        if (docId < 0) return false
        hideCompletion()
        composing = ""
        return try {
            val bounds = selectionBounds()
            if (bounds != null) {
                NativeBridge.nativeReplace(docId, bounds.first, bounds.second, text)
            } else {
                NativeBridge.nativeInsert(docId, cursorPos, text)
            }
            refreshFromNative(keepCursorVisible = true)
            true
        } catch (e: Exception) {
            report(e)
            false
        }
    }

    fun undo() {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            val p = NativeBridge.nativeUndo(docId)
            if (p >= 0) refreshFromNative(keepCursorVisible = true) else emitMeta()
        } catch (e: Exception) {
            report(e)
        }
    }

    fun redo() {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            val p = NativeBridge.nativeRedo(docId)
            if (p >= 0) refreshFromNative(keepCursorVisible = true) else emitMeta()
        } catch (e: Exception) {
            report(e)
        }
    }

    fun moveCursor(dx: Int, dy: Int) {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            if (dy != 0) {
                val lr = NativeBridge.nativePosToLineCol(docId, cursorPos)
                val targetLine = (lr[0] + dy).coerceIn(0, lineCount - 1)
                val pos = NativeBridge.nativeLineColToPos(docId, targetLine, lr[1])
                NativeBridge.nativeSetCursor(docId, pos)
            } else if (dx != 0) {
                var p = (cursorPos + dx).coerceIn(0, charCount)
                if (dx > 0 && p in 1 until charCount) {
                    val t = try {
                        NativeBridge.nativeGetText(docId, p - 1, p)
                    } catch (e: Exception) {
                        ""
                    }
                    if (t.length == 1 && Character.isHighSurrogate(t[0])) p += 1
                } else if (dx < 0 && p in 1 until charCount) {
                    val t = try {
                        NativeBridge.nativeGetText(docId, p, p + 1)
                    } catch (e: Exception) {
                        ""
                    }
                    if (t.length == 1 && Character.isLowSurrogate(t[0])) p -= 1
                }
                NativeBridge.nativeSetCursor(docId, p)
            }
            refreshFromNative(keepCursorVisible = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    fun moveToLineEdge(end: Boolean) {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            val lr = NativeBridge.nativePosToLineCol(docId, cursorPos)
            val pos = NativeBridge.nativeLineColToPos(docId, lr[0], if (end) 1 shl 30 else 0)
            NativeBridge.nativeSetCursor(docId, pos)
            refreshFromNative(keepCursorVisible = true)
        } catch (e: Exception) {
            report(e)
        }
    }

    /** Move the caret to an absolute UTF-16 position (used by search jumps) and glide there. */
    fun revealPosition(pos: Int) {
        if (docId < 0) return
        hideCompletion()
        composing = ""
        try {
            NativeBridge.nativeSetCursor(docId, pos)
            refreshFromNative(keepCursorVisible = false)
            if (height == 0 || width == 0) return
            val lh = lineHeight
            val targetY = (cursorLine * lh - height / 3f).coerceIn(0f, maxScrollY())
            // Load the window around the destination so the horizontal target is exact.
            ensureWindow(targetY)
            val dl = cacheLines.getOrNull(cursorLine - cacheFirst)
            var targetX = scrollPxX
            if (dl != null) {
                val rawCol = cursorRawCol.coerceIn(0, dl.rawLen)
                val cx = dl.cellAt[dl.rawToDisp[rawCol]] * charWidth
                val avail = width - gutterWidth - padH * 2f
                val maxX = maxScrollX()
                targetX = (cx - avail / 3f).coerceIn(0f, maxX)
            }
            smoothScrollTo(targetX, targetY)
            resetBlink()
        } catch (e: Exception) {
            report(e)
        }
    }

    /** Glide to a scroll position with OverScroller (used by search jumps). */
    private fun smoothScrollTo(targetX: Float, targetY: Float) {
        val sx = scrollPxX.roundToInt()
        val sy = scrollPxY.roundToInt()
        val tx = targetX.roundToInt()
        val ty = targetY.roundToInt()
        scroller.forceFinished(true)
        flinging = false
        if (sx == tx && sy == ty) return
        // A longer, clearly visible glide (especially for far search jumps).
        val dist = abs(ty - sy) + abs(tx - sx)
        val duration = (260 + dist / 7).coerceIn(260, 680)
        scroller.startScroll(sx, sy, tx - sx, ty - sy, duration)
        postInvalidateOnAnimation()
    }

    fun setHighlights(ranges: IntArray?, currentStart: Int) {
        highlightRanges = ranges
        currentHighlightStart = currentStart
        invalidate()
    }

    fun focusEditor() {
        requestFocus()
    }

    fun showKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    // =====================================================================
    // Touch, scrolling, fling
    // =====================================================================

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (docId < 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                flinging = false
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                downTime = event.eventTime
                dragging = false
                handleDrag = 0
                pinching = false
                suppressDragUntilUp = false
                edgeSwipeCandidate = event.x <= 28f * density
                edgeSwipeLeftCandidate = event.x >= width - 28f * density
                velocityTracker.clear()
                velocityTracker.addMovement(event)
                parent?.requestDisallowInterceptTouchEvent(true)

                // 0) Completion popup: tap a row to insert it, drag to scroll, tap outside to dismiss.
                if (completionStart >= 0 && completionItems.isNotEmpty()) {
                    if (layoutCompletion() &&
                        event.x >= popupLeft && event.x <= popupLeft + popupWidth &&
                        event.y >= popupTop && event.y <= popupTop + popupHeight
                    ) {
                        cancelLongPressRunnable()
                        popupScroller.forceFinished(true)
                        completionTouchActive = true
                        completionDragging = false
                        completionDownY = event.y
                        completionStartScrollY = completionScrollY
                        completionTapRow = completionRowAt(event.y)
                        completionSelected = completionTapRow
                        invalidate()
                        return true
                    }
                    hideCompletion()
                }

                // 1) Grab a selection handle when the touch starts on it.
                if (hasSelection()) {
                    val textLeft = gutterWidth + padH
                    val r = 28f * density
                    val pa = handleKnobAt(selAnchorLine, selAnchorCol, textLeft)
                    val pf = handleKnobAt(cursorLine, cursorRawCol, textLeft)
                    if (pa != null && hypot(event.x - pa.first, event.y - pa.second) <= r) {
                        handleDrag = 1
                    } else if (pf != null && hypot(event.x - pf.first, event.y - pf.second) <= r) {
                        handleDrag = 2
                    }
                    if (handleDrag != 0) {
                        cancelLongPressRunnable()
                        return true
                    }
                }

                // 2) Long press selects the word under the finger (MT-style).
                cancelLongPressRunnable()
                val lp = object : Runnable {
                    override fun run() {
                        longPressRunnable = null
                        if (!dragging && handleDrag == 0) {
                            edgeSwipeCandidate = false
                            edgeSwipeLeftCandidate = false
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            val link = rootLinkAt(downX, downY)
                            if (link != null) {
                                listener?.onRootLinkLongPress(link.rawLink, link.relative)
                            } else {
                                selectWordAt(downX, downY)
                            }
                        }
                    }
                }
                longPressRunnable = lp
                postDelayed(lp, longPressTimeout)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Second finger down → switch to pinch-to-zoom (font size, anchored at
                // the document point between the fingers).
                if (event.pointerCount >= 2 && handleDrag == 0 && !suppressDragUntilUp) {
                    cancelLongPressRunnable()
                    edgeSwipeCandidate = false
                    edgeSwipeLeftCandidate = false
                    hideCompletion()
                    scroller.forceFinished(true)
                    flinging = false
                    dragging = false
                    pinching = true
                    val x0 = event.getX(0)
                    val y0 = event.getY(0)
                    val x1 = event.getX(1)
                    val y1 = event.getY(1)
                    pinchStartSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                    pinchStartFont = fontSp
                    val fx = (x0 + x1) / 2f
                    val fy = (y0 + y1) / 2f
                    pinchDocLineF = (scrollPxY + fy) / lineHeight
                    pinchDocCellF = (scrollPxX + (fx - (gutterWidth + padH))) / charWidth
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (pinching) {
                    pinching = false
                    suppressDragUntilUp = true
                    listener?.onFontSizeChanged(fontSp)
                    refreshFromNative(keepCursorVisible = false)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pinching) {
                    if (event.pointerCount >= 2) {
                        val x0 = event.getX(0)
                        val y0 = event.getY(0)
                        val x1 = event.getX(1)
                        val y1 = event.getY(1)
                        val span = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                        val newSp = (pinchStartFont * span / pinchStartSpan).coerceIn(10f, 28f)
                        if (abs(newSp - fontSp) >= 0.08f) {
                            val fx = (x0 + x1) / 2f
                            val fy = (y0 + y1) / 2f
                            applyFontMetrics(newSp)
                            updateGutter()
                            invalidateCache()
                            val maxY = max(0f, lineCount * lineHeight - height)
                            scrollPxY = (pinchDocLineF * lineHeight - fy).coerceIn(0f, maxY)
                            scrollPxX = (pinchDocCellF * charWidth - (fx - (gutterWidth + padH))).coerceAtLeast(0f)
                            invalidate()
                        }
                    }
                    return true
                }
                if (completionTouchActive) {
                    val dy = event.y - completionDownY
                    if (!completionDragging && abs(dy) > touchSlop) {
                        completionDragging = true
                        completionTapRow = -1
                    }
                    if (completionDragging) {
                        completionScrollY = (completionStartScrollY - dy).coerceIn(0f, completionMaxScroll())
                        invalidate()
                    }
                    return true
                }
                if (suppressDragUntilUp) return true
                if (handleDrag != 0) {
                    val target = docPosFromScreen(event.x, event.y)
                    if (target != null) {
                        if (handleDrag == 1) {
                            pendingAnchor = target
                            refreshFromNative(keepCursorVisible = false, preserveSelection = true)
                        } else {
                            selectRange(selAnchor, target)
                        }
                    }
                    return true
                }
                // Left-edge swipe right → ask the UI to open the folder side drawer.
                if (edgeSwipeCandidate && event.pointerCount == 1 && handleDrag == 0) {
                    val edx = event.x - downX
                    val edy = event.y - downY
                    if (edx > touchSlop * 1.4f && edx > abs(edy) * 1.15f) {
                        edgeSwipeCandidate = false
                        cancelLongPressRunnable()
                        dragging = false
                        suppressDragUntilUp = true
                        listener?.onEdgeSwipeRight()
                        return true
                    }
                    if (abs(edy) > touchSlop * 1.2f || edx < -touchSlop) {
                        edgeSwipeCandidate = false
                    }
                }
                // Right-edge swipe left → ask the UI to open the built-in code table panel.
                if (edgeSwipeLeftCandidate && event.pointerCount == 1 && handleDrag == 0) {
                    val edx = event.x - downX
                    val edy = event.y - downY
                    if (edx < -touchSlop * 1.4f && abs(edx) > abs(edy) * 1.15f) {
                        edgeSwipeLeftCandidate = false
                        cancelLongPressRunnable()
                        dragging = false
                        suppressDragUntilUp = true
                        listener?.onEdgeSwipeLeft()
                        return true
                    }
                    if (abs(edy) > touchSlop * 1.2f || edx > touchSlop) {
                        edgeSwipeLeftCandidate = false
                    }
                }
                velocityTracker.addMovement(event)
                if (!dragging && (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)) {
                    dragging = true
                    cancelLongPressRunnable()
                }
                if (dragging) {
                    val dx = lastTouchX - event.x
                    val dy = lastTouchY - event.y
                    scrollPxX = (scrollPxX + dx).coerceIn(0f, maxScrollX())
                    scrollPxY = (scrollPxY + dy).coerceIn(0f, maxScrollY())
                    lastTouchX = event.x
                    lastTouchY = event.y
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPressRunnable()
                edgeSwipeCandidate = false
                edgeSwipeLeftCandidate = false
                if (completionTouchActive) {
                    completionTouchActive = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (completionDragging) {
                        completionDragging = false
                        completionTapRow = -1
                        velocityTracker.addMovement(event)
                        velocityTracker.computeCurrentVelocity(1000)
                        val vy = velocityTracker.yVelocity
                        val maxScroll = completionMaxScroll().toInt().coerceAtLeast(0)
                        if (maxScroll > 0 && abs(vy) > 60f) {
                            popupScroller.fling(
                                0, completionScrollY.toInt(), 0, (-vy).toInt(),
                                0, 0, 0, maxScroll,
                            )
                            postInvalidateOnAnimation()
                        }
                        invalidate()
                    } else {
                        val row = completionTapRow
                        completionTapRow = -1
                        if (row >= 0) applyCompletion(row) else invalidate()
                    }
                    return true
                }
                if (suppressDragUntilUp) {
                    suppressDragUntilUp = false
                    pinching = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (handleDrag != 0) {
                    handleDrag = 0
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                velocityTracker.addMovement(event)
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!dragging && event.eventTime - downTime < 350) {
                    val now = event.eventTime
                    val isDouble = now - lastTapTime in 0..300 &&
                        abs(event.x - lastTapX) < 48f * density &&
                        abs(event.y - lastTapY) < 48f * density
                    if (isDouble) {
                        lastTapTime = 0L
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        selectWordAt(event.x, event.y)
                    } else {
                        lastTapTime = now
                        lastTapX = event.x
                        lastTapY = event.y
                        handleTap(event.x, event.y)
                    }
                } else if (dragging) {
                    velocityTracker.computeCurrentVelocity(1000)
                    val vx = velocityTracker.xVelocity
                    val vy = velocityTracker.yVelocity
                    if (abs(vx) > 60f || abs(vy) > 60f) {
                        flinging = true
                        // VelocityTracker reports finger velocity; OverScroller expects
                        // content-scroll velocity, so the signs are inverted.
                        scroller.fling(
                            scrollPxX.roundToInt(), scrollPxY.roundToInt(),
                            (-vx).roundToInt(), (-vy).roundToInt(),
                            0, maxScrollX().roundToInt().coerceAtLeast(0),
                            0, maxScrollY().roundToInt().coerceAtLeast(0)
                        )
                        postInvalidateOnAnimation()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPressRunnable()
                edgeSwipeCandidate = false
                edgeSwipeLeftCandidate = false
                completionTapRow = -1
                completionTouchActive = false
                completionDragging = false
                popupScroller.forceFinished(true)
                handleDrag = 0
                pinching = false
                suppressDragUntilUp = false
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun cancelLongPressRunnable() {
        longPressRunnable?.let { removeCallbacks(it) }
        longPressRunnable = null
    }

    override fun computeScroll() {
        if (completionStart >= 0 && popupScroller.computeScrollOffset()) {
            completionScrollY = popupScroller.currY.toFloat().coerceIn(0f, completionMaxScroll())
            invalidate()
            postInvalidateOnAnimation()
        }
        if (scroller.computeScrollOffset()) {
            // Fling already clamps via scroller bounds; startScroll targets (e.g. search
            // jumps) may lie in a window that is not loaded yet, so don't clamp X here.
            scrollPxX = scroller.currX.toFloat().coerceAtLeast(0f)
            scrollPxY = scroller.currY.toFloat().coerceIn(0f, maxScrollY())
            invalidate()
            postInvalidateOnAnimation()
        } else if (flinging) {
            flinging = false
        }
    }

    /** Map a touch point (view coordinates) to a UTF-16 document position. */
    private fun docPosFromScreen(x: Float, y: Float): Int? {
        if (docId < 0) return null
        val lh = lineHeight
        val lineNo = ((scrollPxY + y) / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        ensureWindow()
        val rel = lineNo - cacheFirst
        val dl = cacheLines.getOrNull(rel) ?: return null
        val textLeft = gutterWidth + padH
        val cellF = (scrollPxX + (x - textLeft)) / charWidth
        val targetCell = if (cellF <= 0f) 0 else (cellF + 0.5f).toInt()
        val dispIdx = lowerBoundCells(dl.cellAt, targetCell).coerceIn(0, dl.display.length)
        val rawCol = dl.dispToRaw[dispIdx.coerceIn(0, dl.dispToRaw.size - 1)]
        return try {
            NativeBridge.nativeLineColToPos(docId, lineNo, rawCol)
        } catch (e: Exception) {
            null
        }
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

    /** `ROOT:…` file reference under (x, y), if any. */
    private fun rootLinkAt(x: Float, y: Float): RootLink? {
        if (!annotationsEnabled || docId < 0) return null
        val lh = lineHeight
        val lineNo = ((scrollPxY + y) / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        ensureWindow()
        val dl = cacheLines.getOrNull(lineNo - cacheFirst) ?: return null
        if (dl.rootLinks.isEmpty()) return null
        val textLeft = gutterWidth + padH
        val cellF = (scrollPxX + (x - textLeft)) / charWidth
        val targetCell = if (cellF <= 0f) 0 else (cellF + 0.5f).toInt()
        val dispIdx = lowerBoundCells(dl.cellAt, targetCell).coerceIn(0, dl.display.length)
        val rawCol = dl.dispToRaw[dispIdx.coerceIn(0, dl.dispToRaw.size - 1)]
        return dl.rootLinks.firstOrNull { rawCol in it.rawStart until it.rawEnd }
    }

    /** Long-press / double-tap: select the word under (x, y). */
    private fun selectWordAt(x: Float, y: Float) {
        if (docId < 0) return
        val lh = lineHeight
        val lineNo = ((scrollPxY + y) / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        ensureWindow()
        val rel = lineNo - cacheFirst
        val dl = cacheLines.getOrNull(rel) ?: return
        val textLeft = gutterWidth + padH
        val cellF = (scrollPxX + (x - textLeft)) / charWidth
        val targetCell = if (cellF <= 0f) 0 else (cellF + 0.5f).toInt()
        val dispIdx = lowerBoundCells(dl.cellAt, targetCell).coerceIn(0, dl.display.length)
        val rawCol = dl.dispToRaw[dispIdx.coerceIn(0, dl.dispToRaw.size - 1)]
        val lineStart = cacheStarts.getOrElse(rel) { -1 }
        if (lineStart < 0) return
        val raw = try {
            NativeBridge.nativeGetText(docId, lineStart, lineStart + dl.rawLen)
        } catch (e: Exception) {
            ""
        }
        if (raw.length != dl.rawLen) return
        var idx = rawCol.coerceIn(0, raw.length)
        // A tap right after a word still counts as inside it (mobile-editor habit).
        if (idx >= raw.length || !isWordChar(raw[idx])) {
            if (idx - 1 >= 0 && isWordChar(raw[idx - 1])) idx -= 1
        }
        if (idx < raw.length && isWordChar(raw[idx])) {
            var ws = idx
            while (ws > 0 && isWordChar(raw[ws - 1])) ws -= 1
            var we = idx + 1
            while (we < raw.length && isWordChar(raw[we])) we += 1
            selectRange(lineStart + ws, lineStart + we)
        } else {
            // No word under the finger: just place the caret there.
            selectRange(lineStart + rawCol, lineStart + rawCol)
        }
    }

    private fun handleTap(x: Float, y: Float) {
        val newPos = docPosFromScreen(x, y) ?: return
        hideCompletion()
        try {
            selAnchor = -1
            pendingAnchor = null
            NativeBridge.nativeSetCursor(docId, newPos)
        } catch (e: Exception) {
            report(e)
            return
        }
        listener?.onEditorTapped()
        requestFocus()
        showKeyboard()
        refreshFromNative(keepCursorVisible = false)
    }

    // =====================================================================
    // Keyboard / IME
    // =====================================================================

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.initialSelStart = cursorPos
        outAttrs.initialSelEnd = cursorPos
        return EditorInputConnection()
    }

    private inner class EditorInputConnection : BaseInputConnection(this@CodeEditorView, false) {
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            val t = text?.toString() ?: return true
            composing = ""
            when {
                t == "\n" || t == "\r" || t == "\r\n" -> insertNewline()
                t.isNotEmpty() -> insertText(t)
                else -> invalidate()
            }
            return true
        }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = text?.toString() ?: ""
            invalidate()
            return true
        }

        override fun finishComposingText(): Boolean {
            if (composing.isNotEmpty()) {
                val t = composing
                composing = ""
                insertText(t)
            } else {
                invalidate()
            }
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (composing.isNotEmpty()) {
                composing = ""
                invalidate()
                return true
            }
            if (docId < 0) return true
            val bounds = selectionBounds()
            if (bounds != null) {
                try {
                    NativeBridge.nativeDelete(docId, bounds.first, bounds.second)
                    refreshFromNative(keepCursorVisible = true)
                } catch (e: Exception) {
                    report(e)
                }
                return true
            }
            if (beforeLength <= 0 && afterLength <= 0) return true
            try {
                val start = (cursorPos - beforeLength).coerceAtLeast(0)
                val end = (cursorPos + afterLength).coerceAtMost(charCount)
                if (end > start) {
                    NativeBridge.nativeDelete(docId, start, end)
                    refreshFromNative(keepCursorVisible = true, updateCompletion = true)
                }
            } catch (e: Exception) {
                report(e)
            }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent?): Boolean {
            val e = event ?: return false
            if (e.action == KeyEvent.ACTION_DOWN) return handleKeyEvent(e)
            return true
        }

        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
            if (docId < 0) return ""
            return try {
                val start = (cursorPos - n).coerceAtLeast(0)
                if (start >= cursorPos) "" else NativeBridge.nativeGetText(docId, start, cursorPos)
            } catch (e: Exception) {
                ""
            }
        }

        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence {
            if (docId < 0) return ""
            return try {
                val end = (cursorPos + n).coerceAtMost(charCount)
                if (end <= cursorPos) "" else NativeBridge.nativeGetText(docId, cursorPos, end)
            } catch (e: Exception) {
                ""
            }
        }

        override fun getSelectedText(flags: Int): CharSequence? = null

        override fun getCursorCapsMode(reqModes: Int): Int = 0

        override fun setSelection(start: Int, end: Int): Boolean = false

        override fun performEditorAction(actionCode: Int): Boolean {
            insertNewline()
            return true
        }
    }

    private fun handleKeyEvent(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DEL -> {
                deleteBackward()
                return true
            }
            KeyEvent.KEYCODE_FORWARD_DEL -> {
                deleteForward()
                return true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                insertNewline()
                return true
            }
            KeyEvent.KEYCODE_TAB -> {
                insertTab()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                moveCursor(-1, 0)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                moveCursor(1, 0)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                moveCursor(0, -1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                moveCursor(0, 1)
                return true
            }
            KeyEvent.KEYCODE_MOVE_HOME -> {
                moveToLineEdge(false)
                return true
            }
            KeyEvent.KEYCODE_MOVE_END -> {
                moveToLineEdge(true)
                return true
            }
            KeyEvent.KEYCODE_BACK -> return false
        }
        val uc = e.unicodeChar
        val ctrl = (e.metaState and (KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON or KeyEvent.META_META_ON)) != 0
        if (uc != 0 && !ctrl) {
            val ch = uc.toChar()
            when {
                ch == '\n' || ch == '\r' -> insertNewline()
                ch == '\t' -> insertTab()
                ch == '\b' -> deleteBackward()
                !ch.isISOControl() -> insertText(ch.toString())
                else -> return false
            }
            return true
        }
        return false
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (handleKeyEvent(event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!focused) hideCompletion()
        blinkHandler.removeCallbacks(blinkRunnable)
        blinkOn = true
        if (focused) blinkHandler.postDelayed(blinkRunnable, 530)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        blinkHandler.removeCallbacks(blinkRunnable)
        cancelLongPressRunnable()
    }
}
