package com.modu.reader.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.modu.reader.model.TextBlock
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 端侧漫画文字识别：PP-OCRv6_manga 的检测 + 识别两个 ONNX 模型，全部在本机 CPU 上跑。
 * 预处理、DB 后处理与 CTC 解码都按官方 onnx_openvino.py 示例的同一套参数实现。
 */
class OcrEngine(private val context: Context) {

    private var env: OrtEnvironment? = null
    private var det: OrtSession? = null
    private var rec: OrtSession? = null
    private var detInput = ""
    private var recInput = ""
    private var vocab: Array<String> = emptyArray()

    @Synchronized
    private fun ensureLoaded() {
        if (det != null) return
        val e = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
        opts.setInterOpNumThreads(1)
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        val detBytes = context.assets.open("ocr/manga_det.onnx").use { it.readBytes() }
        val recBytes = context.assets.open("ocr/manga_rec.onnx").use { it.readBytes() }
        val d = e.createSession(detBytes, opts)
        val r = e.createSession(recBytes, opts)
        val lines = context.assets.open("ocr/ppocrv6_dict.txt").bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val v = Array(lines.size + 2) { i ->
            when (i) {
                0 -> ""
                lines.size + 1 -> " "
                else -> lines[i - 1]
            }
        }
        env = e
        det = d
        rec = r
        detInput = d.inputNames.first()
        recInput = r.inputNames.first()
        vocab = v
    }

    /** 返回按版面合并好的文字块（竖排同一气泡里的多列会合成一块），坐标与传入 bitmap 一致。 */
    fun recognize(bitmap: Bitmap): List<TextBlock> {
        ensureLoaded()
        val rects = detect(bitmap)
        if (rects.isEmpty()) return emptyList()
        val raw = ArrayList<RawLine>(rects.size)
        for (r in rects) {
            val text = recognizeBox(bitmap, r)
            if (text.isNotBlank()) {
                raw.add(RawLine(r, text, vertical = r.height() > r.width()))
            }
        }
        if (raw.isEmpty()) return emptyList()
        return groupBlocks(raw, bitmap)
    }

    private data class RawLine(val rect: RectF, val text: String, val vertical: Boolean)

    private class Group(val vertical: Boolean, first: RawLine) {
        val lines = ArrayList<RawLine>()
        val rect = RectF()

        init {
            add(first)
        }

        fun add(l: RawLine) {
            lines.add(l)
            if (lines.size == 1) rect.set(l.rect) else rect.union(l.rect)
        }

        /** 取组内行厚的上中位数：不能拿某个特别宽的检测框（比如拟声字）去放宽整组的间距。 */
        fun medianThick(): Float {
            val arr = FloatArray(lines.size) { min(lines[it].rect.width(), lines[it].rect.height()) }
            arr.sort()
            return arr[arr.size / 2]
        }
    }

    // ---------------------------------------------------------------- detection

    private fun detect(bitmap: Bitmap): List<RectF> {
        val w = bitmap.width
        val h = bitmap.height
        val longSide = max(w, h).toDouble()
        val shortSide = min(w, h).toDouble()
        val ratio = if (longSide / shortSide > 2.0) {
            min(1.0, sqrt(0.75 * 960.0 * 960.0 / (w.toDouble() * h)))
        } else {
            960.0 / longSide
        }
        val rw = max(32, (Math.round(w * ratio / 32.0).toInt() * 32))
        val rh = max(32, (Math.round(h * ratio / 32.0).toInt() * 32))
        val n = rw * rh

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val data = FloatArray(n * 3)
        val m0 = 0.485f
        val m1 = 0.456f
        val m2 = 0.406f
        val s0 = 0.229f
        val s1 = 0.224f
        val s2 = 0.225f
        var idx = 0
        for (y in 0 until rh) {
            val sy = (((y + 0.5) * h) / rh).toInt().coerceIn(0, h - 1)
            val row = sy * w
            for (x in 0 until rw) {
                val sx = (((x + 0.5) * w) / rw).toInt().coerceIn(0, w - 1)
                val p = pixels[row + sx]
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                data[idx] = (r - m0) / s0
                data[n + idx] = (g - m1) / s1
                data[2 * n + idx] = (b - m2) / s2
                idx++
            }
        }

        val prob = FloatArray(n)
        val shape = longArrayOf(1, 3, rh.toLong(), rw.toLong())
        val input = OnnxTensor.createTensor(env!!, FloatBuffer.wrap(data), shape)
        try {
            det!!.run(mapOf(detInput to input)).use { res ->
                val out = res.iterator().next().value as OnnxTensor
                val fb = out.floatBuffer
                fb.get(prob, 0, min(prob.size, fb.remaining()))
            }
        } finally {
            input.close()
        }
        return postProcess(prob, rw, rh, w, h)
    }

