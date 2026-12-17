package com.modu.reader.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipInputStream

data class Book(
    val id: String,
    val title: String,
    val dir: File,
    val pages: List<File>,
)

data class CacheStat(val files: Int, val bytes: Long)

val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp")

fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var i2 = i
            while (i2 < a.length && a[i2].isDigit()) i2++
            var j2 = j
            while (j2 < b.length && b[j2].isDigit()) j2++
            val na = a.substring(i, i2).trimStart('0')
            val nb = b.substring(j, j2).trimStart('0')
            if (na.length != nb.length) return na.length - nb.length
            val c = na.compareTo(nb)
            if (c != 0) return c
            i = i2
            j = j2
        } else {
            if (ca != cb) return ca.compareTo(cb)
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}

class BookStore(private val context: Context) {
    private val root = File(context.filesDir, "books").apply { mkdirs() }

    fun listBooks(): List<Book> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val pagesDir = File(dir, "pages")
            val pages = pagesDir.listFiles { f -> f.isFile && f.extension.lowercase() in IMAGE_EXTS }
                ?.sortedWith { a, b -> naturalCompare(a.name, b.name) }
                ?: emptyList()
            if (pages.isEmpty()) {
                null
            } else {
                val title = File(dir, "title.txt").takeIf { it.exists() }
                    ?.readText(Charsets.UTF_8)?.trim().orEmpty().ifEmpty { "未命名漫画" }
                Book(dir.name, title, dir, pages)
            }
        }.sortedByDescending { it.dir.lastModified() }
    }

    fun delete(book: Book) {
        book.dir.deleteRecursively()
    }

    /** 所有书的译文缓存（tr_*.json）占了多少。OCR 缓存不算在内，清掉识别很费时间。 */
    fun translationCacheStats(): CacheStat {
        var count = 0
        var bytes = 0L
        val dirs = root.listFiles { f -> f.isDirectory } ?: return CacheStat(0, 0)
        for (dir in dirs) {
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("tr_") && f.name.endsWith(".json") }
                ?: continue
            for (f in files) {
                count++
                bytes += f.length()
            }
        }
        return CacheStat(count, bytes)
    }

    fun clearTranslationCaches(): Int {
        var removed = 0
        val dirs = root.listFiles { f -> f.isDirectory } ?: return 0
        for (dir in dirs) {
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("tr_") && f.name.endsWith(".json") }
                ?: continue
            for (f in files) {
                if (f.delete()) removed++
            }
        }
        return removed
    }

    /** 调用方需在 IO 线程执行。返回新导入的书本数。 */
    fun import(uris: List<Uri>): Int {
        var count = 0
        val imageUris = ArrayList<Pair<Uri, String>>()
        for (uri in uris) {
            val name = displayName(uri)
            val ext = name.substringAfterLast('.', "").lowercase()
            val mime = context.contentResolver.getType(uri) ?: ""
            when {
                ext == "zip" || ext == "cbz" || mime.contains("zip") -> {
                    if (importZip(uri, name)) count++
                }
                ext in IMAGE_EXTS || mime.startsWith("image/") -> imageUris.add(uri to name)
            }
        }
        if (imageUris.isNotEmpty()) {
            val sorted = imageUris.sortedWith { a, b -> naturalCompare(a.second, b.second) }
            val dir = newBookDir()
            val pagesDir = File(dir, "pages").apply { mkdirs() }
            var ok = 0
            sorted.forEachIndexed { i, (uri, name) ->
                val ext = name.substringAfterLast('.', "").lowercase().ifEmpty { "jpg" }
                val out = File(pagesDir, "%04d.%s".format(i + 1, ext))
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        out.outputStream().use { input.copyTo(it) }
                    }
                    if (out.length() > 0) ok++ else out.delete()
                } catch (e: Exception) {
                    out.delete()
                }
            }
            if (ok > 0) {
                val base = sorted.first().second.substringBeforeLast('.')
                val title = base.replace(Regex("[-_\\s]*\\d+$"), "").trim().ifEmpty { "导入的漫画" }
                File(dir, "title.txt").writeText(title, Charsets.UTF_8)
                dir.setLastModified(System.currentTimeMillis())
                count++
            } else {
                dir.deleteRecursively()
            }
        }
        return count
    }

    private fun importZip(uri: Uri, name: String): Boolean {
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            null
        } ?: return false
        val dir = newBookDir()
        val pagesDir = File(dir, "pages").apply { mkdirs() }
        val got = ArrayList<Pair<String, File>>()
        var idx = 0
        try {
            ZipInputStream(BufferedInputStream(input)).use { zin ->
                while (true) {
                    val entry = zin.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val entryName = entry.name
                    if (entryName.startsWith("__MACOSX/") || entryName.contains("/.")) continue
                    val ext = entryName.substringAfterLast('.', "").lowercase()
                    if (ext !in IMAGE_EXTS) continue
                    val f = File(pagesDir, "raw_%05d.%s".format(idx++, ext))
                    try {
                        f.outputStream().use { zin.copyTo(it) }
                    } catch (e: Exception) {
                        f.delete()
                        continue
                    }
                    if (f.length() > 0) got.add(entryName to f) else f.delete()
                }
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            return false
        }
        if (got.isEmpty()) {
            dir.deleteRecursively()
            return false
        }
        val sorted = got.sortedWith { a, b -> naturalCompare(a.first, b.first) }
        sorted.forEachIndexed { i, (_, f) ->
            f.renameTo(File(pagesDir, "%04d.%s".format(i + 1, f.extension)))
        }
        val title = name.substringBeforeLast('.').trim().ifEmpty { "未命名漫画" }
        File(dir, "title.txt").writeText(title, Charsets.UTF_8)
        dir.setLastModified(System.currentTimeMillis())
        return true
    }

    /** 网页漫画导入：按网页里的顺序逐张下载，失败的那张跳过，其余重新编号存成一本书。 */
    suspend fun createWebBook(title: String, urls: List<String>, fetch: suspend (String, File) -> Boolean): Book? {
        val dir = newBookDir()
        val pagesDir = File(dir, "pages").apply { mkdirs() }
        val got = ArrayList<File>()
        urls.forEachIndexed { i, u ->
            val ext = guessImageExt(u)
            val f = File(pagesDir, "raw_%05d.%s".format(i, ext))
            val ok = try {
                fetch(u, f)
            } catch (e: Exception) {
                false
            }
            if (ok && f.length() > 0) got.add(f) else f.delete()
        }
        if (got.isEmpty()) {
            dir.deleteRecursively()
            return null
        }
        got.forEachIndexed { i, f ->
            f.renameTo(File(pagesDir, "%04d.%s".format(i + 1, f.extension)))
        }
        File(dir, "title.txt").writeText(title.trim().ifEmpty { "网页漫画" }.take(60), Charsets.UTF_8)
        dir.setLastModified(System.currentTimeMillis())
        return listBooks().firstOrNull { it.id == dir.name }
    }

    private fun guessImageExt(url: String): String {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext in IMAGE_EXTS && ext != "bmp") ext else "jpg"
    }

    private fun newBookDir(): File {
        while (true) {
            val id = System.currentTimeMillis().toString(36) + (10..99).random().toString(36)
            val dir = File(root, id)
            if (dir.mkdirs()) return dir
        }
    }

    private fun displayName(uri: Uri): String {
        var name: String? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Exception) {
        }
        return name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }
}