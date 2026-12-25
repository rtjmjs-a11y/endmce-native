package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.core.ArchiveFs
import com.endmce.app.core.DexClassInfo
import com.endmce.app.core.DexFieldRef
import com.endmce.app.core.DexFileInfo
import com.endmce.app.core.DexMethodRef
import com.endmce.app.core.DexParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private sealed class ClassListEntry {
    data class Pkg(val name: String, val count: Int) : ClassListEntry()
    data class Cls(val info: DexClassInfo) : ClassListEntry()
}

/**
 * MT-style read-only DEX viewer opened from `.apk` archives (`classes.dex`,
 * `classes2.dex`…) or standalone `.dex` files: overview stats, searchable
 * class packages / methods / fields / string pool and class details.
 */
@Composable
fun DexViewerScreen(state: AppState) {
    val path = state.dexSourcePath
    if (path == null) {
        LaunchedEffect(Unit) { state.leaveDex() }
        return
    }
    val displayName = if (ArchiveFs.isVirtual(path)) {
        ArchiveFs.entryOf(path).substringAfterLast('/')
    } else {
        File(path).name
    }
    var loading by remember(path) { mutableStateOf(true) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var dex by remember(path) { mutableStateOf<DexFileInfo?>(null) }
    LaunchedEffect(path) {
        loading = true
        error = null
        dex = null
        val pair: Pair<DexFileInfo?, String?> = withContext(Dispatchers.IO) {
            try {
                val bytes = state.readPathBytes(path)
                    ?: return@withContext Pair(null, "无法读取 DEX 文件")
                Pair(DexParser.parse(bytes), null)
            } catch (t: Throwable) {
                Pair(null, t.message ?: "DEX 解析失败")
            }
        }
        dex = pair.first
        error = pair.second
        loading = false
    }
    Column(Modifier.fillMaxSize().background(Palette.Backdrop)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).background(Palette.Panel)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIconButton(
                icon = IconKind.Back,
                description = "返回",
                tint = Palette.TextHi,
                size = 42.dp,
                iconSize = 18.dp,
                onClick = { state.leaveDex() },
            )
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    color = Palette.TextHi,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val d = dex
                Text(
                    text = if (d != null) {
                        "DEX ${d.version} · ${d.classes.size} 类 · ${d.methods.size} 方法 · ${d.fields.size} 字段 · ${d.strings.size} 字符串"
                    } else {
                        "DEX 查看器 · 只读"
                    },
                    color = Palette.TextLow,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        when {
            loading -> CenterMessage("正在解析 DEX…")
            error != null -> CenterMessage("无法解析 DEX\n${error}", error = true)
            dex != null -> DexBrowser(state, dex!!)
            else -> CenterMessage("无法解析 DEX", error = true)
        }
    }
}

@Composable
private fun CenterMessage(text: String, error: Boolean = false) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = if (error) Palette.DangerSoft else Palette.TextMid,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = if (error) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

@Composable
private fun DexBrowser(state: AppState, dex: DexFileInfo) {
    var tab by remember(dex) { mutableIntStateOf(0) }
    var query by remember(dex) { mutableStateOf("") }
    var applied by remember(dex) { mutableStateOf("") }
    var selectedClass by remember(dex) { mutableStateOf<DexClassInfo?>(null) }
    var expandedPackages by remember(dex) { mutableStateOf(setOf<String>()) }
    LaunchedEffect(query) {
        delay(120)
        applied = query.trim()
    }
    BackHandler(enabled = selectedClass != null) { selectedClass = null }
    val classByDesc = remember(dex) { dex.classes.associateBy { it.descriptor } }
    val lower = applied.lowercase(Locale.ROOT)

    val detail = selectedClass
    if (detail != null) {
        DexClassDetail(detail, onBack = { selectedClass = null })
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DexStatCard("类", dex.classes.size, Modifier.weight(1f))
            DexStatCard("方法", dex.methods.size, Modifier.weight(1f))
            DexStatCard("字段", dex.fields.size, Modifier.weight(1f))
            DexStatCard("字符串", dex.strings.size, Modifier.weight(1f))
        }
        DexSearchBar(query, onChange = { query = it })
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                "类 ${dex.classes.size}",
                "方法 ${dex.methods.size}",
                "字段 ${dex.fields.size}",
                "字符串 ${dex.strings.size}",
            ).forEachIndexed { i, label ->
                val selected = tab == i
                Box(
                    modifier = Modifier.weight(1f)
                        .clip(ShapeSmall)
                        .background(if (selected) Palette.AccentSoft else Color.Transparent)
                        .clickable { tab = i }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) Palette.Accent else Palette.TextMid,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        when (tab) {
            0 -> DexClassesTab(
                dex = dex,
                lower = lower,
                expanded = expandedPackages,
                onTogglePkg = { pkg ->
                    expandedPackages = if (pkg in expandedPackages) expandedPackages - pkg else expandedPackages + pkg
                },
                onOpenClass = { selectedClass = it },
            )
            1 -> DexMethodsTab(dex, lower) { desc ->
                classByDesc[desc]?.let { selectedClass = it }
            }
            2 -> DexFieldsTab(dex, lower) { desc ->
                classByDesc[desc]?.let { selectedClass = it }
            }
            else -> DexStringsTab(state, dex, lower)
        }
    }
}

