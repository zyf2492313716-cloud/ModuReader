package com.modu.reader.model

import android.graphics.RectF

/** 单个气泡的排版样式，只影响这一格的绘制，不影响其他气泡。 */
data class BlockStyle(
    val fontScale: Float = 1f,
    val inkColor: Int? = null,
    /** 0 不描边，1 细描边，2 粗描边。 */
    val stroke: Int = 0,
    /** 文字旋转角度：0、90、180、270。 */
    val rotation: Int = 0,
    /** 手动隐藏这一格译文，只看原图；可在版式面板里恢复。 */
    val hidden: Boolean = false,
)

/**
 * 页面上的一块文字：检测框（原图坐标）、识别出的日文、以及对应译文。
 * artwork 标记拟声词、艺术字这类不翻译的块；skipped 标记因为每页预算被让位的块。
 */
data class TextBlock(
    val rect: RectF,
    val source: String,
    val translation: String? = null,
    val vertical: Boolean = false,
    val fillColor: Int = 0xFFF7F4EC.toInt(),
    val failed: Boolean = false,
    val artwork: Boolean = false,
    val skipped: Boolean = false,
    val skipReason: String? = null,
    val style: BlockStyle = BlockStyle(),
)