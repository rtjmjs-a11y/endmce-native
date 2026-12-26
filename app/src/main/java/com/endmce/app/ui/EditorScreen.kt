package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.endmce.app.AppState
import com.endmce.app.core.NativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EditorScreen(state: AppState) {
    val tab = state.tabs.getOrNull(state.activeTab)
    if (tab == null) {
        LaunchedEffect(Unit) { state.screen = "browser" }
        return
    }

    var meta by remember { mutableStateOf<EditorMeta?>(null) }
    val editorRef = remember { mutableStateOf<CodeEditorView?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val hostView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(Unit) { RwCompletion.ensureLoaded(context) }
    var searchEdit by remember { mutableStateOf<EditText?>(null) }

    // Leaving the editor (back to browser / activity destroyed) must not leave the
    // soft keyboard floating over the file list.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(hostView.windowToken, 0)
        }
    }

    var languageId by remember { mutableStateOf(tab.language) }
    var languageName by remember { mutableStateOf(tab.language) }
    var encoding by remember { mutableStateOf("UTF-8") }
    var eol by remember { mutableStateOf("LF") }

    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf(IntArray(0)) }
    var matchIndex by remember { mutableStateOf(0) }
    var replaceEdit by remember { mutableStateOf<EditText?>(null) }
    val searchFocus = remember { FocusRequester() }

    var showMenu by remember { mutableStateOf(false) }
    var showLang by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    /** 待确认关闭的标签下标（未保存时先弹确认框）。 */
    var closeRequestIndex by remember { mutableStateOf<Int?>(null) }
    /** 长按标签后弹出的「标签信息」面板对应的标签下标。 */
    var tabInfoIndex by remember { mutableStateOf<Int?>(null) }
    var showGoLine by remember { mutableStateOf(false) }
    var showFont by remember { mutableStateOf(false) }
    var exportDocId by remember { mutableStateOf(-1L) }
    var drawerOpen by remember { mutableStateOf(false) }
    var codeTableOpen by remember { mutableStateOf(false) }
    var rootLinkMenu by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** Recovery-speed calculator target (opened from the 「换算」 chip of the 「待填入」 panel). */
    var regenCalcInfo by remember { mutableStateOf<RwFieldInfo?>(null) }
    var translateSource by remember { mutableStateOf<String?>(null) }
    /** 「快捷功能栏」设置（右上角菜单入口，不再放在文件管理器的设置里）。 */
    var showShortcuts by remember { mutableStateOf(false) }
    var showBgSettings by remember { mutableStateOf(false) }
    val bgCustom = BackgroundStore.isCustomActive()
    val bgDim = BackgroundStore.dimPercent / 100f

    fun openSelectedTranslation() {
        val text = editorRef.value?.selectedText().orEmpty()
        if (text.isBlank()) {
            state.toast("请先选中要翻译的文字")
            return
        }
        translateSource = text
    }
    val languages = remember { state.languages() }
    val rwFile = isModCodeFile(tab.path.ifEmpty { tab.title })
    val isTmxFile = tab.path.endsWith(".tmx", ignoreCase = true) ||
        tab.title.endsWith(".tmx", ignoreCase = true)
    val endpixInstalled = remember(tab.path, tab.title) {
        if (isTmxFile) state.isEndpixInstalled() else false
    }
    val completionOn = state.rwCompletionEnabled && rwFile
    val assistOn = state.rwAssistEnabled
    val diagnosticsOn = state.rwDiagnosticsEnabled
    var diagnostics by remember { mutableStateOf<List<RwIssue>>(emptyList()) }
    /** Unit image preview data for the floating top-right panel in INI text mode. */
    var unitPreview by remember { mutableStateOf<RwUnitPreviewData?>(null) }
    /** Engineering mode (component positions / bindings / playback / animation editor). */
    var engineeringMode by remember { mutableStateOf(false) }
    var engineeringDialog by remember { mutableStateOf(false) }
    var engineeringAnimation by remember { mutableStateOf<String?>(null) }
    /** Underlined animation lines (0-based line -> animation name) shown in engineering mode. */
    var animationLines by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    /** 点击代码检查条目后在标签栏下方显示的 3 行错误类型说明（非模态、自动消失、不拦截触摸）。 */
    var issueExplain by remember { mutableStateOf<RwIssueExplain?>(null) }
    var issueExplainKey by remember { mutableStateOf(0) }
    var lastIssueExplain by remember { mutableStateOf<RwIssueExplain?>(null) }
    LaunchedEffect(tab.docId) {
        issueExplain = null
        regenCalcInfo = null
        engineeringMode = false
        engineeringDialog = false
        engineeringAnimation = null
        animationLines = emptyMap()
    }
    LaunchedEffect(engineeringMode, animationLines) {
        editorRef.value?.setAnimationSectionLines(if (engineeringMode) animationLines else emptyMap())
    }
    LaunchedEffect(diagnostics, diagnosticsOn) {
        if (!diagnosticsOn || diagnostics.isEmpty()) issueExplain = null
    }
    LaunchedEffect(issueExplain, issueExplainKey) {
        if (issueExplain == null) return@LaunchedEffect
        delay(7000)
        issueExplain = null
    }

    // Re-validate the whole RW document after every edit (revision change) and
    // hand the ranges to the editor (red text) + bottom-right diagnostics panel.
    LaunchedEffect(tab.docId, meta?.revision, rwFile) {
        val rev = meta?.revision
        if (!rwFile || rev == null) {
            diagnostics = emptyList()
            unitPreview = null
            animationLines = emptyMap()
            editorRef.value?.setRwDocIndex(null)
            editorRef.value?.setDiagnostics(emptyList())
            return@LaunchedEffect
        }
        val docId = tab.docId
        val fileName = tab.path.ifEmpty { tab.title }
        val result = withContext(Dispatchers.Default) {
            try {
                val count = NativeBridge.nativeDocCharCount(docId)
                if (count <= 0 || count > 600_000) {
                    RwEditorValidation(emptyList(), null, null, emptyMap())
                } else {
                    val text = NativeBridge.nativeGetText(docId, 0, count)
                    val ctx = RwDocIndex.parse(text)
                    val ext = RwExternalContext(
                        resolvePath = { from, raw -> state.resolveCodePath(from, raw) },
                        readText = { p -> state.readPathBytes(p)?.toString(Charsets.UTF_8) },
                    )
                    val issues = RwValidator.validate(fileName, text, ctx, ext)
                    val preview = if (fileName.endsWith(".ini", ignoreCase = true)) {
                        try {
                            RwUnitPreview.load(state, fileName, ctx)
                        } catch (_: Throwable) {
                            null
                        }
                    } else {
                        null
                    }
                    val animLines = if (preview != null && (preview.animations.isNotEmpty() || text.contains("animation_"))) {
                        buildAnimationSectionLines(text)
                    } else emptyMap()
                    RwEditorValidation(issues, ctx, preview, animLines)
                }
            } catch (e: Exception) {
                RwEditorValidation(emptyList(), null, null, emptyMap())
            }
        }
        diagnostics = result.issues
        unitPreview = result.preview
        animationLines = result.animationLines
        editorRef.value?.setRwDocIndex(result.doc)
        editorRef.value?.setDiagnostics(result.issues)
    }

    // 「待填入」面板只要在屏幕上（折叠或展开都算）就通知这里为 true，代码检查悬浮面板
    // 随之淡出让位（错误红字仍在代码里），待填入收起 / 消失后自动淡入回来。
    var assistOverlay by remember { mutableStateOf(false) }
    // INI color-literal HSV editor: tap a colored #RRGGBB/#AARRGGBB literal to preview and edit.
    var colorEditTarget by remember { mutableStateOf<RwColorEditTarget?>(null) }
    var lastColorEditTarget by remember { mutableStateOf<RwColorEditTarget?>(null) }
    val colorEditColor = remember { intArrayOf(0) }
    val currentDocIdRef = remember { longArrayOf(-1) }
    currentDocIdRef[0] = tab.docId
    LaunchedEffect(tab.docId) {
        val t = colorEditTarget
        if (t != null && t.docId != tab.docId) {
            editorRef.value?.clearColorPreview()
            colorEditTarget = null
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null && exportDocId >= 0) state.exportDocToUri(uri, exportDocId)
    }

    fun refreshDocInfo() {
        try {
            languageId = NativeBridge.nativeDocLanguage(tab.docId)
            languageName = NativeBridge.nativeDocLanguageName(tab.docId)
            encoding = NativeBridge.nativeDocEncoding(tab.docId)
            eol = NativeBridge.nativeDocEol(tab.docId)
            tab.language = languageId
            // Files opened through archive/privileged temp copies keep their original name.
            tab.title = if (tab.tempPath != null) {
                File(tab.path).name.ifBlank { NativeBridge.nativeDocTitle(tab.docId) }
            } else {
                NativeBridge.nativeDocTitle(tab.docId)
            }
        } catch (e: Exception) {
            // Keep previous metadata if the core call fails.
        }
    }

    val listener = remember {
        object : CodeEditorView.Listener {
            override fun onMetaChanged(m: EditorMeta) {
                meta = m
                state.onDocumentMeta(m.docId, m.dirty)
            }

            override fun onError(message: String) {
                state.toast(message)
            }

            override fun onEditorTapped() {
                // Native view focus switches automatically from the search EditText.
            }

            override fun onMessage(message: String) {
                state.toast(message)
            }

            override fun onFontSizeChanged(sp: Float) {
                state.updateEditorFontSize(sp)
                state.toast(String.format(Locale.ROOT, "字号 %.1f sp", sp))
            }

            override fun onEdgeSwipeRight() {
                if (!drawerOpen) drawerOpen = true
            }

            override fun onEdgeSwipeLeft() {
                if (!codeTableOpen) codeTableOpen = true
            }

            override fun onRootLinkLongPress(rawLink: String, relative: String) {
                rootLinkMenu = Pair(rawLink, relative)
            }

            override fun onAnimationSectionLongPress(sectionName: String) {
                engineeringMode = true
                engineeringAnimation = sectionName
                engineeringDialog = true
            }

            override fun onPathJump(target: String) {
                try {
                    if (state.isDirectoryPath(target)) {
                        state.selectDir(File(target))
                        state.screen = "browser"
                    } else {
                        state.openFile(File(target))
                    }
                } catch (e: Exception) {
                    state.toast(e.message ?: "跳转失败")
                }
            }

            override fun onAssistRegenCalc(info: RwFieldInfo) {
                try {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    val token = editorRef.value?.windowToken ?: hostView.windowToken
                    if (token != null) imm?.hideSoftInputFromWindow(token, 0)
                } catch (_: Exception) {
                }
                regenCalcInfo = info
            }

            override fun onAssistOverlayChanged(visible: Boolean) {
                assistOverlay = visible
            }

            override fun onColorLiteralTap(start: Int, end: Int, argb: Int, literal: String, line: Int) {
                val doc = currentDocIdRef[0]
                if (doc < 0) return
                val keepAlpha = literal.length == 9
                colorEditColor[0] = argb
                val target = RwColorEditTarget(doc, start, end, literal, keepAlpha, argb)
                lastColorEditTarget = target
                colorEditTarget = target
                editorRef.value?.setColorPreview(
                    start, end, argb, RwColorCode.formatLiteral(argb, keepAlpha),
                )
                try {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    val token = editorRef.value?.windowToken ?: hostView.windowToken
                    if (token != null) imm?.hideSoftInputFromWindow(token, 0)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun doReplaceOne() {
        val count = matches.size / 2
        if (count == 0) return
        val i = matchIndex.coerceIn(0, count - 1)
        try {
            NativeBridge.nativeReplace(tab.docId, matches[i * 2], matches[i * 2 + 1], replaceText)
            editorRef.value?.refreshNow()
            state.toast("已替换")
        } catch (e: Exception) {
            state.toast(e.message ?: "替换失败")
        }
    }

    fun doReplaceAll() {
        if (query.isEmpty()) return
        try {
            val n = NativeBridge.nativeReplaceAll(tab.docId, query, replaceText, caseSensitive)
            editorRef.value?.refreshNow()
            state.toast(if (n == 0) "没有匹配项" else "已替换 $n 处")
        } catch (e: Exception) {
            state.toast(e.message ?: "替换失败")
        }
    }

    /** Quick-fill missing basic unit-template pieces from a diagnostics issue. */
    fun applyIssueFix(issue: RwIssue) {
        if (issue.fix != RwUnitTemplate.FIX_ID) return
        try {
            val count = NativeBridge.nativeDocCharCount(tab.docId)
            if (count < 0 || count > 600_000) {
                state.toast("文件过大，无法填充")
                return
            }
            val text = NativeBridge.nativeGetText(tab.docId, 0, count)
            val fileName = tab.path.ifEmpty { tab.title }
            val fixed = RwUnitTemplate.fillMissing(text, fileName)
            if (fixed == text) {
                state.toast("没有可填充的缺失项")
                return
            }
            NativeBridge.nativeReplace(tab.docId, 0, count, fixed)
            NativeBridge.nativeSetCursor(tab.docId, fixed.length.coerceAtLeast(0))
            editorRef.value?.refreshNow()
            RwUnitCatalog.invalidateModCache()
            state.toast("已填充基础单位代码")
        } catch (e: Exception) {
            state.toast(e.message ?: "填充失败")
        }
    }

    /** 工程模式「保存」：把本次工程调整折算回 INI 文本、保存文件并刷新预览。返回结果提示。 */
    fun saveEngineeringChanges(scene: UnitPreviewScene): String {
        val preview = unitPreview ?: return "没有可保存的工程预览"
        return try {
            val count = NativeBridge.nativeDocCharCount(tab.docId)
            if (count <= 0 || count > 600_000) {
                return "文件过大或为空，无法保存工程"
            }
            val text = NativeBridge.nativeGetText(tab.docId, 0, count)
            val result = RwUnitEngineeringSave.apply(preview, scene, text)
            val skippedNote = if (result.skipped.isNotEmpty()) "（未写入：${result.skipped.joinToString("、")}）" else ""
            if (!result.changed) {
                return if (result.skipped.isNotEmpty()) {
                    "没有可写入 INI 的工程修改$skippedNote"
                } else {
                    "工程模式没有需要保存的修改"
                }
            }
            val oldCursor = try {
                NativeBridge.nativeDocCursor(tab.docId)
            } catch (_: Throwable) {
                -1
            }
            NativeBridge.nativeReplace(tab.docId, 0, count, result.text)
            if (oldCursor >= 0) {
                NativeBridge.nativeSetCursor(tab.docId, oldCursor.coerceIn(0, result.text.length))
            }
            scene.resetAdjustments()
            editorRef.value?.refreshNow()
            RwUnitCatalog.invalidateModCache()
            val ok = state.saveTab(tab)
            val head = if (ok) "已保存工程修改" else "工程修改已写入，但写回原文件失败"
            "$head：${result.changes.joinToString("、")}$skippedNote"
        } catch (e: Exception) {
            "保存工程失败：${e.message}"
        }
    }

    // ------------------------------------------- configurable shortcut bar
    // Ids must stay in sync with ShortcutActions (ui/ShortcutBar.kt).

    fun runShortcutAction(id: String) {
        val ed = editorRef.value
        when (id) {
            "tab" -> ed?.insertTab()
            "newline" -> ed?.insertNewline()
            "paste" -> ed?.paste()
            "copy" -> if (ed?.copySelection() != true) state.toast("没有选中的文字")
            "cut" -> if (ed?.cutSelection() != true) state.toast("没有选中的文字")
            "select_all" -> ed?.selectAll()
            "undo" -> ed?.undo()
            "redo" -> ed?.redo()
            "left" -> ed?.moveCursor(-1, 0)
            "right" -> ed?.moveCursor(1, 0)
            "up" -> ed?.moveCursor(0, -1)
            "down" -> ed?.moveCursor(0, 1)
            "line_start" -> ed?.moveToLineEdge(false)
            "line_end" -> ed?.moveToLineEdge(true)
            "backspace" -> ed?.deleteBackward()
            "delete_forward" -> ed?.deleteForward()
            "save" -> state.saveTab(tab)
            "find" -> if (!searchOpen) searchOpen = true
            "goto_line" -> showGoLine = true
            "code_table" -> codeTableOpen = true
            "font_size" -> showFont = true
            "rw_completion" -> state.toggleRwCompletion()
            "rw_assist" -> state.toggleRwAssist()
            "rw_diagnostics" -> state.toggleRwDiagnostics()
            else -> state.toast("未知的快捷行为")
        }
    }

    fun runShortcutBinding(binding: ShortcutBinding) {
        when {
            binding.isNone -> Unit
            binding.kind == ShortcutBinding.KIND_TEXT -> {
                editorRef.value?.insertText(binding.value)
                // Keep the historical behaviour for paired symbols: caret between the halves.
                if (isPairToken(binding.value)) editorRef.value?.moveCursor(-1, 0)
            }
            else -> runShortcutAction(binding.value)
        }
    }

    // Refresh language / encoding info whenever the active doc (or its path) changes.
    LaunchedEffect(tab.docId, tab.path) {
        drawerOpen = false
        codeTableOpen = false
        rootLinkMenu = null
        refreshDocInfo()
        editorRef.value?.onLanguageChanged()
        editorRef.value?.refreshNow()
    }

    fun closeSearch() {
        searchEdit?.let { edit ->
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(edit.windowToken, 0)
            edit.clearFocus()
        }
        searchOpen = false
        query = ""
        matches = IntArray(0)
        matchIndex = 0
        editorRef.value?.setHighlights(null, -1)
    }

    BackHandler(enabled = searchOpen) { closeSearch() }
    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    BackHandler(enabled = codeTableOpen) { codeTableOpen = false }

    // Live search: recompute matches when query, case flag, document or revision changes.
    LaunchedEffect(searchOpen, query, caseSensitive, meta?.revision, tab.docId) {
        if (!searchOpen || query.isEmpty() || meta?.docId != tab.docId) {
            matches = IntArray(0)
            matchIndex = 0
            editorRef.value?.setHighlights(null, -1)
            return@LaunchedEffect
        }
        val found = try {
            NativeBridge.nativeSearchAll(tab.docId, query, caseSensitive, 2000)
        } catch (e: Exception) {
            IntArray(0)
        }
        matches = found
        val count = found.size / 2
        if (count == 0) {
            matchIndex = 0
            editorRef.value?.setHighlights(null, -1)
        } else {
            val cursor = meta?.cursorPos ?: 0
            var idx = 0
            for (i in 0 until count) {
                if (found[i * 2] >= cursor) {
                    idx = i
                    break
                }
            }
            matchIndex = idx
            editorRef.value?.setHighlights(found, found[idx * 2])
            editorRef.value?.revealPosition(found[idx * 2])
        }
    }

    fun jumpTo(targetIndex: Int) {
        val count = matches.size / 2
        if (count == 0) return
        val i = ((targetIndex % count) + count) % count
        matchIndex = i
        val start = matches[i * 2]
        editorRef.value?.setHighlights(matches, start)
        editorRef.value?.revealPosition(start)
    }

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            delay(80)
            searchEdit?.let { edit ->
                edit.requestFocus()
                edit.setSelection(edit.text.length)
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    val searchTint by animateColorAsState(
        targetValue = if (searchOpen) Palette.Accent else Palette.TextHi,
        animationSpec = tween(180),
        label = "searchTint",
    )
    val saveTint by animateColorAsState(
        targetValue = if (meta?.dirty == true) Palette.Warning else Palette.TextHi,
        animationSpec = tween(180),
        label = "saveTint",
    )
    val savedDotColor by animateColorAsState(
        targetValue = if (tab.dirty) Palette.Warning else Palette.Success,
        animationSpec = tween(180),
        label = "savedDot",
    )

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        // ------------------------------------------------------- top bar
        Row(
            modifier = Modifier.fillMaxWidth().height(50.dp).background(Palette.Panel).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIconButton(IconKind.Back, "返回文件列表", size = 40.dp, iconSize = 20.dp) {
                state.screen = "browser"
            }
            Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                Text(
                    text = tab.title,
                    color = Palette.TextHi,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(savedDotColor)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (tab.dirty) "未保存" else "已保存",
                        color = if (tab.dirty) Palette.Warning else Palette.TextLow,
                        fontSize = 10.5.sp,
                    )
                }
            }
            FlatIconButton(IconKind.Undo, "撤销", enabled = meta?.canUndo == true, size = 38.dp, iconSize = 19.dp) {
                editorRef.value?.undo()
            }
            FlatIconButton(IconKind.Redo, "重做", enabled = meta?.canRedo == true, size = 38.dp, iconSize = 19.dp) {
                editorRef.value?.redo()
            }
            FlatIconButton(
                icon = IconKind.Search,
                description = "查找",
                tint = searchTint,
                size = 38.dp,
                iconSize = 19.dp,
            ) {
                if (searchOpen) closeSearch() else searchOpen = true
            }
            FlatIconButton(
                icon = IconKind.Save,
                description = "保存",
                tint = saveTint,
                size = 38.dp,
                iconSize = 19.dp,
            ) {
                state.saveTab(tab)
            }
            FlatIconButton(IconKind.More, "更多", size = 38.dp, iconSize = 19.dp) {
                showMenu = true
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        // ----------------------------------------------------- tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(Palette.Backdrop)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            state.tabs.forEachIndexed { idx, t ->
                val active = idx == state.activeTab
                val tabBg by animateColorAsState(
                    targetValue = if (active) Palette.PanelHi else Color.Transparent,
                    animationSpec = tween(160),
                    label = "tabBg",
                )
                val tabFg by animateColorAsState(
                    targetValue = if (active) Palette.TextHi else Palette.TextMid,
                    animationSpec = tween(160),
                    label = "tabFg",
                )
                val tabBorder by animateColorAsState(
                    targetValue = if (active) Palette.Line else Color.Transparent,
                    animationSpec = tween(160),
                    label = "tabBorder",
                )
                // 点击切换标签；长按弹出「标签信息」面板（带触感反馈，不触发切换）。
                val tabInteraction = remember(t.docId) { MutableInteractionSource() }
                val tabPressed by tabInteraction.collectIsPressedAsState()
                val tabScale by animateFloatAsState(
                    targetValue = if (tabPressed) 0.94f else 1f,
                    animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
                    label = "tabPressScale",
                )
                Row(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = tabScale
                            scaleY = tabScale
                        }
                        .height(30.dp)
                        .softBottomShadow(ShapeMedium, elevation = if (active) 5.dp else 0.dp)
                        .clip(ShapeMedium)
                        .background(tabBg)
                        .border(1.dp, tabBorder, ShapeMedium)
                        .combinedClickable(
                            interactionSource = tabInteraction,
                            indication = ripple(color = Palette.TextHi.copy(alpha = 0.24f)),
                            onClick = { state.activeTab = idx },
                            onLongClick = {
                                hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                tabInfoIndex = idx
                            },
                        )
                        .padding(start = 10.dp, end = if (active) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(languageColor(t.language)))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = t.title,
                        color = tabFg,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                    )
                    if (t.dirty) {
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Warning))
                    }
                    if (active) {
                        Spacer(Modifier.width(2.dp))
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(ShapeSmall)
                                .pressable {
                                    if (t.dirty) closeRequestIndex = idx else state.closeTab(idx)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            FlatIcon(IconKind.Close, Palette.TextMid, Modifier.size(12.dp))
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        // ------------------------------------------------------ search bar
        AnimatedVisibility(
            visible = searchOpen,
            enter = expandVertically(tween(240, easing = FastOutSlowInEasing), expandFrom = Alignment.Top) +
                fadeIn(tween(220)),
            exit = shrinkVertically(tween(190, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top) +
                fadeOut(tween(130)),
        ) {
            Column {
            Row(
                modifier = Modifier.fillMaxWidth().background(Palette.Panel).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AndroidView(
                    modifier = Modifier.weight(1f).height(36.dp),
                    factory = { ctx ->
                        EditText(ctx).apply {
                            val d = resources.displayMetrics.density
                            background = GradientDrawable().apply {
                                setColor(Palette.Ink.toArgb())
                                cornerRadius = 8f * d
                                setStroke((1f * d).toInt().coerceAtLeast(1), Palette.Line.toArgb())
                            }
                            setTextColor(Palette.TextHi.toArgb())
                            setHintTextColor(Palette.TextLow.toArgb())
                            hint = "查找…"
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            typeface = Typeface.MONOSPACE
                            isSingleLine = true
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                            setPadding(
                                (8 * resources.displayMetrics.density).toInt(), 0,
                                (8 * resources.displayMetrics.density).toInt(), 0
                            )
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            addTextChangedListener(object : TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                                override fun afterTextChanged(s: Editable?) {
                                    val text = s?.toString() ?: ""
                                    if (text != query) query = text
                                }
                            })
                            setOnEditorActionListener { _, actionId, _ ->
                                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                                    jumpTo(matchIndex + 1)
                                    true
                                } else {
                                    false
                                }
                            }
                            searchEdit = this
                        }
                    },
                    update = { edit ->
                        searchEdit = edit
                        val current = edit.text?.toString() ?: ""
                        if (current != query) {
                            edit.setText(query)
                            edit.setSelection(query.length)
                        }
                    },
                )
                Spacer(Modifier.width(4.dp))
                FlatChip("Aa", selected = caseSensitive, onClick = { caseSensitive = !caseSensitive })
                val count = matches.size / 2
                val countText = when {
                    query.isEmpty() -> ""
                    count == 0 -> "0"
                    else -> "${matchIndex + 1}/$count${if (count >= 2000) "+" else ""}"
                }
                Text(
                    text = countText,
                    color = if (count == 0 && query.isNotEmpty()) Palette.Danger else Palette.TextMid,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 6.dp),
                    maxLines = 1,
                )
                FlatIconButton(IconKind.ArrowUp, "上一个匹配", enabled = count > 0, size = 32.dp, iconSize = 15.dp) {
                    jumpTo(matchIndex - 1)
                }
                FlatIconButton(IconKind.ArrowDown, "下一个匹配", enabled = count > 0, size = 32.dp, iconSize = 15.dp) {
                    jumpTo(matchIndex + 1)
                }
                FlatIconButton(IconKind.Close, "关闭查找", size = 32.dp, iconSize = 15.dp) {
                    closeSearch()
                }
            }
            // replace row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Panel)
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AndroidView(
                    modifier = Modifier.weight(1f).height(36.dp),
                    factory = { ctx ->
                        EditText(ctx).apply {
                            val d = resources.displayMetrics.density
                            background = GradientDrawable().apply {
                                setColor(Palette.Ink.toArgb())
                                cornerRadius = 8f * d
                                setStroke((1f * d).toInt().coerceAtLeast(1), Palette.Line.toArgb())
                            }
                            setTextColor(Palette.TextHi.toArgb())
                            setHintTextColor(Palette.TextLow.toArgb())
                            hint = "替换为…"
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            typeface = Typeface.MONOSPACE
                            isSingleLine = true
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0)
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            addTextChangedListener(object : TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                                override fun afterTextChanged(s: Editable?) {
                                    val text = s?.toString() ?: ""
                                    if (text != replaceText) replaceText = text
                                }
                            })
                            replaceEdit = this
                        }
                    },
                    update = { edit ->
                        replaceEdit = edit
                        val current = edit.text?.toString() ?: ""
                        if (current != replaceText) {
                            edit.setText(replaceText)
                            edit.setSelection(replaceText.length)
                        }
                    },
                )
                Spacer(Modifier.width(6.dp))
                FlatTextButton(
                    text = "替换",
                    onClick = { doReplaceOne() },
                    color = Palette.TextHi,
                    enabled = matches.isNotEmpty(),
                    container = Palette.PanelHi,
                )
                Spacer(Modifier.width(6.dp))
                FlatTextButton(
                    text = "全部替换",
                    onClick = { doReplaceAll() },
                    color = Palette.Accent,
                    enabled = query.isNotEmpty() && matches.isNotEmpty(),
                    filled = true,
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            }
        }

        // ---------------------------------------------------------- editor
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    CodeEditorView(ctx).also { v ->
                        v.listener = listener
                        v.setDocumentPath(tab.path.ifEmpty { tab.title })
                        v.setPathJumpResolver { raw -> state.resolveCodePath(tab.path.ifEmpty { tab.title }, raw) }
                        v.setFontSize(state.editorFontSize)
                        v.setCompletionEnabled(completionOn)
                        v.setAssistEnabled(assistOn)
                        v.setAnnotationsEnabled(rwFile)
                        v.setRwShellStyle(languageId == "rw_shell")
                        v.setDiagnostics(if (diagnosticsOn) diagnostics else emptyList())
                        v.setAnimationSectionLines(if (engineeringMode) animationLines else emptyMap())
                        v.setEditorBackground(bgCustom, bgDim)
                        editorRef.value = v
                    }
                },
                update = { v ->
                    v.listener = listener
                    v.setDocumentPath(tab.path.ifEmpty { tab.title })
                    v.setPathJumpResolver { raw -> state.resolveCodePath(tab.path.ifEmpty { tab.title }, raw) }
                    if (kotlin.math.abs(v.currentFontSize() - state.editorFontSize) > 0.01f) {
                        v.setFontSize(state.editorFontSize)
                    }
                    v.setCompletionEnabled(completionOn)
                    v.setAssistEnabled(assistOn)
                    v.setAnnotationsEnabled(rwFile)
                    v.setRwShellStyle(languageId == "rw_shell")
                    if (v.boundDocId != tab.docId) v.bind(tab.docId)
                    v.setDiagnostics(if (diagnosticsOn) diagnostics else emptyList())
                    v.setAnimationSectionLines(if (engineeringMode) animationLines else emptyMap())
                    v.setEditorBackground(bgCustom, bgDim)
                },
            )
            // 代码检查说明条：点击右下角报错条目后在标签栏下显示最多 3 行「这类报错是什么」。
            // 非模态：只画在代码区顶部、不拦截触摸/不抢焦点/不改编辑器布局，7 秒自动淡出。
            val explainNow = issueExplain
            SideEffect { if (explainNow != null) lastIssueExplain = explainNow }
            androidx.compose.animation.AnimatedVisibility(
                visible = explainNow != null && diagnosticsOn,
                enter = fadeIn(tween(180)) + slideInVertically(tween(220, easing = FastOutSlowInEasing)) { -it / 4 },
                exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 5 },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                val shown = lastIssueExplain ?: explainNow ?: return@AnimatedVisibility
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .softBottomShadow(ShapeMedium, elevation = 8.dp)
                        .clip(ShapeMedium)
                        .background(Palette.PanelHi)
                        .border(1.dp, Palette.Line, ShapeMedium)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        Modifier
                            .padding(top = 4.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Palette.Warning),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(color = Palette.TextHi, fontWeight = FontWeight.SemiBold),
                            ) { append(shown.category) }
                            append("：")
                            append(shown.detail)
                        },
                        color = Palette.TextMid,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            // 代码检查悬浮面板与「待填入」面板二选一：待填入在屏时本面板淡出（140ms），
            // 不再和它挤在右下角；组件保持挂载，切换不会闪一下。
            RwDiagnosticsPanel(
                issues = if (diagnosticsOn) diagnostics else emptyList(),
                visible = diagnosticsOn && !assistOverlay,
                onIssueClick = { issue ->
                    try {
                        val pos = NativeBridge.nativeLineColToPos(tab.docId, issue.line, issue.startCol)
                        editorRef.value?.revealPosition(pos)
                    } catch (e: Exception) {
                        // Ignore stale diagnostics against a closing document.
                    }
                    issueExplain = explainRwIssue(issue)
                    issueExplainKey++
                },
                onIssueFix = { issue -> applyIssueFix(issue) },
                modifier = Modifier.align(Alignment.BottomEnd),
            )
            // 单位预览悬浮窗（INI 文本模式右上角）：单位图像 + 运动帧 + 影子 + 各图像组成。
            val preview = unitPreview
            if (preview != null) {
                val previewTop by animateDpAsState(
                    targetValue = if (explainNow != null) 66.dp else 6.dp,
                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                    label = "unitPreviewTop",
                )
                RwUnitPreviewPanel(
                    data = preview,
                    engineeringActive = engineeringMode,
                    onOpenEngineering = {
                        engineeringMode = true
                        engineeringAnimation = null
                        engineeringDialog = true
                    },
                    onExitEngineering = {
                        engineeringMode = false
                        engineeringDialog = false
                        engineeringAnimation = null
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = previewTop, end = 8.dp)
                        .width(150.dp),
                )
            }
            // TMX 地图：装了 endpix 时在右上角显示「endpix 打开地图」入口。
            if (isTmxFile && endpixInstalled) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 8.dp)
                        .softBottomShadow(ShapeMedium, elevation = 8.dp, strong = true)
                        .clip(ShapeMedium)
                        .background(Palette.PanelHi)
                        .border(1.dp, Palette.Line, ShapeMedium)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.launchEndpixOpenMap(tab.path, tab.title) }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlatIcon(IconKind.Export, Palette.Accent, Modifier.size(12.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "endpix 打开地图",
                        color = Palette.TextHi,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }

        val engPreview = unitPreview
        if (engineeringDialog && engineeringMode && engPreview != null) {
            RwUnitEngineeringDialog(
                data = engPreview,
                initialAnimation = engineeringAnimation,
                onDismiss = { engineeringDialog = false },
                onExit = {
                    engineeringDialog = false
                    engineeringMode = false
                    engineeringAnimation = null
                },
                onSave = { scene -> saveEngineeringChanges(scene) },
            )
        }

        // ------------------------------------------------------ status bar
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Row(
            modifier = Modifier.fillMaxWidth().height(26.dp).background(Palette.Backdrop).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val m = meta
            Row(
                modifier = Modifier.pressable { showLang = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(languageColor(languageId)))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "$languageName · $encoding · $eol · 行 ${(m?.cursorLine ?: 0) + 1}, 列 ${(m?.cursorCol ?: 0) + 1}",
                    color = Palette.TextMid,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "${m?.lineCount ?: 0} 行 · ${m?.charCount ?: 0} 字符",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                maxLines = 1,
            )
        }

        // --------------------------------------------------- accessory bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .background(Palette.Panel)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (meta?.hasSelection == true) {
                // Contextual bar while text is selected: only 「翻译」 stays here —
                // 剪切 / 复制 / 粘贴 / 全选 / 取消 live in the floating bar above the
                // selection (CodeEditorView.drawSelectionBar).
                SelectionAction("翻译", Palette.Cyan) { openSelectedTranslation() }
            } else {
                // Configurable bar (设置 → 快捷功能栏): tap = short binding, long press = long binding.
                val buttons = state.shortcuts
                if (buttons.isEmpty()) {
                    Text(
                        text = "快捷栏为空 · 点击添加",
                        color = Palette.TextLow,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(ShapeSmall)
                            .pressable { showShortcuts = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                } else {
                    buttons.forEach { button ->
                        val longBinding = button.long
                        val onLong: (() -> Unit)? = if (longBinding.isNone) {
                            null
                        } else {
                            val handler: () -> Unit = { runShortcutBinding(longBinding) }
                            handler
                        }
                        val toggleActive: Boolean? = if (button.short.kind == ShortcutBinding.KIND_ACTION) {
                            when (button.short.value) {
                                "rw_completion" -> state.rwCompletionEnabled
                                "rw_assist" -> state.rwAssistEnabled
                                "rw_diagnostics" -> state.rwDiagnosticsEnabled
                                else -> null
                            }
                        } else null
                        ShortcutKey(
                            label = displayLabel(button),
                            active = toggleActive,
                            onClick = { runShortcutBinding(button.short) },
                            onLongClick = onLong,
                        )
                    }
                }
            }
        }
    }

    // ---- simplified folder side drawer (opened by swiping right from the left edge) ----
    AnimatedVisibility(
        visible = drawerOpen,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(150)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { drawerOpen = false },
        )
    }
    AnimatedVisibility(
        visible = drawerOpen,
        modifier = Modifier.align(Alignment.CenterStart),
        enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it },
        exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it },
    ) {
        EditorFileDrawer(
            state = state,
            currentPath = tab.path,
            onClose = { drawerOpen = false },
        )
    }

    // ---- built-in code table quick panel (opened by swiping left from the right edge) ----
    AnimatedVisibility(
        visible = codeTableOpen,
        enter = fadeIn(tween(170)),
        exit = fadeOut(tween(140)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { codeTableOpen = false },
        )
    }
    AnimatedVisibility(
        visible = codeTableOpen,
        modifier = Modifier.align(Alignment.CenterEnd),
        enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it },
        exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it },
    ) {
        CodeTablePanel(onClose = { codeTableOpen = false })
    }
    }

    // ------------------------------------------------------------ dialogs
    if (showMenu) {
        val dirtyCount = state.tabs.count { it.dirty }
        // 精简后的右上角菜单（12 项 → 7 项 + 「更多…」二级页）：
        //   文件：另存为 / 导出…、全部保存
        //   跳转与显示：跳转到行…、字体大小、代码表、快捷功能栏…
        //   更多…：全选、切换语言、模组代码补全、关于 endmce
        // 查找 / 替换 → 顶栏放大镜；翻译 → 选区底栏；剪切 / 复制 / 粘贴 / 全选 / 取消 → 光标上方浮条；
        // 关闭标签 → 标签栏 ✕；切换语言另有状态栏语言行入口；代码表另有右边缘左滑手势。
        FlatGroupMenuDialog(
            title = tab.title,
            groups = listOf(
                MenuGroup(
                    listOf(
                        MenuEntry("另存为 / 导出…", IconKind.Export) {
                            exportDocId = tab.docId
                            exportLauncher.launch(tab.title)
                        },
                        MenuEntry(
                            label = "全部保存",
                            icon = IconKind.Save,
                            trailing = if (dirtyCount > 0) "$dirtyCount 个未保存" else null,
                            enabled = dirtyCount > 0,
                        ) { state.saveAll() },
                    ),
                ),
                MenuGroup(
                    listOf(
                        MenuEntry("跳转到行…", IconKind.GotoLine) { showGoLine = true },
                        MenuEntry("字体大小", IconKind.Font, trailing = String.format(Locale.ROOT, "%.1f sp", state.editorFontSize)) { showFont = true },
                        MenuEntry("代码表", IconKind.FileSheet) { codeTableOpen = true },
                        // 快捷功能栏设置放在 ini 编辑界面右上角菜单里（不再放在文件管理器的设置中）。
                        MenuEntry("快捷功能栏…", IconKind.Settings) { showShortcuts = true },
                        MenuEntry("背景设置…", IconKind.FileImage) { showBgSettings = true },
                    ),
                ),
                MenuGroup(
                    listOf(
                        MenuEntry(
                            label = "补全",
                            icon = IconKind.FileCode,
                            trailing = if (state.rwCompletionEnabled) "开" else "关",
                            trailingAccent = state.rwCompletionEnabled,
                        ) { state.toggleRwCompletion() },
                        MenuEntry(
                            label = "待输入",
                            icon = IconKind.Edit,
                            trailing = if (state.rwAssistEnabled) "开" else "关",
                            trailingAccent = state.rwAssistEnabled,
                        ) { state.toggleRwAssist() },
                        MenuEntry(
                            label = "报错提示",
                            icon = IconKind.Info,
                            trailing = if (state.rwDiagnosticsEnabled) "开" else "关",
                            trailingAccent = state.rwDiagnosticsEnabled,
                        ) { state.toggleRwDiagnostics() },
                    ),
                ),
                MenuGroup(
                    listOf(
                        MenuEntry(
                            label = "更多…",
                            icon = IconKind.More,
                            submenu = listOf(
                                MenuGroup(
                                    listOf(
                                        MenuEntry("全选", IconKind.Check) { editorRef.value?.selectAll() },
                                        MenuEntry("切换语言", IconKind.Language, trailing = languageName) { showLang = true },
                                    ),
                                ),
                                MenuGroup(
                                    listOf(
                                        MenuEntry("关于 endmce", IconKind.Info) { showAbout = true },
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            onDismiss = { showMenu = false },
        )
    }

    val rootLink = rootLinkMenu
    if (rootLink != null) {
        val rawLink = rootLink.first
        val relative = rootLink.second
        val resolvedInfo = remember(rawLink, relative, tab.path) {
            state.resolveCodePathInfo(tab.path, rawLink)
        }
        PathJumpDialog(
            rawLink = rawLink,
            info = resolvedInfo,
            state = state,
            onDismiss = { rootLinkMenu = null },
            onJump = { rp ->
                rootLinkMenu = null
                val target = File(rp)
                if (state.isDirectoryPath(rp)) {
                    state.selectDir(target)
                    state.screen = "browser"
                } else {
                    state.openFile(target)
                }
            },
        )
    }

    val regenCalc = regenCalcInfo
    if (regenCalc != null) {
        RwRegenCalcDialog(
            info = regenCalc,
            onDismiss = { regenCalcInfo = null },
            onApply = { value ->
                regenCalcInfo = null
                val filled = editorRef.value?.fillAssistValue(value) == true
                if (!filled) state.toast("没有可填入的字段")
            },
        )
    }

    if (showGoLine) {
        val maxLine = meta?.lineCount ?: 1
        FlatInputDialog(
            title = "跳转到行",
            hint = "行号 1 – $maxLine",
            confirmLabel = "跳转",
            onDismiss = { showGoLine = false },
        ) { input ->
            showGoLine = false
            val n = input.trim().toIntOrNull()
            if (n == null) {
                state.toast("请输入行号")
            } else {
                val line = (n - 1).coerceIn(0, (maxLine - 1).coerceAtLeast(0))
                try {
                    val pos = NativeBridge.nativeLineColToPos(tab.docId, line, 0)
                    editorRef.value?.revealPosition(pos)
                } catch (e: Exception) {
                    state.toast(e.message ?: "跳转失败")
                }
            }
        }
    }

    if (showFont) {
        FontSizeDialog(
            sizeSp = state.editorFontSize,
            onChange = { state.updateEditorFontSize(it) },
            onDismiss = { showFont = false },
        )
    }

    if (showLang) {
        LanguageDialog(
            languages = languages,
            current = languageId,
            onPick = { id ->
                showLang = false
                try {
                    NativeBridge.nativeSetLanguage(tab.docId, id)
                    refreshDocInfo()
                    editorRef.value?.onLanguageChanged()
                    state.toast("语言：$languageName")
                } catch (e: Exception) {
                    state.toast(e.message ?: "切换语言失败")
                }
            },
            onDismiss = { showLang = false },
        )
    }

    // 长按标签 → 「标签信息」面板（路径 / 语言 / 状态 / 行数 / 字符数 / 大小 / 修改时间）。
    val infoIndex = tabInfoIndex
    if (infoIndex != null) {
        val infoTab = state.tabs.getOrNull(infoIndex)
        if (infoTab == null) {
            LaunchedEffect(infoIndex) { tabInfoIndex = null }
        } else {
            TabInfoDialog(
                tab = infoTab,
                isActive = infoIndex == state.activeTab,
                onDismiss = { tabInfoIndex = null },
                onCopyPath = { path ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("path", path))
                    state.toast("已复制路径")
                },
                onSwitch = {
                    tabInfoIndex = null
                    state.activeTab = infoIndex
                },
                onClose = {
                    tabInfoIndex = null
                    if (infoTab.dirty) closeRequestIndex = infoIndex else state.closeTab(infoIndex)
                },
            )
        }
    }

    val closingIndex = closeRequestIndex
    if (closingIndex != null) {
        val closingTab = state.tabs.getOrNull(closingIndex)
        if (closingTab == null) {
            LaunchedEffect(closingIndex) { closeRequestIndex = null }
        } else {
            FlatConfirmDialog(
                title = "关闭标签",
                message = "「${closingTab.title}」有未保存的修改，关闭将丢失这些修改。",
                confirmLabel = "放弃并关闭",
                danger = true,
                onDismiss = { closeRequestIndex = null },
            ) {
                closeRequestIndex = null
                state.closeTab(closingIndex, force = true)
            }
        }
    }

    if (showAbout) {
        AboutDialog(coreVersion = state.coreVersion, onDismiss = { showAbout = false })
    }

    if (showShortcuts) {
        ShortcutSettingsDialog(state = state, onDismiss = { showShortcuts = false })
    }

    if (showBgSettings) {
        BackgroundSettingsDialog(state = state, onDismiss = { showBgSettings = false })
    }

    val translation = translateSource
    if (translation != null) {
        TranslateDialog(
            source = translation,
            onDismiss = { translateSource = null },
            onReplace = { translated ->
                val ok = editorRef.value?.replaceSelectionWith(translated) == true
                translateSource = null
                if (ok) state.toast("已替换为译文")
            },
        )
    }

    // INI color code HSV palette: drag previews live in the code literal, confirm writes once.
    val colorTarget = colorEditTarget
    SideEffect { if (colorTarget != null) lastColorEditTarget = colorTarget }
    androidx.compose.animation.AnimatedVisibility(
        visible = colorTarget != null,
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(160)),
    ) {
        val t = colorTarget ?: lastColorEditTarget
        if (t != null) {
            LightHsvDialog(
                initial = colorEditColor[0],
                onColor = { c ->
                    colorEditColor[0] = c
                    editorRef.value?.setColorPreview(
                        t.start, t.end, c, RwColorCode.formatLiteral(c, t.keepAlpha),
                    )
                },
                onConfirm = { c ->
                    editorRef.value?.clearColorPreview()
                    val text = RwColorCode.formatLiteral(c, t.keepAlpha)
                    if (text != t.literal && t.docId == tab.docId) {
                        try {
                            NativeBridge.nativeReplace(t.docId, t.start, t.end, text)
                            editorRef.value?.refreshNow()
                        } catch (e: Exception) {
                            state.toast(e.message ?: "颜色修改失败")
                        }
                    }
                    colorEditTarget = null
                },
                onCancel = {
                    editorRef.value?.clearColorPreview()
                    colorEditTarget = null
                },
            )
        }
    }
}

private data class RwEditorValidation(
    val issues: List<RwIssue>,
    val doc: RwDocIndex?,
    val preview: RwUnitPreviewData?,
    val animationLines: Map<Int, String> = emptyMap(),
)

/** 0-based line -> animation name for [animation_*] sections and [graphics] animation_* keys. */
private fun buildAnimationSectionLines(text: String): Map<Int, String> {
    val out = LinkedHashMap<Int, String>()
    var curSection = ""
    var curAnim: String? = null
    var lineNo = 0
    for (raw in text.split('\n')) {
        val trimmed = raw.removeSuffix("\r").trim()
        if (trimmed.startsWith("[") && trimmed.contains("]")) {
            val inner = trimmed.substringAfter("[").substringBefore("]").trim()
            curSection = inner.lowercase(Locale.ROOT)
            curAnim = if (curSection.startsWith("animation_") && curSection.length > 10) inner.substring(10) else null
            if (curAnim != null) out[lineNo] = curAnim
        } else if (curAnim != null) {
            out[lineNo] = curAnim
        } else if (curSection == "graphics") {
            val sep = trimmed.indexOfFirst { it == ':' || it == '=' }
            if (sep > 0) {
                val k = trimmed.substring(0, sep).trim().lowercase(Locale.ROOT)
                if (k.startsWith("animation_")) {
                    val rest = k.removePrefix("animation_")
                    val name = when {
                        rest.startsWith("moving") -> "moving"
                        rest.startsWith("idle") -> "idle"
                        rest.startsWith("attack") -> "attack"
                        else -> rest.substringBefore("_")
                    }
                    if (name.isNotEmpty()) out[lineNo] = name
                }
            }
        }
        lineNo++
    }
    return out
}

private data class RwColorEditTarget(
    val docId: Long,
    val start: Int,
    val end: Int,
    val literal: String,
    val keepAlpha: Boolean,
    val originalArgb: Int,
)

@Composable
private fun SelectionAction(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(32.dp)
            .softBottomShadow(ShapeSmall, elevation = 5.dp)
            .clip(ShapeSmall)
            .background(Palette.PanelHi)
            .pressable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun FontSizeDialog(sizeSp: Float, onChange: (Float) -> Unit, onDismiss: () -> Unit) {
    FlatDialog(onDismiss) {
        DialogTitle("字体大小")
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            Text(
                text = "fn main() { let x = 42; }",
                color = Palette.TextHi,
                fontSize = sizeSp.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FontStepButton("A−", enabled = sizeSp > 4f) { onChange((sizeSp - 1f).coerceAtLeast(4f)) }
            Spacer(Modifier.weight(1f))
            Text(
                text = String.format(Locale.ROOT, "%.1f sp", sizeSp),
                color = Palette.TextHi,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.weight(1f))
            FontStepButton("A+", enabled = sizeSp < 28f) { onChange(sizeSp + 1f) }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FlatTextButton("完成", onDismiss, Palette.Accent, filled = true)
        }
    }
}

@Composable
private fun FontStepButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(Palette.PanelHi)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) Palette.TextHi else Palette.TextLow,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** Rusted Warfare mod files: unit/mod `.ini` and `mod-info.txt`. */
private fun isModCodeFile(name: String): Boolean {
    val base = name.substringAfterLast('/').substringAfterLast('\\').lowercase()
    return base.endsWith(".ini") || base.endsWith(".txt") ||
        base.endsWith(".template") || base == "mod-info.txt"
}