@Composable
private fun DexStatCard(label: String, value: Int, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(ShapeSmall)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeSmall)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value.toString(),
            color = Palette.TextHi,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
        Text(text = label, color = Palette.TextLow, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun DexSearchBar(query: String, onChange: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(ShapeMedium)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeMedium)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(IconKind.Search, Palette.TextMid, Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                color = Palette.TextHi,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
            ),
            cursorBrush = SolidColor(Palette.Accent),
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "搜索类 / 方法 / 字段 / 字符串",
                            color = Palette.TextLow,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier.size(22.dp).clip(CircleShape).clickable { onChange("") },
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.Close, Palette.TextMid, Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun DexClassesTab(
    dex: DexFileInfo,
    lower: String,
    expanded: Set<String>,
    onTogglePkg: (String) -> Unit,
    onOpenClass: (DexClassInfo) -> Unit,
) {
    if (lower.isNotEmpty()) {
        val filtered = remember(dex, lower) {
            dex.classes.filter {
                it.simpleName.lowercase(Locale.ROOT).contains(lower) ||
                    it.packageName.lowercase(Locale.ROOT).contains(lower) ||
                    it.descriptor.lowercase(Locale.ROOT).contains(lower)
            }.sortedWith(compareBy({ it.packageName.lowercase(Locale.ROOT) }, { it.simpleName.lowercase(Locale.ROOT) }))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (filtered.isEmpty()) item { DexEmptyRow("没有匹配的类") }
            items(filtered, key = { it.descriptor }) { cls ->
                DexClassRow(cls, indented = false, onClick = { onOpenClass(cls) })
            }
        }
        return
    }
    val pkgMap = remember(dex) {
        dex.classes.sortedWith(compareBy({ it.packageName.lowercase(Locale.ROOT) }, { it.simpleName.lowercase(Locale.ROOT) }))
            .groupBy { it.packageName }
    }
    val entries = remember(dex, expanded) {
        val out = ArrayList<ClassListEntry>()
        for (pkg in pkgMap.keys) {
            val list = pkgMap[pkg].orEmpty()
            out.add(ClassListEntry.Pkg(pkg, list.size))
            if (pkg in expanded) {
                for (c in list) out.add(ClassListEntry.Cls(c))
            }
        }
        out
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(
            items = entries,
            key = {
                when (it) {
                    is ClassListEntry.Pkg -> "p:${it.name}"
                    is ClassListEntry.Cls -> "c:${it.info.descriptor}"
                }
            },
        ) { entry ->
            when (entry) {
                is ClassListEntry.Pkg -> {
                    val open = entry.name in expanded
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onTogglePkg(entry.name) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlatIcon(
                            kind = IconKind.ChevronRight,
                            tint = Palette.TextMid,
                            modifier = Modifier.size(11.dp).rotate(if (open) 90f else 0f),
                        )
                        Spacer(Modifier.width(4.dp))
                        FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(13.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = entry.name.ifEmpty { "（默认包）" },
                            color = Palette.TextHi,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = entry.count.toString(),
                            color = Palette.TextLow,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                is ClassListEntry.Cls -> DexClassRow(entry.info, indented = true, onClick = { onOpenClass(entry.info) })
            }
        }
    }
}

@Composable
private fun DexClassRow(info: DexClassInfo, indented: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
            .padding(start = if (indented) 34.dp else 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val badgeChar = when {
            info.access and 0x200 != 0 -> "I"
            info.access and 0x4000 != 0 -> "E"
            info.access and 0x400 != 0 -> "A"
            else -> "C"
        }
        val badgeColor = when (badgeChar) {
            "I" -> Palette.Cyan
            "E" -> Palette.Warning
            "A" -> Palette.Purple
            else -> Palette.Accent
        }
        Box(
            modifier = Modifier.size(22.dp).clip(ShapeSmall)
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, ShapeSmall),
            contentAlignment = Alignment.Center,
        ) {
            Text(badgeChar, color = badgeColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = info.simpleName,
                color = Palette.TextHi,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val flags = DexParser.classAccessFlags(info.access)
            if (flags.isNotEmpty()) {
                Text(
                    text = flags.joinToString(" "),
                    color = Palette.TextLow,
                    fontSize = 8.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = "${info.methods.size}m ${info.fields.size}f",
            color = Palette.TextLow,
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
private fun DexMethodsTab(dex: DexFileInfo, lower: String, onOpenClass: (String) -> Unit) {
    val filtered = remember(dex, lower) {
        if (lower.isEmpty()) dex.methods
        else dex.methods.filter {
            it.name.lowercase(Locale.ROOT).contains(lower) ||
                it.classDesc.lowercase(Locale.ROOT).contains(lower) ||
                DexParser.prettyType(it.returnType).lowercase(Locale.ROOT).contains(lower) ||
                DexParser.methodParams(it).lowercase(Locale.ROOT).contains(lower)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (filtered.isEmpty()) item { DexEmptyRow("没有匹配的方法") }
        itemsIndexed(filtered) { _, m ->
            DexMethodRow(m, onClick = { onOpenClass(m.classDesc) })
        }
    }
}

@Composable
private fun DexMethodRow(m: DexMethodRef, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = DexParser.methodSignature(m),
            color = Palette.TextHi,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val flags = DexParser.methodAccessFlags(m.access)
        val extra = buildString {
            if (m.hasCode) append("寄存器 ${m.registers} · 指令 ${m.insns}")
        }
        val line2 = buildList {
            add(DexParser.prettyClass(m.classDesc))
            if (flags.isNotEmpty()) add(flags.joinToString(" "))
            if (extra.isNotEmpty()) add(extra)
        }.joinToString(" · ")
        Text(
            text = line2,
            color = Palette.TextLow,
            fontSize = 8.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DexFieldsTab(dex: DexFileInfo, lower: String, onOpenClass: (String) -> Unit) {
    val filtered = remember(dex, lower) {
        if (lower.isEmpty()) dex.fields
        else dex.fields.filter {
            it.name.lowercase(Locale.ROOT).contains(lower) ||
                it.classDesc.lowercase(Locale.ROOT).contains(lower) ||
                DexParser.prettyType(it.typeDesc).lowercase(Locale.ROOT).contains(lower)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (filtered.isEmpty()) item { DexEmptyRow("没有匹配的字段") }
        itemsIndexed(filtered) { _, f ->
            DexFieldRow(f, onClick = { onOpenClass(f.classDesc) })
        }
    }
}

@Composable
private fun DexFieldRow(f: DexFieldRef, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = DexParser.fieldSignature(f),
            color = Palette.TextHi,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val flags = DexParser.fieldAccessFlags(f.access)
        Text(
            text = listOf(DexParser.prettyClass(f.classDesc), flags.joinToString(" "))
                .filter { it.isNotEmpty() }
                .joinToString(" · "),
            color = Palette.TextLow,
            fontSize = 8.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DexStringsTab(state: AppState, dex: DexFileInfo, lower: String) {
    val ctx = LocalContext.current
    fun copyString(s: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("dex_string", s))
        state.toast("已复制字符串")
    }
    if (lower.isEmpty()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(dex.strings) { idx, s ->
                DexStringRow(idx, s) { copyString(s) }
            }
        }
    } else {
        val filtered = remember(dex, lower) {
            val out = ArrayList<Pair<Int, String>>()
            for (i in dex.strings.indices) {
                val s = dex.strings[i]
                if (s.lowercase(Locale.ROOT).contains(lower)) out.add(Pair(i, s))
            }
            out
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (filtered.isEmpty()) item { DexEmptyRow("没有匹配的字符串") }
            items(filtered, key = { it.first }) { (idx, s) ->
                DexStringRow(idx, s) { copyString(s) }
            }
        }
    }
}

@Composable
private fun DexStringRow(index: Int, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "#$index",
            color = Palette.TextLow,
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(52.dp),
            maxLines = 1,
        )
        Text(
            text = value,
            color = Palette.TextHi,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DexClassDetail(info: DexClassInfo, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onBack() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIcon(IconKind.ArrowLeft, Palette.Accent, Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("返回类列表", color = Palette.Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp)) {
                    Text(
                        text = DexParser.prettyClass(info.descriptor),
                        color = Palette.TextHi,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = info.descriptor,
                        color = Palette.TextLow,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    val flags = DexParser.classAccessFlags(info.access)
                    if (flags.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (f in flags) DexFlagChip(f, Palette.Accent)
                        }
                    }
                    info.superDesc?.let { sup ->
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = "extends ${DexParser.prettyClass(sup)}",
                            color = Palette.TextMid,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    if (info.interfaces.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "implements " + info.interfaces.joinToString(", ") { DexParser.prettyClass(it) },
                            color = Palette.TextMid,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    info.sourceFile?.let { src ->
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "源文件：$src",
                            color = Palette.TextLow,
                            fontSize = 9.5.sp,
                        )
                    }
                }
            }
            item { DexSectionHeader("字段", info.fields.size) }
            if (info.fields.isEmpty()) {
                item { DexEmptyRow("（无字段）") }
            } else {
                items(info.fields) { f -> DexClassFieldRow(f) }
            }
            item { DexSectionHeader("方法", info.methods.size) }
            if (info.methods.isEmpty()) {
                item { DexEmptyRow("（无方法）") }
            } else {
                items(info.methods) { m -> DexClassMethodRow(m) }
            }
        }
    }
}

@Composable
private fun DexSectionHeader(title: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Palette.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text("$count", color = Palette.TextLow, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Palette.Line))
    }
}

@Composable
private fun DexFlagChip(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 8.5.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .clip(ShapeSmall)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), ShapeSmall)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        maxLines = 1,
    )
}

@Composable
private fun DexClassFieldRow(f: DexFieldRef) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Text(
            text = DexParser.fieldSignature(f),
            color = Palette.TextHi,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val flags = DexParser.fieldAccessFlags(f.access)
        if (flags.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = flags.joinToString(" "),
                color = Palette.TextLow,
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DexClassMethodRow(m: DexMethodRef) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Text(
            text = DexParser.methodSignature(m),
            color = Palette.TextHi,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val flags = DexParser.methodAccessFlags(m.access)
        val meta = buildList {
            if (flags.isNotEmpty()) add(flags.joinToString(" "))
            if (m.hasCode) add("寄存器 ${m.registers} · 指令 ${m.insns}")
        }.joinToString(" · ")
        if (meta.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = meta,
                color = Palette.TextLow,
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DexEmptyRow(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Palette.TextLow, fontSize = 10.5.sp)
    }
}
