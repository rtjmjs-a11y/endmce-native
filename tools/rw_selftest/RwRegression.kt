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
lightColor: #88FFFFFF
drawType: displacement
stripIndex: projectiles2
[effect_short]
color: #aabbcc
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
life: 0.25s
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
[action_selectSlot1]
text: Select Slot 1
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
    pos("macro empty value allowed", "a.ini", "@define zh:\n[core]\nname: x\n")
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
        val modRoot = if (base.isDirectory) base else (base.parentFile ?: base)
        val canonicalRoot = try { modRoot.canonicalFile } catch (_: Throwable) { modRoot.absoluteFile }
        val extCtx = RwExternalContext(
            resolvePath = { from, raw ->
                val p = raw.trim().trim('"', '\'')
                try {
                    val target = when {
                        p.startsWith("ROOT:", ignoreCase = true) ->
                            File(canonicalRoot, p.substring(5).trimStart('/', '\\'))
                        p.startsWith("CORE:", ignoreCase = true) ->
                            File(canonicalRoot, "assets/units/" + p.substring(5).trimStart('/', '\\'))
                        p.contains("..") -> return@RwExternalContext null
                        else -> File(File(from).parentFile ?: canonicalRoot, p)
                    }.canonicalFile
                    val rootPath = canonicalRoot.path
                    if (target.path == rootPath || target.path.startsWith(rootPath + File.separator)) target.path else null
                } catch (_: Throwable) {
                    null
                }
            },
            readText = { p ->
                try {
                    val f = File(p)
                    if (f.isFile) f.readText(Charsets.UTF_8) else null
                } catch (_: Throwable) {
                    null
                }
            },
        )
        val files = if (base.isFile) listOf(base) else base.walkTopDown().filter { it.isFile }.sortedBy { it.path }.toList()
        for (f in files) {
            val name = f.name
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in setOf("ini", "template", "txt")) continue
            if (name.equals("do_NOT_put_your_modded_units_here.txt", true)) continue
            val text = try { f.readText(Charsets.UTF_8) } catch (e: Throwable) { continue }
            if (!RwValidator.isValidationTarget(name, text)) continue
            totalFiles++
            val issues = RwValidator.validate(f.absolutePath, text, null, extCtx)
            if (issues.isNotEmpty()) {
                filesWithIssues++
                totalIssues += issues.size
                println("== OFFICIAL ISSUES ${f.path} (${issues.size})")
                val lines = text.split('\n')
                val maxShow = System.getenv("RW_SHOW_ALL")?.toIntOrNull() ?: 8
                for (iss in issues.take(maxShow)) {
                    val line = lines.getOrNull(iss.line) ?: ""
                    println("  L${iss.line + 1}:${iss.startCol}-${iss.endCol} ${iss.message} | ${line.trim().take(100)}")
                }
            }
        }
    }
    println("OFFICIAL files=$totalFiles filesWithIssues=$filesWithIssues issues=$totalIssues")
    return if (filesWithIssues == 0) 0 else 1
}

