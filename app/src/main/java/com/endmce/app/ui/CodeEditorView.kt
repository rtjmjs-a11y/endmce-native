package com.endmce.app.ui

import android.animation.ValueAnimator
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

/** Editor font-size bounds; pinch can zoom below 10sp down to fit the longest line. */
private const val MIN_EDITOR_FONT_SP = 4f
private const val MAX_EDITOR_FONT_SP = 28f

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
        /** Long press on an underlined animation line in engineering mode. */
        fun onAnimationSectionLongPress(sectionName: String) {}
        /** Tap on the 「跳转」 chip of the 「待填入」 panel: resolved, reachable target path. */
        fun onPathJump(target: String) {}
        /** Tap on the 「换算」 chip of the 「待填入」 panel for a recovery-rate (`[core]`) field. */
        fun onAssistRegenCalc(info: RwFieldInfo) {}
        /** True while the 「待填入」 panel is on screen (collapsed or expanded) — the UI hides
         *  the bottom-right diagnostics overlay so the two never stack on top of each other. */
        fun onAssistOverlayChanged(visible: Boolean) {}
        /** Tap on an INI `#RRGGBB` / `#AARRGGBB` color literal in RW Shell mode. */
        fun onColorLiteralTap(start: Int, end: Int, argb: Int, literal: String, line: Int) {}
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
    // Pen-nib selection handles (笔尖形光标): sharp tip at the text boundary,
    // nib body below; the touch target follows the nib body and dragging maps
    // the finger back to the tip position.
    private val handleNibWidth = 14f * density
    private val handleNibLength = 25f * density
    private val handleGripDy = 15f * density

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
            // Headings / [section] headers stay bold upright in every language mode.
            if (kind == 12) setFakeBoldText(true)
        }
    }
    /**
     * Rusted Warfare Shell (.Rw_Shell.mtsx) uses MT Manager's exact dark-theme
     * colours / styles instead of ZCode's palette. Selected for rw_shell files by
     * EditorScreen via [setRwShellStyle].
     */
    private var rwShellMode = false
    private val rwTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        color = Palette.RwText.toArgb()
    }
    private val rwTokenPaints: Array<Paint> = Array(Palette.RwTokenColors.size) { kind ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
            color = Palette.RwTokenColors[kind]
            when (kind) {
                6 -> textSkewX = -0.12f // comment: italic
                9 -> { // errors (#!): bold italic underline
                    setFakeBoldText(true)
                    textSkewX = -0.12f
                    setUnderlineText(true)
                }
                12 -> { // wai (section header): bold upright, default colour
                    setFakeBoldText(true)
                }
            }
        }
    }
    /** Section headers ([core], [graphics]…): noticeably larger + fake-bold upright (no italic). */
    private val rwSectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        color = Palette.RwTokenColors.getOrElse(12) { Palette.RwText.toArgb() }
        setFakeBoldText(true)
    }
    private val rwColorBgPaint = Paint().apply { style = Paint.Style.FILL }
    private val rwColorTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
    }
    // Live HSV preview for an INI color literal (document is only updated on confirm).
    private var rwColorPreviewStart = -1
    private var rwColorPreviewEnd = -1
    private var rwColorPreviewArgb = 0
    private var rwColorPreviewText: String? = null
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
    private var customBackdrop = false
    private var customBackdropDim = 0.45f
    private val dividerPaint = Paint().apply { color = Palette.Line.toArgb() }
    private val currentLinePaint = Paint().apply { color = Palette.Hover.toArgb() }
    private val cursorPaint = Paint().apply { color = Palette.Accent.toArgb() }
    // ZCode find tokens: --color-find-highlight (#542500) / --color-find-highlight-active (#ff8a30)
    private val matchPaint = Paint().apply { color = 0xB3542500.toInt() }
    private val currentMatchPaint = Paint().apply { color = 0x99FF8A30.toInt() }
    private val composingBgPaint = Paint().apply { color = Palette.PanelActive.toArgb() }
    private val composingShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    private val composingShadowRect = RectF()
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
    private val rwAnimationUnderlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Cyan.toArgb()
        strokeWidth = max(1.4f, 1.25f * density)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rootLinkBounds = Rect()
    /** Semantic error text (RW unit-code validation) — red overrides token colour. */
    private val errorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = textSizePx
        color = Palette.Danger.toArgb()
    }
    /** 0-based line -> validation issues on that line. */
    private var rwIssuesByLine: Map<Int, List<RwIssue>> = emptyMap()
    /** Index of the current RW document (sections / memory variables / unit name) for 待填入. */
    private var rwDocContext: RwDocIndex? = null
    /** Engineering mode: line number → animation name for underlined animation lines. */
    private var rwAnimationLines: Map<Int, String> = emptyMap()
    private var macroCtx: RwDocContext? = null
    private var macroCtxRevision = -1L
    private val rootLinkRegex = Regex("(?i)(?<![A-Za-z0-9_])(ROOT|CORE|SHARED):([^\\s,;\"'<>|\\]\\)}]+)")
    private val copyFromLineRegex = Regex("^\\s*copyFrom\\s*[:=]\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val composingBorderPaint = Paint().apply {
        color = Palette.Accent.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val selectionPaint = Paint().apply { color = Palette.Accent.copy(alpha = 0.36f).toArgb() }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.Accent.toArgb() }
    private val handleShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    private val handleDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TextHi.toArgb() }
    private val handleSlitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Ink.toArgb()
        strokeWidth = 1.35f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val handleHoleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Ink.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * density
    }
    private val handleRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Accent.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1.35f * density
    }

    // ---- Rusted Warfare mod-code completion popup ----
    private var completionEnabled = false
    /** 待输入 (待填入) hover panel toggle; independent from completion / annotations. */
    private var assistEnabled = true
    private val completionItems = ArrayList<RwItem>()
    private var completionStart = -1
    private var completionEnd = -1
    private var completionSelected = 0
    /** Row currently pressed inside the popup, -1 when the touch is not on the popup. */
    private var completionTapRow = -1
    private val completionRowH = 17.5f * density
    private val completionPad = 2f * density
    private val completionVisibleRows = 5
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
    private val popupScrollPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TextMid.copy(alpha = 0.5f).toArgb() }
    private val popupMonoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 11f * resources.displayMetrics.scaledDensity
        color = Palette.TextHi.toArgb()
    }
    private val popupTransPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 9.5f * resources.displayMetrics.scaledDensity
        color = Palette.TextMid.toArgb()
    }

    // ---- cursor assist panel: current line preview + 「待填入」 ----
    private data class AssistData(
        val line: Int,
        val lineStart: Int,
        val raw: String,
        val info: RwFieldInfo?,
        val activeCol: Int,
        val selStart: Int,
        val selEnd: Int,
        /** Reachable target of the 「跳转」 chip, or null when there is nothing to jump to. */
        val jumpTarget: String?,
    )

    /** One group header row of the 「待填入」 picker, in content space (y from 0, full content width). */
    private data class AssistGroupRow(
        val label: String,
        val count: Int,
        val collapsed: Boolean,
        val y: Float,
        val h: Float,
    )

    /** Per-frame hit-test / draw entry of a group header (x in view space, y in content space). */
    private data class AssistGroupHit(val rect: RectF, val label: String, val count: Int)

    private var assistExpanded = false
    private var assistOverlayNotified = false
    /** Lightweight overlay motion (completion popup / assist panel appear + expand). */
    private var completionAnimator: ValueAnimator? = null
    private var completionAnim = 1f
    private var assistAnimator: ValueAnimator? = null
    private var assistAnim = 1f
    private var assistAnimKey = ""
    private var assistAnimVisible = false
    /** 0 = none, 1 = toggle row, 2 = option chip, 3 = panel body, 4 = scrolling the option chips,
     *  5 = group header row (原版单位 / 模组单位 / 特殊 …), 6 = 「跳转」 action chip,
     *  7 = 「换算」 action chip (recovery-rate calculator). */
    private var assistTouchMode = 0
    /** Resolves a raw path token of the current line to a reachable target (null = not jumpable). */
    private var pathJumpResolver: ((String) -> String?)? = null
    /** Cached 「跳转」 result: file IO only when the document path or the candidate changes. */
    private var assistJumpPrimed = false
    private var assistJumpDocPath = ""
    private var assistJumpCandidate: String? = null
    private var assistJumpTarget: String? = null
    /** 「跳转」 chip: visual rect + generous hit rect (view coordinates, reset every layout). */
    private val assistJumpRect = RectF()
    private val assistJumpChipRect = RectF()
    /** Target captured on ACTION_DOWN of the jump chip; cleared when the touch turns into a drag. */
    private var assistHitJump: String? = null
    private var assistJumpPressed = false
    private val assistJumpLabel = "跳转"
    private val assistJumpArrowW = 6f * density
    private var assistJumpLabelW = -1f
    /** 「换算」 chip shown for `[core]` recovery-rate fields (same slot as the jump chip). */
    private val assistCalcRect = RectF()
    private val assistCalcChipRect = RectF()
    private var assistHitCalc: RwFieldInfo? = null
    private var assistCalcPressed = false
    private val assistCalcLabel = "换算"
    private var assistCalcLabelW = -1f
    private var assistPillLabelW = -1f
    private var assistHitChip: RwFillOption? = null
    private var assistHitGroup: String? = null
    private var assistDownX = 0f
    private var assistDownY = 0f
    private var assistData: AssistData? = null
    private var assistLineDisplay: DisplayLine? = null
    private val assistPanelRect = RectF()
    private val assistPreviewRect = RectF()
    private val assistToggleRect = RectF()
    private val assistHintLines = ArrayList<String>()
    private var assistHintTop = 0f
    /** Option chips: `assistChipRects` are laid out in *content* space (y from 0), the visible
     *  window is [assistChipsRect] in view coordinates and [assistScrollY] scrolls the content.
     *  Chips of a collapsed group are not in this list at all (not drawn, not hit-tested). */
    private val assistChipRects = ArrayList<Pair<RectF, RwFillOption>>()
    /** Group header rows in the same content space; checked before the chips when hit-testing. */
    private val assistGroupRects = ArrayList<AssistGroupHit>()
    /** Collapsed group labels (原版单位 / 模组单位 / 特殊 …). Reset whenever the field or its
     *  option set changes, so a collapsed state never leaks into another unit field. */
    private val assistCollapsedGroups = HashSet<String>()
    /** Identity of the field + option set the collapsed state belongs to. */
    private var assistGroupKey = ""
    /** Bumped on every collapse / expand so the cached content layout is rebuilt. */
    private var assistCollapsedStamp = 0
    /** Cached chip + header layout in content space (x relative to the content left, y from 0).
     *  Rebuilt only when the field, panel width, expand state or collapsed groups change, so
     *  100+ unit chips are measured once instead of on every frame. */
    private val assistLayoutChips = ArrayList<Pair<RwFillOption, String>>()
    private val assistLayoutChipPos = ArrayList<FloatArray>()
    private val assistLayoutGroups = ArrayList<AssistGroupRow>()
    private var assistLayoutContentH = 0f
    private var assistLayoutSig = ""
    /** RectF pool for the per-frame chip / header rects (view-space x, content-space y). */
    private val assistRectPool = ArrayList<RectF>()
    private val assistChipsRect = RectF()
    private var assistChipsContentH = 0f
    private var assistScrollY = 0f
    private var assistStartScrollY = 0f
    private var assistScrollDragging = false
    private var assistMaxScroll = 0f
    private var assistScrollKey = ""
    private val assistScroller = OverScroller(context)
    private val assistScrollPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TextMid.copy(alpha = 0.45f).toArgb()
    }
    private val assistBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.PanelHi.toArgb() }
    private val assistBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.LineStrong.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val assistPreviewBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.Ink.toArgb() }
    private val assistSelBgPaint = Paint().apply { color = Palette.Accent.copy(alpha = 0.20f).toArgb() }
    private val assistValueBgPaint = Paint().apply { color = Palette.Accent.copy(alpha = 0.13f).toArgb() }
    private val assistShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    private val assistMonoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 11f * resources.displayMetrics.scaledDensity
        color = Palette.TextHi.toArgb()
    }
    private val assistMonoDimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 9f * resources.displayMetrics.scaledDensity
        color = Palette.TextLow.toArgb()
    }
    private val assistLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 10f * resources.displayMetrics.scaledDensity
        color = Palette.TextHi.toArgb()
    }
    private val assistSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 9.5f * resources.displayMetrics.scaledDensity
        color = Palette.TextLow.toArgb()
    }
    private val assistHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 9.5f * resources.displayMetrics.scaledDensity
        color = Palette.TextMid.toArgb()
    }
    private val assistPillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.AccentSoft.toArgb() }
    private val assistPillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 9.5f * resources.displayMetrics.scaledDensity
        color = Palette.Accent.toArgb()
        isFakeBoldText = true
    }
    private val assistChevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TextMid.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val assistChipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.Panel.toArgb() }
    private val assistChipSelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.AccentSoft.toArgb() }
    private val assistChipBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Line.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val assistChipSelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Accent.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val assistChipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 10f * resources.displayMetrics.scaledDensity
        color = Palette.TextHi.toArgb()
    }
    private val assistChipSelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 10f * resources.displayMetrics.scaledDensity
        color = Palette.Accent.toArgb()
    }
    /** 「跳转」 chip: accent fill (brighter while pressed) + accent hairline border + arrow glyph. */
    private val assistJumpBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.AccentSoft.toArgb() }
    private val assistJumpPressedBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Accent.copy(alpha = 0.34f).toArgb()
    }
    private val assistJumpBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Accent.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val assistJumpArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Accent.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    /** Group header label (原版单位 / 模组单位 / 特殊) — muted text, slightly bold. */
    private val assistGroupLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 9.5f * resources.displayMetrics.scaledDensity
        color = Palette.TextMid.toArgb()
        isFakeBoldText = true
    }
    /** Group header option count (monospace, dim). */
    private val assistGroupCountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 9f * resources.displayMetrics.scaledDensity
        color = Palette.TextLow.toArgb()
    }
    /** Hairline filling the rest of the header row after the count. */
    private val assistGroupLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.Line.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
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
    /** Offset from the finger to the pen-nib tip at drag start (keeps the nib under the finger). */
    private var handleGrabDx = 0f
    private var handleGrabDy = 0f
    /** The opposite endpoint's absolute document position, fixed during a handle drag. */
    private var handleDragFixedPos = -1
    private var longPressRunnable: Runnable? = null
    /** True when the long-press runnable actually fired for the current gesture. */
    private var longPressFired = false
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    /** Pending IME show request (retried after focus / window-focus transitions). */
    private var pendingShowKeyboard = false
    private var keyboardRetryRunnable: Runnable? = null
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    // two-finger pinch zoom (font size)
    private var edgeSwipeCandidate = false
    private var edgeSwipeLeftCandidate = false
    private var pinching = false
    private var pinchStartSpan = 1f
    private var pinchStartFont = 14.5f
    private var pinchMinFont = 10f
    private var pinchDocLineF = 0f
    private var pinchDocCellF = 0f
    private var pinchLastFx = 0f
    private var pinchLastFy = 0f
    private var suppressDragUntilUp = false
    /** Current document path/title used to index the current mod folder for unit-type fills. */
    private var documentPath: String = ""

    // ---- floating selection action bar (光标上方浮条：剪切 / 复制 / 粘贴 / 全选 / 取消) ----
    private val selBarLabels = arrayOf("剪切", "复制", "粘贴", "全选", "取消")
    /** Label colours: 剪切 danger, 复制 accent, the rest neutral (matches the old bottom bar). */
    private val selBarColors = intArrayOf(
        Palette.Danger.toArgb(),
        Palette.Accent.toArgb(),
        Palette.TextHi.toArgb(),
        Palette.TextHi.toArgb(),
        Palette.TextMid.toArgb(),
    )
    private val selBarRect = RectF()
    private val selBarBtnRects = Array(selBarLabels.size) { RectF() }
    private val selBarShadowRect = RectF()
    /** Button currently pressed inside the bar, -1 when the touch is not on a button. */
    private var selBarPressed = -1
    /** True while a touch that started inside the bar is still active. */
    private var selBarTouchActive = false
    private var selBarDownX = 0f
    private var selBarDownY = 0f
    private val selBarShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    private val selBarBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.PanelHi.toArgb() }
    private val selBarBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.LineStrong.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val selBarPressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.PanelActive.toArgb() }
    private val selBarLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = 13f * resources.displayMetrics.scaledDensity
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Transparent: the animated star field shows through the code area.
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        applyFontMetrics(fontSp)
    }

    // =====================================================================
    // Font metrics / selection helpers
    // =====================================================================

    private fun applyFontMetrics(sp: Float) {
        fontSp = sp
        val scaled = resources.displayMetrics.scaledDensity
        textSizePx = sp * scaled
        textPaint.textSize = textSizePx
        // 行距收紧：代码行从 1.5 倍字号降到 1.32 倍，但绝不低于字体自身的行盒
        // （ascent + descent）再多留 4% 余量，任何字号 / 双指缩放下都不会上下裁字。
        val fm = textPaint.fontMetrics
        baseLineHeight = max(textSizePx * 1.32f, (fm.descent - fm.ascent) * 1.04f)
        // 行下小字注释：字号略降（0.68 → 0.65 倍），注释条高度按真实 fontMetrics 收紧到
        // 1.10 倍行盒（原来固定 1.5 倍字号），代码行与注释上下更贴但仍不重叠、不截字；
        // 上限仍按旧的 1.5 倍字号兜底，保证任何机型都不会比原来更松。
        // 双指缩小到 10sp 以下以适配最长行时，注释字号同步缩小（不再卡在 8.5sp 反超代码）。
        val annotationMinSp = min(8.5f, sp * 0.85f)
        annotationPaint.textSize = (sp * 0.65f).coerceIn(annotationMinSp, 12f) * scaled
        val afm = annotationPaint.fontMetrics
        annotationHeight = if (annotationsEnabled) {
            min(
                max((afm.descent - afm.ascent) * 1.10f, annotationPaint.textSize * 1.15f),
                annotationPaint.textSize * 1.5f,
            )
        } else {
            0f
        }
        lineHeight = baseLineHeight + annotationHeight
        // ROOT: 链接下划线随字号缩放（默认字号约 1dp，缩到 4sp 时兜底 1.2px 仍清晰可见），
        // 配合 drawEditor 里紧贴基线的偏移，任何字号下都不会在路径下方留出一段空白带。
        rootLinkPaint.strokeWidth = max(1.2f, textSizePx * 0.07f)
        for (p in tokenPaints) p.textSize = textSizePx
        for (p in rwTokenPaints) p.textSize = textSizePx
        rwTextPaint.textSize = textSizePx
        rwColorTextPaint.textSize = textSizePx
        errorPaint.textSize = textSizePx
        gutterPaint.textSize = textSizePx * 0.82f
        gutterDigitWidth = gutterPaint.measureText("0")
        chipPaint.textSize = textSizePx * 0.9f
        charWidth = textPaint.measureText("M")
        // Section headers: 1.28× size, horizontally scaled so glyph advances still
        // match the monospace cell grid (cursor / selection / hit-test geometry).
        rwSectionPaint.textSize = textSizePx * 1.28f
        rwSectionPaint.color = Palette.RwTokenColors.getOrElse(12) { Palette.RwText.toArgb() }
        rwSectionPaint.textScaleX = 1f
        val sectionCharW = rwSectionPaint.measureText("M")
        rwSectionPaint.textScaleX = if (sectionCharW > 0f && charWidth > 0f) charWidth / sectionCharW else 1f
    }

    /** Adjust editor font size (sp). Persisted by the caller (AppState prefs). */
    fun setFontSize(sp: Float) {
        val target = sp.coerceIn(MIN_EDITOR_FONT_SP, MAX_EDITOR_FONT_SP)
        if (abs(target - fontSp) < 0.01f) return
        // Keep the content point at the viewport centre stable. Never reveal the
        // cursor here: a stale cursor far away (e.g. last line) used to yank the view
        // after pinch zoom / font updates triggered by Compose state echoes.
        val viewH = height
        val viewW = width
        val docLineF = if (viewH > 0 && lineHeight > 0f) (scrollPxY + viewH * 0.5f) / lineHeight else -1f
        val docCellF = if (viewW > 0 && charWidth > 0f) {
            (scrollPxX + (viewW * 0.5f - (gutterWidth + padH))) / charWidth
        } else -1f
        applyFontMetrics(target)
        updateGutter()
        invalidateCache()
        if (docLineF >= 0f) {
            val maxY = max(0f, lineCount * lineHeight - viewH)
            scrollPxY = (docLineF * lineHeight - viewH * 0.5f).coerceIn(0f, maxY)
        }
        if (docCellF >= 0f && viewW > 0) {
            scrollPxX = (docCellF * charWidth - (viewW * 0.5f - (gutterWidth + padH)))
                .coerceIn(0f, maxScrollX())
        }
        invalidate()
        if (docId >= 0) refreshFromNative(keepCursorVisible = false)
    }

    fun currentFontSize(): Float = fontSp

    /** Set the current document path/title (drives 原版/模组单位 indexing in 待填入). */
    fun setDocumentPath(path: String) {
        if (documentPath == path) return
        documentPath = path
        assistData = null
        resetAssistJumpCache()
        invalidate()
    }

    /** Enable MT .Rw_Shell.mtsx colours/styles for Rusted Warfare Shell files. */
    fun setRwShellStyle(enabled: Boolean) {
        if (rwShellMode == enabled) return
        rwShellMode = enabled
        invalidate()
    }

    /** Live preview of a new colour/hex for an existing INI color literal (no document edit). */
    fun setColorPreview(start: Int, end: Int, argb: Int, text: String?) {
        rwColorPreviewStart = start
        rwColorPreviewEnd = end
        rwColorPreviewArgb = argb
        rwColorPreviewText = text
        invalidate()
    }

    fun clearColorPreview() {
        if (rwColorPreviewStart < 0 && rwColorPreviewText == null) return
        rwColorPreviewStart = -1
        rwColorPreviewEnd = -1
        rwColorPreviewText = null
        invalidate()
    }

    /**
     * Resolver used by the 「跳转」 chip of the 「待填入」 panel: raw token of the current line
     * (`ROOT:…` link or `file` value) → reachable target path, or null when it cannot be reached.
     * The UI passes a fresh lambda on every recomposition, so this only stores it and drops the
     * cached result (no per-frame IO: the next layout re-resolves once, then caches again).
     */
    fun setPathJumpResolver(resolver: ((String) -> String?)?) {
        if (pathJumpResolver === resolver) return
        pathJumpResolver = resolver
        resetAssistJumpCache()
        assistHitJump = null
        assistJumpPressed = false
        assistHitCalc = null
        assistCalcPressed = false
        invalidate()
    }

    /** Drop the cached 「跳转」 target so the next layout re-checks the file system. */
    private fun resetAssistJumpCache() {
        assistJumpPrimed = false
        assistJumpDocPath = ""
        assistJumpCandidate = null
        assistJumpTarget = null
    }

    /** Resolve [candidate] through [pathJumpResolver], cached per (document path, candidate). */
    private fun assistJumpTargetFor(candidate: String?): String? {
        val resolver = pathJumpResolver
        if (resolver == null || candidate == null) {
            assistJumpPrimed = true
            assistJumpDocPath = documentPath
            assistJumpCandidate = null
            assistJumpTarget = null
            return null
        }
        if (assistJumpPrimed && candidate == assistJumpCandidate && documentPath == assistJumpDocPath) {
            return assistJumpTarget
        }
        assistJumpPrimed = true
        assistJumpDocPath = documentPath
        assistJumpCandidate = candidate
        assistJumpTarget = try {
            resolver.invoke(candidate)
        } catch (e: Exception) {
            null
        }
        return assistJumpTarget
    }

    /** Enable/disable Rusted Warfare mod-code completion for the bound document. */
    fun setCompletionEnabled(enabled: Boolean) {
        if (completionEnabled == enabled) return
        completionEnabled = enabled
        if (enabled) RwCompletion.ensureLoaded(context) else hideCompletion()
    }

    /** Show/hide the 待输入 (待填入) hover panel. */
    fun setAssistEnabled(enabled: Boolean) {
        if (assistEnabled == enabled) return
        assistEnabled = enabled
        if (!enabled) assistExpanded = false
        invalidate()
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

    /** Update the current INI index used by section-aware 待填入 suggestions. */
    fun setRwDocIndex(ctx: RwDocIndex?) {
        rwDocContext = ctx
    }

    /** Engineering mode: underline animation-section lines (line → animation name). */
    fun setAnimationSectionLines(lines: Map<Int, String>) {
        if (lines == rwAnimationLines) return
        rwAnimationLines = lines
        invalidate()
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

    private data class HandleGeom(val tipX: Float, val tipY: Float, val gripX: Float, val gripY: Float)

    /** Geometry of a pen-nib selection handle for `(line, rawCol)` in view coordinates. */
    private fun handleGeomAt(line: Int, rawCol: Int, textLeft: Float): HandleGeom? {
        val dl = cacheLines.getOrNull(line - cacheFirst) ?: return null
        val col = rawCol.coerceIn(0, dl.rawLen)
        val disp = dl.rawToDisp[col]
        val x = textLeft + dl.cellAt[disp] * charWidth - scrollPxX
        val top = line * lineHeight - scrollPxY
        val tipY = top + baseLineHeight - 0.5f * density
        return HandleGeom(x, tipY, x, tipY + handleGripDy)
    }

    // =====================================================================
    // Display model
    // =====================================================================

    private data class RootLink(
        val rawStart: Int,
        val rawEnd: Int,
        val rawLink: String,
        val relative: String,
        /** True for relative path tokens in `[core] copyFrom: base.ini, other.ini`. */
        val isCopyFrom: Boolean = false,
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
        val out = ArrayList<RootLink>()
        if (raw.contains("ROOT:", ignoreCase = true) ||
            raw.contains("CORE:", ignoreCase = true) ||
            raw.contains("SHARED:", ignoreCase = true)
        ) {
            for (m in rootLinkRegex.findAll(raw)) {
                val rel = m.groupValues[2]
                if (rel.isNotEmpty()) {
                    out.add(RootLink(m.range.first, m.range.last + 1, m.value, rel))
                }
            }
        }
        // [core] copyFrom: base.ini, extra.ini — relative file tokens are long-pressable too
        // (ROOT:/CORE:/SHARED: tokens were already picked up above).
        val cf = copyFromLineRegex.matchEntire(raw)
        if (cf != null) {
            val valueStart = cf.groups[1]?.range?.first ?: return out
            val value = raw.substring(valueStart)
            var idx = 0
            val len = value.length
            while (idx <= len) {
                var comma = value.indexOf(',', idx)
                if (comma < 0) comma = len
                var ts = idx
                var te = comma
                while (ts < te && value[ts].isWhitespace()) ts++
                while (te > ts && value[te - 1].isWhitespace()) te--
                if (te - ts >= 2 &&
                    ((value[ts] == '"' && value[te - 1] == '"') || (value[ts] == '\'' && value[te - 1] == '\''))
                ) {
                    ts++
                    te--
                }
                var token = value.substring(ts, te)
                val hash = token.indexOf('#')
                if (hash >= 0) token = token.substring(0, hash).trim()
                val t = token.trim()
                val upper = t.uppercase()
                if (t.isNotEmpty() &&
                    upper != "NONE" && upper != "IGNORE" && upper != "NULL" &&
                    !upper.startsWith("ROOT:") && !upper.startsWith("CORE:") && !upper.startsWith("SHARED:")
                ) {
                    // Recompute offset in case token was trimmed after cutting a comment.
                    val relInChunk = value.substring(ts, te)
                    val tokenAt = relInChunk.indexOf(t)
                    if (tokenAt >= 0) {
                        val absStart = valueStart + ts + tokenAt
                        val absEnd = absStart + t.length
                        if (out.none { it.rawStart == absStart && it.rawEnd == absEnd }) {
                            out.add(RootLink(absStart, absEnd, t, t, isCopyFrom = true))
                        }
                    }
                }
                if (comma >= len) break
                idx = comma + 1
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

    /**
     * Smallest pinch font size that still lets the whole longest line fit in the
     * viewport; normal editor minimum stays 10sp for short files, but long lines
     * may zoom out further (down to 4sp) so the farthest code stays reachable.
     */
    private fun fitLongestLineFont(): Float {
        if (width <= 0 || charWidth <= 0f || fontSp <= 0.01f) return 10f
        val avail = (width - gutterWidth - padH * 2f).coerceAtLeast(1f)
        val cells = longestLineCells().coerceAtLeast(1)
        val pxPerSp = charWidth / fontSp
        if (pxPerSp <= 0.01f) return 10f
        val fit = avail / (cells * pxPerSp)
        return fit.coerceIn(MIN_EDITOR_FONT_SP, 10f)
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
        drawAssistPanel(canvas)
        drawCompletion(canvas)
        drawSelectionBar(canvas)
        canvas.restoreToCount(saved)
    }

    /** 自定义图片 / 动态 HTML 背景时，编辑器画布改为半透明遮罩而不是不透明底色。 */
    fun setEditorBackground(custom: Boolean, dim: Float) {
        val d = dim.coerceIn(0f, 0.92f)
        if (customBackdrop == custom && abs(customBackdropDim - d) < 0.004f) return
        customBackdrop = custom
        customBackdropDim = d
        invalidate()
    }

    private fun drawEditor(canvas: Canvas) {
        if (customBackdrop) {
            val a = (customBackdropDim * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawColor(android.graphics.Color.argb(a, 10, 13, 18))
        } else {
            canvas.drawColor(Palette.BackdropSoft.toArgb())
        }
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
            val plainPaint = if (rwShellMode) rwTextPaint else textPaint
            val kindPaints = if (rwShellMode) rwTokenPaints else tokenPaints
            if (rwShellMode && hasTokenKind(tk, 12)) {
                // Section header row: bigger, bolder than code; keep the same cell width.
                val sfm = rwSectionPaint.fontMetrics
                val sBaseline = top + (baseLineHeight - (sfm.descent - sfm.ascent)) / 2f - sfm.ascent
                drawRunStyled(canvas, dl, sIdx, eIdx, sBaseline, rwSectionPaint, errSpans)
            }
            val sectionDrawn = rwShellMode && hasTokenKind(tk, 12)
            var cursorIdx = sIdx
            var t = if (sectionDrawn) tk.size else 0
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
                                drawRunStyled(canvas, dl, cursorIdx, ds, baseline, plainPaint, errSpans)
                            }
                            val runStart = max(ds, cursorIdx)
                            if (runStart < de) {
                                var previewArgb: Int? = null
                                var previewText: String? = null
                                if (rwShellMode && kind == 14 && rwColorPreviewStart >= 0) {
                                    val absLine = cacheStarts.getOrElse(rel) { -1 }
                                    if (absLine >= 0 && absLine + tStart == rwColorPreviewStart &&
                                        absLine + tEnd == rwColorPreviewEnd
                                    ) {
                                        val tokDs = dl.rawToDisp[tStart.coerceIn(0, dl.rawLen)]
                                        val tokDe = dl.rawToDisp[tEnd.coerceIn(0, dl.rawLen)]
                                        previewArgb = rwColorPreviewArgb
                                        if (runStart == tokDs && de == tokDe) previewText = rwColorPreviewText
                                    }
                                }
                                if (!(rwShellMode && kind == 14 &&
                                        drawRwColorLiteral(canvas, dl, runStart, de, top, baseline, previewArgb, previewText))
                                ) {
                                    drawRunStyled(
                                        canvas, dl, runStart, de, baseline,
                                        kindPaints.getOrElse(kind) { plainPaint }, errSpans,
                                    )
                                }
                                cursorIdx = de
                            }
                        }
                    }
                }
                t += 3
            }
            if (!sectionDrawn && cursorIdx < eIdx) {
                drawRunStyled(canvas, dl, cursorIdx, eIdx, baseline, plainPaint, errSpans)
            }
            // Underline ROOT: file references — hugs the glyph bottoms and scales with the font
            // (a fixed 3dp sat ~9px under the baseline at 14sp, leaving an empty band under the
            // path that pushed the caret / text apart and made precise input look off).
            // Horizontally the line is measured against the actually painted glyph runs
            // (ink bounds), not the monospace cell grid: cell edges include the glyph side
            // bearings, so a long path used to stick out past its first/last real glyph.
            if (dl.rootLinks.isNotEmpty()) {
                val uy = baseline + max(1.5f, textSizePx * 0.08f)
                for (link in dl.rootLinks) {
                    if (link.rawStart < 0 || link.rawEnd > dl.rawLen || link.rawEnd <= link.rawStart) continue
                    val ds0 = dl.rawToDisp[link.rawStart]
                    val de0 = dl.rawToDisp[link.rawEnd]
                    if (de0 > sIdx && ds0 < eIdx) {
                        val ink = rootLinkInkSpan(dl, tk, ds0, de0, sIdx, eIdx)
                        if (ink != null && ink.second > ink.first) {
                            canvas.drawLine(ink.first, uy, ink.second, uy, rootLinkPaint)
                        }
                    }
                }
            }
            if (rwAnimationLines.containsKey(lineNo) && dl.cells > 0) {
                val uy = baseline + max(2f, textSizePx * 0.11f)
                canvas.drawLine(0f, uy, dl.cells * charWidth, uy, rwAnimationUnderlinePaint)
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
                    // Caret follows the real font box (ascent/descent ± 1dp, clamped inside the
                    // code row) instead of fixed 2dp insets, so it matches the glyphs at every
                    // font size and never leaves an empty band / runs through the ROOT underline.
                    val cBase = top + (baseLineHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent
                    val cPad = 1f * density
                    val cTop = (cBase + fm.ascent - cPad).coerceAtLeast(top + 0.5f * density)
                    val cBottom = (cBase + fm.descent + cPad)
                        .coerceAtMost(top + baseLineHeight - 0.5f * density)
                    canvas.drawRect(cx, cTop, cx + cursorWidth, max(cBottom, cTop + 2f), cursorPaint)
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

    private fun hasTokenKind(tk: IntArray, kindWanted: Int): Boolean {
        var t = 0
        while (t + 2 < tk.size) {
            if (tk[t + 2] == kindWanted) return true
            t += 3
        }
        return false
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

    /**
     * Horizontal ink bounds (x1, x2) of the display range [ds0, de0), measured with the
     * exact token runs/paints used by drawEditor. Unlike `cellAt * charWidth`, this trims
     * the glyph side bearings so a ROOT: underline starts at the first real glyph edge and
     * ends at the last real glyph edge instead of sticking out by blank cell space.
     */
    private fun rootLinkInkSpan(
        dl: DisplayLine,
        tk: IntArray,
        ds0: Int,
        de0: Int,
        visStart: Int,
        visEnd: Int,
    ): Pair<Float, Float>? {
        val from = max(ds0, visStart)
        val to = min(de0, visEnd)
        if (to <= from || from < 0 || to > dl.display.length) return null
        var left = Float.NaN
        var right = Float.NaN
        val plainPaint = if (rwShellMode) rwTextPaint else textPaint
        val kindPaints = if (rwShellMode) rwTokenPaints else tokenPaints
        fun visit(runStart: Int, runEnd: Int, paint: Paint) {
            val a = max(runStart, from)
            val b = min(runEnd, to)
            if (b <= a) return
            val runX = dl.cellAt[runStart.coerceIn(0, dl.cellAt.size - 1)] * charWidth
            val segX = runX + paint.measureText(dl.display, runStart, a)
            paint.getTextBounds(dl.display, a, b, rootLinkBounds)
            if (left.isNaN()) left = segX + rootLinkBounds.left
            right = segX + rootLinkBounds.right
        }
        var cursorIdx = 0
        var t = 0
        while (t + 2 < tk.size && cursorIdx < to) {
            val tStart = tk[t]
            val tLen = tk[t + 1]
            val kind = tk[t + 2]
            val tEnd = min(tStart + tLen, dl.rawLen)
            if (tStart in 0..dl.rawLen && tEnd > tStart) {
                val ds = dl.rawToDisp[tStart]
                val de = dl.rawToDisp[tEnd]
                if (de > cursorIdx) {
                    val rs = max(ds, cursorIdx)
                    if (rs > cursorIdx) visit(cursorIdx, rs, plainPaint)
                    visit(rs, de, kindPaints.getOrElse(kind) { plainPaint })
                    cursorIdx = de
                }
            }
            t += 3
        }
        if (cursorIdx < dl.display.length) visit(cursorIdx, dl.display.length, plainPaint)
        return if (left.isNaN() || right.isNaN()) null else Pair(left, right)
    }

    /**
     * MT .Rw_Shell.mtsx parseColor(2,auto,HEX,default): #RRGGBB / #AARRGGBB at
     * line end is drawn as a filled chip. Background is black for bright colours
     * (luminance > 50%) and white otherwise; glyphs use the parsed colour composited
     * over that background with its alpha (AARRGGBB). Returns true when drawn.
     */
    /**
     * INI color literal rendering: glyphs and a matching underline use the literal's
     * own colour; colours too close to the dark editor background (grey, near-black…)
     * get a light grey-white (#E6E6E6) chip behind the hex text for readability.
     * `#RRGGBB` / `#AARRGGBB`; [overrideArgb]/[overrideText] render a live HSV preview
     * without touching the document. Returns true when drawn.
     */
    private fun drawRwColorLiteral(
        canvas: Canvas,
        dl: DisplayLine,
        start: Int,
        end: Int,
        top: Float,
        baseline: Float,
        overrideArgb: Int? = null,
        overrideText: String? = null,
    ): Boolean {
        if (start < 0 || end > dl.display.length || end <= start) return false
        val rawText = overrideText ?: dl.display.substring(start, end)
        if (!rawText.startsWith("#")) return false
        val argb = overrideArgb ?: RwColorCode.parseLiteral(rawText) ?: return false
        val x1 = dl.cellAt[start.coerceIn(0, dl.cellAt.size - 1)] * charWidth
        val x2 = dl.cellAt[end.coerceIn(0, dl.cellAt.size - 1)] * charWidth
        if (x2 <= x1) return false
        val chip = RwColorCode.needsLightChip(argb)
        if (chip) {
            rwColorBgPaint.color = (0xFF shl 24) or RwColorCode.LIGHT_CHIP_RGB
            canvas.drawRect(x1, top, x2, top + baseLineHeight, rwColorBgPaint)
        }
        val paintColor = RwColorCode.displayColor(argb, chip)
        rwColorTextPaint.color = paintColor
        if (overrideText != null) {
            canvas.drawText(overrideText, 0, overrideText.length, x1, baseline, rwColorTextPaint)
        } else {
            canvas.drawText(dl.display, start, end, x1, baseline, rwColorTextPaint)
        }
        // Coloured underline hugging the hex code so dark/grey colours still read as previews.
        val d = density
        val ulH = max(1.5f * d, textSizePx * 0.085f)
        val uy = min(
            baseline + max(1.8f * d, textSizePx * 0.09f),
            top + baseLineHeight - ulH - 0.6f * d,
        ).coerceAtLeast(baseline + 0.5f * d)
        rwColorBgPaint.color = paintColor
        canvas.drawRoundRect(x1 + 0.4f * d, uy, x2 - 0.4f * d, uy + ulH, ulH / 2f, ulH / 2f, rwColorBgPaint)
        return true
    }

    /** Color literal (`kind == 14` in RW Shell mode) under (x, y), with absolute doc offsets. */
    private fun colorLiteralAt(x: Float, y: Float): ColorLiteralHit? {
        if (!rwShellMode || docId < 0) return null
        val lh = lineHeight
        val lineNo = ((scrollPxY + y) / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        ensureWindow()
        val rel = lineNo - cacheFirst
        val dl = cacheLines.getOrNull(rel) ?: return null
        val tk = cacheTokens.getOrElse(rel) { IntArray(0) }
        if (tk.isEmpty()) return null
        val textLeft = gutterWidth + padH
        val cellF = (scrollPxX + (x - textLeft)) / charWidth
        val targetCell = if (cellF <= 0f) 0 else (cellF + 0.5f).toInt()
        val dispIdx = lowerBoundCells(dl.cellAt, targetCell).coerceIn(0, dl.display.length)
        val rawCol = dl.dispToRaw[dispIdx.coerceIn(0, dl.dispToRaw.size - 1)]
        val absLine = cacheStarts.getOrElse(rel) { -1 }
        if (absLine < 0) return null
        var t = 0
        while (t + 2 < tk.size) {
            val tStart = tk[t]
            val tLen = tk[t + 1]
            val kind = tk[t + 2]
            val tEnd = tStart + tLen
            if (kind == 14 && rawCol in tStart until tEnd) {
                val ds = dl.rawToDisp[tStart.coerceIn(0, dl.rawLen)]
                val de = dl.rawToDisp[tEnd.coerceIn(0, dl.rawLen)]
                if (de > ds) {
                    val literal = dl.display.substring(ds, de)
                    if (RwColorCode.parseLiteral(literal) != null) {
                        return ColorLiteralHit(absLine + tStart, absLine + tEnd, literal, lineNo)
                    }
                }
            }
            t += 3
        }
        return null
    }

    private data class ColorLiteralHit(val start: Int, val end: Int, val literal: String, val line: Int)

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

    /** Fountain-pen nib path: sharp tip at (x, tipY) widening into a rounded body below. */
    private fun handlePath(x: Float, tipY: Float, r: Float, len: Float): Path {
        val p = Path()
        val shoulderY = tipY + len * 0.70f
        p.moveTo(x, tipY)
        p.cubicTo(
            x - r * 0.18f, tipY + len * 0.22f,
            x - r * 0.72f, tipY + len * 0.48f,
            x - r * 0.92f, shoulderY,
        )
        p.cubicTo(
            x - r * 1.0f, tipY + len * 0.94f,
            x - r * 0.55f, tipY + len,
            x, tipY + len,
        )
        p.cubicTo(
            x + r * 0.55f, tipY + len,
            x + r * 1.0f, tipY + len * 0.94f,
            x + r * 0.92f, shoulderY,
        )
        p.cubicTo(
            x + r * 0.72f, tipY + len * 0.48f,
            x + r * 0.18f, tipY + len * 0.22f,
            x, tipY,
        )
        p.close()
        return p
    }

    private fun drawSelectionHandles(canvas: Canvas, textLeft: Float) {
        val anchors = listOf(Pair(selAnchorLine, selAnchorCol), Pair(cursorLine, cursorRawCol))
        val r = handleNibWidth / 2f
        val len = handleNibLength
        for ((idx, anchor) in anchors.withIndex()) {
            val (line, col) = anchor
            val g = handleGeomAt(line, col, textLeft) ?: continue
            val active = (idx == 0 && handleDrag == 1) || (idx == 1 && handleDrag == 2)
            val path = handlePath(g.tipX, g.tipY, r, len)
            // 与全局 UI 同款的外部柔和阴影：沿真实曲线笔尖轮廓逐层外扩（fill + round stroke），
            // 不再用两层平移硬拷贝近似（曲边会出现重影/硬边）。
            canvas.drawSoftBottomShadowPath(path, density, handleShadowPaint, strong = false)
            // Solid ZCode accent fill; active handle gets a subtle brighter rim.
            canvas.drawPath(path, handlePaint)
            if (active) {
                canvas.save()
                canvas.translate(g.tipX, g.tipY + len * 0.55f)
                canvas.scale(1.07f, 1.07f)
                canvas.translate(-g.tipX, -(g.tipY + len * 0.55f))
                canvas.drawPath(path, handleRimPaint)
                canvas.restore()
            }
            // Slit from the tip down to the breather hole, then the hole itself.
            val holeY = g.tipY + len * 0.52f
            canvas.drawLine(g.tipX, g.tipY + 1.5f * density, g.tipX, holeY, handleSlitPaint)
            canvas.drawCircle(g.tipX, holeY, r * 0.28f, handleDotPaint)
            canvas.drawCircle(g.tipX, holeY, r * 0.28f, handleHoleRingPaint)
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
        composingShadowRect.set(x, y, x + chipW, y + chipH)
        canvas.drawSoftBottomShadow(composingShadowRect, r, density, composingShadowPaint, strong = true)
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
        val wasHidden = completionStart < 0 || completionItems.isEmpty()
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
        assistExpanded = false
        if (wasHidden) {
            completionAnim = 0f
            completionAnimator?.cancel()
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 140L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    completionAnim = it.animatedValue as Float
                    invalidate()
                }
            }
            completionAnimator = anim
            anim.start()
        }
        invalidate()
    }

    private fun hideCompletion() {
        completionAnimator?.cancel()
        completionAnimator = null
        completionAnim = 1f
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
        // 紧凑档：屏幕宽的 56%，落在 180dp..236dp 之间（原来 70% / 最小 210dp）。
        val wantW = (width * 0.56f).coerceIn(180f * density, 236f * density)
        popupWidth = min(maxW, wantW).coerceAtLeast(160f * density).coerceAtMost(maxW)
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
        val r = 7f * d
        val anim = completionAnim.coerceIn(0f, 1f)
        val animLayer = if (anim < 0.999f) {
            canvas.saveLayerAlpha(
                left - 18f * d, top - 18f * d, left + w + 18f * d, top + h + 18f * d,
                (255f * anim).roundToInt().coerceIn(0, 255),
            )
        } else {
            -1
        }
        if (anim < 0.999f) {
            canvas.scale(0.96f + 0.04f * anim, 0.94f + 0.06f * anim, left, top + h)
        }
        // 与对话框 / 子菜单 / 侧栏同一套外部柔和投影：12 层外扩轮廓、半径 4.5dp、向下偏移 2.16dp、
        // strong(maxAlpha 0.70)。纯黑画笔的 alpha 由 drawSoftBottomShadow 逐层改写。
        popupShadowRect.set(left, top, left + w, top + h)
        canvas.drawSoftBottomShadow(popupShadowRect, r, d, popupShadowPaint, strong = true)
        canvas.drawRoundRect(left, top, left + w, top + h, r, r, popupBgPaint)
        canvas.drawRoundRect(left + 0.5f * d, top + 0.5f * d, left + w - 0.5f * d, top + h - 0.5f * d, r, r, popupBorderPaint)

        val rowsTop = top + completionPad
        val rowsBottom = top + h - completionPad
        val rowsLeft = left + 2.5f * d
        val rowsRight = left + w - 2.5f * d
        val fmMain = popupMonoPaint.fontMetrics
        val textX = left + 8f * d
        val rightPad = left + w - 6f * d

        val saved = canvas.save()
        canvas.clipRect(left + 1f * d, rowsTop, left + w - 1f * d, rowsBottom)
        for (i in completionItems.indices) {
            val item = completionItems[i]
            val rowTop = rowsTop + i * completionRowH - completionScrollY
            if (rowTop + completionRowH <= rowsTop || rowTop >= rowsBottom) continue
            if (i == completionSelected) {
                val sr = 3.5f * d
                canvas.drawRoundRect(rowsLeft, rowTop + 0.5f * d, rowsRight, rowTop + completionRowH - 0.5f * d, sr, sr, popupSelPaint)
                canvas.drawRoundRect(
                    rowsLeft + 1.2f * d, rowTop + 3.5f * d,
                    rowsLeft + 2.8f * d, rowTop + completionRowH - 3.5f * d,
                    1f * d, 1f * d, popupSelBarPaint,
                )
            }
            val baseline = rowTop + (completionRowH - (fmMain.descent - fmMain.ascent)) / 2f - fmMain.ascent
            val codeW = popupMonoPaint.measureText(item.code)
            canvas.drawText(item.code, textX, baseline, popupMonoPaint)
            if (item.trans.isNotEmpty()) {
                val tx = textX + codeW + 6f * d
                if (rightPad - tx > 12f * d) {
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
            val thumbH = max(10f * d, trackH * completionVisibleRows / n)
            val maxScroll = completionMaxScroll()
            val frac = if (maxScroll > 0f) completionScrollY / maxScroll else 0f
            val thumbTop = trackTop + (trackH - thumbH) * frac
            val sx = left + w - 3.5f * d
            val sw = 1.5f * d
            canvas.drawRoundRect(sx, thumbTop, sx + sw, thumbTop + thumbH, sw / 2f, sw / 2f, popupScrollPaint)
        }
        if (animLayer >= 0) canvas.restoreToCount(animLayer)
    }

    // =====================================================================
    // Floating selection action bar (光标上方浮条)
    // =====================================================================

    /** True when the floating bar should be on screen right now. */
    private fun selectionBarVisible(): Boolean =
        docId >= 0 && width > 0 && height > 0 && hasSelection() && handleDrag == 0 && !pinching

    /**
     * Place the 剪切 / 复制 / 粘贴 / 全选 / 取消 bar directly above the selection.
     * Falls back to above the 「待填入」 panel and then to below the selection
     * (below the pen-nib handles) so it never clips and never covers the panel.
     * Returns false when the bar must stay hidden.
     */
    private fun layoutSelectionBar(): Boolean {
        selBarRect.setEmpty()
        for (r in selBarBtnRects) r.setEmpty()
        if (!selectionBarVisible()) return false
        val d = density
        val barH = 32f * d
        val btnPadX = 11f * d
        val outerPad = 3f * d
        val margin = 4f * d
        val gap = 5f * d

        // ---- width: five tight buttons, scaled down only on very narrow screens ----
        val widths = FloatArray(selBarLabels.size)
        var inner = 0f
        for (i in selBarLabels.indices) {
            widths[i] = selBarLabelPaint.measureText(selBarLabels[i]) + btnPadX * 2f
            inner += widths[i]
        }
        val availW = (width - margin * 2f - outerPad * 2f).coerceAtLeast(1f)
        val scale = if (inner > availW) availW / inner else 1f
        val barW = outerPad * 2f + inner * scale

        // ---- anchor: horizontal centre of the visible part of the selection ----
        val textLeft = gutterWidth + padH
        val topLine = min(selAnchorLine, cursorLine)
        val bottomLine = max(selAnchorLine, cursorLine)
        val firstVisible = (scrollPxY / lineHeight).toInt().coerceIn(0, max(0, lineCount - 1))
        val lastVisible = ((scrollPxY + height) / lineHeight).toInt().coerceIn(0, max(0, lineCount - 1))
        // Keep the bar on screen even when the selection starts / ends outside the viewport.
        val aTop = topLine.coerceIn(firstVisible, max(firstVisible, lastVisible))
        val aBottom = bottomLine.coerceIn(firstVisible, max(firstVisible, lastVisible))
        val bounds = selectionBounds()
        var leftX = Float.MAX_VALUE
        var rightX = -Float.MAX_VALUE
        if (bounds != null) {
            for (lineNo in aTop..aBottom) {
                val rel = lineNo - cacheFirst
                val dl = cacheLines.getOrNull(rel) ?: continue
                val ls = cacheStarts.getOrElse(rel) { -1 }
                if (ls < 0) continue
                val le = ls + dl.rawLen
                val cs = max(bounds.first, ls)
                val ce = min(bounds.second, le)
                if (ce <= cs) continue
                val ds = dl.rawToDisp[(cs - ls).coerceIn(0, dl.rawLen)]
                val de = dl.rawToDisp[(ce - ls).coerceIn(0, dl.rawLen)]
                val x1 = textLeft + dl.cellAt[ds] * charWidth - scrollPxX
                val x2 = textLeft + dl.cellAt[de] * charWidth - scrollPxX
                if (x1 < leftX) leftX = x1
                if (x2 > rightX) rightX = x2
            }
        }
        if (rightX < leftX) {
            // Nothing of the selection is in the loaded window → fall back to the caret column.
            val dl = cacheLines.getOrNull(cursorLine - cacheFirst)
            val cx = if (dl != null) {
                val col = cursorRawCol.coerceIn(0, dl.rawLen)
                textLeft + dl.cellAt[dl.rawToDisp[col]] * charWidth - scrollPxX
            } else {
                textLeft
            }
            leftX = cx
            rightX = cx
        }
        val barLeft = ((leftX + rightX) / 2f - barW / 2f)
            .coerceIn(margin, max(margin, width - barW - margin))

        // ---- vertical placement: above the selection → above the assist panel → below ----
        val selTop = aTop * lineHeight - scrollPxY
        val selBottom = (aBottom + 1) * lineHeight - scrollPxY
        val belowY = selBottom + handleNibLength + gap
        val panel = assistPanelRect
        val panelOn = panel.width() > 0f && panel.height() > 0f

        fun fits(y: Float): Boolean = y >= margin && y + barH <= height - margin
        fun hitsPanel(y: Float): Boolean {
            if (!panelOn) return false
            if (y + barH <= panel.top || y >= panel.bottom) return false
            return barLeft < panel.right && barLeft + barW > panel.left
        }

        val aboveY = selTop - gap - barH
        val abovePanelY = panel.top - gap - barH
        // Only stack above the assist panel when that panel really sits above the selection.
        val panelAbove = panelOn && panel.bottom <= selTop + 1f
        val y = when {
            fits(aboveY) && !hitsPanel(aboveY) -> aboveY
            panelAbove && fits(abovePanelY) -> abovePanelY
            fits(belowY) && !hitsPanel(belowY) -> belowY
            fits(aboveY) -> aboveY
            fits(belowY) -> belowY
            else -> aboveY.coerceIn(margin, max(margin, height - barH - margin))
        }

        selBarRect.set(barLeft, y, barLeft + barW, y + barH)
        var x = barLeft + outerPad
        for (i in selBarLabels.indices) {
            val w = widths[i] * scale
            selBarBtnRects[i].set(x, y, x + w, y + barH)
            x += w
        }
        return true
    }

    /** Index of the button under (x, y), -1 when the point is outside the bar. */
    private fun selectionBarIndexAt(x: Float, y: Float): Int {
        if (!selBarRect.contains(x, y)) return -1
        for (i in selBarBtnRects.indices) {
            if (selBarBtnRects[i].contains(x, y)) return i
        }
        return -1
    }

    private fun drawSelectionBar(canvas: Canvas) {
        if (!layoutSelectionBar()) return
        val d = density
        val rect = selBarRect
        val r = 7f * d
        selBarShadowRect.set(rect)
        canvas.drawSoftBottomShadow(selBarShadowRect, r, d, selBarShadowPaint, strong = true)
        canvas.drawRoundRect(rect, r, r, selBarBgPaint)
        canvas.drawRoundRect(
            rect.left + 0.5f * d, rect.top + 0.5f * d,
            rect.right - 0.5f * d, rect.bottom - 0.5f * d, r, r, selBarBorderPaint,
        )
        val fm = selBarLabelPaint.fontMetrics
        for (i in selBarLabels.indices) {
            val b = selBarBtnRects[i]
            if (i == selBarPressed) {
                canvas.drawRoundRect(
                    b.left + 2f * d, b.top + 2.5f * d,
                    b.right - 2f * d, b.bottom - 2.5f * d,
                    5f * d, 5f * d, selBarPressPaint,
                )
            }
            val label = selBarLabels[i]
            selBarLabelPaint.color = selBarColors[i]
            val baseline = b.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, b.centerX() - selBarLabelPaint.measureText(label) / 2f, baseline, selBarLabelPaint)
        }
    }

    /** Run one bar action through the view's own editing API (toasts go out via the listener). */
    private fun performSelectionBarAction(index: Int) {
        when (index) {
            0 -> cutSelection()
            1 -> copySelection()
            2 -> paste()
            3 -> selectAll()
            4 -> clearSelectionPublic()
        }
        invalidate()
    }

    // =====================================================================
    // Cursor assist panel: current line preview + 「待填入」 suggestions
    // =====================================================================

    private fun assistActiveLine(): Int = when (handleDrag) {
        1 -> selAnchorLine
        else -> cursorLine
    }

    private fun buildAssistData(): AssistData? {
        if (docId < 0 || cacheFirst < 0) return null
        ensureWindow()
        val line = assistActiveLine().coerceIn(0, max(0, lineCount - 1))
        val rel = line - cacheFirst
        val dl = cacheLines.getOrNull(rel) ?: return null
        val lineStart = cacheStarts.getOrElse(rel) { -1 }
        if (lineStart < 0) return null
        val raw = try {
            NativeBridge.nativeGetText(docId, lineStart, lineStart + dl.rawLen)
        } catch (e: Exception) {
            return null
        }
        if (raw.length != dl.rawLen) return null
        val activeCol = (if (line == cursorLine) cursorRawCol else selAnchorCol).coerceIn(0, raw.length)
        val doc = rwDocContext
        val section = doc?.sectionAtLine(line)
        val info = RwFieldFill.analyzeLine(raw, activeCol, documentPath, section, doc)
        // 「跳转」：当前行的 ROOT: 链接或 file 字段值能解析成可达路径时才出现。
        val jumpTarget = resolveAssistJump(raw, activeCol, info)
        var selS = -1
        var selE = -1
        val b = selectionBounds()
        if (b != null) {
            val le = lineStart + raw.length
            val s = max(b.first, lineStart)
            val e = min(b.second, le)
            if (e > s) {
                selS = s - lineStart
                selE = e - lineStart
            }
        }
        return AssistData(line, lineStart, raw, info, activeCol, selS, selE, jumpTarget)
    }

    /** 「跳转」 target of the current line (cached; only hits the file system when it changes). */
    private fun resolveAssistJump(raw: String, activeCol: Int, info: RwFieldInfo?): String? {
        val candidate = try {
            RwFieldFill.jumpCandidate(raw, activeCol, info)
        } catch (e: Exception) {
            null
        }
        return assistJumpTargetFor(candidate)
    }

    private fun assistVisible(data: AssistData?): Boolean {
        if (!assistEnabled) return false
        if (docId < 0 || width <= 0 || height <= 0) return false
        if (completionStart >= 0 && completionItems.isNotEmpty()) return false
        if (pinching) return false
        // Selection mode uses the floating selection bar above the cursor (plus
        // the bottom 翻译 action); hide 待填入 so the bar hugs the selection.
        if (hasSelection() || handleDrag != 0) return false
        if (!isFocused || data == null) return false
        return data.info != null
    }

    private fun wrapAssistText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val out = ArrayList<String>()
        if (text.isEmpty() || maxWidth <= 0f) return out
        var start = 0
        while (start < text.length && out.size < maxLines) {
            var count = paint.breakText(text, start, text.length, true, maxWidth, null)
            if (count <= 0) count = 1
            if (start + count < text.length) {
                val window = text.substring(start, start + count)
                val brk = maxOf(
                    window.lastIndexOf('，'), window.lastIndexOf(' '),
                    window.lastIndexOf('；'), window.lastIndexOf('/'),
                )
                if (brk >= count * 2 / 3) count = brk + 1
            }
            out.add(text.substring(start, (start + count).coerceAtMost(text.length)))
            start += count
        }
        if (start < text.length && out.isNotEmpty()) {
            val last = out[out.size - 1]
            out[out.size - 1] = if (last.length > 1) last.dropLast(1) + "…" else "…"
        }
        return out
    }

    private fun ellipsizeAssist(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ell = "…"
        val ellW = paint.measureText(ell)
        if (maxWidth <= ellW) return ell
        var n = paint.breakText(text, 0, text.length, true, maxWidth - ellW, null)
        if (n <= 0) return ell
        if (n < text.length && Character.isLowSurrogate(text[n])) n -= 1
        return text.substring(0, n.coerceAtLeast(0)) + ell
    }

    private fun notifyAssistOverlay(visible: Boolean) {
        if (assistOverlayNotified == visible) return
        assistOverlayNotified = visible
        listener?.onAssistOverlayChanged(visible)
    }

    /** Identity of the field + its option set; the collapsed-group state is bound to it. */
    private fun assistGroupKeyOf(data: AssistData, info: RwFieldInfo?): String {
        if (info == null) return "none"
        var h = info.options.size
        for (o in info.options) h = h * 31 + o.value.hashCode() * 3 + o.group.hashCode()
        return "${data.line}|${info.key}|${info.typeLabel}|$documentPath|$h"
    }

    private fun obtainAssistRect(): RectF {
        val pool = assistRectPool
        return if (pool.isNotEmpty()) pool.removeAt(pool.size - 1) else RectF()
    }

    /** Hand the previous frame's chip / header rects back to the pool (no per-frame garbage). */
    private fun recycleAssistRects() {
        for (p in assistChipRects) assistRectPool.add(p.first)
        for (g in assistGroupRects) assistRectPool.add(g.rect)
        assistChipRects.clear()
        assistGroupRects.clear()
    }

    /**
     * Measure + wrap the option chips and the group header rows in content space
     * (x relative to the content left, y from 0). Returns the content height.
     *
     * Cached: only rebuilt when the field / panel width / collapsed groups change, so a unit
     * field with 120+ chips is measured once instead of on every frame. Fields whose options
     * carry no [RwFillOption.group] are laid out exactly as before (no headers, no extra gaps).
     */
    private fun buildAssistContent(
        info: RwFieldInfo,
        contentW: Float,
        chipPadX: Float,
        chipH: Float,
        headerH: Float,
    ): Float {
        val sig = "$assistGroupKey|$contentW|$assistCollapsedStamp"
        if (sig == assistLayoutSig) return assistLayoutContentH
        assistLayoutSig = sig
        assistLayoutChips.clear()
        assistLayoutChipPos.clear()
        assistLayoutGroups.clear()
        val d = density
        val chipGapX = 4f * d
        val chipGapY = 4f * d
        val groupGapY = 3f * d
        val headerGapY = 2.5f * d
        val options = info.options
        // 只有带 group 的字段（单位类型）才画分组标题；其它字段排布与从前完全一致。
        val grouped = options.any { it.group.isNotEmpty() }
        val counts = HashMap<String, Int>()
        if (grouped) {
            for (o in options) {
                if (o.group.isNotEmpty()) counts[o.group] = (counts[o.group] ?: 0) + 1
            }
        }
        var rowX = 0f
        var y = 0f
        var rowOpen = false
        var pendingGap = 0f
        var currentGroup = ""
        for (o in options) {
            val g = if (grouped) o.group else ""
            if (g != currentGroup) {
                if (rowOpen) {
                    y += chipH + chipGapY
                    rowX = 0f
                    rowOpen = false
                }
                currentGroup = g
                pendingGap = 0f
                if (g.isNotEmpty()) {
                    // 分组标题：标签 + 数量，点一下折叠 / 展开；折叠后整组 chip 不进布局。
                    val collapsed = assistCollapsedGroups.contains(g)
                    if (y > 0f) y += groupGapY
                    assistLayoutGroups.add(AssistGroupRow(g, counts[g] ?: 0, collapsed, y, headerH))
                    y += headerH
                    pendingGap = headerGapY
                    if (collapsed) continue
                }
            } else if (g.isNotEmpty() && assistCollapsedGroups.contains(g)) {
                continue
            }
            if (pendingGap > 0f) {
                y += pendingGap
                pendingGap = 0f
            }
            val txt = if (o.label.isNotEmpty()) "${o.value} · ${o.label}" else o.value
            val w = (assistChipTextPaint.measureText(txt) + chipPadX * 2f).coerceAtMost(contentW)
            if (rowOpen && rowX + w > contentW) {
                y += chipH + chipGapY
                rowX = 0f
                rowOpen = false
            }
            assistLayoutChips.add(Pair(o, txt))
            assistLayoutChipPos.add(floatArrayOf(rowX, y, w))
            rowX += w + chipGapX
            rowOpen = true
        }
        assistLayoutContentH = if (rowOpen) y + chipH else y
        return assistLayoutContentH
    }

    /** Collapse / expand one group of the option picker (rebuilds the cached layout). */
    private fun toggleAssistGroup(label: String) {
        if (!assistCollapsedGroups.remove(label)) assistCollapsedGroups.add(label)
        assistCollapsedStamp++
        assistScroller.forceFinished(true)
        invalidate()
    }

    /** Width of the 「待填入」 pill (label measured once; the paint never changes). */
    private fun assistPillWidth(d: Float): Float {
        if (assistPillLabelW <= 0f) assistPillLabelW = assistPillTextPaint.measureText("待填入")
        return assistPillLabelW + 12f * d
    }

    /** Width of the 「跳转」 chip: label + small arrow glyph + padding (measured once). */
    private fun assistJumpChipWidth(d: Float): Float {
        if (assistJumpLabelW <= 0f) assistJumpLabelW = assistPillTextPaint.measureText(assistJumpLabel)
        return 5.5f * d * 2f + assistJumpLabelW + 2.5f * d + assistJumpArrowW
    }

    /** Width of the 「换算」 chip for recovery-rate fields (label + padding, measured once). */
    private fun assistCalcChipWidth(d: Float): Float {
        if (assistCalcLabelW <= 0f) assistCalcLabelW = assistPillTextPaint.measureText(assistCalcLabel)
        return 5.5f * d * 2f + assistCalcLabelW
    }

    /** Compute the assist panel geometry; returns null when it should be hidden. */
    private fun layoutAssistPanel(): AssistData? {
        recycleAssistRects()
        assistHintLines.clear()
        assistPanelRect.setEmpty()
        assistPreviewRect.setEmpty()
        assistToggleRect.setEmpty()
        assistChipsRect.setEmpty()
        assistJumpRect.setEmpty()
        assistJumpChipRect.setEmpty()
        assistCalcRect.setEmpty()
        assistCalcChipRect.setEmpty()
        assistChipsContentH = 0f
        assistMaxScroll = 0f
        val data = buildAssistData()
        assistData = data
        assistLineDisplay = null
        if (data == null || !assistVisible(data)) {
            notifyAssistOverlay(false)
            if (assistScrollY != 0f || !assistScroller.isFinished) {
                assistScrollY = 0f
                assistScroller.forceFinished(true)
            }
            assistScrollKey = ""
            return null
        }
        // 面板只要在屏幕上（折叠 / 展开都算）就通知 UI：右下角的代码检查悬浮面板让位。
        notifyAssistOverlay(true)
        if (!assistExpanded) {
            assistScrollY = 0f
            assistScroller.forceFinished(true)
        }
        val rel = data.line - cacheFirst
        val dl = cacheLines.getOrNull(rel) ?: return null
        assistLineDisplay = dl
        val d = density
        // 紧凑档：宽 ≤264dp、预览 24dp、开关行 22dp、选项 chip 20dp、分组标题 18dp、圆角 8dp。
        val pad = 6.5f * d
        val previewH = 24f * d
        val toggleH = 22f * d
        val gap = 4.5f * d
        val panelW = min(width - 12f * d, 264f * d).coerceAtLeast(150f * d)
        val contentW = panelW - pad * 2f
        val info = data.info
        // 换了行 / 换了字段就回到选项区顶部。
        val scrollKey = "${data.line}:${info?.key ?: ""}"
        if (scrollKey != assistScrollKey) {
            assistScrollKey = scrollKey
            assistScrollY = 0f
            assistScroller.forceFinished(true)
        }
        // 分组折叠状态不跨字段保留：换行 / 换字段 / 选项集合变了就全部展开。
        val groupKey = assistGroupKeyOf(data, info)
        if (groupKey != assistGroupKey) {
            assistGroupKey = groupKey
            if (assistCollapsedGroups.isNotEmpty()) {
                assistCollapsedGroups.clear()
                assistCollapsedStamp++
            }
        }
        if (assistExpanded) {
            val hint = info?.hint ?: "当前行没有可填写的代码字段"
            assistHintLines.addAll(wrapAssistText(hint, assistHintPaint, contentW, 2))
        }
        val chipPadX = 6f * d
        val chipH = 20f * d
        val headerH = 18f * d
        val hasContent = assistExpanded && info != null && info.options.isNotEmpty()
        val chipsH = if (hasContent) {
            buildAssistContent(info!!, contentW, chipPadX, chipH, headerH)
        } else {
            0f
        }
        val hintLineH = 12.5f * d
        val hintH = if (assistExpanded) assistHintLines.size * hintLineH else 0f
        val margin = 4f * d
        val hintBlockH = if (assistExpanded) gap + hintH else 0f
        val fixedH = pad + previewH + gap + toggleH + hintBlockH
        val chipsGap = if (hasContent) gap else 0f
        // 展开区封顶：选项区最多 chipsMaxH（约 4 行 chip），再高就在面板内滚动，
        // 面板永远不会长到遮住整屏代码；小屏 / 键盘弹起时再按剩余高度收缩。
        val chipsMaxH = 92f * d
        val roomForChips = max(chipH, height - margin * 2f - fixedH - chipsGap - pad)
        val chipsViewH = if (!hasContent) 0f else min(chipsH, min(chipsMaxH, roomForChips))
        assistChipsContentH = chipsH
        assistMaxScroll = max(0f, chipsH - chipsViewH)
        assistScrollY = assistScrollY.coerceIn(0f, assistMaxScroll)
        val panelH = fixedH + (if (hasContent) chipsGap + chipsViewH else 0f) + pad
        val lineTop = data.line * lineHeight - scrollPxY
        val lineBottom = lineTop + lineHeight
        var top = lineTop - 5f * d - panelH
        if (top < margin) top = lineBottom + 4f * d
        if (top + panelH > height - margin) top = height - margin - panelH
        top = top.coerceAtLeast(margin)
        val textLeft = gutterWidth + padH
        val col = data.activeCol.coerceIn(0, dl.rawLen)
        val disp = dl.rawToDisp[col]
        val anchorX = textLeft + dl.cellAt[disp] * charWidth - scrollPxX
        val left = (anchorX - 14f * d).coerceIn(margin, max(margin, width - panelW - margin))
        assistPanelRect.set(left, top, left + panelW, top + panelH)
        assistPreviewRect.set(left + pad, top + pad, left + panelW - pad, top + pad + previewH)
        assistToggleRect.set(
            left + pad, top + pad + previewH + gap,
            left + panelW - pad, top + pad + previewH + gap + toggleH,
        )
        // 「跳转」动作 chip：折叠 / 展开都常驻开关行，夹在标题与右侧箭头之间；
        // 标题让出宽度继续省略，chip 自身优先保证完整可见（面板再窄也不裁它）。
        if (data.jumpTarget != null) {
            val tr = assistToggleRect
            val chipH = 17f * d
            val cy = tr.centerY()
            val chipW = assistJumpChipWidth(d)
            val chevronLeft = tr.right - 13.5f * d
            val chipRight = chevronLeft - 5f * d
            val minLeft = tr.left + assistPillWidth(d) + 4f * d
            val chipLeft = (chipRight - chipW).coerceAtLeast(minLeft)
            assistJumpChipRect.set(chipLeft, cy - chipH / 2f, chipLeft + chipW, cy + chipH / 2f)
            // 命中区比视觉 chip 宽（至少 44dp），纵向铺满开关行；不越界、不抢右侧箭头。
            val hitW = max(chipW, 44f * d)
            var hitLeft = assistJumpChipRect.centerX() - hitW / 2f
            var hitRight = hitLeft + hitW
            if (hitLeft < tr.left) {
                hitRight += tr.left - hitLeft
                hitLeft = tr.left
            }
            if (hitRight > chevronLeft) {
                hitLeft = max(tr.left, hitLeft - (hitRight - chevronLeft))
                hitRight = chevronLeft
            }
            assistJumpRect.set(hitLeft, tr.top, hitRight, tr.bottom)
        }
        // 「换算」 action chip（[core] 恢复速度字段）：与「跳转」同槽位；字段类型互斥。
        if (data.jumpTarget == null && info != null && info.kind == "regen") {
            val tr = assistToggleRect
            val chipH = 17f * d
            val cy = tr.centerY()
            val chipW = assistCalcChipWidth(d)
            val chevronLeft = tr.right - 13.5f * d
            val chipRight = chevronLeft - 5f * d
            val minLeft = tr.left + assistPillWidth(d) + 4f * d
            val chipLeft = (chipRight - chipW).coerceAtLeast(minLeft)
            assistCalcChipRect.set(chipLeft, cy - chipH / 2f, chipLeft + chipW, cy + chipH / 2f)
            val hitW = max(chipW, 44f * d)
            var hitLeft = assistCalcChipRect.centerX() - hitW / 2f
            var hitRight = hitLeft + hitW
            if (hitLeft < tr.left) {
                hitRight += tr.left - hitLeft
                hitLeft = tr.left
            }
            if (hitRight > chevronLeft) {
                hitLeft = max(tr.left, hitLeft - (hitRight - chevronLeft))
                hitRight = chevronLeft
            }
            assistCalcRect.set(hitLeft, tr.top, hitRight, tr.bottom)
        }
        var y = top + pad + previewH + gap + toggleH
        if (assistExpanded) {
            y += gap
            assistHintTop = y
            y += hintH
            if (hasContent) {
                y += chipsGap
                assistChipsRect.set(left + pad, y, left + panelW - pad, y + chipsViewH)
                for (i in assistLayoutChips.indices) {
                    val p = assistLayoutChipPos[i]
                    // y 以选项区内容顶端为 0（内容坐标），绘制 / 命中时再加滚动偏移。
                    val r = obtainAssistRect()
                    r.set(left + pad + p[0], p[1], left + pad + p[0] + p[2], p[1] + chipH)
                    assistChipRects.add(Pair(r, assistLayoutChips[i].first))
                }
                for (g in assistLayoutGroups) {
                    val r = obtainAssistRect()
                    r.set(left + pad, g.y, left + panelW - pad, g.y + g.h)
                    assistGroupRects.add(AssistGroupHit(r, g.label, g.count))
                }
            }
        }
        return data
    }

    private fun drawAssistPanel(canvas: Canvas) {
        val data = layoutAssistPanel()
        if (data == null) {
            if (assistAnimVisible) {
                assistAnimVisible = false
                assistAnimKey = ""
                assistAnim = 1f
                assistAnimator?.cancel()
                assistAnimator = null
            }
            return
        }
        val dl = assistLineDisplay ?: return
        val d = density
        val info = data.info
        val rect = assistPanelRect
        val animKey = "${data.line}:${info?.key.orEmpty()}:${assistExpanded}:${data.raw.length}:${info?.typeLabel.orEmpty()}"
        if (animKey != assistAnimKey) {
            val first = !assistAnimVisible
            assistAnimVisible = true
            assistAnimKey = animKey
            assistAnim = if (first) 0f else 0.55f
            assistAnimator?.cancel()
            val animator = ValueAnimator.ofFloat(assistAnim, 1f).apply {
                duration = if (first) 150L else 130L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    assistAnim = it.animatedValue as Float
                    invalidate()
                }
            }
            assistAnimator = animator
            animator.start()
        }
        val anim = assistAnim.coerceIn(0f, 1f)
        val animLayer = if (anim < 0.999f) {
            canvas.saveLayerAlpha(
                rect.left - 16f * d, rect.top - 16f * d, rect.right + 16f * d, rect.bottom + 16f * d,
                (255f * anim).roundToInt().coerceIn(0, 255),
            )
        } else {
            -1
        }
        if (anim < 0.999f) {
            canvas.scale(0.96f + 0.04f * anim, 0.90f + 0.10f * anim, rect.left, rect.top)
        }
        val r = 8f * d
        popupShadowRect.set(rect)
        canvas.drawSoftBottomShadow(popupShadowRect, r, d, assistShadowPaint, strong = true)
        canvas.drawRoundRect(rect, r, r, assistBgPaint)
        canvas.drawRoundRect(
            rect.left + 0.5f * d, rect.top + 0.5f * d,
            rect.right - 0.5f * d, rect.bottom - 0.5f * d, r, r, assistBorderPaint,
        )

        // ---- current code content preview ----
        val pr = assistPreviewRect
        canvas.drawRoundRect(pr, 5f * d, 5f * d, assistPreviewBgPaint)
        val innerPad = 5f * d
        // 行号列按实际位数取宽（9sp 等宽），长行号不会压到右侧代码预览上。
        val lineNoW = max(
            20f * d,
            assistMonoDimPaint.measureText("0") * (data.line + 1).toString().length + 6f * d,
        )
        val fmDim = assistMonoDimPaint.fontMetrics
        val dimBase = pr.centerY() - (fmDim.ascent + fmDim.descent) / 2f
        assistMonoDimPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText((data.line + 1).toString(), pr.left + innerPad + lineNoW - 4f * d, dimBase, assistMonoDimPaint)
        assistMonoDimPaint.textAlign = Paint.Align.LEFT
        val codeLeft = pr.left + innerPad + lineNoW
        val codeRight = pr.right - innerPad
        val codeW = (codeRight - codeLeft).coerceAtLeast(1f)
        val dispStr = dl.display
        val fmMain = assistMonoPaint.fontMetrics
        val baseMain = pr.centerY() - (fmMain.ascent + fmMain.descent) / 2f
        val saved = canvas.save()
        canvas.clipRect(codeLeft, pr.top + 2f * d, codeRight, pr.bottom - 2f * d)
        fun xAt(dispIdx: Int): Float =
            assistMonoPaint.measureText(dispStr, 0, dispIdx.coerceIn(0, dispStr.length))
        if (data.selStart >= 0 && data.selEnd > data.selStart) {
            val ds = dl.rawToDisp[data.selStart.coerceIn(0, dl.rawLen)]
            val de = dl.rawToDisp[data.selEnd.coerceIn(0, dl.rawLen)]
            if (de > ds) {
                val x1 = xAt(ds)
                val x2 = xAt(de)
                canvas.drawRoundRect(
                    codeLeft + x1 - 1f * d, pr.top + 3f * d,
                    codeLeft + x2 + 1f * d, pr.bottom - 3f * d, 3f * d, 3f * d, assistSelBgPaint,
                )
            }
        } else if (info != null && info.valueEnd > info.valueStart) {
            val ds = dl.rawToDisp[info.valueStart.coerceIn(0, dl.rawLen)]
            val de = dl.rawToDisp[info.valueEnd.coerceIn(0, dl.rawLen)]
            if (de > ds) {
                val x1 = xAt(ds)
                val x2 = xAt(de)
                canvas.drawRoundRect(
                    codeLeft + x1 - 1f * d, pr.top + 3f * d,
                    codeLeft + x2 + 1f * d, pr.bottom - 3f * d, 3f * d, 3f * d, assistValueBgPaint,
                )
            }
        }
        val activeDisp = dl.rawToDisp[data.activeCol.coerceIn(0, dl.rawLen)]
        val cursorDx = xAt(activeDisp)
        val shift = if (cursorDx > codeW - 10f * d) cursorDx - codeW + 10f * d else 0f
        if (dispStr.isEmpty()) {
            canvas.drawText("（空行）", codeLeft + 2f * d, baseMain, assistMonoDimPaint)
        } else {
            canvas.drawText(dispStr, codeLeft - shift, baseMain, assistMonoPaint)
        }
        val caretX = codeLeft + cursorDx - shift
        if (caretX >= codeLeft && caretX <= codeRight) {
            canvas.drawRect(caretX, pr.top + 4f * d, caretX + 1.4f * d, pr.bottom - 4f * d, cursorPaint)
        }
        canvas.restoreToCount(saved)

        // ---- toggle row: 「待填入」 pill + field title + chevron ----
        val tr = assistToggleRect
        val pillText = "待填入"
        val pillPadX = 6f * d
        val pillW = assistPillWidth(d)
        val pillH = 17f * d
        val pillRect = RectF(tr.left, tr.centerY() - pillH / 2f, tr.left + pillW, tr.centerY() + pillH / 2f)
        canvas.drawRoundRect(pillRect, 4.5f * d, 4.5f * d, assistPillBgPaint)
        val fmPill = assistPillTextPaint.fontMetrics
        val pillBase = pillRect.centerY() - (fmPill.ascent + fmPill.descent) / 2f
        canvas.drawText(pillText, pillRect.left + pillPadX, pillBase, assistPillTextPaint)
        val title = when {
            info == null -> "当前行没有可填字段"
            !info.known -> "未登记字段"
            else -> "${info.keyTrans.ifEmpty { info.key }} · ${info.typeLabel}"
        }
        val titleLeft = pillRect.right + 6f * d
        val chevronX = tr.right - 9f * d
        // 有「跳转」/「换算」chip 时标题让出它的宽度（chip 优先）；没有时与从前逐像素一致。
        val actionChipLeft = when {
            assistJumpChipRect.width() > 0f -> assistJumpChipRect.left
            assistCalcChipRect.width() > 0f -> assistCalcChipRect.left
            else -> 0f
        }
        val titleRight = if (actionChipLeft > 0f) actionChipLeft - 5f * d else chevronX - 8f * d
        val availTitle = (titleRight - titleLeft).coerceAtLeast(1f)
        // 标题被 action chip 挤到只剩几个像素时直接不画，省略号也不许压到 chip 上。
        if (actionChipLeft <= 0f || titleRight - titleLeft > 8f * d) {
            val shownTitle = ellipsizeAssist(title, assistLabelPaint, availTitle)
            val fmLabel = assistLabelPaint.fontMetrics
            val labelBase = tr.centerY() - (fmLabel.ascent + fmLabel.descent) / 2f
            canvas.drawText(shownTitle, titleLeft, labelBase, if (info != null) assistLabelPaint else assistSubPaint)
        }
        if (info != null) {
            val cy = tr.centerY()
            val cw = 4.5f * d
            val ch = 3.2f * d
            if (assistExpanded) {
                canvas.drawLine(chevronX - cw, cy + ch, chevronX, cy - ch, assistChevronPaint)
                canvas.drawLine(chevronX + cw, cy + ch, chevronX, cy - ch, assistChevronPaint)
            } else {
                canvas.drawLine(chevronX - cw, cy - ch, chevronX, cy + ch, assistChevronPaint)
                canvas.drawLine(chevronX + cw, cy - ch, chevronX, cy + ch, assistChevronPaint)
            }
        }

        // ---- 「跳转」 action chip (drawn last so it always stays on top of the title) ----
        if (assistJumpChipRect.width() > 0f) {
            val jr = assistJumpChipRect
            val jr8 = 4.5f * d
            canvas.drawRoundRect(
                jr, jr8, jr8,
                if (assistJumpPressed) assistJumpPressedBgPaint else assistJumpBgPaint,
            )
            canvas.drawRoundRect(
                jr.left + 0.5f * d, jr.top + 0.5f * d,
                jr.right - 0.5f * d, jr.bottom - 0.5f * d, jr8, jr8, assistJumpBorderPaint,
            )
            val jb = jr.centerY() - (fmPill.ascent + fmPill.descent) / 2f
            canvas.drawText(assistJumpLabel, jr.left + 5.5f * d, jb, assistPillTextPaint)
            // 小箭头（→）：和文字一起表明「点了会打开这个路径」。
            val ay = jr.centerY()
            val ax1 = jr.right - 5.5f * d
            val ax0 = ax1 - assistJumpArrowW
            val ah = 2.6f * d
            canvas.drawLine(ax0, ay, ax1, ay, assistJumpArrowPaint)
            canvas.drawLine(ax1 - ah, ay - ah, ax1, ay, assistJumpArrowPaint)
            canvas.drawLine(ax1 - ah, ay + ah, ax1, ay, assistJumpArrowPaint)
        }

        // ---- 「换算」 action chip (recovery-rate calculator) ----
        if (assistCalcChipRect.width() > 0f) {
            val cr = assistCalcChipRect
            val cr8 = 4.5f * d
            canvas.drawRoundRect(
                cr, cr8, cr8,
                if (assistCalcPressed) assistJumpPressedBgPaint else assistJumpBgPaint,
            )
            canvas.drawRoundRect(
                cr.left + 0.5f * d, cr.top + 0.5f * d,
                cr.right - 0.5f * d, cr.bottom - 0.5f * d, cr8, cr8, assistJumpBorderPaint,
            )
            val cb = cr.centerY() - (fmPill.ascent + fmPill.descent) / 2f
            val textW = assistPillTextPaint.measureText(assistCalcLabel)
            canvas.drawText(assistCalcLabel, cr.centerX() - textW / 2f, cb, assistPillTextPaint)
        }

        // ---- expanded hint + option chips (chips scroll inside their own window) ----
        if (assistExpanded) {
            val lineH = 12.5f * d
            var hy = assistHintTop
            val fmH = assistHintPaint.fontMetrics
            for (line in assistHintLines) {
                val hb = hy + (lineH - (fmH.descent - fmH.ascent)) / 2f - fmH.ascent
                canvas.drawText(line, rect.left + 6.5f * d, hb, assistHintPaint)
                hy += lineH
            }
            val cv = assistChipsRect
            if (cv.width() > 0f && cv.height() > 0f) {
                val fmC = assistChipTextPaint.fontMetrics
                val savedV = canvas.save()
                canvas.clipRect(cv.left - 1f * d, cv.top, cv.right + 1f * d, cv.bottom)
                // ---- group headers (原版单位 121 / 模组单位 3 / 特殊 1): chevron + label + count ----
                if (assistGroupRects.isNotEmpty()) {
                    val fmG = assistGroupLabelPaint.fontMetrics
                    for (gh in assistGroupRects) {
                        val top = cv.top + gh.rect.top - assistScrollY
                        val bottom = top + (gh.rect.bottom - gh.rect.top)
                        if (bottom <= cv.top || top >= cv.bottom) continue
                        val cy = (top + bottom) / 2f
                        val collapsed = assistCollapsedGroups.contains(gh.label)
                        val cx = gh.rect.left + 4.5f * d
                        val cw = 3f * d
                        val ch = 2.3f * d
                        if (collapsed) {
                            canvas.drawLine(cx - cw * 0.6f, cy - ch * 1.15f, cx + cw * 0.6f, cy, assistChevronPaint)
                            canvas.drawLine(cx + cw * 0.6f, cy, cx - cw * 0.6f, cy + ch * 1.15f, assistChevronPaint)
                        } else {
                            canvas.drawLine(cx - cw, cy - ch * 0.6f, cx, cy + ch * 0.8f, assistChevronPaint)
                            canvas.drawLine(cx, cy + ch * 0.8f, cx + cw, cy - ch * 0.6f, assistChevronPaint)
                        }
                        val labelX = gh.rect.left + 12f * d
                        val gb = cy - (fmG.ascent + fmG.descent) / 2f
                        canvas.drawText(gh.label, labelX, gb, assistGroupLabelPaint)
                        val labelW = assistGroupLabelPaint.measureText(gh.label)
                        val countText = gh.count.toString()
                        val countX = labelX + labelW + 5f * d
                        canvas.drawText(countText, countX, gb, assistGroupCountPaint)
                        // 细分隔线把标题行补满，折叠后也能看出这一组还有内容。
                        val lineX = countX + assistGroupCountPaint.measureText(countText) + 6f * d
                        if (gh.rect.right - lineX > 6f * d) {
                            canvas.drawLine(lineX, cy, gh.rect.right, cy, assistGroupLinePaint)
                        }
                    }
                }
                for ((cr0, opt) in assistChipRects) {
                    // cr0 是内容坐标（y 从选项区顶端 0 起），这里换算到视图坐标。
                    val top = cv.top + cr0.top - assistScrollY
                    val bottom = top + (cr0.bottom - cr0.top)
                    if (bottom <= cv.top || top >= cv.bottom) continue
                    val cr = RectF(cr0.left, top, cr0.right, bottom)
                    val selected = info != null && info.currentValue.trim().equals(opt.value, ignoreCase = true)
                    canvas.drawRoundRect(cr, 4.5f * d, 4.5f * d, if (selected) assistChipSelBgPaint else assistChipBgPaint)
                    canvas.drawRoundRect(
                        cr.left + 0.5f * d, cr.top + 0.5f * d,
                        cr.right - 0.5f * d, cr.bottom - 0.5f * d,
                        4.5f * d, 4.5f * d,
                        if (selected) assistChipSelBorderPaint else assistChipBorderPaint,
                    )
                    val txt = if (opt.label.isNotEmpty()) "${opt.value} · ${opt.label}" else opt.value
                    val cb = cr.centerY() - (fmC.ascent + fmC.descent) / 2f
                    val savedC = canvas.save()
                    canvas.clipRect(cr.left + 3f * d, cr.top, cr.right - 3f * d, cr.bottom)
                    canvas.drawText(
                        txt, cr.left + 6f * d, cb,
                        if (selected) assistChipSelTextPaint else assistChipTextPaint,
                    )
                    canvas.restoreToCount(savedC)
                }
                canvas.restoreToCount(savedV)
                // Thin scrollbar in the panel's right padding so it never covers a chip.
                if (assistMaxScroll > 0f) {
                    val trackTop = cv.top + 2f * d
                    val trackH = (cv.height() - 4f * d).coerceAtLeast(1f)
                    val thumbH = max(10f * d, trackH * cv.height() / assistChipsContentH)
                    val frac = assistScrollY / assistMaxScroll
                    val thumbTop = trackTop + (trackH - thumbH) * frac
                    val sx = rect.right - 4f * d
                    val sw = 1.5f * d
                    canvas.drawRoundRect(sx, thumbTop, sx + sw, thumbTop + thumbH, sw / 2f, sw / 2f, assistScrollPaint)
                }
            }
        }
        if (animLayer >= 0) canvas.restoreToCount(animLayer)
    }

    private fun applyAssistFill(option: RwFillOption) {
        fillAssistValue(option.value)
    }

    /**
     * Replace the value of the field currently under the cursor with [value] (used by the
     * 「待填入」 chips and by the recovery-speed calculator dialog). Returns false when the
     * current line has no fillable field or the native edit fails.
     */
    fun fillAssistValue(value: String): Boolean {
        val data = buildAssistData() ?: return false
        val info = data.info ?: return false
        hideCompletion()
        composing = ""
        return try {
            val (newLine, cursorCol) = RwFieldFill.fillLine(data.raw, info, value)
            NativeBridge.nativeReplace(docId, data.lineStart, data.lineStart + data.raw.length, newLine)
            NativeBridge.nativeSetCursor(docId, data.lineStart + cursorCol.coerceIn(0, newLine.length))
            assistExpanded = false
            refreshFromNative(keepCursorVisible = true)
            listener?.onMessage("已填入 $value")
            true
        } catch (e: Exception) {
            report(e)
            false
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
        // 文档变了（编辑 / 保存 / 换语言）：「跳转」结果重新解析一次，避免刚保存的文件不可点。
        resetAssistJumpCache()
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
                    if (selAnchor == cursorPos && handleDrag == 0) selAnchor = -1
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
        handleDragFixedPos = -1
        selBarTouchActive = false
        selBarPressed = -1
        assistExpanded = false
        assistTouchMode = 0
        assistHitChip = null
        assistHitGroup = null
        assistHitJump = null
        assistJumpPressed = false
        assistHitCalc = null
        assistCalcPressed = false
        resetAssistJumpCache()
        // 换文档：分组折叠状态一律回到「全部展开」。
        if (assistCollapsedGroups.isNotEmpty()) {
            assistCollapsedGroups.clear()
            assistCollapsedStamp++
        }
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
        // 刚保存 / 刚建好的文件现在可能可跳转：丢掉缓存的「跳转」结果重新解析一次。
        resetAssistJumpCache()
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
        assistExpanded = false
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
            assistExpanded = false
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
        assistExpanded = false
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
        assistExpanded = false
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
        assistExpanded = false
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
        pendingShowKeyboard = true
        if (!isFocused) requestFocus()
        // 等这一帧的焦点切换/窗口焦点稳定后再请求输入法；否则部分输入法
        // （如 QQ 输入法）会在焦点尚未落地时忽略 showSoftInput 请求。
        post { tryShowKeyboardNow(0) }
    }

    private fun cancelPendingKeyboardShow() {
        pendingShowKeyboard = false
        keyboardRetryRunnable?.let { removeCallbacks(it) }
        keyboardRetryRunnable = null
    }

    private fun tryShowKeyboardNow(attempt: Int) {
        if (!pendingShowKeyboard) return
        if (!isAttachedToWindow) {
            cancelPendingKeyboardShow()
            return
        }
        if (!isFocused || !hasWindowFocus()) {
            if (!isFocused) requestFocus()
            if (attempt < 3) {
                keyboardRetryRunnable?.let { removeCallbacks(it) }
                val r = Runnable { tryShowKeyboardNow(attempt + 1) }
                keyboardRetryRunnable = r
                postDelayed(r, 60L)
            } else {
                cancelPendingKeyboardShow()
            }
            return
        }
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imm == null) {
            cancelPendingKeyboardShow()
            return
        }
        val shown = try {
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Throwable) {
            false
        }
        if (shown) {
            cancelPendingKeyboardShow()
        } else if (attempt < 2) {
            keyboardRetryRunnable?.let { removeCallbacks(it) }
            val r = Runnable { tryShowKeyboardNow(attempt + 1) }
            keyboardRetryRunnable = r
            postDelayed(r, 70L)
        } else {
            cancelPendingKeyboardShow()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingShowKeyboard && isFocused) {
            keyboardRetryRunnable?.let { removeCallbacks(it) }
            keyboardRetryRunnable = null
            post { tryShowKeyboardNow(0) }
        }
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
                longPressFired = false
                cancelPendingKeyboardShow()
                handleDrag = 0
                pinching = false
                suppressDragUntilUp = false
                edgeSwipeCandidate = event.x <= 28f * density
                edgeSwipeLeftCandidate = event.x >= width - 28f * density
                velocityTracker.clear()
                velocityTracker.addMovement(event)
                parent?.requestDisallowInterceptTouchEvent(true)

                // 0) Floating selection action bar (剪切 / 复制 / 粘贴 / 全选 / 取消) — drawn on top,
                //    so it wins over the completion popup, the handles and the assist panel.
                if (hasSelection()) {
                    if (assistPanelRect.width() <= 0f && width > 0) layoutAssistPanel()
                    if (layoutSelectionBar() && selBarRect.contains(event.x, event.y)) {
                        cancelLongPressRunnable()
                        edgeSwipeCandidate = false
                        edgeSwipeLeftCandidate = false
                        handleDrag = 0
                        selBarTouchActive = true
                        selBarPressed = selectionBarIndexAt(event.x, event.y)
                        selBarDownX = event.x
                        selBarDownY = event.y
                        invalidate()
                        return true
                    }
                }

                // 0.5) Completion popup: tap a row to insert it, drag to scroll, tap outside to dismiss.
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

                // 1) Grab a pen-nib selection handle when the touch starts on it.
                if (hasSelection()) {
                    val textLeft = gutterWidth + padH
                    val ga = handleGeomAt(selAnchorLine, selAnchorCol, textLeft)
                    val gf = handleGeomAt(cursorLine, cursorRawCol, textLeft)
                    val pickR = 26f * density
                    var bestKind = 0
                    var bestDist = Float.MAX_VALUE
                    var bestGeom: HandleGeom? = null
                    fun consider(kind: Int, g: HandleGeom?) {
                        if (g == null) return
                        val bodyCy = g.tipY + handleNibLength * 0.56f
                        val dBody = hypot(event.x - g.gripX, event.y - bodyCy)
                        val dTip = hypot(event.x - g.tipX, event.y - g.tipY)
                        val d = min(dBody, dTip + 4f * density)
                        if (d > pickR) return
                        // Nearest nib wins; ties prefer the focus handle so the
                        // selection can always be extended from small selections.
                        if (d < bestDist - 0.01f || (abs(d - bestDist) <= 0.01f && kind == 2)) {
                            bestDist = d
                            bestKind = kind
                            bestGeom = g
                        }
                    }
                    consider(1, ga)
                    consider(2, gf)
                    if (bestKind != 0 && bestGeom != null) {
                        handleDrag = bestKind
                        handleGrabDx = event.x - bestGeom!!.tipX
                        handleGrabDy = event.y - bestGeom!!.tipY
                        handleDragFixedPos = if (bestKind == 1) cursorPos else selAnchor
                        assistExpanded = false
                        cancelLongPressRunnable()
                        invalidate()
                        return true
                    }
                }

                // 1.5) Cursor assist panel (current line preview + 「待填入」): consume taps inside it.
                if (assistPanelRect.width() <= 0f && width > 0) layoutAssistPanel()
                if (assistPanelRect.width() > 0f && assistPanelRect.contains(event.x, event.y)) {
                    cancelLongPressRunnable()
                    assistDownX = event.x
                    assistDownY = event.y
                    assistHitChip = null
                    assistHitGroup = null
                    assistHitJump = null
                    assistJumpPressed = false
                    assistHitCalc = null
                    assistCalcPressed = false
                    assistScrollDragging = false
                    assistStartScrollY = assistScrollY
                    assistScroller.forceFinished(true)
                    val cv = assistChipsRect
                    val inChips = assistExpanded && cv.width() > 0f && event.y >= cv.top && event.y <= cv.bottom
                    assistTouchMode = when {
                        // 「跳转」chip 先判定：点它既不折叠面板、也不填 chip。
                        assistJumpRect.width() > 0f && assistJumpRect.contains(event.x, event.y) -> {
                            val target = assistData?.jumpTarget
                            assistHitJump = target
                            assistJumpPressed = target != null
                            invalidate()
                            6
                        }
                        // 「换算」chip：同样先于折叠行判定，点它只打开计算器。
                        assistCalcRect.width() > 0f && assistCalcRect.contains(event.x, event.y) -> {
                            val calcInfo = assistData?.info
                            assistHitCalc = calcInfo
                            assistCalcPressed = calcInfo != null
                            invalidate()
                            7
                        }
                        assistToggleRect.contains(event.x, event.y) -> {
                            if (assistData?.info != null) 1 else 3
                        }
                        inChips -> {
                            // Chip / header rects live in content space (y from the chips window top).
                            val cy = event.y - cv.top + assistScrollY
                            var found: RwFillOption? = null
                            var group: String? = null
                            // 分组标题先判定：点在标题上只折叠 / 展开，不会落到下面的 chip。
                            for (gh in assistGroupRects) {
                                if (event.x >= gh.rect.left && event.x <= gh.rect.right &&
                                    cy >= gh.rect.top && cy <= gh.rect.bottom
                                ) {
                                    group = gh.label
                                    break
                                }
                            }
                            if (group == null) {
                                for ((rect, opt) in assistChipRects) {
                                    if (event.x >= rect.left && event.x <= rect.right &&
                                        cy >= rect.top && cy <= rect.bottom
                                    ) {
                                        found = opt
                                        break
                                    }
                                }
                            }
                            when {
                                group != null -> {
                                    assistHitGroup = group
                                    5
                                }
                                found != null -> {
                                    assistHitChip = found
                                    2
                                }
                                assistMaxScroll > 0f -> 4
                                else -> 3
                            }
                        }
                        else -> 3
                    }
                    return true
                }

                // 2) Long press selects the word under the finger (MT-style).
                cancelLongPressRunnable()
                val lp = object : Runnable {
                    override fun run() {
                        longPressRunnable = null
                        if (!dragging && handleDrag == 0) {
                            longPressFired = true
                            edgeSwipeCandidate = false
                            edgeSwipeLeftCandidate = false
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            val animSection = animationSectionAtLine(downY)
                            if (animSection != null) {
                                listener?.onAnimationSectionLongPress(animSection)
                            } else {
                                val link = rootLinkAt(downX, downY)
                                if (link != null) {
                                    listener?.onRootLinkLongPress(link.rawLink, link.relative)
                                } else {
                                    selectWordAt(downX, downY)
                                }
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
                if (event.pointerCount >= 2 && handleDrag == 0 && !suppressDragUntilUp && !selBarTouchActive) {
                    cancelLongPressRunnable()
                    edgeSwipeCandidate = false
                    edgeSwipeLeftCandidate = false
                    hideCompletion()
                    scroller.forceFinished(true)
                    flinging = false
                    dragging = false
                    // Drop any single-finger tap/scroll state from the first finger so a
                    // pinch release can never fire assist/completion/selection actions.
                    assistTouchMode = 0
                    assistHitChip = null
                    assistHitGroup = null
                    assistHitJump = null
                    assistJumpPressed = false
                    assistHitCalc = null
                    assistCalcPressed = false
                    assistScrollDragging = false
                    assistScroller.forceFinished(true)
                    completionTouchActive = false
                    completionDragging = false
                    completionTapRow = -1
                    popupScroller.forceFinished(true)
                    velocityTracker.clear()
                    pinching = true
                    val x0 = event.getX(0)
                    val y0 = event.getY(0)
                    val x1 = event.getX(1)
                    val y1 = event.getY(1)
                    pinchStartSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                    pinchStartFont = fontSp
                    pinchMinFont = fitLongestLineFont()
                    val fx = (x0 + x1) / 2f
                    val fy = (y0 + y1) / 2f
                    pinchLastFx = fx
                    pinchLastFy = fy
                    pinchDocLineF = (scrollPxY + fy) / lineHeight
                    pinchDocCellF = (scrollPxX + (fx - (gutterWidth + padH))) / charWidth
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (pinching) {
                    pinching = false
                    suppressDragUntilUp = true
                    // Snap to the persisted 0.1sp grid while keeping the pinch centroid
                    // anchored; then notify with the exact same value so the Compose
                    // state echo cannot trigger a second font change / cursor jump.
                    val snapped = (fontSp.coerceIn(MIN_EDITOR_FONT_SP, MAX_EDITOR_FONT_SP) * 10f).roundToInt() / 10f
                    if (abs(snapped - fontSp) > 0.0005f) {
                        applyFontMetrics(snapped)
                        updateGutter()
                        invalidateCache()
                        if (height > 0) {
                            val maxY = max(0f, lineCount * lineHeight - height)
                            scrollPxY = (pinchDocLineF * lineHeight - pinchLastFy).coerceIn(0f, maxY)
                            scrollPxX = (pinchDocCellF * charWidth - (pinchLastFx - (gutterWidth + padH)))
                                .coerceIn(0f, maxScrollX())
                        }
                        invalidate()
                    }
                    velocityTracker.clear()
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
                        val fx = (x0 + x1) / 2f
                        val fy = (y0 + y1) / 2f
                        pinchLastFx = fx
                        pinchLastFy = fy
                        val newSp = (pinchStartFont * span / pinchStartSpan).coerceIn(pinchMinFont, MAX_EDITOR_FONT_SP)
                        if (abs(newSp - fontSp) >= 0.08f) {
                            applyFontMetrics(newSp)
                            updateGutter()
                            invalidateCache()
                            val maxY = max(0f, lineCount * lineHeight - height)
                            scrollPxY = (pinchDocLineF * lineHeight - fy).coerceIn(0f, maxY)
                            scrollPxX = (pinchDocCellF * charWidth - (fx - (gutterWidth + padH)))
                                .coerceIn(0f, maxScrollX())
                            invalidate()
                        }
                    }
                    return true
                }
                if (selBarTouchActive) {
                    // Sliding inside the bar moves the pressed button; leaving it cancels.
                    if (abs(event.x - selBarDownX) > touchSlop || abs(event.y - selBarDownY) > touchSlop) {
                        if (selBarPressed != -1) {
                            selBarPressed = -1
                            invalidate()
                        }
                    } else {
                        val idx = selectionBarIndexAt(event.x, event.y)
                        if (idx != selBarPressed) {
                            selBarPressed = idx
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
                if (assistTouchMode != 0) {
                    velocityTracker.addMovement(event)
                    val dy = event.y - assistDownY
                    val dx = event.x - assistDownX
                    if ((assistTouchMode == 2 || assistTouchMode == 4 || assistTouchMode == 5) &&
                        assistMaxScroll > 0f && abs(dy) > touchSlop
                    ) {
                        // 选项区可滚动：纵向拖动滚动列表（不再取消这次触摸）。
                        assistScrollDragging = true
                        assistHitChip = null
                        assistHitGroup = null
                        assistTouchMode = 4
                        assistScroller.forceFinished(true)
                        assistScrollY = (assistStartScrollY - dy).coerceIn(0f, assistMaxScroll)
                        invalidate()
                        return true
                    }
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        if (assistTouchMode == 2) assistHitChip = null
                        if (assistTouchMode == 5) assistHitGroup = null
                        // 手指滑走：取消「跳转」按下态，这次触摸不再触发跳转。
                        if (assistTouchMode == 6) {
                            assistHitJump = null
                            if (assistJumpPressed) {
                                assistJumpPressed = false
                                invalidate()
                            }
                        }
                        // 手指滑走：取消「换算」按下态，这次触摸不再打开计算器。
                        if (assistTouchMode == 7) {
                            assistHitCalc = null
                            if (assistCalcPressed) {
                                assistCalcPressed = false
                                invalidate()
                            }
                        }
                        assistTouchMode = 3
                    }
                    return true
                }
                if (suppressDragUntilUp) return true
                if (handleDrag != 0) {
                    // Auto-scroll when dragging near any edge so long lines / pages stay reachable.
                    val edge = 34f * density
                    var scrolled = false
                    if (event.x < gutterWidth + edge) {
                        scrollPxX = (scrollPxX - 14f * density).coerceAtLeast(0f)
                        scrolled = true
                    } else if (event.x > width - edge) {
                        scrollPxX = (scrollPxX + 14f * density).coerceAtMost(maxScrollX())
                        scrolled = true
                    }
                    if (event.y < edge) {
                        scrollPxY = (scrollPxY - 14f * density).coerceAtLeast(0f)
                        scrolled = true
                    } else if (event.y > height - edge) {
                        scrollPxY = (scrollPxY + 14f * density).coerceAtMost(maxScrollY())
                        scrolled = true
                    }
                    if (scrolled) {
                        clampScroll()
                        ensureWindow()
                    }
                    // Map the finger through the nib tip (not the finger point which
                    // sits below the text line), and keep the opposite endpoint fixed
                    // even while the endpoints cross or collapse.
                    val tipX = event.x - handleGrabDx
                    val tipY = event.y - handleGrabDy
                    val target = docPosFromScreen(tipX, tipY)
                    if (target != null && handleDragFixedPos >= 0) {
                        if (handleDrag == 1) {
                            selectRange(target, handleDragFixedPos)
                        } else {
                            selectRange(handleDragFixedPos, target)
                        }
                    }
                    invalidate()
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
                if (selBarTouchActive) {
                    selBarTouchActive = false
                    val idx = selBarPressed
                    selBarPressed = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    // Only fire when the finger is still on the button it started on.
                    if (idx >= 0 && selectionBarIndexAt(event.x, event.y) == idx) {
                        performSelectionBarAction(idx)
                    }
                    return true
                }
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
                if (assistTouchMode != 0) {
                    val mode = assistTouchMode
                    val chip = assistHitChip
                    val group = assistHitGroup
                    val jump = assistHitJump
                    val calc = assistHitCalc
                    val scrolled = assistScrollDragging
                    assistTouchMode = 0
                    assistHitChip = null
                    assistHitGroup = null
                    assistHitJump = null
                    assistJumpPressed = false
                    assistHitCalc = null
                    assistCalcPressed = false
                    assistScrollDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (scrolled) {
                        velocityTracker.addMovement(event)
                        velocityTracker.computeCurrentVelocity(1000)
                        val vy = velocityTracker.yVelocity
                        val maxScroll = assistMaxScroll.toInt().coerceAtLeast(0)
                        if (maxScroll > 0 && abs(vy) > 60f) {
                            assistScroller.fling(0, assistScrollY.toInt(), 0, (-vy).toInt(), 0, 0, 0, maxScroll)
                            postInvalidateOnAnimation()
                        }
                        invalidate()
                        return true
                    }
                    // 与编辑器点击一致：未滚动即算点击，不再用 350ms 时间窗（避免慢按失效）。
                    if (mode == 1) {
                        assistExpanded = !assistExpanded
                        if (!assistExpanded) {
                            assistScrollY = 0f
                            assistScroller.forceFinished(true)
                        }
                        invalidate()
                    } else if (mode == 2 && chip != null) {
                        applyAssistFill(chip)
                    } else if (mode == 5 && group != null) {
                        toggleAssistGroup(group)
                    } else if (mode == 6) {
                        if (jump != null) {
                            invalidate()
                            listener?.onPathJump(jump)
                        } else {
                            invalidate()
                        }
                    } else if (mode == 7) {
                        invalidate()
                        if (calc != null) listener?.onAssistRegenCalc(calc)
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
                    handleDragFixedPos = -1
                    if (selAnchor == cursorPos) selAnchor = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    emitMeta()
                    invalidate()
                    return true
                }
                velocityTracker.addMovement(event)
                parent?.requestDisallowInterceptTouchEvent(false)
                // 任何未变成拖动、也未触发长按的抬手都算点击；不再用 350ms 上限，
                // 避免按得稍慢（350ms~longPressTimeout）时手势落进死区、光标不落且键盘不展开。
                if (!dragging && !longPressFired) {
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
                selBarTouchActive = false
                selBarPressed = -1
                completionTapRow = -1
                completionTouchActive = false
                completionDragging = false
                popupScroller.forceFinished(true)
                handleDrag = 0
                handleDragFixedPos = -1
                assistTouchMode = 0
                assistHitChip = null
                assistHitGroup = null
                assistHitJump = null
                assistJumpPressed = false
                assistHitCalc = null
                assistCalcPressed = false
                assistScrollDragging = false
                assistScroller.forceFinished(true)
                pinching = false
                suppressDragUntilUp = false
                longPressFired = false
                cancelPendingKeyboardShow()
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
        if (assistMaxScroll > 0f && assistScroller.computeScrollOffset()) {
            assistScrollY = assistScroller.currY.toFloat().coerceIn(0f, assistMaxScroll)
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
        val lk = dl.rootLinks.firstOrNull { rawCol in it.rawStart until it.rawEnd } ?: return null
        if (lk.isCopyFrom) {
            // Only [core] copyFrom references files; turret_*/leg_* copyFrom values are numbers/names.
            val sec = rwDocContext?.sectionAtLine(lineNo)
            if (sec != null && sec != "core") return null
            if (sec == null &&
                !lk.rawLink.contains('.') && !lk.rawLink.contains('/') && !lk.rawLink.contains('\\')
            ) return null
        }
        return lk
    }

    /** Animation section name for a long-pressed line in engineering mode, if underlined. */
    private fun animationSectionAtLine(y: Float): String? {
        if (rwAnimationLines.isEmpty() || docId < 0) return null
        val lh = lineHeight
        val lineNo = ((scrollPxY + y) / lh).toInt().coerceIn(0, max(0, lineCount - 1))
        return rwAnimationLines[lineNo]
    }

    /** Long-press / double-tap: select the word under (x, y). */
    private fun selectWordAt(x: Float, y: Float) {
        if (docId < 0) return
        assistExpanded = false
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
        if (rwShellMode) {
            val hit = colorLiteralAt(x, y)
            if (hit != null) {
                val argb = RwColorCode.parseLiteral(hit.literal)
                if (argb != null) {
                    hideCompletion()
                    assistExpanded = false
                    cancelPendingKeyboardShow()
                    listener?.onColorLiteralTap(hit.start, hit.end, argb, hit.literal, hit.line)
                    return
                }
            }
        }
        val newPos = docPosFromScreen(x, y)
        if (newPos == null) {
            // Cursor mapping unavailable (e.g. document still loading); still focus so
            // tapping the editor can bring up the keyboard reliably.
            requestFocus()
            showKeyboard()
            return
        }
        hideCompletion()
        assistExpanded = false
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
        if (!focused) {
            hideCompletion()
            cancelPendingKeyboardShow()
        }
        blinkHandler.removeCallbacks(blinkRunnable)
        blinkOn = true
        if (focused) blinkHandler.postDelayed(blinkRunnable, 530)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        completionAnimator?.cancel()
        completionAnimator = null
        assistAnimator?.cancel()
        assistAnimator = null
        super.onDetachedFromWindow()
        blinkHandler.removeCallbacks(blinkRunnable)
        cancelLongPressRunnable()
        cancelPendingKeyboardShow()
    }
}
