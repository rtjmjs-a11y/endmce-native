package com.endmce.app.ui

/**
 * Short human explanation of what a validation issue *type* means.
 *
 * Shown as a non-modal, at-most-3-line banner under the editor tab strip when
 * the user taps a row in the code-check panel. [detail] is kept concise so the
 * whole title + detail fits within three lines on a phone-width screen.
 */
data class RwIssueExplain(
    /** Short category name shown before the explanation (e.g. 「节（Section）」). */
    val category: String,
    /** What this kind of error means and how to fix it (fits ≤3 lines). */
    val detail: String,
)

/** Map an [RwIssue] to the explanation of its error category. */
fun explainRwIssue(issue: RwIssue): RwIssueExplain {
    val msg = issue.message
    fun has(vararg keys: String): Boolean = keys.any { msg.contains(it, ignoreCase = true) }

    return when {
        // ---- base unit template (mod .ini completeness) ----
        has("基础单位代码", "缺少基础单位代码节") -> RwIssueExplain(
            "基础单位模板",
            "模组内 .ini 单位必须包含基础节/键：[core] name/price/maxHp/mass/radius、[graphics] image、[attack] 与 [movement]。缺失项可点「填充」一键补齐；.txt 模板不检查整体完整性。",
        )

        // ---- memory definitions ----
        has("@memory", "内存定义", "内存变量", "未知的内存类型") -> RwIssueExplain(
            "内存定义（@memory）",
            "必须写在 [core] 节，格式 @memory 变量名: 类型；类型限 boolean/float/unit/string 及对应数组（如 boolean[]/unit[]）；一行只能定义一个变量，变量名不能用保留字或保留符号。",
        )

        // ---- macro definitions ----
        has("宏定义", "宏变量名") -> RwIssueExplain(
            "宏定义（@define）",
            "写法为 @define 名称: 值；名称只能由字母/数字/下划线组成且不能以数字开头；值不能为空，也不能在值里嵌套 \${...} / %{...} 宏引用（禁止套娃）。",
        )

        // ---- sections ----
        has("节格式错误", "节名不能为空", "未知或未完成的节名") -> RwIssueExplain(
            "节（Section）",
            "节头必须独占一行写成 [节名]（英文方括号、右侧不能有多余内容）；常用节：core / graphics / attack / movement / turret_* / action_* / leg_* / arm_*；节名需在代码表中。",
        )
        has("代码不在任何 [节] 内") -> RwIssueExplain(
            "缺少所属节",
            "所有 代码名: 值 必须写在某个 [节] 标题下面。请在代码前补上正确的节头（如 [core]、[graphics]、[attack]、[movement]），不要写在文件开头或节外。",
        )

        // ---- key / line shape ----
        has("未知或未完成的代码名") -> RwIssueExplain(
            "未知代码名",
            "当前节没有这个代码名，或拼写不完整；请从右侧代码表选择该节可用的代码（注意节作用域与大小写）。代码表中不存在的键会被游戏忽略。",
        )
        has("缺少冒号") -> RwIssueExplain(
            "缺少冒号",
            "每行代码格式为 代码名: 值，冒号不可省略；如果这是逻辑/条件表达式而非键值对，请确认写法符合代码表规则。",
        )
        has("缺少代码名") -> RwIssueExplain(
            "缺少代码名",
            "冒号前面必须有代码名，格式为 代码名: 值；请补上键名，或删除空行/多余的冒号。",
        )
        has("缺少值") -> RwIssueExplain(
            "缺少值",
            "冒号后面必须有对应类型的值（数字、true/false、文本、路径或单位名等）；只有代码表允许空值的字段可以留空。",
        )

        // ---- value types ----
        has("值类型错误") -> RwIssueExplain(
            "值类型错误",
            "值的格式与代码表类型不符：布尔需 true/false 或 if 条件；颜色用 #RRGGBB/#AARRGGBB 或颜色名；数字/时间/资源/枚举按字段要求填写，可用「待填入」查看允许值。",
        )

        // ---- macros / quotes / brackets in values ----
        has("宏引用") -> RwIssueExplain(
            "宏引用",
            "宏引用写作 \${宏名} 或 %{宏名}，必须成对闭合且括号内不能为空；宏定义的值里不能嵌套另一个宏引用。",
        )
        has("三引号未闭合") -> RwIssueExplain(
            "三引号未闭合",
            "多行文本必须用成对的三双引号 \"\"\" 包起来；当前从开头的 \"\"\" 到文件末尾都没有结束标记，请补上闭合，或检查是否误写成三单引号 '''。",
        )
        has("不支持的引号", "引号未闭合", "反引号未闭合") -> RwIssueExplain(
            "引号未配对",
            "字符串引号必须成对闭合；游戏只支持双引号（多行用 \"\"\"），不支持三单引号 '''；反引号 ` 也必须成对出现。",
        )

        // ---- logic expressions ----
        has("逻辑错误：赋值符号") -> RwIssueExplain(
            "赋值/比较",
            "逻辑条件中比较应使用 ==；单个 = 是赋值符号，不能用于 if/逻辑表达式比较。",
        )
        has("if 缺少条件", "not 缺少条件", "缺少左侧条件", "缺少右侧条件") -> RwIssueExplain(
            "逻辑条件",
            "条件表达式不完整：if/not 后必须跟条件，and/or 两侧都必须有条件；例如 if (x > 0) and (y == 1)。",
        )
        has("多余的右括号", "括号不匹配", "括号未闭合") -> RwIssueExplain(
            "括号配对",
            "括号必须成对且类型一致：( ) / [ ] / { }；当前有多余、错配或未闭合的括号，请检查表达式括号层级。",
        )

        // ---- semantic limits ----
        has("语义错误") -> RwIssueExplain(
            "语义限制",
            "不符合游戏规则：strictLevel 只能填 0 或 1；techLevel 只能 1–3；[core] name 不能为 self 或以 self. 开头；copyFrom 路径不能包含 ..。",
        )
        has("重复的代码名") -> RwIssueExplain(
            "重复代码名",
            "同一节内出现了重复的代码名；当 strictLevel: 1 时会报错。请删除多余重复行，或合并取值/改用不同代码名。",
        )

        // ---- fallback ----
        else -> RwIssueExplain(
            "代码检查",
            msg.trim().trimEnd('。') + "。请对照右侧代码表与字段说明修正；带「填充」的条目可一键补齐。",
        )
    }
}
