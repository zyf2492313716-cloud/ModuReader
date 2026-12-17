package com.modu.reader.translate

import com.modu.reader.data.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

interface Translator {
    val id: String

    /** 当前翻成哪种语言。 */
    val targetLang: TargetLang get() = TargetLang.SIMPLIFIED

    /** 单次请求最多能带几条。大于 1 时调用方会把相邻几条合并成一次请求。 */
    val maxBatch: Int get() = 1

    /** 单批最多多少个原文字符，避免一次请求塞太长。 */
    val maxBatchChars: Int get() = 480

    /** 最近一次失败的原因，给界面上的提示用。 */
    val lastError: String? get() = null

    suspend fun translate(text: String): String

    /** 批量翻译，返回与入参等长的结果，单条失败为 null。 */
    suspend fun translateAll(texts: List<String>): List<String?> = translateEachWithLimit(this, texts, 3)
}

class TranslationException(message: String) : IOException(message)

internal suspend fun translateEachWithLimit(
    translator: Translator,
    texts: List<String>,
    limit: Int,
): List<String?> = coroutineScope {
    val gate = Semaphore(limit)
    texts.map { t ->
        async(Dispatchers.IO) {
            gate.withPermit {
                try {
                    translator.translate(t)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
        }
    }.awaitAll()
}

/** 遇到额度用完、内容受限这类错误就别再立刻重试，重试只会白撞一次。 */
internal fun isHardStopError(err: String?): Boolean {
    if (err.isNullOrBlank()) return false
    return err.contains("用量") || err.contains("限制") || err.contains("限流") ||
        err.contains("太快") || err.contains("余额") || err.contains("欠费")
}

/**
 * 免费接口的兜底链：先打选中的那家，全挂或者被限流就顺位换下一家；
 * 刚失败过的引擎 60 秒内跳过，免得同一页的每一块都去撞一次墙。
 */
class ChainTranslator(private val engines: List<Translator>, override val id: String) : Translator {
    override val maxBatch: Int = engines.maxOfOrNull { it.maxBatch } ?: 1

    override val maxBatchChars: Int = engines.maxOfOrNull { it.maxBatchChars } ?: 480

    override val targetLang: TargetLang get() = engines.firstOrNull()?.targetLang ?: TargetLang.SIMPLIFIED

    private val failedAt = LongArray(engines.size)

    @Volatile
    private var lastFail: String? = null

    override val lastError: String? get() = lastFail

    override suspend fun translate(text: String): String {
        var err: String? = null
        for ((i, e) in engines.withIndex()) {
            try {
                return e.translate(text)
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                err = e.lastError ?: ex.message
                failedAt[i] = System.currentTimeMillis()
            }
        }
        lastFail = err
        throw TranslationException(err ?: "翻译服务连不上")
    }

    override suspend fun translateAll(texts: List<String>): List<String?> {
        val now = System.currentTimeMillis()
        var err: String? = null
        for ((i, e) in engines.withIndex()) {
            if (i > 0 && now - failedAt[i] in 0 until 60_000) continue
            val out = e.translateAll(texts)
            if (out.any { !it.isNullOrBlank() }) return out
            err = e.lastError ?: err
            failedAt[i] = System.currentTimeMillis()
        }
        lastFail = err
        return texts.map { null }
    }
}

object Translators {
    fun create(settings: AppSettings): Translator {
        val selected = settings.service.value
        val info = Providers.byId(selected) ?: Providers.default
        val lang = settings.targetLang.value
        if (info.group == ProviderGroup.FREE) {
            val ids = listOf(info.id) + Providers.freeOrder.filter { it != info.id }
            return ChainTranslator(ids.mapNotNull { id -> Providers.byId(id)?.let { build(it, settings, lang) } }, info.id)
        }
        return build(info, settings, lang)
    }

    fun build(info: ProviderInfo, settings: AppSettings, lang: TargetLang = settings.targetLang.value): Translator {
        val key = settings.key(info.id).trim()
        val base = settings.base(info.id).trim().ifBlank { info.defaultBase }
        val model = settings.model(info.id).trim().ifBlank { info.defaultModel }
        val terms = Glossary.parse(settings.glossary.value)
        return when (info.kind) {
            ProviderKind.CAIYUN_FREE -> CaiyunTranslator(lang)
            ProviderKind.VOLC_FREE -> VolcengineTranslator(lang)
            ProviderKind.BING_FREE -> BingTranslator(lang)
            ProviderKind.GOOGLE_FREE -> GoogleTranslator(lang)
            ProviderKind.MYMEMORY -> MyMemoryTranslator(lang)
            ProviderKind.QWEN_MT -> QwenMtTranslator(key, base, model, lang, terms)
            ProviderKind.OPENAI_CHAT -> OpenAiChatTranslator(
                id = info.id, label = info.name, apiKey = key, base = base, model = model,
                allowEmptyKey = info.keyOptional || info.id == "custom", lang = lang, terms = terms,
            )
            ProviderKind.GEMINI -> GeminiTranslator(key, base, model, lang, terms)
            ProviderKind.CLAUDE -> ClaudeTranslator(key, base, model, lang, terms)
            ProviderKind.DEEPL -> DeepLTranslator(key, base, lang)
            ProviderKind.BAIDU -> BaiduTranslator(key, base, lang)
            ProviderKind.YOUDAO -> YoudaoTranslator(key, base, lang)
        }
    }

    /** 设置页的「试一句」：只打这一家，不走兜底链。 */
    suspend fun test(id: String, settings: AppSettings): String {
        val info = Providers.byId(id) ?: throw TranslationException("没有这个服务")
        return build(info, settings, settings.targetLang.value).translate("今日はいい天気ですね。")
    }
}

// ------------------------------------------------------------------ 批量提示词与解析

internal fun numberedBatchText(texts: List<String>): String =
    texts.mapIndexed { i, t -> "${i + 1}. " + t.replace(Regex("\\s+"), " ").trim() }.joinToString("\n")

internal fun batchInstruction(lang: TargetLang, count: Int): String = when (lang) {
    TargetLang.SIMPLIFIED ->
        "下面有 $count 条按顺序编号的日文漫画台词。请逐条译成自然口语化的简体中文。" +
            "严格按「编号. 译文」的格式一行输出一条，编号从 1 到 $count，不要合并、不要漏条、不要解释，不要输出原文。"
    TargetLang.TRADITIONAL ->
        "下面有 $count 條按順序編號的日文漫畫台詞。請逐條譯成自然口語化的繁體中文。" +
            "嚴格按「編號. 譯文」的格式一行輸出一條，編號從 1 到 $count，不要合併、不要漏條、不要解釋，不要輸出原文。"
    TargetLang.ENGLISH ->
        "You will get $count numbered Japanese manga lines. Translate each line into natural, conversational English. " +
            "Output exactly $count lines in the format \"number. translation\", numbering from 1 to $count, one per line; " +
            "do not merge, skip, explain, or include the source text."
}

/** 解析大模型按「编号. 译文」返回的批量结果，没对上的位置留 null，由调用方补翻。 */
internal fun parseNumberedTranslations(raw: String, count: Int): List<String?> {
    val out = arrayOfNulls<String>(count)
    val text = raw.replace(Regex("<think>[\\s\\S]*?</think>"), "")
    val rx = Regex("^\\s*(?:[-*]\\s*)?(?:\\*\\*)?(?:\\[|【)?(\\d{1,2})(?:\\]|】)?(?:\\*\\*)?\\s*(?:\\.|、|．|:|：|\\)|）|-)\\s*(?:\\*\\*)?\\s*(.*)$")
    var current = -1
    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("```")) continue
        val m = rx.find(line)
        if (m != null) {
            val num = m.groupValues[1].toIntOrNull()
            if (num != null && num in 1..count) {
                current = num - 1
                val body = cleanLlm(m.groupValues[2].trim().trim('*').trim())
                if (body.isNotEmpty() && out[current] == null) out[current] = body
                continue
            }
        }
        // 编号后面没直接带译文的，如果下一行是正文就补上；已有译文后面不再接，免得把模型结尾的说明句粘到最后一条里
        if (current in 0 until count && out[current].isNullOrBlank()) {
            val body = cleanLlm(line.trim('*').trim())
            if (body.isNotEmpty()) out[current] = body
        }
    }
    return out.toList()
}

