package com.endmce.app

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.storage.StorageManager
import android.system.Os
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.LazyListState
import androidx.core.content.FileProvider
import com.endmce.app.audio.AudioConvert
import com.endmce.app.core.AdbShell
import com.endmce.app.core.ArchiveFs
import com.endmce.app.core.GameApkSample
import com.endmce.app.core.NativeBridge
import com.endmce.app.core.PrivilegedFs
import com.endmce.app.core.RemoteEntry
import com.endmce.app.ui.BackgroundStore
import com.endmce.app.ui.BrowserHub
import com.endmce.app.ui.MediaThumbnails
import com.endmce.app.ui.RwCompletion
import com.endmce.app.ui.RwPathResolver
import com.endmce.app.ui.RwUnitCatalog
import com.endmce.app.ui.ShortcutBarDefaults
import com.endmce.app.ui.ShortcutBinding
import com.endmce.app.ui.ShortcutButton
import com.endmce.app.ui.ShortcutCodec
import com.endmce.app.ui.mediaKindOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class TabItem(
    val docId: Long,
    initialTitle: String,
    initialPath: String,
    initialLanguage: String,
) {
    var title by mutableStateOf(initialTitle)
    var path by mutableStateOf(initialPath)
    var language by mutableStateOf(initialLanguage)
    var dirty by mutableStateOf(false)
    /** Local cache copy for files opened through [PrivilegedFs] (Android/data etc.). */
    var tempPath: String? = null
}

private const val QUICK_LABEL_TIM = "TIM 下载"
private const val QUICK_LABEL_QQ = "QQ 下载"

/** Lightweight directory entry that works for both direct File access and the privileged bridge. */
data class FsEntry(
    val file: File,
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val created: Long = 0L,
)

data class QuickFolder(val label: String, val path: String, val needsPrivilege: Boolean = false)

/** A top-level storage location shown in the browser side drawer. */
data class BrowserPlace(val label: String, val path: String, val storage: Boolean = false)

data class Bookmark(val path: String, val name: String, val isDir: Boolean)

/** File-browser sort field; folders always stay grouped before files. */
enum class FileSortField(val label: String) {
    NAME("名称"),
    SIZE("大小"),
    TIME("修改时间"),
    TYPE("类型"),
}

/** Result of converting the currently open audio file (AppState.convertCurrentAudio). */
data class AudioConvertOutcome(
    val ok: Boolean,
    val outputPath: String = "",
    val outputName: String = "",
    val message: String = "",
)

data class FileDetails(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val exists: Boolean,
    val size: Long,
    val created: Long,
    val modified: Long,
    val readable: Boolean,
    val writable: Boolean,
    val executable: Boolean,
    val hidden: Boolean,
    val childCount: Int,
    val typeLabel: String,
    val privileged: Boolean,
)

/** Row-level detail fields selectable in the browser's 「详细」 dialog. */
enum class FileDetailOption(val label: String) {
    SIZE("大小"),
    CREATED("创建时间"),
    MODIFIED("修改时间"),
    TYPE("类型"),
    COUNT("项数"),
}

/** Which detail fields are appended to each row's right-hand meta text. */
data class RowDetailOptions(
    val size: Boolean = true,
    val created: Boolean = true,
    val modified: Boolean = false,
    val type: Boolean = false,
    val count: Boolean = true,
) {
    fun isEnabled(option: FileDetailOption): Boolean = when (option) {
        FileDetailOption.SIZE -> size
        FileDetailOption.CREATED -> created
        FileDetailOption.MODIFIED -> modified
        FileDetailOption.TYPE -> type
        FileDetailOption.COUNT -> count
    }

    fun with(option: FileDetailOption, enabled: Boolean): RowDetailOptions = when (option) {
        FileDetailOption.SIZE -> copy(size = enabled)
        FileDetailOption.CREATED -> copy(created = enabled)
        FileDetailOption.MODIFIED -> copy(modified = enabled)
        FileDetailOption.TYPE -> copy(type = enabled)
        FileDetailOption.COUNT -> copy(count = enabled)
    }
}

/** Recursive size/count statistics for a folder (or archive container). */
data class DirectoryStats(
    val totalBytes: Long = 0L,
    val fileCount: Int = 0,
    val dirCount: Int = 0,
    /** False when the walk hit its time/entry budget or an unreadable subtree. */
    val complete: Boolean = true,
)

/** Full details for the 「详细」 panel and properties dialog. */
data class DetailedInfo(
    val details: FileDetails,
    val stats: DirectoryStats,
    /** True for folders and archive containers (their size is recursive). */
    val directoryLike: Boolean,
)

/** Visible row kinds in the expandable file tree. */
enum class TreeNodeKind { Root, Dir, File, Hint }

class TreeNode(
    val kind: TreeNodeKind,
    val name: String,
    val file: File?,
    val path: String,
    val depth: Int,
    val expanded: Boolean,
    val meta: String,
    val key: String,
)

/**
 * Application state: navigation, open tabs, the expandable file tree (whole
 * device storage + app workspace) and all file operations.
 *
 * Document text/undo/highlight still live in the Rust core, addressed by docId.
 */
class AppState(private val context: Context) {
    val workspaceDir: File = File(context.filesDir, "workspace")

    var screen by mutableStateOf("browser")
    val tabs = mutableStateListOf<TabItem>()
    var activeTab by mutableStateOf(0)

    // ---- in-app media viewer (image / audio / video) ----
    var mediaPath by mutableStateOf<String?>(null)
    /** Original file path (may differ from mediaPath for privileged Android/data copies). */
    var mediaSourcePath by mutableStateOf<String?>(null)
    var mediaKind by mutableStateOf("image")
    /** CORE:/SHARED: game-APK sample images are view-only (no light/endpix editing). */
    var mediaReadOnly by mutableStateOf(false)
    /** DEX viewer source path (direct or archive-virtual `.apk!/classes.dex`) + return screen. */
    var dexSourcePath by mutableStateOf<String?>(null)
    var dexReturnScreen by mutableStateOf("browser")
    /** Screen to return to when leaving the media viewer ("editor" or "browser"). */
    var mediaReturnScreen by mutableStateOf("browser")
    /** Bumped after endpix saves an edited image back, so the image viewer reloads. */
    var mediaReload by mutableStateOf(0)
    var message by mutableStateOf<String?>(null)
    var coreVersion: String = "?"

    // ---- editor appearance (persisted) ----
    private val prefs = context.getSharedPreferences("endmce_prefs", Context.MODE_PRIVATE)
    var editorFontSize by mutableStateOf(
        prefs.getFloat("fontSp", 14.5f).coerceIn(4f, 28f)
    )
        private set

    fun updateEditorFontSize(sp: Float) {
        // 双指缩放到最长代码行适配时允许低于 10sp（下限 4sp）；按 0.1sp 取整避免长小数。
        val v = (sp.coerceIn(4f, 28f) * 10f).roundToInt() / 10f
        if (v != editorFontSize) {
            editorFontSize = v
            prefs.edit().putFloat("fontSp", v).apply()
        }
    }

    // ---- Rusted Warfare mod-code completion (persisted, default on) ----
    var rwCompletionEnabled by mutableStateOf(prefs.getBoolean("rwComplete", true))
        private set

    fun toggleRwCompletion() {
        rwCompletionEnabled = !rwCompletionEnabled
        prefs.edit().putBoolean("rwComplete", rwCompletionEnabled).apply()
        toast(if (rwCompletionEnabled) "模组代码补全已开启" else "模组代码补全已关闭")
    }

    // ---- 待输入面板 (待填入 hover panel) toggle (persisted, default on) ----
    var rwAssistEnabled by mutableStateOf(prefs.getBoolean("rwAssist", true))
        private set

    fun toggleRwAssist() {
        rwAssistEnabled = !rwAssistEnabled
        prefs.edit().putBoolean("rwAssist", rwAssistEnabled).apply()
        toast(if (rwAssistEnabled) "待输入面板已开启" else "待输入面板已关闭")
    }

    // ---- 报错提示 (diagnostics red marks + floating panel) toggle (persisted, default on) ----
    var rwDiagnosticsEnabled by mutableStateOf(prefs.getBoolean("rwDiagnostics", true))
        private set

    fun toggleRwDiagnostics() {
        rwDiagnosticsEnabled = !rwDiagnosticsEnabled
        prefs.edit().putBoolean("rwDiagnostics", rwDiagnosticsEnabled).apply()
        toast(if (rwDiagnosticsEnabled) "报错提示已开启" else "报错提示已关闭")
    }

    // ---- configurable bottom shortcut bar (persisted) ----
    /** Buttons of the editor's bottom shortcut bar; edited in 设置 → 快捷功能栏. */
    val shortcuts = mutableStateListOf<ShortcutButton>()

    /** Replace the whole bar and persist it (the editor bar re-renders immediately). */
    fun updateShortcuts(list: List<ShortcutButton>) {
        shortcuts.clear()
        shortcuts.addAll(list)
        saveShortcuts()
    }

    /** Restore the built-in bar (Tab / 粘贴 / 方向键 / 括号与常用符号). */
    fun resetShortcuts() {
        updateShortcuts(ShortcutBarDefaults.defaults())
        toast("已恢复默认快捷栏")
    }

    private fun saveShortcuts() {
        prefs.edit().putString(ShortcutCodec.PREF_KEY, ShortcutCodec.encode(shortcuts)).apply()
    }

    /** No stored data or damaged JSON → default bar; an empty array stays empty. */
    private fun loadShortcuts() {
        val stored = ShortcutCodec.decode(prefs.getString(ShortcutCodec.PREF_KEY, null))
        if (stored == null) {
            shortcuts.addAll(ShortcutBarDefaults.defaults())
            prefs.edit().putBoolean("shortcutTogglesV1", true).apply()
            return
        }
        val list = stored.toMutableList()
        // One-time migration: make sure the three text-mode toggles are reachable from
        // the shortcut bar (still fully editable / removable afterwards).
        if (!prefs.getBoolean("shortcutTogglesV1", false)) {
            val existingActions = HashSet<String>()
            for (b in list) {
                if (b.short.kind == ShortcutBinding.KIND_ACTION) existingActions.add(b.short.value)
                if (b.long.kind == ShortcutBinding.KIND_ACTION) existingActions.add(b.long.value)
            }
            val helpers = ShortcutBarDefaults.toggles().filter { b -> b.short.value !in existingActions }
            if (helpers.isNotEmpty()) list.addAll(0, helpers)
            prefs.edit().putString(ShortcutCodec.PREF_KEY, ShortcutCodec.encode(list))
                .putBoolean("shortcutTogglesV1", true).apply()
        }
        shortcuts.addAll(list)
    }

    // ---- all-files access ----
    var allFilesGranted by mutableStateOf(false)
        private set

    // ---- file tree ----
    /** absolute path -> expanded */
    private val expanded = mutableStateMapOf<String, Boolean>()
    private val cacheLock = Any()
    private val childrenCache = HashMap<String, List<FsEntry>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var treeGen = 0

    var visibleNodes by mutableStateOf<List<TreeNode>>(emptyList())
        private set

    /** Kept here so the tree scroll position survives opening the editor and coming back. */
    val browserListState = LazyListState()

    /** Quick-folder shortcuts; resolved off the main thread (Root/Shizuku probes never block UI). */
    var quickFolders by mutableStateOf<List<QuickFolder>>(emptyList())
        private set
    var quickFolderBusy by mutableStateOf(false)
        private set
    private var quickFolderGen = 0
    private var pendingQuickFolder: QuickFolder? = null

    /** Android/data 访问权限弹窗（无线调试配对 / Root / Shizuku）。 */
    var privilegedDialog by mutableStateOf(false)

    // ---- folder navigation history (bottom bar: 后退 / 前进 / 上一级) ----
    private val dirHistory = mutableStateListOf<String>()
    var dirHistoryIndex by mutableStateOf(-1)
        private set

    val canGoBack: Boolean
        get() = dirHistoryIndex > 0
    val canGoForward: Boolean
        get() = dirHistoryIndex >= 0 && dirHistoryIndex < dirHistory.size - 1
    val canGoUp: Boolean
        get() = focusedDirPath != null

    /**
     * Folder currently expanded (focused) in the browser/editor drawer, pinned at
     * the top of the list with only its own contents below; null = storage root
     * overview (all roots listed, collapsed). Entering a child folder replaces
     * the pinned folder; 「上一级」 returns to the parent or, at a root, to the
     * overview.
     */
    var focusedDirPath by mutableStateOf<String?>(null)
        private set
    val isFolderFocus: Boolean
        get() = focusedDirPath != null

    /** Directory that toolbar actions (new file / new folder / import) operate on. */
    var activeDir by mutableStateOf(workspaceDir)
        private set

    // ---- side bookmarks (persisted) ----
    val bookmarks = mutableStateListOf<Bookmark>()

    // ---- file browser sorting (persisted) ----
    var fileSortField by mutableStateOf(FileSortField.NAME)
        private set
    var fileSortAscending by mutableStateOf(true)
        private set
    // Snapshot-free mirrors read by background tree workers.
    @Volatile private var sortFieldValue = FileSortField.NAME
    @Volatile private var sortAscValue = true

    // ---- file browser row detail fields (persisted) ----
    var rowDetailOptions by mutableStateOf(RowDetailOptions())
        private set
    @Volatile private var rowDetailValue = RowDetailOptions()

