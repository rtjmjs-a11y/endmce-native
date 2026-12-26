package com.endmce.app.ui

import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 工程模式「保存」：把预览里调整过的位置/开火点写回当前单位 INI 文本。
 *
 * 可写回：
 *  - 本体 Δ → [graphics] image_offsetX / image_offsetY
 *  - 影子 Δ → [graphics] shadowOffsetX / shadowOffsetY
 *  - 炮塔 Δ → [turret_X] x / y（按 globalScale 换算回原始值）
 *  - 开火点 Δ → [turret_X] barrelX / barrelY / barrelHeight
 *  - 腿/臂 Δ → [leg_N]/[arm_N] x / y（把屏幕世界系偏移反旋转回腿局部坐标）
 * 无对应 INI 字段的修改（背图偏移）会出现在 skipped 里提示。
 */
object RwUnitEngineeringSave {
    data class Result(
        val text: String,
        val changes: List<String>,
        val skipped: List<String>,
        val changed: Boolean,
    )

    private const val EPS = 0.0008f

    private data class Update(
        val sectionLower: String,
        val sectionDisplay: String,
        val key: String,
        val value: String,
    )

    private fun fmtInt(v: Float): String = Math.round(v.toDouble()).toString()

    private fun fmtNum(v: Float): String {
        if (!v.isFinite()) return "0"
        val r = Math.round(v.toDouble() * 1000.0) / 1000.0
        if (abs(r - r.toLong().toDouble()) < 1e-9) return r.toLong().toString()
        return try {
            BigDecimal.valueOf(r).stripTrailingZeros().toPlainString()
        } catch (_: Throwable) {
            r.toString()
        }
    }

