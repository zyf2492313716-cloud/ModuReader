package com.modu.reader.translate

/** 译文目标语言，和原版一样跟随用户在设置里选择，不跟系统语言走。 */
enum class TargetLang(val id: String, val label: String) {
    SIMPLIFIED("zh-hans", "简体中文"),
    TRADITIONAL("zh-hant", "繁體中文"),
    ENGLISH("en", "English");

    companion object {
        fun byId(id: String?): TargetLang = values().firstOrNull { it.id == id } ?: SIMPLIFIED
    }
}

internal fun comicPrompt(lang: TargetLang, terms: List<GlossaryTerm> = emptyList()): String {
    val base = when (lang) {
        TargetLang.SIMPLIFIED ->
            "你是一名日漫汉化翻译。把用户给的日文台词译成自然、口语化的简体中文，符合漫画对白的语气，短句就短译。" +
                "只输出译文本身，不要解释，不要加引号，不要附原文。"
        TargetLang.TRADITIONAL ->
            "你是一名日漫漢化翻譯。把使用者給的日文台詞譯成自然、口語化的繁體中文，符合漫畫對白的語氣，短句就短譯。" +
                "只輸出譯文本身，不要解釋，不要加引號，不要附原文。"
        TargetLang.ENGLISH ->
            "You are a manga localization translator. Translate the Japanese line into natural, conversational English " +
                "that fits the tone of comic dialogue; keep short lines short. Output only the translation itself, " +
                "no explanation, no quotes, no source text."
    }
    if (terms.isEmpty()) return base
    val table = terms.take(Glossary.MAX_TERMS).joinToString("\n") { "${it.source}=${it.target}" }
    return when (lang) {
        TargetLang.ENGLISH ->
            "$base\n\nGlossary (whenever a source term appears, use its fixed target wording exactly):\n$table"
        else ->
            "$base\n\n术语表（原文=译文，遇到这些词必须照此用词，保持全书一致）：\n$table"
    }
}

internal fun geminiPrompt(lang: TargetLang, text: String): String = when (lang) {
    TargetLang.SIMPLIFIED -> "把下面的日文漫画台词翻译成自然口语化的简体中文，只输出译文：\n\n$text"
    TargetLang.TRADITIONAL -> "把下面的日文漫畫台詞翻譯成自然口語化的繁體中文，只輸出譯文：\n\n$text"
    TargetLang.ENGLISH -> "Translate the following Japanese manga line into natural, conversational English. Output only the translation:\n\n$text"
}

/** 把各家接口的限流、额度、内容审核报错压成统一的几句话。 */
internal fun friendlyServiceError(code: Int, raw: String, fallback: String): String {
    val low = raw.lowercase()
    return when {
        low.contains("content_filter") || low.contains("data_inspection") || low.contains("content_policy") ||
            low.contains("content_restricted") || low.contains("content_restrict") || low.contains("inappropriate") ||
            low.contains("safety") || low.contains("data_inspection_failed") ->
            "内容受翻译服务限制，已保留原文"
        low.contains("ai_monthly_token_limit") || low.contains("monthly_token") ||
            (low.contains("monthly") && (low.contains("limit") || low.contains("quota"))) ->
            "本月 AI 用量已用完，下月再试"
        low.contains("allocationquota") || low.contains("insufficient_quota") || low.contains("arrearage") ||
            low.contains("quota") || low.contains("ai_daily_token_limit") || low.contains("daily_token") ||
            low.contains("余额不足") || low.contains("欠费") || low.contains("用量已用完") ->
            "今日 AI 用量已用完，请明天再试"
        code == 429 || low.contains("rate limit") || low.contains("ratelimit") || low.contains("throttl") ||
            low.contains("too many requests") ->
            "翻译太快被限流了，稍后再试"
        else -> fallback
    }
}