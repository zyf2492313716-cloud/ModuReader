package com.modu.reader.translate

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * 阿里云百炼 qwen-mt-flash，翻译专用模型，走 translation_options。
 * 它一次只能吃一条文本（messages 只能有一条 user 消息），但支持术语表 terms 和领域提示 domains，
 * 所以这里把 maxBatch 设成 5 让上层按 5 条分任务，translateAll 用默认实现并发 3 路去提速。
 */
class QwenMtTranslator(
    private val apiKey: String,
    base: String,
    model: String,
    private val lang: TargetLang = TargetLang.SIMPLIFIED,
    private val terms: List<GlossaryTerm> = emptyList(),
) : Translator {
    override val id = "qwen-mt"

    override val targetLang: TargetLang get() = lang

    override val maxBatch: Int get() = 5

    @Volatile
    override var lastError: String? = null
        private set

    private val endpoint = base.trimEnd('/').let { if (it.endsWith("/chat/completions")) it else "$it/chat/completions" }
    private val modelName = model.ifBlank { "qwen-mt-flash" }
    private val domainHint = when (lang) {
        TargetLang.ENGLISH ->
            "The text is Japanese manga dialogue. Translate into natural, conversational English that fits the speaker's tone and register; keep short lines short."
        TargetLang.TRADITIONAL ->
            "The text is Japanese manga dialogue. Translate into natural, colloquial Traditional Chinese that fits comic dialogue; keep short lines short and preserve the speaker's tone and register."
        TargetLang.SIMPLIFIED ->
            "The text is Japanese manga dialogue. Translate into natural, colloquial Simplified Chinese that fits comic dialogue; keep short lines short and preserve the speaker's tone and register."
    }

    override suspend fun translate(text: String): String {
        if (apiKey.isBlank()) fail("还没填通义千问 MT 的 Key")
        val payload = JSONObject().apply {
            put("model", modelName)
            put(
                "messages",
                JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("content", text)
                })
            )
            put(
                "translation_options",
                JSONObject().apply {
                    put("source_lang", "auto")
                    put("target_lang", when (lang) {
                        TargetLang.SIMPLIFIED -> "Chinese"
                        TargetLang.TRADITIONAL -> "Traditional Chinese"
                        TargetLang.ENGLISH -> "English"
                    })
                    put("domains", domainHint)
                    if (terms.isNotEmpty()) {
                        put("terms", JSONArray().apply {
                            terms.take(Glossary.MAX_TERMS).forEach { t ->
                                put(JSONObject().apply {
                                    put("source", t.source)
                                    put("target", t.target)
                                })
                            }
                        })
                    }
                }
            )
        }
        val r = try {
            Http.request(
                endpoint, "POST",
                mapOf("Authorization" to "Bearer $apiKey", "Content-Type" to "application/json"),
                Http.jsonBody(payload), connectMs = 8000, readMs = 25000,
            )
        } catch (e: IOException) {
            fail("连不上通义千问")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "通义千问${Http.briefError(json, r.code)}"))
        val content = json.optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content").orEmpty().trim()
        if (content.isEmpty()) fail("通义千问没有返回译文")
        return content
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** 任意 OpenAI 兼容的 chat/completions 接口：DeepSeek、豆包、Kimi、智谱、硅基流动、OpenAI 和自定义都走这里。 */
class OpenAiChatTranslator(
    override val id: String,
    private val label: String,
    private val apiKey: String,
    base: String,
    private val model: String,
    private val allowEmptyKey: Boolean = false,
    private val lang: TargetLang = TargetLang.SIMPLIFIED,
    terms: List<GlossaryTerm> = emptyList(),
) : LlmBatchTranslator(lang, terms) {
    @Volatile
    override var lastError: String? = null
        private set

    private val trimmedBase = base.trim().trimEnd('/')
    private val url = if (trimmedBase.isEmpty()) "" else {
        if (trimmedBase.endsWith("/chat/completions")) trimmedBase else "$trimmedBase/chat/completions"
    }

    override suspend fun complete(system: String, user: String): String {
        if (apiKey.isBlank() && !allowEmptyKey) fail("还没填「$label」的 Key")
        if (url.isEmpty() || !url.startsWith("http")) fail("先填「$label」的接口地址")
        if (model.isBlank()) fail("先填「$label」的模型名")
        val payload = JSONObject().apply {
            put("model", model)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().apply {
                        put("role", "system")
                        put("content", system)
                    })
                    .put(JSONObject().apply {
                        put("role", "user")
                        put("content", user)
                    })
            )
            put("stream", false)
        }
        val headers = mutableMapOf("Content-Type" to "application/json")
        if (apiKey.isNotBlank()) headers["Authorization"] = "Bearer $apiKey"
        val r = try {
            Http.request(url, "POST", headers, Http.jsonBody(payload), connectMs = 8000, readMs = 30000)
        } catch (e: IOException) {
            fail("连不上「$label」")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "$label：${Http.briefError(json, r.code)}"))
        val raw = json.optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content").orEmpty()
        if (raw.isBlank()) fail("「$label」没有返回译文")
        return raw
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** Gemini 原生 generateContent 接口，Key 放在查询串里。 */
class GeminiTranslator(
    private val apiKey: String,
    base: String,
    model: String,
    private val lang: TargetLang = TargetLang.SIMPLIFIED,
    terms: List<GlossaryTerm> = emptyList(),
) : LlmBatchTranslator(lang, terms) {
    override val id = "gemini"

    @Volatile
    override var lastError: String? = null
        private set

    private val cleanBase = base.trimEnd('/')
    private val modelName = model.ifBlank { "gemini-2.0-flash" }

    override suspend fun complete(system: String, user: String): String {
        if (apiKey.isBlank()) fail("还没填「Gemini」的 Key")
        if (cleanBase.isEmpty()) fail("先填「Gemini」的接口地址")
        val url = "$cleanBase/v1beta/models/$modelName:generateContent?key=" + Http.enc(apiKey)
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(JSONObject().apply {
                    put(
                        "parts",
                        JSONArray().put(JSONObject().apply {
                            put("text", if (system.isBlank()) user else "$system\n\n$user")
                        })
                    )
                })
            )
        }
        val r = try {
            Http.request(url, "POST", mapOf("Content-Type" to "application/json"), Http.jsonBody(payload), 8000, 30000)
        } catch (e: IOException) {
            fail("连不上 Gemini")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "Gemini：${Http.briefError(json, r.code)}"))
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                parts.optJSONObject(i)?.optString("text")?.let { sb.append(it) }
            }
        }
        val raw = sb.toString()
        if (raw.isBlank()) fail("Gemini 没有返回译文")
        return raw
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** Claude 原生 Messages 接口。 */
class ClaudeTranslator(
    private val apiKey: String,
    base: String,
    model: String,
    private val lang: TargetLang = TargetLang.SIMPLIFIED,
    terms: List<GlossaryTerm> = emptyList(),
) : LlmBatchTranslator(lang, terms) {
    override val id = "claude"

    @Volatile
    override var lastError: String? = null
        private set

    private val url = base.trimEnd('/').let { if (it.endsWith("/v1/messages")) it else "$it/v1/messages" }
    private val modelName = model.ifBlank { "claude-3-5-sonnet-latest" }

    override suspend fun complete(system: String, user: String): String {
        if (apiKey.isBlank()) fail("还没填「Claude」的 Key")
        if (url.length <= "/v1/messages".length) fail("先填「Claude」的接口地址")
        val payload = JSONObject().apply {
            put("model", modelName)
            put("max_tokens", 1536)
            put("system", system)
            put(
                "messages",
                JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("content", user)
                })
            )
        }
        val r = try {
            Http.request(
                url, "POST",
                mapOf(
                    "Content-Type" to "application/json",
                    "x-api-key" to apiKey,
                    "anthropic-version" to "2023-06-01",
                ),
                Http.jsonBody(payload), connectMs = 8000, readMs = 30000,
            )
        } catch (e: IOException) {
            fail("连不上 Claude")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "Claude：${Http.briefError(json, r.code)}"))
        val blocks = json.optJSONArray("content")
        val sb = StringBuilder()
        if (blocks != null) {
            for (i in 0 until blocks.length()) {
                blocks.optJSONObject(i)?.optString("text")?.let { sb.append(it) }
            }
        }
        val raw = sb.toString()
        if (raw.isBlank()) fail("Claude 没有返回译文")
        return raw
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** DeepL 官方接口，免费版 Key 走 api-free.deepl.com，专业版改 api.deepl.com。 */
class DeepLTranslator(private val apiKey: String, base: String, private val lang: TargetLang = TargetLang.SIMPLIFIED) : Translator {
    override val id = "deepl"

