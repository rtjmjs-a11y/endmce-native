package com.endmce.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.UpdateHub

private val declarationDisclaimer = listOf(
    "本应用（endmce）由个人开发者独立制作，开发过程中使用了 AI 辅助工具，仅供个人学习、研究与技术交流使用，不用于任何商业用途。本应用涉及的第三方开源组件、字体、素材及服务，其权利均归各自权利人所有；如有侵权，请联系开发者处理。",
    "本应用按「现状」提供，开发者不对其作任何明示或默示的保证，包括但不限于可用性、稳定性、准确性、完整性、适销性、特定用途适用性及不侵权保证。开发者不保证本应用不存在错误、中断、延迟、数据损坏或兼容性问题。",
    "使用本应用所产生的一切风险由用户自行承担。使用前请自行备份重要数据与作品；因使用或无法使用本应用而造成的任何直接或间接损失（包括但不限于作品或数据丢失、设备故障、利润或时间损失、第三方索赔等），开发者均不承担任何责任。",
    "用户应遵守所在国家或地区的法律法规及平台规则，不得将本应用用于任何违法违规、侵害他人合法权益或违反公序良俗的用途。因用户自身行为（包括但不限于导入、编辑、导出、发布内容及使用第三方网站或服务）产生的一切后果与法律责任，均由用户自行承担，与开发者无关。",
    "本应用可能包含跳转第三方网站或调用第三方服务的功能，该等网站与服务的内容、安全性及可用性由第三方负责，开发者不对其作出任何保证，亦不承担由此产生的任何责任。",
    "本免责声明可能随软件版本更新而调整，更新后的内容自发布之日起生效。若您不同意本声明的任何内容，请立即停止使用并卸载本应用；您继续使用本应用即视为已完整阅读、理解并同意本声明的全部内容。",
    "对于任何问题的所有解释权均为开发者所有。",
).joinToString("\n\n")

/** 文件夹模式右上角 → 软件声明: 品牌标识 + 版本/更新/引擎/项目/致谢/权限/免责声明. */
@Composable
fun SoftwareDeclarationDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember { UpdateHub.versionName(ctx) }
    var showCredits by remember { mutableStateOf(false) }

    FlatDialog(onDismiss) {
        if (showCredits) {
            CenturyBrandLockup(modifier = Modifier.fillMaxWidth(), iconSize = 42.dp)
            Spacer(Modifier.height(12.dp))
            DialogTitle("致谢名单")
            Spacer(Modifier.height(12.dp))
            Text(
                text = "制作者：ANE^3(析夜雨)",
                color = Palette.TextHi,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FlatTextButton("关闭", { showCredits = false }, Palette.Accent, filled = true)
            }
            return@FlatDialog
        }

        CenturyBrandLockup(modifier = Modifier.fillMaxWidth(), iconSize = 42.dp)
        Spacer(Modifier.height(8.dp))
        DialogTitle("软件声明")
        Spacer(Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            DecLabel("版本")
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("endmce", color = Palette.TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(version, color = Palette.Accent, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
            }
            DecLabel("自动检查更新")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeMedium)
                    .clickable { UpdateHub.setAutoCheck(ctx, !UpdateHub.autoCheck) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启动时检查新版本", color = Palette.TextHi, fontSize = 12.5.sp)
                    Text("结果只在设置中显示（不弹窗）", color = Palette.TextLow, fontSize = 10.sp)
                }
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(22.dp)
                        .clip(CircleShape)
                        .background(if (UpdateHub.autoCheck) Palette.Accent else Palette.PanelActive)
                        .padding(3.dp),
                    contentAlignment = if (UpdateHub.autoCheck) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(Modifier.width(16.dp).height(16.dp).clip(CircleShape).background(Palette.TextHi))
                }
            }
            Spacer(Modifier.height(4.dp))
            DecLabel("软件更新")
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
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
                        fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(UpdateHub.status, color = Palette.TextMid, fontSize = 10.sp, maxLines = 2)
                    if ((UpdateHub.downloading || (UpdateHub.pausedPartial && UpdateHub.progress >= 0)) &&
                        UpdateHub.progress >= 0
                    ) {
                        Spacer(Modifier.height(5.dp))
                        Box(
                            Modifier.fillMaxWidth().height(3.dp).clip(ShapeSmall).background(Palette.PanelActive),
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
                val busy = UpdateHub.checking || UpdateHub.downloading
                FlatTextButton(
                    text = when {
                        UpdateHub.downloading -> "${UpdateHub.progress.coerceAtLeast(0)}%"
                        UpdateHub.readyToInstall -> "立即安装"
                        UpdateHub.pausedPartial -> "继续下载"
                        UpdateHub.hasUpdate -> "下载更新"
                        UpdateHub.checking -> "检查中…"
                        else -> "检查更新"
                    },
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
            DecLabel("引擎")
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Rust / Kotlin / Compose", color = Palette.TextHi, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("v1", color = Palette.Accent, fontSize = 11.sp)
            }
            DecLabel("项目链接")
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                    .clickable {
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/rtjmjs-a11y/endmce-native")))
                        } catch (_: Throwable) {
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("GitHub 开源项目", color = Palette.TextHi, fontSize = 13.sp)
                    Text(
                        "https://github.com/rtjmjs-a11y/endmce-native",
                        color = Palette.Accent, fontSize = 9.sp, lineHeight = 12.sp,
                    )
                }
                Text("打开", color = Palette.Accent, fontSize = 11.sp)
            }
            DecLabel("致谢名单")
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                    .clickable { showCredits = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("致谢名单", color = Palette.TextHi, fontSize = 13.sp)
                    Text("仅列制作者：ANE^3(析夜雨)", color = Palette.TextLow, fontSize = 10.sp)
                }
                Text("查看", color = Palette.Accent, fontSize = 11.sp)
            }
            DecLabel("权限")
            Text(
                "文件浏览与 Mod/INI 编辑需要「所有文件访问」权限以读写您选择的存储目录；联网权限仅用于检查与下载应用更新。",
                color = Palette.TextMid, fontSize = 10.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            DecLabel("免责声明")
            Text(
                declarationDisclaimer,
                color = Palette.TextMid, fontSize = 10.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FlatTextButton("关闭", onDismiss, Palette.Accent, filled = true)
        }
    }
}

@Composable
private fun DecLabel(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(text, color = Palette.TextLow, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
}
