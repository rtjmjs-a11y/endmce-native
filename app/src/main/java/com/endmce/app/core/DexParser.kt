package com.endmce.app.core

import java.util.Locale

/**
 * Read-only DEX file parser for the in-app dex viewer (MT Manager style).
 * Supports DEX 035–040 header/strings/types/protos/fields/methods/classes and
 * class_data_item (fields + methods with access flags and code metadata).
 * Pure Kotlin / no Android dependencies so it also runs in JVM tests.
 */
data class DexFieldRef(
    val classDesc: String,
    val typeDesc: String,
    val name: String,
    val access: Int,
)

data class DexMethodRef(
    val classDesc: String,
    val name: String,
    val returnType: String,
    val params: List<String>,
    val access: Int,
    val registers: Int = 0,
    val insns: Int = 0,
    val hasCode: Boolean = false,
)

data class DexClassInfo(
    val descriptor: String,
    val packageName: String,
    val simpleName: String,
    val access: Int,
    val superDesc: String?,
    val interfaces: List<String>,
    val sourceFile: String?,
    val fields: List<DexFieldRef>,
    val methods: List<DexMethodRef>,
)

data class DexFileInfo(
    val version: String,
    val fileSize: Int,
    val strings: List<String>,
    val classes: List<DexClassInfo>,
    val fields: List<DexFieldRef>,
    val methods: List<DexMethodRef>,
)

object DexParser {
    private const val NO_INDEX = 0xFFFFFFFF.toInt()

    private class Reader(val b: ByteArray) {
        val size: Int get() = b.size
        fun u1(off: Int): Int {
            if (off < 0 || off >= b.size) throw IllegalArgumentException("DEX 读取越界 @$off")
            return b[off].toInt() and 0xFF
        }
        fun u2(off: Int): Int {
            if (off < 0 || off + 2 > b.size) throw IllegalArgumentException("DEX 读取越界 @$off")
            return (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
        }
        fun u4(off: Int): Int {
            if (off < 0 || off + 4 > b.size) throw IllegalArgumentException("DEX 读取越界 @$off")
            return (b[off].toInt() and 0xFF) or
                ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or
                ((b[off + 3].toInt() and 0xFF) shl 24)
        }
        fun uleb(off: Int): Pair<Int, Int> {
            var pos = off
            var result = 0
            var shift = 0
            while (true) {
                val v = u1(pos)
                pos++
                result = result or ((v and 0x7F) shl shift)
                if ((v and 0x80) == 0) break
                shift += 7
                if (shift > 35) break
            }
            return Pair(result, pos)
        }
    }