// ------------------------------------------------------------------ 合并请求与批量大模型

/** 免费接口合并请求用的基类：把相邻几条用换行拼起来发；译文行数对不上就退回逐条。 */
abstract class BatchLineTranslator(protected val target: TargetLang) : Translator {
    override val maxBatch = 5

    override val targetLang: TargetLang get() = target

    protected abstract suspend fun fetch(raw: String): String

    override suspend fun translate(text: String): String =
        fetch(text.take(480)).replace(Regex("\\s+"), " ").trim()

    override suspend fun translateAll(texts: List<String>): List<String?> {
        if (texts.size == 1) {
            return listOf(
                try {
                    translate(texts[0])
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            )
        }
        if (texts.sumOf { it.length } + texts.size > 480) {
            val mid = texts.size / 2
            return translateAll(texts.subList(0, mid)) + translateAll(texts.subList(mid, texts.size))
        }
        val parts = try {
            fetch(texts.joinToString("\n")).split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        if (parts.size == texts.size) return parts
        // 行数对不上（接口把换行吃掉或拆乱了），退回逐条
        return translateEachWithLimit(this, texts, 3)
    }
}

/**
 * 对话大模型的批量翻译：一次请求带多条编号台词，模型按「编号. 译文」返回；
 * 个别条没解析出来就只补翻那几条，整批没按格式回就退回逐条并发。
 */
abstract class LlmBatchTranslator(
    protected val target: TargetLang,
    protected val terms: List<GlossaryTerm> = emptyList(),
) : Translator {
    override val targetLang: TargetLang get() = target

    override val maxBatch: Int get() = 8

    override val maxBatchChars: Int get() = 900

    /** 发一轮对话，返回模型输出的原始文本；校验和报错在实现里做。 */
    protected abstract suspend fun complete(system: String, user: String): String

    override suspend fun translate(text: String): String {
        val content = cleanLlm(complete(comicPrompt(target, terms), text))
        if (content.isEmpty()) throw TranslationException("翻译服务没有返回译文")
        return content
    }

    override suspend fun translateAll(texts: List<String>): List<String?> {
        if (texts.size == 1) {
            return listOf(
                try {
                    translate(texts[0])
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    null
                }
            )
        }
        val system = comicPrompt(target, terms) + "\n\n" + batchInstruction(target, texts.size)
        val user = numberedBatchText(texts)
        val raw = try {
            complete(system, user)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (isHardStopError(lastError)) return texts.map { null }
            return translateEachWithLimit(this, texts, 3)
        }
        val parsed = parseNumberedTranslations(raw, texts.size).toMutableList()
        if (parsed.all { it.isNullOrBlank() }) {
            return translateEachWithLimit(this, texts, 3)
        }
        val missing = texts.indices.filter { parsed[it].isNullOrBlank() }
        if (missing.isEmpty()) return parsed
        if (isHardStopError(lastError)) return parsed
        val fixed = arrayOfNulls<String>(texts.size)
        val gate = Semaphore(2)
        coroutineScope {
            missing.map { i ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        try {
                            val one = translate(texts[i])
                            if (one.isNotBlank()) fixed[i] = one
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                        }
                    }
                }
            }.awaitAll()
        }
        for (i in missing) {
            if (parsed[i].isNullOrBlank() && !fixed[i].isNullOrBlank()) parsed[i] = fixed[i]
        }
        return parsed
    }
}

