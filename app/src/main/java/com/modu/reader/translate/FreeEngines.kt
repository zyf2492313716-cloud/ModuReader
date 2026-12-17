package com.modu.reader.translate

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private fun failAt(msg: String): Nothing = throw TranslationException(msg)

/** 彩云小译（免密钥）。协议来自社区插件，靠一个固定的 x-authorization 头，换行会被保留。 */
class CaiyunTranslator(lang: TargetLang = TargetLang.SIMPLIFIED) : BatchLineTranslator(lang) {
    override val id = "caiyun"

    @Volatile
    override var lastError: String? = null
        private set

    override suspend fun fetch(raw: String): String {
        val body = JSONObject().apply {
            put("source", raw)
            put("detect", true)
            put("os_type", "ios")
            put("device_id", "F1F902F7-1780-4C88-848D-71F35D88A602")
            put("trans_type", when (target) {
                TargetLang.SIMPLIFIED -> "ja2zh"
                TargetLang.TRADITIONAL -> "ja2zh-Hant"
                TargetLang.ENGLISH -> "ja2en"
            })
            put("media", "text")
            put("request_id", (100_000_000..999_999_999).random())
            put("user_id", "")
            put("dict", true)
        }
        val r = try {
            Http.request(
                "https://interpreter.cyapi.cn/v1/translator", "POST",
                mapOf(
                    "Content-Type" to "application/json",
                    "x-authorization" to "token ssdj273ksdiwi923bsd9",
                    "User-Agent" to "caiyunInterpreter/5 CFNetwork/1404.0.5 Darwin/22.3.0",
                ),
                Http.jsonBody(body), connectMs = 6000, readMs = 12000,
            )
        } catch (e: IOException) {
            fail("连不上彩云小译"); return ""
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "彩云返回 ${r.code}"))
        val target = try {
            JSONObject(r.body).optString("target")
        } catch (e: Exception) {
            ""
        }
        if (target.isBlank()) fail("彩云没有返回译文")
        return target
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** 火山翻译（免密钥）。注意地址结尾的斜杠必须留，少了会 307 丢 POST；也别带 Origin/Referer。 */
class VolcengineTranslator(lang: TargetLang = TargetLang.SIMPLIFIED) : BatchLineTranslator(lang) {
    override val id = "volc"

    @Volatile
    override var lastError: String? = null
        private set