    fun apply(data: RwUnitPreviewData, scene: UnitPreviewScene, text: String): Result {
        val spec = data.spec
        val gs = spec.globalScale.takeIf { it.isFinite() && it != 0f } ?: 1f
        val updates = ArrayList<Update>()
        val changes = LinkedHashSet<String>()
        val skipped = ArrayList<String>()
        val doc = RwDocIndex.parse(text)

        // ---- body image offsets
        val bodyAdj = scene.offset(UnitPreviewKeys.BODY)
        if (abs(bodyAdj.x) > EPS || abs(bodyAdj.y) > EPS) {
            // RW: image_offsetX / image_offsetY are integer keys (getIntWithDefault)
            if (abs(bodyAdj.x) > EPS) {
                updates.add(Update("graphics", "graphics", "image_offsetX", fmtInt(spec.imageOffsetX + bodyAdj.x)))
            }
            if (abs(bodyAdj.y) > EPS) {
                updates.add(Update("graphics", "graphics", "image_offsetY", fmtInt(spec.imageOffsetY + bodyAdj.y)))
            }
            changes.add("本体偏移")
        }

        // ---- shadow offsets
        val shAdj = scene.offset(UnitPreviewKeys.SHADOW)
        if (abs(shAdj.x) > EPS || abs(shAdj.y) > EPS) {
            if (abs(shAdj.x) > EPS) {
                updates.add(Update("graphics", "graphics", "shadowOffsetX", fmtNum(spec.shadowOffsetX + shAdj.x)))
            }
            if (abs(shAdj.y) > EPS) {
                updates.add(Update("graphics", "graphics", "shadowOffsetY", fmtNum(spec.shadowOffsetY + shAdj.y)))
            }
            changes.add("影子偏移")
        }

        // ---- back image offset has no INI field in RW (drawExtra always at origin)
        val backAdj = scene.offset(UnitPreviewKeys.BACK)
        if (abs(backAdj.x) > EPS || abs(backAdj.y) > EPS) {
            skipped.add("背图偏移")
        }

        // ---- turrets: x / y and muzzle barrelX / barrelY / barrelHeight
        for (i in spec.turrets.indices) {
            val t = spec.turrets[i]
            val secDisplay = "turret_${t.name}"
            val secLower = secDisplay.lowercase(Locale.ROOT)
            val off = scene.offset(UnitPreviewKeys.turret(i))
            if (abs(off.x) > EPS || abs(off.y) > EPS) {
                if (abs(off.x) > EPS) {
                    updates.add(Update(secLower, secDisplay, "x", fmtNum((t.offsetX + off.x) / gs)))
                }
                if (abs(off.y) > EPS) {
                    updates.add(Update(secLower, secDisplay, "y", fmtNum((t.offsetY + off.y) / gs)))
                }
                changes.add("炮塔 ${t.name} 位置")
            }
            val mu = scene.muzzleOffset(i)
            val bhAdj = scene.muzzleHeightOffset(i)
            if (abs(mu.x) > EPS || abs(mu.y) > EPS || abs(bhAdj) > EPS) {
                if (abs(mu.x) > EPS) {
                    updates.add(Update(secLower, secDisplay, "barrelX", fmtNum((t.barrelX + mu.x) / gs)))
                }
                if (abs(mu.y) > EPS) {
                    // Source: barrelY and size cannot both exist. If the section uses size (same meaning),
                    // update size instead of adding a conflicting barrelY key.
                    val sec = doc.sections[secLower]
                    val yKey = if (sec != null && !sec.keys.containsKey("barrelY") && sec.keys.containsKey("size")) {
                        "size"
                    } else {
                        "barrelY"
                    }
                    updates.add(Update(secLower, secDisplay, yKey, fmtNum((t.barrelY + mu.y) / gs)))
                }
                if (abs(bhAdj) > EPS) {
                    updates.add(Update(secLower, secDisplay, "barrelHeight", fmtNum(t.barrelHeight + bhAdj)))
                }
                changes.add("开火点 ${t.name}")
            }
        }

        // ---- legs / arms: preview offset is in unit screen space; invert body rotation to local x/y
        val unitAngle = if (spec.lockLegRotationWithMainTurret) {
            RwUnitRenderer.mainTurretAngle(scene)
        } else {
            scene.rotation
        }
        val rr = Math.toRadians(unitAngle.toDouble())
        val cs = cos(rr).toFloat()
        val sn = sin(rr).toFloat()
        for (i in spec.legs.indices) {
            val l = spec.legs[i]
            val adj = scene.offset(UnitPreviewKeys.leg(i))
            if (abs(adj.x) <= EPS && abs(adj.y) <= EPS) continue
            // body local (positionX, positionY) -> world: wx = cos*py - sin*px, wy = cos*px + sin*py
            // inverse: dpx = cos*wy + sin*wx, dpy = cos*wx - sin*wy
            val dLocalX = cs * adj.y + sn * adj.x
            val dLocalY = cs * adj.x - sn * adj.y
            val num = if (l.isLeg) l.name.removePrefix("leg") else l.name.removePrefix("arm")
            val secDisplay = (if (l.isLeg) "leg_" else "arm_") + num
            val secLower = secDisplay.lowercase(Locale.ROOT)
            if (abs(dLocalX) > EPS) {
                updates.add(Update(secLower, secDisplay, "x", fmtNum(l.positionX + dLocalX)))
            }
            if (abs(dLocalY) > EPS) {
                updates.add(Update(secLower, secDisplay, "y", fmtNum(l.positionY + dLocalY)))
            }
            changes.add("${if (l.isLeg) "腿" else "臂"} ${l.name}")
        }

        if (updates.isEmpty()) {
            return Result(text, emptyList(), skipped, false)
        }
        val newText = applyUpdates(text, doc, updates)
        if (newText == text) {
            return Result(text, emptyList(), skipped, false)
        }
        return Result(newText, changes.toList(), skipped, true)
    }

    // ------------------------------------------------------------------ text editing

    private val HEADER_RE = Regex("^\\s*\\[([^\\[\\]]*)]\\s*$")

