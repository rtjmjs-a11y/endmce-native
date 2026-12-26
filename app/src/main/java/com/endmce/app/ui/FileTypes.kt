package com.endmce.app.ui

import androidx.compose.ui.graphics.Color
import java.util.Locale

data class FileTypeInfo(val label: String, val color: Color, val icon: IconKind)

// File-type accents drawn from ZCode's terminal / trajectory palette.
private val Blue = Color(0xFFE6E6E6)
private val LightBlue = Color(0xFFC8C8C8)
private val Green = Color(0xFF46BF72)
private val LightGreen = Color(0xFF87D9A4)
private val Orange = Color(0xFFFF8A30)
private val Yellow = Color(0xFFFFB26B)
private val Gold = Color(0xFFFFD166)
private val SoftRed = Color(0xFFFF7B7B)
private val Pink = Color(0xFFF78FB3)
private val Violet = Color(0xFFA888F2)
private val Cyan = Color(0xFF42C8C8)
private val Grey = Color(0xFFADADAD)
private val DimGrey = Color(0xFF8A8A8A)

/** Flat icon + colour for any file name (used by file tree, bookmarks, media header). */
fun fileTypeInfo(name: String): FileTypeInfo {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        // ---- source code ----
        "rs" -> FileTypeInfo("RS", Orange, IconKind.FileCode)
        "kt", "kts" -> FileTypeInfo("KT", Violet, IconKind.FileCode)
        "java" -> FileTypeInfo("JA", SoftRed, IconKind.FileCode)
        "js", "mjs", "cjs", "jsx" -> FileTypeInfo("JS", Gold, IconKind.FileCode)
        "ts", "tsx", "mts", "cts" -> FileTypeInfo("TS", Blue, IconKind.FileCode)
        "json", "jsonc", "json5" -> FileTypeInfo("{}", Yellow, IconKind.FileBraces)
        "py", "pyw", "pyi" -> FileTypeInfo("PY", Cyan, IconKind.FileCode)
        "md", "markdown", "mdx" -> FileTypeInfo("MD", Green, IconKind.FileMarkdown)
        "html", "htm", "vue", "svelte" -> FileTypeInfo("<>", SoftRed, IconKind.FileCode)
        "xml", "svg", "plist", "xhtml" -> FileTypeInfo("XML", Pink, IconKind.FileCode)
        "sh", "bash", "zsh" -> FileTypeInfo("SH", LightGreen, IconKind.FileTerminal)
        "c", "h" -> FileTypeInfo("C", LightBlue, IconKind.FileCode)
        "cpp", "cc", "cxx", "hpp", "hh", "hxx", "ino" -> FileTypeInfo("C++", Blue, IconKind.FileCode)
        "cs" -> FileTypeInfo("C#", Violet, IconKind.FileCode)
        "go" -> FileTypeInfo("GO", Cyan, IconKind.FileCode)
        "toml" -> FileTypeInfo("TM", Yellow, IconKind.FileConfig)
        "yaml", "yml" -> FileTypeInfo("YM", Gold, IconKind.FileConfig)
        "css", "scss", "less" -> FileTypeInfo("CSS", LightBlue, IconKind.FileCode)
        "lua" -> FileTypeInfo("LUA", Blue, IconKind.FileCode)
        "php" -> FileTypeInfo("PHP", Violet, IconKind.FileCode)
        "rb" -> FileTypeInfo("RB", SoftRed, IconKind.FileCode)
        "swift" -> FileTypeInfo("SW", Orange, IconKind.FileCode)
        "dart" -> FileTypeInfo("DART", Green, IconKind.FileCode)
        "sql" -> FileTypeInfo("SQL", Yellow, IconKind.FileSheet)
        // ---- plain text / configuration ----
        "ini", "conf", "cfg", "properties" -> FileTypeInfo("CFG", Grey, IconKind.FileConfig)
        "log", "txt", "text" -> FileTypeInfo("TXT", Grey, IconKind.FileText)
        "csv", "tsv" -> FileTypeInfo("CSV", Green, IconKind.FileSheet)
        // ---- images / media / archives / docs ----
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "ico", "tif", "tiff" ->
            FileTypeInfo("IMG", Pink, IconKind.FileImage)
        "mp4", "mkv", "mov", "avi", "webm", "3gp", "flv", "m4v", "mpg", "mpeg" ->
            FileTypeInfo("VID", Violet, IconKind.FileVideo)
        "mp3", "flac", "wav", "m4a", "ogg", "aac", "ape", "opus", "mid", "midi", "amr" ->
            FileTypeInfo("AUD", LightGreen, IconKind.FileAudio)
        "tmx" -> FileTypeInfo("TMX", Gold, IconKind.FileConfig)
        "tsx" -> FileTypeInfo("TSX", Cyan, IconKind.FileConfig)
        "apk", "apks", "xapk", "aab" -> FileTypeInfo("APK", Cyan, IconKind.FileApk)
        "zip", "rar", "7z", "tar", "gz", "xz", "bz2", "jar" -> FileTypeInfo("ZIP", Yellow, IconKind.FileArchive)
        "pdf" -> FileTypeInfo("PDF", SoftRed, IconKind.FileDoc)
        "doc", "docx" -> FileTypeInfo("DOC", Blue, IconKind.FileDoc)
        "xls", "xlsx" -> FileTypeInfo("XLS", Green, IconKind.FileSheet)
        "ppt", "pptx" -> FileTypeInfo("PPT", Orange, IconKind.FileSlides)
        "dex", "so", "bin", "img", "iso", "db", "sqlite" -> FileTypeInfo("BIN", DimGrey, IconKind.FileBinary)
        else -> FileTypeInfo("?", DimGrey, IconKind.FileUnknown)
    }
}

/** Colour used for the language dot on editor tabs and the status bar. */
fun languageColor(langId: String): Color = when (langId) {
    "rust" -> Orange
    "kotlin" -> Violet
    "java" -> SoftRed
    "javascript" -> Gold
    "typescript" -> Blue
    "json" -> Yellow
    "python" -> Cyan
    "markdown" -> Green
    "html" -> SoftRed
    "xml" -> Pink
    "shell" -> LightGreen
    "c" -> LightBlue
    "cpp" -> Blue
    "csharp" -> Violet
    "go" -> Cyan
    else -> Grey
}
