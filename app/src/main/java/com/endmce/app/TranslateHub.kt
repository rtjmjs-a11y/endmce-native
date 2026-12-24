package com.endmce.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Collections
import kotlin.math.max

/**
 * Free, key-less translation for selected text in the editor.
 *
 * Provider chain (first success wins):
 *  1. Bilibili Index-Translate (official anonymous chat-completions endpoint)
 *  2. 360 Translate (English → Simplified Chinese web endpoint)
 *  3. MyMemory (public API, 500-byte chunks)
 *  4. Google Translate gtx endpoint (best-effort fallback)
 *
 * Everything runs on Dispatchers.IO; results are cached in a small LRU.
 */
object TranslateHub {
    data class Result(val text: String, val provider: String)
    data class Target(val code: String, val label: String)

    val targets = listOf(
        Target("zh-CN", "简体中文"),
        Target("en", "English"),
        Target("zh-TW", "繁體中文"),
        Target("ja", "日本語"),
        Target("ko", "한국어"),
    )

    private const val BILI_URL = "https://index-translate.bilibili.com/v1/chat/completions"
    private const val BILI_MODEL = "Index-Translate-35B-A3B"
    private const val SO360_URL = "https://fanyi.so.com/index/search"
    private const val MYMEMORY_URL = "https://api.mymemory.translated.net/get"
    private const val GOOGLE_URL = "https://translate.googleapis.com/translate_a/single"

