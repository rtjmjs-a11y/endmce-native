package com.endmce.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.UpdateHub
import com.endmce.app.core.GameApkSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** endmce settings (file manager): version + online update (results shown here only, never popups).
 *  The shortcut bar editor lives in the ini editor's top-right menu (快捷功能栏…). */
@Composable
fun SettingsDialog(state: AppState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember { UpdateHub.versionName(ctx) }
    val busy = UpdateHub.checking || UpdateHub.downloading
    val actionLabel = when {
        UpdateHub.downloading -> "${UpdateHub.progress.coerceAtLeast(0)}%"
        UpdateHub.readyToInstall -> "立即安装"
        UpdateHub.pausedPartial -> "继续下载"
        UpdateHub.hasUpdate -> "下载更新"
        UpdateHub.checking -> "检查中…"
        else -> "检查更新"
    }
    FlatDialog(onDismiss) {
        DialogTitle("设置")
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "版本",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("endmce", color = Palette.TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    text = version,
                    color = Palette.Accent,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Spacer(Modifier.height(10.dp))
            BackgroundSettingsSection(state)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Spacer(Modifier.height(10.dp))

            Text(
                text = "软件更新",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when {
                            UpdateHub.downloading -> "正在下载更新"
                            UpdateHub.readyToInstall -> "更新已下载"
                            UpdateHub.pausedPartial -> "更新下载已中断"
                            UpdateHub.hasUpdate -> "发现新版本 ${UpdateHub.latestTag}"
                            else -> "GitHub Releases 在线更新"
                        },
                        color = Palette.TextHi,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = UpdateHub.status,
                        color = Palette.TextMid,
                        fontSize = 10.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if ((UpdateHub.downloading || (UpdateHub.pausedPartial && UpdateHub.progress >= 0)) &&
                        UpdateHub.progress >= 0
                    ) {
                        Spacer(Modifier.height(5.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(ShapeSmall)
                                .background(Palette.PanelActive),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth((UpdateHub.progress.coerceIn(0, 100)) / 100f)
                                    .height(3.dp)
                                    .background(Palette.Accent),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                FlatTextButton(
                    text = actionLabel,
                    onClick = {
                        when {
                            UpdateHub.readyToInstall -> UpdateHub.installNow(ctx)
                            UpdateHub.hasUpdate || UpdateHub.pausedPartial -> UpdateHub.downloadAndInstall(ctx)
                            !busy -> UpdateHub.check(ctx, silent = false)
                        }
                    },
                    enabled = !busy || UpdateHub.downloading,
                    color = Palette.Accent,
                    filled = !busy,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeMedium)
                    .clickable { UpdateHub.setAutoCheck(ctx, !UpdateHub.autoCheck) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("自动检查更新", color = Palette.TextHi, fontSize = 12.5.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "启动时静默检查新版本，结果只在设置里显示（不弹窗）",
                        color = Palette.TextLow,
                        fontSize = 10.5.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(22.dp)
                        .softBottomShadow(CircleShape, elevation = 4.dp)
                        .clip(CircleShape)
                        .background(if (UpdateHub.autoCheck) Palette.Accent else Palette.PanelActive)
                        .padding(3.dp),
                    contentAlignment = if (UpdateHub.autoCheck) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(Modifier.width(16.dp).height(16.dp).clip(CircleShape).background(Palette.TextHi))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "更新源：GitHub Releases（下载状态会保存，退出应用后再回来可继续下载或立即安装；不自动弹窗）",
                color = Palette.TextLow,
                fontSize = 10.sp,
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Spacer(Modifier.height(10.dp))
            AppIconSettingsSection()
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Spacer(Modifier.height(10.dp))
            GameApkSampleSection(state, onDismiss)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FlatTextButton(text = "关闭", onClick = onDismiss, color = Palette.TextHi, container = Palette.PanelHi)
        }
    }
}

@Composable
private fun GameApkSampleSection(state: AppState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sample by remember { mutableStateOf(GameApkSample.latest(ctx)) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    GameApkSample.saveUri(ctx, uri)
                } catch (_: Throwable) {
                    null
                }
            }
            busy = false
            if (saved != null) {
                sample = saved
                state.toast("已备份游戏安装包样品：${saved.name}")
            } else {
                state.toast("无法备份：请选择 Rusted Warfare 安装包（APK）")
            }
        }
    }
    val s = sample
    Text(
        text = "游戏安装包样品",
        color = Palette.TextLow,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = if (s != null) "已备份：${s.name}" else "未备份",
                color = Palette.TextHi,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (s != null)
                    "${GameApkSample.formatSize(s.length())} · CORE:/SHARED: 图像跳转可用；原版图像只读，不支持编辑"
                else
                    "CORE:/SHARED: 图像跳转需先备份 Rusted Warfare 安装包（APK）；原版图像不支持编辑",
                color = Palette.TextLow,
                fontSize = 9.5.sp,
                lineHeight = 12.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        FlatTextButton(
            text = if (busy) "处理中…" else if (s == null) "选择 APK" else "更换 APK",
            onClick = {
                picker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*"))
            },
            enabled = !busy,
            color = Palette.Accent,
            filled = s == null,
        )
    }
    if (s != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton(
                text = "查看 APK",
                onClick = {
                    if (state.openGameApkSampleBrowser()) onDismiss()
                },
                color = Palette.Accent,
                filled = false,
            )
            Spacer(Modifier.width(8.dp))
            FlatTextButton(
                text = "清除样品",
                onClick = {
                    GameApkSample.clear(ctx)
                    sample = null
                    state.toast("已清除游戏安装包样品")
                },
                color = Palette.Danger,
                container = Palette.PanelHi,
            )
        }
    }
}
