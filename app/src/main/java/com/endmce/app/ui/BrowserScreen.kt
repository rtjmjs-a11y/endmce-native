package com.endmce.app.ui

import android.net.Uri
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.endmce.app.AppState
import com.endmce.app.core.PrivilegedFs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Solid popup surface so page content never bleeds through browser overlay panels. */
private val PanelSolid = Color(0xFF262626)

private data class BrowserQuickLink(
    val label: String,
    val url: String,
    val badge: String,
    val color: Color,
)

private val browserQuickLinks = listOf(
    BrowserQuickLink("GitHub", "https://github.com", "G", Palette.Accent),
    BrowserQuickLink("哔哩哔哩", "https://m.bilibili.com", "哔", Color(0xFFFF7BA9)),
    BrowserQuickLink("百度", "https://www.baidu.com", "百", Color(0xFF80BEFF)),
    BrowserQuickLink("知乎", "https://www.zhihu.com", "知", Color(0xFF4FB3FF)),
    BrowserQuickLink("微博", "https://m.weibo.cn", "微", Palette.Warning),
    BrowserQuickLink("淘宝", "https://m.taobao.com", "淘", Color(0xFFFFB26B)),
    BrowserQuickLink("MDN", "https://developer.mozilla.org/zh-CN/", "M", Palette.Cyan),
    BrowserQuickLink("Hacker News", "https://news.ycombinator.com", "H", Palette.Success),
)

private fun displayHost(url: String): String {
    if (url.isBlank()) return "主页"
    return try {
        Uri.parse(url).host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: url
    } catch (_: Throwable) {
        url
    }
}

/**
 * endmce 内置浏览器界面（扁平风格）：
 *  - 顶栏：后退 / 前进 / 地址栏（输入网址或搜索词，回车访问）/ 标签页 / 菜单 + 2dp 加载进度；
 *  - 内容区：常驻 WebView 宿主 + 原生主页（搜索 + 快捷访问）/ 错误页覆盖层；
 *  - 标签面板（最多 5 个，切换 / 关闭 / 新建）与菜单面板（主页 / 刷新 / 新建 / 系统打开 /
 *    搜索引擎 / 电脑版 / 清除浏览数据 / 关闭浏览器）；
 *  - 文件选择桥接（<input type=file>）；返回键优先关闭面板，再由上层处理网页后退/退出。
 */
