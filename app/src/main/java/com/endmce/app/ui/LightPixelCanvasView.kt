package com.endmce.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.util.Arrays
import java.util.BitSet
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ===========================================================================
// Light pixel editor — canvas engine.
//
// One mutable ARGB_8888 bitmap, nearest-neighbour rendering, and every edit
// recorded as a *dirty rectangle patch* (never a whole-image copy per stroke):
//
//   · a tile recorder (TILE px) snapshots each tile the first time an operation
//     touches it, so a stroke / fill / shape / selection move only pays for the
//     area it actually changed;
//   · an undo entry is the list of captured tiles ("before" pixels); undo writes
//     them back and captures the same rects again for the redo entry;
//   · patches are pooled IntArrays, the stacks are capped at 20 entries and
//     64 MB (or heap / 8), the oldest entry is dropped first.
//
// Nothing allocates per pointer event: row buffers, grid buffers and the shape
// preview bitmap are reused, and onDraw only draws the visible part of the
// image.
// ===========================================================================

/** Left tool column ids — the order is the column order (endpix order). */
internal const val LT_BRUSH = 0
internal const val LT_ERASER = 1
internal const val LT_BUCKET = 2
internal const val LT_SHAPE = 3
internal const val LT_SELECT = 4
/** Menu id only: "更多工具" never becomes the active tool. */
internal const val LT_MORE = 5
/** Temporary eyedropper, switched on from the colour menu. */
internal const val LT_PICK = 6

internal const val LS_LINE = 0
internal const val LS_RECT = 1
internal const val LS_OVAL = 2

private const val TILE = 64
private const val SHAPE_STRIP = 64
private const val MAX_UNDO_ENTRIES = 20
private const val MAX_UNDO_BYTES = 64L * 1024 * 1024
private const val MAX_FILL_PIXELS = 12_000_000
private const val MAX_BRUSH = 60
private const val STAGE_COLOR = 0xFF101010.toInt()
private const val CHECKER_OFF_COLOR = 0xFF1B1B1B.toInt()

/** One dirty rectangle: [w]×[h] ARGB pixels starting at ([x], [y]). */
private class LpPatch(val x: Int, val y: Int, val w: Int, val h: Int, val data: IntArray)

private class LpUndoEntry(val patches: Array<LpPatch>, val bytes: Long)

/** Small pool of pixel buffers so undo patches are recycled instead of re-allocated. */
private class LpPatchPool {
    private val free = ArrayList<IntArray>(16)
    private var freeBytes = 0L

    fun obtain(size: Int): IntArray {
        var best = -1
        for (i in free.indices) {
            val a = free[i]
            if (a.size >= size && (best < 0 || a.size < free[best].size)) best = i
        }
        if (best >= 0) {
            val a = free.removeAt(best)
            freeBytes -= a.size * 4L
            return a
        }
        return IntArray(size)
    }

    fun release(a: IntArray) {
        val bytes = a.size * 4L
        if (free.size >= 24 || freeBytes + bytes > 8L * 1024 * 1024) return
        free.add(a)
        freeBytes += bytes
    }

    fun clear() {
        free.clear()
        freeBytes = 0
    }
}

private class LpIntStack {
    private var data = IntArray(4096)
    var size = 0
        private set