    override val targetLang: TargetLang get() = lang

    @Volatile
    override var lastError: String? = null
        private set

    private val url = base.trimEnd('/').let { if (it.endsWith("/v2/translate")) it else "$it/v2/translate" }

    override suspend fun translate(text: String): String {
        if (apiKey.isBlank()) fail("还没填「DeepL」的 Key")
        if (url.length <= "/v2/translate".length) fail("先填「DeepL」的接口地址")
        val payload = JSONObject().apply {
            put("text", JSONArray().put(text))
            put("target_lang", when (lang) {
                TargetLang.SIMPLIFIED -> "ZH-HANS"
                TargetLang.TRADITIONAL -> "ZH-HANT"
                TargetLang.ENGLISH -> "EN-US"
            })
        }
        val r = try {
            Http.request(
                url, "POST",
                mapOf("Content-Type" to "application/json", "Authorization" to "DeepL-Auth-Key $apiKey"),
                Http.jsonBody(payload), connectMs = 8000, readMs = 25000,
            )
        } catch (e: IOException) {
            fail("连不上 DeepL")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "DeepL：${Http.briefError(json, r.code)}"))
        val out = json.optJSONArray("translations")?.optJSONObject(0)?.optString("text").orEmpty().trim()
        if (out.isEmpty()) fail("DeepL 没有返回译文")
        return out
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** 百度翻译开放平台，Key 写成 AppID:密钥，签名 MD5(appid + q + salt + 密钥)。 */
class BaiduTranslator(private val key: String, base: String, private val lang: TargetLang = TargetLang.SIMPLIFIED) : Translator {
    override val id = "baidu"

