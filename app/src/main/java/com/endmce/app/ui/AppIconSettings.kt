package com.endmce.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置 → 应用图标:
 *  - 应用列表图标固定为默认图标；
 *  - 自定义图像保存为方形 PNG, 通过桌面快捷方式 (ShortcutManager) 固定/更新图标.
 */
@Composable
fun AppIconSettingsSection() {
    val ctx = LocalContext.current
    var custom by remember { mutableStateOf(AppIconManager.loadCustomIcon(ctx)) }
    var hint by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bmp = AppIconManager.decodeSquareIcon(ctx, uri)
        if (bmp == null) {
            hint = "图像读取失败"
            return@rememberLauncherForActivityResult
        }
        if (!AppIconManager.saveCustomIcon(ctx, bmp)) {
            hint = "图像保存失败"
            return@rememberLauncherForActivityResult
        }
        custom = bmp
        val r = AppIconManager.pinCustomShortcut(ctx, bmp, "endmce")
        hint = when (r) {
            1 -> "已请求添加自定义图标到桌面，请在系统弹窗中确认"
            2 -> "已更新桌面上的自定义图标"
            else -> "图像已保存，但当前桌面不支持固定快捷方式"
        }
    }

    Text("应用图标", color = Palette.TextLow, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(7.dp)).background(Palette.Ink)
                .border(1.dp, Palette.Line, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val c = custom
            if (c != null) {
                Image(
                    c.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            } else {
                Text("自定义", color = Palette.TextLow, fontSize = 8.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("自定义图像", color = Palette.TextHi, fontSize = 12.sp)
            Text(
                "选择后保存为方形图标，并添加到桌面快捷方式",
                color = Palette.TextLow, fontSize = 9.5.sp, lineHeight = 12.sp,
            )
        }
        Spacer(Modifier.width(6.dp))
        MiniAction("选择图像") { picker.launch("image/*") }
    }
    val c = custom
    if (c != null) {
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MiniAction("更新桌面图标") {
                val r = AppIconManager.pinCustomShortcut(ctx, c, "endmce")
                hint = when (r) {
                    1 -> "已请求添加自定义图标到桌面，请在系统弹窗中确认"
                    2 -> "已更新桌面上的自定义图标"
                    else -> "当前桌面不支持固定快捷方式"
                }
            }
            MiniAction("清除自定义") {
                AppIconManager.clearCustomIcon(ctx)
                custom = null
                hint = "已清除自定义图像（已添加的桌面图标需手动删除）"
            }
        }
    }
    if (hint.isNotEmpty()) {
        Text(hint, color = Palette.Accent, fontSize = 10.sp, lineHeight = 14.sp,
            modifier = Modifier.padding(top = 5.dp))
    }
    Text(
        "Android 不允许运行时替换应用列表图标，自定义图像以桌面快捷方式呈现。",
        color = Palette.TextLow, fontSize = 9.5.sp, lineHeight = 13.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp)
            .clip(ShapeSmall)
            .background(Palette.PanelHi)
            .border(1.dp, Palette.Line, ShapeSmall)
            .clickable { onClick() }
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Palette.Accent, fontSize = 10.sp) }
}