@Composable
fun BrowserScreen(state: AppState) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var showTabs by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf<FrameLayout?>(null) }
    val scope = rememberCoroutineScope()

    val singlePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        BrowserHub.onFileChooserResult(if (uri != null) listOf(uri) else null)
    }
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        BrowserHub.onFileChooserResult(uris)
    }

    DisposableEffect(Unit) {
        BrowserHub.fileChooserLauncher = { accept, multiple ->
            val act = PrivilegedFs.hostActivity
            val launched = act != null && BrowserHub.launchFileChooser(act, accept, multiple)
            if (!launched) {
                try {
                    if (multiple) multiPicker.launch("*/*") else singlePicker.launch("*/*")
                } catch (_: Throwable) {
                    BrowserHub.cancelFileChooser()
                }
            }
        }
        onDispose {
            BrowserHub.fileChooserLauncher = null
            // 注意：不要在页面销毁时取消待处理的文件选择回调——系统可能因“不保留活动”
            // 销毁并重建 Activity，选择结果要通过 MainActivity.onActivityResult 回传给原回调。
            host?.let { BrowserHub.releaseHost(it) }
        }
    }

    fun closePanels() {
        showTabs = false
        showMenu = false
    }

    fun hideInput() {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
    }

    fun toggleTabs() {
        hideInput()
        showMenu = false
        showTabs = !showTabs
    }

    fun toggleMenu() {
        hideInput()
        showTabs = false
        showMenu = !showMenu
    }

    fun openQuery(q: String) {
        hideInput()
        closePanels()
        BrowserHub.navigate(q)
        // 某些输入法/硬件回车在 IME 回调里不会立即释放焦点，下一帧再强制失焦一次。
        scope.launch {
            delay(60)
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }

    // 页面地址或当前标签变化时自动收起面板（例如地址栏提交、新标签、切换标签）。
    LaunchedEffect(BrowserHub.activeId, BrowserHub.url, BrowserHub.isHome) {
        showTabs = false
        showMenu = false
    }

    // 面板打开时拦截返回键，优先收起面板而不是退出浏览器/网页后退。
    BackHandler(enabled = showTabs || showMenu) { closePanels() }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        BrowserTopBar(
            modifier = Modifier.align(Alignment.TopCenter),
            showTabs = showTabs,
            showMenu = showMenu,
            onToggleTabs = { toggleTabs() },
            onToggleMenu = { toggleMenu() },
            onSubmit = { q -> openQuery(q) },
        )

        Box(Modifier.fillMaxSize().padding(top = 54.dp)) {
            AndroidView(
                factory = { ctx ->
                    BrowserHub.obtainHost(ctx).also { host = it }
                },
                modifier = Modifier.fillMaxSize(),
            )

            if (BrowserHub.isHome && BrowserHub.error.isEmpty()) {
                BrowserHome(
                    onOpen = { q -> openQuery(q) },
                    onEngineChanged = { i ->
                        BrowserHub.setSearchEngine(i)
                        state.toast("搜索引擎：${BrowserHub.searchEngines.getOrElse(i) { "Bing" }}")
                    },
                )
            }

            if (!BrowserHub.isHome && BrowserHub.error.isNotEmpty()) {
                BrowserError(
                    onRetry = { BrowserHub.retry() },
                    onHome = {
                        hideInput()
                        BrowserHub.goHome()
                    },
                    onExternal = { BrowserHub.openExternal() },
                )
            }

            // 点击空白区域收起面板
            AnimatedVisibility(
                visible = showTabs || showMenu,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.matchParentSize(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0x73000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { closePanels() },
                )
            }

            AnimatedVisibility(
                visible = showTabs,
                enter = fadeIn(tween(140)) + slideInVertically(tween(180)) { -it / 6 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { -it / 8 },
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                BrowserTabsPanel(
                    modifier = Modifier.padding(top = 8.dp, end = 10.dp),
                    onDismiss = { closePanels() },
                )
            }

            AnimatedVisibility(
                visible = showMenu,
                enter = fadeIn(tween(140)) + slideInVertically(tween(180)) { -it / 6 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { -it / 8 },
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                BrowserMenuPanel(
                    modifier = Modifier.padding(top = 8.dp, end = 10.dp),
                    onDismiss = { closePanels() },
                    onRequestClear = {
                        closePanels()
                        confirmClear = true
                    },
                    onCloseBrowser = {
                        closePanels()
                        hideInput()
                        state.leaveBrowser()
                    },
                )
            }
        }
    }

    if (confirmClear) {
        FlatConfirmDialog(
            title = "清除浏览数据",
            message = "将清除缓存、Cookie、表单数据与本地存储，已打开的标签页会重新加载。",
            confirmLabel = "清除",
            danger = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                BrowserHub.clearBrowsingData()
            },
        )
    }
}

