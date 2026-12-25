package com.endmce.app.ui

import java.io.File

/**
 * JVM regression harness for RwCompletion / RwValidator.
 *
 * Usage (see tools/rw_selftest/run.sh):
 *   RwRegressionKt <rw_codes.tsv> [RW assets/units dir] [RW assets/builtin_mods dir]
 *
 * Runs positive/negative validation fixtures and, when APK asset directories
 * are supplied, validates every official Rusted Warfare 1.15 code file and
 * requires zero issues.
 */
private data class Case(
    val name: String,
    val file: String,
    val text: String,
    val expectEmpty: Boolean = false,
    val want: List<String> = emptyList(),
    val exactCount: Int? = null,
)

private fun buildCases(): List<Case> {
    val cases = ArrayList<Case>()
    fun pos(name: String, file: String, text: String) { cases.add(Case(name, file, text, expectEmpty = true)) }
    fun neg(name: String, file: String, text: String, vararg want: String) {
        cases.add(Case(name, file, text, want = want.toList()))
    }

    pos(
        "valid core",
        "core.ini",
        """
[core]
name: testTank
displayText: 测试 # comment
displayDescription:
price: 500
maxHp: 1000
techLevel: 2
strictLevel: 0
buildSpeed: 0.5s
isLocked: false
isBuilder: true
""".trimIndent(),
    )

    pos(
        "valid colors, enums and quadrants",
        "effect.ini",
        """
[effect_test]
color: white
lightColor: #8FFF
drawType: displacement
stripIndex: projectiles2
[effect_short]
color: #abc
stripIndex: 7
[effect_long]
color: #112233
stripIndex: dust
[effect_argb]
color: #80ABCDEF
stripIndex: shockwave
[effect_white]
color: WHITE
[effect_comment]
color: red # comment
[effect_hash_comment]
color: #112233 # comment
""".trimIndent(),
    )

    pos(
        "valid price shapes",
        "prices.ini",
        """
[core]
price: credits=1000, ammo=5
maxHp: 100
[action_a]
addResources: hp:-1000
[action_b]
addResources: unsetFlag=1-10, setFlag=2
[action_c]
addResources: gold=5|stone=20
[action_d]
addResources: 4000
[action_e]
addResourcesWithLogic: hp = select( self.parent.energy>5, 10, 20 )
""".trimIndent(),
    )

    pos(
        "valid float/time suffixes",
        "numbers.ini",
        """
[attack]
shootDelay: 5s
canAttackFlyingUnits: if not self.flying
[projectile_1]
wobbleFrequency: 0.4s
life: 250ms
[core]
buildSpeed: 0s
name: x
[leg_1]
moveWarmUp: 0.1s
""".trimIndent(),
    )

    pos(
        "valid boolean and logic",
        "logic.ini",
        """
[core]
name: testLogic
isLocked: false
[action_a]
isLocked: if not game.nukesEnabled()
autoTrigger: if self.hp(lessThan=100) or self.energy(greaterThan=5)
autoTriggerOnEvent: tookDamage
[decal_a]
isVisible: if self.ammo == 0
""".trimIndent(),
    )

    pos(
        "valid comment section ignored",
        "comment.ini",
        "[core]\n" +
            "name: ok\n" +
            "[comment_test]\n" +
            "A comment section with 'unbalanced and ([ brackets\n" +
            "maxHp:\n" +
            "'''\n" +
            "[graphics]\n" +
            "total_frames: 1\n",
    )

    pos(
        "valid triple quotes",
        "triple.ini",
        "[core]\n" +
            "name: \"\"\"multi\n" +
            "line text\n" +
            "\"\"\"\n" +
            "displayDescription: \"\"\"\n" +
            "hello world\n" +
            "\"\"\"\n" +
            "maxHp: 100\n",
    )

    pos(
        "valid macros and directives",
        "macros.ini",
        """
@define speed: 1.5
@global flag: true
[core]
name: macroUnit
maxHp: ${'$'}{ 100 + 50 }
buildSpeed: ${'$'}{ 0.0005 / core.nanoFactorySpeed }
[hiddenAction_x]
isVisible: ${'$'}flag
description: %{self.hp}
@copyFromSection: action_selectSlot1
@copyFrom_skipThisSection: true
""".trimIndent(),
    )

    pos(
        "valid old style action/canBuild/animation",
        "legacy.ini",
        """
[core]
action_1_convertTo: unitB
action_1_price: 11000
action_1_text: Upgrade
action_1_buildSpeed: 0.0005
action_1_pos: 0.2
action_1_iconExtraImage: SHARED:icon.png
action_1_iconExtraColor: #AAFFFFFF
action_1_whenBuilding_cannotMove: true
canBuild_1_name: landFactory, airFactory
canBuild_1_pos: 1
canBuild_1_tech: 2
canBuild_1_forceNano: true
[graphics]
animation_moving_start: 0
animation_moving_end: 2
animation_moving_speed: 6
animation_idle_scale_start: 1
animation_idle_scale_end: 1.03
animation_idle_pingPong: true
animation_idle_blendIn: 0.1s
""".trimIndent(),
    )

    pos(
        "valid empty string/unit refs",
        "empty.ini",
        """
[core]
name: emptyTest
displayDescription:
transportUnitsRequireTag:
[action_a]
description:
textPostFix:
textAddUnitName:
""".trimIndent(),
    )

    pos(
        "valid enum lists and opaque args",
        "enum.ini",
        """
[action_a]
autoTriggerOnEvent: newMessage(withTag='attachmentChange'),created
autoTriggerOnEvent: queueItemAdded(withActionTag='actionCancel')
[effect_a]
stripIndex: dust
[effect_b]
stripIndex: shockwave
[animation_a]
onActions: idle, queuedUnits
""".trimIndent(),
    )

    pos(
        "valid mod info",
        "mod-info.txt",
        """
[mod]
title: My Mod
description: desc
tags: a,b
minVersion: v1.15
[music]
sourceFolder: music/
addToNormalPlaylist: true
whenUsingUnitsFromThisMod_playExclusively: false
""".trimIndent(),
    )

    pos(
        "valid template section",
        "template.ini",
        """
[template_buildTurret]
text: Build
isActive: if self.queueSize(empty=true)
setBuilt: 0
buildSpeed: 0s
alsoTriggerAction: tellChangeToParent
""".trimIndent(),
    )

    // ---- negative cases ----
    neg("malformed section", "a.ini", "[core\nname: x\n", "节格式错误")
    neg("empty section", "a.ini", "[]\nname: x\n", "节名不能为空")
    neg("unknown section", "a.ini", "[nope]\nname: x\n", "未知或未完成的节名")
    neg("missing colon", "a.ini", "[core]\nname: x\nmaxHp 100\n", "缺少冒号")
    neg("missing key", "a.ini", "[core]\n: 100\n", "缺少代码名")
    neg("unknown key", "a.ini", "[core]\nname: x\nmaxHpp: 100\n", "未知或未完成的代码名")
    neg("outside section", "a.ini", "name: x\n", "代码不在任何 [节] 内")
    neg("missing numeric value", "a.ini", "[core]\nname: x\nmaxHp:\n", "缺少值")
    neg("missing numeric with comment", "a.ini", "[core]\nname: x\nmaxHp: # comment\n", "缺少值")
    neg("integer wrong", "a.ini", "[core]\nname: x\nmaxHp: 1.5\n", "需要 integer")
    neg("float wrong", "a.ini", "[movement]\nmoveSpeed: fast\n", "需要 float")
    neg("time wrong", "a.ini", "[core]\nbuildSpeed: abc\n", "需要 time")
    neg("bool wrong", "a.ini", "[core]\nisLocked: maybe\n", "需要 boolean")
    neg("logic bool wrong", "a.ini", "[action_a]\nisLocked: maybe\n", "需要 boolean")
    neg("color bad hex", "a.ini", "[effect_a]\ncolor: #12\n", "需要 color")
    neg("color bad name", "a.ini", "[effect_a]\ncolor: notacolor\n", "需要 color")
    neg("price bad", "a.ini", "[core]\nprice: abc\n", "需要 price(s)")
    neg("price bad named", "a.ini", "[action_a]\naddResources: hp=x\n", "资源值无效")
    neg("price missing rhs", "a.ini", "[action_a]\naddResources: hp:\n", "缺少数值")
    neg("enum invalid stripIndex", "a.ini", "[effect_a]\nstripIndex: nope\n", "有效枚举值")
    neg("enum invalid event", "a.ini", "[action_a]\nautoTriggerOnEvent: nope\n", "有效枚举值")
    neg("section aware drawType projectile", "a.ini", "[projectile_1]\ndrawType: displacement\n", "需要 integer")
    neg("old action price invalid", "a.ini", "[core]\naction_1_price: abc\n", "需要 price(s)")
    neg("old action color invalid", "a.ini", "[core]\naction_1_iconExtraColor: #12\n", "需要 color")
    neg("old canBuild pos invalid", "a.ini", "[core]\ncanBuild_1_pos: abc\n", "需要 float")
    neg("old animation start invalid", "a.ini", "[graphics]\nanimation_idle_start: abc\n", "需要 integer")
    neg("old animation pingpong invalid", "a.ini", "[graphics]\nanimation_idle_pingPong: maybe\n", "需要 boolean")
    neg("macro name digit", "a.ini", "@define 1bad: 1\n[core]\nname: x\n", "宏变量名不能以数字开头")
    neg("macro name bad char", "a.ini", "@define a-b: 1\n[core]\nname: x\n", "宏变量名包含非法字符")
    neg("macro nested", "a.ini", "@define bad: ${'$'}{x}\n[core]\nname: x\n", "不能嵌套宏引用")
    neg("macro missing value", "a.ini", "@define bad:\n[core]\nname: x\n", "宏定义缺少值")
    neg("macro malformed", "a.ini", "@define broken\n[core]\nname: x\n", "宏定义格式不完整")
    neg("macro unclosed", "a.ini", "[core]\nname: x\nmaxHp: ${'$'}{abc\n", "宏引用未闭合")
    neg("macro empty", "a.ini", "[core]\nname: x\nmaxHp: ${'$'}{}\n", "宏引用为空")
    neg("strict range", "a.ini", "[core]\nstrictLevel: 2\nname: x\n", "strictLevel 只能是 0 或 1")
    neg("tech low", "a.ini", "[core]\ntechLevel: 0\nname: x\n", "techLevel 范围为 1–3")
    neg("tech high", "a.ini", "[core]\ntechLevel: 4\nname: x\n", "techLevel 范围为 1–3")
    neg("duplicate strict", "a.ini", "[core]\nstrictLevel: 1\nname: a\nname: b\n", "重复的代码名")
    neg("name self", "a.ini", "[core]\nname: self\n", "名称不能为 self")
    neg("name self dot", "a.ini", "[core]\nname: self.name\n", "名称不能为 self")
    neg("copyFrom dotdot", "a.ini", "[core]\ncopyFrom: ../a.ini\n", "copyFrom 路径不允许包含")
    neg("unclosed quote", "a.ini", "[action_a]\nisLocked: if self.name == \"abc\n", "引号未闭合")
    neg("unclosed bracket", "a.ini", "[action_a]\nisLocked: if (self.hp > 0\n", "括号未闭合")
    neg("extra bracket", "a.ini", "[action_a]\nisLocked: if self.hp > 0)\n", "多余的右括号")
    neg("mismatched bracket", "a.ini", "[action_a]\nisLocked: if (self.hp > 0]\n", "括号不匹配")
    neg("if missing cond", "a.ini", "[action_a]\nisLocked: if\n", "if 缺少条件")
    neg("and missing right", "a.ini", "[action_a]\nisLocked: if self.hp > 0 and\n", "and 缺少右侧条件")
    neg("or missing left", "a.ini", "[action_a]\nisLocked: if or self.hp > 0\n", "or 缺少左侧条件")
    neg("not missing cond", "a.ini", "[action_a]\nisLocked: if not\n", "not 缺少条件")
    neg("assignment in logic", "a.ini", "[action_a]\nisLocked: if self.hp = 0\n", "赋值符号 '='")
    neg("triple unclosed", "a.ini", "[core]\nname: \"\"\"\nabc\n", "三引号未闭合")
    neg("triple single", "a.ini", "[core]\ndisplayText: '''" + "abc'''\n", "不支持的引号")
    neg("invalid mod info", "mod-info.txt", "[mod]\ntitle: x\n[music]\naddToNormalPlaylist: maybe\n", "需要 boolean")
    neg("comment section resumes", "a.ini", "[comment_a]\nanything\n[core]\nmaxHp: abc\n", "需要 integer")

    pos(
        "valid section-aware keys and ignore",
        "aware.ini",
        "@define hpBase: 100\n" +
            "[core]\n" +
            "name: aware\n" +
            "maxHp: IGNORE\n" +
            "displayDescription: IGNORE\n" +
            "[decal_a]\n" +
            "frame: self.resource.slotid-1\n" +
            "imageScale: self.hp\n" +
            "[canBuild_1]\n" +
            "name: tank\n" +
            "addResources: hp:-1000\n" +
            "[action_a]\n" +
            "isLocked: if not game.nukesEnabled()\n" +
            "addResources: hp:-1000\n",
    )

    pos(
        "strictLevel 0 allows duplicates",
        "dup.ini",
        "[core]\nstrictLevel: 0\nname: a\nname: b\n",
    )

    neg("section after comment validated", "a.ini", "[comment_x]\nprose\n[bad]\nname: x\n", "未知或未完成的节名")
    neg("color comment only invalid", "a.ini", "[effect_a]\ncolor: # comment\n", "缺少值")
    neg("pct macro unclosed", "a.ini", "[core]\nname: x\ndescription: hello %{self.hp\n", "宏引用未闭合")
    neg("old animation blendIn invalid", "a.ini", "[graphics]\nanimation_idle_blendIn: abc\n", "需要 time")
    neg("projectile frame expression invalid", "a.ini", "[projectile_1]\nframe: self.hp\n", "需要 integer")

    cases.add(Case("macro unclosed exact one", "a.ini", "[core]\nname: x\nmaxHp: ${'$'}{abc\n", exactCount = 1))
    cases.add(Case("triple unclosed exact one", "a.ini", "[core]\nname: \"\"\"\nabc\n", exactCount = 1))
    cases.add(Case("triple single exact one", "a.ini", "[core]\ndisplayText: '''" + "abc'''\n", exactCount = 1))

    return cases
}