    fun parse(bytes: ByteArray): DexFileInfo {
        val r = Reader(bytes)
        if (bytes.size < 0x70) throw IllegalArgumentException("不是有效的 DEX 文件（长度不足）")
        if (!(r.u1(0) == 'd'.code && r.u1(1) == 'e'.code && r.u1(2) == 'x'.code && r.u1(3) == '\n'.code && r.u1(7) == 0)) {
            throw IllegalArgumentException("不是有效的 DEX 文件（magic 不匹配）")
        }
        val version = String(bytes, 4, 3, Charsets.US_ASCII)
        val fileSize = r.u4(0x20)
        val stringIdsSize = r.u4(0x38)
        val stringIdsOff = r.u4(0x3C)
        val typeIdsSize = r.u4(0x40)
        val typeIdsOff = r.u4(0x44)
        val protoIdsSize = r.u4(0x48)
        val protoIdsOff = r.u4(0x4C)
        val fieldIdsSize = r.u4(0x50)
        val fieldIdsOff = r.u4(0x54)
        val methodIdsSize = r.u4(0x58)
        val methodIdsOff = r.u4(0x5C)
        val classDefsSize = r.u4(0x60)
        val classDefsOff = r.u4(0x64)

        // ---- string pool (MUTF-8) ----
        val strings = ArrayList<String>(stringIdsSize.coerceAtLeast(0).coerceAtMost(500_000))
        for (i in 0 until stringIdsSize) {
            val off = r.u4(stringIdsOff + i * 4)
            val (_, dataOff) = r.uleb(off)
            val sb = StringBuilder()
            var p = dataOff
            while (p < bytes.size) {
                val a = bytes[p].toInt() and 0xFF
                if (a == 0) break
                if (a < 0x80) {
                    sb.append(a.toChar())
                    p += 1
                } else if ((a and 0xE0) == 0xC0 && p + 1 < bytes.size) {
                    val b = bytes[p + 1].toInt() and 0xFF
                    sb.append((((a and 0x1F) shl 6) or (b and 0x3F)).toChar())
                    p += 2
                } else if ((a and 0xF0) == 0xE0 && p + 2 < bytes.size) {
                    val b = bytes[p + 1].toInt() and 0xFF
                    val c = bytes[p + 2].toInt() and 0xFF
                    sb.append((((a and 0x0F) shl 12) or ((b and 0x3F) shl 6) or (c and 0x3F)).toChar())
                    p += 3
                } else {
                    p += 1
                }
            }
            strings.add(sb.toString())
        }
        fun str(idx: Int): String =
            if (idx in strings.indices) strings[idx] else "<invalid#$idx>"

        // ---- type table ----
        val types = ArrayList<String>(typeIdsSize.coerceAtLeast(0).coerceAtMost(500_000))
        for (i in 0 until typeIdsSize) {
            types.add(str(r.u4(typeIdsOff + i * 4)))
        }
        fun type(idx: Int): String =
            if (idx in types.indices) types[idx] else "<invalid_type#$idx>"

        // ---- proto table ----
        data class Proto(val shorty: String, val ret: String, val params: List<String>)
        val protos = ArrayList<Proto>(protoIdsSize.coerceAtLeast(0).coerceAtMost(500_000))
        for (i in 0 until protoIdsSize) {
            val off = protoIdsOff + i * 12
            val shorty = str(r.u4(off))
            val ret = type(r.u4(off + 4))
            val paramsOff = r.u4(off + 8)
            val params = ArrayList<String>()
            if (paramsOff != 0) {
                val n = r.u4(paramsOff)
                val limit = n.coerceAtMost(512)
                for (k in 0 until limit) {
                    params.add(type(r.u2(paramsOff + 4 + k * 2)))
                }
            }
            protos.add(Proto(shorty, ret, params))
        }
        fun proto(idx: Int): Proto =
            if (idx in protos.indices) protos[idx] else Proto("", "V", emptyList())

        // ---- field ids ----
        data class RawField(val classIdx: Int, val classDesc: String, val typeDesc: String, val name: String)
        val rawFields = ArrayList<RawField>(fieldIdsSize.coerceAtLeast(0).coerceAtMost(1_000_000))
        for (i in 0 until fieldIdsSize) {
            val off = fieldIdsOff + i * 8
            val classIdx = r.u2(off)
            val classDesc = type(classIdx)
            val typeDesc = type(r.u2(off + 2))
            val name = str(r.u4(off + 4))
            rawFields.add(RawField(classIdx, classDesc, typeDesc, name))
        }

        // ---- method ids ----
        data class RawMethod(val classIdx: Int, val classDesc: String, val name: String, val proto: Proto)
        val rawMethods = ArrayList<RawMethod>(methodIdsSize.coerceAtLeast(0).coerceAtMost(1_000_000))
        for (i in 0 until methodIdsSize) {
            val off = methodIdsOff + i * 8
            val classIdx = r.u2(off)
            val classDesc = type(classIdx)
            val protoIdx = r.u2(off + 2)
            val name = str(r.u4(off + 4))
            rawMethods.add(RawMethod(classIdx, classDesc, name, proto(protoIdx)))
        }

        // ---- classes + class_data ----
        val classes = ArrayList<DexClassInfo>(classDefsSize.coerceAtLeast(0).coerceAtMost(500_000))
        val allFields = ArrayList<DexFieldRef>()
        val allMethods = ArrayList<DexMethodRef>()
        val fieldsByClass = HashMap<Int, MutableList<Int>>()
        for (i in rawFields.indices) {
            fieldsByClass.getOrPut(rawFields[i].classIdx) { ArrayList() }.add(i)
        }
        val methodsByClass = HashMap<Int, MutableList<Int>>()
        for (i in rawMethods.indices) {
            methodsByClass.getOrPut(rawMethods[i].classIdx) { ArrayList() }.add(i)
        }

        for (i in 0 until classDefsSize) {
            val off = classDefsOff + i * 32
            val classIdx = r.u4(off)
            val access = r.u4(off + 4)
            val superIdx = r.u4(off + 8)
            val interfacesOff = r.u4(off + 12)
            val sourceIdx = r.u4(off + 16)
            val classDataOff = r.u4(off + 24)
            val descriptor = type(classIdx)
            val interfaces = ArrayList<String>()
            if (interfacesOff != 0) {
                val n = r.u4(interfacesOff).coerceAtMost(256)
                for (k in 0 until n) interfaces.add(type(r.u2(interfacesOff + 4 + k * 2)))
            }
            val source = if (sourceIdx == NO_INDEX) null else str(sourceIdx)
            val staticFields = ArrayList<Pair<Int, Int>>()
            val instanceFields = ArrayList<Pair<Int, Int>>()
            val directMethods = ArrayList<Pair<Int, Int>>() // idx, access
            val virtualMethods = ArrayList<Pair<Int, Int>>()
            val methodCodeOff = HashMap<Int, Int>()
            if (classDataOff != 0) {
                var p = classDataOff
                val (sf, p1) = r.uleb(p); p = p1
                val (inf, p2) = r.uleb(p); p = p2
                val (dm, p3) = r.uleb(p); p = p3
                val (vm, p4) = r.uleb(p); p = p4
                var idxAcc = 0
                repeat(sf.coerceAtMost(200_000)) {
                    val (d, np) = r.uleb(p); p = np
                    val (acc, np2) = r.uleb(p); p = np2
                    idxAcc += d
                    staticFields.add(Pair(idxAcc, acc))
                }
                idxAcc = 0
                repeat(inf.coerceAtMost(200_000)) {
                    val (d, np) = r.uleb(p); p = np
                    val (acc, np2) = r.uleb(p); p = np2
                    idxAcc += d
                    instanceFields.add(Pair(idxAcc, acc))
                }
                idxAcc = 0
                repeat(dm.coerceAtMost(200_000)) {
                    val (d, np) = r.uleb(p); p = np
                    val (acc, np2) = r.uleb(p); p = np2
                    val (codeOff, np3) = r.uleb(p); p = np3
                    idxAcc += d
                    directMethods.add(Pair(idxAcc, acc))
                    if (codeOff != 0) methodCodeOff[idxAcc] = codeOff
                }
                idxAcc = 0
                repeat(vm.coerceAtMost(200_000)) {
                    val (d, np) = r.uleb(p); p = np
                    val (acc, np2) = r.uleb(p); p = np2
                    val (codeOff, np3) = r.uleb(p); p = np3
                    idxAcc += d
                    virtualMethods.add(Pair(idxAcc, acc))
                    if (codeOff != 0) methodCodeOff[idxAcc] = codeOff
                }
            }
            fun readCode(idx: Int): Triple<Int, Int, Boolean> {
                val co = methodCodeOff[idx] ?: return Triple(0, 0, false)
                return try {
                    val regs = r.u2(co)
                    val insns = r.u4(co + 12)
                    Triple(regs, insns, true)
                } catch (_: Throwable) {
                    Triple(0, 0, true)
                }
            }
            // Use class_data order; fall back to raw ids when no class_data exists.
            val declaredFieldIdx = (staticFields + instanceFields).map { it.first }.toSet()
            val classFieldIdx = if (declaredFieldIdx.isEmpty()) {
                fieldsByClass[classIdx].orEmpty()
            } else {
                declaredFieldIdx.toList()
            }
            val fieldAccess = (staticFields + instanceFields).toMap()
            val fields = classFieldIdx.mapNotNull { fi ->
                val rf = rawFields.getOrNull(fi) ?: return@mapNotNull null
                DexFieldRef(rf.classDesc, rf.typeDesc, rf.name, fieldAccess[fi] ?: 0)
            }
            allFields.addAll(fields)
            val declaredMethodIdx = (directMethods + virtualMethods).map { it.first }.toSet()
            val classMethodIdx = if (declaredMethodIdx.isEmpty()) {
                methodsByClass[classIdx].orEmpty()
            } else {
                declaredMethodIdx.toList()
            }
            val methodAccess = (directMethods + virtualMethods).toMap()
            val methods = classMethodIdx.mapNotNull { mi ->
                val rm = rawMethods.getOrNull(mi) ?: return@mapNotNull null
                val (regs, insns, hasCode) = readCode(mi)
                DexMethodRef(
                    classDesc = rm.classDesc,
                    name = rm.name,
                    returnType = rm.proto.ret,
                    params = rm.proto.params,
                    access = methodAccess[mi] ?: 0,
                    registers = regs,
                    insns = insns,
                    hasCode = hasCode,
                )
            }
            allMethods.addAll(methods)
            val full = prettyClass(descriptor)
            val pkg = full.substringBeforeLast('.', "")
            val simple = full.substringAfterLast('.')
            classes.add(
                DexClassInfo(
                    descriptor = descriptor,
                    packageName = pkg,
                    simpleName = simple,
                    access = access,
                    superDesc = if (superIdx == NO_INDEX) null else type(superIdx),
                    interfaces = interfaces,
                    sourceFile = source,
                    fields = fields,
                    methods = methods,
                )
            )
        }
        return DexFileInfo(
            version = version,
            fileSize = if (fileSize > 0) fileSize else bytes.size,
            strings = strings,
            classes = classes,
            fields = allFields,
            methods = allMethods,
        )
    }