    private fun applyUpdates(text: String, doc: RwDocIndex, updates: List<Update>): String {
        val bom = text.startsWith("\uFEFF")
        val body = if (bom) text.substring(1) else text
        val eol = if (body.contains("\r\n")) "\r\n" else "\n"
        val endedWithEol = body.endsWith("\n")
        val lines = body.split("\n").map { it.removeSuffix("\r") }.toMutableList()
        if (endedWithEol && lines.isNotEmpty() && lines.last().isEmpty()) {
            lines.removeAt(lines.lastIndex)
        }

        val doc = RwDocIndex.parse(text)
        // Collect all section header line numbers (including comment sections) for range ends.
        val allHeaders = ArrayList<Int>()
        var inTriple = false
        for ((idx, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (inTriple) {
                if (trimmed.contains("\"\"\"")) inTriple = false
                continue
            }
            if (trimmed.startsWith("[")) {
                val hash = line.indexOf('#')
                val codeTrim = (if (hash >= 0) line.substring(0, hash) else line).trim()
                if (HEADER_RE.matchEntire(codeTrim) != null) allHeaders.add(idx)
            }
            if (trimmed.contains("\"\"\"")) {
                val n = Regex("\"\"\"").findAll(trimmed).count()
                if (n % 2 == 1) inTriple = true
            }
        }
        fun sectionEnd(startLine: Int): Int {
            for (h in allHeaders) {
                if (h > startLine) return h
            }
            return lines.size
        }

        // 1) replace existing key lines (first occurrence — matches RwDocIndex semantics)
        val missingBySection = LinkedHashMap<String, MutableList<Update>>()
        val existingSections = HashMap<String, RwSectionInfo>()
        for (u in updates) {
            val sec = doc.sections[u.sectionLower]
            if (sec != null) {
                existingSections[u.sectionLower] = sec
                val keyInfo = sec.keys[u.key.lowercase(Locale.ROOT)]
                if (keyInfo != null && keyInfo.line in lines.indices) {
                    lines[keyInfo.line] = replaceLineValue(lines[keyInfo.line], u.key, u.value)
                } else {
                    missingBySection.getOrPut(u.sectionLower) { ArrayList() }.add(u)
                }
            } else {
                missingBySection.getOrPut(u.sectionLower) { ArrayList() }.add(u)
            }
        }

        // 2) insert missing keys into existing sections (descending so earlier indices stay valid)
        val inserts = ArrayList<Pair<Int, List<String>>>()
        for ((secLower, list) in missingBySection) {
            val sec = existingSections[secLower] ?: continue
            val end = sectionEnd(sec.line)
            var idx = end
            while (idx > sec.line + 1 && lines[idx - 1].isBlank()) idx--
            inserts.add(idx to list.map { "${it.key}: ${it.value}" })
        }
        inserts.sortByDescending { it.first }
        for ((idx, newLines) in inserts) {
            lines.addAll(idx.coerceIn(0, lines.size), newLines)
        }

        // 3) append entirely new sections (e.g. implicit turret_1)
        for ((secLower, list) in missingBySection) {
            if (existingSections[secLower] != null) continue
            if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
            lines.add("[${list.first().sectionDisplay}]")
            for (u in list) lines.add("${u.key}: ${u.value}")
        }

        val joined = lines.joinToString(eol)
        return (if (bom) "\uFEFF" else "") + joined + (if (endedWithEol && lines.isNotEmpty()) eol else "")
    }

    private fun replaceLineValue(line: String, key: String, value: String): String {
        val first = line.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return "$key: $value"
        val colon = line.indexOf(':', first)
        val eq = line.indexOf('=', first)
        val sep = when {
            colon >= 0 && (eq < 0 || colon < eq) -> colon
            eq >= 0 -> eq
            else -> -1
        }
        if (sep < 0) return "$key: $value"
        val prefix = line.substring(0, sep + 1)
        val rest = line.substring(sep + 1)
        var comment = ""
        val trimmedStart = rest.indexOfFirst { !it.isWhitespace() }
        if (trimmedStart >= 0) {
            val hash = rest.indexOf('#', trimmedStart + 1)
            if (hash >= 0) comment = " " + rest.substring(hash).trimEnd()
        }
        return prefix + " " + value + comment
    }
}
