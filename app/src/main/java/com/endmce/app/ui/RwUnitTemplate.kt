package com.endmce.app.ui

import java.io.File
import java.util.Locale

/**
 * Baseline unit template (单位通用模板) and completeness checks for mod-folder
 * `.ini` unit files.
 *
 * Only `.ini` files inside a recognized mod folder are checked for the basic
 * template structure (mod-info.txt ancestor, or a rustedWarfare/{units,mods}
 * path). Plain `.txt` / `.template` files in a mod folder keep the normal
 * code-table syntax/type validation only — no completeness errors.
 *
 * `copyFrom` files (same folder, up to 10 levels) are resolved best-effort so
 * units that inherit [core]/[graphics]/[attack]/[movement] from a common file
 * are not falsely reported. If a copyFrom target cannot be read (archive,
 * privileged path, ROOT:/CORE: target, missing file), the completeness check is
 * skipped rather than producing false positives.
 */
object RwUnitTemplate {
    /** Marker stored in [RwIssue.fix] so the diagnostics UI can show a quick-fill action. */
    const val FIX_ID = "unit_basic"

    val TEMPLATE: String = """
[core]
name:template
price: 1000
maxHp: 2
mass: 3000
radius:0
#isBuilding:true
#如果单位是建筑物，那么默认移动类型为NONE
[graphics]
image:SHARED:blank.png
#image_wreak:NONE
#单位死亡图像如果不需要图像的时候则NONE
[attack]
canAttack: false
canAttackFlyingUnits: false
canAttackLandUnits:   true
canAttackUnderwaterUnits: false
[movement]
movementType:NONE
#单位移动类型
#moveSpeed:1
#如果单位移动类型为NONE外的，必须填入移动速度
""".trimIndent()

    private val CORE_REQ = listOf(
        "name" to "name",
        "price" to "price",
        "maxhp" to "maxHp",
        "mass" to "mass",
        "radius" to "radius",
    )
    private val ATTACK_REQ = listOf(
        "canattack" to "canAttack",
        "canattackflyingunits" to "canAttackFlyingUnits",
        "canattacklandunits" to "canAttackLandUnits",
        "canattackunderwaterunits" to "canAttackUnderwaterUnits",
    )

    private val DEFAULTS: Map<String, Map<String, String>> = mapOf(
        "core" to mapOf(
            "name" to "template",
            "price" to "1000",
            "maxhp" to "2",
            "mass" to "3000",
            "radius" to "0",
        ),
        "graphics" to mapOf("image" to "SHARED:blank.png"),
        "attack" to mapOf(
            "canattack" to "false",
            "canattackflyingunits" to "false",
            "canattacklandunits" to "true",
            "canattackunderwaterunits" to "false",
        ),
        "movement" to mapOf(
            "movementtype" to "NONE",
            "movespeed" to "1",
        ),
    )

    private class Parsed(
        val sectionLines: MutableMap<String, Int> = LinkedHashMap(),
        val keys: MutableMap<String, MutableMap<String, String>> = LinkedHashMap(),
    ) {
        fun value(section: String, key: String): String? =
            keys[section]?.get(key.lowercase(Locale.ROOT))
    }

    data class MissingGroup(
        val section: String,
        val keys: List<String>,
        val wholeSection: Boolean,
        val sectionLine: Int?,
        val note: String = "",
    )

    data class Analysis(
        val missing: List<MissingGroup>,
        /** False when completeness doesn't apply (non-ini, not a mod folder, dont_load, unresolved copyFrom). */
        val applicable: Boolean,
    )

