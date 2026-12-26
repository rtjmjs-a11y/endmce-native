package com.endmce.app.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState

/**
 * Android 17 「受限设置」授权引导：
 * 侧载应用（浏览器 / 文件管理器安装）在 Android 17 默认受 Restricted Settings 保护，
 * 必须先在「应用信息」右上角 ⋮ 里点「允许受限设置」，系统才允许开启「所有文件访问」。
 */
@Composable
fun Android17PermissionGuideDialog(
    state: AppState,
    onDismiss: () -> Unit,
) {
    FlatDialog(onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.Lock, Palette.Accent, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                DialogTitle("Android 17 文件访问授权")
                Text(
                    text = "受限设置 · 仅侧载应用需要",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭授权引导",
                tint = Palette.TextMid,
                size = 32.dp,
                iconSize = 15.dp,
                onClick = onDismiss,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Android 17 对侧载应用启用了「受限设置」保护。未解除前，系统会拦截「文件访问」授权，直接跳到权限页也无法开启。请按下面顺序操作：",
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
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "1. 点「打开应用信息」，在页面右上角 ⋮ 菜单点「允许受限设置」并确认",
                color = Palette.TextHi,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "2. 返回本弹窗，点「打开所有文件访问」",
                color = Palette.TextHi,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "3. 开启「所有文件访问」开关，返回 endmce 即可浏览设备文件",
                color = Palette.TextHi,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "如果应用信息里没有「允许受限设置」菜单：说明本机未启用受限设置，直接点「打开所有文件访问」授权即可。",
                color = Palette.TextLow,
                fontSize = 9.5.sp,
                lineHeight = 13.sp,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FlatTextButton(
                text = "打开应用信息",
                onClick = { state.openAppInfoSettings() },
                color = Palette.Accent,
                filled = true,
            )
            FlatTextButton(
                text = "打开所有文件访问",
                onClick = { state.openAllFilesSettings() },
                color = Palette.Accent,
                container = Palette.PanelHi,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            FlatTextButton(
                text = "关闭",
                onClick = onDismiss,
                color = Palette.TextHi,
                container = Palette.PanelHi,
            )
        }
    }
}
