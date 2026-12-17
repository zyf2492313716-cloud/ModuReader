package com.modu.reader.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.util.Log
import com.modu.reader.App
import com.modu.reader.data.Book
import com.modu.reader.model.BlockStyle
import com.modu.reader.model.TextBlock
import com.modu.reader.ocr.PageLanguage
import com.modu.reader.translate.Glossary
import com.modu.reader.translate.TargetLang
import com.modu.reader.translate.Translator
import com.modu.reader.translate.Translators
import com.modu.reader.translate.isHardStopError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

sealed interface PageState {
    data object Idle : PageState
    data class Working(
        val label: String,
        val done: Int,
        val total: Int,
        val blocks: List<TextBlock> = emptyList(),
    ) : PageState

    /** note 给界面提示用：same_language 同语言跳过，no_text 没检到文字，no_dialogue 只有拟声词，partial 有块没翻出来。 */
    data class Ready(val blocks: List<TextBlock>, val note: String? = null) : PageState
    data class Failed(val message: String) : PageState
}

/**
 * 一页的流水线：本地 OCR（存 ocr_页码.json）→ 检测语言，中文页跳过 → 过滤拟声词艺术字 →
 * 云端翻译（整页所有对白，页内相同原文只翻一次，逐批回填界面）→ 存译文缓存。
 * OCR 和译文分开缓存，换翻译服务、译文语言或术语表只重翻不重识别。
 */