    private fun baseName(fileName: String): String =
        fileName.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.ROOT)

    /** True when [fileName] is a `.ini` inside a mod folder context. */
    fun isModIni(fileName: String): Boolean {
        if (!baseName(fileName).endsWith(".ini")) return false
        val norm = fileName.replace('\\', '/')
        if (!norm.contains('/')) return false
        val lower = norm.lowercase(Locale.ROOT)
        if (lower.contains("/rustedwarfare/units/") || lower.contains("/rustedwarfare/mods/") ||
            lower.contains("/com.corrodinggames.rts/files/units/") ||
            lower.contains("/com.corrodinggames.rts/files/mods/")
        ) {
            return true
        }
        var dir = try {
            File(fileName).absoluteFile.parentFile
        } catch (_: Throwable) {
            null
        }
        var depth = 0
        while (dir != null && depth < 8) {
            try {
                if (File(dir, "mod-info.txt").isFile) return true
                if (dir.listFiles()?.any { it.isFile && it.name.equals("mod-info.txt", true) } == true) return true
            } catch (_: Throwable) {
            }
            dir = dir.parentFile
            depth++
        }
        return false
    }

    private fun parse(text: String): Parsed {
        val out = Parsed()
        var section = ""
        var inComment = false
        for ((idx, raw) in text.split('\n').withIndex()) {
            val line = raw.removeSuffix("\r")
            val s = line.trim()
            if (s.isEmpty()) continue
            if (s.startsWith("[") && !s.startsWith("[[")) {
                val close = s.indexOf(']')
                if (close > 1) {
                    val inner = s.substring(1, close).trim().lowercase(Locale.ROOT)
                    if (inner.isEmpty()) continue
                    section = inner
                    inComment = inner.startsWith("comment_")
                    if (!inComment && !out.sectionLines.containsKey(inner)) out.sectionLines[inner] = idx
                    if (!inComment && !out.keys.containsKey(inner)) out.keys[inner] = LinkedHashMap()
                    continue
                }
            }
            if (inComment || section.isEmpty()) continue
            if (s.startsWith("#") || s.startsWith(";") || s.startsWith("//")) continue
            if (s.startsWith("'''")) continue
            val colon = line.indexOf(':')
            val eq = line.indexOf('=')
            val sep = when {
                colon >= 0 && (eq < 0 || colon < eq) -> colon
                eq >= 0 -> eq
                else -> -1
            }
            if (sep <= 0) continue
            val key = line.substring(0, sep).trim().lowercase(Locale.ROOT)
            if (key.isEmpty() || key.startsWith("@")) continue
            var value = line.substring(sep + 1).trim()
            val hash = value.indexOf('#')
            if (hash >= 0) value = value.substring(0, hash).trim()
            out.keys.getOrPut(section) { LinkedHashMap() }[key] = value
        }
        return out
    }

    private fun resolveCopyFile(baseDir: File?, rawToken: String): File? {
        if (baseDir == null) return null
        val token = rawToken.trim().trim('"', '\'')
        if (token.isEmpty()) return null
        val direct = File(baseDir, token)
        if (direct.isFile) return direct
        if (!token.contains('.')) {
            val withIni = File(baseDir, "$token.ini")
            if (withIni.isFile) return withIni
        }
        // Case-insensitive match for single-segment names (FUSE/ext4 case differences).
        if (!token.contains('/') && !token.contains('\\')) {
            try {
                baseDir.listFiles()?.firstOrNull {
                    it.isFile && (it.name.equals(token, true) || it.name.equals("$token.ini", true))
                }?.let { return it }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun mergeInto(dst: Parsed, src: Parsed, overwrite: Boolean) {
        for ((sec, kv) in src.keys) {
            val dm = dst.keys.getOrPut(sec) { LinkedHashMap() }
            for ((k, v) in kv) {
                if (overwrite || !dm.containsKey(k)) dm[k] = v
            }
        }
        for ((sec, line) in src.sectionLines) {
            if (!dst.sectionLines.containsKey(sec)) dst.sectionLines[sec] = line
        }
    }

    private fun resolveEffective(
        fileName: String,
        own: Parsed,
        depth: Int,
        visited: MutableSet<String>,
    ): Parsed? {
        val copyFrom = own.value("core", "copyfrom")?.trim()
        if (copyFrom.isNullOrEmpty()) return own
        if (depth > 10) return null
        val file = try {
            File(fileName).absoluteFile
        } catch (_: Throwable) {
            return null
        }
        val key = try {
            file.canonicalPath
        } catch (_: Throwable) {
            file.absolutePath
        }
        if (!visited.add(key)) return null
        val baseDir = file.parentFile
        val effective = Parsed()
        try {
            // Game splits copyFrom by comma only; supports ROOT:/CORE: which we
            // cannot resolve safely here → skip completeness (return null).
            for (rawPart in copyFrom.split(',')) {
                val part = rawPart.trim()
                if (part.isEmpty() || part == "null") continue
                if (part.contains("..") || part.startsWith("ROOT:") || part.startsWith("CORE:")) return null
                val target = resolveCopyFile(baseDir, part) ?: return null
                val targetText = try {
                    target.readText(Charsets.UTF_8)
                } catch (_: Throwable) {
                    return null
                }
                val targetParsed = parse(targetText)
                val base = resolveEffective(target.absolutePath, targetParsed, depth + 1, visited) ?: return null
                // Among multiple parents, earlier files fill values first; own wins later.
                mergeInto(effective, base, overwrite = false)
            }
            mergeInto(effective, own, overwrite = true)
            return effective
        } finally {
            visited.remove(key)
        }
    }

    private fun hasValue(p: Parsed, section: String, key: String): Boolean {
        val v = p.value(section, key)?.trim() ?: return false
        if (v.isEmpty()) return false
        return !v.equals("IGNORE", ignoreCase = true)
    }

    private fun isTrue(value: String?): Boolean {
        val v = value?.trim()?.lowercase(Locale.ROOT) ?: return false
        return v == "true" || v == "1"
    }

    /** Analyze the file's basic-template completeness (only for mod-folder `.ini`). */
    fun analyze(fileName: String, text: String): Analysis {
        if (!isModIni(fileName)) return Analysis(emptyList(), false)
        val own = parse(text)
        if (isTrue(own.value("core", "dont_load"))) return Analysis(emptyList(), false)
        val effective = resolveEffective(fileName, own, 0, HashSet()) ?: return Analysis(emptyList(), false)
        val missing = ArrayList<MissingGroup>()

        val coreMissing = ArrayList<String>()
        for ((k, label) in CORE_REQ) if (!hasValue(effective, "core", k)) coreMissing.add(label)
        if (coreMissing.isNotEmpty()) {
            val whole = effective.keys["core"].isNullOrEmpty()
            missing.add(
                MissingGroup(
                    section = "core",
                    keys = coreMissing,
                    wholeSection = whole,
                    sectionLine = own.sectionLines["core"],
                )
            )
        }
        if (!hasValue(effective, "graphics", "image")) {
            val whole = effective.keys["graphics"].isNullOrEmpty()
            missing.add(
                MissingGroup(
                    section = "graphics",
                    keys = listOf("image"),
                    wholeSection = whole,
                    sectionLine = own.sectionLines["graphics"],
                )
            )
        }
        val isBuilding = isTrue(effective.value("core", "isBuilding"))
        if (!isBuilding) {
            val attackMissing = ArrayList<String>()
            for ((k, label) in ATTACK_REQ) if (!hasValue(effective, "attack", k)) attackMissing.add(label)
            if (attackMissing.isNotEmpty()) {
                missing.add(
                    MissingGroup(
                        section = "attack",
                        keys = attackMissing,
                        wholeSection = effective.keys["attack"].isNullOrEmpty(),
                        sectionLine = own.sectionLines["attack"],
                    )
                )
            }
            val mt = effective.value("movement", "movementType")?.trim()
            if (mt.isNullOrEmpty() || mt.equals("IGNORE", ignoreCase = true)) {
                missing.add(
                    MissingGroup(
                        section = "movement",
                        keys = listOf("movementType"),
                        wholeSection = effective.keys["movement"].isNullOrEmpty(),
                        sectionLine = own.sectionLines["movement"],
                    )
                )
            } else if (!mt.equals("NONE", ignoreCase = true)) {
                // movementType is set to a real movement type → moveSpeed is required.
                if (!hasValue(effective, "movement", "moveSpeed")) {
                    missing.add(
                        MissingGroup(
                            section = "movement",
                            keys = listOf("moveSpeed"),
                            wholeSection = false,
                            sectionLine = own.sectionLines["movement"],
                            note = "movementType 非 NONE 时必填",
                        )
                    )
                }
            }
        }
        return Analysis(missing, true)
    }

    /** Convert completeness findings into validator issues with a quick-fill marker. */
    fun validateBasics(fileName: String, text: String): List<RwIssue> {
        val analysis = analyze(fileName, text)
        if (!analysis.applicable || analysis.missing.isEmpty()) return emptyList()
        val lines = text.split('\n')
        val lastLine = (lines.size - 1).coerceAtLeast(0)
        return analysis.missing.map { g ->
            val lineNo = (g.sectionLine ?: lastLine).coerceIn(0, lastLine)
            val keyList = g.keys.joinToString("、")
            val msg = if (g.wholeSection) {
                "缺少基础单位代码节 [${g.section}]：$keyList"
            } else {
                "[${g.section}] 缺少基础单位代码：$keyList" + if (g.note.isNotEmpty()) "（${g.note}）" else ""
            }
            RwIssue(
                line = lineNo,
                startCol = 0,
                endCol = 0,
                message = msg,
                fix = FIX_ID,
            )
        }
    }

    private fun defaultNameFor(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val stem = if (base.lowercase(Locale.ROOT).endsWith(".ini")) base.dropLast(4) else base
        val cleaned = stem.trim().map { ch ->
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_'
        }.joinToString("")
        return cleaned.ifBlank { "template" }
    }

    private fun defaultLinesFor(section: String, keys: List<String>, fileName: String): List<String> {
        val defaults = DEFAULTS[section] ?: emptyMap()
        val out = ArrayList<String>(keys.size)
        for (display in keys) {
            val lower = when (section) {
                "core" -> CORE_REQ.firstOrNull { it.second == display }?.first
                "attack" -> ATTACK_REQ.firstOrNull { it.second == display }?.first
                "movement" -> if (display == "movementType") "movementtype" else "movespeed"
                "graphics" -> "image"
                else -> display.lowercase(Locale.ROOT)
            } ?: display.lowercase(Locale.ROOT)
            val value = if (section == "core" && lower == "name") defaultNameFor(fileName)
            else defaults[lower] ?: ""
            out.add("$display: $value")
        }
        return out
    }

    /**
     * Quick-fill missing basic template pieces into [text]. Empty/text-only files
     * receive the full baseline template; partial files get only the missing keys
     * inserted into their existing sections (or new sections appended).
     */
    fun fillMissing(text: String, fileName: String): String {
        val analysis = analyze(fileName, text)
        if (!analysis.applicable || analysis.missing.isEmpty()) return text
        val hasCode = text.lineSequence().any { raw ->
            val s = raw.trim()
            s.isNotEmpty() && !s.startsWith("#") && !s.startsWith(";") && !s.startsWith("//")
        }
        if (!hasCode) {
            if (text.isBlank()) return TEMPLATE + "\n"
            return text.trimEnd('\n') + "\n\n" + TEMPLATE + "\n"
        }
        val lines = text.split('\n').toMutableList()
        // Remove a single trailing empty element caused by a final newline so we
        // re-add it cleanly at the end.
        val hadTrailingNewline = lines.isNotEmpty() && lines.last().isEmpty()
        if (hadTrailingNewline) lines.removeAt(lines.size - 1)

        val headerLineBySection = HashMap<String, Int>()
        val sectionOrder = ArrayList<String>()
        for (i in lines.indices) {
            val s = lines[i].trim()
            if (s.startsWith("[") && s.contains("]")) {
                val inner = s.substringAfter('[').substringBefore(']').trim().lowercase(Locale.ROOT)
                if (inner.isNotEmpty()) {
                    if (!headerLineBySection.containsKey(inner)) {
                        headerLineBySection[inner] = i
                        sectionOrder.add(inner)
                    }
                }
            }
        }
        fun sectionEnd(sec: String): Int {
            val start = headerLineBySection[sec] ?: return lines.size
            var end = lines.size
            for (other in headerLineBySection.values) {
                if (other > start && other < end) end = other
            }
            return end
        }

        val insertAt = HashMap<Int, MutableList<String>>()
        val appendBlocks = ArrayList<Pair<String, List<String>>>()
        for (group in analysis.missing) {
            val linesToAdd = defaultLinesFor(group.section, group.keys, fileName)
            if (linesToAdd.isEmpty()) continue
            if (headerLineBySection.containsKey(group.section)) {
                var at = sectionEnd(group.section)
                while (at > (headerLineBySection[group.section] ?: 0) + 1 && lines[at - 1].isBlank()) at--
                insertAt.getOrPut(at) { ArrayList() }.addAll(linesToAdd)
            } else {
                appendBlocks.add(group.section to linesToAdd)
            }
        }

        val out = ArrayList<String>(lines.size + 16)
        for (i in 0..lines.size) {
            insertAt[i]?.let { out.addAll(it) }
            if (i < lines.size) out.add(lines[i])
        }
        while (out.isNotEmpty() && out.last().isBlank()) out.removeAt(out.size - 1)
        for ((sec, keyLines) in appendBlocks) {
            if (out.isNotEmpty()) out.add("")
            out.add("[$sec]")
            out.addAll(keyLines)
        }
        val result = out.joinToString("\n")
        return if (hadTrailingNewline || result.isNotEmpty()) "$result\n" else result
    }
}