    override suspend fun fetch(raw: String): String {
        val body = JSONObject().apply {
            put("source_language", "ja")
            put("target_language", when (target) {
                TargetLang.SIMPLIFIED -> "zh"
                TargetLang.TRADITIONAL -> "zh-Hant"
                TargetLang.ENGLISH -> "en"
            })
            put("text", raw)
        }
        val r = try {
            Http.request(
                "https://translate.volcengine.com/crx/translate/v1/", "POST",
                mapOf("Content-Type" to "application/json", "User-Agent" to Http.UA_CHROME),
                Http.jsonBody(body), connectMs = 6000, readMs = 12000,
            )
        } catch (e: IOException) {
            fail("连不上火山翻译"); return ""
        }
        if (r.code !in 200..299) fail(friendlyServiceError(r.code, r.body, "火山返回 ${r.code}"))
        val out = try {
            JSONObject(r.body).optString("translation")
        } catch (e: Exception) {
            ""
        }
        if (out.isBlank()) fail("火山没有返回译文")
        return out
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** 必应翻译（免密钥）。先抓一次翻译页拿 IG / IID / 防滥用令牌，缓存 5 分钟，过期或 400 自动重取。 */
class BingTranslator(private val lang: TargetLang = TargetLang.SIMPLIFIED) : Translator {
    override val id = "bing"

    override val targetLang: TargetLang get() = lang

    private val toLang = when (lang) {
        TargetLang.SIMPLIFIED -> "zh-Hans"
        TargetLang.TRADITIONAL -> "zh-Hant"
        TargetLang.ENGLISH -> "en"
    }

    @Volatile
    override var lastError: String? = null
        private set

    private data class Token(val ig: String, val iid: String, val key: String, val token: String, val at: Long)

    @Volatile
    private var cached: Token? = null

    override suspend fun translate(text: String): String {
        val first = token() ?: fail(lastError ?: "必应令牌获取失败")
        var last = "必应没有返回译文"
        for (host in listOf("cn.bing.com", "www.bing.com")) {
            var tk = first
            for (attempt in 0..1) {
                val url = "https://$host/ttranslatev3?isVertical=1&IG=${tk.ig}&IID=${tk.iid}"
                val r = try {
                    Http.request(
                        url, "POST",
                        mapOf(
                            "Content-Type" to "application/x-www-form-urlencoded",
                            "User-Agent" to Http.UA_SAFARI,
                            "Referer" to "https://cn.bing.com/translator",
                        ),
                        Http.formBody(
                            listOf(
                                "text" to text,
                                "fromLang" to "ja",
                                "to" to toLang,
                                "token" to tk.token,
                                "key" to tk.key,
                            )
                        ),
                        connectMs = 6000, readMs = 12000,
                    )
                } catch (e: IOException) {
                    last = "连不上必应"
                    break
                }
                if ((r.code == 400 || r.code == 401) && attempt == 0) {
                    // 令牌过期，重取一次再打
                    cached = null
                    tk = token() ?: break
                    continue
                }
                if (r.code !in 200..299) {
                    last = friendlyServiceError(r.code, r.body, "必应返回 ${r.code}")
                    continue
                }
                val parsed = parse(r.body)
                if (parsed != null) return parsed
                last = "必应返回的数据看不懂"
            }
        }
        fail(last)
    }

    private fun token(): Token? {
        cached?.let { if (System.currentTimeMillis() - it.at < 300_000) return it }
        return try {
            val r = Http.request(
                "https://cn.bing.com/translator", "GET",
                mapOf("User-Agent" to Http.UA_SAFARI, "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8"),
                null, connectMs = 6000, readMs = 15000,
            )
            if (r.code !in 200..299) {
                lastError = "必应页面返回 ${r.code}"
                return cached
            }
            val html = r.body
            val ig = Regex("IG:\"([A-Za-z0-9]+)\"").find(html)?.groupValues?.get(1)
            val iid = Regex("data-iid=\"(.+?)\"").find(html)?.groupValues?.get(1)
            val m = Regex("params_AbusePreventionHelper\\s*=\\s*\\[(\\d+),\\s*\"([^\"]+)\"").find(html)
            if (ig == null || iid == null || m == null) {
                lastError = "必应页面结构变了，拿不到翻译令牌"
                return cached
            }
            Token(ig, iid, m.groupValues[1], m.groupValues[2], System.currentTimeMillis()).also { cached = it }
        } catch (e: IOException) {
            lastError = "连不上必应"
            cached
        }
    }

    private fun parse(body: String): String? = try {
        val arr = JSONArray(body)
        val t = arr.optJSONObject(0)?.optJSONArray("translations")?.optJSONObject(0)
            ?.optString("text").orEmpty()
        t.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** 谷歌翻译（免密钥，gtx 接口）。国内网络经常超时或被导向人机验证，所以超时给得短。 */
class GoogleTranslator(private val lang: TargetLang = TargetLang.SIMPLIFIED) : Translator {
    override val id = "google"

    override val targetLang: TargetLang get() = lang

    private val tl = when (lang) {
        TargetLang.SIMPLIFIED -> "zh-CN"
        TargetLang.TRADITIONAL -> "zh-TW"
        TargetLang.ENGLISH -> "en"
    }

    @Volatile
    override var lastError: String? = null
        private set

    override suspend fun translate(text: String): String {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&tl=$tl&dt=t&q=" +
            Http.enc(text.take(900))
        val r = try {
            Http.request(url, "GET", mapOf("User-Agent" to Http.UA_SAFARI), null, connectMs = 4000, readMs = 6000)
        } catch (e: IOException) {
            fail("连不上谷歌")
            return ""
        }
        if (r.code !in 200..299 || r.body.trimStart().startsWith("<")) {
            fail(friendlyServiceError(r.code, r.body, "谷歌被限流或要人机验证"))
        }
        val out = try {
            val root = JSONArray(r.body)
            val segs = root.optJSONArray(0) ?: fail("谷歌返回格式不认识")
            val sb = StringBuilder()
            for (i in 0 until segs.length()) {
                val pair = segs.optJSONArray(i) ?: continue
                val s = pair.optString(0)
                if (s.isNotEmpty()) sb.append(s)
            }
            sb.toString().trim()
        } catch (e: TranslationException) {
            throw e
        } catch (e: Exception) {
            fail("谷歌返回格式不认识"); ""
        }
        if (out.isEmpty()) fail("谷歌没有返回译文")
        return out
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}

/** MyMemory 公共接口，免密钥，偶尔限流；支持用换行把相邻几条并成一次请求。 */
class MyMemoryTranslator(lang: TargetLang = TargetLang.SIMPLIFIED) : BatchLineTranslator(lang) {
    override val id = "mymemory"

    private val pair = when (lang) {
        TargetLang.SIMPLIFIED -> "ja%7Czh-CN"
        TargetLang.TRADITIONAL -> "ja%7Czh-TW"
        TargetLang.ENGLISH -> "ja%7Cen"
    }

    @Volatile
    override var lastError: String? = null
        private set

    override suspend fun fetch(raw: String): String {
        val q = Http.enc(raw)
        val url = "https://api.mymemory.translated.net/get?q=$q&langpair=$pair"
        var lastErrorLocal = "翻译服务暂时不可用"
        for (attempt in 0..1) {
            val r = try {
                Http.request(
                    url, "GET",
                    mapOf("User-Agent" to "ModuReader/1.1 (Android)", "Accept" to "application/json"),
                    null, connectMs = 8000, readMs = 15000,
                )
            } catch (e: IOException) {
                lastErrorLocal = "网络不通，连不上 MyMemory"
                if (attempt == 0) {
                    Thread.sleep(500)
                    continue
                }
                fail(lastErrorLocal); return ""
            }
            if (r.code == 429 || r.code == 503) {
                lastErrorLocal = "MyMemory 被限流了，稍后再试"
                if (attempt == 0) {
                    Thread.sleep(1200)
                    continue
                }
                fail(lastErrorLocal); return ""
            }
            if (r.code !in 200..299) {
                fail("MyMemory 返回 ${r.code}"); return ""
            }
            try {
                val json = JSONObject(r.body)
                val status = json.optInt("responseStatus", 200)
                val translated = json.optJSONObject("responseData")?.optString("translatedText").orEmpty().trim()
                val bad = translated.isEmpty() ||
                    translated.startsWith("MYMEMORY WARNING", true) ||
                    translated.startsWith("QUERY LENGTH LIMIT", true) ||
                    translated.startsWith("PLEASE SELECT", true)
                if (status != 200 || bad) {
                    val detail = json.optString("responseDetails").ifEmpty { translated }
                    lastErrorLocal = if (status == 429) "MyMemory 被限流了，稍后再试" else "MyMemory 翻译失败：${detail.take(36)}"
                    if (attempt == 0 && status == 429) {
                        Thread.sleep(1000)
                        continue
                    }
                    fail(lastErrorLocal); return ""
                }
                return unescapeHtml(translated).replace("&#10;", "\n").replace("&#13;", "")
            } catch (e: TranslationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail("MyMemory 翻译结果解析失败"); return ""
            }
        }
        fail(lastErrorLocal)
        return ""
    }

    private fun fail(msg: String): Nothing {
        lastError = msg
        throw TranslationException(msg)
    }
}