    // ------------------------------------------------------------ formatting

    fun prettyClass(desc: String): String {
        return if (desc.startsWith("L") && desc.endsWith(";")) {
            desc.substring(1, desc.length - 1).replace('/', '.')
        } else desc
    }

    fun prettyType(desc: String): String {
        var dims = 0
        var i = 0
        while (i < desc.length && desc[i] == '[') {
            dims++
            i++
        }
        val base = if (i >= desc.length) desc else when (val c = desc[i]) {
            'V' -> "void"
            'Z' -> "boolean"
            'B' -> "byte"
            'S' -> "short"
            'C' -> "char"
            'I' -> "int"
            'J' -> "long"
            'F' -> "float"
            'D' -> "double"
            'L' -> {
                val end = desc.indexOf(';', i)
                if (end > i) desc.substring(i + 1, end).replace('/', '.') else desc.substring(i)
            }
            else -> c.toString()
        }
        return base + "[]".repeat(dims)
    }

    fun fieldSignature(f: DexFieldRef): String = "${prettyType(f.typeDesc)} ${f.name}"

    fun methodParams(m: DexMethodRef): String = m.params.joinToString(", ") { prettyType(it) }

    fun methodSignature(m: DexMethodRef): String =
        "${prettyType(m.returnType)} ${m.name}(${methodParams(m)})"

