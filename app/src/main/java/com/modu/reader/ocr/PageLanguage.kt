package com.modu.reader.ocr

import com.modu.reader.model.TextBlock

/**
 * 粗判这一页是不是本来就是中文：没有假名、汉字又够多，就当成中文页跳过翻译。
 * 原版有专门的语种检测，端侧拿不到那个模型，先用字种比例兜底；日文页的假名占比通常远高于这个线。
 */
object PageLanguage {
    fun isLikelyChinese(blocks: List<TextBlock>): Boolean {
        var kana = 0
        var cjk = 0
        for (b in blocks) {
            if (b.artwork) continue
            for (c in b.source) {
                when {
                    c in '\u3040'..'\u30FF' -> {
                        kana++
                        cjk++
                    }
                    c in '\u4E00'..'\u9FFF' -> cjk++
                }
            }
        }
        if (cjk < 8) return false
        return kana.toFloat() / cjk < 0.04f
    }
}