private fun runRw32Checks() {
    var checks = 0
    fun ok(cond: Boolean, msg: () -> String) {
        checks++
        check(cond, msg)
    }
    fun issues(text: String, file: String = "rw32.ini") = RwValidator.validate(file, text)

    // ---- source-derived field specs (section-aware) ----
    ok(RwFieldSpecs.lookup("core", "maxHp")?.kind == "int") { "core maxHp int" }
    ok(RwFieldSpecs.lookup("core", "isLocked")?.kind == "bool") { "core isLocked bool" }
    ok(RwFieldSpecs.lookup("action_a", "isLocked")?.kind == "logic_bool") { "action isLocked logic_bool" }
    ok(RwFieldSpecs.lookup("core", "buildSpeed")?.kind == "rate") { "core buildSpeed rate" }
    ok(RwFieldSpecs.lookup("attack", "shootDelay")?.kind == "time") { "attack shootDelay time" }
    ok(RwFieldSpecs.lookup("projectile_1", "wobbleFrequency")?.kind == "time") { "projectile wobbleFrequency time" }
    ok(RwFieldSpecs.lookup("projectile_1", "life")?.kind == "time") { "projectile life time" }
    ok(RwFieldSpecs.lookup("projectile_1", "friendlyFire")?.kind == "bool") { "projectile friendlyFire bool" }
    ok(RwFieldSpecs.lookup("leg_1", "targetHeightRelative")?.kind == "bool") { "leg targetHeightRelative bool" }
    ok(RwFieldSpecs.lookup("decal_1", "basePosition")?.kind == "logic_unit") { "decal basePosition logic_unit" }
    ok(RwFieldSpecs.lookup("core", "footprint")?.kind == "rect") { "core footprint rect" }
    ok(RwFieldSpecs.lookup("movement", "movementType")?.arg?.contains("OVER_CLIFF_WATER") == true) { "movementType enum arg" }
    ok(RwFieldSpecs.lookup("action_x", "setUnitMemory")?.kind == "memory_set") { "setUnitMemory spec" }
    ok(RwFieldSpecs.lookup("action_x", "shrinkArrays")?.kind == "memory_array_names") { "shrinkArrays spec" }
    ok(RwFieldSpecs.lookup("core", "updateUnitMemory")?.kind == "memory_set") { "updateUnitMemory spec" }
    ok(RwFieldSpecs.lookup("turret_1", "copyFrom")?.kind == "turret_copy_ref") { "turret copyFrom spec" }
    ok(RwFieldSpecs.lookup("leg_1", "copyFrom")?.kind == "leg_arm_copy_index") { "leg copyFrom spec" }
    ok(RwFieldSpecs.lookup("decal_1", "onlyTeam")?.arg?.contains("allyNotOwn") == true) { "decal onlyTeam enum" }
    ok(RwFieldSpecs.lookup("core", "maxHpp") == null) { "unknown key has no spec" }

    // ---- strict source parser types ----
    ok(issues("""
        [core]
        name: strictTypes
        price: 1
        maxHp: 1
        mass: 1
        radius: 1
        isLocked: 1
        strictLevel: 0
        buildSpeed: 1s
        [graphics]
        image: a.png
        total_frames: 1
        teamColoringMode: hueAdd
        [attack]
        canAttack: true
        [movement]
        movementType: OVER_CLIFF_WATER
        [effect_a]
        color: transparent
        [projectile_1]
        friendlyFire: 0
        life: 1.5s
        wobbleFrequency: 0.5s
        areaRadius: 10
        [leg_1]
        targetHeightRelative: true
        moveWarmUp: 0.1s
        targetHeight: 1.5
    """.trimIndent()).isEmpty()) { "strict source-typed positive fixture: ${issues("""
        [core]
        name: strictTypes
        isLocked: 1
        buildSpeed: 1s
    """.trimIndent())}" }
    ok(issues("[core]\nisLocked: if self.hp > 0\n").any { it.message.contains("需要 boolean（仅") }) { "strict bool rejects logic" }
    ok(issues("[graphics]\nimageScale: 1s\n").any { it.message.contains("需要 float") }) { "float rejects s suffix" }
    ok(issues("[core]\nbuildSpeed: 250ms\n").any { it.message.contains("需要 time") }) { "time rejects ms" }
    ok(issues("[projectile_1]\nlife: 2S\n").any { it.message.contains("需要 time") }) { "time rejects uppercase S" }
    ok(issues("[effect_a]\ncolor: #abc\n").any { it.message.contains("需要 color") }) { "color rejects #RGB" }
    ok(issues("[effect_a]\ncolor: #8fff\n").any { it.message.contains("需要 color") }) { "color rejects #ARGB" }
    ok(issues("[movement]\nmovementType: FLY\n").any { it.message.contains("有效枚举值") }) { "movementType exact enum" }
    ok(issues("[core]\nfootprint: 1,2,3\n").any { it.message.contains("需要 rect") }) { "rect four ints" }
    ok(issues("[decal_a]\nframe: maybe\n").any { it.message.contains("逻辑数值表达式") }) { "logic number rejects bare word" }
    ok(issues("[core]\nisLocked: 0\n").isEmpty()) { "strict bool accepts 0" }

    // ---- memory definitions / writers / shrinkArrays / memory refs ----
    val memDoc = """
        [core]
        name: memUnit
        defineUnitMemory: boolean ready, number score, unit target, string note, number[] nums, unit[] units, boolean[] flags
        @memory extra: boolean
    """.trimIndent()
    fun withAction(actionBody: String): String = memDoc + "\n[action_a]\n" + actionBody + "\n"
    ok(issues(memDoc).isEmpty()) { "memory definitions valid: ${issues(memDoc)}" }
    ok(issues("[core]\ndefineUnitMemory: boolean same\n@memory same: bool\n").isEmpty()) { "boolean/bool canonical same memory type" }
    ok(issues("[core]\ndefineUnitMemory: boolean same\n@memory same: number\n").any { it.message.contains("不能改为 number") }) { "define/@memory conflict" }
    ok(issues(memDoc + "\n[action_a]\nsetUnitMemory: ready=true, score=10, target=null, note=\"hi\", nums[0]=5, units[0]=null, units=null, flags[0]=false\n").isEmpty()) {
        "valid memory writer: ${issues(memDoc + "\n[action_a]\nsetUnitMemory: ready=true, score=10, target=null, note=\"hi\", nums[0]=5, units[0]=null, units=null, flags[0]=false\n")}"
    }
    ok(issues(memDoc + "\n[core]\nupdateUnitMemory: ready = true, score = score + 1, nums[0] = 2\n").isEmpty()) {
        "valid updateUnitMemory: ${issues(memDoc + "\n[core]\nupdateUnitMemory: ready = true, score = score + 1, nums[0] = 2\n")}"
    }
    ok(issues(withAction("setUnitMemory: missing=1")).any { it.message.contains("未知内存变量：missing") }) { "memory writer unknown var" }
    ok(issues(withAction("setUnitMemory: nums=5")).any { it.message.contains("必须使用 nums[下标]=值 或 nums=null") }) { "array needs index" }
    ok(issues(withAction("setUnitMemory: ready[0]=true")).any { it.message.contains("不是数组类型") }) { "scalar cannot index" }
    ok(issues(withAction("setUnitMemory: nums[abc]=5")).any { it.message.contains("数组下标必须是数值表达式") }) { "array index bare word" }
    ok(issues(withAction("setUnitMemory: nums[0]=true")).any { it.message.contains("赋值类型错误") }) { "array element type mismatch" }
    ok(issues(withAction("setUnitMemory: ready=1")).any { it.message.contains("赋值类型错误") }) { "bool var rejects number literal" }
    ok(issues(withAction("setUnitMemory: ready=null")).any { it.message.contains("不能设为 null") }) { "bool var cannot null" }
    ok(issues(withAction("setUnitMemory: ready=true, score+=1")).any { it.message.contains("仅支持 '='") }) { "compound assign unsupported" }
    ok(issues(withAction("setUnitMemory: ready")).any { it.message.contains("缺少 '='") }) { "memory writer missing =" }
    ok(issues(withAction("setUnitMemory: ready=")).any { it.message.contains("缺少值") }) { "memory writer missing value" }
    ok(issues(withAction("sendMessageWithData: data1=hello, other=5")).isEmpty()) { "generic key-value writer allows undefined keys: ${issues(withAction("sendMessageWithData: data1=hello, other=5"))}" }
    ok(issues(withAction("shrinkArrays: nums, units")).isEmpty()) { "shrinkArrays valid" }
    ok(issues(withAction("shrinkArrays: flags")).any { it.message.contains("仅支持 number[] / unit[]") }) { "shrinkArrays bool array rejected" }
    ok(issues(withAction("shrinkArrays: ready")).any { it.message.contains("不是数组类型") }) { "shrinkArrays scalar rejected" }
    ok(issues(withAction("shrinkArrays: missing")).any { it.message.contains("未知内存变量：missing") }) { "shrinkArrays unknown" }
    ok(issues(withAction("shrinkArrays: nums[0]")).any { it.message.contains("不能使用 [下标]") }) { "shrinkArrays no index" }
    ok(issues(withAction("isLocked: if memory.ready and memory.extra and memory.score > 1")).isEmpty()) {
        "logic memory refs valid: ${issues(withAction("isLocked: if memory.ready and memory.extra and memory.score > 1"))}"
    }
    ok(issues(withAction("isLocked: if memory.nope")).any { it.message.contains("未知内存变量：nope") }) { "logic memory ref unknown" }

    // ---- @copyFromSection indexing/cycle ----
    ok(issues("[core]\nname: t\n[action_a]\ntext: A\n[action_b]\n@copyFromSection: action_a\n").isEmpty()) { "copyFromSection valid" }
    ok(issues("[core]\nname: t\n[action_b]\n@copyFromSection: action_missing\n").any { it.message.contains("目标节不存在") }) { "copyFromSection missing" }
    ok(issues("[core]\nname: t\n[action_empty]\n[action_b]\n@copyFromSection: action_empty\n").any { it.message.contains("没有任何键") }) { "copyFromSection empty" }
    ok(issues("[core]\nname: t\n[action_a]\ntext: A\n[action_a]\n").isEmpty()) { "duplicate section header tolerated for copy?" }
    ok(issues("[core]\nname: t\n[action_a]\n@copyFromSection: action_a\n").any { it.message.contains("不能引用自身") }) { "copyFromSection self" }
    ok(issues("[core]\nname: t\n[action_a]\ntext: A\n[action_b]\n@copyFromSection: action_a\n[action_c]\n@copyFromSection: action_b\n[action_d]\n@copyFromSection: action_c\n").isEmpty()) { "copyFromSection chain valid" }
    ok(issues("[core]\nname: t\n[action_a]\n@copyFromSection: action_b\n[action_b]\n@copyFromSection: action_a\n").any { it.message.contains("循环引用") }) { "copyFromSection cycle" }
    val chain = StringBuilder("[core]\nname: t\n")
    for (i in 0..11) {
        chain.append("[action_").append(i).append("]\n")
        if (i < 11) chain.append("@copyFromSection: action_").append(i + 1).append("\n") else chain.append("text: end\n")
    }
    ok(issues(chain.toString()).any { it.message.contains("超过 10 层") }) { "copyFromSection depth limit" }

    // ---- turret / projectile / leg-arm references ----
    ok(issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\nprojectile: 1\naltProjectile: 1\naltProjectileCondition: if self.hp > 0\n[turret_2]\nx: 0\ny: 0\ncopyFrom: 1\n[projectile_1]\nspeed: 1\n").isEmpty()) {
        "turret refs valid: ${issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\nprojectile: 1\naltProjectile: 1\naltProjectileCondition: if self.hp > 0\n[turret_2]\nx: 0\ny: 0\ncopyFrom: 1\n[projectile_1]\nspeed: 1\n")}"
    }
    ok(issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\n[turret_2]\nx: 0\ny: 0\ncopyFrom: 2\n").any { it.message.contains("不能复制自身") }) { "turret copy self" }
    ok(issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\n[turret_2]\nx: 0\ny: 0\ncopyFrom: 9\n").any { it.message.contains("未找到炮塔：9") }) { "turret copy missing" }
    ok(issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\nprojectile: 9\n[projectile_1]\nspeed: 1\n").any { it.message.contains("未找到抛射物：9") }) { "turret projectile missing" }
    ok(issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\naltProjectile: 1\n[projectile_1]\nspeed: 1\n").any { it.message.contains("altProjectileCondition") }) { "altProjectile requires condition" }
    ok(issues("[core]\nname: t\n[leg_1]\nx: 0\ny: 0\n[leg_2]\nx: 0\ny: 0\ncopyFrom: 1\n").isEmpty()) { "leg copyFrom valid" }
    ok(issues("[core]\nname: t\n[leg_1]\nx: 0\ny: 0\n[leg_2]\nx: 0\ny: 0\ncopyFrom: 5\n").any { it.message.contains("索引超出范围") }) { "leg copyFrom range" }
    ok(issues("[core]\nname: t\nfireTurretXAtSelfOnDeath: NONE\n").isEmpty()) { "fireTurret NONE" }
    ok(issues("[core]\nname: t\nfireTurretXAtSelfOnDeath: 9\n").any { it.message.contains("未找到炮塔：9") }) { "fireTurret missing" }
    ok(issues("[core]\nname: t\n[attack]\ncanAttack: true\nsetMainTurretAs: 9\n[turret_1]\nx: 0\ny: 0\n").any { it.message.contains("未找到炮塔：9") }) { "setMainTurretAs missing" }

    // ---- cross-key semantic constraints ----
    ok(issues("[core]\nname: t\n[graphics]\ntotal_frames: 0\n").any { it.message.contains("TOTAL_FRAMES") }) { "total_frames >= 1" }
    ok(issues("[core]\nname: t\nautoTriggerCooldownTime: -1s\n").any { it.message.contains("不能小于 0") }) { "cooldown negative" }
    ok(issues("[core]\nname: t\nautoTriggerCooldownTime: 130\n").any { it.message.contains("不能大于 120") }) { "cooldown > 120" }
    ok(issues("[core]\nname: t\nswitchPriceWithStreamingCost: true\nstreamingCost: 100\n").any { it.message.contains("streamingCost 与 switchPriceWithStreamingCost") }) { "streamingCost conflict" }
    ok(issues("[core]\nname: t\nswitchPriceWithStreamingCost: true\nresourceRate: 1\n").any { it.message.contains("resourceRate 不能与 switchPriceWithStreamingCost") }) { "resourceRate conflict" }
    ok(issues("[core]\nname: t\nswitchPriceWithStreamingCost: true\nresourceRate: 0\n").isEmpty()) { "switchPrice with resourceRate 0 ok" }
    ok(issues("[core]\nname: t\ncanNotBeDirectlyAttacked: true\ncanOnlyBeAttackedByUnitsWithTags: tagA\n").any { it.message.contains("不能同时使用") }) { "canNotBeDirectlyAttacked conflict" }
    ok(issues("[core]\nname: t\ncanReclaimUnitsOnlyWithTags: tagA\n").any { it.message.contains("canReclaimUnitsOnlyWithTags 需要") }) { "reclaim tags require repair" }
    ok(issues("[core]\nname: t\ncanRepairUnits: true\ncanReclaimUnitsOnlyWithTags: tagA\n").isEmpty()) { "reclaim tags with repair ok" }
    ok(issues("[core]\nname: t\ncanRepairUnitsOnlyWithTags: tagA\n").any { it.message.contains("canRepairUnitsOnlyWithTags 需要") }) { "repair tags require repair" }
    ok(issues("[core]\nname: t\nmaxTransportingUnits: -1\n").any { it.message.contains("maxTransportingUnits 不能小于 0") }) { "maxTransportingUnits >= 0" }
    ok(issues("[core]\nname: t\n[graphics]\nteamColoringMode: hueAdd\nteamColorsUseHue: true\n").any { it.message.contains("teamColoringMode 与 teamColorsUseHue") }) { "teamColoringMode conflict" }
    ok(issues("[core]\nname: t\n[ai]\nai_upgradePriority: 1.5\n").any { it.message.contains("ai_upgradePriority") }) { "ai_upgradePriority range" }
    ok(issues("[core]\nname: t\n[ai]\nai_upgradePriority: -1\n").isEmpty()) { "ai_upgradePriority -1 ok" }
    ok(issues("[core]\nname: t\n[action_a]\nforceUnloadTransportNow_onlyOnSlot: 1\n").any { it.message.contains("forceUnloadTransportNow_onlyOnSlot 需要") }) { "onlyOnSlot requires flag" }
    ok(issues("[core]\nname: t\n[action_a]\nforceUnloadTransportNow: true\nforceUnloadTransportNow_onlyOnSlot: 1\n").isEmpty()) { "onlyOnSlot with flag ok" }
    ok(issues("[core]\nname: t\n[action_a]\nautoTriggerOnEvent: tookDamage\nautoTriggerOnEventRecursionLimit: 60\n").any { it.message.contains("autoTriggerOnEventRecursionLimit") }) { "recursion limit > 50" }
    ok(issues("[core]\nname: t\n[action_a]\nswitchPriceWithStreamingCost: true\nstreamingCost: 100\n").any { it.message.contains("streamingCost 与 switchPriceWithStreamingCost") }) { "action streamingCost conflict" }
    ok(issues("[core]\nname: t\n[turret_1]\nx: 0\ny: 0\naltProjectile: 1\naltProjectileCondition: if self.hp > 0\n[projectile_1]\nspeed: 1\n").isEmpty()) { "altProjectile with condition" }
    ok(issues("[core]\nname: t\n[decal_a]\nbasePositionFromTurret: 1\nbasePositionFromLegEnd: 1\n[turret_1]\nx: 0\ny: 0\n").any { it.message.contains("不能同时使用") }) { "decal basePosition conflict" }
    ok(issues("[core]\nname: t\n[hiddenAction_a]\nisVisible: true\nisVisible: false\n").any { it.message.contains("不允许重复键") }) { "hiddenAction duplicate always error" }
    ok(issues("[core]\nname: t\n[canBuild_a]\nname: tank\nname: builder\n").any { it.message.contains("不允许重复键") }) { "canBuild duplicate always error" }
    ok(issues("[core]\nstrictLevel: 0\nname: a\nname: b\n").isEmpty()) { "strictLevel 0 duplicate allowed" }
    ok(issues("[core]\nstrictLevel: 1\nname: a\nname: b\n").any { it.message.contains("重复的代码名") }) { "strictLevel 1 duplicate error" }

    // ---- 待填入 with current-file index ----
    val docText = """
        [core]
        name: myUnit
        defineUnitMemory: boolean ready, number score, unit target, string note, number[] nums, unit[] units, boolean[] flags
        @memory extra: bool
        [action_a]
        text: A
        [action_b]
        @copyFromSection: action_a
        [turret_1]
        x: 0
        [turret_2]
        x: 0
        [projectile_1]
        speed: 1
        [effect_boom]
        life: 1
        [resource_gold]
        displayName: Gold
    """.trimIndent()
    val doc = RwDocIndex.parse(docText)
    val secFill = RwFieldFill.analyzeLine("@copyFromSection: ", 19, null, "action_b", doc)
    ok(secFill != null && secFill.typeLabel == "复制节") { "copyFromSection fill type: $secFill" }
    ok(secFill!!.options.map { it.value }.containsAll(listOf("core", "action_a", "turret_1", "effect_boom"))) {
        "copyFromSection options index current file: ${secFill.options.map { it.value }}"
    }
    ok(secFill.options.none { it.value == "action_b" }) { "copyFromSection excludes self" }
    ok(RwFieldFill.analyzeLine("@copyFrom_skipThisSection: ", 28, null, "action_a", doc)?.typeLabel == "布尔值") { "copyFrom skip fill" }

    val memFill = RwFieldFill.analyzeLine("setUnitMemory: ", 15, null, "action_a", doc)
    ok(memFill != null && memFill.typeLabel == "内存赋值") { "memory set fill type: $memFill" }
    val memOpts = memFill!!.options.map { it.value }
    ok(memOpts.containsAll(listOf("ready=true", "score=0", "target=null", "nums[0]=0", "nums=null", "units[0]=null", "units=null", "flags[0]=true", "flags=null"))) {
        "memory set options index current variables: $memOpts"
    }
    ok(memFill.hint.contains("已定义 8 个内存变量")) { "memory set hint count: ${memFill.hint}" }
    val updFill = RwFieldFill.analyzeLine("updateUnitMemory: ", 19, null, "core", doc)
    ok(updFill != null && updFill.typeLabel == "内存赋值" && updFill.options.any { it.value == "ready=true" }) { "updateUnitMemory fill: $updFill" }
    val kvFill = RwFieldFill.analyzeLine("sendMessageWithData: ", 20, null, "action_a", doc)
    ok(kvFill != null && kvFill.typeLabel == "数据键值" && kvFill.options.any { it.value.startsWith("ready=") } && kvFill.options.any { it.value == "key=value" }) {
        "sendMessageWithData fill: $kvFill"
    }
    val shrFill = RwFieldFill.analyzeLine("shrinkArrays: ", 14, null, "action_a", doc)
    ok(shrFill != null && shrFill.typeLabel == "数组内存名") { "shrinkArrays fill type: $shrFill" }
    val shrOpts = shrFill!!.options.map { it.value }
    ok(shrOpts.containsAll(listOf("nums", "units")) && !shrOpts.contains("flags") && !shrOpts.contains("ready")) {
        "shrinkArrays options only number/unit arrays: $shrOpts"
    }
    val logicFill = RwFieldFill.analyzeLine("isLocked: ", 10, null, "action_a", doc)
    ok(logicFill != null && logicFill.typeLabel == "逻辑表达式") { "logic bool fill type: $logicFill" }
    val logicOpts = logicFill!!.options.map { it.value }
    ok(logicOpts.containsAll(listOf("true", "false", "memory.ready", "memory.extra", "memory.flags")) &&
        !logicOpts.contains("memory.score")) { "logic bool memory var options: $logicOpts" }
    val numFill = RwFieldFill.analyzeLine("setBodyRotation: ", 17, null, "action_a", doc)
    ok(numFill != null && numFill.typeLabel == "逻辑数值表达式" && numFill.options.any { it.value == "memory.score" } && numFill.options.none { it.value == "memory.ready" }) {
        "logic number memory var options: ${numFill?.options}"
    }
    val tcopy = RwFieldFill.analyzeLine("copyFrom: ", 10, null, "turret_2", doc)
    ok(tcopy != null && tcopy.typeLabel == "炮塔引用" && tcopy.options.map { it.value } == listOf("1")) { "turret copyFrom runtime fill: $tcopy" }
    val tproj = RwFieldFill.analyzeLine("projectile: ", 12, null, "turret_1", doc)
    ok(tproj != null && tproj.typeLabel == "抛射物引用" && tproj.options.any { it.value == "1" }) { "turret projectile fill: $tproj" }
    val unitFill = RwFieldFill.analyzeLine("textAddUnitName: ", 17, null, "action_a", doc)
    ok(unitFill != null && unitFill.options.any { it.value == "myUnit" && it.group == "当前单位" }) { "unit fill current unit: ${unitFill?.options}" }
    val enumFill = RwFieldFill.analyzeLine("movementType: ", 14, null, "movement", null)
    ok(enumFill != null && enumFill.typeLabel == "枚举" && enumFill.options.map { it.value }.containsAll(listOf("NONE", "LAND", "OVER_CLIFF_WATER"))) {
        "enum fill values: $enumFill"
    }
    val timeFill = RwFieldFill.analyzeLine("life: ", 6, null, "projectile_1", null)
    ok(timeFill != null && timeFill.typeLabel == "时间（秒）" && timeFill.hint.contains("不支持 ms") && timeFill.options.any { it.value == "0s" }) {
        "time fill hint: $timeFill"
    }
    val floatFill = RwFieldFill.analyzeLine("imageScale: ", 12, null, "graphics", null)
    ok(floatFill != null && floatFill.typeLabel == "数值" && floatFill.hint.contains("不支持 s/ms")) { "float fill hint: $floatFill" }
    val boolFill = RwFieldFill.analyzeLine("isLocked: ", 10, null, "core", null)
    ok(boolFill != null && boolFill.typeLabel == "布尔值" && boolFill.hint.contains("1 / 0")) { "strict bool fill hint: $boolFill" }
    val copyFileFill = RwFieldFill.analyzeLine("copyFrom: ", 10, null, "core", null)
    ok(copyFileFill != null && copyFileFill.typeLabel == "复制文件路径" && copyFileFill.options.any { it.value == "ROOT:common.ini" }) { "copy file fill: $copyFileFill" }
    val priceFill = RwFieldFill.analyzeLine("price: ", 7, null, "core", doc)
    ok(priceFill != null && priceFill.options.any { it.value == "gold=100" }) { "price fill current resources: ${priceFill?.options}" }
    val fillResult = RwFieldFill.fillLine("@copyFromSection: ", secFill, "action_a")
    ok(fillResult.first.trim() == "@copyFromSection: action_a") { "copyFromSection fillLine: ${fillResult.first}" }

    // INI color literal helpers (underline / light chip / hex format / live preview).
    ok(RwColorCode.parseLiteral("#FFAA00") == 0xFFFFAA00.toInt()) { "parse 6-digit color" }
    ok(RwColorCode.parseLiteral("#80FF0000") == 0x80FF0000.toInt()) { "parse 8-digit color" }
    ok(RwColorCode.parseLiteral("#abc") == null) { "reject short color" }
    ok(RwColorCode.parseLiteral("#1234567") == null) { "reject 7-digit color" }
    ok(RwColorCode.formatLiteral(0xFFFFAA00.toInt(), false) == "#FFAA00") { "format 6-digit" }
    ok(RwColorCode.formatLiteral(0x80FF0000.toInt(), true) == "#80FF0000") { "format 8-digit" }
    ok(RwColorCode.needsLightChip(0xFF808080.toInt())) { "mid gray needs light chip" }
    ok(RwColorCode.needsLightChip(0xFF000000.toInt())) { "black needs light chip" }
    ok(!RwColorCode.needsLightChip(0xFFFFAA00.toInt())) { "bright yellow no chip" }
    ok(!RwColorCode.needsLightChip(0xFFFFFFFF.toInt())) { "white no chip" }
    ok(RwColorCode.displayColor(0xFFFFAA00.toInt(), false) == 0xFFFFAA00.toInt()) { "no-chip keeps argb" }
    ok(RwColorCode.displayColor(0xFF808080.toInt(), true) == 0xFF808080.toInt()) { "chip opaque gray unchanged" }
    ok(RwColorCode.displayColor(0x80FF0000.toInt(), true) == 0xFFF27272.toInt()) { "chip composites alpha over E6E6E6: ${Integer.toHexString(RwColorCode.displayColor(0x80FF0000.toInt(), true))}" }

    // ---- localized key variants (_zh / _en ...) + resource logic + template externals ----
    ok(issues("""
        [core]
        name: locUnit
        displayName: Loc
        displayName_zh: 本地
        [action_a]
        text: hi
        text_zh: 你好
        isLockedAltMessage_zh: 需要条件
        isLockedAlt2Message_en: need more
        showMessageToAllPlayers: msg
        showMessageToAllPlayers_zh: 消息
    """.trimIndent()).isEmpty()) { "localized key variants should pass: ${issues("[core]\nname: loc\n[action_a]\ntext_zh: hi\nisLockedAltMessage_zh: x\nshowMessageToAllPlayers_zh: y\n")}" }
    ok(issues("[action_a]\nunknownKey_zh: x\n").any { it.message.contains("未知或未完成的代码名") }) { "unknown localized-looking key still rejected" }
    ok(issues("""
        [action_a]
        setResourcesWithLogic: 屋顶透明=self.resource.屋顶透明-0.1
        addResourcesWithLogic: ammo=2,纤维存在=1
        setResourcesWithLogic: hp=self.hp-0.2,hp2=select(self.hp>1,1,0)
        autoTrigger: if self.resource.到达边缘==1
    """.trimIndent()).isEmpty()) { "resource logic expressions should pass: ${issues("[action_a]\nsetResourcesWithLogic: 屋顶透明=self.resource.屋顶透明-0.1\n")}" }
    ok(issues("[core]\nname: p\nprice: 木头=1,木板=4,石块=1\n").isEmpty()) { "unicode resource names in price" }
    ok(issues("[action_a]\naddResources: 头部=1\n").isEmpty()) { "unicode resource addResources" }
    ok(issues("[core]\nname: p\nprice: 木头=abc\n").any { it.message.contains("需要 price(s)") }) { "bad unicode resource price still errors" }
    ok(issues("[action_a]\nsetResourcesWithLogic: 屋顶透明=\n").any { it.message.contains("缺少数值") }) { "resource logic missing value" }
    ok(issues("[action_a]\n——————————分隔线——————————\n@global food_text:It's fine, don't worry.\n").isEmpty()) { "decorative line + @global apostrophe should pass: ${issues("[action_a]\n——————————分隔线——————————\n@global food_text:It's fine, don't worry.\n")}" }
    ok(issues("[decal_a]\n@copyFromSection: template_x\n[template_x]\nxOffsetAbsolute:-1\nyOffsetAbsolute:select(self.isInWater(),-5,-21)\npriority:1\n").isEmpty()) { "template section lenient typing: ${issues("[decal_a]\n@copyFromSection: template_x\n[template_x]\nxOffsetAbsolute:-1\nyOffsetAbsolute:select(self.isInWater(),-5,-21)\npriority:1\n")}" }
    val extDir = File(System.getProperty("java.io.tmpdir"), "rw_ext_" + System.nanoTime()).apply { mkdirs() }
    try {
        File(extDir, "all-units.template").writeText(
            "[core]\n@memory 浮动:number\n[template_操作按键]\ntext: ok\n",
            Charsets.UTF_8,
        )
        File(extDir, "base.txt").writeText(
            "[core]\n@memory 生长状态_zh:text\n[template_轴1]\nxOffsetAbsolute:-1\nyOffsetAbsolute:select(self.isInWater(),-5,-21)\n",
            Charsets.UTF_8,
        )
        val extFile = File(extDir, "unit.ini")
        val extText = """
            [core]
            name: extUnit
            copyFrom:ROOT:base.txt
            @memory localx:number
            [decal_a]
            @copyFromSection:template_轴1
            [action_a]
            @copyFromSection:template_操作按键
            autoTrigger:if memory.浮动>0
            setUnitMemory:浮动=1,生长状态_zh='生长',localx=2
            setResourcesWithLogic:屋顶透明=self.resource.屋顶透明-0.1
            showMessageToAllPlayers_zh:你好
        """.trimIndent()
        val extCtx = RwExternalContext(
            resolvePath = { from, raw ->
                try {
                    val p = raw.trim().trim('"', '\'')
                    val target = when {
                        p.startsWith("ROOT:", ignoreCase = true) ->
                            File(extDir, p.substring(5).trimStart('/', '\\'))
                        p.contains("..") -> return@RwExternalContext null
                        else -> File(File(from).parentFile ?: extDir, p)
                    }
                    target.absolutePath
                } catch (_: Throwable) {
                    null
                }
            },
            readText = { p ->
                try {
                    val f = File(p)
                    if (f.isFile) f.readText(Charsets.UTF_8) else null
                } catch (_: Throwable) {
                    null
                }
            },
        )
        val mergedIssues = RwValidator.validate(extFile.absolutePath, extText, null, extCtx)
        ok(mergedIssues.isEmpty()) { "external copyFrom + all-units.template merge should pass: $mergedIssues" }
        val rawIssues = RwValidator.validate(extFile.absolutePath, extText)
        ok(rawIssues.any { it.message.contains("未知内存变量：浮动") } && rawIssues.any { it.message.contains("未知内存变量：生长状态_zh") }) {
            "without external context template memories are missing: $rawIssues"
        }
    } finally {
        extDir.deleteRecursively()
    }

    println("RW32 checks=$checks ok")
}

fun main(args: Array<String>) {
    if (args.size < 2) {
        println("usage: RwRegressionKt <rw_codes.tsv> <rw_field_specs.tsv> [official dirs...]")
        return
    }
    RwCompletion.loadTableFromTsv(File(args[0]).readText(Charsets.UTF_8))
    RwFieldSpecs.loadFromTsv(File(args[1]).readText(Charsets.UTF_8))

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
        check(RwFieldFill.analyzeLine("updateUnitMemory: ", 19)?.typeLabel == "内存赋值") { "updateUnitMemory hint: ${RwFieldFill.analyzeLine("updateUnitMemory: ", 19)}" }
        check(RwFieldFill.analyzeLine("@memory ready", 13)?.options?.isEmpty() == true) { "bare @memory shows format hint only" }
        check(RwAnnotations.describe("@memory ready: boolean").contains("内存定义 ready") && RwAnnotations.describe("@memory ready: number[]").contains("数值数组")) { "memory annotation" }
        println("MEMORY_DEF checks=18 ok")
    } finally {
        modDir.deleteRecursively()
    }

    runRw32Checks()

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
    val officialFailed = if (args.size > 2) validateOfficial(true, args.drop(2)) else 0
    if (failed > 0 || officialFailed > 0) kotlin.system.exitProcess(1)
}