private fun validateOfficial(tsvLoaded: Boolean, dirs: List<String>): Int {
    var totalFiles = 0
    var filesWithIssues = 0
    var totalIssues = 0
    for (root in dirs) {
        val base = File(root)
        val files = if (base.isFile) listOf(base) else base.walkTopDown().filter { it.isFile }.sortedBy { it.path }.toList()
        for (f in files) {
            val name = f.name
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in setOf("ini", "template", "txt")) continue
            if (name.equals("do_NOT_put_your_modded_units_here.txt", true)) continue
            val text = try { f.readText(Charsets.UTF_8) } catch (e: Throwable) { continue }
            if (!RwValidator.isValidationTarget(name, text)) continue
            totalFiles++
            val issues = RwValidator.validate(f.absolutePath, text)
            if (issues.isNotEmpty()) {
                filesWithIssues++
                totalIssues += issues.size
                println("== OFFICIAL ISSUES ${f.path} (${issues.size})")
                val lines = text.split('\n')
                for (iss in issues.take(8)) {
                    val line = lines.getOrNull(iss.line) ?: ""
                    println("  L${iss.line + 1}:${iss.startCol}-${iss.endCol} ${iss.message} | ${line.trim().take(100)}")
                }
            }
        }
    }
    println("OFFICIAL files=$totalFiles filesWithIssues=$filesWithIssues issues=$totalIssues")
    return if (filesWithIssues == 0) 0 else 1
}

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        println("usage: RwRegressionKt <rw_codes.tsv> [official dirs...]")
        return
    }
    RwCompletion.loadTableFromTsv(File(args[0]).readText(Charsets.UTF_8))

    // Completion lookup sanity: section-aware duplicate key types.
    check(RwCompletion.lookupKey("drawType", "effect_x")?.type == "enum") { "effect drawType should be enum" }
    check(RwCompletion.lookupKey("drawType", "projectile_1")?.type == "integer") { "projectile drawType should be integer" }
    check(RwCompletion.lookupKey("isLocked", "core")?.type == "boolean") { "core isLocked should be boolean" }
    check(RwCompletion.lookupKey("isLocked", "action_x")?.type.equals("Logicbooleanean", true)) { "action isLocked should be LogicBoolean" }
    check(RwCompletion.lookupKey("frame", "decal_x")?.type.equals("LogicNumber", true)) { "decal frame should be LogicNumber" }
    check(RwCompletion.lookupKey("stripIndex", "effect_x")?.type == "integer/enum") { "stripIndex type" }
    val searchDuplicates = RwCompletion.allItems().filter { it.kind == "k" && it.code.equals("isLocked", true) }
    check(searchDuplicates.size == 1) { "display items should keep a single isLocked entry, got ${searchDuplicates.size}" }
    // Right-side code-table catalog: 21 merged section groups + 3 global groups.
    val groups = RwCompletion.catalogGroups()
    check(groups.count { !it.isGlobal } == 21) { "expected 21 section groups, got ${groups.size}" }
    check(groups.firstOrNull { it.id == "core" }?.items?.size == 181) { "core group count" }
    check(groups.firstOrNull { it.id == "action_hidden" }?.items?.size == 225) { "action/hiddenAction merged count" }
    check(groups.firstOrNull { it.id == "leg_arm" }?.items?.size == 42) { "leg/arm merged count" }
    check(groups.firstOrNull { it.id == "template_name" }?.items?.isEmpty() == true) { "template_NAME should be empty" }
    check(groups.filter { it.isGlobal }.sumOf { it.items.size } == 152) { "global items (144 logic + 6 values + 2 common)" }
    check(groups.sumOf { it.items.size } == 1212) { "catalog total items, got ${groups.sumOf { it.items.size }}" }
    println("CATALOG groups=${groups.size} items=${groups.sumOf { it.items.size }}")

    // Unit template completeness: only mod-folder .ini, fillMissing repairs, txt exempt, copyFrom inherited.
    val modDir = File(System.getProperty("java.io.tmpdir"), "rw_unit_test_" + System.nanoTime())
    modDir.mkdirs()
    try {
        File(modDir, "mod-info.txt").writeText("name: test\n")
        val partialFile = File(modDir, "partial.ini")
        val partialText = "[core]\nname: partialUnit\n"
        partialFile.writeText(partialText)
        val partialIssues = RwValidator.validate(partialFile.absolutePath, partialText)
        check(partialIssues.any { it.message.contains("缺少基础单位代码") && it.fix == RwUnitTemplate.FIX_ID }) {
            "partial mod .ini should report basic-template issues, got: $partialIssues"
        }
        val fixed = RwUnitTemplate.fillMissing(partialText, partialFile.absolutePath)
        val fixedIssues = RwValidator.validate(partialFile.absolutePath, fixed)
        check(fixedIssues.none { it.message.contains("缺少基础单位代码") }) {
            "fillMissing should repair basic-template issues: $fixedIssues ; $fixed"
        }
        check(fixedIssues.isEmpty()) { "filled template should validate cleanly: $fixedIssues ; $fixed" }
        val txtFile = File(modDir, "template.txt")
        val txtIssues = RwValidator.validate(txtFile.absolutePath, partialText)
        check(txtIssues.none { it.message.contains("缺少基础单位代码") }) { "txt template must skip completeness: $txtIssues" }

        File(modDir, "common.ini").writeText(
            """
            [core]
            dont_load: true
            price: 100
            mass: 3000
            radius: 10
            [graphics]
            image: SHARED:blank.png
            [attack]
            canAttack: false
            canAttackFlyingUnits: false
            canAttackLandUnits: true
            canAttackUnderwaterUnits: false
            [movement]
            movementType: NONE
            """.trimIndent()
        )
        val childFile = File(modDir, "child.ini")
        val childText = "[core]\nname: childUnit\nmaxHp: 5\ncopyFrom: common.ini\n"
        childFile.writeText(childText)
        val childIssues = RwValidator.validate(childFile.absolutePath, childText)
        check(childIssues.isEmpty()) { "copyFrom-inherited unit should pass completeness: $childIssues" }

        val movingFile = File(modDir, "moving.ini")
        val movingText = fixed.replace("movementType: NONE", "movementType: LAND")
        movingFile.writeText(movingText)
        val movingIssues = RwValidator.validate(movingFile.absolutePath, movingText)
        check(movingIssues.any { it.message.contains("moveSpeed") }) { "non-NONE movementType requires moveSpeed: $movingIssues" }
        val movingFixed = RwUnitTemplate.fillMissing(movingText, movingFile.absolutePath)
        check(movingFixed.contains("moveSpeed: 1")) { "fillMissing should add moveSpeed: 1 ; $movingFixed" }
        println("UNIT_TEMPLATE checks=6 ok")

        // Unit-type 待填入 options: vanilla + current mod folder units, grouped, IGNORE special last.
        val unitDir = File(modDir, "units").apply { mkdirs() }
        val modUnitFile = File(unitDir, "myTank.ini")
        modUnitFile.writeText("[core]\nname: myTank\nprice: 1\nmaxHp: 1\nmass: 1\nradius: 0\n")
        File(unitDir, "hidden.ini").writeText("[core]\nname: hiddenUnit\ndont_load: true\n")
        RwUnitCatalog.invalidateModCache()
        RwUnitCatalog.loadVanillaForTest(listOf("tank", "builder", "aaBeamGunship"))
        val uInfo = RwFieldFill.analyzeLine("spawnUnits: ", 12, modUnitFile.absolutePath)
        check(uInfo != null && uInfo.typeLabel == "单位类型") { "unit field should be unit type: $uInfo" }
        val optGroups = uInfo!!.options.groupBy({ it.group }, { it.value })
        check(optGroups["原版单位"] == listOf("tank", "builder", "aaBeamGunship")) { "vanilla group: $optGroups" }
        check(optGroups["模组单位"] == listOf("childUnit", "myTank", "partialUnit")) {
            "mod group should scan all .ini units in current mod folder (skip dont_load): $optGroups"
        }
        check(optGroups["特殊"] == listOf("IGNORE")) { "special group: $optGroups" }
        val gLabels = uInfo.options.map { it.group }.distinct()
        check(gLabels == listOf("原版单位", "模组单位", "特殊")) { "group order: $gLabels" }
        val outsideFile = File(System.getProperty("java.io.tmpdir"), "rw_outside_" + System.nanoTime() + ".ini")
        val outside = RwFieldFill.analyzeLine("spawnUnits: ", 12, outsideFile.absolutePath)
        check(outside != null && outside.options.none { it.group == "模组单位" }) {
            "outside mod folder has no mod units: ${outside?.options?.map { it.group + ':' + it.value }}"
        }
        println("UNIT_FILL checks=5 ok")

        // Path reference resolver (ROOT/CORE/SHARED/relative/archive) + 待填入 jump candidate.
        File(modDir, "shared").mkdirs()
        File(modDir, "shared/x.png").writeText("x")
        File(modDir, "units/sib.ini").writeText("")
        File(modDir, "mod-info.txt").writeText("name: test\n")
        val cur = File(modDir, "units/myTank.ini").absolutePath
        fun fExists(p: String): Boolean = File(p).exists()
        check(RwPathResolver.resolve(cur, "ROOT:shared/x.png", ::fExists) == File(modDir, "shared/x.png").absolutePath) {
            "ROOT resolves relative to mod root"
        }
        check(RwPathResolver.resolve(cur, "sib.ini", ::fExists) == File(modDir, "units/sib.ini").absolutePath) {
            "relative path resolves from current file folder"
        }
        check(RwPathResolver.resolve(cur, "shared/x.png", ::fExists) == null) {
            "relative path must not fall back to mod root"
        }
        check(RwPathResolver.resolve(cur, "ROOT:missing.png", ::fExists) == null) { "missing ROOT target is null" }
        check(RwPathResolver.resolve(cur, "NONE", ::fExists) == null) { "NONE is not jumpable" }
        val gameDir = File(modDir, "game")
        File(gameDir, "units/shared").mkdirs()
        File(gameDir, "mods/unitmod/units").mkdirs()
        File(gameDir, "units/common.ini").writeText("")
        File(gameDir, "units/shared/blank.png").writeText("")
        val gcur = File(gameDir, "mods/unitmod/units/a.ini").absolutePath
        check(RwPathResolver.resolve(gcur, "CORE:common.ini", ::fExists) == File(gameDir, "units/common.ini").absolutePath) {
            "CORE resolves to game units dir"
        }
        check(RwPathResolver.resolve(gcur, "SHARED:blank.png", ::fExists) == File(gameDir, "units/shared/blank.png").absolutePath) {
            "SHARED resolves to game units/shared dir"
        }
        val vcur = "mod.rwmod!/units/test.ini"
        val vExists: (String) -> Boolean = { p ->
            p == "mod.rwmod!/mod-info.txt" || p == "mod.rwmod!/shared/x.png" || p == "mod.rwmod!/units/sib.ini"
        }
        check(RwPathResolver.resolve(vcur, "ROOT:shared/x.png", vExists) == "mod.rwmod!/shared/x.png") {
            "ROOT resolves inside rwmod archive"
        }
        check(RwPathResolver.resolve(vcur, "../shared/x.png", vExists) == "mod.rwmod!/shared/x.png") {
            "relative .. resolves inside rwmod archive"
        }
        check(RwPathResolver.resolve(vcur, "sib.ini", vExists) == "mod.rwmod!/units/sib.ini") {
            "relative resolves inside rwmod archive folder"
        }
        val imgInfo = RwFieldFill.analyzeLine("image: ROOT:shared/x.png", 25)
        check(RwFieldFill.jumpCandidate("image: ROOT:shared/x.png", 10, imgInfo) == "ROOT:shared/x.png") {
            "jump candidate for ROOT file field"
        }
        val copyLine = "copyFrom: a.ini, b.ini"
        val copyInfo = RwFieldFill.analyzeLine(copyLine, 19)
        check(RwFieldFill.jumpCandidate(copyLine, 19, copyInfo) == "b.ini") {
            "jump candidate picks file(s) token under cursor, got ${RwFieldFill.jumpCandidate(copyLine, 19, copyInfo)}"
        }
        check(RwFieldFill.jumpCandidate("name: pn23Unit", 8, RwFieldFill.analyzeLine("name: pn23Unit", 8)) == null) {
            "non-path field has no jump candidate"
        }
        println("PATH_JUMP checks=12 ok")

        // Unit memory definitions (@memory NAME: TYPE / defineUnitMemory / memory fields).
        val memOk = "[core]\n@memory ready: boolean\n@memory score = float\n@memory ammo: number[]\n@memory target: unit\ndefineUnitMemory: boolean nukeReady, float[] speeds, unit target\n"
        val memOkIssues = RwValidator.validate("mem_ok.ini", memOk)
        check(memOkIssues.isEmpty()) { "valid memory definitions should pass: $memOkIssues" }
        fun memIssues(text: String) = RwValidator.validate("mem_check.ini", text)
        check(memIssues("[core]\n@memory ready: nonsense\n").any { it.message.contains("未知的内存类型") }) { "unknown memory type" }
        check(memIssues("[core]\n@memory self: boolean\n").any { it.message.contains("保留字") }) { "reserved memory name" }
        check(memIssues("[core]\n@memory ready: boolean, float\n").any { it.message.contains("只能定义一个变量") }) { "@memory single var per line" }
        check(memIssues("[core]\n@memory : boolean\n").any { it.message.contains("缺少变量名") }) { "@memory missing name" }
        check(memIssues("[core]\n@memory ready\n").any { it.message.contains("缺少冒号") }) { "@memory missing colon" }
        check(memIssues("[graphics]\n@memory ready: boolean\n").any { it.message.contains("只能写在 [core] 节") }) { "@memory only in core" }
        check(memIssues("[core]\n@memory ready: boolean\n@memory ready: float\n").any { it.message.contains("不能改为 float") }) { "@memory conflicting duplicate type" }
        check(memIssues("[core]\ndefineUnitMemory: boolean\n").any { it.message.contains("每项应为") }) { "defineUnitMemory needs type+name" }
        check(memIssues("[core]\ndefineUnitMemory: bogus foo\n").any { it.message.contains("未知的内存类型") }) { "defineUnitMemory unknown type" }
        check(memIssues("[core]\ndefineUnitMemory: boolean self\n").any { it.message.contains("保留字") }) { "defineUnitMemory reserved name" }
        val memField = RwFieldFill.analyzeLine("@memory ready: ", 15)
        check(memField != null && memField.typeLabel == "内存类型" && memField.currentValue.isEmpty()) { "memory @line field fill: $memField" }
        check(memField!!.options.map { it.value }.containsAll(listOf("boolean", "number[]", "unit[]"))) { "memory type options: ${memField.options}" }
        check(RwFieldFill.fillLine("@memory ready: ", memField, "float").first == "@memory ready: float") { "memory type fill" }
        val defMem = RwFieldFill.analyzeLine("defineUnitMemory: ", 18)
        check(defMem != null && defMem.typeLabel == "内存定义列表" && defMem.options.isNotEmpty()) { "defineUnitMemory fill: $defMem" }
        check(RwFieldFill.analyzeLine("setUnitMemory: ", 15)?.typeLabel == "内存赋值") { "setUnitMemory hint" }
        check(RwFieldFill.analyzeLine("updateUnitMemory: ", 19)?.typeLabel == "内存定义列表") { "updateUnitMemory hint" }
        check(RwFieldFill.analyzeLine("@memory ready", 13)?.options?.isEmpty() == true) { "bare @memory shows format hint only" }
        check(RwAnnotations.describe("@memory ready: boolean").contains("内存定义 ready") && RwAnnotations.describe("@memory ready: number[]").contains("数值数组")) { "memory annotation" }
        println("MEMORY_DEF checks=18 ok")
    } finally {
        modDir.deleteRecursively()
    }

    var failed = 0
    val cases = buildCases()
    for (c in cases) {
        val issues = RwValidator.validate(c.file, c.text)
        val msgs = issues.joinToString(" | ") { "${it.line + 1}:${it.startCol}-${it.endCol} ${it.message}" }
        val ok = when {
            c.expectEmpty -> issues.isEmpty()
            c.exactCount != null -> issues.size == c.exactCount
            else -> c.want.all { w -> issues.any { it.message.contains(w) } }
        }
        if (!ok) {
            failed++
            println("FAIL ${c.name}: expected empty=${c.expectEmpty} want=${c.want} exact=${c.exactCount} got(${issues.size}): $msgs")
        }
        if (c.name == "triple unclosed" || c.name == "triple single") {
            println("INFO ${c.name}: count=${issues.size} msgs=$msgs")
        }
    }
    println("REGRESSION cases=${cases.size} failed=$failed")
    val officialFailed = if (args.size > 1) validateOfficial(true, args.drop(1)) else 0
    if (failed > 0 || officialFailed > 0) kotlin.system.exitProcess(1)
}