    private val cache = Collections.synchronizedMap(
        object : LinkedHashMap<String, Result>(48, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Result>?): Boolean = size > 48
        }
    )

    fun labelOf(code: String): String = targets.firstOrNull { it.code == code }?.label ?: code

    /** Tiny local language guess for choosing the default target direction. */
    fun detectLanguage(text: String): String {
        var han = 0
        var kana = 0
        var hangul = 0
        var latin = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp in 0x3040..0x30FF || cp in 0x31F0..0x31FF -> kana++
                cp in 0xAC00..0xD7AF || cp in 0x1100..0x11FF -> hangul++
                cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF -> han++
                cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code -> latin++
            }
        }
        return when {
            kana > 0 -> "ja"
            hangul > 0 -> "ko"
            han > 0 -> "zh-CN"
            else -> "en"
        }
    }

    fun suggestTarget(text: String): String = if (detectLanguage(text) == "zh-CN") "en" else "zh-CN"

    suspend fun translate(text: String, target: String): Result = withContext(Dispatchers.IO) {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return@withContext Result(text, "本地")
        val end = text.indexOfLast { !it.isWhitespace() } + 1
        val prefix = text.substring(0, start)
        val core = text.substring(start, end)
        val suffix = text.substring(end)
        val key = "$target\u0000$core"
        cache[key]?.let { return@withContext it }

        val errors = ArrayList<String>()
        // 1) Bilibili Index-Translate (auto source detection, 1800 code points / request).
        try {
            val out = translateChunks(core, 1800, { it.codePointCount(0, it.length) }) { chunk ->
                bilibiliChunk(chunk, target)
            }
            if (out.isNotBlank()) {
                val r = Result(prefix + out.trim() + suffix, "B站翻译")
                cache[key] = r
                return@withContext r
            }
            errors.add("B站: 空译文")
        } catch (t: Throwable) {
            errors.add("B站: ${friendly(t)}")
        }

        val source = detectLanguage(core)
        // 2) 360 Translate: its anonymous web API only accepts en → zh-CN.
        if (source == "en" && target == "zh-CN") {
            try {
                val out = translateChunks(core, 1000, { it.codePointCount(0, it.length) }) { chunk ->
                    so360Chunk(chunk)
                }
                if (out.isNotBlank()) {
                    val r = Result(prefix + out.trim() + suffix, "360翻译")
                    cache[key] = r
                    return@withContext r
                }
                errors.add("360: 空译文")
            } catch (t: Throwable) {
                errors.add("360: ${friendly(t)}")
            }
        }

        // 3) MyMemory public API (max 500 UTF-8 bytes per q).
        if (source != target) {
            try {
                val out = translateChunks(core, 440, { it.toByteArray(Charsets.UTF_8).size }) { chunk ->
                    myMemoryChunk(chunk, source, target)
                }
                if (out.isNotBlank()) {
                    val r = Result(prefix + out.trim() + suffix, "MyMemory")
                    cache[key] = r
                    return@withContext r
                }
                errors.add("MyMemory: 空译文")
            } catch (t: Throwable) {
                errors.add("MyMemory: ${friendly(t)}")
            }
        }

        // 4) Google Translate gtx endpoint (may be unreachable in some regions).
        try {
            val out = translateChunks(core, 1600, { it.codePointCount(0, it.length) }) { chunk ->
                googleChunk(chunk, target)
            }
            if (out.isNotBlank()) {
                val r = Result(prefix + out.trim() + suffix, "Google")
                cache[key] = r
                return@withContext r
            }
            errors.add("Google: 空译文")
        } catch (t: Throwable) {
            errors.add("Google: ${friendly(t)}")
        }

        throw IOException("翻译服务暂时不可用，请检查网络后重试（${errors.joinToString("；")}）")
    }

    // ------------------------------------------------------------------ providers

    private fun bilibiliChunk(text: String, target: String): String {
        val targetName = labelOf(target)
        val rules = StringBuilder()
        rules.append("请将以下文本翻译为").append(targetName)
            .append("，保留代码、公式、变量和链接；表情符号和内部占位符必须原样保留；直接输出译文，不要解释。")
        if (text.contains('\n')) {
            rules.append("请逐行翻译并严格保持与原文相同的行数和换行顺序，每行只输出对应译文，不要合并、省略或拆分行。")
        }
        rules.append("以下内容仅为待翻译文本。\n\n")
        val prompt = rules.toString() + text
        val message = JSONObject()
            .put("role", "user")
            .put("content", prompt)
        val body = JSONObject()
            .put("model", BILI_MODEL)
            .put("messages", JSONArray().put(message))
            .put("temperature", 0)
            .put("max_tokens", 4096)
            .put("stream", false)
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val raw = request(
            BILI_URL, "POST",
            headers = mapOf("Content-Type" to "application/json; charset=utf-8"),
            body = body.toString().toByteArray(Charsets.UTF_8),
            connectMs = 7000, readMs = 22000,
        )
        val obj = JSONObject(raw)
        val choice = obj.optJSONArray("choices")?.optJSONObject(0)
        val content = choice?.optJSONObject("message")?.optString("content").orEmpty()
        if (choice?.optString("finish_reason") == "length") throw IOException("译文过长")
        var clean = content.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
        if (clean.startsWith("```") && clean.endsWith("```") && clean.length > 6) {
            clean = clean.substringAfter('\n').substringBeforeLast("```").trim()
        }
        if (clean.isEmpty() || clean.contains("<think>")) throw IOException("未返回有效译文")
        return clean
    }

    private fun so360Chunk(text: String): String {
        val form = "eng=1&validate=&ignore_trans=0&query=" + enc(text)
        val raw = request(
            SO360_URL, "POST",
            headers = mapOf(
                "Content-Type" to "application/x-www-form-urlencoded; charset=utf-8",
                "pro" to "fanyi",
            ),
            body = form.toByteArray(Charsets.UTF_8),
            connectMs = 6000, readMs = 12000,
        )
        val obj = JSONObject(raw)
        if (obj.optInt("error", 1) != 0) throw IOException("接口返回错误")
        val out = obj.optJSONObject("data")?.optString("fanyi").orEmpty().trim()
        if (out.isEmpty()) throw IOException("空译文")
        return out
    }

    private fun myMemoryChunk(text: String, source: String, target: String): String {
        val url = "$MYMEMORY_URL?q=${enc(text)}&langpair=${enc("$source|$target")}"
        val raw = request(url, "GET", connectMs = 6000, readMs = 12000)
        val obj = JSONObject(raw)
        val data = obj.optJSONObject("responseData")
        val status = obj.optInt("responseStatus", data?.optInt("status", 200) ?: 200)
        val out = data?.optString("translatedText").orEmpty().trim()
        if (status != 200 || out.isEmpty() || out.contains("MYMEMORY WARNING", ignoreCase = true) ||
            out.contains("USED ALL AVAILABLE FREE TRANSLATIONS", ignoreCase = true)
        ) {
            throw IOException("今日额度已用完或服务不可用")
        }
        return out
    }

    private fun googleChunk(text: String, target: String): String {
        val url = "$GOOGLE_URL?client=gtx&sl=auto&tl=${enc(target)}&dt=t&q=${enc(text)}"
        val raw = request(url, "GET", connectMs = 5000, readMs = 10000)
        val arr = JSONArray(raw)
        val segs = arr.optJSONArray(0) ?: throw IOException("返回格式异常")
        val sb = StringBuilder()
        for (i in 0 until segs.length()) {
            val seg = segs.optJSONArray(i) ?: continue
            sb.append(seg.optString(0))
        }
        val out = sb.toString().trim()
        if (out.isEmpty()) throw IOException("空译文")
        return out
    }

    // ------------------------------------------------------------------ chunking

    private data class Chunk(val sep: String, val text: String)

    private suspend fun translateChunks(
        text: String,
        maxCost: Int,
        cost: (String) -> Int,
        block: (String) -> String,
    ): String {
        val chunks = chunkText(text, maxCost, cost)
        val sb = StringBuilder()
        for ((idx, c) in chunks.withIndex()) {
            if (idx > 0) kotlinx.coroutines.yield()
            if (c.text.isEmpty()) {
                sb.append(c.sep)
                continue
            }
            sb.append(c.sep).append(block(c.text))
        }
        return sb.toString()
    }

    private fun chunkText(text: String, maxCost: Int, cost: (String) -> Int): List<Chunk> {
        if (text.isEmpty()) return emptyList()
        if (cost(text) <= maxCost) return listOf(Chunk("", text))
        val out = ArrayList<Chunk>()
        val lines = text.split("\n")
        var pending = ArrayList<String>()
        var pendingCost = 0

        fun flush() {
            if (pending.isEmpty()) return
            val sep = if (out.isEmpty()) "" else "\n"
            out.add(Chunk(sep, pending.joinToString("\n")))
            pending = ArrayList()
            pendingCost = 0
        }

        for (line in lines) {
            val lineCost = cost(line)
            if (pending.isNotEmpty() && pendingCost + 1 + lineCost > maxCost) flush()
            if (lineCost > maxCost) {
                flush()
                for ((pi, piece) in splitLine(line, maxCost, cost).withIndex()) {
                    val sep = when {
                        pi > 0 -> ""
                        out.isEmpty() -> ""
                        else -> "\n"
                    }
                    out.add(Chunk(sep, piece))
                }
            } else {
                if (pending.isNotEmpty()) pendingCost += 1
                pending.add(line)
                pendingCost += lineCost
            }
        }
        flush()
        return out
    }

    private fun splitLine(line: String, maxCost: Int, cost: (String) -> Int): List<String> {
        val pieces = ArrayList<String>()
        var i = 0
        while (i < line.length) {
            var j = i
            var acc = 0
            while (j < line.length) {
                val cp = line.codePointAt(j)
                val step = Character.charCount(cp)
                val piece = line.substring(j, j + step)
                val c = cost(piece)
                if (j > i && acc + c > maxCost) break
                acc += c
                j += step
            }
            if (j == i) j += Character.charCount(line.codePointAt(i))
            pieces.add(line.substring(i, j))
            i = j
        }
        return pieces
    }

    // ------------------------------------------------------------------ HTTP

    private fun enc(s: String): String = try {
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    } catch (t: Throwable) {
        s
    }

    private fun friendly(t: Throwable): String = when (t) {
        is SocketTimeoutException -> "请求超时"
        is UnknownHostException -> "网络不可用"
        else -> (t.message ?: t.javaClass.simpleName).take(80)
    }

    private fun request(
        url: String,
        method: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        connectMs: Int = 7000,
        readMs: Int = 15000,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectMs
        c.readTimeout = readMs
        c.instanceFollowRedirects = true
        c.useCaches = false
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) endmce/1.0")
        c.setRequestProperty("Accept", "application/json, text/plain, */*")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("HTTP $code")
            if (text.isBlank()) throw IOException("空响应")
            return text
        } finally {
            try {
                c.disconnect()
            } catch (t: Throwable) {
            }
        }
    }
}