    override val targetLang: TargetLang get() = lang

    @Volatile
    override var lastError: String? = null
        private set

    private val url = base.trimEnd('/') + "/api/trans/vip/translate"

    override suspend fun translate(text: String): String {
        val parts = key.split(":", limit = 2)
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) fail("百度翻译的 Key 要写成 AppID:密钥")
        val appId = parts[0].trim()
        val secret = parts[1].trim()
        val salt = (10000..99999).random().toString()
        val sign = md5Hex(appId + text + salt + secret)
        val r = try {
            Http.request(
                url, "POST",
                mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                Http.formBody(
                    listOf(
                        "q" to text, "from" to "auto", "to" to when (lang) {
                            TargetLang.SIMPLIFIED -> "zh"
                            TargetLang.TRADITIONAL -> "cht"
                            TargetLang.ENGLISH -> "en"
                        },
                        "appid" to appId, "salt" to salt, "sign" to sign,
                    )
                ),
                connectMs = 8000, readMs = 15000,
            )
        } catch (e: IOException) {
            fail("连不上百度翻译")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail("百度返回 ${r.code}")
        val errCode = json.optString("error_code")
        if (errCode.isNotEmpty() && errCode != "0") {
            val msg = json.optString("error_msg").ifBlank { "错误码 $errCode" }
            fail(friendlyServiceError(200, r.body + " " + msg, "百度：${msg.take(40)}"))
        }
        val list = json.optJSONArray("trans_result")
        val sb = ArrayList<String>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val dst = list.optJSONObject(i)?.optString("dst").orEmpty()
                if (dst.isNotEmpty()) sb.add(dst)
            }
        }
        val out = sb.joinToString("\n").trim()
        if (out.isEmpty()) fail("百度没有返回译文")
        return out
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** 有道智云，Key 写成 应用ID:应用密钥，v3 签名 SHA256(appKey + 截断后的 q + salt + curtime + appSecret)。 */
class YoudaoTranslator(private val key: String, base: String, private val lang: TargetLang = TargetLang.SIMPLIFIED) : Translator {
    override val id = "youdao"

    override val targetLang: TargetLang get() = lang

    @Volatile
    override var lastError: String? = null
        private set

    private val url = base.trimEnd('/') + "/api"

    override suspend fun translate(text: String): String {
        val parts = key.split(":", limit = 2)
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) fail("有道智云的 Key 要写成 应用ID:应用密钥")
        val appKey = parts[0].trim()
        val secret = parts[1].trim()
        val salt = (10000..99999).random().toString()
        val curtime = (System.currentTimeMillis() / 1000).toString()
        val truncated = if (text.length <= 20) text else text.take(10) + text.length + text.takeLast(10)
        val sign = sha256Hex(appKey + truncated + salt + curtime + secret)
        val r = try {
            Http.request(
                url, "POST",
                mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                Http.formBody(
                    listOf(
                        "q" to text, "from" to "auto", "to" to when (lang) {
                            TargetLang.SIMPLIFIED -> "zh-CHS"
                            TargetLang.TRADITIONAL -> "zh-CHT"
                            TargetLang.ENGLISH -> "en"
                        },
                        "appKey" to appKey, "salt" to salt, "sign" to sign,
                        "signType" to "v3", "curtime" to curtime,
                    )
                ),
                connectMs = 8000, readMs = 15000,
            )
        } catch (e: IOException) {
            fail("连不上有道智云")
            return ""
        }
        val json = try {
            JSONObject(r.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (r.code !in 200..299) fail("有道返回 ${r.code}")
        val code = json.optString("errorCode", "0")
        if (code != "0") fail(friendlyServiceError(200, r.body, "有道：${youdaoErrorText(code)}"))
        val out = json.optJSONArray("translation")?.optString(0).orEmpty().trim()
        if (out.isEmpty()) fail("有道没有返回译文")
        return out
    }

    private fun youdaoErrorText(code: String): String = when (code) {
        "101" -> "缺参数"
        "108" -> "应用 ID 无效"
        "110" -> "无相关服务"
        "202" -> "签名校验失败，检查应用密钥"
        "203" -> "访问 IP 不在白名单"
        "206" -> "时间戳无效"
        "401" -> "账户已欠费"
        "411" -> "访问频率受限"
        else -> "错误码 $code"
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}