    fun classAccessFlags(flags: Int): List<String> {
        val out = ArrayList<String>()
        if (flags and 0x1 != 0) out.add("public")
        if (flags and 0x10 != 0) out.add("final")
        if (flags and 0x200 != 0) out.add("interface")
        if (flags and 0x400 != 0) out.add("abstract")
        if (flags and 0x1000 != 0) out.add("synthetic")
        if (flags and 0x2000 != 0) out.add("annotation")
        if (flags and 0x4000 != 0) out.add("enum")
        return out
    }

    fun fieldAccessFlags(flags: Int): List<String> {
        val out = ArrayList<String>()
        when {
            flags and 0x1 != 0 -> out.add("public")
            flags and 0x2 != 0 -> out.add("private")
            flags and 0x4 != 0 -> out.add("protected")
        }
        if (flags and 0x8 != 0) out.add("static")
        if (flags and 0x10 != 0) out.add("final")
        if (flags and 0x40 != 0) out.add("volatile")
        if (flags and 0x80 != 0) out.add("transient")
        if (flags and 0x1000 != 0) out.add("synthetic")
        if (flags and 0x4000 != 0) out.add("enum")
        return out
    }

    fun methodAccessFlags(flags: Int): List<String> {
        val out = ArrayList<String>()
        when {
            flags and 0x1 != 0 -> out.add("public")
            flags and 0x2 != 0 -> out.add("private")
            flags and 0x4 != 0 -> out.add("protected")
        }
        if (flags and 0x8 != 0) out.add("static")
        if (flags and 0x10 != 0) out.add("final")
        if (flags and 0x20 != 0) out.add("synchronized")
        if (flags and 0x40 != 0) out.add("bridge")
        if (flags and 0x80 != 0) out.add("varargs")
        if (flags and 0x100 != 0) out.add("native")
        if (flags and 0x400 != 0) out.add("abstract")
        if (flags and 0x800 != 0) out.add("strictfp")
        if (flags and 0x1000 != 0) out.add("synthetic")
        if (flags and 0x10000 != 0) out.add("constructor")
        if (flags and 0x20000 != 0) out.add("declared-synchronized")
        return out
    }

    fun hex32(v: Int): String = String.format(Locale.ROOT, "0x%08X", v)
}
