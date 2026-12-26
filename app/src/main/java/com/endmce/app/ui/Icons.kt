package com.endmce.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke

enum class IconKind {
    Logo, Back, Undo, Redo, Search, Save, More, Close, Plus, Folder, File, Up, Down,
    ChevronRight, Import, Export, NewFile, NewFolder, Check, Language, Info, Trash, Edit,
    DotsH, ArrowLeft, ArrowRight, ArrowUp, ArrowDown, Refresh, Lock, Font, GotoLine,
    Play, Pause, Music, Bookmark, Share, Copy, Settings,
    FileCode, FileText, FileMarkdown, FileBraces, FileConfig, FileTerminal,
    FileImage, FileVideo, FileAudio, FileApk, FileArchive, FileDoc,
    FileSheet, FileSlides, FileBinary, FileUnknown,
    Menu, Sort, Storage, SdCard,
    Globe, Home, Tabs, Desktop, Download, Stop, Shield,
}

/**
 * Hand-drawn flat line icons (24×24 grid, square caps, no curves except where
 * needed). Avoids an icon font dependency and keeps every glyph monochrome + flat.
 */
@Composable
fun FlatIcon(kind: IconKind, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val s = size.minDimension / 24f
        val ox = (size.width - 24f * s) / 2f
        val oy = (size.height - 24f * s) / 2f
        fun pt(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float = 2f) {
            drawLine(tint, pt(x1, y1), pt(x2, y2), strokeWidth = w * s, cap = StrokeCap.Round)
        }
        fun poly(vararg pts: Float, close: Boolean = false, w: Float = 2f) {
            val p = Path()
            var i = 0
            while (i + 1 < pts.size) {
                val o = pt(pts[i], pts[i + 1])
                if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                i += 2
            }
            if (close) p.close()
            drawPath(p, tint, style = Stroke(width = w * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        fun rect(x: Float, y: Float, wd: Float, ht: Float, fill: Boolean = false, w: Float = 2f) {
            val tl = pt(x, y)
            val sz = Size(wd * s, ht * s)
            if (fill) drawRect(tint, tl, sz) else drawRect(tint, tl, sz, style = Stroke(width = w * s, join = StrokeJoin.Round))
        }
        fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false, w: Float = 2f) {
            if (fill) drawCircle(tint, r * s, pt(cx, cy))
            else drawCircle(tint, r * s, pt(cx, cy), style = Stroke(width = w * s))
        }
        fun doc() {
            poly(5f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 5f, 21f, close = true)
            poly(14f, 3f, 14f, 8f, 19f, 8f)
        }
        fun musicNote() {
            circle(7f, 17.2f, 2.5f, fill = true)
            circle(16.5f, 15.2f, 2.5f, fill = true)
            line(9.5f, 17.2f, 9.5f, 7f, 1.8f)
            line(19f, 15.2f, 19f, 5f, 1.8f)
            val beam = Path()
            val a = pt(9.5f, 7f)
            val b = pt(19f, 5f)
            val c = pt(19f, 9f)
            val d = pt(9.5f, 11f)
            beam.moveTo(a.x, a.y)
            beam.lineTo(b.x, b.y)
            beam.lineTo(c.x, c.y)
            beam.lineTo(d.x, d.y)
            beam.close()
            drawPath(beam, tint, style = Fill)
        }

        when (kind) {
            IconKind.Logo -> {
                poly(10.5f, 5f, 3.5f, 12f, 10.5f, 19f, w = 2.8f)
                poly(13.5f, 5f, 20.5f, 12f, 13.5f, 19f, w = 2.8f)
                line(13.2f, 4.5f, 10.8f, 19.5f, 2.4f)
            }
            IconKind.Back -> {
                line(20f, 12f, 4f, 12f)
                poly(11f, 5f, 4f, 12f, 11f, 19f)
            }
            IconKind.Undo -> {
                poly(8f, 5f, 3f, 10f, 8f, 15f)
                val p = Path()
                val a = pt(3f, 10f)
                p.moveTo(a.x, a.y)
                p.lineTo(pt(14f, 10f).x, pt(14f, 10f).y)
                p.quadraticBezierTo(pt(21f, 10f).x, pt(21f, 10f).y, pt(20f, 17f).x, pt(20f, 17f).y)
                p.lineTo(pt(20f, 20f).x, pt(20f, 20f).y)
                drawPath(p, tint, style = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            IconKind.Redo -> {
                poly(16f, 5f, 21f, 10f, 16f, 15f)
                val p = Path()
                val a = pt(21f, 10f)
                p.moveTo(a.x, a.y)
                p.lineTo(pt(10f, 10f).x, pt(10f, 10f).y)
                p.quadraticBezierTo(pt(3f, 10f).x, pt(3f, 10f).y, pt(4f, 17f).x, pt(4f, 17f).y)
                p.lineTo(pt(4f, 20f).x, pt(4f, 20f).y)
                drawPath(p, tint, style = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            IconKind.Search -> {
                circle(10.5f, 10.5f, 6f)
                line(15f, 15f, 20.5f, 20.5f, 2.2f)
            }
            IconKind.Save -> {
                poly(4f, 4f, 15f, 4f, 20f, 9f, 20f, 20f, 4f, 20f, close = true)
                rect(8f, 4f, 7f, 5f)
                rect(8f, 13f, 8f, 7f)
            }
            IconKind.More -> {
                circle(12f, 5f, 1.7f, fill = true)
                circle(12f, 12f, 1.7f, fill = true)
                circle(12f, 19f, 1.7f, fill = true)
            }
            IconKind.DotsH -> {
                circle(5f, 12f, 1.7f, fill = true)
                circle(12f, 12f, 1.7f, fill = true)
                circle(19f, 12f, 1.7f, fill = true)
            }
            IconKind.Close -> {
                line(5f, 5f, 19f, 19f)
                line(19f, 5f, 5f, 19f)
            }
            IconKind.Plus -> {
                line(12f, 4f, 12f, 20f)
                line(4f, 12f, 20f, 12f)
            }
            IconKind.Folder -> poly(3f, 6f, 9f, 6f, 11f, 9f, 21f, 9f, 21f, 20f, 3f, 20f, close = true)
            IconKind.File -> {
                poly(6f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 6f, 21f, close = true)
                poly(14f, 3f, 14f, 8f, 19f, 8f)
            }
            IconKind.Up -> {
                line(12f, 20f, 12f, 4f)
                poly(5f, 11f, 12f, 4f, 19f, 11f)
            }
            IconKind.Down -> {
                line(12f, 4f, 12f, 20f)
                poly(5f, 13f, 12f, 20f, 19f, 13f)
            }
            IconKind.ChevronRight -> poly(9f, 5f, 16f, 12f, 9f, 19f)
            IconKind.Import -> {
                line(12f, 3f, 12f, 15f)
                poly(6f, 10f, 12f, 16f, 18f, 10f)
                poly(4f, 17f, 4f, 20f, 20f, 20f, 20f, 17f)
            }
            IconKind.Export -> {
                line(12f, 16f, 12f, 4f)
                poly(6f, 9f, 12f, 3f, 18f, 9f)
                poly(4f, 17f, 4f, 20f, 20f, 20f, 20f, 17f)
            }
            IconKind.NewFile -> {
                poly(6f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 6f, 21f, close = true)
                poly(14f, 3f, 14f, 8f, 19f, 8f)
                line(12.5f, 11f, 12.5f, 17f)
                line(9.5f, 14f, 15.5f, 14f)
            }
            IconKind.NewFolder -> {
                poly(3f, 6f, 9f, 6f, 11f, 9f, 21f, 9f, 21f, 20f, 3f, 20f, close = true)
                line(12f, 12f, 12f, 17f)
                line(9.5f, 14.5f, 14.5f, 14.5f)
            }
            IconKind.Check -> poly(4f, 12f, 10f, 18f, 20f, 6f, w = 2.4f)
            IconKind.Language -> {
                circle(12f, 12f, 8.5f)
                line(3.5f, 12f, 20.5f, 12f)
                val tl = pt(7f, 3.5f)
                drawOval(tint, tl, Size(10f * s, 17f * s), style = Stroke(width = 2f * s))
            }
            IconKind.Info -> {
                circle(12f, 12f, 8.5f)
                circle(12f, 8f, 1.2f, fill = true)
                line(12f, 11f, 12f, 17f)
            }
            IconKind.Trash -> {
                line(4f, 7f, 20f, 7f)
                poly(9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
                poly(6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f)
                line(10f, 11f, 10f, 17f)
                line(14f, 11f, 14f, 17f)
            }
            IconKind.Edit -> {
                poly(4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f, close = true)
                line(14f, 6f, 18f, 10f)
            }
            IconKind.ArrowLeft -> {
                line(20f, 12f, 4f, 12f)
                poly(10f, 6f, 4f, 12f, 10f, 18f)
            }
            IconKind.ArrowRight -> {
                line(4f, 12f, 20f, 12f)
                poly(14f, 6f, 20f, 12f, 14f, 18f)
            }
            IconKind.ArrowUp -> {
                line(12f, 20f, 12f, 4f)
                poly(6f, 10f, 12f, 4f, 18f, 10f)
            }
            IconKind.ArrowDown -> {
                line(12f, 4f, 12f, 20f)
                poly(6f, 14f, 12f, 20f, 18f, 14f)
            }
            IconKind.Font -> {
                poly(5.5f, 19f, 12f, 5f, 18.5f, 19f)
                line(8f, 14.5f, 16f, 14.5f)
            }
            IconKind.GotoLine -> {
                line(12f, 4f, 12f, 15f)
                poly(7f, 10f, 12f, 15f, 17f, 10f)
                line(5f, 19f, 19f, 19f)
            }
            IconKind.Refresh -> {
                // Open ring + triangular arrow head (reload / refresh)
                drawArc(
                    color = tint,
                    startAngle = -55f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = pt(4.5f, 4.5f),
                    size = Size(15f * s, 15f * s),
                    style = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                val head = Path()
                val p1 = pt(20.2f, 2.8f)
                val p2 = pt(20.6f, 10.0f)
                val p3 = pt(14.2f, 7.4f)
                head.moveTo(p1.x, p1.y)
                head.lineTo(p2.x, p2.y)
                head.lineTo(p3.x, p3.y)
                head.close()
                drawPath(head, tint, style = Fill)
            }
            IconKind.Play -> {
                val p = Path()
                val a = pt(7.5f, 4.5f)
                val b = pt(19f, 12f)
                val c = pt(7.5f, 19.5f)
                p.moveTo(a.x, a.y)
                p.lineTo(b.x, b.y)
                p.lineTo(c.x, c.y)
                p.close()
                drawPath(p, tint, style = Fill)
            }
            IconKind.Pause -> {
                rect(6.5f, 4.5f, 3.6f, 15f, fill = true)
                rect(13.9f, 4.5f, 3.6f, 15f, fill = true)
            }
            IconKind.Music, IconKind.FileAudio -> musicNote()
            IconKind.Bookmark -> {
                poly(6f, 4f, 18f, 4f, 18f, 20f, 12f, 15.5f, 6f, 20f, close = true)
            }
            IconKind.Share -> {
                circle(6f, 12f, 2.6f, fill = true)
                circle(17.5f, 5.5f, 2.6f, fill = true)
                circle(17.5f, 18.5f, 2.6f, fill = true)
                line(8.3f, 10.8f, 15.2f, 6.7f, 2f)
                line(8.3f, 13.2f, 15.2f, 17.3f, 2f)
            }
            IconKind.Copy -> {
                rect(8f, 8f, 12f, 12f)
                poly(5f, 16f, 4f, 16f, 4f, 4f, 16f, 4f, 16f, 5f)
            }
            IconKind.Settings -> {
                circle(12f, 12f, 3.1f)
                line(12f, 3.6f, 12f, 7.2f, 2.1f)
                line(12f, 16.8f, 12f, 20.4f, 2.1f)
                line(3.6f, 12f, 7.2f, 12f, 2.1f)
                line(16.8f, 12f, 20.4f, 12f, 2.1f)
                line(6.1f, 6.1f, 8.6f, 8.6f, 2.1f)
                line(15.4f, 15.4f, 17.9f, 17.9f, 2.1f)
                line(17.9f, 6.1f, 15.4f, 8.6f, 2.1f)
                line(8.6f, 15.4f, 6.1f, 17.9f, 2.1f)
            }
            IconKind.Lock -> {
                // Padlock: shackle + body + keyhole
                val shackle = Path()
                val a0 = pt(8f, 11f)
                shackle.moveTo(a0.x, a0.y)
                shackle.lineTo(pt(8f, 7.5f).x, pt(8f, 7.5f).y)
                shackle.quadraticBezierTo(pt(12f, 3.5f).x, pt(12f, 3.5f).y, pt(16f, 7.5f).x, pt(16f, 7.5f).y)
                shackle.lineTo(pt(16f, 11f).x, pt(16f, 11f).y)
                drawPath(shackle, tint, style = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                rect(5f, 11f, 14f, 9f, fill = false)
                circle(12f, 15f, 1.3f, fill = true)
                line(12f, 15f, 12f, 17.5f)
            }
            // ---- 浏览器顶栏 / 侧栏用到的扁平图标（同一套线宽与方头风格） ----
            IconKind.Menu -> {
                line(4f, 6.5f, 20f, 6.5f)
                line(4f, 12f, 20f, 12f)
                line(4f, 17.5f, 20f, 17.5f)
            }
            IconKind.Sort -> {
                // 三条递减的条目 + 右侧降序箭头
                line(4f, 6.5f, 13f, 6.5f)
                line(4f, 12f, 10.5f, 12f)
                line(4f, 17.5f, 8f, 17.5f)
                line(18f, 4.5f, 18f, 19.5f)
                poly(15f, 16f, 18f, 19.6f, 21f, 16f)
            }
            IconKind.Storage -> {
                // 存储卷：机身 + 分隔线 + 指示灯
                rect(3.5f, 5f, 17f, 14f)
                line(3.5f, 13.2f, 20.5f, 13.2f, 1.8f)
                circle(16.6f, 16.2f, 1.2f, fill = true)
                line(6.5f, 16.2f, 11f, 16.2f, 1.8f)
            }
            IconKind.SdCard -> {
                // 存储卡：切角卡片 + 触点
                poly(6f, 3f, 15f, 3f, 19f, 7f, 19f, 21f, 6f, 21f, close = true)
                line(9.2f, 7.2f, 9.2f, 11.2f, 1.8f)
                line(12.2f, 7.2f, 12.2f, 11.2f, 1.8f)
                line(15.2f, 8.6f, 15.2f, 11.2f, 1.8f)
            }
            // ---- file-type glyphs (flat line, 24x24 grid, same stroke language) ----
            IconKind.FileCode -> {
                poly(8.5f, 8f, 4.5f, 12f, 8.5f, 16f, w = 2f)
                poly(15.5f, 8f, 19.5f, 12f, 15.5f, 16f, w = 2f)
                line(13.4f, 6.5f, 10.6f, 17.5f, 2f)
            }
            IconKind.FileText -> {
                doc()
                line(8.2f, 12f, 15.8f, 12f, 1.8f)
                line(8.2f, 15.5f, 15.8f, 15.5f, 1.8f)
                line(8.2f, 18.5f, 13.2f, 18.5f, 1.8f)
            }
            IconKind.FileMarkdown -> {
                doc()
                line(11.5f, 10.5f, 11.5f, 17f, 1.8f)
                poly(9f, 14.5f, 11.5f, 17f, 14f, 14.5f, w = 1.8f)
            }
            IconKind.FileBraces -> {
                val l = Path()
                l.moveTo(pt(10f, 5f).x, pt(10f, 5f).y)
                l.quadraticBezierTo(pt(7f, 5f).x, pt(7f, 5f).y, pt(7f, 8f).x, pt(7f, 8f).y)
                l.lineTo(pt(7f, 10f).x, pt(7f, 10f).y)
                l.quadraticBezierTo(pt(7f, 12f).x, pt(7f, 12f).y, pt(4.8f, 12f).x, pt(4.8f, 12f).y)
                l.quadraticBezierTo(pt(7f, 12f).x, pt(7f, 12f).y, pt(7f, 14f).x, pt(7f, 14f).y)
                l.lineTo(pt(7f, 16f).x, pt(7f, 16f).y)
                l.quadraticBezierTo(pt(7f, 19f).x, pt(7f, 19f).y, pt(10f, 19f).x, pt(10f, 19f).y)
                drawPath(l, tint, style = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                val r = Path()
                r.moveTo(pt(14f, 5f).x, pt(14f, 5f).y)
                r.quadraticBezierTo(pt(17f, 5f).x, pt(17f, 5f).y, pt(17f, 8f).x, pt(17f, 8f).y)
                r.lineTo(pt(17f, 10f).x, pt(17f, 10f).y)
                r.quadraticBezierTo(pt(17f, 12f).x, pt(17f, 12f).y, pt(19.2f, 12f).x, pt(19.2f, 12f).y)
                r.quadraticBezierTo(pt(17f, 12f).x, pt(17f, 12f).y, pt(17f, 14f).x, pt(17f, 14f).y)
                r.lineTo(pt(17f, 16f).x, pt(17f, 16f).y)
                r.quadraticBezierTo(pt(17f, 19f).x, pt(17f, 19f).y, pt(14f, 19f).x, pt(14f, 19f).y)
                drawPath(r, tint, style = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            IconKind.FileConfig -> {
                line(3.5f, 7f, 6.8f, 7f, 1.8f)
                circle(9f, 7f, 2.2f, w = 1.8f)
                line(11.2f, 7f, 20.5f, 7f, 1.8f)
                line(3.5f, 12f, 13.8f, 12f, 1.8f)
                circle(16f, 12f, 2.2f, w = 1.8f)
                line(18.2f, 12f, 20.5f, 12f, 1.8f)
                line(3.5f, 17f, 8.8f, 17f, 1.8f)
                circle(11f, 17f, 2.2f, w = 1.8f)
                line(13.2f, 17f, 20.5f, 17f, 1.8f)
            }
            IconKind.FileTerminal -> {
                rect(3.5f, 5f, 17f, 14f)
                poly(7.5f, 9f, 10.8f, 12f, 7.5f, 15f, w = 1.8f)
                line(13f, 15f, 16.5f, 15f, 1.8f)
            }
            IconKind.FileImage -> {
                rect(3.5f, 5f, 17f, 14f)
                circle(8.2f, 9.3f, 1.4f, fill = true)
                poly(5f, 17f, 9.4f, 11.8f, 13f, 15.8f, 15.6f, 13.2f, 19f, 17.2f, w = 1.8f)
            }
            IconKind.FileVideo -> {
                rect(3f, 5.5f, 18f, 13f)
                val p = Path()
                val a = pt(9.5f, 8.8f)
                val b = pt(15.8f, 12f)
                val c = pt(9.5f, 15.2f)
                p.moveTo(a.x, a.y)
                p.lineTo(b.x, b.y)
                p.lineTo(c.x, c.y)
                p.close()
                drawPath(p, tint, style = Fill)
            }
            IconKind.FileApk -> {
                // Installer package: box + lid + download arrow
                rect(4f, 6f, 16f, 14f, w = 1.9f)
                line(4f, 10f, 20f, 10f, 1.8f)
                line(12f, 11.5f, 12f, 16.6f, 1.9f)
                poly(9.5f, 14.2f, 12f, 16.8f, 14.5f, 14.2f, w = 1.9f)
            }
            IconKind.FileArchive -> {
                poly(3f, 6f, 9f, 6f, 11f, 9f, 21f, 9f, 21f, 20f, 3f, 20f, close = true)
                line(12f, 9f, 12f, 16.4f, 1.8f)
                circle(12f, 18.1f, 1.6f, w = 1.6f)
            }
            IconKind.FileDoc -> {
                doc()
                line(8.2f, 11.5f, 15.8f, 11.5f, 1.8f)
                line(8.2f, 15f, 15.8f, 15f, 1.8f)
                line(8.2f, 18.5f, 12.6f, 18.5f, 1.8f)
            }
            IconKind.FileSheet -> {
                rect(4f, 4.5f, 16f, 15f)
                line(4f, 9.5f, 20f, 9.5f, 1.8f)
                line(4f, 14.5f, 20f, 14.5f, 1.8f)
                line(9.3f, 4.5f, 9.3f, 19.5f, 1.8f)
                line(14.7f, 4.5f, 14.7f, 19.5f, 1.8f)
            }
            IconKind.FileSlides -> {
                rect(3.5f, 4.5f, 17f, 12f)
                line(12f, 16.5f, 12f, 20f, 1.8f)
                line(8f, 20f, 16f, 20f, 1.8f)
                line(8.5f, 13f, 8.5f, 10f, 1.8f)
                line(12f, 13f, 12f, 8.5f, 1.8f)
                line(15.5f, 13f, 15.5f, 11f, 1.8f)
            }
            IconKind.FileBinary -> {
                rect(7f, 7f, 10f, 10f)
                rect(10.2f, 10.2f, 3.6f, 3.6f, fill = true)
                line(9.5f, 4f, 9.5f, 7f, 1.8f)
                line(14.5f, 4f, 14.5f, 7f, 1.8f)
                line(9.5f, 17f, 9.5f, 20f, 1.8f)
                line(14.5f, 17f, 14.5f, 20f, 1.8f)
                line(4f, 9.5f, 7f, 9.5f, 1.8f)
                line(4f, 14.5f, 7f, 14.5f, 1.8f)
                line(17f, 9.5f, 20f, 9.5f, 1.8f)
                line(17f, 14.5f, 20f, 14.5f, 1.8f)
            }
            IconKind.FileUnknown -> {
                doc()
                val q = Path()
                q.moveTo(pt(9.6f, 12.3f).x, pt(9.6f, 12.3f).y)
                q.quadraticBezierTo(pt(9.6f, 9.6f).x, pt(9.6f, 9.6f).y, pt(12f, 9.6f).x, pt(12f, 9.6f).y)
                q.quadraticBezierTo(pt(14.4f, 9.6f).x, pt(14.4f, 9.6f).y, pt(14.4f, 11.7f).x, pt(14.4f, 11.7f).y)
                q.quadraticBezierTo(pt(14.4f, 13.4f).x, pt(14.4f, 13.4f).y, pt(12f, 14.5f).x, pt(12f, 14.5f).y)
                q.lineTo(pt(12f, 15.2f).x, pt(12f, 15.2f).y)
                drawPath(q, tint, style = Stroke(width = 1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                circle(12f, 18f, 1.1f, fill = true)
            }
            IconKind.Globe -> {
                circle(12f, 12f, 8.5f)
                line(3.5f, 12f, 20.5f, 12f, 1.8f)
                val left = Path()
                left.moveTo(pt(12f, 3.5f).x, pt(12f, 3.5f).y)
                left.quadraticBezierTo(pt(6.6f, 8f).x, pt(6.6f, 8f).y, pt(6.6f, 12f).x, pt(6.6f, 12f).y)
                left.quadraticBezierTo(pt(6.6f, 16f).x, pt(6.6f, 16f).y, pt(12f, 20.5f).x, pt(12f, 20.5f).y)
                left.quadraticBezierTo(pt(17.4f, 16f).x, pt(17.4f, 16f).y, pt(17.4f, 12f).x, pt(17.4f, 12f).y)
                left.quadraticBezierTo(pt(17.4f, 8f).x, pt(17.4f, 8f).y, pt(12f, 3.5f).x, pt(12f, 3.5f).y)
                drawPath(left, tint, style = Stroke(width = 1.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            IconKind.Home -> {
                poly(3f, 11f, 12f, 3.5f, 21f, 11f, w = 1.9f)
                poly(5.5f, 9.5f, 5.5f, 20.5f, 18.5f, 20.5f, 18.5f, 9.5f, w = 1.9f)
                poly(10f, 20.5f, 10f, 14.5f, 14f, 14.5f, 14f, 20.5f, w = 1.8f)
            }
            IconKind.Tabs -> {
                rect(3.5f, 7f, 12f, 12f, w = 1.8f)
                poly(8f, 4f, 20.5f, 4f, 20.5f, 16f, w = 1.8f)
            }
            IconKind.Desktop -> {
                rect(3f, 4.5f, 18f, 12f, w = 1.9f)
                line(12f, 16.5f, 12f, 20f, 1.9f)
                line(8f, 20f, 16f, 20f, 1.9f)
            }
            IconKind.Download -> {
                line(12f, 3.5f, 12f, 15f, 1.9f)
                poly(7f, 10.5f, 12f, 15.6f, 17f, 10.5f, w = 1.9f)
                poly(4f, 16.5f, 4f, 20.5f, 20f, 20.5f, 20f, 16.5f, w = 1.9f)
            }
            IconKind.Stop -> {
                rect(6f, 6f, 12f, 12f, fill = true)
            }
            IconKind.Shield -> {
                val p = Path()
                p.moveTo(pt(12f, 3f).x, pt(12f, 3f).y)
                p.lineTo(pt(19.5f, 6f).x, pt(19.5f, 6f).y)
                p.lineTo(pt(19.5f, 12f).x, pt(19.5f, 12f).y)
                p.quadraticBezierTo(pt(18.5f, 17.5f).x, pt(18.5f, 17.5f).y, pt(12f, 21f).x, pt(12f, 21f).y)
                p.quadraticBezierTo(pt(5.5f, 17.5f).x, pt(5.5f, 17.5f).y, pt(4.5f, 12f).x, pt(4.5f, 12f).y)
                p.lineTo(pt(4.5f, 6f).x, pt(4.5f, 6f).y)
                p.close()
                drawPath(p, tint, style = Stroke(width = 1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
