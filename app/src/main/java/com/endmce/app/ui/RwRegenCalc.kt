package com.endmce.app.ui

import java.util.Locale

/**
 * Rusted Warfare 1.15 recovery-rate conversion helpers (`[core]` fields).
 *
 * Source semantics (restored 1.15):
 *  - InGameEngine.updateGameLogic advances `gameTimeMs += 16.666666f * f2` and calls
 *    `update(f2)` → one update tick is 1/60 s (60 ticks per second).
 *  - CustomUnit.update(f):
 *      `hp += selfRegenRate * f` (only while hp < maxHp, or value < 0)
 *      `energy += (lowAmmo ? energyRegenWhenRecharging : energyRegen) * f`
 *      `shield += shieldRegen * f` (only when maxShield != 0)
 *      transported unit `hp += transportUnitsHealBy * f`
 *  - Nano repair: `unit.hp += getNanoRepairSpeed() * f`.
 *  - Nano reclaim: target `hp -= getReclaimSpeed(unit) * f`; default reclaim speed is
 *    `nanoRepairSpeed * 5.1` when `nanoReclaimSpeed` is not set.
 *  - Transport units heal `hp += transportUnitsHealBy * f`.
 *
 * Every INI value is per game tick:
 *   每秒恢复量 = INI 值 × 60        INI 值 = 每秒恢复量 ÷ 60
 */
object RwRegenCalc {
    const val TICKS_PER_SECOND = 60f

    data class Field(
        val key: String,
        /** Display title, e.g. 生命恢复速度. */
        val title: String,
        /** Amount unit shown after numbers, e.g. HP / 护盾 / 能量. */
        val unit: String,
        /** Label of the per-second input, e.g. 每秒恢复生命值（HP/s）. */
        val inputLabel: String,
        /** Exact source behaviour shown at the bottom of the calculator. */
        val sourceNote: String,
    )

    private val FIELDS = listOf(
        Field(
            key = "selfRegenRate",
            title = "生命恢复速度",
            unit = "HP",
            inputLabel = "每秒恢复生命值（HP/s）",
            sourceNote = "CustomUnit.update：hp += selfRegenRate × f（每帧；仅 hp < maxHp 或负值时累加，超过 maxHp 截断）；负值 = 每秒持续掉血。",
        ),
        Field(
            key = "shieldRegen",
            title = "护盾恢复速度",
            unit = "护盾",
            inputLabel = "每秒恢复护盾（护盾/s）",
            sourceNote = "CustomUnit.update：shield += shieldRegen × f（每帧；需 core.maxShield ≠ 0，否则不生效；超过 maxShield 截断）。",
        ),
        Field(
            key = "energyRegen",
            title = "能量恢复速度",
            unit = "能量",
            inputLabel = "每秒恢复能量（能量/s）",
            sourceNote = "CustomUnit.update：energy += energyRegen × f（每帧；需 core.maxEnergy ≠ 0；超过 maxEnergy 截断）。",
        ),
        Field(
            key = "energyRegenWhenRecharging",
            title = "低能量回充速度",
            unit = "能量",
            inputLabel = "每秒回充能量（能量/s）",
            sourceNote = "CustomUnit.update：lowAmmo 时 energy += energyRegenWhenRecharging × f（每帧；未填写时默认使用 energyRegen）。",
        ),
        Field(
            key = "transportUnitsHealBy",
            title = "运载单位治疗速度",
            unit = "HP",
            inputLabel = "每秒治疗被运载单位（HP/s）",
            sourceNote = "CustomUnit.update：被运载单位 hp += transportUnitsHealBy × f（每帧；仅运输单位）；负值 = 每秒持续伤害。",
        ),
        Field(
            key = "nanoRepairSpeed",
            title = "纳米修复速度",
            unit = "HP",
            inputLabel = "每秒修复目标生命值（HP/s）",
            sourceNote = "CombatUnit.update：纳米修复目标 hp += nanoRepairSpeed × f（每帧）。",
        ),
        Field(
            key = "nanoReclaimSpeed",
            title = "纳米回收速度",
            unit = "HP",
            inputLabel = "每秒回收目标生命值（HP/s）",
            sourceNote = "CustomUnit.getReclaimSpeed + CombatUnit 回收：目标 hp -= nanoReclaimSpeed × f（每帧；未填写时默认 nanoRepairSpeed × 5.1）。",
        ),
    )

    private val BY_KEY = FIELDS.associateBy { it.key.lowercase(Locale.ROOT) }

    /** Metadata when [section] is `core` and [key] is a recovery-rate field. */
    fun fieldFor(section: String?, key: String): Field? {
        if (!section.equals("core", ignoreCase = true)) return null
        return BY_KEY[key.lowercase(Locale.ROOT)]
    }

    fun fieldByKey(key: String): Field? = BY_KEY[key.lowercase(Locale.ROOT)]

    fun perSecondToIni(perSecond: Float): Float = perSecond / TICKS_PER_SECOND

    fun iniToPerSecond(ini: Float): Float = ini * TICKS_PER_SECOND

    /** Parse an INI / user-entered float; rejects NaN, Infinity and empty text. */
    fun parseNumber(text: String): Float? =
        text.trim()
            .replace('＋', '+')
            .replace('－', '-')
            .toFloatOrNull()
            ?.takeIf { it.isFinite() }

    /** Format with up to [decimals] decimals, trimming trailing zeros. */
    fun fmt(value: Float, decimals: Int = 6): String {
        if (!value.isFinite()) return ""
        val s = String.format(Locale.ROOT, "%.${decimals}f", value)
        val t = if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
        return if (t.isEmpty() || t == "-0") "0" else t
    }

    /** Per-second presets offered directly in the 待填入 chip grid (perSecond → chip label). */
    fun perSecondPresets(): List<Pair<Float, String>> =
        listOf(1f, 5f, 10f, 15f, 30f, 60f, 120f, 300f).map { it to "每秒 ${fmt(it)}" }
}