    // ---- crash / background recovery: atomic draft snapshots + session metadata ----
    private val recoveryDir = File(context.filesDir, "recovery")
    private val draftsDir = File(recoveryDir, "drafts")
    private val sessionFile = File(recoveryDir, "session.json")
    private val recoveryExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "endmce-recovery").apply { isDaemon = true }
    }
    private val lastDraftRevision = ConcurrentHashMap<Long, Long>()
    private var draftDebounceJob: Job? = null

    init {
        loadBookmarks()
        loadSortPrefs()
        loadRowDetailOptions()
        loadShortcuts()
        // Probe Root/Shizuku and listen for Shizuku grants before anything runs on the UI thread.
        PrivilegedFs.prewarm()
        PrivilegedFs.ensurePermissionListener()
        AdbShell.onConnected = {
            scope.launch {
                onPrivilegedAccessGranted()
                val pending = pendingQuickFolder
                if (pending != null) {
                    pendingQuickFolder = null
                    onQuickFolderClick(pending)
                }
            }
        }
        PrivilegedFs.onPermissionResult = { granted ->
            scope.launch {
                PrivilegedFs.invalidateModeCache()
                refreshQuickFoldersAsync()
                if (granted) {
                    val pending = pendingQuickFolder
                    pendingQuickFolder = null
                    if (pending != null) {
                        toast("Shizuku 已授权，正在定位目录…")
                        onQuickFolderClick(pending)
                    }
                } else {
                    pendingQuickFolder = null
                    toast("未授予 Shizuku 权限")
                }
            }
        }
        coreVersion = try {
            NativeBridge.nativeVersion()
        } catch (e: Exception) {
            "?"
        }
        RwCompletion.sContext = context.applicationContext
        RwCompletion.ensureLoaded(context)
        RwUnitCatalog.ensureLoaded(context)
        UpdateHub.init(context)
        UpdateHub.autoCheckIfNeeded(context)
        seedIfNeeded()
        allFilesGranted = checkAllFilesAccess()
        // With full storage access the storage tree is the main view; keep the
        // workspace as a compact collapsed root at the top. Without it, show the
        // seeded workspace samples.
        expanded[workspaceDir.absolutePath] = !allFilesGranted
        val primary = Environment.getExternalStorageDirectory()
        if (primary != null) {
            expanded[primary.absolutePath] = true
            activeDir = if (allFilesGranted) primary else workspaceDir
        }
        // Rusted Warfare's mods folder is always present in the tree, expanded by default.
        rwModsDir()?.let { expanded[it.absolutePath] = true }
        // Restore the previous editing session (dirty documents are overlaid from
        // crash-safe drafts) before the first frame is drawn.
        restoreRecovery()
        resetDirHistory(activeDir.absolutePath)
        rebuildTreeAsync()
        refreshQuickFoldersAsync()
        // Watchdog: while any dirty document has changes not yet in its draft,
        // snapshot at least every 2 seconds (continuous typing never starves it).
        scope.launch {
            while (true) {
                delay(2000)
                try {
                    if (hasPendingDraft()) scheduleRecoveryNow()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun toast(text: String) {
        message = text
    }

    // ---------------------------------------------------- crash/background recovery

    private data class RecoveryTab(
        val docId: Long,
        val title: String,
        val path: String,
        val language: String,
        val dirty: Boolean,
        val cursor: Int,
    )

    /** Called from EditorScreen whenever a document's meta/dirty state changes. */
    fun onDocumentMeta(docId: Long, dirty: Boolean) {
        val tab = tabs.firstOrNull { it.docId == docId } ?: return
        val wasDirty = tab.dirty
        tab.dirty = dirty
        if (dirty) {
            scheduleDraftSoon()
        } else if (wasDirty) {
            draftDebounceJob?.cancel()
            scheduleRecoveryNow()
        }
    }

    /** Debounced draft snapshot shortly after typing pauses. */
    fun scheduleDraftSoon() {
        draftDebounceJob?.cancel()
        draftDebounceJob = scope.launch {
            delay(600)
            scheduleRecoveryNow()
        }
    }

    /** Called from Activity.onPause/onStop: flush the session before the process may die. */
    fun onAppBackground() {
        try {
            BrowserHub.onAppBackground()
        } catch (_: Throwable) {
        }
        try {
            BackgroundStore.setForeground(false)
        } catch (_: Throwable) {
        }
        draftDebounceJob?.cancel()
        scheduleRecoveryNow(waitMs = 650)
    }

    private fun draftFileFor(path: String): File {
        val digest = try {
            MessageDigest.getInstance("MD5").digest(path.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            path.hashCode().toString()
        }
        return File(draftsDir, "$digest.draft")
    }

    private fun captureRecoveryTabs(): List<RecoveryTab> = tabs.map { tab ->
        val cursor = if (tab.dirty) {
            try {
                NativeBridge.nativeDocCursor(tab.docId)
            } catch (_: Throwable) {
                0
            }
        } else 0
        RecoveryTab(tab.docId, tab.title, tab.path, tab.language, tab.dirty, cursor)
    }

    private fun hasPendingDraft(): Boolean {
        for (tab in tabs) {
            if (!tab.dirty) continue
            val rev = try {
                NativeBridge.nativeDocRevision(tab.docId)
            } catch (_: Throwable) {
                continue
            }
            if (lastDraftRevision[tab.docId] != rev) return true
        }
        return false
    }

    private fun scheduleRecoveryNow(waitMs: Long = 0) {
        val snaps = captureRecoveryTabs()
        val active = activeTab
        val scr = when (screen) {
            "editor" -> "editor"
            "web" -> "web"
            else -> "browser"
        }
        val latch = if (waitMs > 0) CountDownLatch(1) else null
        try {
            recoveryExecutor.execute {
                try {
                    writeRecovery(snaps, active, scr)
                } catch (_: Throwable) {
                } finally {
                    latch?.countDown()
                }
            }
        } catch (_: Throwable) {
            latch?.countDown()
        }
        if (latch != null) {
            try {
                latch.await(waitMs, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
            }
        }
    }

    private fun writeAtomic(target: File, data: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(data)
            out.flush()
            try {
                out.fd.sync()
            } catch (_: Throwable) {
            }
        }
        if (!tmp.renameTo(target)) {
            try {
                target.delete()
            } catch (_: Throwable) {
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun writeRecovery(snaps: List<RecoveryTab>, active: Int, scr: String) {
        draftsDir.mkdirs()
        val keepFiles = HashSet<String>()
        for (snap in snaps) {
            val draftFile = draftFileFor(snap.path)
            keepFiles.add(draftFile.name)
            if (!snap.dirty) {
                try {
                    if (draftFile.exists()) draftFile.delete()
                } catch (_: Throwable) {
                }
                lastDraftRevision.remove(snap.docId)
                continue
            }
            try {
                val rev = NativeBridge.nativeDocRevision(snap.docId)
                if (lastDraftRevision[snap.docId] != rev || !draftFile.isFile) {
                    val n = NativeBridge.nativeDocCharCount(snap.docId)
                    val text = NativeBridge.nativeGetText(snap.docId, 0, n)
                    writeAtomic(draftFile, text.toByteArray(Charsets.UTF_8))
                    lastDraftRevision[snap.docId] = rev
                }
            } catch (_: Throwable) {
            }
        }
        val root = JSONObject()
        root.put("version", 1)
        root.put("savedAt", System.currentTimeMillis())
        root.put("activeTab", active)
        root.put("screen", scr)
        val arr = JSONArray()
        for (snap in snaps) {
            val o = JSONObject()
            o.put("title", snap.title)
            o.put("path", snap.path)
            o.put("language", snap.language)
            o.put("dirty", snap.dirty && draftFileFor(snap.path).isFile)
            o.put("cursor", snap.cursor)
            arr.put(o)
        }
        root.put("tabs", arr)
        writeAtomic(sessionFile, root.toString().toByteArray(Charsets.UTF_8))
        // Drop drafts belonging to tabs that are no longer in the session.
        try {
            draftsDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name !in keepFiles) {
                    try {
                        f.delete()
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** Re-open the previous session; dirty tabs get their text from the atomic drafts. */
    private fun restoreRecovery() {
        if (!sessionFile.isFile) return
        val root = try {
            JSONObject(sessionFile.readText(Charsets.UTF_8))
        } catch (_: Throwable) {
            return
        }
        val arr = root.optJSONArray("tabs") ?: return
        val restored = ArrayList<TabItem>()
        var recoveredDirty = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val path = o.optString("path")
            if (path.isEmpty()) continue
            val name = File(path).name
            if (mediaKindOf(name) != null) continue
            val wantDirty = o.optBoolean("dirty", false)
            val draftText = if (wantDirty) {
                try {
                    val df = draftFileFor(path)
                    if (df.isFile) df.readText(Charsets.UTF_8) else null
                } catch (_: Throwable) {
                    null
                }
            } else null
            val dirtyDraft = wantDirty && draftText != null
            try {
                val virtual = ArchiveFs.isVirtual(path)
                val restricted = !virtual && PrivilegedFs.isRestricted(path) && !File(path).isFile
                if (virtual || restricted) {
                    val cacheDir = File(
                        context.cacheDir,
                        if (virtual) "archive_edit" else "privdocs",
                    ).apply { mkdirs() }
                    val tmp = File(cacheDir, "${System.nanoTime()}_$name")
                    val bytes = try {
                        if (virtual) ArchiveFs.read(path) else PrivilegedFs.readBytes(path)
                    } catch (_: Throwable) {
                        null
                    }
                    if (bytes == null) continue
                    tmp.writeBytes(bytes)
                    val id = NativeBridge.nativeOpenFile(tmp.absolutePath)
                    if (dirtyDraft) {
                        val n = NativeBridge.nativeDocCharCount(id)
                        NativeBridge.nativeReplace(id, 0, n, draftText!!)
                        val cur = o.optInt("cursor", -1)
                        if (cur >= 0) {
                            NativeBridge.nativeSetCursor(id, cur.coerceIn(0, NativeBridge.nativeDocCharCount(id)))
                        }
                    }
                    val lang = NativeBridge.nativeDocLanguage(id)
                    val tab = TabItem(id, name, path, lang).apply {
                        tempPath = tmp.absolutePath
                        dirty = NativeBridge.nativeDocDirty(id)
                    }
                    restored.add(tab)
                    if (tab.dirty) recoveredDirty += 1
                } else {
                    val f = File(path)
                    if (!f.isFile) continue
                    val id = NativeBridge.nativeOpenFile(path)
                    if (dirtyDraft) {
                        val n = NativeBridge.nativeDocCharCount(id)
                        NativeBridge.nativeReplace(id, 0, n, draftText!!)
                        val cur = o.optInt("cursor", -1)
                        if (cur >= 0) {
                            NativeBridge.nativeSetCursor(id, cur.coerceIn(0, NativeBridge.nativeDocCharCount(id)))
                        }
                    }
                    val lang = NativeBridge.nativeDocLanguage(id)
                    val tab = TabItem(
                        id,
                        o.optString("title", name).ifBlank { name },
                        path,
                        lang,
                    ).apply {
                        dirty = NativeBridge.nativeDocDirty(id)
                    }
                    restored.add(tab)
                    if (tab.dirty) recoveredDirty += 1
                }
            } catch (_: Throwable) {
                // File disappeared or could not be reopened — skip this entry.
            }
        }
        if (restored.isNotEmpty()) {
            tabs.clear()
            tabs.addAll(restored)
            activeTab = root.optInt("activeTab", 0).coerceIn(0, restored.size - 1)
            if (root.optString("screen") == "editor") screen = "editor"
            if (recoveredDirty > 0) {
                toast("已恢复 $recoveredDirty 个未保存修改（崩溃/后台保护）")
            }
        }
        // 浏览器在前台时被系统重建 Activity（例如文件选择器返回），恢复回浏览器页。
        if (root.optString("screen") == "web") {
            try {
                BrowserHub.onToast = { toast(it) }
                BrowserHub.open(context)
                screen = "web"
            } catch (_: Throwable) {
            }
        }
    }

    // ------------------------------------------------------------ permission

    fun checkAllFilesAccess(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                Environment.isExternalStorageManager()
            } else {
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Called from Activity.onResume (e.g. returning from the all-files settings page). */
    fun onAppResume() {
        try {
            BrowserHub.onAppResume()
        } catch (_: Throwable) {
        }
        try {
            BackgroundStore.setForeground(true)
        } catch (_: Throwable) {
        }
        PrivilegedFs.invalidateModeCache()
        refreshPermission()
        refreshQuickFoldersAsync()
        val pending = pendingQuickFolder
        if (pending != null) {
            scope.launch {
                val ready = withContext(Dispatchers.IO) {
                    try {
                        PrivilegedFs.mode() != null
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (ready && pendingQuickFolder === pending) {
                    pendingQuickFolder = null
                    onQuickFolderClick(pending)
                }
            }
        }
        // Restore persisted update download state (partial resume / ready install).
        UpdateHub.restore(context)
        // Returned from the 「安装未知应用」 permission page: continue a pending install.
        UpdateHub.onAppResume(context)
    }

    fun refreshPermission() {
        val now = checkAllFilesAccess()
        val changed = now != allFilesGranted
        allFilesGranted = now
        if (changed) {
            invalidateCaches()
            if (now) {
                val primary = Environment.getExternalStorageDirectory()
                if (primary != null) {
                    activeDir = primary
                    focusedDirPath = primary.absolutePath
                    recordDirVisit(primary.absolutePath)
                }
            } else if (!activeDir.isInside(workspaceDir)) {
                activeDir = workspaceDir
                focusedDirPath = workspaceDir.absolutePath
                recordDirVisit(workspaceDir.absolutePath)
            }
            rebuildTreeAsync()
            refreshQuickFoldersAsync()
        } else if (visibleNodes.isEmpty()) {
            rebuildTreeAsync()
        }
    }

    fun openAllFilesSettings() {
        if (Build.VERSION.SDK_INT < 30) return
        val pkgUri = Uri.parse("package:${context.packageName}")
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
            } catch (e2: Exception) {
                toast("无法打开系统设置")
            }
        }
    }

    /** Android 17 「受限设置」引导弹窗（侧载应用需先在应用信息菜单允许受限设置）。 */
    var allFilesGuideDialog by mutableStateOf(false)

    fun openAppInfoSettings() {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            toast("无法打开应用信息")
        }
    }

    /**
     * Request 「所有文件访问」. On Android 17+ a sideloaded app must first allow
     * restricted settings from App info (⋮ → 允许受限设置); open a guide dialog
     * instead of bouncing the user straight into a blocked settings page.
     */
    fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 37) {
            allFilesGuideDialog = true
        } else {
            openAllFilesSettings()
        }
    }

    // ------------------------------------------------------------- file tree

    private class RootNode(val name: String, val dir: File, val storage: Boolean)

    /**
     * Locate Rusted Warfare's mods folder. The game uses `rustedWarfare/units` on
     * classic installs and `Android/data/com.corrodinggames.rts/files/units`
     * (or `…/mods`) on newer ones; the first existing candidate wins.
     */
    private fun rwModsDir(): File? {
        val primary = Environment.getExternalStorageDirectory() ?: return null
        val rwHome = File(primary, "rustedWarfare")
        val candidates = listOf(
            File(rwHome, "mods"),
            File(rwHome, "units"),
            File(primary, "Android/data/com.corrodinggames.rts/files/mods"),
            File(primary, "Android/data/com.corrodinggames.rts/files/units"),
        )
        for (c in candidates) {
            if (c.isDirectory) return c
        }
        // Nothing yet: offer the modern location when the RW home folder exists.
        if (rwHome.isDirectory) {
            val fallback = File(rwHome, "mods")
            try {
                if (fallback.mkdirs() || fallback.isDirectory) return fallback
            } catch (e: Exception) {
                // Fall through: no RW mods root without permission.
            }
        }
        return null
    }

    private fun buildRoots(granted: Boolean): List<RootNode> {
        val out = ArrayList<RootNode>()
        // Workspace first so it stays one tap away at the top; the huge storage
        // tree expands underneath it.
        out.add(RootNode("应用工作区", workspaceDir, false))
        GameApkSample.latest(context)?.takeIf { it.isFile }?.let {
            out.add(RootNode("游戏安装包样品", it, false))
        }
        rwModsDir()?.let { out.add(RootNode("Rusted Warfare mods", it, true)) }
        val primary = Environment.getExternalStorageDirectory()
        if (primary != null) {
            out.add(RootNode("内部存储", primary, true))
            if (granted && Build.VERSION.SDK_INT >= 30) {
                try {
                    val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                    sm?.storageVolumes?.forEach { vol ->
                        try {
                            if (!vol.isPrimary && vol.state == Environment.MEDIA_MOUNTED) {
                                val d = vol.directory
                                if (d != null && d.absolutePath != primary.absolutePath &&
                                    out.none { it.dir.absolutePath == d.absolutePath }
                                ) {
                                    out.add(RootNode("存储卡", d, true))
                                }
                            }
                        } catch (e: Exception) {
                            // Ignore a single volume that cannot be queried.
                        }
                    }
                } catch (e: Exception) {
                    // StorageManager unavailable: primary storage only.
                }
            }
        }
        return out
    }

    /** True when the path exists (archive entry / direct File API / privileged bridge). */
    fun existsPath(path: String): Boolean {
        if (ArchiveFs.isVirtual(path)) return ArchiveFs.exists(path)
        val direct = try {
            File(path).exists()
        } catch (e: Exception) {
            false
        }
        if (direct) return true
        if (PrivilegedFs.isRestricted(path)) {
            return try {
                PrivilegedFs.stat(path) != null
            } catch (e: Exception) {
                false
            }
        }
        return false
    }

    fun isDirectoryPath(path: String): Boolean {
        if (ArchiveFs.isVirtual(path)) return ArchiveFs.isDir(path)
        if (ArchiveFs.isArchiveFile(path)) {
            // .rwmod / .zip files are browsable as virtual folders.
            return try {
                File(path).isFile
            } catch (e: Exception) {
                false
            }
        }
        val direct = try {
            File(path).isDirectory
        } catch (e: Exception) {
            false
        }
        if (direct) return true
        if (PrivilegedFs.isRestricted(path)) {
            return try {
                PrivilegedFs.stat(path)?.isDir == true
            } catch (e: Exception) {
                false
            }
        }
        return false
    }

    private fun remoteToEntry(r: RemoteEntry): FsEntry =
        FsEntry(File(r.path), r.path, r.name, r.isDir, r.size, r.modified)

    /** Canonical shared-storage path used as the MediaStore `_data` key. */
    private fun canonicalSharedPath(path: String): String {
        val primary = Environment.getExternalStorageDirectory()?.absolutePath?.trimEnd('/') ?: return path
        return when {
            path == "/sdcard" -> primary
            path.startsWith("/sdcard/") -> primary + path.removePrefix("/sdcard")
            path == "/mnt/sdcard" -> primary
            path.startsWith("/mnt/sdcard/") -> primary + path.removePrefix("/mnt/sdcard")
            path == "/storage/self/primary" -> primary
            path.startsWith("/storage/self/primary/") -> primary + path.removePrefix("/storage/self/primary")
            else -> path
        }
    }

    private fun lstatCtimeMs(path: String): Long {
        return try {
            val st = Os.lstat(path)
            val ms = st.st_ctime * 1000L
            if (ms > 0L) ms else 0L
        } catch (_: Throwable) {
            0L
        }
    }

    /**
     * Best-effort creation time: MediaStore DATE_ADDED (kept across mtime
     * changes on shared storage) batched by absolute path.
     */
    private fun mediaStoreCreatedTimes(paths: List<String>): Map<String, Long> {
        if (paths.isEmpty()) return emptyMap()
        val out = HashMap<String, Long>()
        try {
            val collection = if (Build.VERSION.SDK_INT >= 29) {
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Files.getContentUri("external")
            }
            @Suppress("DEPRECATION")
            val dataCol = MediaStore.MediaColumns.DATA
            val dateCol = MediaStore.MediaColumns.DATE_ADDED
            val unique = paths.distinct()
            for (chunk in unique.chunked(300)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val selection = "$dataCol IN ($placeholders)"
                try {
                    context.contentResolver.query(
                        collection,
                        arrayOf(dataCol, dateCol),
                        selection,
                        chunk.toTypedArray(),
                        null,
                    )?.use { c ->
                        val dataIdx = c.getColumnIndex(dataCol)
                        val dateIdx = c.getColumnIndex(dateCol)
                        if (dataIdx >= 0 && dateIdx >= 0) {
                            while (c.moveToNext()) {
                                val p = c.getString(dataIdx) ?: continue
                                val sec = c.getLong(dateIdx)
                                if (sec > 0L) out[p] = sec * 1000L
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun populateCreatedTimes(entries: MutableList<FsEntry>) {
        if (entries.isEmpty()) return
        val queryPaths = ArrayList<String>()
        val canonicalByIndex = HashMap<Int, String>()
        for (i in entries.indices) {
            val e = entries[i]
            if (e.path.contains(ArchiveFs.SEP)) continue
            val direct = try {
                e.file.exists()
            } catch (_: Throwable) {
                false
            }
            if (!direct) continue
            val cp = canonicalSharedPath(e.path)
            if (isSharedStoragePath(cp)) {
                queryPaths.add(cp)
                canonicalByIndex[i] = cp
            }
        }
        val mediaTimes = if (queryPaths.isEmpty()) emptyMap() else mediaStoreCreatedTimes(queryPaths)
        for (i in entries.indices) {
            val e = entries[i]
            val created = if (i in canonicalByIndex) {
                mediaTimes[canonicalByIndex[i]] ?: lstatCtimeMs(e.path)
            } else {
                val direct = try {
                    e.file.exists()
                } catch (_: Throwable) {
                    false
                }
                if (direct) lstatCtimeMs(e.path) else 0L
            }
            if (created > 0L) entries[i] = e.copy(created = created)
        }
    }

    /** Resolve creation time for a single direct path (MediaStore first, ctime fallback). */
    private fun resolveCreatedTimeForPath(path: String): Long {
        if (ArchiveFs.isVirtual(path)) return 0L
        val direct = try {
            File(path).exists()
        } catch (_: Throwable) {
            false
        }
        if (!direct) return 0L
        val canonical = canonicalSharedPath(path)
        if (isSharedStoragePath(canonical)) {
            val hit = mediaStoreCreatedTimes(listOf(canonical))[canonical]
            if (hit != null && hit > 0L) return hit
        }
        return lstatCtimeMs(path)
    }

    /**
     * List a directory. Android/data & Android/obb go through the privileged
     * bridge (Root / Shizuku) whenever available; other paths use the direct
     * File API. Falls back to whichever route still works.
     */
    fun listEntries(path: String): List<FsEntry>? {
        if (ArchiveFs.isVirtual(path)) {
            return try {
                ArchiveFs.listPath(path)?.map { remoteToEntry(it) }
            } catch (e: Exception) {
                null
            }
        }
        if (ArchiveFs.isArchiveFile(path)) {
            try {
                if (File(path).isFile) {
                    val remote = ArchiveFs.listPath("$path!/")
                    if (remote != null) return remote.map { remoteToEntry(it) }
                }
            } catch (e: Exception) {
            }
        }
        val restricted = PrivilegedFs.isRestricted(path)
        if (restricted) {
            val remote = try {
                PrivilegedFs.list(path)
            } catch (e: Exception) {
                null
            }
            if (remote != null) return remote.map { remoteToEntry(it) }
        }
        val listed = try {
            File(path).listFiles()
        } catch (e: Exception) {
            null
        }
        if (listed != null && !(restricted && listed.isEmpty() && PrivilegedFs.mode() == null)) {
            val mapped = listed.map { f ->
                val isDir = try {
                    f.isDirectory
                } catch (e: Exception) {
                    false
                }
                val size = try {
                    if (isDir) 0L else f.length()
                } catch (e: Exception) {
                    0L
                }
                val time = try {
                    f.lastModified()
                } catch (e: Exception) {
                    0L
                }
                FsEntry(f, f.absolutePath, f.name, isDir, size, time)
            }.toMutableList()
            if (rowDetailValue.created) populateCreatedTimes(mapped)
            addAndroidDirPlaceholders(path, mapped)
            return mapped
        }
        if (restricted) {
            val remote = try {
                PrivilegedFs.list(path)
            } catch (e: Exception) {
                null
            }
            if (remote != null) return remote.map { remoteToEntry(it) }
        }
        // Some newer Android builds hide the whole /Android directory from direct
        // listing; with Root/Shizuku we can still enter Android/data.
        if (PrivilegedFs.mode() != null) {
            val synth = ArrayList<FsEntry>()
            if (addAndroidDirPlaceholders(path, synth)) return synth
        }
        return null
    }

    /**
     * On Android 11+ the top-level `Android` directory may hide `data`/`obb`
     * from direct File listing. When a privileged bridge is available, present
     * those children so the tree can descend into Android/data.
     */
    private fun addAndroidDirPlaceholders(path: String, out: MutableList<FsEntry>): Boolean {
        val norm = path.trimEnd('/')
        if (!norm.endsWith("/Android")) return false
        if (PrivilegedFs.mode() == null) return false
        val existing = out.map { it.name }.toHashSet()
        var added = false
        for (nm in listOf("data", "obb", "media")) {
            if (nm in existing) continue
            val p = "$norm/$nm"
            if (nm == "media" && !File(p).isDirectory) continue
            val dir = File(p)
            out.add(FsEntry(dir, p, nm, true, 0L, 0L))
            added = true
        }
        return added
    }

    /** Cached children for the tree / picker. */
    fun entriesFor(dir: File): List<FsEntry>? = childrenOf(dir)

    private fun childrenOf(dir: File): List<FsEntry>? {
        val key = dir.absolutePath
        synchronized(cacheLock) { childrenCache[key]?.let { return it } }
        val listed = listEntries(key)
        if (listed == null) return null
        val filtered = listed.filter { it.name != ".seeded" }
        val sorted = filtered.sortedWith(entryComparator())
        synchronized(cacheLock) { childrenCache[key] = sorted }
        return sorted
    }

    /** Folders first, then by the selected persisted field and direction. */
    private fun entryComparator(): Comparator<FsEntry> {
        val field = sortFieldValue
        val ascending = sortAscValue
        val primary = when (field) {
            FileSortField.NAME -> compareBy<FsEntry> { it.name.lowercase(Locale.ROOT) }
            FileSortField.SIZE -> compareBy<FsEntry> { it.size }
            FileSortField.TIME -> compareBy<FsEntry> { it.modified }
            FileSortField.TYPE -> compareBy<FsEntry> {
                if (it.isDir) "" else {
                    val dot = it.name.lastIndexOf('.')
                    if (dot >= 0 && dot < it.name.length - 1) {
                        it.name.substring(dot + 1).lowercase(Locale.ROOT)
                    } else {
                        ""
                    }
                }
            }
        }
        val ordered = if (ascending) primary else primary.reversed()
        return compareBy<FsEntry> { !it.isDir }
            .then(ordered)
            .thenBy { it.name.lowercase(Locale.ROOT) }
    }

    private fun loadSortPrefs() {
        val storedField = prefs.getString("browserSortField", FileSortField.NAME.name)
        val field = try {
            FileSortField.valueOf(storedField ?: FileSortField.NAME.name)
        } catch (_: Throwable) {
            FileSortField.NAME
        }
        val ascending = prefs.getBoolean("browserSortAsc", true)
        fileSortField = field
        fileSortAscending = ascending
        sortFieldValue = field
        sortAscValue = ascending
    }

    @kotlin.jvm.JvmName("applyFileSortField")
    fun setFileSortField(field: FileSortField) {
        if (fileSortField == field) return
        fileSortField = field
        sortFieldValue = field
        prefs.edit().putString("browserSortField", field.name).apply()
        invalidateCaches()
        rebuildTreeAsync()
    }

    @kotlin.jvm.JvmName("applyFileSortAscending")
    fun setFileSortAscending(ascending: Boolean) {
        if (fileSortAscending == ascending) return
        fileSortAscending = ascending
        sortAscValue = ascending
        prefs.edit().putBoolean("browserSortAsc", ascending).apply()
        invalidateCaches()
        rebuildTreeAsync()
    }

    fun fileSortLabel(): String =
        "${fileSortField.label} · ${if (fileSortAscending) "升序" else "降序"}"

    private fun loadRowDetailOptions() {
        val defaults = RowDetailOptions()
        val options = RowDetailOptions(
            size = prefs.getBoolean("rowDetailSize", defaults.size),
            created = prefs.getBoolean("rowDetailCreated", defaults.created),
            modified = prefs.getBoolean("rowDetailModified", defaults.modified),
            type = prefs.getBoolean("rowDetailType", defaults.type),
            count = prefs.getBoolean("rowDetailCount", defaults.count),
        )
        rowDetailOptions = options
        rowDetailValue = options
    }

    private fun saveRowDetailOptions(options: RowDetailOptions) {
        prefs.edit()
            .putBoolean("rowDetailSize", options.size)
            .putBoolean("rowDetailCreated", options.created)
            .putBoolean("rowDetailModified", options.modified)
            .putBoolean("rowDetailType", options.type)
            .putBoolean("rowDetailCount", options.count)
            .apply()
    }

    fun setRowDetailOption(option: FileDetailOption, enabled: Boolean) {
        val current = rowDetailOptions
        val next = current.with(option, enabled)
        if (next == current) return
        rowDetailOptions = next
        rowDetailValue = next
        saveRowDetailOptions(next)
        invalidateCaches()
        rebuildTreeAsync()
    }

    fun resetRowDetailOptions() {
        val defaults = RowDetailOptions()
        if (rowDetailOptions == defaults) return
        rowDetailOptions = defaults
        rowDetailValue = defaults
        saveRowDetailOptions(defaults)
        invalidateCaches()
        rebuildTreeAsync()
    }

    private fun appendChildren(
        out: MutableList<TreeNode>,
        dir: File,
        depth: Int,
        exp: Map<String, Boolean>,
        granted: Boolean,
    ) {
        if (depth > 32) {
            out.add(TreeNode(TreeNodeKind.Hint, "（目录层级过深）", null, dir.absolutePath, depth, false, "", "deep:${dir.absolutePath}:$depth"))
            return
        }
        val kids = childrenOf(dir)
        if (kids == null) {
            val restricted = PrivilegedFs.isRestricted(dir.absolutePath)
            if (restricted) {
                out.add(
                    TreeNode(
                        TreeNodeKind.Hint,
                        "受系统限制 · 点击授权访问（无线调试 / Root / Shizuku）",
                        null,
                        dir.absolutePath,
                        depth,
                        false,
                        "",
                        "hint-priv:${dir.absolutePath}:$depth",
                    )
                )
            } else {
                out.add(TreeNode(TreeNodeKind.Hint, "无法访问此目录", null, dir.absolutePath, depth, false, "", "deny:${dir.absolutePath}:$depth"))
            }
            return
        }
        if (kids.isEmpty()) {
            out.add(TreeNode(TreeNodeKind.Hint, "（空文件夹）", null, dir.absolutePath, depth, false, "", "empty:${dir.absolutePath}:$depth"))
            return
        }
        for (e in kids) {
            val p = e.path
            val isDir = e.isDir
            val archiveContainer = !isDir && ArchiveFs.isArchiveFile(p)
            val container = isDir || archiveContainer
            val isExp = container && exp[p] == true
            val f = File(p)
            // Warm the child cache first so an expanded folder's row meta can
            // include its item count on the very first render.
            if (isExp) childrenOf(f)
            val meta = buildRowMeta(e, archiveContainer)
            out.add(
                TreeNode(
                    kind = if (container) TreeNodeKind.Dir else TreeNodeKind.File,
                    name = e.name,
                    file = f,
                    path = p,
                    depth = depth,
                    expanded = isExp,
                    meta = meta,
                    key = "n:$p:$depth",
                )
            )
            if (isExp) appendChildren(out, f, depth + 1, exp, granted)
        }
    }

    /** Right-hand row meta according to the persisted display options. */
    private fun buildRowMeta(e: FsEntry, archiveContainer: Boolean): String {
        val o = rowDetailValue
        val parts = ArrayList<String>(5)
        if (archiveContainer) {
            if (o.type) parts.add(if (e.name.endsWith(".apk", ignoreCase = true)) "安装包（只读）" else "压缩包")
            if (o.size) parts.add(formatSize(e.size))
        } else if (e.isDir) {
            parts.add("文件夹")
            if (o.count) {
                val cached = synchronized(cacheLock) { childrenCache[e.path] }
                if (cached != null) parts.add("${cached.size} 项")
            }
        } else {
            if (o.type) {
                val dot = e.name.lastIndexOf('.')
                val ext = if (dot > 0 && dot < e.name.length - 1) {
                    e.name.substring(dot + 1).uppercase(Locale.ROOT)
                } else ""
                parts.add(if (ext.isEmpty()) "文件" else ext)
            }
            if (o.size) parts.add(formatSize(e.size))
        }
        if (o.created && e.created > 0L) parts.add("建 ${formatTime(e.created)}")
        if (o.modified && e.modified > 0L) parts.add("改 ${formatTime(e.modified)}")
        return parts.joinToString(" · ")
    }

    private fun rootMetaOf(root: RootNode, granted: Boolean): String {
        val rootGranted = !root.storage || granted
        return when {
            !rootGranted -> "未授权 · 点击开启全部文件访问"
            root.name == "游戏安装包样品" -> "APK · 点击展开查看（含 DEX）"
            root.storage -> root.dir.absolutePath
            else -> "应用私有目录"
        }
    }

    private fun focusDisplayName(path: String): String {
        if (ArchiveFs.isVirtual(path)) {
            val entry = ArchiveFs.entryOf(path).trimEnd('/')
            if (entry.isEmpty()) return File(ArchiveFs.archiveOf(path)).name
            return entry.substringAfterLast('/').ifEmpty { path }
        }
        return try {
            File(path).name.ifEmpty { path }
        } catch (_: Throwable) {
            path
        }
    }

    /** Single row for a direct child in focused-folder mode (never inline-expanded). */
    private fun entryToChildNode(e: FsEntry, depth: Int): TreeNode {
        val p = e.path
        val archiveContainer = !e.isDir && ArchiveFs.isArchiveFile(p)
        val container = e.isDir || archiveContainer
        return TreeNode(
            kind = if (container) TreeNodeKind.Dir else TreeNodeKind.File,
            name = e.name,
            file = File(p),
            path = p,
            depth = depth,
            expanded = false,
            meta = buildRowMeta(e, archiveContainer),
            key = "n:$p:$depth",
        )
    }

    private fun computeVisibleNodes(exp: Map<String, Boolean>, granted: Boolean): List<TreeNode> {
        val out = ArrayList<TreeNode>()
        val roots = buildRoots(granted)
        val focus = focusedDirPath
        if (focus == null) {
            // 根目录总览：只列出各存储入口（全部收起），点按进入后该文件夹置顶单层浏览。
            for (root in roots) {
                val rootPath = root.dir.absolutePath
                out.add(
                    TreeNode(
                        kind = TreeNodeKind.Root,
                        name = root.name,
                        file = root.dir,
                        path = rootPath,
                        depth = 0,
                        expanded = false,
                        meta = rootMetaOf(root, granted),
                        key = "root:$rootPath",
                    )
                )
            }
            return out
        }

        val focusFile = File(focus)
        val rootMatch = roots.firstOrNull { it.dir.absolutePath == focus }
        if (rootMatch != null) {
            val rootGranted = !rootMatch.storage || granted
            out.add(
                TreeNode(
                    kind = TreeNodeKind.Root,
                    name = rootMatch.name,
                    file = focusFile,
                    path = focus,
                    depth = 0,
                    expanded = true,
                    meta = rootMetaOf(rootMatch, granted),
                    key = "focus:$focus",
                )
            )
            if (!rootGranted) {
                out.add(
                    TreeNode(
                        kind = TreeNodeKind.Hint,
                        name = "需要「所有文件访问」权限",
                        file = null,
                        path = focus,
                        depth = 1,
                        expanded = false,
                        meta = "",
                        key = "hint-grant:$focus",
                    )
                )
                return out
            }
        } else {
            val isArchive = ArchiveFs.isArchiveFile(focus)
            val name = focusDisplayName(focus)
            val kids = childrenOf(focusFile)
            val size = if (isArchive) {
                try { focusFile.length() } catch (_: Throwable) { 0L }
            } else 0L
            val modified = try { focusFile.lastModified() } catch (_: Throwable) { 0L }
            val meta = buildRowMeta(
                FsEntry(focusFile, focus, name, isDir = !isArchive, size = size, modified = modified),
                isArchive,
            )
            out.add(
                TreeNode(
                    kind = TreeNodeKind.Dir,
                    name = name,
                    file = focusFile,
                    path = focus,
                    depth = 0,
                    expanded = true,
                    meta = meta,
                    key = "focus:$focus",
                )
            )
            if (kids == null) {
                val restricted = PrivilegedFs.isRestricted(focus)
                if (restricted) {
                    out.add(
                        TreeNode(
                            TreeNodeKind.Hint,
                            "受系统限制 · 点击授权访问（无线调试 / Root / Shizuku）",
                            null,
                            focus,
                            1,
                            false,
                            "",
                            "hint-priv:$focus:1",
                        )
                    )
                } else {
                    out.add(TreeNode(TreeNodeKind.Hint, "无法访问此目录", null, focus, 1, false, "", "deny:$focus:1"))
                }
                return out
            }
            if (kids.isEmpty()) {
                out.add(TreeNode(TreeNodeKind.Hint, "（空文件夹）", null, focus, 1, false, "", "empty:$focus:1"))
                return out
            }
            for (e in kids) out.add(entryToChildNode(e, 1))
            return out
        }

        val kids = childrenOf(focusFile)
        if (kids == null) {
            val restricted = PrivilegedFs.isRestricted(focus)
            if (restricted) {
                out.add(
                    TreeNode(
                        TreeNodeKind.Hint,
                        "受系统限制 · 点击授权访问（无线调试 / Root / Shizuku）",
                        null,
                        focus,
                        1,
                        false,
                        "",
                        "hint-priv:$focus:1",
                    )
                )
            } else {
                out.add(TreeNode(TreeNodeKind.Hint, "无法访问此目录", null, focus, 1, false, "", "deny:$focus:1"))
            }
        } else if (kids.isEmpty()) {
            out.add(TreeNode(TreeNodeKind.Hint, "（空文件夹）", null, focus, 1, false, "", "empty:$focus:1"))
        } else {
            for (e in kids) out.add(entryToChildNode(e, 1))
        }
        return out
    }

    /** Recompute the visible tree on a background thread. */
    fun rebuildTreeAsync(scrollToPath: String? = null) {
        val gen = ++treeGen
        val exp = HashMap<String, Boolean>()
        for ((k, v) in expanded) if (v) exp[k] = true
        val granted = allFilesGranted
        scope.launch {
            val nodes = withContext(Dispatchers.IO) { computeVisibleNodes(exp, granted) }
            if (gen == treeGen) {
                visibleNodes = nodes
                if (!scrollToPath.isNullOrEmpty()) {
                    var idx = nodes.indexOfFirst {
                        it.kind != TreeNodeKind.Hint && it.path == scrollToPath
                    }
                    if (idx < 0) {
                        // Storage FUSE may be case-insensitive while tree nodes keep
                        // the real on-disk casing (e.g. tencent vs Tencent).
                        idx = nodes.indexOfFirst {
                            it.kind != TreeNodeKind.Hint && it.path.equals(scrollToPath, ignoreCase = true)
                        }
                    }
                    if (idx < 0) {
                        val prefix = if (scrollToPath.endsWith("/")) scrollToPath else "$scrollToPath/"
                        val prefixLower = prefix.lowercase(Locale.ROOT)
                        idx = nodes.indexOfFirst {
                            it.kind != TreeNodeKind.Hint &&
                                (it.path.equals(scrollToPath, ignoreCase = true) ||
                                    it.path.lowercase(Locale.ROOT).startsWith(prefixLower))
                        }
                    }
                    if (idx >= 0) {
                        val targetIdx = idx
                        // LazyColumn may not have applied the new node list yet (slow
                        // devices / heavy list), so retry until the row is visible.
                        scope.launch {
                            repeat(30) {
                                delay(40)
                                try {
                                    if (browserListState.layoutInfo.totalItemsCount > targetIdx) {
                                        browserListState.scrollToItem(targetIdx)
                                        delay(25)
                                        if (browserListState.layoutInfo.visibleItemsInfo.any { it.index == targetIdx }) {
                                            return@launch
                                        }
                                    }
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun invalidateCaches() {
        synchronized(cacheLock) { childrenCache.clear() }
    }

    fun refreshTree() {
        invalidateCaches()
        rebuildTreeAsync()
    }

    private fun ensureExpandedChain(dir: File) {
        val p0 = dir.absolutePath
        if (ArchiveFs.isVirtual(p0)) {
            val (archive, entry) = ArchiveFs.split(p0)
            ensureExpandedChain(File(archive))
            expanded[archive] = true
            var acc = ""
            for (seg in entry.split('/')) {
                if (seg.isEmpty()) continue
                acc = if (acc.isEmpty()) seg else "$acc/$seg"
                expanded["$archive!/$acc"] = true
            }
            return
        }
        val roots = listOfNotNull(
            Environment.getExternalStorageDirectory()?.absolutePath,
            workspaceDir.absolutePath,
        )
        val rootPath = roots.firstOrNull { dir.absolutePath == it || dir.absolutePath.startsWith("$it/") } ?: return
        var cur: File? = dir
        while (cur != null && (cur.absolutePath == rootPath || cur.absolutePath.startsWith("$rootPath/"))) {
            expanded[cur.absolutePath] = true
            if (cur.absolutePath == rootPath) break
            cur = cur.parentFile
        }
    }

    /** Returns true when the caller should launch the all-files permission flow. */
    fun onNodeClick(node: TreeNode): Boolean {
        return when (node.kind) {
            TreeNodeKind.File -> {
                node.file?.let { openFile(it) }
                false
            }
            TreeNodeKind.Hint -> {
                if (node.key.startsWith("hint-priv:")) {
                    requestPrivilegedAccess()
                    false
                } else {
                    node.key.startsWith("hint-grant:")
                }
            }
            TreeNodeKind.Root, TreeNodeKind.Dir -> {
                val f = node.file ?: return false
                if (node.kind == TreeNodeKind.Root && isStorageRoot(f) && !allFilesGranted) return true
                val focus = focusedDirPath
                if (focus != null && f.absolutePath == focus) {
                    // Tapping the pinned top folder folds it: back to parent or overview.
                    goUpDir()
                    return false
                }
                // Expand = enter this folder: only it (pinned at top) + its own
                // contents are shown; tapping a child folder replaces the pinned one.
                focusedDirPath = f.absolutePath
                activeDir = f
                recordDirVisit(f.absolutePath)
                if (ArchiveFs.isArchiveFile(f.absolutePath)) maybeBackupGameApk(f)
                rebuildTreeAsync(scrollToPath = f.absolutePath)
                false
            }
        }
    }

    private fun isStorageRoot(file: File): Boolean {
        val primary = Environment.getExternalStorageDirectory()?.absolutePath
        return primary != null && file.absolutePath == primary
    }

    /** Try to enable Root / Shizuku / wireless-debugging ADB access for Android/data & Android/obb. */
    fun requestPrivilegedAccess() {
        if (PrivilegedFs.mode() != null) {
            toast("高权限访问已就绪（${PrivilegedFs.modeLabel()}）")
            refreshTree()
            refreshQuickFoldersAsync()
            return
        }
        if (PrivilegedFs.isShizukuBinderAlive()) {
            if (PrivilegedFs.shizukuPermissionGranted()) {
                PrivilegedFs.invalidateModeCache()
                toast("已获得 Shizuku 授权")
                refreshTree()
                refreshQuickFoldersAsync()
                return
            }
            PrivilegedFs.ensurePermissionListener()
            if (PrivilegedFs.requestShizukuPermission()) {
                toast("请在 Shizuku 弹窗中允许 endmce")
                return
            }
        }
        privilegedDialog = true
    }

    /** 无线调试 / Shizuku 授权成功后刷新目录树。 */
    fun onPrivilegedAccessGranted() {
        PrivilegedFs.invalidateModeCache()
        invalidateCaches()
        refreshTree()
        refreshQuickFoldersAsync()
        val pending = pendingQuickFolder
        if (pending != null) {
            pendingQuickFolder = null
            onQuickFolderClick(pending)
        }
    }

    fun privilegedModeLabel(): String {
        PrivilegedFs.mode()
        return PrivilegedFs.modeLabel()
    }

    fun selectDir(dir: File) {
        val p = dir.absolutePath
        val ok = try {
            dir.isDirectory
        } catch (_: Throwable) {
            false
        } || ArchiveFs.isVirtual(p) ||
            (ArchiveFs.isArchiveFile(p) && try { dir.isFile } catch (_: Throwable) { false }) ||
            (PrivilegedFs.isRestricted(p) && PrivilegedFs.mode() != null)
        if (ok) {
            navigateToDir(dir)
        } else {
            toast("目录不存在或无法访问")
        }
    }

    /**
     * Storage locations for the browser's left side drawer: app workspace,
     * phone storage (内部存储) and, when accessible, a mounted removable SD card.
     */
    fun browserPlaces(): List<BrowserPlace> {
        val out = ArrayList<BrowserPlace>()
        out.add(BrowserPlace("应用工作区", workspaceDir.absolutePath, false))
        val primary = Environment.getExternalStorageDirectory()
        if (primary != null) {
            out.add(BrowserPlace("内部存储", primary.absolutePath, true))
            if (allFilesGranted && Build.VERSION.SDK_INT >= 30) {
                try {
                    val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                    sm?.storageVolumes?.forEach { vol ->
                        try {
                            if (!vol.isPrimary && vol.state == Environment.MEDIA_MOUNTED) {
                                val d = vol.directory
                                if (d != null && d.absolutePath != primary.absolutePath &&
                                    out.none { it.path == d.absolutePath }
                                ) {
                                    out.add(BrowserPlace("存储卡", d.absolutePath, true))
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return out
    }

    /** Open a drawer storage place; asks for all-files access first when needed. */
    fun openBrowserPlace(place: BrowserPlace) {
        if (place.storage && !allFilesGranted) {
            toast("请先开启「所有文件访问」权限")
            requestAllFilesAccess()
            return
        }
        selectDir(File(place.path))
    }

    /** True for paths on shared storage that need 「所有文件访问」 on modern Android. */
    private fun isSharedStoragePath(path: String): Boolean {
        val p = path.trimEnd('/')
        return p == "/sdcard" || p.startsWith("/sdcard/") ||
            p == "/storage" || p.startsWith("/storage/") ||
            p == "/mnt/sdcard" || p.startsWith("/mnt/sdcard/")
    }

    /**
     * Normalize a user typed path from the path bar: trims quotes, accepts
     * `file://` URIs, `~` (workspace), relative paths (resolved against the
     * current folder), archive `foo.zip!/entry` paths and `..` segments.
     */
    private fun normalizeInputPath(raw: String): String? {
        var s = raw.trim().trim('"', '\'')
        if (s.isEmpty()) return null
        if (s.startsWith("content://") || s.startsWith("http://") || s.startsWith("https://")) return null
        if (s.startsWith("file://")) {
            s = try {
                Uri.parse(s).path ?: return null
            } catch (_: Throwable) {
                return null
            }
        }
        s = s.replace('\\', '/')
        if (s == "~" || s.startsWith("~/")) {
            s = workspaceDir.absolutePath + s.removePrefix("~")
        }
        if (!s.startsWith("/")) {
            val base = activeDirTarget().absolutePath
            s = when {
                ArchiveFs.isArchiveFile(base) -> "$base${ArchiveFs.SEP}$s"
                ArchiveFs.isVirtual(base) -> {
                    val (archive, entry) = ArchiveFs.split(base)
                    val prefix = if (entry.isEmpty()) "$archive${ArchiveFs.SEP}" else "$archive${ArchiveFs.SEP}$entry/"
                    prefix + s
                }
                base.endsWith("/") -> base + s
                else -> "$base/$s"
            }
        }
        val sep = ArchiveFs.SEP
        val bang = s.indexOf(sep)
        val fsInput = if (bang >= 0) s.substring(0, bang) else s
        val entryInput = if (bang >= 0) s.substring(bang + sep.length) else null
        val fsPath = fsInput
        if (fsPath.isEmpty()) return null
        val segs = ArrayList<String>()
        for (seg in fsPath.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (segs.isNotEmpty()) segs.removeAt(segs.size - 1)
                else -> segs.add(seg)
            }
        }
        var normalized = if (segs.isEmpty()) "/" else "/" + segs.joinToString("/")
        // `/sdcard`, `/mnt/sdcard` and `/storage/self/primary` are aliases of the
        // primary storage root; canonicalize them so the tree can expand/scroll.
        val primary = Environment.getExternalStorageDirectory()?.absolutePath?.trimEnd('/')
        if (primary != null) {
            for (alias in listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary")) {
                if (normalized == alias || normalized.startsWith("$alias/")) {
                    normalized = primary + normalized.substring(alias.length)
                    break
                }
            }
        }
        if (entryInput != null) {
            val entrySegs = ArrayList<String>()
            for (seg in entryInput.split('/')) {
                when (seg) {
                    "", "." -> {}
                    ".." -> if (entrySegs.isNotEmpty()) entrySegs.removeAt(entrySegs.size - 1)
                    else -> entrySegs.add(seg)
                }
            }
            normalized = if (entrySegs.isEmpty()) {
                "$normalized$sep"
            } else {
                "$normalized$sep${entrySegs.joinToString("/")}"
            }
        }
        return normalized
    }

    /**
     * Jump to a path entered in the top path bar. Returns null on success or
     * a user-facing error message (the dialog keeps open and shows it inline).
     */
    fun jumpToPath(raw: String): String? {
        if (raw.isBlank()) return "请输入路径"
        val normalized = normalizeInputPath(raw) ?: return "无法识别的路径（请输入本地路径）"
        if (normalized == "/") return "请输入具体的文件夹或文件路径"
        var targetPath = normalized
        if (ArchiveFs.isVirtual(targetPath)) {
            // java.io.File drops a trailing slash; represent the archive root
            // by the archive file path itself (same as a tree click on it).
            val (archive, entry) = ArchiveFs.split(targetPath)
            if (entry.isEmpty()) targetPath = archive
        }
        if (isSharedStoragePath(targetPath) && !allFilesGranted) {
            return "请先开启「所有文件访问」权限：$targetPath"
        }
        if (isDirectoryPath(targetPath)) {
            val accessible = if (ArchiveFs.isVirtual(targetPath)) {
                try {
                    ArchiveFs.isDir(targetPath)
                } catch (_: Throwable) {
                    false
                }
            } else {
                val direct = try {
                    File(targetPath).isDirectory
                } catch (_: Throwable) {
                    false
                }
                val archiveFile = try {
                    ArchiveFs.isArchiveFile(targetPath) && File(targetPath).isFile
                } catch (_: Throwable) {
                    false
                }
                direct || archiveFile || targetPath == workspaceDir.absolutePath ||
                    (PrivilegedFs.isRestricted(targetPath) && PrivilegedFs.mode() != null)
            }
            if (!accessible) {
                if (PrivilegedFs.isRestricted(targetPath)) {
                    return "受系统限制，请先授权访问（无线调试 / Root / Shizuku）：$targetPath"
                }
                return "目录不存在或无法访问：$targetPath"
            }
            if (ArchiveFs.isArchiveFile(targetPath)) maybeBackupGameApk(File(targetPath))
            navigateToDir(File(targetPath))
            return null
        }
        if (existsPath(targetPath)) {
            return if (openFile(File(targetPath))) null else "无法打开文件：$targetPath"
        }
        if (PrivilegedFs.isRestricted(targetPath)) {
            return "路径不存在或受系统限制：$targetPath"
        }
        return "路径不存在：$targetPath"
    }

    // ------------------------------------------------------ folder navigation (back / forward / up)

    private fun resetDirHistory(path: String) {
        dirHistory.clear()
        dirHistory.add(path)
        dirHistoryIndex = 0
    }

    private fun recordDirVisit(path: String) {
        if (dirHistoryIndex in dirHistory.indices && dirHistory[dirHistoryIndex] == path) return
        while (dirHistory.size > dirHistoryIndex + 1) {
            dirHistory.removeAt(dirHistory.size - 1)
        }
        dirHistory.add(path)
        dirHistoryIndex = dirHistory.size - 1
    }

    private fun navigateToDir(dir: File, recordHistory: Boolean = true) {
        val p = dir.absolutePath
        activeDir = dir
        focusedDirPath = p
        if (recordHistory) recordDirVisit(p)
        rebuildTreeAsync(scrollToPath = p)
    }

    private fun applyHistoryDir(path: String) {
        val dir = File(path)
        activeDir = dir
        focusedDirPath = path
        rebuildTreeAsync(scrollToPath = path)
    }

    private fun storageRootPaths(): List<String> {
        val out = ArrayList<String>()
        Environment.getExternalStorageDirectory()?.absolutePath?.let { out.add(it.trimEnd('/')) }
        try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            sm?.storageVolumes?.forEach { v ->
                if (v.isRemovable && v.state == Environment.MEDIA_MOUNTED) {
                    @Suppress("DEPRECATION")
                    val d = v.directory
                    if (d != null) {
                        val p = d.absolutePath.trimEnd('/')
                        if (p !in out) out.add(p)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** Parent directory for the bottom bar 「上一级」; null at a browsable root. */
    fun dirUpTarget(): File? {
        val cur = activeDirTarget()
        val p = cur.absolutePath
        if (ArchiveFs.isVirtual(p)) {
            val (archive, entry) = ArchiveFs.split(p)
            val clean = entry.trimEnd('/')
            // 压缩包根目录用压缩包本身的路径表示（与 openArchiveRoot 一致）；
            // 不能用 "$archive!/"：java.io.File 会去掉末尾斜杠变成 "$archive!"，既不是
            // 虚拟路径也不是压缩包文件，上一级/后退会判定不可访问而原地不动。
            if (clean.isEmpty()) return File(archive)
            val slash = clean.lastIndexOf('/')
            val parent = if (slash > 0) "$archive!/${clean.substring(0, slash)}" else archive
            return File(parent)
        }
        if (ArchiveFs.isArchiveFile(p)) {
            val parent = cur.parentFile ?: return null
            return if (parent.absolutePath == "/" || parent.absolutePath == "/storage") null else parent
        }
        val ws = workspaceDir.absolutePath.trimEnd('/')
        if (p == ws || p == "/") return null
        if (p.startsWith("$ws/")) {
            val parent = cur.parentFile ?: return null
            val pp = parent.absolutePath
            return if (pp == ws || pp.startsWith("$ws/")) parent else null
        }
        val roots = storageRootPaths()
        if (p in roots) return null
        val parent = cur.parentFile ?: return null
        val pp = parent.absolutePath
        if (pp == "/" || pp == "/storage" || pp == "/storage/emulated") return null
        if (roots.none { pp == it || pp.startsWith("$it/") }) return null
        return parent
    }

    private fun dirAccessibleFast(path: String): Boolean {
        if (ArchiveFs.isVirtual(path)) {
            return try {
                ArchiveFs.isDir(path)
            } catch (_: Throwable) {
                false
            }
        }
        if (ArchiveFs.isArchiveFile(path)) {
            return try {
                File(path).isFile
            } catch (_: Throwable) {
                false
            }
        }
        if (path == workspaceDir.absolutePath) return true
        val direct = try {
            File(path).isDirectory
        } catch (_: Throwable) {
            false
        }
        if (direct) return true
        if (PrivilegedFs.isRestricted(path)) return PrivilegedFs.mode() != null
        return false
    }

    fun goBackDir(): Boolean {
        if (!canGoBack) return false
        var idx = dirHistoryIndex - 1
        while (idx >= 0) {
            val path = dirHistory[idx]
            if (dirAccessibleFast(path)) {
                dirHistoryIndex = idx
                applyHistoryDir(path)
                return true
            }
            idx--
        }
        toast("没有可后退的目录")
        return false
    }

    fun goForwardDir(): Boolean {
        if (!canGoForward) return false
        var idx = dirHistoryIndex + 1
        while (idx < dirHistory.size) {
            val path = dirHistory[idx]
            if (dirAccessibleFast(path)) {
                dirHistoryIndex = idx
                applyHistoryDir(path)
                return true
            }
            idx++
        }
        toast("没有可前进的目录")
        return false
    }

    /**
     * Go to the parent folder (bottom bar 「上一级」 / system back). At a storage
     * root this folds the pinned folder and returns to the storage root overview.
     */
    fun goUpDir(): Boolean {
        if (focusedDirPath == null) return false
        val target = dirUpTarget()
        if (target == null) {
            focusedDirPath = null
            rebuildTreeAsync()
            scope.launch {
                try {
                    browserListState.scrollToItem(0)
                } catch (_: Throwable) {
                }
            }
            return true
        }
        val path = target.absolutePath
        if (!dirAccessibleFast(path)) {
            toast("上一级目录无法访问")
            return false
        }
        navigateToDir(target)
        return true
    }

    private fun rewriteDirHistory(oldPath: String, newPath: String) {
        for (i in dirHistory.indices) {
            val p = dirHistory[i]
            if (pathUnderPrefix(p, oldPath)) {
                dirHistory[i] = newPath + p.substring(oldPath.length)
            }
        }
    }

    /**
     * Resolve a RW file reference (`ROOT:…` / `CORE:…` / `SHARED:…` / relative /
     * absolute path) from the file at [currentFilePath]. Returns the existing
     * target path (local or archive-virtual) or null when it cannot be reached.
     */
    fun resolveCodePath(currentFilePath: String, rawValue: String): String? =
        resolveCodePathInfo(currentFilePath, rawValue).path

    data class CodePathInfo(
        val path: String?,
        /** CORE:/SHARED: reference but no game APK sample has been backed up. */
        val blockedNoGameSample: Boolean = false,
        /** Resolved inside the game APK sample (read-only). */
        val fromGameSample: Boolean = false,
    )

    /**
     * Resolve a RW path reference with the game-APK sample gate: `CORE:`/`SHARED:`
     * only resolve inside the backed-up RW installation package sample
     * (`assets/units/…` / `assets/units/shared/…`). Without a sample the jump is
     * blocked and [CodePathInfo.blockedNoGameSample] is true.
     */
    fun resolveCodePathInfo(currentFilePath: String, rawValue: String): CodePathInfo {
        val parsed = RwPathResolver.parseRaw(rawValue)
        if (parsed != null && (parsed.prefix == "CORE" || parsed.prefix == "SHARED")) {
            val sample = GameApkSample.latest(context)
                ?: return CodePathInfo(null, blockedNoGameSample = true, fromGameSample = false)
            val rel = parsed.path.trimStart('/')
            val bases = if (parsed.prefix == "CORE") {
                listOf("assets/units", "units")
            } else {
                listOf("assets/units/shared", "units/shared")
            }
            for (base in bases) {
                val vp = "${sample.absolutePath}${ArchiveFs.SEP}$base/$rel"
                if (existsPath(vp)) return CodePathInfo(vp, fromGameSample = true)
            }
            return CodePathInfo(null, fromGameSample = true)
        }
        return CodePathInfo(RwPathResolver.resolve(currentFilePath, rawValue) { existsPath(it) })
    }

    /**
     * Resolve a `ROOT:relative/path` reference from the file at [currentFilePath].
     * Mod root first (game semantics), then file folder → ancestor folders.
     */
    fun resolveRootLink(currentFilePath: String, relative: String): String? {
        return resolveCodePath(currentFilePath, "ROOT:$relative")
    }

    // ------------------------------------------------- endpix image edit bridge

    private fun encPref(s: String): String =
        Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun decPref(key: String): String? {
        val v = prefs.getString(key, null) ?: return null
        return try {
            String(Base64.decode(v, Base64.NO_WRAP), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Copy the current image to a staging file and launch endpix in a new
     * task/window to edit it. Two delivery channels are provided:
     *  - a FileProvider content URI (`loadUri` / `endmceTargetUri`) which works
     *    without any shared-storage permission on either app;
     *  - the legacy Download/endmce_bridge file path (`loadPath`) for older
     *    endpix builds (falling back to MediaStore if raw Download writes fail).
     */
    fun launchEndpixEdit(): Boolean {
        if (mediaReadOnly) {
            toast("CORE 图像不支持编辑")
            return false
        }
        val local = mediaPath
        val source = mediaSourcePath ?: local
        if (local == null || source == null) {
            toast("没有可编辑的图像")
            return false
        }
        val srcFile = File(local)
        if (!srcFile.exists()) {
            toast("图像文件不存在")
            return false
        }
        val primary = Environment.getExternalStorageDirectory()
        val name = File(source).name.ifBlank { "image.png" }
        val safeName = sanitizeBridgeName(name)
        val stagingName = "${System.currentTimeMillis()}_$safeName"

        // Always stage into app-private cache (no storage permission needed) and
        // share it through our FileProvider content URI for new endpix builds.
        val cacheDir = File(context.cacheDir, "endpix_bridge").apply { mkdirs() }
        val cacheStaging = File(cacheDir, stagingName)
        try {
            srcFile.copyTo(cacheStaging, overwrite = true)
        } catch (e: Exception) {
            toast("准备图像失败：${e.message}")
            return false
        }
        var contentUri: Uri? = null
        try {
            contentUri = FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", cacheStaging
            )
        } catch (_: Throwable) {
        }

        // Legacy file-path staging in shared Download (works when endmce has
        // shared storage access; MediaStore fallback covers Android 10+ without it).
        val bridgeDir = if (primary != null) {
            File(primary, "Download/endmce_bridge")
        } else {
            File(context.filesDir, "endmce_bridge")
        }
        var legacyPath: String? = null
        try {
            bridgeDir.mkdirs()
            val legacy = File(bridgeDir, stagingName)
            srcFile.copyTo(legacy, overwrite = true)
            if (legacy.exists() && legacy.length() > 0L) legacyPath = legacy.absolutePath
        } catch (_: Throwable) {
        }
        if (legacyPath == null && Build.VERSION.SDK_INT >= 29 && primary != null) {
            legacyPath = stageViaMediaStore(stagingName, safeName, srcFile, primary)
        }
        val sharedPath = legacyPath ?: cacheStaging.absolutePath

        // Cleanup old staging files (>3 days) on each launch.
        try {
            val cutoff = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
            bridgeDir.listFiles()?.forEach {
                if (it.absolutePath != sharedPath && it.lastModified() < cutoff) it.delete()
            }
            cacheDir.listFiles()?.forEach {
                if (it.absolutePath != cacheStaging.absolutePath && it.lastModified() < cutoff) it.delete()
            }
        } catch (_: Throwable) {
        }

        prefs.edit()
            .putString("bridgeStaging", encPref(sharedPath))
            .putString("bridgeCacheStaging", encPref(cacheStaging.absolutePath))
            .putString("bridgeStagingUri", encPref(contentUri?.toString() ?: ""))
            .putString("bridgeOriginal", encPref(source))
            .putString("bridgeMedia", encPref(local))
            .apply()

        val endpixPkg = "com.endpix.nativeapp"
        if (contentUri != null) {
            try {
                context.grantUriPermission(
                    endpixPkg, contentUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Throwable) {
            }
        }
        val intent = Intent().apply {
            setClassName(endpixPkg, "com.endpix.nativeapp.MainActivity")
            putExtra("loadPath", sharedPath)
            contentUri?.let { putExtra("loadUri", it.toString()) }
            putExtra("endmceReturn", true)
            putExtra("endmceTarget", sharedPath)
            contentUri?.let { putExtra("endmceTargetUri", it.toString()) }
            putExtra("endmceOriginal", source)
            putExtra("endmceName", name)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            if (contentUri != null) {
                // ClipData carries the URI grant to the target activity on all API levels.
                clipData = ClipData.newUri(context.contentResolver, "endmce_image", contentUri)
                data = contentUri
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            toast("未安装 endpix 或无法打开")
            false
        }
    }

    private fun sanitizeBridgeName(name: String): String {
        val cleaned = name.map { ch ->
            if (ch.code < 32 || ch in "/\\:*?\"<>|") '_' else ch
        }.joinToString("")
        val dot = cleaned.lastIndexOf('.')
        val base = (if (dot > 0) cleaned.substring(0, dot) else cleaned).ifBlank { "image" }
        val ext = (if (dot > 0) cleaned.substring(dot) else "").take(12)
        return base.take(60) + ext
    }

    /** Fallback staging via MediaStore Downloads (works on Android 10+ without MANAGE_EXTERNAL_STORAGE). */
    private fun stageViaMediaStore(fileName: String, safeName: String, srcFile: File, primary: File): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        var uri: Uri? = null
        try {
            val ext = safeName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "image/*"
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/endmce_bridge")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                srcFile.inputStream().use { ins -> ins.copyTo(out) }
                out.flush()
            } ?: return null
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return File(File(primary, "Download/endmce_bridge"), fileName).absolutePath
        } catch (_: Throwable) {
            try {
                uri?.let { context.contentResolver.delete(it, null, null) }
            } catch (_: Throwable) {
            }
            return null
        }
    }

    private fun readBridgeBytes(arg: String): ByteArray? {
        if (arg.startsWith("content://")) {
            return try {
                context.contentResolver.openInputStream(Uri.parse(arg))?.use { it.readBytes() }
            } catch (_: Throwable) {
                null
            }
        }
        val f = File(arg)
        if (f.isFile) {
            try {
                return f.readBytes()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    /** Called when endpix saves the edited image and returns to endmce. */
    fun onEndmceBridgeReturn(stagingArg: String?, originalArg: String?) {
        val stagingPath = stagingArg?.takeIf { it.isNotBlank() } ?: decPref("bridgeStaging")
        val originalPath = originalArg?.takeIf { it.isNotBlank() } ?: decPref("bridgeOriginal")
        if (stagingPath.isNullOrBlank() || originalPath.isNullOrBlank()) return
        val cachePath = decPref("bridgeCacheStaging")
        val prefsUri = decPref("bridgeStagingUri")
        var data = readBridgeBytes(stagingPath)
        // Only fall back to the prefs content URI when the returned target is the
        // private cache copy (never use it when old endpix wrote a different file).
        if (data == null && cachePath != null && stagingPath == cachePath && !prefsUri.isNullOrBlank()) {
            data = readBridgeBytes(prefsUri)
        }
        if (data == null || data.isEmpty()) {
            toast("读取返回图像失败")
            return
        }
        val ok = try {
            if (ArchiveFs.isVirtual(originalPath)) {
                val (archive, entry) = ArchiveFs.split(originalPath)
                ArchiveFs.writeEntry(archive, entry, data, backup = true)
            } else {
                writeAnyBytes(originalPath, data, backup = true)
            }
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            toast("写回原文件失败：$originalPath")
            return
        }
        val mediaCopy = decPref("bridgeMedia")
        if (!mediaCopy.isNullOrEmpty() && mediaCopy != originalPath) {
            try {
                File(mediaCopy).writeBytes(data)
            } catch (e: Exception) {
            }
        }
        val targetMedia = when {
            !mediaCopy.isNullOrEmpty() && File(mediaCopy).exists() -> mediaCopy
            else -> originalPath
        }
        val name = File(originalPath).name
        mediaSourcePath = originalPath
        mediaPath = targetMedia
        mediaKindOf(name)?.let { mediaKind = it }
        mediaReload += 1
        screen = "media"
        toast("已保存并返回 endmce")
    }

    /** Remember where the media viewer was opened from so Back returns there. */
    private fun captureMediaReturnTarget() {
        mediaReturnScreen = when (screen) {
            "editor" -> "editor"
            "media", "imageEdit" -> mediaReturnScreen
            else -> "browser"
        }
    }

    /** Leave the in-app media viewer: back to the editor that opened it, else browser. */
    fun leaveMedia() {
        screen = if (mediaReturnScreen == "editor" && tabs.isNotEmpty()) "editor" else "browser"
    }

    // ------------------------------------------------- lightweight image editor (single layer)

    /** True when endpix is installed so the viewer can offer the endpix edit mode. */
    fun isEndpixInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo("com.endpix.nativeapp", 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Open a TMX map in endpix (map editor). Works for local files, archive-virtual
     * entries and privileged paths: the bytes are staged in the app cache and shared
     * through endmce's FileProvider content URI (`loadUri`), with `loadPath` as a
     * legacy fallback.
     */
    fun launchEndpixOpenMap(path: String, displayName: String? = null): Boolean {
        if (!isEndpixInstalled()) {
            toast("未安装 endpix")
            return false
        }
        val name = displayName?.takeIf { it.isNotBlank() }
            ?: File(path).name.ifBlank { "map.tmx" }
        val safeName = sanitizeBridgeName(name)
        val bytes: ByteArray? = try {
            if (!ArchiveFs.isVirtual(path) && !PrivilegedFs.isRestricted(path)) {
                val f = File(path)
                if (f.isFile && f.canRead()) f.readBytes() else readPathBytes(path)
            } else {
                readPathBytes(path)
            }
        } catch (_: Throwable) {
            null
        }
        if (bytes == null || bytes.isEmpty()) {
            toast("无法读取地图文件")
            return false
        }
        val cacheDir = File(context.cacheDir, "endpix_map_bridge").apply { mkdirs() }
        // Keep the original file name as the last path segment so endpix shows the
        // real map name (FileProvider displayName = file name) without a timestamp prefix.
        val stagingDir = File(cacheDir, System.currentTimeMillis().toString()).apply { mkdirs() }
        val staging = File(stagingDir, safeName)
        try {
            staging.writeBytes(bytes)
        } catch (e: Exception) {
            toast("准备地图文件失败：${e.message}")
            return false
        }
        var contentUri: Uri? = null
        try {
            contentUri = FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", staging
            )
        } catch (_: Throwable) {
        }
        val endpixPkg = "com.endpix.nativeapp"
        if (contentUri != null) {
            try {
                context.grantUriPermission(endpixPkg, contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Throwable) {
            }
        }
        try {
            val cutoff = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
            cacheDir.listFiles()?.forEach {
                if (it.absolutePath != stagingDir.absolutePath && it.lastModified() < cutoff) {
                    if (it.isDirectory) it.deleteRecursively() else it.delete()
                }
            }
        } catch (_: Throwable) {
        }
        val intent = Intent().apply {
            setClassName(endpixPkg, "com.endpix.nativeapp.MainActivity")
            putExtra("loadPath", staging.absolutePath)
            contentUri?.let { putExtra("loadUri", it.toString()) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (contentUri != null) {
                clipData = ClipData.newUri(context.contentResolver, "endmce_map", contentUri)
                data = contentUri
            }
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            toast("未安装 endpix 或无法打开")
            false
        }
    }

    /** Open the built-in single-layer lightweight image editor for the current image. */
    fun openLightImageEditor(): Boolean {
        if (mediaReadOnly) {
            toast("CORE 图像不支持编辑")
            return false
        }
        val local = mediaPath
        val source = mediaSourcePath ?: local
        if (local == null || source == null) {
            toast("没有可编辑的图像")
            return false
        }
        val ext = File(source).name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext != "png" && ext != "jpg" && ext != "jpeg" && ext != "webp") {
            toast("轻量编辑仅支持 PNG / JPG / WebP")
            return false
        }
        if (!File(local).isFile) {
            toast("图像文件不存在")
            return false
        }
        screen = "imageEdit"
        return true
    }

    /**
     * Encode the edited bitmap for the current image's format: PNG lossless,
     * JPEG q95 flattened on white, WebP lossless on API 30+ (lossy q100 below).
     * Safe to call on a worker thread; returns null on failure.
     */
    fun encodeEditedImage(bitmap: Bitmap, quality: Int = 100): ByteArray? {
        val source = mediaSourcePath ?: mediaPath ?: return null
        val ext = File(source).name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val out = ByteArrayOutputStream()
        return try {
            when (ext) {
                "jpg", "jpeg" -> {
                    val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                    val c = Canvas(flat)
                    c.drawColor(Color.WHITE)
                    c.drawBitmap(bitmap, 0f, 0f, null)
                    val ok = flat.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    flat.recycle()
                    if (ok) out.toByteArray() else null
                }
                "webp" -> {
                    val fmt = if (Build.VERSION.SDK_INT >= 30) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    if (bitmap.compress(fmt, quality.coerceIn(1, 100), out)) out.toByteArray() else null
                }
                else -> if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Write encoded image bytes back to the original file / archive entry with `.bak`. */
    fun saveEditedImageBytes(data: ByteArray): Boolean {
        val local = mediaPath
        val source = mediaSourcePath ?: local
        if (data.isEmpty() || local == null || source == null) {
            toast("没有可保存的图像")
            return false
        }
        val ok = try {
            if (ArchiveFs.isVirtual(source)) {
                val (archive, entry) = ArchiveFs.split(source)
                ArchiveFs.writeEntry(archive, entry, data, backup = true)
            } else {
                writeAnyBytes(source, data, backup = true)
            }
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            toast("写回原文件失败：$source")
            return false
        }
        if (local != source) {
            try {
                File(local).writeBytes(data)
            } catch (_: Throwable) {
            }
        }
        MediaThumbnails.invalidate(context, source)
        mediaReload += 1
        refreshTree()
        toast("已保存 ${File(source).name}")
        return true
    }

    /**
     * Convert the currently opened audio file into OGG (Opus) or WAV (PCM16)
     * and save it next to the source (normal, Android/data via PrivilegedFs or
     * an archive entry via ArchiveFs). Returns the created path/name.
     * [onProgress] is delivered on the main thread (0..100).
     */
    suspend fun convertCurrentAudio(
        format: String,
        kbps: Int,
        mono: Boolean,
        onProgress: (Int) -> Unit,
    ): AudioConvertOutcome {
        val localPath = mediaPath
            ?: return AudioConvertOutcome(false, message = "没有打开的音效文件")
        val srcFile = File(localPath)
        if (!srcFile.isFile) return AudioConvertOutcome(false, message = "音效文件不存在")
        val sourcePath = mediaSourcePath ?: localPath
        val fmt = format.uppercase(Locale.ROOT)
        val ext = if (fmt == "WAV") "wav" else "ogg"
        val targetPath = siblingAudioTarget(sourcePath, ext)
        val targetName = if (ArchiveFs.isVirtual(targetPath)) {
            ArchiveFs.entryOf(targetPath).substringAfterLast('/')
        } else {
            File(targetPath).name
        }
        val cacheDir = File(context.cacheDir, "audioconv").apply { mkdirs() }
        val tmpOut = File(cacheDir, "${System.nanoTime()}_out.$ext")
        val main = Handler(Looper.getMainLooper())
        var lastPosted = -1
        val progressCb: (Int) -> Unit = { raw ->
            val p = raw.coerceIn(0, 100)
            if (p != lastPosted) {
                lastPosted = p
                main.post { onProgress(p) }
            }
        }
        return try {
            withContext(Dispatchers.IO) {
                if (fmt == "WAV") {
                    AudioConvert.toWav(srcFile, tmpOut, progressCb)
                } else {
                    AudioConvert.toOgg(srcFile, tmpOut, kbps, if (mono) 1 else 0, progressCb)
                }
                val bytes = tmpOut.readBytes()
                if (!writeAnyBytes(targetPath, bytes, backup = false)) {
                    throw IllegalStateException("无法写入目标文件")
                }
            }
            onProgress(100)
            refreshTree()
            AudioConvertOutcome(true, targetPath, targetName, "已转换：$targetName")
        } catch (t: Throwable) {
            AudioConvertOutcome(false, message = "转换失败：${t.message ?: "未知错误"}")
        } finally {
            try {
                tmpOut.delete()
            } catch (_: Throwable) {
            }
        }
    }

    /** Pick a non-existing sibling path for the converted audio (same folder as source). */
    private fun siblingAudioTarget(sourcePath: String, ext: String): String {
        val parent: String
        val name: String
        if (ArchiveFs.isVirtual(sourcePath)) {
            val (archive, entry) = ArchiveFs.split(sourcePath)
            val slash = entry.lastIndexOf('/')
            val dir = if (slash >= 0) entry.substring(0, slash) else ""
            name = if (slash >= 0) entry.substring(slash + 1) else entry
            parent = if (dir.isEmpty()) "$archive!/" else "$archive!/$dir"
        } else {
            val f = File(sourcePath)
            parent = f.parent ?: ""
            name = f.name
        }
        val dot = name.lastIndexOf('.')
        val base = (if (dot > 0) name.substring(0, dot) else name).ifBlank { "audio" }
        fun join(n: String) = when {
            parent.isEmpty() -> n
            parent.endsWith("/") -> parent + n
            else -> "$parent/$n"
        }
        val first = join("$base.$ext")
        if (!existsPath(first)) return first
        var i = 1
        while (true) {
            val candidate = join("$base ($i).$ext")
            if (!existsPath(candidate)) return candidate
            i += 1
        }
    }

    // ------------------------------------------------- quick folders (RW / QQ / TIM)

    /** Resolved off the main thread; UI reads [quickFolders]. */
    fun refreshQuickFoldersAsync() {
        val gen = ++quickFolderGen
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                try {
                    computeQuickFolders()
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            if (gen == quickFolderGen) quickFolders = list
        }
    }

    private fun quickDirectPaths(label: String, primary: File): List<File> {
        val tencent = File(primary, "Tencent")
        return if (label == QUICK_LABEL_TIM) {
            listOf(
                File(tencent, "TIMfile_recv"),
                File(tencent, "TIM/TIMfile_recv"),
                File(tencent, "Tim/TIMfile_recv"),
                File(primary, "Android/media/com.tencent.tim/Tencent/TIMfile_recv"),
                File(primary, "Android/media/com.tencent.tim/files/TIMfile_recv"),
                File(primary, "Download/TIM"),
            )
        } else {
            listOf(
                File(tencent, "QQfile_recv"),
                File(tencent, "MobileQQ/QQfile_recv"),
                File(primary, "Android/media/com.tencent.mobileqq/Tencent/QQfile_recv"),
                File(primary, "Android/media/com.tencent.mobileqq/files/QQfile_recv"),
                File(primary, "Download/QQ"),
            )
        }
    }

    /** Android 11+ (and 16/17) store QQ/TIM downloads under Android/data (Root/Shizuku required). */
    private fun quickPrivilegedPaths(label: String, primary: File): List<File> = if (label == QUICK_LABEL_TIM) {
        listOf(
            File(primary, "Android/data/com.tencent.tim/Tencent/TIMfile_recv"),
            File(primary, "Android/data/com.tencent.tim/files/TIMfile_recv"),
            File(primary, "Android/data/com.tencent.tim/files/Tencent/TIMfile_recv"),
            File(primary, "Android/data/com.tencent.tim/TIMfile_recv"),
        )
    } else {
        listOf(
            File(primary, "Android/data/com.tencent.mobileqq/Tencent/QQfile_recv"),
            File(primary, "Android/data/com.tencent.mobileqq/files/QQfile_recv"),
            File(primary, "Android/data/com.tencent.mobileqq/files/Tencent/QQfile_recv"),
            File(primary, "Android/data/com.tencent.mobileqq/QQfile_recv"),
        )
    }

    /**
     * Resolve a path to the actual on-disk component casing. Some devices'
     * storage FUSE is case-insensitive, so `File(".../Tencent/...")` can open
     * while the tree's real path is `.../tencent/...`; jumping would then fail
     * to find/expand/highlight the tree row. Walks from a known anchor and
     * matches each segment case-insensitively. Runs on Dispatchers.IO only.
     */
    private fun listDirEntriesForCase(parent: String): List<Pair<String, Boolean>>? {
        val direct = try {
            File(parent).listFiles()?.map { it.name to it.isDirectory }
        } catch (_: Throwable) {
            null
        }
        if (!direct.isNullOrEmpty()) return direct
        if (PrivilegedFs.isRestricted(parent) || parent.endsWith("/Android") || parent.endsWith("/Android/data")) {
            if (PrivilegedFs.mode() != null) {
                val remote = try {
                    PrivilegedFs.list(parent)
                } catch (_: Throwable) {
                    null
                }
                if (remote != null) return remote.map { it.name to it.isDir }
            }
        }
        return direct
    }

    private fun resolvePathCaseInsensitive(
        path: String,
        cache: MutableMap<String, List<Pair<String, Boolean>>?>? = null,
    ): String? {
        if (ArchiveFs.isVirtual(path)) return null
        val primary = Environment.getExternalStorageDirectory()?.absolutePath?.trimEnd('/')
        val anchor = listOfNotNull(primary, workspaceDir.absolutePath)
            .filter { path == it || path.startsWith("$it/") }
            .maxByOrNull { it.length } ?: return null
        if (path == anchor) return anchor
        var cur = anchor
        val rest = path.substring(anchor.length).trimStart('/')
        for (seg in rest.split('/')) {
            if (seg.isEmpty()) continue
            val listing = if (cache != null) {
                if (cache.containsKey(cur)) {
                    cache[cur]
                } else {
                    val loaded = listDirEntriesForCase(cur)
                    cache[cur] = loaded
                    loaded
                }
            } else {
                listDirEntriesForCase(cur)
            }
            val match = listing?.firstOrNull { it.first == seg }
                ?: listing?.firstOrNull { it.first.equals(seg, ignoreCase = true) }
                ?: return null
            cur = "$cur/${match.first}"
        }
        return cur
    }

    private fun computeQuickFolders(): List<QuickFolder> {
        val out = ArrayList<QuickFolder>()
        rwModsDir()?.let { out.add(QuickFolder("RW mods", it.absolutePath)) }
        val primary = Environment.getExternalStorageDirectory() ?: return out
        // Safe here: this function always runs on Dispatchers.IO.
        val mode = PrivilegedFs.mode()
        val caseCache = HashMap<String, List<Pair<String, Boolean>>?>()

        fun directDir(candidates: List<File>): File? {
            for (c in candidates) {
                val actual = resolvePathCaseInsensitive(c.absolutePath, caseCache) ?: continue
                val ok = try {
                    File(actual).isDirectory
                } catch (_: Throwable) {
                    false
                }
                if (ok) return File(actual)
            }
            return null
        }

        fun privilegedDir(candidates: List<File>): File? {
            if (mode == null) return null
            for (c in candidates) {
                val actual = resolvePathCaseInsensitive(c.absolutePath, caseCache) ?: c.absolutePath
                try {
                    if (PrivilegedFs.stat(actual)?.isDir == true) return File(actual)
                } catch (_: Throwable) {
                }
            }
            return null
        }

        fun resolve(label: String): QuickFolder {
            val direct = quickDirectPaths(label, primary)
            directDir(direct)?.let { return QuickFolder(label, it.absolutePath, false) }
            val priv = quickPrivilegedPaths(label, primary)
            privilegedDir(priv)?.let { return QuickFolder(label, it.absolutePath, true) }
            // Not reachable yet: keep the modern Android/data path so a click can
            // request Shizuku/Root and retry automatically.
            return QuickFolder(label, priv.first().absolutePath, true)
        }

        out.add(resolve(QUICK_LABEL_TIM))
        out.add(resolve(QUICK_LABEL_QQ))
        return out
    }

    /**
     * Jump to a quick folder: resolve the real directory off the main thread,
     * expand its ancestors, then scroll the file tree to it. If the folder lives
     * in Android/data and no Root/Shizuku grant is available yet, ask for
     * Shizuku permission and retry automatically after the dialog returns.
     */
    fun onQuickFolderClick(q: QuickFolder) {
        if (quickFolderBusy) return
        scope.launch {
            val primary = Environment.getExternalStorageDirectory()?.absolutePath
            val inWorkspace = q.path == workspaceDir.absolutePath || q.path.startsWith("${workspaceDir.absolutePath}/")
            if (!allFilesGranted && !inWorkspace && primary != null &&
                (q.path == primary || q.path.startsWith("$primary/"))
            ) {
                toast("请先开启「所有文件访问」权限，再点击快捷目录")
                requestAllFilesAccess()
                return@launch
            }
            quickFolderBusy = true
            try {
                var resolved = withContext(Dispatchers.IO) { resolveQuickFolderPath(q) }
                if (resolved == null && q.needsPrivilege) {
                    PrivilegedFs.invalidateModeCache()
                    if (PrivilegedFs.mode() == null) {
                        pendingQuickFolder = q
                        if (PrivilegedFs.isShizukuBinderAlive()) {
                            if (PrivilegedFs.shizukuPermissionGranted()) {
                                resolved = withContext(Dispatchers.IO) { resolveQuickFolderPath(q) }
                            } else {
                                PrivilegedFs.ensurePermissionListener()
                                if (PrivilegedFs.requestShizukuPermission()) {
                                    toast("QQ/TIM 下载目录位于 Android/data，请在 Shizuku 弹窗中允许 endmce")
                                    return@launch
                                }
                                PrivilegedFs.invalidateModeCache()
                                resolved = withContext(Dispatchers.IO) { resolveQuickFolderPath(q) }
                            }
                        } else {
                            toast("QQ/TIM 下载目录位于 Android/data，请先用无线调试 / Root / Shizuku 授权")
                            privilegedDialog = true
                            return@launch
                        }
                    } else {
                        resolved = withContext(Dispatchers.IO) { resolveQuickFolderPath(q) }
                    }
                }
                if (resolved != null) {
                    pendingQuickFolder = null
                    navigateToDir(File(resolved))
                } else if (q.needsPrivilege) {
                    pendingQuickFolder = null
                    toast("目录不存在或无法访问：${q.path}")
                } else if (!allFilesGranted) {
                    toast("请先开启「所有文件访问」权限")
                    requestAllFilesAccess()
                } else {
                    toast("目录不存在或无法访问：${q.path}")
                }
            } finally {
                quickFolderBusy = false
            }
        }
    }

    private fun resolveQuickFolderPath(q: QuickFolder): String? {
        val primary = Environment.getExternalStorageDirectory()
        val caseCache = HashMap<String, List<Pair<String, Boolean>>?>()
        // Direct access first (public tencent/, Download/QQ, Android/media, workspace),
        // normalizing to the real component casing so tree expand/scroll/highlight match.
        val directActual = resolvePathCaseInsensitive(q.path, caseCache)
        if (directActual != null) {
            val ok = try {
                File(directActual).isDirectory
            } catch (_: Throwable) {
                false
            }
            if (ok) return directActual
        }
        if (q.needsPrivilege || PrivilegedFs.isRestricted(q.path)) {
            if (PrivilegedFs.mode() == null) return null
            val p = primary
            val candidates = ArrayList<String>()
            candidates.add(q.path)
            if (p != null && (q.label == QUICK_LABEL_TIM || q.label == QUICK_LABEL_QQ)) {
                for (f in quickPrivilegedPaths(q.label, p)) {
                    if (f.absolutePath !in candidates) candidates.add(f.absolutePath)
                }
            }
            for (path in candidates) {
                val actual = resolvePathCaseInsensitive(path, caseCache) ?: path
                try {
                    if (PrivilegedFs.stat(actual)?.isDir == true) return actual
                } catch (_: Throwable) {
                }
            }
            // The directory may have moved: list the package data dir and look
            // one level deeper for Tencent/<Download dir>.
            if (p != null) {
                val pkg = if (q.label == QUICK_LABEL_TIM) "com.tencent.tim" else "com.tencent.mobileqq"
                val wanted = if (q.label == QUICK_LABEL_TIM) setOf("timfile_recv", "tim") else setOf("qqfile_recv", "qq")
                val roots = listOf(
                    "Android/data/$pkg",
                    "Android/data/$pkg/files",
                    "Android/data/$pkg/files/Tencent",
                    "Android/data/$pkg/Tencent",
                )
                for (rel in roots) {
                    val rp = "$p/${rel.replace(" ", "")}"
                    val entries = try {
                        PrivilegedFs.list(rp)
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    for (e in entries) {
                        if (!e.isDir) continue
                        val nm = e.name.lowercase(Locale.ROOT)
                        if (nm in wanted) {
                            // Prefer the direct child (e.g. .../Tencent/QQfile_recv).
                            return e.path
                        }
                        if (nm == "tencent") {
                            val kids = try {
                                PrivilegedFs.list(e.path)
                            } catch (_: Throwable) {
                                null
                            }
                            val hit = kids?.firstOrNull { it.isDir && it.name.lowercase(Locale.ROOT) in wanted }
                            if (hit != null) return hit.path
                        }
                    }
                }
            }
        }
        return null
    }

    fun collapseAll() {
        expanded.clear()
        focusedDirPath = null
        rebuildTreeAsync()
        scope.launch {
            try {
                browserListState.scrollToItem(0)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------------------------------------------------------- files

    private fun File.isInside(root: File): Boolean {
        val r = root.absolutePath
        val p = absolutePath
        return p == r || p.startsWith("$r/")
    }

    private fun fallbackDir(): File {
        val primary = Environment.getExternalStorageDirectory()
        return if (allFilesGranted && primary != null && primary.isDirectory) primary else workspaceDir
    }

    fun activeDirTarget(): File {
        val d = activeDir
        // Never probe Android/data on the UI thread here: activeDir is only
        // assigned from validated directories (quick folders, tree clicks, init).
        val ok = try {
            d.isDirectory
        } catch (_: Throwable) {
            false
        } || ArchiveFs.isVirtual(d.absolutePath) ||
            (ArchiveFs.isArchiveFile(d.absolutePath) && try {
                d.isFile
            } catch (_: Throwable) {
                false
            }) ||
            PrivilegedFs.isRestricted(d.absolutePath)
        return if (ok) d else fallbackDir()
    }

    fun activeDirLabel(): String = activeDirTarget().absolutePath

    /** Friendly name for the current folder (storage place label / archive root / dir name). */
    fun activeDirTitle(): String {
        val p = activeDirLabel()
        browserPlaces().firstOrNull { it.path == p }?.let { return it.label }
        if (ArchiveFs.isVirtual(p)) {
            val entry = ArchiveFs.entryOf(p)
            if (entry.isEmpty()) {
                val arch = File(ArchiveFs.archiveOf(p)).name
                return arch + (if (arch.endsWith(".apk", ignoreCase = true)) "（安装包）" else "（压缩包）")
            }
            return entry.substringAfterLast('/')
        }
        return try {
            File(p).name.ifEmpty { p }
        } catch (_: Throwable) {
            p
        }
    }

    fun validateName(rawName: String): String? {
        val name = rawName.trim()
        if (name.isEmpty()) {
            toast("名称不能为空")
            return null
        }
        if (name == "." || name == ".." || name.any { it == '/' || it == '\\' || it == '\u0000' }) {
            toast("名称包含非法字符")
            return null
        }
        if (name.length > 200) {
            toast("名称过长")
            return null
        }
        return name
    }

    private fun isArchiveContainerPath(path: String): Boolean {
        if (ArchiveFs.isVirtual(path)) return ArchiveFs.isDir(path)
        if (ArchiveFs.isArchiveFile(path)) {
            return try {
                File(path).isFile
            } catch (e: Exception) {
                false
            }
        }
        return false
    }

    private fun archiveChildPath(dirPath: String, name: String): String = when {
        ArchiveFs.isVirtual(dirPath) -> "$dirPath/$name"
        ArchiveFs.isArchiveFile(dirPath) -> "$dirPath!/$name"
        else -> "$dirPath/$name"
    }

    fun createFile(rawName: String): File? {
        val name = validateName(rawName) ?: return null
        val dir = activeDirTarget()
        val dirPath = dir.absolutePath
        val archiveDir = isArchiveContainerPath(dirPath)
        val file = if (archiveDir) File(archiveChildPath(dirPath, name)) else File(dir, name)
        val targetPath = file.absolutePath
        if (existsPath(targetPath)) {
            toast("同名文件已存在")
            return null
        }
        if (archiveDir) {
            val (archive, entry) = ArchiveFs.split(targetPath)
            val ok = try {
                ArchiveFs.createEntry(archive, entry, false)
            } catch (e: Exception) {
                false
            }
            if (!ok) {
                toast("在压缩包中创建文件失败")
                return null
            }
            activeDir = dir
            recordDirVisit(dir.absolutePath)
            refreshTree()
            return file
        }
        return try {
            val restricted = PrivilegedFs.isRestricted(dirPath) || PrivilegedFs.isRestricted(targetPath)
            if (restricted) {
                if (PrivilegedFs.mode() == null) {
                    toast("需要授权访问（无线调试 / Root / Shizuku）才能写入此目录")
                    return null
                }
                if (!PrivilegedFs.writeBytes(targetPath, ByteArray(0))) {
                    toast("创建文件失败（可能没有写入权限）")
                    return null
                }
            } else {
                if (!dir.exists() && !dir.mkdirs()) {
                    toast("无法创建目录")
                    return null
                }
                if (!file.createNewFile()) {
                    toast("创建文件失败（可能没有写入权限）")
                    return null
                }
            }
            activeDir = dir
            focusedDirPath = dir.absolutePath
            recordDirVisit(dir.absolutePath)
            refreshTree()
            file
        } catch (e: Exception) {
            toast("创建文件失败：${e.message}")
            null
        }
    }

    /**
     * Called right after createFile succeeds: text-like files open in the
     * editor, while media / archive containers (or any other format the editor
     * should not force-open) simply stay in the refreshed file tree.
     */
    fun openCreatedFile(file: File) {
        val name = file.name
        if (ArchiveFs.isArchiveFileName(name) || mediaKindOf(name) != null) {
            refreshTree()
            toast("已创建 $name")
        } else {
            openFile(file)
        }
    }

    fun createFolder(rawName: String): File? {
        val name = validateName(rawName) ?: return null
        val dir = activeDirTarget()
        val dirPath = dir.absolutePath
        val archiveDir = isArchiveContainerPath(dirPath)
        val folder = if (archiveDir) File(archiveChildPath(dirPath, name)) else File(dir, name)
        val targetPath = folder.absolutePath
        if (existsPath(targetPath)) {
            toast("同名文件夹已存在")
            return null
        }
        if (archiveDir) {
            val (archive, entry) = ArchiveFs.split(targetPath)
            val ok = try {
                ArchiveFs.createEntry(archive, entry, true)
            } catch (e: Exception) {
                false
            }
            if (!ok) {
                toast("在压缩包中创建文件夹失败")
                return null
            }
            activeDir = dir
            focusedDirPath = dir.absolutePath
            recordDirVisit(dir.absolutePath)
            refreshTree()
            return folder
        }
        return try {
            val restricted = PrivilegedFs.isRestricted(dirPath) || PrivilegedFs.isRestricted(targetPath)
            val ok = if (restricted) {
                if (PrivilegedFs.mode() == null) {
                    toast("需要授权访问（无线调试 / Root / Shizuku）才能写入此目录")
                    return null
                }
                PrivilegedFs.mkdirs(targetPath)
            } else {
                folder.mkdirs()
            }
            if (!ok) {
                toast("创建文件夹失败（可能没有写入权限）")
                null
            } else {
                activeDir = dir
                focusedDirPath = dir.absolutePath
                recordDirVisit(dir.absolutePath)
                refreshTree()
                folder
            }
        } catch (e: Exception) {
            toast("创建文件夹失败：${e.message}")
            null
        }
    }

    private fun pathUnderPrefix(path: String, prefix: String): Boolean =
        path == prefix || path.startsWith("$prefix/") || path.startsWith("$prefix!/")

    /** Move expansion state, active directory and open tabs after a rename/move. */
    private fun relocatePath(oldPath: String, newPath: String) {
        val expKeys = expanded.keys.filter { pathUnderPrefix(it, oldPath) }.toList()
        for (k in expKeys) {
            val v = expanded[k]
            expanded.remove(k)
            if (v == true) expanded[newPath + k.substring(oldPath.length)] = true
        }
        rewriteDirHistory(oldPath, newPath)
        val focusNow = focusedDirPath
        if (focusNow != null && pathUnderPrefix(focusNow, oldPath)) {
            focusedDirPath = newPath + focusNow.substring(oldPath.length)
        }
        if (pathUnderPrefix(activeDir.absolutePath, oldPath)) {
            activeDir = File(newPath + activeDir.absolutePath.substring(oldPath.length))
        }
        val movedTabs = tabs.filter { pathUnderPrefix(it.path, oldPath) }
        for (tab in movedTabs) {
            val np = newPath + tab.path.substring(oldPath.length)
            val virtualOrTemp = tab.tempPath != null || ArchiveFs.isVirtual(np)
            if (!virtualOrTemp) {
                try {
                    NativeBridge.nativeRelocateDoc(tab.docId, np)
                    tab.path = np
                    tab.title = NativeBridge.nativeDocTitle(tab.docId)
                    tab.language = NativeBridge.nativeDocLanguage(tab.docId)
                } catch (e: Exception) {
                    tab.path = np
                    tab.title = File(np).name
                }
            } else {
                tab.path = np
                tab.title = File(np).name
            }
        }
        if (movedTabs.isNotEmpty()) scheduleRecoveryNow()
    }

    fun renameFile(file: File, rawName: String): Boolean {
        val name = validateName(rawName) ?: return false
        val oldPath = file.absolutePath
        val newPath = siblingPath(file, name)
        val target = File(newPath)
        if (oldPath == newPath) return true
        if (existsPath(newPath)) {
            toast("同名文件已存在")
            return false
        }
        if (ArchiveFs.isVirtual(oldPath)) {
            val (archive, oldEntry) = ArchiveFs.split(oldPath)
            val ok = try {
                if (ArchiveFs.isVirtual(newPath) && ArchiveFs.archiveOf(newPath) == archive) {
                    ArchiveFs.renameEntry(archive, oldEntry, ArchiveFs.entryOf(newPath))
                } else {
                    false
                }
            } catch (e: Exception) {
                false
            }
            if (!ok) {
                toast("压缩包内重命名失败")
                return false
            }
            relocatePath(oldPath, newPath)
            refreshTree()
            return true
        }
        val restricted = PrivilegedFs.isRestricted(oldPath) || PrivilegedFs.isRestricted(newPath)
        val ok = try {
            if (restricted) {
                if (PrivilegedFs.mode() == null) {
                    toast("需要授权访问（无线调试 / Root / Shizuku）")
                    return false
                }
                PrivilegedFs.move(oldPath, newPath)
            } else {
                var r = file.renameTo(target)
                if (!r) {
                    r = try {
                        if (isDirectoryPath(oldPath)) {
                            file.copyRecursively(target, overwrite = false)
                            file.deleteRecursively()
                        } else {
                            file.copyTo(target, overwrite = false)
                            file.delete()
                        }
                    } catch (e: Exception) {
                        false
                    }
                }
                r
            }
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            toast("重命名失败（可能没有写入权限）")
            return false
        }
        relocatePath(oldPath, newPath)
        refreshTree()
        return true
    }

    /** Path of a sibling with a new name (handles virtual archive paths). */
    fun siblingPath(file: File, newName: String): String {
        val p = file.absolutePath
        if (ArchiveFs.isVirtual(p)) {
            val (archive, entry) = ArchiveFs.split(p)
            val parentEntry = if (entry.contains('/')) entry.substringBeforeLast('/') else ""
            return if (parentEntry.isEmpty()) "$archive!/$newName" else "$archive!/$parentEntry/$newName"
        }
        val parent = p.substringBeforeLast('/', "")
        return if (parent.isEmpty()) newName else "$parent/$newName"
    }

    /** Open tabs affected by deleting `file` (the file itself or anything inside it). */
    fun tabsUnder(file: File): List<Int> {
        val path = file.absolutePath
        return tabs.indices.filter { pathUnderPrefix(tabs[it].path, path) }
    }

    fun deleteFile(file: File): Boolean {
        val affected = tabsUnder(file)
        for (idx in affected.sortedDescending()) closeTab(idx, force = true)
        val oldPath = file.absolutePath
        val archiveEntry = ArchiveFs.isVirtual(oldPath)
        val ok = try {
            if (archiveEntry) {
                val (archive, entry) = ArchiveFs.split(oldPath)
                ArchiveFs.deleteEntry(archive, entry)
            } else {
                val restricted = PrivilegedFs.isRestricted(oldPath)
                if (restricted) {
                    if (PrivilegedFs.mode() == null) {
                        toast("需要授权访问（无线调试 / Root / Shizuku）")
                        return false
                    }
                    PrivilegedFs.delete(oldPath)
                } else if (isDirectoryPath(oldPath) && !ArchiveFs.isArchiveFile(oldPath)) {
                    file.deleteRecursively()
                } else {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            toast("删除失败（可能没有权限或目录非空）")
            return false
        }
        val expKeys = expanded.keys.filter { pathUnderPrefix(it, oldPath) }.toList()
        for (k in expKeys) expanded.remove(k)
        if (pathUnderPrefix(activeDir.absolutePath, oldPath)) {
            activeDir = file.parentFile?.takeIf { isDirectoryPath(it.absolutePath) && !ArchiveFs.isVirtual(it.absolutePath) } ?: fallbackDir()
            recordDirVisit(activeDir.absolutePath)
        }
        val focusNow = focusedDirPath
        if (focusNow != null && pathUnderPrefix(focusNow, oldPath)) {
            focusedDirPath = activeDir.absolutePath
        }
        refreshTree()
        toast("已删除 ${file.name}")
        return true
    }

    private fun uniqueEntryPath(dirPath: String, name: String): String {
        fun join(n: String) = if (dirPath.endsWith("/")) dirPath + n else "$dirPath/$n"
        if (!existsPath(join(name))) return join(name)
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val cand = join("$base ($i)$ext")
            if (!existsPath(cand)) return cand
            i += 1
        }
    }

    private fun parentPathOf(path: String): String {
        if (ArchiveFs.isVirtual(path)) {
            val (archive, entry) = ArchiveFs.split(path)
            if (entry.isEmpty()) return archive.substringBeforeLast('/', "")
            val slash = entry.lastIndexOf('/')
            return if (slash < 0) "$archive!/" else "$archive!/${entry.substring(0, slash)}"
        }
        return path.substringBeforeLast('/', "")
    }

    private fun deletePathForOverwrite(path: String): Boolean {
        return try {
            if (ArchiveFs.isVirtual(path)) {
                val (a, e) = ArchiveFs.split(path)
                ArchiveFs.deleteEntry(a, e)
            } else if (PrivilegedFs.isRestricted(path) && !(try { File(path).isFile } catch (e: Exception) { false })) {
                PrivilegedFs.mode() != null && PrivilegedFs.delete(path)
            } else {
                val f = File(path)
                if (isDirectoryPath(path) && !ArchiveFs.isArchiveFile(path)) f.deleteRecursively() else f.delete()
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Read file bytes from local storage / archive virtual path / privileged bridge. */
    fun readPathBytes(path: String): ByteArray? = readAnyBytes(path)

    private fun readAnyBytes(path: String): ByteArray? {
        if (ArchiveFs.isVirtual(path)) return try {
            ArchiveFs.read(path)
        } catch (e: Exception) {
            null
        }
        val restricted = PrivilegedFs.isRestricted(path) && !(try { File(path).isFile } catch (e: Exception) { false })
        if (restricted) return try {
            PrivilegedFs.readBytes(path)
        } catch (e: Exception) {
            null
        }
        return try {
            File(path).readBytes()
        } catch (e: Exception) {
            null
        }
    }

    private fun writeAnyBytes(path: String, data: ByteArray, backup: Boolean): Boolean {
        if (ArchiveFs.isVirtual(path)) {
            val (archive, entry) = ArchiveFs.split(path)
            return ArchiveFs.writeEntry(archive, entry, data, backup = backup)
        }
        val restricted = PrivilegedFs.isRestricted(path) && !(try { File(path).isFile } catch (e: Exception) { false })
        if (restricted) {
            if (PrivilegedFs.mode() == null) return false
            if (backup && !path.endsWith(".bak", ignoreCase = true)) {
                try {
                    val old = PrivilegedFs.readBytes(path)
                    if (old != null && old.isNotEmpty()) PrivilegedFs.writeBytes(path + ".bak", old)
                } catch (e: Exception) {
                }
            }
            return PrivilegedFs.writeBytes(path, data)
        }
        return try {
            val f = File(path)
            if (backup && !path.endsWith(".bak", ignoreCase = true) && f.isFile && f.length() > 0) {
                f.copyTo(File(path + ".bak"), overwrite = true)
            }
            f.writeBytes(data)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Restore `<name>.bak` over its original file / archive entry. */
    fun restoreBackup(bakFile: File): Boolean {
        val bakPath = bakFile.absolutePath
        if (!bakPath.endsWith(".bak", ignoreCase = true)) {
            toast("不是 .bak 备份文件")
            return false
        }
        val targetPath = bakPath.dropLast(4)
        val data = readAnyBytes(bakPath) ?: run {
            toast("读取备份失败")
            return false
        }
        if (!writeAnyBytes(targetPath, data, backup = false)) {
            toast("复原失败")
            return false
        }
        val affected = tabs.indices.filter { pathUnderPrefix(tabs[it].path, targetPath) }
        for (idx in affected.sortedDescending()) closeTab(idx, force = true)
        // 复原后文件大小/修改时间可能与旧缓存键完全相同（同一秒内、字节数一样），
        // 必须主动清掉该路径的缩略图内存/磁盘缓存并递增 mediaReload，让列表立即重新解码。
        MediaThumbnails.invalidate(context, targetPath)
        mediaReload += 1
        refreshTree()
        toast("已复原 ${File(targetPath).name}")
        return true
    }

    private fun performCopy(src: String, dst: String): Boolean {
        if (ArchiveFs.isVirtual(src)) {
            if (isDirectoryPath(src)) return false
            val bytes = ArchiveFs.read(src) ?: return false
            return writeAnyBytes(dst, bytes, backup = false)
        }
        if (ArchiveFs.isVirtual(dst)) {
            if (isDirectoryPath(src)) return false
            val bytes = readAnyBytes(src) ?: return false
            val (a, e) = ArchiveFs.split(dst)
            return ArchiveFs.writeEntry(a, e, bytes, backup = false)
        }
        val restricted = PrivilegedFs.isRestricted(src) || PrivilegedFs.isRestricted(dst)
        if (restricted) {
            if (PrivilegedFs.mode() == null) return false
            if (isDirectoryPath(src)) return PrivilegedFs.copy(src, dst)
            val bytes = readAnyBytes(src) ?: return false
            return PrivilegedFs.writeBytes(dst, bytes)
        }
        return try {
            val s = File(src)
            val d = File(dst)
            if (isDirectoryPath(src) && !ArchiveFs.isArchiveFile(src)) {
                s.copyRecursively(d, overwrite = true)
            } else {
                s.copyTo(d, overwrite = true)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun performMove(src: String, dst: String): Boolean {
        if (ArchiveFs.isVirtual(src)) {
            return try {
                val (a, oldEntry) = ArchiveFs.split(src)
                if (ArchiveFs.isVirtual(dst)) {
                    val (b, newEntry) = ArchiveFs.split(dst)
                    if (a == b) {
                        ArchiveFs.renameEntry(a, oldEntry, newEntry)
                    } else {
                        val bytes = ArchiveFs.read(src) ?: return false
                        ArchiveFs.writeEntry(b, newEntry, bytes, backup = false) &&
                            ArchiveFs.deleteEntry(a, oldEntry)
                    }
                } else {
                    if (isDirectoryPath(src)) return false
                    val bytes = ArchiveFs.read(src) ?: return false
                    writeAnyBytes(dst, bytes, backup = false) && ArchiveFs.deleteEntry(a, oldEntry)
                }
            } catch (e: Exception) {
                false
            }
        }
        if (ArchiveFs.isVirtual(dst)) {
            if (isDirectoryPath(src)) return false
            val bytes = readAnyBytes(src) ?: return false
            val (b, newEntry) = ArchiveFs.split(dst)
            return try {
                ArchiveFs.writeEntry(b, newEntry, bytes, backup = false) && deletePathForOverwrite(src)
            } catch (e: Exception) {
                false
            }
        }
        val restricted = PrivilegedFs.isRestricted(src) || PrivilegedFs.isRestricted(dst)
        if (restricted) {
            if (PrivilegedFs.mode() == null) return false
            if (isDirectoryPath(src)) return PrivilegedFs.move(src, dst)
            val bytes = readAnyBytes(src) ?: return false
            return PrivilegedFs.writeBytes(dst, bytes) && PrivilegedFs.delete(src)
        }
        return try {
            val s = File(src)
            val d = File(dst)
            var r = s.renameTo(d)
            if (!r) {
                r = try {
                    if (isDirectoryPath(src) && !ArchiveFs.isArchiveFile(src)) {
                        s.copyRecursively(d, overwrite = true)
                        s.deleteRecursively()
                    } else {
                        s.copyTo(d, overwrite = true)
                        s.delete()
                    }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            r
        } catch (e: Exception) {
            false
        }
    }

    /** Existing destination entry with the same name (for conflict prompts), or null. */
    fun existingTargetFor(file: File, destDir: File): File? {
        val destPath = destDir.absolutePath
        if (!isDirectoryPath(destPath)) return null
        val baseName = if (ArchiveFs.isVirtual(file.absolutePath)) {
            ArchiveFs.entryOf(file.absolutePath).substringAfterLast('/')
        } else {
            file.name
        }
        val candidate = if (destPath.endsWith("/")) destPath + baseName else "$destPath/$baseName"
        return if (existsPath(candidate)) File(candidate) else null
    }

    /**
     * Copy or move into destDir with an explicit conflict policy:
     * overwrite=true → replace existing; keepBoth=true → auto-rename `name (1)`.
     */
    fun copyOrMoveResolved(file: File, destDir: File, isMove: Boolean, overwrite: Boolean, keepBoth: Boolean): Boolean {
        val destPath = destDir.absolutePath
        if (!isDirectoryPath(destPath)) {
            toast("目标目录不可用")
            return false
        }
        val src = file.absolutePath
        val baseName = if (ArchiveFs.isVirtual(src)) ArchiveFs.entryOf(src).substringAfterLast('/') else file.name
        var dst = if (destPath.endsWith("/")) destPath + baseName else "$destPath/$baseName"
        if (isMove) {
            if (parentPathOf(src) == destPath) {
                toast("已在该目录中")
                return true
            }
            if (dst == src || destPath == src || destPath.startsWith("$src/")) {
                toast("不能移动到自身或子目录")
                return false
            }
        }
        if (existsPath(dst)) {
            when {
                !isMove && dst == src -> {
                    dst = uniqueEntryPath(destPath, baseName)
                }
                overwrite -> {
                    val affected = tabs.indices.filter { pathUnderPrefix(tabs[it].path, dst) }
                    for (i in affected.sortedDescending()) closeTab(i, force = true)
                    if (!deletePathForOverwrite(dst)) {
                        toast("无法覆盖已有项目")
                        return false
                    }
                }
                keepBoth -> dst = uniqueEntryPath(destPath, baseName)
                else -> {
                    toast("目标已存在同名项目")
                    return false
                }
            }
        }
        val ok = try {
            if (isMove) performMove(src, dst) else performCopy(src, dst)
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            toast(if (isMove) "移动失败（可能没有权限）" else "复制失败（可能没有权限）")
            return false
        }
        if (isMove) relocatePath(src, dst)
        ensureExpandedChain(destDir)
        refreshTree()
        toast((if (isMove) "已移动到 " else "已复制到 ") + destDir.name)
        return true
    }

    /** Copy a file/folder into destDir (keeps both by default). */
    fun copyTo(file: File, destDir: File): Boolean =
        copyOrMoveResolved(file, destDir, isMove = false, overwrite = false, keepBoth = true)

    /** Move a file/folder into destDir (errors on conflict; UI uses copyOrMoveResolved). */
    fun moveTo(file: File, destDir: File): Boolean =
        copyOrMoveResolved(file, destDir, isMove = true, overwrite = false, keepBoth = false)

    /** Existing rename target for conflict prompting, or null when free/invalid. */
    fun renameConflict(file: File, rawName: String): File? {
        val valid = rawName.trim()
        if (valid.isEmpty() || valid == "." || valid == ".." ||
            valid.any { it == '/' || it == '\\' || it == '\u0000' }
        ) return null
        val newPath = siblingPath(file, valid)
        if (newPath == file.absolutePath) return null
        return if (existsPath(newPath)) File(newPath) else null
    }

    fun renameFileResolved(file: File, rawName: String, overwrite: Boolean, keepBoth: Boolean): Boolean {
        val name = validateName(rawName) ?: return false
        val oldPath = file.absolutePath
        var finalPath = siblingPath(file, name)
        if (finalPath != oldPath && existsPath(finalPath)) {
            when {
                overwrite -> {
                    if (!deletePathForOverwrite(finalPath)) {
                        toast("无法覆盖已有项目")
                        return false
                    }
                }
                keepBoth -> {
                    val parent = parentPathOf(oldPath)
                    finalPath = uniqueEntryPath(parent, File(finalPath).name)
                }
                else -> return false
            }
        }
        return renameFile(file, File(finalPath).name)
    }

    /** File/directory details for the properties dialog. */
    fun fileDetails(file: File): FileDetails {
        val path = file.absolutePath
        if (ArchiveFs.isVirtual(path)) {
            val (archive, entry) = ArchiveFs.split(path)
            val st = try {
                ArchiveFs.stat(archive, entry)
            } catch (e: Exception) {
                null
            }
            val exists = st != null
            val isDir = st?.isDir == true
            val children = if (isDir && exists) {
                try {
                    ArchiveFs.listPath(path)?.size ?: 0
                } catch (e: Exception) {
                    0
                }
            } else 0
            val nm = File(path).name
            return FileDetails(
                name = nm,
                path = path,
                isDir = isDir,
                exists = exists,
                size = st?.size ?: 0L,
                created = 0L,
                modified = st?.modified ?: 0L,
                readable = exists,
                writable = exists,
                executable = false,
                hidden = nm.startsWith("."),
                childCount = children,
                typeLabel = typeLabelFor(nm, isDir) + " · 压缩包内",
                privileged = true,
            )
        }
        val restricted = PrivilegedFs.isRestricted(path)
        val directExists = try {
            file.exists()
        } catch (e: Exception) {
            false
        }
        if (restricted && !directExists) {
            val st = try {
                PrivilegedFs.stat(path)
            } catch (e: Exception) {
                null
            }
            val exists = st != null
            val isDir = st?.isDir == true
            val children = if (isDir && exists) {
                try {
                    PrivilegedFs.list(path)?.size ?: 0
                } catch (e: Exception) {
                    0
                }
            } else 0
            val mode = PrivilegedFs.mode()
            return FileDetails(
                name = file.name,
                path = path,
                isDir = isDir,
                exists = exists,
                size = st?.size ?: 0L,
                created = 0L,
                modified = st?.modified ?: 0L,
                readable = mode != null && exists,
                writable = mode != null && exists,
                executable = false,
                hidden = file.name.startsWith("."),
                childCount = children,
                typeLabel = typeLabelFor(file.name, isDir),
                privileged = true,
            )
        }
        val isDir = try {
            file.isDirectory
        } catch (e: Exception) {
            false
        }
        val size = try {
            if (isDir) 0L else file.length()
        } catch (e: Exception) {
            0L
        }
        val modified = try {
            file.lastModified()
        } catch (e: Exception) {
            0L
        }
        val children = if (isDir) {
            try {
                file.listFiles()?.size ?: 0
            } catch (e: Exception) {
                0
            }
        } else 0
        return FileDetails(
            name = file.name,
            path = path,
            isDir = isDir,
            exists = directExists,
            size = size,
            created = if (directExists) resolveCreatedTimeForPath(path) else 0L,
            modified = modified,
            readable = try { file.canRead() } catch (e: Exception) { false },
            writable = try { file.canWrite() } catch (e: Exception) { false },
            executable = try { file.canExecute() } catch (e: Exception) { false },
            hidden = try { file.isHidden } catch (e: Exception) { file.name.startsWith(".") },
            childCount = children,
            typeLabel = if (!isDir && ArchiveFs.isArchiveFile(path)) "压缩包（RW 模组包）" else typeLabelFor(file.name, isDir),
            privileged = false,
        )
    }

    /**
     * Detailed info for the 「详细」 panel and the properties dialog. Runs the
     * potentially slow MediaStore lookup / recursive folder walk off the main
     * thread; callers can cancel by leaving composition.
     */
    suspend fun loadDetails(file: File): DetailedInfo = withContext(Dispatchers.IO) {
        val details = fileDetails(file)
        val directoryLike = isDirectoryPath(details.path) || details.isDir
        val stats = when {
            !details.exists -> DirectoryStats()
            directoryLike -> computeDirectoryStats(details.path)
            else -> DirectoryStats(
                totalBytes = details.size,
                fileCount = 1,
                dirCount = 0,
                complete = true,
            )
        }
        DetailedInfo(details, stats, directoryLike)
    }

    suspend fun loadActiveDirDetails(): DetailedInfo = loadDetails(File(activeDirLabel()))

    private suspend fun computeDirectoryStats(rootPath: String): DirectoryStats = withContext(Dispatchers.IO) {
        val started = SystemClock.elapsedRealtime()
        var bytes = 0L
        var files = 0
        var dirs = 0
        var complete = true
        val stack = ArrayDeque<Pair<String, Int>>()
        stack.add(rootPath to 0)
        val visited = HashSet<String>()
        val maxEntries = 200_000
        while (stack.isNotEmpty()) {
            ensureActive()
            if (files + dirs >= maxEntries || SystemClock.elapsedRealtime() - started > 8000L) {
                complete = false
                break
            }
            val (path, depth) = stack.removeLast()
            if (depth > 64 || !visited.add(path)) {
                complete = false
                continue
            }
            val entries = listEntries(path)
            if (entries == null) {
                complete = false
                continue
            }
            for (e in entries) {
                if (e.name == ".seeded") continue
                if (e.isDir) {
                    dirs++
                    stack.add(e.path to depth + 1)
                } else {
                    files++
                    if (e.size > 0L) bytes += e.size
                }
            }
        }
        DirectoryStats(bytes, files, dirs, complete)
    }

    private fun typeLabelFor(name: String, isDir: Boolean): String {
        if (isDir) return "文件夹"
        val ext = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
        return if (ext.isEmpty()) "文件" else "$ext 文件"
    }

    /** Return a readable local copy for sharing (Android/data files are copied to cache). */
    fun prepareShareFile(file: File): File? {
        val path = file.absolutePath
        val restricted = PrivilegedFs.isRestricted(path) && !(try { file.exists() } catch (e: Exception) { false })
        if (!restricted) {
            return if (try { file.exists() } catch (e: Exception) { false }) file else null
        }
        if (PrivilegedFs.mode() == null) {
            toast("需要授权访问（无线调试 / Root / Shizuku）")
            return null
        }
        val bytes = try {
            PrivilegedFs.readBytes(path)
        } catch (e: Exception) {
            null
        } ?: return null
        return try {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val out = File(dir, file.name)
            out.writeBytes(bytes)
            out
        } catch (e: Exception) {
            toast("准备分享失败：${e.message}")
            null
        }
    }

    // ------------------------------------------------------------- bookmarks

    fun isBookmarked(path: String): Boolean = bookmarks.any { it.path == path }

    fun addBookmark(path: String, name: String, isDir: Boolean) {
        if (bookmarks.any { it.path == path }) {
            toast("已在书签中")
            return
        }
        bookmarks.add(Bookmark(path, name, isDir))
        saveBookmarks()
        toast("已添加书签：$name")
    }

    fun removeBookmark(path: String) {
        val idx = bookmarks.indexOfFirst { it.path == path }
        if (idx >= 0) {
            bookmarks.removeAt(idx)
            saveBookmarks()
        }
    }

    fun moveBookmark(from: Int, to: Int) {
        if (from == to || from !in bookmarks.indices || to !in bookmarks.indices) return
        val item = bookmarks.removeAt(from)
        bookmarks.add(to, item)
        saveBookmarks()
    }

    private fun saveBookmarks() {
        val text = bookmarks.joinToString("\n") { b ->
            val dir = if (b.isDir) "1" else "0"
            val nameB64 = Base64.encodeToString(b.name.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val pathB64 = Base64.encodeToString(b.path.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            "$dir|$nameB64|$pathB64"
        }
        prefs.edit().putString("bookmarks", text).apply()
    }

    private fun loadBookmarks() {
        val text = prefs.getString("bookmarks", "") ?: ""
        if (text.isEmpty()) return
        for (line in text.lineSequence()) {
            if (line.isEmpty()) continue
            val parts = line.split('|')
            if (parts.size != 3) continue
            try {
                val isDir = parts[0] == "1"
                val name = String(Base64.decode(parts[1], Base64.NO_WRAP), Charsets.UTF_8)
                val path = String(Base64.decode(parts[2], Base64.NO_WRAP), Charsets.UTF_8)
                if (path.isNotEmpty()) bookmarks.add(Bookmark(path, name, isDir))
            } catch (e: Exception) {
                // Skip a corrupted bookmark line.
            }
        }
    }

    fun importUri(uri: Uri) {
        try {
            var name = "imported.txt"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) {
                        c.getString(i)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                }
            }
            name = name.replace('/', '_').replace('\\', '_').trim().ifEmpty { "imported.txt" }
            val dir = activeDirTarget()
            val target = uniqueFile(dir, name)
            val input = context.contentResolver.openInputStream(uri)
            if (input == null) {
                toast("无法读取所选文件")
                return
            }
            val targetPath = target.absolutePath
            if (PrivilegedFs.isRestricted(targetPath)) {
                if (PrivilegedFs.mode() == null) {
                    toast("需要授权访问（无线调试 / Root / Shizuku）")
                    return
                }
                input.use { ins -> PrivilegedFs.writeBytes(targetPath, ins.readBytes()) }
            } else {
                input.use { ins -> target.outputStream().use { out -> ins.copyTo(out) } }
            }
            activeDir = dir
            focusedDirPath = dir.absolutePath
            recordDirVisit(dir.absolutePath)
            refreshTree()
            toast("已导入 ${target.name} → ${dir.name}")
        } catch (e: Exception) {
            toast("导入失败：${e.message}")
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        val dirPath = dir.absolutePath
        fun join(n: String) = if (dirPath.endsWith("/")) dirPath + n else "$dirPath/$n"
        var candidate = File(join(name))
        if (!existsPath(candidate.absolutePath)) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            candidate = File(join("$base ($i)$ext"))
            if (!existsPath(candidate.absolutePath)) return candidate
            i += 1
        }
    }

    // ---------------------------------------------------------------- tabs

    fun openFile(file: File): Boolean {
        val path = file.absolutePath
        val exists = existsPath(path)
        if (!exists) {
            toast("文件不存在")
            return false
        }
        if (ArchiveFs.isVirtual(path)) return openVirtualFile(file)
        if (ArchiveFs.isArchiveFile(path)) return openArchiveRoot(file)
        if (isDirectoryPath(path)) {
            toast("文件不存在")
            return false
        }
        if (path.endsWith(".dex", ignoreCase = true)) return openDexViewer(path)
        val directFile = try {
            file.isFile
        } catch (e: Exception) {
            false
        }
        val restricted = PrivilegedFs.isRestricted(path) && !directFile
        val mediaKind = mediaKindOf(file.name)
        if (mediaKind != null) {
            captureMediaReturnTarget()
            if (restricted) {
                if (PrivilegedFs.mode() == null) {
                    toast("需要授权访问（无线调试 / Root / Shizuku）才能打开此媒体文件")
                    return false
                }
                val bytes = try {
                    PrivilegedFs.readBytes(path)
                } catch (e: Exception) {
                    null
                }
                if (bytes == null) {
                    toast("无法读取文件")
                    return false
                }
                val cacheDir = File(context.cacheDir, "privmedia").apply { mkdirs() }
                val tmp = File(cacheDir, file.name)
                return try {
                    tmp.writeBytes(bytes)
                    mediaPath = tmp.absolutePath
                    mediaSourcePath = path
                    this.mediaKind = mediaKind
                    mediaReadOnly = false
                    screen = "media"
                    true
                } catch (e: Exception) {
                    toast("无法打开媒体文件")
                    false
                }
            }
            mediaPath = path
            mediaSourcePath = path
            this.mediaKind = mediaKind
            mediaReadOnly = false
            screen = "media"
            return true
        }
        val existing = tabs.indexOfFirst { it.path == path }
        if (existing >= 0) {
            activeTab = existing
            screen = "editor"
            scheduleRecoveryNow()
            return true
        }
        if (restricted) {
            if (PrivilegedFs.mode() == null) {
                toast("Android/data 受系统限制：请先授权访问（无线调试 / Root / Shizuku）")
                return false
            }
            val bytes = try {
                PrivilegedFs.readBytes(path)
            } catch (e: Exception) {
                null
            }
            if (bytes == null) {
                toast("无法读取文件：$path")
                return false
            }
            return try {
                val cacheDir = File(context.cacheDir, "privdocs").apply { mkdirs() }
                val tmp = File(cacheDir, "${System.nanoTime()}_${file.name}")
                tmp.writeBytes(bytes)
                val id = NativeBridge.nativeOpenFile(tmp.absolutePath)
                val language = NativeBridge.nativeDocLanguage(id)
                tabs.add(TabItem(id, file.name, path, language).apply { tempPath = tmp.absolutePath })
                activeTab = tabs.size - 1
                screen = "editor"
                scheduleRecoveryNow()
                true
            } catch (e: Exception) {
                toast(e.message ?: "无法打开文件")
                false
            }
        }
        return try {
            val id = NativeBridge.nativeOpenFile(path)
            val title = NativeBridge.nativeDocTitle(id)
            val language = NativeBridge.nativeDocLanguage(id)
            tabs.add(TabItem(id, title, path, language))
            activeTab = tabs.size - 1
            screen = "editor"
            scheduleRecoveryNow()
            true
        } catch (e: Exception) {
            toast(e.message ?: "无法打开文件")
            false
        }
    }

    /** Open a file stored inside a `.rwmod` / `.zip` archive via a cached copy. */
    private fun openVirtualFile(file: File): Boolean {
        val path = file.absolutePath
        val name = file.name
        val existing = tabs.indexOfFirst { it.path == path }
        if (existing >= 0) {
            activeTab = existing
            screen = "editor"
            scheduleRecoveryNow()
            return true
        }
        if (name.endsWith(".dex", ignoreCase = true)) return openDexViewer(path)
        val bytes = try {
            ArchiveFs.read(path)
        } catch (e: Exception) {
            null
        }
        if (bytes == null) {
            toast("无法读取压缩包内文件")
            return false
        }
        val mediaKind = mediaKindOf(name)
        if (mediaKind != null) {
            captureMediaReturnTarget()
            return try {
                val cacheDir = File(context.cacheDir, "archivemedia").apply { mkdirs() }
                val tmp = File(cacheDir, name)
                tmp.writeBytes(bytes)
                mediaPath = tmp.absolutePath
                mediaSourcePath = path
                this.mediaKind = mediaKind
                mediaReadOnly = GameApkSample.isSamplePath(context, path)
                screen = "media"
                true
            } catch (e: Exception) {
                toast("无法打开媒体文件")
                false
            }
        }
        return try {
            val cacheDir = File(context.cacheDir, "archive_edit").apply { mkdirs() }
            val tmp = File(cacheDir, "${System.nanoTime()}_$name")
            tmp.writeBytes(bytes)
            val id = NativeBridge.nativeOpenFile(tmp.absolutePath)
            val language = NativeBridge.nativeDocLanguage(id)
            tabs.add(TabItem(id, name, path, language).apply { tempPath = tmp.absolutePath })
            activeTab = tabs.size - 1
            screen = "editor"
            scheduleRecoveryNow()
            true
        } catch (e: Exception) {
            toast(e.message ?: "无法打开文件")
            false
        }
    }

    // ------------------------------------------------------ apk / dex viewing

    /** Open an archive (zip/rwmod/apk, read-only for apk) at its virtual root in the tree. */
    fun openArchiveRoot(file: File): Boolean {
        val path = file.absolutePath
        if (!ArchiveFs.isArchiveFile(path) || !existsPath(path)) return false
        maybeBackupGameApk(file)
        activeDir = file
        focusedDirPath = path
        recordDirVisit(path)
        rebuildTreeAsync(scrollToPath = path)
        screen = "browser"
        return true
    }

    /** Browse the private game-APK sample as an archive root in the file tree. */
    fun openGameApkSampleBrowser(): Boolean {
        val s = GameApkSample.latest(context) ?: return false
        return openArchiveRoot(s)
    }

    private fun maybeBackupGameApk(file: File) {
        if (!file.name.endsWith(".apk", ignoreCase = true)) return
        if (!file.isFile) return
        scope.launch(Dispatchers.IO) {
            try {
                if (!GameApkSample.isRwApk(file)) return@launch
                val saved = GameApkSample.saveFile(context, file, file.name)
                if (saved != null) {
                    withContext(Dispatchers.Main) {
                        toast("已备份游戏安装包样品：${file.name}")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun openDexViewer(path: String): Boolean {
        if (!existsPath(path)) {
            toast("文件不存在")
            return false
        }
        captureMediaReturnTarget()
        dexReturnScreen = mediaReturnScreen
        dexSourcePath = path
        screen = "dex"
        return true
    }

    fun leaveDex() {
        dexSourcePath = null
        screen = if (dexReturnScreen == "editor" && tabs.isNotEmpty()) "editor" else "browser"
    }

    // ------------------------------------------------------ built-in browser

    /** Open the built-in Chromium browser screen (optionally navigating to [initialUrl]). */
    fun openBrowser(initialUrl: String? = null) {
        BrowserHub.onToast = { toast(it) }
        BrowserHub.open(context, initialUrl)
        screen = "web"
    }

    fun leaveBrowser() {
        BrowserHub.close()
        screen = "browser"
    }

    fun closeTab(index: Int, force: Boolean = false) {
        val tab = tabs.getOrNull(index) ?: return
        if (!force && tab.dirty) return
        try {
            NativeBridge.nativeCloseDoc(tab.docId)
        } catch (e: Exception) {
            // Closing an already-missing native doc is harmless.
        }
        tab.tempPath?.let { p ->
            try {
                File(p).delete()
            } catch (e: Exception) {
                // Ignore temp cleanup errors.
            }
        }
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            activeTab = 0
            screen = "browser"
        } else if (index < activeTab) {
            activeTab -= 1
        } else if (activeTab >= tabs.size) {
            activeTab = tabs.size - 1
        }
        scheduleRecoveryNow()
    }

    /** Snapshot the on-disk previous version to `<file>.bak` before a direct save overwrites it. */
    private fun backupDirectBeforeSave(tab: TabItem) {
        if (!tab.dirty) return
        if (tab.tempPath != null) return
        val p = tab.path
        if (p.endsWith(".bak", ignoreCase = true)) return
        if (ArchiveFs.isVirtual(p) || PrivilegedFs.isRestricted(p)) return
        try {
            val f = File(p)
            if (f.isFile && f.length() > 0) {
                f.copyTo(File(p + ".bak"), overwrite = true)
            }
        } catch (e: Exception) {
            // Backup failure must never block saving.
        }
    }

    /** Write a cached/archive copy back to its real path (root, Shizuku or archive entry). */
    private fun flushRemoteTab(tab: TabItem): Boolean {
        val tmp = tab.tempPath ?: return true
        val bytes = try {
            File(tmp).readBytes()
        } catch (e: Exception) {
            toast("读取临时文件失败：${e.message}")
            return false
        }
        if (ArchiveFs.isVirtual(tab.path)) {
            return try {
                val (archive, entry) = ArchiveFs.split(tab.path)
                val ok = ArchiveFs.writeEntry(archive, entry, bytes, backup = true)
                if (!ok) toast("写回压缩包失败：${tab.title}") else refreshTree()
                ok
            } catch (e: Exception) {
                toast("写回压缩包失败：${e.message}")
                false
            }
        }
        return try {
            if (PrivilegedFs.mode() == null) {
                toast("写回失败：${tab.path}")
                return false
            }
            if (!tab.path.endsWith(".bak", ignoreCase = true)) {
                try {
                    val old = PrivilegedFs.readBytes(tab.path)
                    if (old != null && old.isNotEmpty()) {
                        PrivilegedFs.writeBytes(tab.path + ".bak", old)
                    }
                } catch (e: Exception) {
                }
            }
            if (!PrivilegedFs.writeBytes(tab.path, bytes)) {
                toast("写回失败：${tab.path}")
                false
            } else {
                refreshTree()
                true
            }
        } catch (e: Exception) {
            toast("写回失败：${e.message}")
            false
        }
    }

    fun saveTab(tab: TabItem): Boolean {
        return try {
            backupDirectBeforeSave(tab)
            NativeBridge.nativeSaveDoc(tab.docId)
            val ok = flushRemoteTab(tab)
            tab.dirty = NativeBridge.nativeDocDirty(tab.docId)
            scheduleRecoveryNow()
            RwUnitCatalog.invalidateModCache()
            if (ok) toast("已保存 ${tab.title}") else toast("已保存到本地缓存，但写回原文件失败")
            ok
        } catch (e: Exception) {
            toast(e.message ?: "保存失败")
            false
        }
    }

    fun saveAll() {
        var saved = 0
        for (tab in tabs) {
            if (tab.dirty) {
                try {
                    backupDirectBeforeSave(tab)
                    NativeBridge.nativeSaveDoc(tab.docId)
                    if (!flushRemoteTab(tab)) return
                    tab.dirty = NativeBridge.nativeDocDirty(tab.docId)
                    saved += 1
                } catch (e: Exception) {
                    toast("保存 ${tab.title} 失败：${e.message}")
                    return
                }
            }
        }
        scheduleRecoveryNow()
        RwUnitCatalog.invalidateModCache()
        toast(if (saved == 0) "没有需要保存的修改" else "已保存 $saved 个文件")
    }

    /** Export the document text (UTF-8) to a SAF uri chosen by the user. */
    fun exportDocToUri(uri: Uri, docId: Long): Boolean {
        return try {
            val n = NativeBridge.nativeDocCharCount(docId)
            val text = NativeBridge.nativeGetText(docId, 0, n)
            val out = context.contentResolver.openOutputStream(uri, "wt")
            if (out == null) {
                toast("无法写入目标文件")
                return false
            }
            out.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
            toast("已导出")
            true
        } catch (e: Exception) {
            toast("导出失败：${e.message}")
            false
        }
    }

    fun languages(): List<Pair<String, String>> {
        return try {
            NativeBridge.nativeLanguageList()
                .split("\n")
                .mapNotNull { line ->
                    val i = line.indexOf('|')
                    if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
                }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // -------------------------------------------------------------- seeding

    private fun seedIfNeeded() {
        try {
            workspaceDir.mkdirs()
            val samples = File(workspaceDir, "samples")
            samples.mkdirs()
            val marker = File(workspaceDir, ".seeded")
            if (marker.exists()) {
                // Files added to the seed set after the first run.
                writeIfMissing(File(samples, "tank.ini"), SAMPLE_RW_INI)
                return
            }
            writeIfMissing(File(workspaceDir, "welcome.md"), SAMPLE_WELCOME)
            writeIfMissing(File(samples, "main.rs"), SAMPLE_RUST)
            writeIfMissing(File(samples, "Main.kt"), SAMPLE_KOTLIN)
            writeIfMissing(File(samples, "app.ts"), SAMPLE_TS)
            writeIfMissing(File(samples, "script.py"), SAMPLE_PYTHON)
            writeIfMissing(File(samples, "data.json"), SAMPLE_JSON)
            writeIfMissing(File(samples, "index.html"), SAMPLE_HTML)
            writeIfMissing(File(samples, "notes.txt"), SAMPLE_NOTES)
            writeIfMissing(File(samples, "tank.ini"), SAMPLE_RW_INI)
            writeIfMissing(File(samples, "long_demo.rs"), buildLongDemo())
            marker.writeText("1")
        } catch (e: Exception) {
            // Seeding is best-effort; an empty workspace is still usable.
        }
    }

    private fun writeIfMissing(file: File, content: String) {
        if (!file.exists()) file.writeText(content, Charsets.UTF_8)
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return ""
    return try {
        SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date(ms))
    } catch (e: Exception) {
        ""
    }
}

private const val LONG_DEMO_LINES = 15000

private fun buildLongDemo(): String {
    val sb = StringBuilder(1_800_000)
    sb.append("// 超长文件高亮演示：").append(LONG_DEMO_LINES).append(" 行 Rust 代码\n")
    sb.append("// 行缓存只重算改动行；视口以外的行不渲染，也不请求 token\n\n")
    sb.append("use std::collections::HashMap;\n\n")
    sb.append("#[derive(Debug, Clone)]\n")
    sb.append("pub struct Record {\n")
    sb.append("    pub id: u32,\n")
    sb.append("    pub name: String,\n")
    sb.append("    pub score: f64,\n")
    sb.append("}\n\n")
    sb.append("pub fn build_records() -> Vec<Record> {\n")
    sb.append("    let mut out = Vec::with_capacity(").append(LONG_DEMO_LINES).append(");\n")
    for (i in 0 until LONG_DEMO_LINES) {
        sb.append("    out.push(Record { id: ").append(i)
            .append(", name: \"record_").append(i).append("\".to_string(), score: ")
            .append(i % 100).append(".5 }); // 记录 #").append(i)
            .append("：超长文档里的普通一行\n")
    }
    sb.append("    out\n}\n")
    return sb.toString()
}

private val SAMPLE_WELCOME = """
# endmce

**end Modular code editor** · 安卓 · Rust 内核 · ZCode 风格界面

## 现在能做什么

| 功能 | 说明 |
| --- | --- |
| 展开式文件树 | 内部存储 + 应用工作区，点文件夹展开/收起，逐级浏览全部文件 |
| 全盘管理 | 授予「所有文件访问」后可浏览、新建、重命名、删除设备上的任意文件（受系统限制的目录除外） |
| 多标签编辑 | 打开多个文件，标签可切换 / 关闭 |
| 增量高亮 | Rust、Kotlin、Java、JS、TS、Python、C/C++、Go、C#、JSON、HTML/XML、Markdown、Shell… |
| 撤销 / 重做 | 连续输入与退格自动合并；保存点精确判定未保存状态 |
| 查找 | 大小写敏感开关、全部匹配高亮、上一个 / 下一个 |
| 编码 | 自动识别 UTF-8 / GB18030 / UTF-16，保存时保留原编码与 BOM |
| 超长文件 | samples/long_demo.rs 是 15000 行的演示文件 |

## 操作

- 点文件夹展开 / 收起，同时把它设为「操作目录」；点文件直接打开
- 长按任意条目：新建 / 重命名 / 删除 / 刷新
- 顶部工具栏：新建文件、新建文件夹、从系统文件管理器导入（导入到操作目录）
- 编辑页右上角：撤销、重做、查找、保存、更多（切换语言 / 导出 / 关闭）
- 底部快捷键条：Tab、方向键、括号与常用符号
""".trimIndent() + "\n"

private val SAMPLE_RUST = """
//! endmce 示例：Rust 语法高亮
use std::collections::HashMap;

#[derive(Debug, Clone)]
pub struct Sample<'a> {
    pub name: &'a str,
    pub value: f64,
}

/* 块注释可以
   跨越多行 */
pub fn main() {
    let mut map: HashMap<&str, u32> = HashMap::new();
    for (i, ch) in "endmce".chars().enumerate() {
        map.insert("k", i as u32 + ch as u32);
    }
    let raw = r#"raw string"#;
    let nums = [0x1F, 0b1010, 1_000, 3.14e-2];
    println!("hello endmce! {:?} {} {}", map.len(), nums.len(), raw);
    let Some(v) = map.get("k") else { return; };
    assert!(*v > 0, "v 必须大于 0");
}
""".trimIndent() + "\n"

private val SAMPLE_KOTLIN = """
// endmce 示例：Kotlin
package demo

import kotlin.math.max

@JvmInline
value class Score(val value: Int)

data class Player(
    val name: String,
    val score: Score,
)

fun topScore(players: List<Player>): Int {
    val best = players.maxOfOrNull { it.score.value } ?: 0
    // 单行注释
    return max(best, 0)
}

fun main() {
    val players = listOf(Player("小明", Score(96)), Player("endmce", Score(100)))
    println("最高分 = ${'$'}{topScore(players)}")
}
""".trimIndent() + "\n"

private val SAMPLE_TS = """
// endmce 示例：TypeScript
interface Note {
  id: number;
  title: string;
  tags: string[];
}

const notes: Note[] = [
  { id: 1, title: "增量高亮", tags: ["rust", "tree"] },
  { id: 2, title: "ZCode 风格", tags: ["ui", "dark"] },
];

function describe(note: Note): string {
  const label = `#${'$'}{note.id} ${'$'}{note.title}`;
  return `${'$'}{label} (${'$'}{note.tags.join(", ")})`;
}

export const summary = notes.map(describe).join("\n");
console.log(summary);
""".trimIndent() + "\n"

private val SAMPLE_PYTHON = """
# endmce 示例：Python
from dataclasses import dataclass


@dataclass
class Task:
    title: str
    done: bool = False


def summarize(tasks):
    \"\"\"统计完成情况（三引号多行字符串）。\"\"\"
    finished = sum(1 for t in tasks if t.done)
    total = len(tasks)
    return f"完成 {finished}/{total}"


if __name__ == "__main__":
    items = [Task("写高亮", True), Task("做撤销", False)]
    print(summarize(items))
""".trimIndent() + "\n"

private val SAMPLE_JSON = """
{
  "name": "endmce",
  "fullName": "end Modular code editor",
  "version": "pn1",
  "engine": { "language": "Rust", "textStore": "rope", "highlight": "incremental" },
  "features": ["多标签", "增量语法高亮", "撤销/重做", "查找", "GB18030/UTF-16"],
  "active": true,
  "limits": { "maxFileMB": 256, "undoBytes": 33554432 }
}
""".trimIndent() + "\n"

private val SAMPLE_HTML = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <title>endmce 示例</title>
  <style>
    body { background: #0d0f12; color: #e8ebf0; }
  </style>
</head>
<body>
  <!-- ZCode 风格深色界面 -->
  <h1 class="title">endmce</h1>
  <p>end Modular code editor</p>
  <script>const motto = "edit fast, fail never";</script>
</body>
</html>
""".trimIndent() + "\n"

private val SAMPLE_RW_INI = """
# Rusted Warfare 模组单位示例（endmce 模组代码补全 + 默认 .Rw_Shell 语法高亮）
# 在 .ini / .txt / .template 中默认装配 Rusted Warfare Shell 语法高亮；
# 在 .ini / mod-info.txt 中输入至少 2 个字符，或输入 "[" 即可弹出补全。
[core]
name: endmceTank
displayText: endmce Tank
techLevel: 0
[graphics]
image: units/endmce_tank.png
[attack]
maxAttackRange: 180

""".trimIndent()

private val SAMPLE_NOTES = """
endmce 纯文本示例
================

- 未知扩展名默认按纯文本打开
- 支持 UTF-8 / GB18030 / UTF-16LE / UTF-16BE 自动检测
- CRLF / LF 自动保留
- 二进制文件会被拒绝并给出提示
""".trimIndent() + "\n"