    fun push(v: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun pop(): Int = data[--size]
}

/** SRC-OVER of a non-premultiplied ARGB source over a destination pixel. */
private fun lpBlendOver(dst: Int, src: Int): Int {
    val sa = (src ushr 24) and 255
    if (sa >= 255) return src
    if (sa <= 0) return dst
    val da = (dst ushr 24) and 255
    if (da == 0) return src
    val inv = 255 - sa
    val outA = sa + (da * inv + 127) / 255
    if (outA <= 0) return 0
    val t = (da * inv + 127) / 255
    val r = (((src shr 16) and 255) * sa + ((dst shr 16) and 255) * t + outA / 2) / outA
    val g = (((src shr 8) and 255) * sa + ((dst shr 8) and 255) * t + outA / 2) / outA
    val b = ((src and 255) * sa + (dst and 255) * t + outA / 2) / outA
    return (outA shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
}

internal class LightPixelCanvasView(context: Context) : View(context) {

    // ------------------------------------------------------------------ image

    var bitmap: Bitmap? = null
        private set

    private var tilesX = 0
    private var tilesY = 0

    // ------------------------------------------------------- tool / style state

    var tool: Int = LT_BRUSH
    var penColor: Int = 0xFF000000.toInt()
    var penPx: Int = 1
    var eraserPx: Int = 1
    var perfectLine: Boolean = false
    var buildup: Boolean = false
    var bucketErase: Boolean = false
    var shapeType: Int = LS_LINE
    var shapeFilled: Boolean = false
    var shapeLinePx: Int = 1
    var gridOn: Boolean = true
    var checkerOn: Boolean = true

    /** Display-only grayscale view (never touches pixels / undo / dirty state). */
    var grayOn: Boolean = false
    var checkerColorA: Int = 0xFF3A3A3A.toInt()
    var checkerColorB: Int = 0xFF2B2B2B.toInt()
    var checkerCellDp: Float = 5f
    var gridColor: Int = 0x30FFFFFF
    var gridLinePx: Float = 1f

    /** Single-finger pan switch (bottom bar "移动"). */
    var panMode: Boolean = false
    var interactionEnabled: Boolean = true

    /** A floating panel is open: the next canvas touch only closes it. */
    var menuOpen: Boolean = false

    // ------------------------------------------------------------- callbacks

    var onChanged: (() -> Unit)? = null
    var onZoom: ((Int) -> Unit)? = null
    var onColorPicked: ((Int) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null
    var onSelectionChanged: (() -> Unit)? = null
    var onMenuCloseRequest: (() -> Unit)? = null

    // ---------------------------------------------------------------- history

    /** Bumped on every content change (stroke / fill / undo / redo / resize …). */
    var revision: Int = 0
        private set
    private val undoStack = ArrayDeque<LpUndoEntry>()
    private val redoStack = ArrayDeque<LpUndoEntry>()
    private var undoBytes = 0L
    private var redoBytes = 0L
    private val undoBudget: Long = min(MAX_UNDO_BYTES, Runtime.getRuntime().maxMemory() / 8L)
    private val pool = LpPatchPool()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size

    // -------------------------------------------------------------- selection

    var selX = 0
        private set
    var selY = 0
        private set
    var selW = 0
        private set
    var selH = 0
        private set
    val hasSelection: Boolean get() = selW > 0 && selH > 0

    private var clipPixels: IntArray? = null
    private var clipW = 0
    private var clipH = 0
    val hasClipboard: Boolean get() = clipPixels != null && clipW > 0 && clipH > 0

    /** Floating pixels (lifted selection or pasted clipboard). */
    private var floatPixels: IntArray? = null
    private var floatBitmap: Bitmap? = null
    private var floatX = 0
    private var floatY = 0
    private var floatW = 0
    private var floatH = 0
    private var floatFromPaste = false
    private var floatDragging = false
    private var floatGrabDx = 0
    private var floatGrabDy = 0
    val hasFloat: Boolean get() = floatPixels != null && floatW > 0 && floatH > 0

    // -------------------------------------------------------------- transform

    private var scale = 1f
    private var transX = 0f
    private var transY = 0f
    private var fitScale = 0f
    private var minScale = 0.05f
    private var maxScale = 32f
    private var needsFit = true
    private var animator: ValueAnimator? = null

    // ----------------------------------------------------------- gesture state

    private var panning = false
    private var multiTouch = false
    private var swallow = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastDist = 0f
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    // ------------------------------------------------------------ stroke state

    private var strokeActive = false
    private var lastImgX = 0
    private var lastImgY = 0
    private var strokeMask: BitSet? = null
    private var strokeMaskSize = 0
    private var bucketArmed = false

    private var shapeActive = false
    private var shapeX0 = 0
    private var shapeY0 = 0
    private var shapeX1 = 0
    private var shapeY1 = 0
    private var previewBitmap: Bitmap? = null
    private var previewX = 0
    private var previewY = 0
    private var previewW = 0
    private var previewH = 0

    private var selDragging = false
    private var selStartX = 0
    private var selStartY = 0
    private var selMoved = false

    // ------------------------------------------------------------ scratch data

    private var rowBuf = IntArray(256)
    private var shapeBuf = IntArray(0)
    private var shapeBufW = 0
    private var shapeBufH = 0
    private var shapeBufX = 0
    private var shapeBufY = 0
    private var gridBuf = FloatArray(1024)
    private val maskCache = HashMap<Int, Array<IntArray>>()

    private val srcRect = Rect()
    private val dstRect = RectF()
    private val tmpRectF = RectF()

    private val blitPaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    private val drawPaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    private val framePaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x40FFFFFF
    }
    private val gridPaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x30FFFFFF
    }
    private val cursorPaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = 0xFFFFFFFF.toInt()
    }
    private val solidPaint = Paint().apply {
        isAntiAlias = false
        isDither = false
    }
    private val selDarkPaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0xFF000000.toInt()
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
    }
    private val selLightPaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0xFFFFFFFF.toInt()
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 6f)
    }

    private val checkerPaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    private val checkerMatrix = Matrix()
    private var checkerShader: BitmapShader? = null
    private var checkerTile: Bitmap? = null
    private var checkerCfgA = 0
    private var checkerCfgB = 0
    private var checkerCfgCell = -1

    private val grayFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })

    /** Rebuild the checkerboard tile only when its colours / cell size actually change. */
    private fun ensureCheckerShader(): BitmapShader {
        val cell = (resources.displayMetrics.density * checkerCellDp).roundToInt().coerceIn(2, 96)
        val a = checkerColorA
        val b = checkerColorB
        val cached = checkerShader
        if (cached != null && checkerCfgA == a && checkerCfgB == b && checkerCfgCell == cell) {
            return cached
        }
        val size = cell * 2
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(tile)
        val p = Paint()
        p.color = b
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.color = a
        c.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), p)
        c.drawRect(cell.toFloat(), cell.toFloat(), size.toFloat(), size.toFloat(), p)
        val sh = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        checkerTile = tile
        checkerShader = sh
        checkerPaint.shader = sh
        checkerCfgA = a
        checkerCfgB = b
        checkerCfgCell = cell
        return sh
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (bitmap == null || !panMode || fitScale <= 0f) return false
                if (scale > fitScale * 1.35f) {
                    animateFit()
                } else {
                    val target = (fitScale * 2.5f).coerceIn(minScale, maxScale)
                    val ratio = target / scale
                    animateTo(target, e.x - (e.x - transX) * ratio, e.y - (e.y - transY) * ratio)
                }
                return true
            }
        },
    )

    init {
        isClickable = true
    }

    // ------------------------------------------------------------------ public

    fun setBitmap(bmp: Bitmap) {
        cancelAnim()
        abandonPending()
        clearStacks()
        pool.clear()
        bitmap = bmp
        tilesX = (bmp.width + TILE - 1) / TILE
        tilesY = (bmp.height + TILE - 1) / TILE
        revision = 0
        clearSelectionInternal()
        dropFloat()
        needsFit = true
        if (width > 0 && height > 0) {
            fitToView(animated = false)
        } else {
            post { fitToView(animated = false) }
        }
        invalidate()
        onChanged?.invoke()
        onSelectionChanged?.invoke()
    }

    fun undo() {
        val bmp = bitmap ?: return
        val entry = undoStack.removeLastOrNull() ?: return
        undoBytes -= entry.bytes
        val redoPatches = Array(entry.patches.size) { i ->
            val p = entry.patches[i]
            captureRegion(bmp, p.x, p.y, p.w, p.h)
        }
        var bytes = 0L
        for (p in entry.patches) {
            bmp.setPixels(p.data, 0, p.w, p.x, p.y, p.w, p.h)
            bytes += p.w * p.h * 4L
        }
        for (p in entry.patches) pool.release(p.data)
        redoStack.addLast(LpUndoEntry(redoPatches, bytes))
        redoBytes += bytes
        revision++
        invalidate()
        onChanged?.invoke()
    }

    fun redo() {
        val bmp = bitmap ?: return
        val entry = redoStack.removeLastOrNull() ?: return
        redoBytes -= entry.bytes
        val undoPatches = Array(entry.patches.size) { i ->
            val p = entry.patches[i]
            captureRegion(bmp, p.x, p.y, p.w, p.h)
        }
        var bytes = 0L
        for (p in entry.patches) {
            bmp.setPixels(p.data, 0, p.w, p.x, p.y, p.w, p.h)
            bytes += p.w * p.h * 4L
        }
        for (p in entry.patches) pool.release(p.data)
        undoStack.addLast(LpUndoEntry(undoPatches, bytes))
        undoBytes += bytes
        revision++
        invalidate()
        onChanged?.invoke()
    }

    fun animateFit() {
        val bmp = bitmap ?: return
        if (fitScale <= 0f || width <= 0 || height <= 0) return
        animateTo(
            fitScale,
            (width - bmp.width * fitScale) / 2f,
            (height - bmp.height * fitScale) / 2f,
        )
    }

    fun zoomBy(factor: Float) {
        if (bitmap == null || width <= 0 || height <= 0) return
        cancelAnim()
        zoomAround(width / 2f, height / 2f, factor)
        applyTransform()
    }

    /** Re-centre the image without animation ("重回中心"). */
    fun recenter() {
        val bmp = bitmap ?: return
        if (fitScale <= 0f || width <= 0 || height <= 0) return
        cancelAnim()
        scale = scale.coerceIn(minScale, maxScale)
        transX = (width - bmp.width * scale) / 2f
        transY = (height - bmp.height * scale) / 2f
        applyTransform()
    }

    fun release() {
        cancelAnim()
        abandonPending()
        clearStacks()
        pool.clear()
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    // --------------------------------------------------------- whole-image ops

    fun flipHorizontal() {
        val bmp = bitmap ?: return
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        rec.captureAll()
        val all = IntArray(w * h)
        bmp.getPixels(all, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            val base = y * w
            var i = 0
            var j = w - 1
            while (i < j) {
                val t = all[base + i]
                all[base + i] = all[base + j]
                all[base + j] = t
                i++
                j--
            }
        }
        bmp.setPixels(all, 0, w, 0, 0, w, h)
        commitRecorder(rec)
    }

    fun flipVertical() {
        val bmp = bitmap ?: return
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        rec.captureAll()
        val all = IntArray(w * h)
        bmp.getPixels(all, 0, w, 0, 0, w, h)
        val row = IntArray(w)
        var top = 0
        var bottom = h - 1
        while (top < bottom) {
            System.arraycopy(all, top * w, row, 0, w)
            System.arraycopy(all, bottom * w, all, top * w, w)
            System.arraycopy(row, 0, all, bottom * w, w)
            top++
            bottom--
        }
        bmp.setPixels(all, 0, w, 0, 0, w, h)
        commitRecorder(rec)
    }

    /**
     * Resize the canvas. [ax]/[ay] are the 0..2 anchor indices (left/centre/right,
     * top/middle/bottom); existing content keeps its position relative to the
     * anchor, everything else becomes transparent. Undo history is reset.
     */
    fun resize(newW: Int, newH: Int, ax: Int, ay: Int): Boolean {
        val old = bitmap ?: return false
        if (newW <= 0 || newH <= 0) return false
        abandonPending()
        val out = try {
            Bitmap.createBitmap(newW, newH, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            onMessage?.invoke("内存不足，无法调整大小")
            return false
        }
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0)
        val dx = when (ax) {
            0 -> 0
            1 -> (newW - old.width) / 2
            else -> newW - old.width
        }
        val dy = when (ay) {
            0 -> 0
            1 -> (newH - old.height) / 2
            else -> newH - old.height
        }
        canvas.drawBitmap(old, dx.toFloat(), dy.toFloat(), blitPaint)
        clearStacks()
        dropFloat()
        clearSelectionInternal()
        old.recycle()
        bitmap = out
        tilesX = (newW + TILE - 1) / TILE
        tilesY = (newH + TILE - 1) / TILE
        revision++
        needsFit = true
        if (width > 0 && height > 0) fitToView(animated = false) else post { fitToView(animated = false) }
        invalidate()
        onChanged?.invoke()
        onSelectionChanged?.invoke()
        return true
    }

    /** Crop the canvas to the current selection. Undo history is reset. */
    fun cropToSelection(): Boolean {
        val old = bitmap ?: return false
        if (!hasSelection) return false
        abandonPending()
        val out = try {
            Bitmap.createBitmap(selW, selH, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            onMessage?.invoke("内存不足，无法裁剪")
            return false
        }
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0)
        canvas.drawBitmap(old, Rect(selX, selY, selX + selW, selY + selH), RectF(0f, 0f, selW.toFloat(), selH.toFloat()), blitPaint)
        clearStacks()
        dropFloat()
        clearSelectionInternal()
        old.recycle()
        bitmap = out
        tilesX = (selW + TILE - 1) / TILE
        tilesY = (selH + TILE - 1) / TILE
        revision++
        needsFit = true
        if (width > 0 && height > 0) fitToView(animated = false) else post { fitToView(animated = false) }
        invalidate()
        onChanged?.invoke()
        onSelectionChanged?.invoke()
        return true
    }

    // ------------------------------------------------------------- selection

    fun selectAll() {
        val bmp = bitmap ?: return
        commitFloatIfAny()
        selX = 0
        selY = 0
        selW = bmp.width
        selH = bmp.height
        invalidate()
        onSelectionChanged?.invoke()
    }

    fun clearSelection() {
        commitFloatIfAny()
        clearSelectionInternal()
        invalidate()
        onSelectionChanged?.invoke()
    }

    fun copySelection() {
        val bmp = bitmap ?: return
        if (!hasSelection || hasFloat) return
        val data = IntArray(selW * selH)
        bmp.getPixels(data, 0, selW, selX, selY, selW, selH)
        clipPixels = data
        clipW = selW
        clipH = selH
        onSelectionChanged?.invoke()
    }

    fun cutSelection() {
        val bmp = bitmap ?: return
        if (!hasSelection || hasFloat) return
        copySelection()
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        clearRect(rec, selX, selY, selW, selH)
        commitRecorder(rec)
    }

    fun deleteSelection() {
        val bmp = bitmap ?: return
        if (!hasSelection || hasFloat) return
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        clearRect(rec, selX, selY, selW, selH)
        commitRecorder(rec)
    }

    /** Paste the clipboard as a floating layer (selection top-left, else view centre). */
    fun pasteClipboard() {
        val bmp = bitmap ?: return
        val clip = clipPixels ?: return
        if (clipW <= 0 || clipH <= 0) return
        commitFloatIfAny()
        floatPixels = clip.copyOf()
        floatW = clipW
        floatH = clipH
        floatFromPaste = true
        if (hasSelection) {
            floatX = selX
            floatY = selY
        } else {
            val cx = ((width / 2f - transX) / scale).toInt() - floatW / 2
            val cy = ((height / 2f - transY) / scale).toInt() - floatH / 2
            floatX = cx
            floatY = cy
        }
        rebuildFloatBitmap()
        invalidate()
        onSelectionChanged?.invoke()
    }

    /** Drop the floating pixels onto the canvas as one undo entry. */
    fun commitFloat() {
        val bmp = bitmap ?: return
        val pixels = floatPixels ?: return
        if (floatW <= 0 || floatH <= 0) {
            dropFloat()
            return
        }
        // A lifted selection already opened a recorder at lift time — reuse it so
        // "clear source + drop at new position" stays a single undo entry.
        val rec = recorder ?: Recorder(bmp, tilesX, tilesY, pool).also { it.begin() }
        recorder = null
        blitFloat(rec, bmp, pixels)
        val x = floatX
        val y = floatY
        val w = floatW
        val h = floatH
        dropFloat()
        selX = x
        selY = y
        selW = w
        selH = h
        commitRecorder(rec)
        onSelectionChanged?.invoke()
    }

    /** Throw the floating pixels away (no undo entry). */
    fun cancelFloat() {
        if (!hasFloat) return
        if (!floatFromPaste) {
            // A lifted selection was already cut out of the bitmap — put it back.
            recorder?.rollback()
            recorder = null
        }
        dropFloat()
        invalidate()
        onSelectionChanged?.invoke()
    }

    private fun commitFloatIfAny() {
        if (hasFloat) commitFloat()
    }

    private fun dropFloat() {
        floatPixels = null
        floatBitmap?.recycle()
        floatBitmap = null
        floatW = 0
        floatH = 0
        floatDragging = false
        floatFromPaste = false
    }

    private fun rebuildFloatBitmap() {
        val pixels = floatPixels ?: return
        floatBitmap?.recycle()
        floatBitmap = null
        if (floatW <= 0 || floatH <= 0) return
        floatBitmap = try {
            Bitmap.createBitmap(floatW, floatH, Bitmap.Config.ARGB_8888).also {
                it.setPixels(pixels, 0, floatW, 0, 0, floatW, floatH)
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun blitFloat(rec: Recorder, bmp: Bitmap, pixels: IntArray) {
        val x0 = max(floatX, 0)
        val y0 = max(floatY, 0)
        val x1 = min(floatX + floatW, bmp.width)
        val y1 = min(floatY + floatH, bmp.height)
        if (x0 >= x1 || y0 >= y1) return
        val w = x1 - x0
        val h = y1 - y0
        rec.capture(x0, y0, x1, y1)
        val buf = IntArray(w * h)
        bmp.getPixels(buf, 0, w, x0, y0, w, h)
        for (row in 0 until h) {
            val srcBase = (y0 + row - floatY) * floatW + (x0 - floatX)
            val dstBase = row * w
            for (col in 0 until w) {
                val src = pixels[srcBase + col]
                if ((src ushr 24) == 0) continue
                buf[dstBase + col] = lpBlendOver(buf[dstBase + col], src)
            }
        }
        bmp.setPixels(buf, 0, w, x0, y0, w, h)
    }

    private fun clearSelectionInternal() {
        selX = 0
        selY = 0
        selW = 0
        selH = 0
        selDragging = false
    }

    private fun clearRect(rec: Recorder, x: Int, y: Int, w: Int, h: Int) {
        val bmp = bitmap ?: return
        val x0 = max(x, 0)
        val y0 = max(y, 0)
        val x1 = min(x + w, bmp.width)
        val y1 = min(y + h, bmp.height)
        if (x0 >= x1 || y0 >= y1) return
        rec.capture(x0, y0, x1, y1)
        val buf = IntArray(x1 - x0)
        Arrays.fill(buf, 0)
        for (row in y0 until y1) bmp.setPixels(buf, 0, x1 - x0, x0, row, x1 - x0, 1)
    }

    // ------------------------------------------------------------------- view

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmap == null || w <= 0 || h <= 0) return
        if (needsFit) fitToView(animated = false) else applyTransform()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        // Compose 的互操作绘制走 AndroidViewsHandler.drawView → holder.draw(canvas)，
        // 画布直接就是 AndroidComposeView 的整屏画布，这条路径不做 clipChildren 裁剪。
        // 显式裁到自身边界，顶栏 / 工具列不会被画布盖掉（外层 AndroidView 还有 clipToBounds）。
        val saved = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        drawStage(canvas)
        canvas.restoreToCount(saved)
    }

    private fun drawStage(canvas: android.graphics.Canvas) {
        canvas.drawColor(STAGE_COLOR)
        val bmp = bitmap ?: return
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        if (dw <= 0f || dh <= 0f) return

        // 1) backdrop under the image: checker (shader tile) or a flat colour
        canvas.save()
        canvas.clipRect(transX, transY, transX + dw, transY + dh)
        if (checkerOn) {
            val sh = ensureCheckerShader()
            checkerMatrix.reset()
            checkerMatrix.postTranslate(transX, transY)
            sh.setLocalMatrix(checkerMatrix)
            canvas.drawPaint(checkerPaint)
        } else {
            solidPaint.color = CHECKER_OFF_COLOR
            canvas.drawRect(transX, transY, transX + dw, transY + dh, solidPaint)
        }
        canvas.restore()

        // 2) the image, visible part only, nearest neighbour
        val sx0 = floor((0f - transX) / scale).toInt().coerceIn(0, bmp.width - 1)
        val sy0 = floor((0f - transY) / scale).toInt().coerceIn(0, bmp.height - 1)
        val sx1 = ceil((width - transX) / scale).toInt().coerceIn(sx0 + 1, bmp.width)
        val sy1 = ceil((height - transY) / scale).toInt().coerceIn(sy0 + 1, bmp.height)
        srcRect.set(sx0, sy0, sx1, sy1)
        dstRect.set(
            transX + sx0 * scale,
            transY + sy0 * scale,
            transX + sx1 * scale,
            transY + sy1 * scale,
        )
        drawPaint.colorFilter = if (grayOn) grayFilter else null
        canvas.drawBitmap(bmp, srcRect, dstRect, drawPaint)

        // 3) grid, only when a pixel edge is at least 4dp on screen
        if (gridOn && scale >= 4f) drawGrid(canvas, bmp)

        // 4) shape preview
        val preview = previewBitmap
        if (shapeActive && preview != null && previewW > 0 && previewH > 0) {
            srcRect.set(0, 0, previewW, previewH)
            dstRect.set(
                transX + previewX * scale,
                transY + previewY * scale,
                transX + (previewX + previewW) * scale,
                transY + (previewY + previewH) * scale,
            )
            canvas.drawBitmap(preview, srcRect, dstRect, drawPaint)
        }

        // 5) floating pixels (lifted selection / pasted clipboard)
        val fb = floatBitmap
        if (fb != null && floatW > 0 && floatH > 0) {
            canvas.save()
            canvas.translate(transX, transY)
            canvas.scale(scale, scale)
            canvas.drawBitmap(fb, floatX.toFloat(), floatY.toFloat(), drawPaint)
            canvas.restore()
            tmpRectF.set(
                transX + floatX * scale,
                transY + floatY * scale,
                transX + (floatX + floatW) * scale,
                transY + (floatY + floatH) * scale,
            )
            canvas.drawRect(tmpRectF, selDarkPaint)
            canvas.drawRect(tmpRectF, selLightPaint)
        }

        canvas.drawRect(transX - 0.5f, transY - 0.5f, transX + dw + 0.5f, transY + dh + 0.5f, framePaint)

        // 6) selection frame (pixel aligned, two-tone dashes)
        if (hasSelection && !hasFloat) {
            tmpRectF.set(
                transX + selX * scale,
                transY + selY * scale,
                transX + (selX + selW) * scale,
                transY + (selY + selH) * scale,
            )
            canvas.drawRect(tmpRectF, selDarkPaint)
            canvas.drawRect(tmpRectF, selLightPaint)
        } else if (selDragging && selMoved) {
            tmpRectF.set(
                transX + min(selStartX, selX) * scale,
                transY + min(selStartY, selY) * scale,
                transX + (max(selStartX, selX) + 1) * scale,
                transY + (max(selStartY, selY) + 1) * scale,
            )
            canvas.drawRect(tmpRectF, selDarkPaint)
            canvas.drawRect(tmpRectF, selLightPaint)
        }

        // 7) brush cursor while drawing
        if (strokeActive && (tool == LT_BRUSH || tool == LT_ERASER)) {
            val s = currentBrushSize() * scale
            val cx = transX + (lastImgX + 0.5f) * scale
            val cy = transY + (lastImgY + 0.5f) * scale
            canvas.drawRect(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f, cursorPaint)
        }
    }

    private fun drawGrid(canvas: android.graphics.Canvas, bmp: Bitmap) {
        val x0 = floor((0f - transX) / scale).toInt().coerceIn(0, bmp.width)
        val x1 = ceil((width - transX) / scale).toInt().coerceIn(0, bmp.width)
        val y0 = floor((0f - transY) / scale).toInt().coerceIn(0, bmp.height)
        val y1 = ceil((height - transY) / scale).toInt().coerceIn(0, bmp.height)
        if (x1 <= x0 || y1 <= y0) return
        gridPaint.color = gridColor
        gridPaint.strokeWidth = gridLinePx.coerceAtLeast(0.5f)
        val lines = (x1 - x0 + 1) + (y1 - y0 + 1)
        val need = lines * 4
        if (gridBuf.size < need) gridBuf = FloatArray(need)
        var n = 0
        val top = transY + y0 * scale
        val bottom = transY + y1 * scale
        val left = transX + x0 * scale
        val right = transX + x1 * scale
        for (x in x0..x1) {
            val sx = transX + x * scale
            gridBuf[n++] = sx
            gridBuf[n++] = top
            gridBuf[n++] = sx
            gridBuf[n++] = bottom
        }
        for (y in y0..y1) {
            val sy = transY + y * scale
            gridBuf[n++] = left
            gridBuf[n++] = sy
            gridBuf[n++] = right
            gridBuf[n++] = sy
        }
        canvas.drawLines(gridBuf, 0, n, gridPaint)
    }

    // ------------------------------------------------------------------ touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap ?: return false
        if (!interactionEnabled) return true
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelAnim()
                parent?.requestDisallowInterceptTouchEvent(true)
                panning = false
                multiTouch = false
                bucketArmed = false
                lastX = event.x
                lastY = event.y
                if (menuOpen) {
                    // 只关闭浮层，不落笔
                    onMenuCloseRequest?.invoke()
                    swallow = true
                    return true
                }
                swallow = false
                val ix = toImageX(event.x)
                val iy = toImageY(event.y)
                when {
                    panMode -> panning = true
                    tool == LT_PICK -> pickAt(bmp, ix, iy)
                    tool == LT_BRUSH || tool == LT_ERASER -> beginStroke(ix, iy)
                    tool == LT_BUCKET -> bucketArmed = true
                    tool == LT_SHAPE -> beginShape(ix, iy)
                    tool == LT_SELECT -> beginSelect(bmp, ix, iy)
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    // 第二指落下：取消一切未完成的操作，不产生撤销
                    abandonPending()
                    panning = false
                    multiTouch = true
                    lastDist = spacing(event)
                    lastFocusX = focusX(event)
                    lastFocusY = focusY(event)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val dist = spacing(event)
                    val fx = focusX(event)
                    val fy = focusY(event)
                    if (lastDist > 0f && dist > 0f) {
                        zoomAround(fx, fy, dist / lastDist)
                        transX += fx - lastFocusX
                        transY += fy - lastFocusY
                        applyTransform()
                    }
                    lastDist = dist
                    lastFocusX = fx
                    lastFocusY = fy
                } else if (!multiTouch && !swallow) {
                    when {
                        panning -> {
                            transX += event.x - lastX
                            transY += event.y - lastY
                            applyTransform()
                        }
                        strokeActive -> {
                            val n = event.historySize
                            for (i in 0 until n) {
                                drawTo(toImageX(event.getHistoricalX(i)), toImageY(event.getHistoricalY(i)))
                            }
                            drawTo(toImageX(event.x), toImageY(event.y))
                        }
                        shapeActive -> updateShape(toImageX(event.x), toImageY(event.y))
                        selDragging -> updateSelect(toImageX(event.x), toImageY(event.y))
                        floatDragging -> updateFloatDrag(toImageX(event.x), toImageY(event.y))
                        tool == LT_PICK -> pickAt(bmp, toImageX(event.x), toImageY(event.y))
                    }
                    lastX = event.x
                    lastY = event.y
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                lastDist = 0f
                multiTouch = true
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!swallow && !multiTouch) {
                    when {
                        strokeActive -> endStroke()
                        shapeActive -> endShape()
                        selDragging -> endSelect()
                        floatDragging -> endFloatDrag()
                        bucketArmed -> bucketAt(bmp, toImageX(event.x), toImageY(event.y))
                    }
                }
                swallow = false
                panning = false
                multiTouch = false
                bucketArmed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                abandonPending()
                swallow = false
                panning = false
                multiTouch = false
                bucketArmed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Cancel every in-flight operation without touching the undo stack. */
    private fun abandonPending() {
        if (strokeActive) {
            strokeActive = false
            recorder?.rollback()
            recorder = null
            strokeMask = null
            invalidate()
        }
        if (shapeActive) {
            shapeActive = false
            previewW = 0
            previewH = 0
            invalidate()
        }
        if (selDragging) {
            selDragging = false
            invalidate()
        }
        if (floatDragging) {
            floatDragging = false
            if (!floatFromPaste) {
                recorder?.rollback()
                recorder = null
                dropFloat()
            }
            invalidate()
            onSelectionChanged?.invoke()
        }
        recorder?.discard()
        recorder = null
        bucketArmed = false
    }

    // -------------------------------------------------------------- transform

    private fun cancelAnim() {
        animator?.cancel()
        animator = null
    }

    private fun fitToView(animated: Boolean) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        cancelAnim()
        fitScale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height).coerceAtLeast(0.01f)
        minScale = (fitScale * 0.25f).coerceAtLeast(0.01f)
        maxScale = max(fitScale * 32f, 32f).coerceAtMost(512f).coerceAtLeast(fitScale)
        needsFit = false
        val tx = (width - bmp.width * fitScale) / 2f
        val ty = (height - bmp.height * fitScale) / 2f
        if (animated) {
            animateTo(fitScale, tx, ty)
        } else {
            scale = fitScale
            transX = tx
            transY = ty
            applyTransform()
        }
    }

    private fun animateTo(targetScale: Float, targetX: Float, targetY: Float) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val endScale = targetScale.coerceIn(minScale, maxScale)
        val dw = bmp.width * endScale
        val dh = bmp.height * endScale
        val endX = if (dw <= width) (width - dw) / 2f else targetX.coerceIn(width - dw, 0f)
        val endY = if (dh <= height) (height - dh) / 2f else targetY.coerceIn(height - dh, 0f)
        val startScale = scale
        val startX = transX
        val startY = transY
        cancelAnim()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                scale = startScale + (endScale - startScale) * t
                transX = startX + (endX - startX) * t
                transY = startY + (endY - startY) * t
                applyTransform()
            }
            start()
        }
    }

    private fun zoomAround(fx: Float, fy: Float, factor: Float) {
        if (scale <= 0f || factor <= 0f) return
        val newScale = (scale * factor).coerceIn(minScale, maxScale)
        val ratio = newScale / scale
        transX = fx - (fx - transX) * ratio
        transY = fy - (fy - transY) * ratio
        scale = newScale
    }

    private fun applyTransform() {
        val bmp = bitmap ?: return
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        transX = if (dw <= width) (width - dw) / 2f else transX.coerceIn(width - dw, 0f)
        transY = if (dh <= height) (height - dh) / 2f else transY.coerceIn(height - dh, 0f)
        invalidate()
        val pct = if (fitScale > 0f) ((scale / fitScale) * 100f).roundToInt() else 100
        onZoom?.invoke(pct)
    }

    private fun spacing(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return sqrt(dx * dx + dy * dy)
    }

    private fun focusX(event: MotionEvent): Float =
        if (event.pointerCount < 2) event.x else (event.getX(0) + event.getX(1)) / 2f

    private fun focusY(event: MotionEvent): Float =
        if (event.pointerCount < 2) event.y else (event.getY(0) + event.getY(1)) / 2f

    private fun toImageX(sx: Float): Int = floor((sx - transX) / scale).toInt()

    private fun toImageY(sy: Float): Int = floor((sy - transY) / scale).toInt()

    // ---------------------------------------------------------------- strokes

    private var recorder: Recorder? = null

    private fun currentBrushSize(): Int =
        (if (tool == LT_ERASER) eraserPx else penPx).coerceIn(1, MAX_BRUSH)

    private fun ensureRowBuf(size: Int) {
        if (rowBuf.size < size) rowBuf = IntArray(max(size, rowBuf.size * 2))
    }

    private fun beginStroke(ix: Int, iy: Int) {
        val bmp = bitmap ?: return
        recorder?.discard()
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        recorder = rec
        strokeActive = true
        lastImgX = ix
        lastImgY = iy
        strokeMask = null
        if (tool == LT_BRUSH && !buildup && ((penColor ushr 24) and 255) < 255) {
            val need = bmp.width.toLong() * bmp.height.toLong()
            if (need in 1..64_000_000L) {
                val size = need.toInt()
                val mask = strokeMask
                if (mask == null || strokeMaskSize != size) {
                    strokeMask = BitSet(size)
                    strokeMaskSize = size
                } else {
                    mask.clear()
                    strokeMask = mask
                }
            }
        }
        stampAt(ix, iy)
        invalidate()
    }

    private fun drawTo(ix: Int, iy: Int) {
        if (ix == lastImgX && iy == lastImgY) return
        strokeLine(lastImgX, lastImgY, ix, iy)
        lastImgX = ix
        lastImgY = iy
        invalidate()
    }

    private fun endStroke() {
        strokeActive = false
        strokeMask = null
        val rec = recorder
        recorder = null
        if (rec == null) return
        commitRecorder(rec)
    }

    private fun strokeLine(x0: Int, y0: Int, x1: Int, y1: Int) {
        var cx = x0
        var cy = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            stampAt(cx, cy)
            if (cx == x1 && cy == y1) break
            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                cx += sx
            }
            if (e2 <= dx) {
                err += dx
                cy += sy
            }
        }
    }

    private fun stampAt(cx: Int, cy: Int) {
        val bmp = bitmap ?: return
        val rec = recorder ?: return
        val size = currentBrushSize()
        val mask = maskFor(size, perfectLine && tool == LT_BRUSH)
        val erase = tool == LT_ERASER
        val src = penColor
        val paintMask = strokeMask
        for (row in mask) {
            val py = cy + row[0]
            if (py < 0 || py >= bmp.height) continue
            val x0 = max(cx + row[1], 0)
            val x1 = min(cx + row[2], bmp.width - 1)
            if (x0 > x1) continue
            val len = x1 - x0 + 1
            rec.capture(x0, py, x1 + 1, py + 1)
            ensureRowBuf(len)
            bmp.getPixels(rowBuf, 0, len, x0, py, len, 1)
            if (erase) {
                Arrays.fill(rowBuf, 0, len, 0)
            } else {
                for (i in 0 until len) {
                    if (paintMask != null) {
                        val idx = py * bmp.width + (x0 + i)
                        if (paintMask.get(idx)) continue
                        paintMask.set(idx)
                    }
                    rowBuf[i] = lpBlendOver(rowBuf[i], src)
                }
            }
            bmp.setPixels(rowBuf, 0, len, x0, py, len, 1)
        }
    }

    /** Square brush rows `[dy, xStart, xEnd]` (inclusive); "perfect line" drops the 4 corners. */
    private fun maskFor(size: Int, perfect: Boolean): Array<IntArray> {
        val key = size * 2 + (if (perfect) 1 else 0)
        maskCache[key]?.let { return it }
        val from = -(size / 2)
        val to = if (size % 2 == 1) size / 2 else size / 2 - 1
        val rows = ArrayList<IntArray>(to - from + 1)
        for (py in from..to) {
            var first = from
            var last = to
            if (perfect && size >= 3) {
                if (py == from) {
                    first = from + 1
                    last = to - 1
                } else if (py == to) {
                    first = from + 1
                    last = to - 1
                }
            }
            if (first <= last) rows.add(intArrayOf(py, first, last))
        }
        val mask = rows.toTypedArray()
        maskCache[key] = mask
        return mask
    }

    // ----------------------------------------------------------------- shapes

    private fun beginShape(ix: Int, iy: Int) {
        shapeActive = true
        shapeX0 = ix
        shapeY0 = iy
        shapeX1 = ix
        shapeY1 = iy
        previewW = 0
        previewH = 0
        invalidate()
    }

    private fun updateShape(ix: Int, iy: Int) {
        if (ix == shapeX1 && iy == shapeY1) return
        shapeX1 = ix
        shapeY1 = iy
        renderShapePreview()
        invalidate()
    }

    private fun endShape() {
        val bmp = bitmap ?: return
        shapeActive = false
        val x0 = shapeX0
        val y0 = shapeY0
        val x1 = shapeX1
        val y1 = shapeY1
        previewW = 0
        previewH = 0
        if (x0 == x1 && y0 == y1) {
            invalidate()
            return
        }
        val l = min(x0, x1).coerceIn(0, bmp.width - 1)
        val t = min(y0, y1).coerceIn(0, bmp.height - 1)
        val r = max(x0, x1).coerceIn(0, bmp.width - 1)
        val b = max(y0, y1).coerceIn(0, bmp.height - 1)
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        // Commit in horizontal strips so a huge shape never needs a huge buffer.
        var y = t
        while (y <= b) {
            val yEnd = min(y + SHAPE_STRIP, b + 1)
            rasterizeShape(x0, y0, x1, y1, l, y, r + 1, yEnd)
            if (shapeBufW > 0 && shapeBufH > 0) {
                rec.capture(shapeBufX, shapeBufY, shapeBufX + shapeBufW, shapeBufY + shapeBufH)
                val buf = IntArray(shapeBufW * shapeBufH)
                bmp.getPixels(buf, 0, shapeBufW, shapeBufX, shapeBufY, shapeBufW, shapeBufH)
                for (i in buf.indices) {
                    val src = shapeBuf[i]
                    if (src != 0) buf[i] = lpBlendOver(buf[i], src)
                }
                bmp.setPixels(buf, 0, shapeBufW, shapeBufX, shapeBufY, shapeBufW, shapeBufH)
            }
            y = yEnd
        }
        commitRecorder(rec)
    }

    private fun renderShapePreview() {
        val bmp = bitmap ?: return
        val x0 = shapeX0
        val y0 = shapeY0
        val x1 = shapeX1
        val y1 = shapeY1
        val l = min(x0, x1).coerceIn(0, bmp.width - 1)
        val t = min(y0, y1).coerceIn(0, bmp.height - 1)
        val r = max(x0, x1).coerceIn(0, bmp.width - 1)
        val b = max(y0, y1).coerceIn(0, bmp.height - 1)
        // 只预览可见区域，超大形状不做预览（避免分配巨型缓冲）
        val vx0 = floor((0f - transX) / scale).toInt().coerceIn(0, bmp.width)
        val vy0 = floor((0f - transY) / scale).toInt().coerceIn(0, bmp.height)
        val vx1 = ceil((width - transX) / scale).toInt().coerceIn(0, bmp.width)
        val vy1 = ceil((height - transY) / scale).toInt().coerceIn(0, bmp.height)
        val wl = max(l, vx0)
        val wt = max(t, vy0)
        val wr = min(r + 1, vx1)
        val wb = min(b + 1, vy1)
        if (wl >= wr || wt >= wb) {
            previewW = 0
            previewH = 0
            return
        }
        if ((wr - wl).toLong() * (wb - wt).toLong() > 16_000_000L) {
            previewW = 0
            previewH = 0
            return
        }
        rasterizeShape(x0, y0, x1, y1, wl, wt, wr, wb)
        if (shapeBufW <= 0 || shapeBufH <= 0) {
            previewW = 0
            previewH = 0
            return
        }
        val need = shapeBufW * shapeBufH
        if (need <= 0) {
            previewW = 0
            previewH = 0
            return
        }
        var pb = previewBitmap
        if (pb == null || pb.width < shapeBufW || pb.height < shapeBufH) {
            pb?.recycle()
            pb = try {
                Bitmap.createBitmap(max(shapeBufW, 64), max(shapeBufH, 64), Bitmap.Config.ARGB_8888)
            } catch (t: Throwable) {
                null
            }
            previewBitmap = pb
        }
        if (pb == null) {
            previewW = 0
            previewH = 0
            return
        }
        pb.setPixels(shapeBuf, 0, shapeBufW, 0, 0, shapeBufW, shapeBufH)
        previewX = shapeBufX
        previewY = shapeBufY
        previewW = shapeBufW
        previewH = shapeBufH
    }

    /**
     * Rasterise the current shape into [shapeBuf] for the window
     * [wl, wr) × [wt, wb) (image pixels). Inside pixels carry [penColor], the
     * rest stay 0.
     */
    private fun rasterizeShape(x0: Int, y0: Int, x1: Int, y1: Int, wl: Int, wt: Int, wr: Int, wb: Int) {
        val w = wr - wl
        val h = wb - wt
        shapeBufX = wl
        shapeBufY = wt
        shapeBufW = w
        shapeBufH = h
        if (w <= 0 || h <= 0) return
        val need = w * h
        if (shapeBuf.size < need) shapeBuf = IntArray(need)
        Arrays.fill(shapeBuf, 0, need, 0)
        val src = penColor
        if ((src ushr 24) == 0) return
        val thick = shapeLinePx.coerceIn(1, 16)
        val l = min(x0, x1)
        val r = max(x0, x1)
        val t = min(y0, y1)
        val b = max(y0, y1)
        val half = thick / 2f
        when (shapeType) {
            LS_LINE -> {
                val dx = (x1 - x0).toFloat()
                val dy = (y1 - y0).toFloat()
                val len2 = dx * dx + dy * dy
                for (py in wt until wb) {
                    val rowBase = (py - wt) * w
                    for (px in wl until wr) {
                        val cx = px + 0.5f
                        val cy = py + 0.5f
                        val tt = if (len2 <= 0f) 0f else (((cx - x0) * dx + (cy - y0) * dy) / len2).coerceIn(0f, 1f)
                        val qx = x0 + dx * tt
                        val qy = y0 + dy * tt
                        val ddx = cx - qx
                        val ddy = cy - qy
                        if (ddx * ddx + ddy * ddy <= (half + 0.35f) * (half + 0.35f)) {
                            shapeBuf[rowBase + (px - wl)] = src
                        }
                    }
                }
            }
            LS_RECT -> {
                for (py in wt until wb) {
                    val rowBase = (py - wt) * w
                    for (px in wl until wr) {
                        if (px < l || px > r || py < t || py > b) continue
                        val inside = shapeFilled ||
                            px - l < thick || r - px < thick || py - t < thick || b - py < thick
                        if (inside) shapeBuf[rowBase + (px - wl)] = src
                    }
                }
            }
            else -> {
                val cx = (l + r) / 2f
                val cy = (t + b) / 2f
                val rx = (r - l) / 2f + 0.5f
                val ry = (b - t) / 2f + 0.5f
                if (rx <= 0f || ry <= 0f) return
                val irx = rx - thick
                val iry = ry - thick
                for (py in wt until wb) {
                    val rowBase = (py - wt) * w
                    val ny = (py + 0.5f - cy) / ry
                    for (px in wl until wr) {
                        val nx = (px + 0.5f - cx) / rx
                        val f = nx * nx + ny * ny
                        if (f > 1f) continue
                        if (!shapeFilled && irx > 0f && iry > 0f) {
                            val ix = (px + 0.5f - cx) / irx
                            val iy = (py + 0.5f - cy) / iry
                            if (ix * ix + iy * iy <= 1f) continue
                        }
                        shapeBuf[rowBase + (px - wl)] = src
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------- selection

    private fun beginSelect(bmp: Bitmap, ix: Int, iy: Int) {
        if (hasFloat) {
            if (insideFloat(ix, iy)) {
                floatDragging = true
                floatGrabDx = ix - floatX
                floatGrabDy = iy - floatY
                return
            }
            // 点空白：提交浮动层，本次触摸不再做别的
            commitFloat()
            swallow = true
            return
        }
        if (hasSelection && ix >= selX && ix < selX + selW && iy >= selY && iy < selY + selH) {
            // lift：把选区像素浮起来，源区域清透明，一次撤销覆盖 lift + 落点
            val data = IntArray(selW * selH)
            bmp.getPixels(data, 0, selW, selX, selY, selW, selH)
            val rec = Recorder(bmp, tilesX, tilesY, pool)
            rec.begin()
            clearRect(rec, selX, selY, selW, selH)
            recorder = rec
            floatPixels = data
            floatW = selW
            floatH = selH
            floatX = selX
            floatY = selY
            floatFromPaste = false
            rebuildFloatBitmap()
            floatDragging = true
            floatGrabDx = ix - floatX
            floatGrabDy = iy - floatY
            invalidate()
            onSelectionChanged?.invoke()
            return
        }
        selDragging = true
        selStartX = ix.coerceIn(0, bmp.width - 1)
        selStartY = iy.coerceIn(0, bmp.height - 1)
        selMoved = false
        selX = selStartX
        selY = selStartY
        selW = 1
        selH = 1
        invalidate()
    }

    private fun updateSelect(ix: Int, iy: Int) {
        val bmp = bitmap ?: return
        val cx = ix.coerceIn(0, bmp.width - 1)
        val cy = iy.coerceIn(0, bmp.height - 1)
        if (cx != selStartX || cy != selStartY) selMoved = true
        selX = min(selStartX, cx)
        selY = min(selStartY, cy)
        selW = abs(cx - selStartX) + 1
        selH = abs(cy - selStartY) + 1
        invalidate()
    }

    private fun endSelect() {
        selDragging = false
        if (!selMoved) {
            // 原地轻点 = 取消选区
            clearSelectionInternal()
        }
        invalidate()
        onSelectionChanged?.invoke()
    }

    private fun insideFloat(ix: Int, iy: Int): Boolean =
        hasFloat && ix >= floatX && ix < floatX + floatW && iy >= floatY && iy < floatY + floatH

    private fun updateFloatDrag(ix: Int, iy: Int) {
        floatX = ix - floatGrabDx
        floatY = iy - floatGrabDy
        invalidate()
    }

    private fun endFloatDrag() {
        floatDragging = false
        if (floatFromPaste) {
            // 粘贴层：拖动只改位置，落地留给「确认 / 点空白 / 切工具」
            invalidate()
            return
        }
        val bmp = bitmap ?: return
        val pixels = floatPixels ?: return
        val rec = recorder
        recorder = null
        if (rec == null) {
            dropFloat()
            return
        }
        blitFloat(rec, bmp, pixels)
        selX = floatX
        selY = floatY
        selW = floatW
        selH = floatH
        dropFloat()
        commitRecorder(rec)
        onSelectionChanged?.invoke()
    }

    // ------------------------------------------------------------ bucket / pick

    private fun bucketAt(bmp: Bitmap, ix: Int, iy: Int) {
        if (ix < 0 || iy < 0 || ix >= bmp.width || iy >= bmp.height) return
        val rec = Recorder(bmp, tilesX, tilesY, pool)
        rec.begin()
        val filled = floodFill(bmp, ix, iy, if (bucketErase) 0 else penColor, rec)
        if (filled < 0) {
            rec.rollback()
            invalidate()
            onMessage?.invoke("填充区域过大，已取消")
            return
        }
        if (filled == 0) {
            rec.discard()
            return
        }
        commitRecorder(rec)
    }

    /** Iterative scanline flood fill (exact ARGB match). -1 = over budget. */
    private fun floodFill(bmp: Bitmap, sx: Int, sy: Int, newColor: Int, rec: Recorder): Int {
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        val row2 = IntArray(w)
        bmp.getPixels(row, 0, w, 0, sy, w, 1)
        val target = row[sx]
        if (target == newColor) return 0
        val stack = LpIntStack()
        stack.push(sy * w + sx)
        var count = 0
        while (stack.size > 0) {
            val p = stack.pop()
            val x = p % w
            val y = p / w
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            if (row[x] != target) continue
            var lx = x
            while (lx > 0 && row[lx - 1] == target) lx--
            var rx = x
            while (rx < w - 1 && row[rx + 1] == target) rx++
            rec.capture(lx, y, rx + 1, y + 1)
            for (i in lx..rx) row[i] = newColor
            bmp.setPixels(row, 0, w, 0, y, w, 1)
            count += rx - lx + 1
            if (count > MAX_FILL_PIXELS) return -1
            for (k in 0..1) {
                val ny = if (k == 0) y - 1 else y + 1
                if (ny < 0 || ny >= h) continue
                bmp.getPixels(row2, 0, w, 0, ny, w, 1)
                var i = lx
                while (i <= rx) {
                    if (row2[i] == target) {
                        val start = i
                        while (i <= rx && row2[i] == target) i++
                        stack.push(ny * w + start)
                    } else {
                        i++
                    }
                }
            }
        }
        return count
    }

    private fun pickAt(bmp: Bitmap, ix: Int, iy: Int) {
        if (ix < 0 || iy < 0 || ix >= bmp.width || iy >= bmp.height) return
        onColorPicked?.invoke(bmp.getPixel(ix, iy))
    }

    // ------------------------------------------------------------------ undo

    private fun captureRegion(bmp: Bitmap, x: Int, y: Int, w: Int, h: Int): LpPatch {
        val data = pool.obtain(w * h)
        bmp.getPixels(data, 0, w, x, y, w, h)
        return LpPatch(x, y, w, h, data)
    }

    private fun commitRecorder(rec: Recorder) {
        val entry = rec.commit() ?: run {
            invalidate()
            return
        }
        pushUndo(entry)
        revision++
        invalidate()
        onChanged?.invoke()
    }

    private fun pushUndo(entry: LpUndoEntry) {
        while (redoStack.isNotEmpty()) {
            val old = redoStack.removeLast()
            redoBytes -= old.bytes
            for (p in old.patches) pool.release(p.data)
        }
        undoStack.addLast(entry)
        undoBytes += entry.bytes
        while (undoStack.size > MAX_UNDO_ENTRIES || (undoBytes > undoBudget && undoStack.size > 1)) {
            val old = undoStack.removeFirst()
            undoBytes -= old.bytes
            for (p in old.patches) pool.release(p.data)
        }
    }

    private fun clearStacks() {
        while (undoStack.isNotEmpty()) {
            val e = undoStack.removeLast()
            for (p in e.patches) pool.release(p.data)
        }
        while (redoStack.isNotEmpty()) {
            val e = redoStack.removeLast()
            for (p in e.patches) pool.release(p.data)
        }
        undoBytes = 0
        redoBytes = 0
    }

    // -------------------------------------------------------------- recorder

    /**
     * Captures the "before" pixels of every tile an operation touches, so the
     * undo patch only covers the dirty area instead of the whole image.
     */
    private class Recorder(
        private val bmp: Bitmap,
        private val tilesX: Int,
        private val tilesY: Int,
        private val pool: LpPatchPool,
    ) {
        private var flags: BooleanArray? = null
        private var capturedAll = false
        private val list = ArrayList<LpPatch>()
        private var bytes = 0L

        fun begin() {
            flags = null
            capturedAll = false
            list.clear()
            bytes = 0
        }

        fun capture(l: Int, t: Int, r: Int, b: Int) {
            if (capturedAll) return
            if (l >= r || t >= b) return
            if (tilesX <= 0 || tilesY <= 0) return
            val tx0 = (l / TILE).coerceIn(0, tilesX - 1)
            val tx1 = ((r - 1) / TILE).coerceIn(0, tilesX - 1)
            val ty0 = (t / TILE).coerceIn(0, tilesY - 1)
            val ty1 = ((b - 1) / TILE).coerceIn(0, tilesY - 1)
            var f = flags
            if (f == null) {
                f = BooleanArray(tilesX * tilesY)
                flags = f
            }
            for (ty in ty0..ty1) {
                for (tx in tx0..tx1) {
                    val idx = ty * tilesX + tx
                    if (f[idx]) continue
                    f[idx] = true
                    val x0 = tx * TILE
                    val y0 = ty * TILE
                    val x1 = min(x0 + TILE, bmp.width)
                    val y1 = min(y0 + TILE, bmp.height)
                    val w = x1 - x0
                    val h = y1 - y0
                    if (w <= 0 || h <= 0) continue
                    val data = pool.obtain(w * h)
                    bmp.getPixels(data, 0, w, x0, y0, w, h)
                    list.add(LpPatch(x0, y0, w, h, data))
                    bytes += w * h * 4L
                }
            }
        }

        fun captureAll() {
            if (capturedAll) return
            capturedAll = true
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return
            val data = pool.obtain(w * h)
            bmp.getPixels(data, 0, w, 0, 0, w, h)
            list.add(LpPatch(0, 0, w, h, data))
            bytes += w * h * 4L
        }

        fun rollback() {
            for (p in list) bmp.setPixels(p.data, 0, p.w, p.x, p.y, p.w, p.h)
            discard()
        }

        fun discard() {
            for (p in list) pool.release(p.data)
            list.clear()
            flags = null
            capturedAll = false
            bytes = 0
        }

        fun commit(): LpUndoEntry? {
            if (list.isEmpty()) {
                discard()
                return null
            }
            val entry = LpUndoEntry(list.toTypedArray(), bytes)
            list.clear()
            flags = null
            capturedAll = false
            bytes = 0
            return entry
        }
    }
}
