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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.R

/**
 * 设置 → 应用图标:
 *  - 预设别名图标 (默认 / 世纪工艺) 真实切换桌面应用图标 (activity-alias);
 *  - 自定义图像保存为方形 PNG, 通过桌面快捷方式 (ShortcutManager) 固定/更新图标.
 */
@Composable
fun AppIconSettingsSection() {
    val ctx = LocalContext.current
    var preset by remember { mutableStateOf(AppIconManager.currentPreset(ctx)) }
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

    val applyPreset: (String) -> Unit = { p ->
        if (AppIconManager.setPreset(ctx, p)) {
            preset = AppIconManager.currentPreset(ctx)
            hint = if (p == AppIconManager.PRESET_CENTURY)
                "已切换为世纪工艺图标，桌面图标可能稍后刷新"
            else
                "已切换为默认图标，桌面图标可能稍后刷新"
        } else {
            hint = "图标切换失败，请稍后重试"
        }
    }

    Text("应用图标", color = Palette.TextLow, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PresetIconCard(
            res = R.mipmap.ic_launcher,
            label = "默认图标",
            selected = preset == AppIconManager.PRESET_DEFAULT,
            modifier = Modifier.weight(1f),
        ) { applyPreset(AppIconManager.PRESET_DEFAULT) }
        PresetIconCard(
            res = R.mipmap.ic_launcher_century,
            label = "世纪工艺",
            selected = preset == AppIconManager.PRESET_CENTURY,
            modifier = Modifier.weight(1f),
        ) { applyPreset(AppIconManager.PRESET_CENTURY) }
    }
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
        "预设图标会真实替换桌面应用图标（切换后应用返回桌面刷新图标）；Android 不允许运行时替换应用列表图标，自定义图像以桌面快捷方式呈现。",
        color = Palette.TextLow, fontSize = 9.5.sp, lineHeight = 13.sp,
        modifier = Modifier.padding(top = 5.dp),
    )
}

@Composable
private fun rememberIconBitmap(res: Int): ImageBitmap? {
    val ctx = LocalContext.current
    return remember(res) {
        try {
            val d = ctx.getDrawable(res) ?: return@remember null
            val bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(bmp)
            d.setBounds(0, 0, 96, 96)
            d.draw(cv)
            bmp.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }
}

@Composable
private fun PresetIconCard(
    res: Int,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(ShapeMedium)
            .background(if (selected) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (selected) Palette.Accent else Palette.Line, ShapeMedium)
            .clickable { onClick() }
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bmp = rememberIconBitmap(res)
        if (bmp != null) {
            Image(
                bitmap = bmp, contentDescription = null,
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Spacer(Modifier.size(42.dp))
        }
        Spacer(Modifier.height(5.dp))
        Text(
            label, color = if (selected) Palette.Accent else Palette.TextHi,
            fontSize = 10.sp, maxLines = 1,
        )
    }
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