@Composable
private fun BrowserTopBar(
    modifier: Modifier = Modifier,
    showTabs: Boolean,
    showMenu: Boolean,
    onToggleTabs: () -> Unit,
    onToggleMenu: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .drawBehind {
                drawLine(
                    color = Palette.Line,
                    start = Offset(0f, size.height),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BrowserIconAction(
                icon = IconKind.Back,
                description = "后退",
                enabled = BrowserHub.canBack,
                size = 36.dp,
                iconSize = 19.dp,
                onClick = { BrowserHub.goBack() },
            )
            BrowserIconAction(
                icon = IconKind.ArrowRight,
                description = "前进",
                enabled = BrowserHub.canForward,
                size = 36.dp,
                iconSize = 19.dp,
                onClick = { BrowserHub.goForward() },
            )
            BrowserAddressBar(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                onSubmit = onSubmit,
            )
            Box(contentAlignment = Alignment.Center) {
                BrowserIconAction(
                    icon = IconKind.Tabs,
                    description = "标签页",
                    active = showTabs,
                    size = 36.dp,
                    iconSize = 19.dp,
                    onClick = onToggleTabs,
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 2.dp)
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(if (showTabs) Palette.Accent else Palette.PanelActive),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = BrowserHub.tabs.size.toString(),
                        color = if (showTabs) Palette.Ink else Palette.TextMid,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 9.sp,
                        maxLines = 1,
                    )
                }
            }
            BrowserIconAction(
                icon = IconKind.Menu,
                description = "浏览器菜单",
                active = showMenu,
                size = 36.dp,
                iconSize = 19.dp,
                onClick = onToggleMenu,
            )
        }
        val progress by animateFloatAsState(
            targetValue = if (BrowserHub.loading) BrowserHub.progress.coerceIn(4, 100) / 100f else 0f,
            animationSpec = tween(180),
            label = "browserProgress",
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(ShapeSmall)
                .background(if (progress > 0.001f) Palette.PanelActive else Palette.Panel),
        ) {
            if (progress > 0.001f) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(ShapeSmall)
                        .background(Palette.Accent),
                )
            }
        }
    }
}

