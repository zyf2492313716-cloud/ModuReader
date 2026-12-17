package com.modu.reader.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.FileProvider
import com.modu.reader.model.TextBlock
import java.io.File
import java.io.FileOutputStream

/** 把整页原图和译文一起画成高清 PNG，存相册或分享，全部在本机完成。 */
object PageExporter {

    fun render(bitmap: Bitmap, blocks: List<TextBlock>, measurer: TextMeasurer, density: Density): Bitmap {
        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: throw IllegalStateException("图片复制失败")
        val image = out.asImageBitmap()
        val canvas = Canvas(image)
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(out.width.toFloat(), out.height.toFloat()),
        ) {
            drawBlocks(blocks, ViewTransform(1f, 0f, 0f), measurer)
        }
        return out
    }

    fun fileName(bookTitle: String, page: Int): String {
        val clean = bookTitle.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(24).ifBlank { "墨读" }
        return "${clean}_第${page + 1}页.png"
    }

    /** 保存到系统相册；Android 10 起走 MediaStore，旧系统落到应用图片目录。 */
    fun saveToGallery(context: Context, bitmap: Bitmap, name: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/墨读")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("相册不可写")
            try {
                resolver.openOutputStream(uri)?.use { os ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)) throw IllegalStateException("图片写入失败")
                } ?: throw IllegalStateException("图片写入失败")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return "已保存到相册 Pictures/墨读"
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "墨读").apply { mkdirs() }
        val file = File(dir, name)
        FileOutputStream(file).use { os ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)) throw IllegalStateException("图片写入失败")
        }
        return "已保存到 ${file.absolutePath}"
    }

    /** 写到应用缓存目录，返回可临时授权的 content:// 地址。 */
    fun writeShareFile(context: Context, bitmap: Bitmap, name: String): Uri {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, name)
        FileOutputStream(file).use { os ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)) throw IllegalStateException("图片写入失败")
        }
        return FileProvider.getUriForFile(context, context.packageName + ".files", file)
    }

    fun openShareSheet(context: Context, uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享译图")
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}