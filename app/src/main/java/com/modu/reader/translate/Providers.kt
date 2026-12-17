package com.modu.reader.translate

enum class ProviderGroup { FREE, KEY }

enum class ProviderKind {
    CAIYUN_FREE, VOLC_FREE, BING_FREE, GOOGLE_FREE, MYMEMORY,
    QWEN_MT, OPENAI_CHAT, GEMINI, CLAUDE, DEEPL, BAIDU, YOUDAO,
}

data class ProviderInfo(
    val id: String,
    val name: String,
    val note: String,
    val group: ProviderGroup,
    val kind: ProviderKind,
    val defaultBase: String = "",
    val defaultModel: String = "",
    val keyHint: String = "API Key",
    val keyOptional: Boolean = false,
)

/**
 * 翻译服务目录。协议照着 LocalTranslate 搬过来的，免密钥那几家都是社区里用的公开接口，
 * 国内直连、不需要注册；要 Key 的那组走各家官方接口，地址和模型都能在设置页里改。
 */
object Providers {
    val all: List<ProviderInfo> = listOf(
        // ---- 免费接口，不用 Key ----
        ProviderInfo(
            "caiyun", "彩云小译", "语感最自然，国内直连，速度最快",
            ProviderGroup.FREE, ProviderKind.CAIYUN_FREE,
        ),
        ProviderInfo(
            "volc", "火山翻译", "字节跳动的翻译，国内直连，很快",
            ProviderGroup.FREE, ProviderKind.VOLC_FREE,
        ),
        ProviderInfo(
            "bing", "必应翻译", "微软翻译，中文稳；头一次要先抓令牌，稍慢",
            ProviderGroup.FREE, ProviderKind.BING_FREE,
        ),
        ProviderInfo(
            "mymemory", "MyMemory", "国外公共接口，偶尔限流，速度慢些",
            ProviderGroup.FREE, ProviderKind.MYMEMORY,
        ),
        ProviderInfo(
            "google", "谷歌翻译", "国内经常连不上或遇人机验证，有代理再用",
            ProviderGroup.FREE, ProviderKind.GOOGLE_FREE,
        ),

        // ---- 自己的接口，需要 Key ----
        ProviderInfo(
            "qwen-mt", "通义千问 MT", "阿里云百炼 qwen-mt-flash，专做翻译",
            ProviderGroup.KEY, ProviderKind.QWEN_MT,
            defaultBase = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-mt-flash",
            keyHint = "sk-…",
        ),
        ProviderInfo(
            "deepseek", "DeepSeek", "api.deepseek.com，deepseek-chat",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            defaultBase = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
            keyHint = "sk-…",
        ),
        ProviderInfo(
            "doubao", "豆包", "火山方舟，模型填接入点 ID 或模型名",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            defaultBase = "https://ark.cn-beijing.volces.com/api/v3",
            defaultModel = "doubao-seed-1-6-flash",
            keyHint = "方舟 API Key",
        ),
        ProviderInfo(
            "kimi", "Kimi", "月之暗面 api.moonshot.cn，长句翻得细",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            defaultBase = "https://api.moonshot.cn/v1",
            defaultModel = "kimi-k2-0711-preview",
            keyHint = "sk-…",
        ),
        ProviderInfo(
            "zhipu", "智谱 GLM", "open.bigmodel.cn，glm-4-flash 有免费额度",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            defaultBase = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-flash",
            keyHint = "API Key",
        ),
        ProviderInfo(
            "siliconflow", "硅基流动", "api.siliconflow.cn，DeepSeek-V3",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            defaultBase = "https://api.siliconflow.cn/v1",
            defaultModel = "deepseek-ai/DeepSeek-V3",
            keyHint = "sk-…",
        ),
        ProviderInfo(
            "openai", "OpenAI", "api.openai.com，gpt-4o-mini",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            defaultBase = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini",
            keyHint = "sk-…",
        ),
        ProviderInfo(
            "gemini", "Gemini", "Google 的模型，国内要代理",
            ProviderGroup.KEY, ProviderKind.GEMINI,
            defaultBase = "https://generativelanguage.googleapis.com",
            defaultModel = "gemini-2.0-flash",
            keyHint = "AIza…",
        ),
        ProviderInfo(
            "claude", "Claude", "Anthropic 官方接口，国内要代理",
            ProviderGroup.KEY, ProviderKind.CLAUDE,
            defaultBase = "https://api.anthropic.com",
            defaultModel = "claude-3-5-sonnet-latest",
            keyHint = "sk-ant-…",
        ),
        ProviderInfo(
            "deepl", "DeepL", "老牌机器翻译，免费 Key 走 api-free.deepl.com",
            ProviderGroup.KEY, ProviderKind.DEEPL,
            defaultBase = "https://api-free.deepl.com",
            keyHint = "xxxx-xxxx:fx 形式的密钥",
        ),
        ProviderInfo(
            "baidu", "百度翻译", "fanyi-api.baidu.com，Key 写成 AppID:密钥",
            ProviderGroup.KEY, ProviderKind.BAIDU,
            defaultBase = "https://fanyi-api.baidu.com",
            keyHint = "AppID:密钥",
        ),
        ProviderInfo(
            "youdao", "有道智云", "openapi.youdao.com，Key 写成 应用ID:应用密钥",
            ProviderGroup.KEY, ProviderKind.YOUDAO,
            defaultBase = "https://openapi.youdao.com",
            keyHint = "应用ID:应用密钥",
        ),
        ProviderInfo(
            "custom", "自定义接口", "任何 OpenAI 兼容接口，地址和模型名自己填",
            ProviderGroup.KEY, ProviderKind.OPENAI_CHAT,
            keyHint = "API Key（可留空）",
            keyOptional = true,
        ),
    )

    val freeOrder: List<String> = all.filter { it.group == ProviderGroup.FREE }.map { it.id }

    private val index = all.associateBy { it.id }

    fun byId(id: String): ProviderInfo? = index[id]

    val default: ProviderInfo = all.first()
}