@Composable
private fun BrowserIconAction(
    icon: IconKind,
    description: String,
    enabled: Boolean = true,
    active: Boolean = false,
    tint: Color = Palette.TextHi,
    size: Dp = 36.dp,
    iconSize: Dp = 19.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(ShapeMedium)
            .background(if (active) Palette.AccentSoft else Color.Transparent)
            .pressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        FlatIcon(
            kind = icon,
            tint = if (enabled) tint else Palette.TextLow.copy(alpha = 0.35f),
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun BrowserAddressBar(
    modifier: Modifier = Modifier,
    onSubmit: (String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var focused by remember { mutableStateOf(false) }
    var selectAllPending by remember { mutableStateOf(false) }
    var focusText by remember { mutableStateOf("") }

    LaunchedEffect(BrowserHub.url, BrowserHub.isHome, BrowserHub.activeId, focused) {
        if (!focused) {
            val shown = if (BrowserHub.isHome) "" else BrowserHub.url
            if (value.text != shown || value.selection != TextRange(0)) {
                value = TextFieldValue(shown, TextRange(0))
            }
        }
    }

    fun submit() {
        val q = value.text.trim()
        if (q.isEmpty()) return
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onSubmit(q)
    }

    val isHome = BrowserHub.isHome
    val secure = BrowserHub.secure
    val loading = BrowserHub.loading
    val desktop = BrowserHub.desktopMode

    Box(
        modifier = modifier
            .height(40.dp)
            .softBottomShadow(ShapeLarge, elevation = 5.dp)
            .clip(ShapeLarge)
            .background(Palette.PanelHi)
            .border(1.dp, if (focused) Palette.LineStrong else Palette.Line, ShapeLarge)
            .padding(start = 10.dp, end = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FlatIcon(
                kind = when {
                    isHome -> IconKind.Search
                    secure -> IconKind.Shield
                    else -> IconKind.Globe
                },
                tint = when {
                    secure -> Palette.Success
                    else -> Palette.TextLow
                },
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = value,
                    onValueChange = { nv ->
                        if (selectAllPending) {
                            selectAllPending = false
                            value = if (
                                nv.text == focusText && focusText.isNotEmpty() && nv.selection.collapsed
                            ) {
                                nv.copy(selection = TextRange(0, focusText.length))
                            } else {
                                nv
                            }
                        } else {
                            value = nv
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = Palette.TextHi,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    cursorBrush = SolidColor(Palette.Accent),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Go,
                        keyboardType = KeyboardType.Text,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = { submit() },
                        onDone = { submit() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { st ->
                            if (st.isFocused) {
                                focused = true
                                focusText = value.text
                                selectAllPending = value.text.isNotEmpty()
                                value = value.copy(selection = TextRange(0, value.text.length))
                            } else if (focused) {
                                focused = false
                                selectAllPending = false
                                val shown = if (BrowserHub.isHome) "" else BrowserHub.url
                                value = TextFieldValue(shown, TextRange(0))
                            }
                        },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (value.text.isEmpty()) {
                                Text(
                                    text = if (isHome) "搜索或输入网址" else "输入网址",
                                    color = Palette.TextLow,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            if (desktop) {
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier
                        .clip(ShapeSmall)
                        .background(Palette.AccentSoft)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "桌面",
                        color = Palette.Accent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            when {
                focused -> BrowserIconAction(
                    icon = IconKind.Close,
                    description = "清空输入",
                    enabled = value.text.isNotEmpty(),
                    tint = Palette.TextMid,
                    size = 30.dp,
                    iconSize = 15.dp,
                ) {
                    value = TextFieldValue("")
                    selectAllPending = false
                }
                loading -> BrowserIconAction(
                    icon = IconKind.Stop,
                    description = "停止",
                    tint = Palette.TextMid,
                    size = 30.dp,
                    iconSize = 15.dp,
                ) { BrowserHub.stop() }
                !isHome -> BrowserIconAction(
                    icon = IconKind.Refresh,
                    description = "刷新",
                    tint = Palette.TextMid,
                    size = 30.dp,
                    iconSize = 15.dp,
                ) { BrowserHub.reload() }
                else -> Spacer(Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun BrowserHome(
    onOpen: (String) -> Unit,
    onEngineChanged: (Int) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf(TextFieldValue("")) }
    val engineName = BrowserHub.searchEngines.getOrElse(BrowserHub.engine) { "Bing" }

    fun submit() {
        val q = query.text.trim()
        if (q.isEmpty()) return
        query = TextFieldValue("")
        focusManager.clearFocus()
        keyboard?.hide()
        onOpen(q)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Ink)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .softBottomShadow(ShapeLarge, elevation = 8.dp, strong = true)
                    .clip(ShapeLarge)
                    .background(Palette.AccentSoft),
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.Globe, Palette.Accent, Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = "endmce 浏览器",
                    color = Palette.TextHi,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "高性能内核 · 扁平原生界面 · 多标签",
                    color = Palette.TextLow,
                    fontSize = 11.5.sp,
                )
            }
        }

        Spacer(Modifier.height(22.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softBottomShadow(ShapeLarge, elevation = 12.dp, strong = true)
                .clip(ShapeLarge)
                .background(Palette.PanelHi)
                .border(1.dp, Palette.Line, ShapeLarge)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlatIcon(IconKind.Search, Palette.TextMid, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).height(40.dp), contentAlignment = Alignment.CenterStart) {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Palette.TextHi, fontSize = 14.sp),
                        cursorBrush = SolidColor(Palette.Accent),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search,
                            keyboardType = KeyboardType.Text,
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = { submit() },
                            onGo = { submit() },
                            onDone = { submit() },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.text.isEmpty()) {
                                    Text(
                                        text = "使用 $engineName 搜索或输入网址",
                                        color = Palette.TextLow,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                FlatChip(
                    text = engineName,
                    mono = false,
                    onClick = { onEngineChanged((BrowserHub.engine + 1) % BrowserHub.searchEngines.size) },
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        Text(
            text = "快捷访问",
            color = Palette.TextLow,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 0.6.sp,
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            browserQuickLinks.chunked(4).forEach { rowLinks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowLinks.forEach { link ->
                        QuickTile(
                            link = link,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onOpen(link.url)
                            },
                        )
                    }
                    repeat(4 - rowLinks.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ShapeLarge)
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, ShapeLarge)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            HomeHintRow(IconKind.Tabs, "最多保留 ${BrowserHub.MAX_TABS} 个标签页，后台标签自动暂停渲染")
            HomeHintRow(IconKind.Desktop, "右上菜单可切换电脑版网站、搜索引擎与清除浏览数据")
            HomeHintRow(IconKind.Download, "网页文件下载保存在系统 Download 目录")
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun QuickTile(
    link: BrowserQuickLink,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(78.dp)
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(Palette.PanelHi)
            .border(1.dp, Palette.Line, ShapeMedium)
            .pressable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        TypeBadge(label = link.badge, color = link.color, size = 34.dp, textSize = 15)
        Spacer(Modifier.height(7.dp))
        Text(
            text = link.label,
            color = Palette.TextMid,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeHintRow(icon: IconKind, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FlatIcon(icon, Palette.TextLow, Modifier.size(14.dp))
        Spacer(Modifier.width(9.dp))
        Text(text = text, color = Palette.TextLow, fontSize = 11.5.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun BrowserError(
    onRetry: () -> Unit,
    onHome: () -> Unit,
    onExternal: () -> Unit,
) {
    val external = BrowserHub.failedUrl.isNotBlank() || BrowserHub.url.isNotBlank()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Ink)
            .padding(horizontal = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .softBottomShadow(ShapeLarge, elevation = 10.dp, strong = true)
                .clip(ShapeLarge)
                .background(Palette.DangerSoft),
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(IconKind.Globe, Palette.Danger, Modifier.size(28.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "无法访问此网站",
            color = Palette.TextHi,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = BrowserHub.error.ifBlank { "网络连接失败" },
            color = Palette.TextMid,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp,
        )
        val failed = BrowserHub.failedUrl.ifBlank { BrowserHub.url }
        if (failed.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = failed,
                color = Palette.TextLow,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(22.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton(text = "重试", onClick = onRetry, color = Palette.Accent, filled = true)
            FlatTextButton(text = "主页", onClick = onHome, color = Palette.TextHi, container = Palette.PanelHi)
            FlatTextButton(
                text = "系统浏览器",
                onClick = onExternal,
                color = Palette.TextHi,
                enabled = external,
                container = Palette.PanelHi,
            )
        }
    }
}

@Composable
private fun PanelDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .height(1.dp)
            .background(Palette.Line),
    )
}

@Composable
private fun BrowserTabsPanel(
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
) {
    val tabs = BrowserHub.tabs
    Column(
        modifier = modifier
            .width(312.dp)
            .softBottomShadow(ShapeLarge, elevation = 16.dp, strong = true)
            .clip(ShapeLarge)
            .background(PanelSolid)
            .border(1.dp, Palette.LineStrong, ShapeLarge)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIcon(IconKind.Tabs, Palette.TextMid, Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "标签页",
                color = Palette.TextHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${tabs.size}/${BrowserHub.MAX_TABS}",
                color = Palette.TextLow,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.weight(1f))
            FlatChip(
                text = "新建",
                mono = false,
                enabled = tabs.size < BrowserHub.MAX_TABS,
                onClick = {
                    if (BrowserHub.newTab()) onDismiss()
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEachIndexed { index, tab ->
                val active = tab.id == BrowserHub.activeId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeMedium)
                        .background(if (active) Palette.AccentSoft else Color.Transparent)
                        .pressable {
                            BrowserHub.selectTab(index)
                            onDismiss()
                        }
                        .padding(start = 8.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBadge(
                        icon = when {
                            tab.isHome -> IconKind.Home
                            tab.desktop -> IconKind.Desktop
                            else -> IconKind.Globe
                        },
                        color = if (active) Palette.Accent else Palette.TextMid,
                        size = 28.dp,
                        iconSize = 15.dp,
                    )
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = tab.title.ifBlank { "新标签" },
                            color = if (active) Palette.TextHi else Palette.TextMid,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = if (tab.isHome) "主页" else displayHost(tab.url),
                            color = Palette.TextLow,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BrowserIconAction(
                        icon = IconKind.Close,
                        description = "关闭标签",
                        tint = Palette.TextMid,
                        size = 30.dp,
                        iconSize = 14.dp,
                        onClick = { BrowserHub.closeTab(index) },
                    )
                }
            }
        }
        if (tabs.size >= BrowserHub.MAX_TABS) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "已达上限，请先关闭一个标签",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
            )
        }
    }
}

@Composable
private fun BrowserMenuRow(
    icon: IconKind,
    label: String,
    enabled: Boolean = true,
    danger: Boolean = false,
    trailing: String? = null,
    trailingAccent: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ShapeSmall)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(
            kind = icon,
            tint = when {
                danger -> Palette.Danger
                enabled -> Palette.TextMid
                else -> Palette.TextLow.copy(alpha = 0.5f)
            },
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            color = when {
                danger -> Palette.Danger
                enabled -> Palette.TextHi
                else -> Palette.TextLow.copy(alpha = 0.6f)
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(
                text = trailing,
                color = if (trailingAccent) Palette.Accent else Palette.TextMid,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BrowserMenuPanel(
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    onRequestClear: () -> Unit,
    onCloseBrowser: () -> Unit,
) {
    Column(
        modifier = modifier
            .width(284.dp)
            .softBottomShadow(ShapeLarge, elevation = 16.dp, strong = true)
            .clip(ShapeLarge)
            .background(PanelSolid)
            .border(1.dp, Palette.LineStrong, ShapeLarge)
            .padding(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(IconKind.Globe, Palette.Accent, size = 28.dp, iconSize = 15.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "浏览器",
                    color = Palette.TextHi,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = BrowserHub.title.ifBlank { "endmce 内置浏览器" },
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        PanelDivider()
        BrowserMenuRow(
            icon = IconKind.Home,
            label = "主页",
            enabled = !BrowserHub.isHome,
            onClick = {
                onDismiss()
                BrowserHub.goHome()
            },
        )
        if (BrowserHub.loading) {
            BrowserMenuRow(
                icon = IconKind.Stop,
                label = "停止加载",
                onClick = {
                    onDismiss()
                    BrowserHub.stop()
                },
            )
        } else {
            BrowserMenuRow(
                icon = IconKind.Refresh,
                label = "刷新",
                enabled = !BrowserHub.isHome,
                onClick = {
                    onDismiss()
                    BrowserHub.reload()
                },
            )
        }
        BrowserMenuRow(
            icon = IconKind.Plus,
            label = "新建标签",
            enabled = BrowserHub.tabs.size < BrowserHub.MAX_TABS,
            onClick = {
                if (BrowserHub.newTab()) onDismiss()
            },
        )
        val canExternal = (BrowserHub.error.isNotEmpty() || !BrowserHub.isHome) &&
            (BrowserHub.failedUrl.isNotBlank() || BrowserHub.url.isNotBlank())
        BrowserMenuRow(
            icon = IconKind.Share,
            label = "在系统浏览器打开",
            enabled = canExternal,
            onClick = {
                onDismiss()
                BrowserHub.openExternal()
            },
        )
        PanelDivider()
        Text(
            text = "搜索引擎",
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 6.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BrowserHub.searchEngines.forEachIndexed { i, name ->
                FlatChip(
                    text = name,
                    selected = BrowserHub.engine == i,
                    mono = false,
                    onClick = { BrowserHub.setSearchEngine(i) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        PanelDivider()
        BrowserMenuRow(
            icon = IconKind.Desktop,
            label = "电脑版网站",
            trailing = if (BrowserHub.desktopMode) "开" else "关",
            trailingAccent = BrowserHub.desktopMode,
            onClick = {
                onDismiss()
                BrowserHub.toggleDesktop()
            },
        )
        PanelDivider()
        BrowserMenuRow(
            icon = IconKind.Trash,
            label = "清除浏览数据",
            danger = true,
            onClick = onRequestClear,
        )
        BrowserMenuRow(
            icon = IconKind.Close,
            label = "关闭浏览器",
            danger = true,
            onClick = onCloseBrowser,
        )
    }
}