class ReaderController(private val app: App, private val book: Book) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _states = MutableStateFlow<Map<Int, PageState>>(emptyMap())
    val states: StateFlow<Map<Int, PageState>> = _states
    private val jobs = ConcurrentHashMap<Int, Job>()

    fun request(page: Int) {
        if (page !in book.pages.indices) return
        val cur = _states.value[page]
        if (cur is PageState.Ready || cur is PageState.Working) return
        if (jobs[page]?.isActive == true) return
        jobs[page] = scope.launch { runPage(page) }
    }

    /** 失败或部分失败后原地重试本页，OCR 缓存还在，只重新翻译。 */
    fun retry(page: Int) {
        if (page !in book.pages.indices) return
        jobs[page]?.cancel()
        setState(page, PageState.Working("正在重试", 0, 0))
        jobs[page] = scope.launch { runPage(page, force = true) }
    }

    /** 丢掉这一页的 OCR 和译文缓存，重新检测分块再翻一遍。 */
    fun reanalyze(page: Int) {
        if (page !in book.pages.indices) return
        jobs[page]?.cancel()
        File(book.dir, "ocr_$page.json").delete()
        book.dir.listFiles()?.filter { it.name.startsWith("tr_") && it.name.endsWith("_$page.json") }?.forEach { it.delete() }
        setState(page, PageState.Working("正在重新识别", 0, 0))
        jobs[page] = scope.launch { runPage(page, force = true) }
    }

    /** 恢复这一页所有被手动隐藏的译文格。 */
    fun clearHidden(page: Int) {
        val cur = _states.value[page] as? PageState.Ready ?: return
        if (cur.blocks.none { it.style.hidden }) return
        val updated = cur.blocks.map { b ->
            if (b.style.hidden) b.copy(style = b.style.copy(hidden = false)) else b
        }
        val ready = PageState.Ready(updated, cur.note)
        setState(page, ready)
        scope.launch {
            try {
                val translator = Translators.create(app.settings)
                val lang = app.settings.targetLang.value
                val tag = Glossary.cacheTag(Glossary.parse(app.settings.glossary.value))
                val file = translationFile(page, translator.id, lang, tag)
                withContext(Dispatchers.IO) {
                    saveTrCache(file, ready)
                    saveStyleCache(page, updated)
                }
                Log.i("ModuPerf", "page=$page edited show_all=true blocks=${updated.size}")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.i("ModuPerf", "page=$page edited show_all=true save_failed=${e.message}")
            }
        }
    }

    /** 放大卡片里手动改译文：立刻回填界面并写回当前服务的译文缓存。 */
    fun updateTranslation(page: Int, block: TextBlock, newText: String) {
        val cur = _states.value[page] as? PageState.Ready ?: return
        val clean = newText.trim()
        // 按位置和原文一起比对，避免页内重复台词只改到第一处时改错位置
        val targetIdx = cur.blocks.indexOfFirst { it.rect == block.rect && it.source == block.source }
        if (targetIdx < 0) return
        if (cur.blocks[targetIdx].translation == clean.ifEmpty { null }) return
        val updated = cur.blocks.mapIndexed { i, b ->
            if (i == targetIdx) {
                if (clean.isEmpty()) b.copy(translation = null, failed = false)
                else b.copy(translation = clean, failed = false)
            } else b
        }
        val keepNote = cur.note == "same_language" || cur.note == "no_text" || cur.note == "no_dialogue"
        val anyMissing = updated.any { it.failed || it.skipped }
        val note = when {
            keepNote -> cur.note
            anyMissing -> "partial"
            else -> null
        }
        val ready = PageState.Ready(updated, note)
        setState(page, ready)
        scope.launch {
            try {
                val translator = Translators.create(app.settings)
                val lang = app.settings.targetLang.value
                val tag = Glossary.cacheTag(Glossary.parse(app.settings.glossary.value))
                val file = translationFile(page, translator.id, lang, tag)
                withContext(Dispatchers.IO) { saveTrCache(file, ready) }
                Log.i("ModuPerf", "page=$page edited manual=true blocks=${updated.size}")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.i("ModuPerf", "page=$page edited manual=true save_failed=${e.message}")
            }
        }
    }

    /** 放大卡片里调这一格的排版：字号、字色、描边、旋转，回填界面并写回缓存。 */
    fun updateStyle(page: Int, block: TextBlock, style: BlockStyle) {
        val cur = _states.value[page] as? PageState.Ready ?: return
        val targetIdx = cur.blocks.indexOfFirst { it.rect == block.rect && it.source == block.source }
        if (targetIdx < 0) return
        if (cur.blocks[targetIdx].style == style) return
        val updated = cur.blocks.mapIndexed { i, b ->
            if (i == targetIdx) b.copy(style = style) else b
        }
        val ready = PageState.Ready(updated, cur.note)
        setState(page, ready)
        scope.launch {
            try {
                val translator = Translators.create(app.settings)
                val lang = app.settings.targetLang.value
                val tag = Glossary.cacheTag(Glossary.parse(app.settings.glossary.value))
                val file = translationFile(page, translator.id, lang, tag)
                withContext(Dispatchers.IO) {
                    saveTrCache(file, ready)
                    saveStyleCache(page, updated)
                }
                Log.i("ModuPerf", "page=$page edited style=true blocks=${updated.size}")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.i("ModuPerf", "page=$page edited style=true save_failed=${e.message}")
            }
        }
    }

    fun close() {
        scope.cancel()
    }

    private fun setState(page: Int, state: PageState) {
        _states.update { it + (page to state) }
    }

    private fun translationFile(page: Int, translatorId: String, lang: TargetLang, tag: String): File {
        val suffix = if (tag.isEmpty()) "" else "_$tag"
        return File(book.dir, "tr_${translatorId}_${lang.id}${suffix}_$page.json")
    }

    private suspend fun runPage(page: Int, force: Boolean = false) {
        val translator = Translators.create(app.settings)
        val lang = app.settings.targetLang.value
        val terms = Glossary.parse(app.settings.glossary.value)
        val tag = Glossary.cacheTag(terms)
        val ocrFile = File(book.dir, "ocr_$page.json")
        val trFile = translationFile(page, translator.id, lang, tag)
        try {
            if (!force) {
                val cachedTr = withContext(Dispatchers.IO) {
                    val hit = loadTrCache(trFile)
                    // 1.2.0 可能留下被旧预算截断的缓存，有截断块就丢掉重翻，别把旧限制带进新版
                    if (hit != null && hit.blocks.any { it.skipReason == "page_budget" }) {
                        trFile.delete()
                        null
                    } else hit
                }
                if (cachedTr != null) {
                    setState(page, cachedTr)
                    return
                }
            }

            val ocrStart = System.currentTimeMillis()
            val cachedOcr = withContext(Dispatchers.IO) { loadOcrCache(ocrFile) }
            var blocks: List<TextBlock>
            if (cachedOcr != null) {
                blocks = cachedOcr
                Log.i("ModuPerf", "page=$page ocr=cache blocks=${blocks.size}")
            } else {
                setState(page, PageState.Working("正在识别文字", 0, 0))
                blocks = withContext(Dispatchers.Default) {
                    val bmp = decodeBitmap(book.pages[page], 1800)
                    app.ocr.recognize(bmp)
                }
                withContext(Dispatchers.IO) { saveOcrCache(ocrFile, blocks) }
                Log.i("ModuPerf", "page=$page ocr=${System.currentTimeMillis() - ocrStart}ms blocks=${blocks.size}")
            }
            // 重新翻译或重试时从 OCR 结果重建，之前手动调过的排版样式从独立的样式缓存补回来
            blocks = withContext(Dispatchers.IO) { applyStyles(page, blocks) }

            // 语言检测：这一页本来就没有假名、全是汉字，当作中文书跳过，别把中文原文再翻一遍
            setState(page, PageState.Working("正在检测语言", 0, 0))
            if (blocks.isEmpty()) {
                finishWithNote(page, trFile, PageState.Ready(emptyList(), "no_text"))
                return
            }
            if (PageLanguage.isLikelyChinese(blocks)) {
                Log.i("ModuPerf", "page=$page skipped reason=same_language")
                finishWithNote(page, trFile, PageState.Ready(emptyList(), "same_language"))
                return
            }

            val artworkCount = blocks.count { it.artwork }
            if (artworkCount > 0) {
                Log.i("ModuPerf", "page=$page skipped reason=artwork_lettering count=$artworkCount")
            }

            val workIdx = blocks.indices.filter { !blocks[it].artwork && !blocks[it].skipped }
            if (workIdx.isEmpty()) {
                finishWithNote(page, trFile, PageState.Ready(blocks, "no_dialogue"))
                return
            }

            // 页内去重：同一句「……」「は？」往往出现好几次，只翻一次再回填到每一处
            val uniqueTexts = ArrayList<String>()
            val uniqueBlocks = ArrayList<MutableList<Int>>()
            val textIndex = HashMap<String, Int>()
            val blockToUnique = IntArray(blocks.size) { -1 }
            for (i in workIdx) {
                val key = blocks[i].source.trim()
                val ui = textIndex.getOrPut(key) {
                    uniqueTexts.add(key)
                    uniqueBlocks.add(ArrayList())
                    uniqueTexts.size - 1
                }
                uniqueBlocks[ui].add(i)
                blockToUnique[i] = ui
            }
            val uniqueTotal = uniqueTexts.size
            val totalBlocks = workIdx.size
            val dedup = totalBlocks - uniqueTotal

            val trStart = System.currentTimeMillis()
            val results = arrayOfNulls<String>(uniqueTotal)
            val failed = BooleanArray(uniqueTotal)
            val done = AtomicInteger(0)
            setState(page, PageState.Working("正在翻译", 0, totalBlocks))

            val tasks = packTasks(uniqueTexts, translator.maxBatch, translator.maxBatchChars)
            val nextTask = AtomicInteger(0)
            coroutineScope {
                repeat(minOf(WORKERS, tasks.size)) {
                    launch {
                        while (true) {
                            val ti = nextTask.getAndIncrement()
                            if (ti >= tasks.size) break
                            val idxs = tasks[ti]
                            val got = translateWithRetry(translator, idxs.map { uniqueTexts[it] })
                            var blocksDone = 0
                            for ((k, ui) in idxs.withIndex()) {
                                val r = got.getOrNull(k)
                                if (!r.isNullOrBlank()) results[ui] = r else failed[ui] = true
                                blocksDone += uniqueBlocks[ui].size
                            }
                            val d = done.addAndGet(blocksDone)
                            val partial = buildBlocks(blocks, blockToUnique, results, failed)
                            setState(page, PageState.Working("正在翻译 $d/$totalBlocks", d, totalBlocks, partial))
                            delay(30)
                        }
                    }
                }
            }

            val okUnique = results.count { !it.isNullOrBlank() }
            if (okUnique == 0) {
                val msg = translator.lastError ?: "翻译服务连不上，先看原文"
                setState(page, PageState.Failed(msg))
                Log.i("ModuPerf", "page=$page translate=${System.currentTimeMillis() - trStart}ms ok=0/$uniqueTotal failed=$msg lang=${lang.id}")
                return
            }
            val finalBlocks = buildBlocks(blocks, blockToUnique, results, failed)
            val anyMissing = finalBlocks.any { it.failed || it.skipped }
            val ready = PageState.Ready(finalBlocks, if (anyMissing) "partial" else null)
            setState(page, ready)
            Log.i(
                "ModuPerf",
                "page=$page translate=${System.currentTimeMillis() - trStart}ms ok=$okUnique/$uniqueTotal" +
                    " blocks=$totalBlocks dedup=$dedup artwork=$artworkCount lang=${lang.id}" +
                    " terms=${terms.size} batch=${translator.maxBatch}",
            )
            withContext(Dispatchers.IO) { saveTrCache(trFile, ready) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setState(page, PageState.Failed(e.message ?: "处理失败"))
        }
    }

    /** 一批里个别条没翻出来就只补翻那几条；额度、限流、内容受限不再立刻撞第二次。 */
    private suspend fun translateWithRetry(translator: Translator, texts: List<String>): List<String?> {
        val first = try {
            translator.translateAll(texts)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            texts.map { null }
        }
        if (first.none { it.isNullOrBlank() }) return first
        if (isHardStopError(translator.lastError)) return first
        val missing = texts.indices.filter { first[it].isNullOrBlank() }
        if (missing.isEmpty()) return first
        delay(450)
        val second = try {
            translator.translateAll(missing.map { texts[it] })
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            missing.map { null }
        }
        val out = first.toMutableList()
        for ((k, mi) in missing.withIndex()) {
            val r = second.getOrNull(k)
            if (!r.isNullOrBlank()) out[mi] = r
        }
        return out
    }

    private fun buildBlocks(
        base: List<TextBlock>,
        blockToUnique: IntArray,
        results: Array<String?>,
        failed: BooleanArray,
    ): List<TextBlock> = base.mapIndexed { j, b ->
        val ui = blockToUnique[j]
        if (ui < 0) {
            b
        } else {
            val tr = results[ui]
            when {
                !tr.isNullOrBlank() -> b.copy(translation = tr, failed = false)
                failed[ui] -> b.copy(failed = true)
                else -> b
            }
        }
    }

    private suspend fun finishWithNote(page: Int, trFile: File, ready: PageState.Ready) {
        setState(page, ready)
        withContext(Dispatchers.IO) { saveTrCache(trFile, ready) }
    }

    private fun packTasks(texts: List<String>, maxBatch: Int, maxChars: Int): List<List<Int>> {
        val idxs = texts.indices.toList()
        if (maxBatch <= 1) return idxs.map { listOf(it) }
        val out = ArrayList<List<Int>>()
        var cur = ArrayList<Int>()
        var chars = 0
        for (i in idxs) {
            val len = texts[i].length
            if (cur.isNotEmpty() && (cur.size >= maxBatch || chars + len + 1 > maxChars)) {
                out.add(cur)
                cur = ArrayList()
                chars = 0
            }
            cur.add(i)
            chars += len + 1
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    // ------------------------------------------------------------------ 缓存

    private fun writeBlock(o: JSONObject, b: TextBlock, withResult: Boolean) {
        o.put(
            "rect",
            JSONArray().put(b.rect.left.toDouble()).put(b.rect.top.toDouble()).put(b.rect.right.toDouble()).put(b.rect.bottom.toDouble()),
        )
        o.put("source", b.source)
        if (withResult) {
            b.translation?.let { o.put("translation", it) }
            o.put("failed", b.failed)
        }
        o.put("vertical", b.vertical)
        o.put("color", b.fillColor)
        if (b.artwork) o.put("artwork", true)
        if (b.skipped) o.put("skipped", true)
        b.skipReason?.let { o.put("reason", it) }
        if (b.style != BlockStyle()) o.put("style", styleJson(b.style))
    }

    private fun styleJson(s: BlockStyle): JSONObject = JSONObject().apply {
        if (s.fontScale != 1f) put("fontScale", s.fontScale.toDouble())
        s.inkColor?.let { put("inkColor", it.toLong()) }
        if (s.stroke != 0) put("stroke", s.stroke)
        if (s.rotation != 0) put("rotation", s.rotation)
        if (s.hidden) put("hidden", true)
    }

    private fun parseStyle(o: JSONObject?): BlockStyle {
        if (o == null) return BlockStyle()
        val color = if (o.has("inkColor") && !o.isNull("inkColor")) o.optLong("inkColor").toInt() else null
        return BlockStyle(
            fontScale = o.optDouble("fontScale", 1.0).toFloat().coerceIn(0.6f, 1.5f),
            inkColor = color,
            stroke = o.optInt("stroke", 0).coerceIn(0, 2),
            rotation = ((o.optInt("rotation", 0) % 360) + 360) % 360,
            hidden = o.optBoolean("hidden", false),
        )
    }

    private fun readBlock(o: JSONObject): TextBlock {
        val r = o.getJSONArray("rect")
        return TextBlock(
            rect = RectF(
                r.getDouble(0).toFloat(),
                r.getDouble(1).toFloat(),
                r.getDouble(2).toFloat(),
                r.getDouble(3).toFloat(),
            ),
            source = o.getString("source"),
            translation = o.optString("translation").takeIf { it.isNotEmpty() },
            vertical = o.optBoolean("vertical"),
            fillColor = o.optInt("color", 0xFFF7F4EC.toInt()),
            failed = o.optBoolean("failed"),
            artwork = o.optBoolean("artwork"),
            skipped = o.optBoolean("skipped"),
            skipReason = o.optString("reason").takeIf { it.isNotEmpty() && it != "null" },
            style = parseStyle(o.optJSONObject("style")),
        )
    }

    private fun readBlocks(arr: JSONArray): List<TextBlock> {
        val out = ArrayList<TextBlock>(arr.length())
        for (i in 0 until arr.length()) out.add(readBlock(arr.getJSONObject(i)))
        return out
    }

    private fun writeAtomic(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        tmp.renameTo(file)
    }

    private fun saveOcrCache(file: File, blocks: List<TextBlock>) {
        try {
            val arr = JSONArray()
            for (b in blocks) {
                val o = JSONObject()
                writeBlock(o, b, withResult = false)
                arr.put(o)
            }
            val root = JSONObject()
            root.put("layout", CACHE_LAYOUT)
            root.put("blocks", arr)
            writeAtomic(file, root.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadOcrCache(file: File): List<TextBlock>? {
        if (!file.exists()) return null
        return try {
            val text = file.readText(Charsets.UTF_8).trim()
            // 旧版是裸数组，分块算法旧，直接当没缓存重新识别
            if (text.startsWith("[")) return null
            val root = JSONObject(text)
            if (root.optInt("layout", 1) != CACHE_LAYOUT) return null
            readBlocks(root.optJSONArray("blocks") ?: JSONArray())
        } catch (e: Exception) {
            null
        }
    }

    private fun saveTrCache(file: File, state: PageState.Ready) {
        try {
            val root = JSONObject()
            root.put("layout", CACHE_LAYOUT)
            root.put("note", state.note ?: JSONObject.NULL)
            val arr = JSONArray()
            for (b in state.blocks) {
                val o = JSONObject()
                writeBlock(o, b, withResult = true)
                arr.put(o)
            }
            root.put("blocks", arr)
            writeAtomic(file, root.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadTrCache(file: File): PageState.Ready? {
        if (!file.exists()) return null
        return try {
            val text = file.readText(Charsets.UTF_8).trim()
            // 旧版译文缓存和旧分块绑定，不再沿用，交给新算法重新生成
            if (text.startsWith("[")) return null
            val root = JSONObject(text)
            if (root.optInt("layout", 1) != CACHE_LAYOUT) return null
            val note = (root.opt("note") as? String)?.takeIf { it.isNotEmpty() }
            PageState.Ready(readBlocks(root.optJSONArray("blocks") ?: JSONArray()), note)
        } catch (e: Exception) {
            null
        }
    }

    private fun styleKey(rect: RectF, source: String): String =
        "${rect.left},${rect.top},${rect.right},${rect.bottom}|$source"

    /** 样式单独存一份，换翻译服务或重试这一页时也能把手动排版找回来。 */
    private fun saveStyleCache(page: Int, blocks: List<TextBlock>) {
        try {
            val arr = JSONArray()
            for (b in blocks) {
                if (b.style == BlockStyle()) continue
                val o = JSONObject()
                val r = JSONArray()
                r.put(b.rect.left.toDouble()); r.put(b.rect.top.toDouble())
                r.put(b.rect.right.toDouble()); r.put(b.rect.bottom.toDouble())
                o.put("rect", r)
                o.put("source", b.source)
                o.put("style", styleJson(b.style))
                arr.put(o)
            }
            writeAtomic(File(book.dir, "style_$page.json"), arr.toString())
        } catch (_: Exception) {
        }
    }

    private fun applyStyles(page: Int, blocks: List<TextBlock>): List<TextBlock> {
        val file = File(book.dir, "style_$page.json")
        if (!file.exists()) return blocks
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            if (arr.length() == 0) return blocks
            val map = HashMap<String, BlockStyle>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val r = o.getJSONArray("rect")
                val rect = RectF(
                    r.getDouble(0).toFloat(), r.getDouble(1).toFloat(),
                    r.getDouble(2).toFloat(), r.getDouble(3).toFloat(),
                )
                map[styleKey(rect, o.getString("source"))] = parseStyle(o.optJSONObject("style"))
            }
            blocks.map { b ->
                val s = map[styleKey(b.rect, b.source)]
                if (s != null) b.copy(style = s) else b
            }
        } catch (e: Exception) {
            blocks
        }
    }

    companion object {
        /** 分块和遮罩算法改动时加一，旧 OCR 与译文缓存自动作废重算。 */
        private const val CACHE_LAYOUT = 2
        private const val WORKERS = 2

        fun decodeBitmap(file: File, maxSide: Int): Bitmap {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / (sample * 2) >= maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeFile(file.path, opts) ?: throw IllegalStateException("图片读取失败")
        }
    }
}