    private fun postProcess(prob: FloatArray, rw: Int, rh: Int, w: Int, h: Int): List<RectF> {
        val n = rw * rh
        val visited = BooleanArray(n)
        val stack = IntArray(n)
        val boxes = ArrayList<RectF>()
        val threshold = 0.15f
        val sx = w.toFloat() / rw
        val sy = h.toFloat() / rh

        for (start in 0 until n) {
            if (visited[start] || prob[start] <= threshold) continue
            var top = 0
            stack[top++] = start
            visited[start] = true
            var minX = rw
            var maxX = 0
            var minY = rh
            var maxY = 0
            var area = 0
            var sum = 0f
            while (top > 0) {
                val idx = stack[--top]
                val x = idx % rw
                val y = idx / rw
                area++
                sum += prob[idx]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= rh) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= rw) continue
                        val ni = ny * rw + nx
                        if (!visited[ni] && prob[ni] > threshold) {
                            visited[ni] = true
                            stack[top++] = ni
                        }
                    }
                }
            }
            if (area < 6) continue
            if (sum / area < 0.25f) continue
            val bw = (maxX - minX + 1).toFloat()
            val bh = (maxY - minY + 1).toFloat()
            if (min(bw, bh) < 3f) continue
            // DB 的 unclip：按 面积×ratio/周长 外扩
            val offset = area * 1.4f / (2f * (bw + bh))
            val x1 = ((minX - offset) * sx).coerceIn(0f, w.toFloat())
            val y1 = ((minY - offset) * sy).coerceIn(0f, h.toFloat())
            val x2 = ((maxX + 1 + offset) * sx).coerceIn(0f, w.toFloat())
            val y2 = ((maxY + 1 + offset) * sy).coerceIn(0f, h.toFloat())
            if (x2 - x1 < 4f || y2 - y1 < 4f) continue
            boxes.add(RectF(x1, y1, x2, y2))
        }
        return boxes
    }

    // -------------------------------------------------------------- recognition

    private fun recognizeBox(bitmap: Bitmap, rect: RectF): String {
        val w = bitmap.width
        val h = bitmap.height
        val x1 = floor(rect.left).toInt().coerceIn(0, w - 1)
        val y1 = floor(rect.top).toInt().coerceIn(0, h - 1)
        val x2 = ceil(rect.right).toInt().coerceIn(x1 + 1, w)
        val y2 = ceil(rect.bottom).toInt().coerceIn(y1 + 1, h)
        val cw = x2 - x1
        val ch = y2 - y1
        if (cw < 2 || ch < 2) return ""
        val raw = IntArray(cw * ch)
        bitmap.getPixels(raw, 0, cw, x1, y1, cw, ch)

        // 竖排文字逆时针转 90 度再送识别
        val srcW: Int
        val srcH: Int
        val src: IntArray
        if (ch > cw) {
            srcW = ch
            srcH = cw
            src = IntArray(cw * ch)
            for (y in 0 until ch) {
                val row = y * cw
                for (x in 0 until cw) {
                    src[(cw - 1 - x) * ch + y] = raw[row + x]
                }
            }
        } else {
            srcW = cw
            srcH = ch
            src = raw
        }

        val dstH = 48
        val dstW = max(16, (48.0 * srcW / srcH).roundToInt()).coerceAtMost(1280)
        val plane = dstW * dstH
        val buf = FloatArray(3 * plane)
        val maxX = (srcW - 1).toFloat()
        val maxY = (srcH - 1).toFloat()
        for (dy in 0 until dstH) {
            val fy = (((dy + 0.5f) * srcH / dstH) - 0.5f).coerceIn(0f, maxY)
            val y0 = fy.toInt()
            val y1i = min(y0 + 1, srcH - 1)
            val wy = fy - y0
            for (dx in 0 until dstW) {
                val fx = (((dx + 0.5f) * srcW / dstW) - 0.5f).coerceIn(0f, maxX)
                val x0 = fx.toInt()
                val x1i = min(x0 + 1, srcW - 1)
                val wx = fx - x0
                val p00 = src[y0 * srcW + x0]
                val p01 = src[y0 * srcW + x1i]
                val p10 = src[y1i * srcW + x0]
                val p11 = src[y1i * srcW + x1i]
                val w00 = (1 - wx) * (1 - wy)
                val w01 = wx * (1 - wy)
                val w10 = (1 - wx) * wy
                val w11 = wx * wy
                val r = ((p00 shr 16) and 0xFF) * w00 + ((p01 shr 16) and 0xFF) * w01 + ((p10 shr 16) and 0xFF) * w10 + ((p11 shr 16) and 0xFF) * w11
                val g = ((p00 shr 8) and 0xFF) * w00 + ((p01 shr 8) and 0xFF) * w01 + ((p10 shr 8) and 0xFF) * w10 + ((p11 shr 8) and 0xFF) * w11
                val b = (p00 and 0xFF) * w00 + (p01 and 0xFF) * w01 + (p10 and 0xFF) * w10 + (p11 and 0xFF) * w11
                val o = dy * dstW + dx
                buf[o] = r / 127.5f - 1f
                buf[plane + o] = g / 127.5f - 1f
                buf[2 * plane + o] = b / 127.5f - 1f
            }
        }

        val input = OnnxTensor.createTensor(env!!, FloatBuffer.wrap(buf), longArrayOf(1, 3, 48, dstW.toLong()))
        try {
            rec!!.run(mapOf(recInput to input)).use { res ->
                val out = res.iterator().next().value as OnnxTensor
                val fb = out.floatBuffer
                val v = vocab.size
                val t = fb.remaining() / v
                return decodeCtc(fb, t, v)
            }
        } finally {
            input.close()
        }
    }

    private fun decodeCtc(buf: FloatBuffer, steps: Int, v: Int): String {
        val sb = StringBuilder()
        var prev = -1
        for (ti in 0 until steps) {
            val base = ti * v
            var best = 0
            var bestScore = -Float.MAX_VALUE
            for (vi in 0 until v) {
                val s = buf.get(base + vi)
                if (s > bestScore) {
                    bestScore = s
                    best = vi
                }
            }
            if (best != 0 && best != prev) sb.append(vocab[best])
            prev = best
        }
        return sb.toString().trim()
    }

    // ------------------------------------------------------------- block layout

    private fun cluster(lines: List<RawLine>, vertical: Boolean): List<Group> {
        val groups = ArrayList<Group>()
        for (ln in lines) {
            var best: Group? = null
            var bestGap = Float.MAX_VALUE
            val lnThick = min(ln.rect.width(), ln.rect.height())
            for (g in groups) {
                val r = g.rect
                // 同一气泡里相邻两列（两行）的间距只跟字框厚度有关，取两边较薄的一侧算，避免宽框把远处气泡拉进来
                val gapLimit = max(4f, 0.7f * min(lnThick, g.medianThick()))
                if (vertical) {
                    val gapX = max(ln.rect.left - r.right, r.left - ln.rect.right)
                    if (gapX > gapLimit) continue
                    val overlap = min(ln.rect.bottom, r.bottom) - max(ln.rect.top, r.top)
                    if (overlap < 0.5f * min(ln.rect.height(), r.height())) continue
                    if (gapX < bestGap) {
                        bestGap = gapX
                        best = g
                    }
                } else {
                    val gapY = max(ln.rect.top - r.bottom, r.top - ln.rect.bottom)
                    if (gapY > gapLimit) continue
                    val overlap = min(ln.rect.right, r.right) - max(ln.rect.left, r.left)
                    if (overlap < 0.55f * min(ln.rect.width(), r.width())) continue
                    if (gapY < bestGap) {
                        bestGap = gapY
                        best = g
                    }
                }
            }
            if (best != null) best.add(ln) else groups.add(Group(vertical, ln))
        }
        return groups
    }

    private fun groupBlocks(lines: List<RawLine>, bitmap: Bitmap): List<TextBlock> {
        val vert = lines.filter { it.vertical }.sortedByDescending { it.rect.centerX() }
        val horz = lines.filter { !it.vertical }.sortedBy { it.rect.top }
        val all = cluster(vert, true) + cluster(horz, false)
        val result = ArrayList<TextBlock>()
        for (g in all) {
            val ordered = if (g.vertical) g.lines.sortedByDescending { it.rect.centerX() } else g.lines.sortedBy { it.rect.top }
            val text = if (g.vertical) ordered.joinToString("") { it.text } else ordered.joinToString(" ") { it.text }
            if (text.isBlank()) continue
            if (!looksLikeJapanese(text)) continue
            val thick = g.lines.map { min(it.rect.width(), it.rect.height()) }.sorted()[g.lines.size / 2]
            val pad = max(3f, thick * 0.30f)
            val r = RectF(
                (g.rect.left - pad).coerceAtLeast(0f),
                (g.rect.top - pad).coerceAtLeast(0f),
                (g.rect.right + pad).coerceAtMost(bitmap.width.toFloat()),
                (g.rect.bottom + pad).coerceAtMost(bitmap.height.toFloat()),
            )
            val artwork = looksLikeArtwork(text.trim(), r, bitmap)
            result.add(
                TextBlock(
                    rect = r,
                    source = text.trim(),
                    vertical = g.vertical,
                    fillColor = sampleColor(bitmap, r),
                    artwork = artwork,
                    skipReason = if (artwork) "artwork" else null,
                )
            )
        }
        return result.sortedWith(compareBy({ it.rect.top }, { -it.rect.right }))
    }

    /**
     * 只把像日文对白/拟声词的块送去翻译：必须有假名，或者是不夹拉丁字母的汉字词。
     * 页码、版权行、签名（数字或英文为主）会在这一步被滤掉，免得把译者署名也贴个中文框。
     */
    private fun looksLikeJapanese(text: String): Boolean {
        var kana = 0
        var kanji = 0
        var latin = 0
        for (c in text) {
            when {
                c in '\u3040'..'\u30FF' -> kana++
                c in '\u4E00'..'\u9FFF' || c in '\u3005'..'\u3007' -> kanji++
                c in 'A'..'Z' || c in 'a'..'z' -> latin++
            }
        }
        if (kana > 0) return true
        return kanji >= 1 && latin == 0
    }

    /**
     * 粗判拟声词、艺术字：这类文字原版用专门的模型识别后跳过不译，这里没有模型，
     * 用三条版面特征近似：占半页的大字、几乎全是片假名且带长音或叠字、短句里同一个字连出三次以上。
     * 宁可漏判个别的，也别把普通对白误跳过。
     */
    private fun looksLikeArtwork(text: String, rect: RectF, bitmap: Bitmap): Boolean {
        var kana = 0
        var katakana = 0
        var kanji = 0
        for (c in text) {
            when {
                c in '\u30A0'..'\u30FF' -> {
                    kana++
                    katakana++
                }
                c in '\u3040'..'\u309F' -> kana++
                c in '\u4E00'..'\u9FFF' -> kanji++
            }
        }
        val letters = kana + kanji
        if (letters == 0) return false
        // 单个纯片假名多半是「ピ」「ド」这类小拟声字，不是对白
        if (letters == 1 && katakana == 1) return true
        val minSide = min(rect.width(), rect.height())
        val maxSide = max(rect.width(), rect.height())
        // 1. 按面积摊出来的字号明显大过正文：大字拟声词、标题字、「ニャ」这种单字音效
        val estFont = sqrt(rect.width() * rect.height() / letters.toFloat())
        if (letters <= 14 && estFont > bitmap.width * 0.05f) return true
        // 2. 字框明显大过对白气泡的平均大小，且字数很少
        if (letters <= 10 && (minSide > bitmap.width * 0.16f || maxSide > bitmap.height * 0.36f)) return true
        // 2. 片假名拟声词：全是片假名，带长音「ー」、促音「ッ」或者同一个字反复出现
        if (letters <= 12 && katakana >= letters * 0.8f) {
            val repeated = text.groupingBy { it }.eachCount().values.any { it >= 3 }
            val marker = text.any { it == 'ー' || it == 'ッ' }
            if (repeated || marker) return true
        }
        // 3. 平假名叠字，比如「ざわざわ」「ぐぬぬ」
        val maxRepeat = text.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
        if (letters <= 10 && maxRepeat >= 4) return true
        return false
    }

    /**
     * 取文字框内部占面积最大的颜色当地色：框内大多是气泡底色，笔画只占少数。
     * 从框外一圈取色容易被气泡描边、背景灰面或人物线稿带偏，块一大就整片发灰。
     */
    private fun sampleColor(bitmap: Bitmap, rect: RectF): Int {
        val w = bitmap.width
        val h = bitmap.height
        val l = floor(rect.left).toInt().coerceIn(0, w - 1)
        val t = floor(rect.top).toInt().coerceIn(0, h - 1)
        val r = ceil(rect.right).toInt().coerceIn(l + 1, w)
        val b = ceil(rect.bottom).toInt().coerceIn(t + 1, h)
        val rw = r - l
        val rh = b - t
        if (rw <= 0 || rh <= 0) return 0xFFF7F4EC.toInt()
        val px = IntArray(rw * rh)
        bitmap.getPixels(px, 0, rw, l, t, rw, rh)
        val bins = IntArray(4096)
        for (p in px) {
            val r4 = ((p shr 16) and 0xFF) shr 4
            val g4 = ((p shr 8) and 0xFF) shr 4
            val b4 = (p and 0xFF) shr 4
            bins[(r4 shl 8) or (g4 shl 4) or b4]++
        }
        var best = 0
        var bestCount = -1
        for (i in bins.indices) {
            if (bins[i] > bestCount) {
                bestCount = bins[i]
                best = i
            }
        }
        if (bestCount <= 0) return 0xFFF7F4EC.toInt()
        val br = (best shr 8) and 0xF
        val bg = (best shr 4) and 0xF
        val bb = best and 0xF
        var sr = 0L
        var sg = 0L
        var sb = 0L
        var n = 0L
        for (p in px) {
            val cr = ((p shr 16) and 0xFF) shr 4
            val cg = ((p shr 8) and 0xFF) shr 4
            val cb = (p and 0xFF) shr 4
            if (kotlin.math.abs(cr - br) <= 1 && kotlin.math.abs(cg - bg) <= 1 && kotlin.math.abs(cb - bb) <= 1) {
                sr += (p shr 16) and 0xFF
                sg += (p shr 8) and 0xFF
                sb += p and 0xFF
                n++
            }
        }
        if (n <= 0L) return 0xFFF7F4EC.toInt()
        return (0xFF shl 24) or ((sr / n).toInt() shl 16) or ((sg / n).toInt() shl 8) or (sb / n).toInt()
    }
}