internal object Http {
    const val UA_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    const val UA_SAFARI =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"

    class Result(val code: Int, val body: String)

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        connectMs: Int = 8000,
        readMs: Int = 15000,
    ): Result {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectMs
            readTimeout = readMs
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (method == "GET") instanceFollowRedirects = true
        }
        try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return Result(code, text)
        } finally {
            conn.disconnect()
        }
    }

    fun jsonBody(obj: JSONObject): ByteArray = obj.toString().toByteArray(Charsets.UTF_8)

    fun formBody(pairs: List<Pair<String, String>>): ByteArray =
        pairs.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }.toByteArray(Charsets.UTF_8)

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** 把接口报错压成一句人话，太长就截断。 */
    fun briefError(json: JSONObject?, code: Int): String {
        val msg = json?.optJSONObject("error")?.optString("message").orEmpty()
            .ifBlank { json?.optString("message").orEmpty() }
            .ifBlank { json?.optString("msg").orEmpty() }
            .ifBlank { "返回 $code" }
        return msg.take(64)
    }
}

internal fun md5Hex(s: String): String =
    MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal fun sha256Hex(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal fun unescapeHtml(s: String): String = s
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")

/** 清理大模型输出：去掉思考段、外层引号和「译文：」前缀。 */
internal fun cleanLlm(raw: String): String {
    var s = raw.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
    s = s.removePrefix("译文：").removePrefix("译文:").trim()
    if (s.length >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("“") && s.endsWith("”")))) {
        s = s.substring(1, s.length - 1).trim()
    }
    return s
}