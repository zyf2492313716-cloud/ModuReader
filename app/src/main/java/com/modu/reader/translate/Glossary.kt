package com.modu.reader.translate

/** 一条术语对照：原文写法 → 固定译文。 */
data class GlossaryTerm(val source: String, val target: String)

/**
 * 用户填的术语表，每行一条「原文=译文」。
 * 兼容全角等号、箭头、制表符；以 # 开头的行当注释忽略。
 */
object Glossary {
    const val MAX_TERMS = 40

    fun parse(raw: String): List<GlossaryTerm> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<GlossaryTerm>()
        val seen = HashSet<String>()
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val sep = when {
                line.contains("=>") -> "=>"
                line.contains("->") -> "->"
                line.contains("＝") -> "＝"
                line.contains("=") -> "="
                line.contains("\t") -> "\t"
                else -> null
            } ?: continue
            val idx = line.indexOf(sep)
            val source = line.substring(0, idx).trim()
            val target = line.substring(idx + sep.length).trim()
            if (source.isEmpty() || target.isEmpty() || source.length > 80 || target.length > 80) continue
            if (seen.add(source)) {
                out.add(GlossaryTerm(source, target))
                if (out.size >= MAX_TERMS) break
            }
        }
        return out
    }

    /** 术语表的短指纹，拼进译文缓存文件名：改了术语表就自动换一份缓存。 */
    fun cacheTag(terms: List<GlossaryTerm>): String {
        if (terms.isEmpty()) return ""
        return "g" + md5Hex(terms.joinToString("\u0001") { "${it.source}=${it.target}" }).take(8)
    }
}