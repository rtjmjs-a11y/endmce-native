package com.endmce.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.core.AdbShell
import com.endmce.app.core.PairingNotifier
import com.endmce.app.core.PrivilegedFs

/**
 * Android/data 访问权限弹窗：
 *  - 内置无线调试 ADB 配对（无需 Root / Shizuku）；
 *  - 系统配对弹窗切走后会取消，所以通过「配对通知」在通知栏直接输入 6 位配对码并发送；
 *  - 也兼容已安装的 Shizuku / Root（状态实时显示）。
 */
@Composable
fun PrivilegedAccessDialog(
    state: AppState,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var connected by remember { mutableStateOf(AdbShell.isConnected()) }
    var modeLabel by remember { mutableStateOf(state.privilegedModeLabel()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageOk by remember { mutableStateOf(false) }

    // 配对通知在后台/通知栏完成，弹窗保持打开时也需要即时反映连接状态。
    LaunchedEffect(Unit) {
        while (true) {
            val nowConnected = AdbShell.isConnected()
            if (nowConnected != connected) {
                connected = nowConnected
                if (nowConnected) {
                    messageOk = true
                    message = "无线调试已连接，现在可以访问 Android/data"
                    state.onPrivilegedAccessGranted()
                }
            }
            modeLabel = state.privilegedModeLabel()
            kotlinx.coroutines.delay(500L)
        }
    }

    fun sendPairNotification() {
        PairingNotifier.postWaiting(ctx)
        messageOk = true
        message = "已发送配对通知：打开系统「无线调试 → 使用配对码配对设备」，再下拉通知栏，在通知里输入 6 位配对码并发送"
        state.toast("已发送配对通知，请在通知栏输入配对码")
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            sendPairNotification()
        } else {
            messageOk = false
            message = "未授予通知权限：请在系统设置允许 endmce 发送通知，再点「配对通知输入」"
        }
    }

    FlatDialog(onDismiss = { if (!busy) onDismiss() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.Shield, Palette.Accent, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                DialogTitle("Android/data 访问权限")
                Text(
                    text = "无线调试 ADB · 免 Root/Shizuku",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭访问权限弹窗",
                tint = Palette.TextMid,
                enabled = !busy,
                size = 32.dp,
                iconSize = 15.dp,
                onClick = { if (!busy) onDismiss() },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Android 11+ 限制普通应用读取 Android/data 与 Android/obb。开启系统「无线调试」并配对后，endmce 将以 ADB Shell 身份读写这些目录（无需 Root，也无需安装 Shizuku）。",
            color = Palette.TextMid,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "当前状态  ${if (connected) "无线调试已连接" else "未连接"}  ·  模式 $modeLabel",
                color = if (connected) Palette.Success else Palette.TextHi,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = "1. 点「配对通知输入」，发送带输入框的配对通知（需允许通知权限）",
                color = Palette.TextMid,
                fontSize = 10.sp,
            )
            Text(
                text = "2. 点「打开无线调试」，在系统开发者选项开启无线调试（需连接 Wi‑Fi）",
                color = Palette.TextMid,
                fontSize = 10.sp,
            )
            Text(
                text = "3. 在系统无线调试页点「使用配对码配对设备」，显示 6 位配对码",
                color = Palette.TextMid,
                fontSize = 10.sp,
            )
            Text(
                text = "4. 保持系统弹窗不关闭，下拉通知栏，在「配对无线调试」通知里输入配对码并发送，自动配对并连接",
                color = Palette.TextMid,
                fontSize = 10.sp,
            )
            Text(
                text = "已配对密钥会保留；无线调试关闭/重启后，重新打开无线调试开关即可自动重连。",
                color = Palette.TextLow,
                fontSize = 9.5.sp,
                lineHeight = 13.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FlatTextButton(
                text = "打开无线调试",
                onClick = { openWirelessDebuggingSettings(ctx) },
                color = Palette.Accent,
                container = Palette.PanelHi,
            )
            FlatTextButton(
                text = "配对通知输入",
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        sendPairNotification()
                    }
                },
                color = Palette.Accent,
                filled = true,
            )
        }
        val msg = message
        if (!msg.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = msg,
                color = if (messageOk) Palette.Success else Palette.Danger,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (connected) {
                FlatTextButton(
                    text = "断开连接",
                    onClick = {
                        AdbShell.disconnect()
                        connected = false
                        messageOk = false
                        message = "已断开无线调试连接"
                        state.onPrivilegedAccessGranted()
                    },
                    enabled = !busy,
                    color = Palette.Danger,
                    container = Palette.PanelHi,
                )
            }
            Spacer(Modifier.weight(1f))
            FlatTextButton(
                text = "关闭",
                onClick = { if (!busy) onDismiss() },
                enabled = !busy,
                color = Palette.TextHi,
                container = Palette.PanelHi,
            )
        }
    }
}

private fun openWirelessDebuggingSettings(ctx: Context) {
    val candidates = listOf(
        Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
    for (intent in candidates) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            return
        } catch (_: Throwable) {
        }
    }
}
