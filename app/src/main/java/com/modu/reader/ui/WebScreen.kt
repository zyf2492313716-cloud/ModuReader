package com.modu.reader.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.modu.reader.App
import com.modu.reader.data.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class WebImage(val url: String, val w: Int, val h: Int)

private class WebViewRef {
    var view: WebView? = null
}

private const val WEB_UA =
    "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

/** 在网页里找漫画图：跳过小图标，lazy-load 的 data-src 也认，重复地址只留一张，按 DOM 顺序返回。 */
private val SCAN_JS = """
(function(){
  try{
    var out=[], seen={};
    var imgs=document.querySelectorAll('img');
    for(var i=0;i<imgs.length;i++){
      var img=imgs[i];
      var src=img.currentSrc||img.src||'';
      if(!src||src.indexOf('data:')===0){
        src=img.getAttribute('data-src')||img.getAttribute('data-original')||img.getAttribute('data-lazy-src')||img.getAttribute('data-url')||img.getAttribute('data-echo')||'';
      }
      if(!src) continue;
      try{ src=new URL(src, location.href).href; }catch(e){ continue; }
      if(src.indexOf('http')!==0) continue;
      var r=img.getBoundingClientRect();
      var nw=img.naturalWidth||Math.round(r.width), nh=img.naturalHeight||Math.round(r.height);
      var dw=Math.round(r.width), dh=Math.round(r.height);
      if(nw<160||nh<160) continue;
      if(dw<48||dh<48) continue;
      if(seen[src]) continue;
      seen[src]=1;
      out.push({src:src,w:nw,h:nh});
    }
    window.ModuBridge.onImages(JSON.stringify(out));
  }catch(e){ window.ModuBridge.onImages('[]'); }
})();
""".trimIndent()

private fun parseWebImages(json: String): List<WebImage> {
    return try {
        val arr = JSONArray(json)
        val out = ArrayList<WebImage>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val src = o.optString("src")
            if (src.startsWith("http")) out.add(WebImage(src, o.optInt("w"), o.optInt("h")))
        }
        out
    } catch (e: Exception) {
        emptyList()
    }
}

private fun clipboardText(context: Context): String? {
    return try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        clip.getItemAt(0).coerceToText(context)?.toString()
    } catch (e: Exception) {
        null
    }
}

private val URL_RE = Regex("https?://[^\\s\\u3000\"'<>）】]+")

private fun extractUrl(text: String?): String? = text?.let { URL_RE.find(it)?.value }

private fun normalizeUrl(raw: String): String? {
    val t = raw.trim()
    if (t.isEmpty()) return null
    val withScheme = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    return try {
        val u = Uri.parse(withScheme)
        if (u.host.isNullOrBlank()) null else withScheme
    } catch (e: Exception) {
        null
    }
}

/** 网页图片下载：带上 Referer、UA 和 WebView 里的 Cookie，防一些站的防盗链。 */
object WebFetcher {
    private fun open(url: String, referer: String): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", WEB_UA)
            if (referer.isNotBlank()) setRequestProperty("Referer", referer)
            setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        }
        val cookie = try {
            CookieManager.getInstance().getCookie(url)
        } catch (e: Exception) {
            null
        }
        if (!cookie.isNullOrBlank()) conn.setRequestProperty("Cookie", cookie)
        return conn
    }

    suspend fun loadThumb(url: String, referer: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val conn = open(url, referer)
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val bytes = conn.inputStream.use { it.readBytes() }
                decodeSampled(bytes, 360)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun save(url: String, referer: String, out: File): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = open(url, referer)
            try {
                if (conn.responseCode !in 200..299) return@withContext false
                val type = conn.contentType.orEmpty()
                if (type.startsWith("text/") || type.contains("json")) return@withContext false
                conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                out.length() > 512
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun decodeSampled(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxDim <= 0) return null
        var sample = 1
        while (maxDim / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebScreen(
    app: App,
    initialUrl: String,
    onBack: () -> Unit,
    onOpenBook: (Book) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember { WebViewRef() }
    val thumbs = remember { ConcurrentHashMap<String, Bitmap>() }
    val main = remember { Handler(Looper.getMainLooper()) }

    var urlText by remember { mutableStateOf(initialUrl) }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var scanned by remember { mutableStateOf<List<WebImage>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scanHint by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf("") }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun onImages(json: String) {
                val list = parseWebImages(json)
                main.post {
                    scanning = false
                    scanned = list
                    if (list.isEmpty()) scanHint = "这一页没找到合适的图片，往下滚一滚再扫"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (initialUrl.isBlank()) {
            val clip = clipboardText(context)
            extractUrl(clip)?.let { urlText = it }
        }
    }

    LaunchedEffect(scanHint) {
        val h = scanHint ?: return@LaunchedEffect
        delay(3500)
        if (scanHint == h) scanHint = null
    }

    fun loadUrl(raw: String) {
        val u = normalizeUrl(raw) ?: run {
            scanHint = "地址看不太对，检查一下再打开"
            return
        }
        urlText = u
        currentUrl = u
        scanHint = null
        holder.view?.loadUrl(u)
    }

    fun doScan() {
        val wv = holder.view
        if (wv == null) {
            scanHint = "网页还没打开"
            return
        }
        if (scanning) return
        scanning = true
        scanHint = null
        wv.evaluateJavascript(SCAN_JS, null)
    }

    fun importImages(images: List<WebImage>) {
        if (importing || images.isEmpty()) return
        importing = true
        var done = 0
        importProgress = "正在保存 0/${images.size}"
        scope.launch {
            val title = pageTitle.ifBlank { Uri.parse(currentUrl).host ?: "网页漫画" }
                .replace(Regex("[\\r\\n\\t]"), " ").trim().take(40)
            val referer = currentUrl
            val book = withContext(Dispatchers.IO) {
                app.store.createWebBook(title, images.map { it.url }) { url, file ->
                    val ok = WebFetcher.save(url, referer, file)
                    done++
                    importProgress = "正在保存 $done/${images.size}"
                    ok
                }
            }
            importing = false
            if (book != null) {
                app.settings.setTranslateEnabled(true)
                onOpenBook(book)
            } else {
                scanHint = "图片都没下载下来，可能是站点拦了外链"
            }
        }
    }

    BackHandler {
        val wv = holder.view
        if (scanned != null) {
            scanned = null
        } else if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    Box(Modifier.fillMaxSize().background(Paper)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().background(Paper).padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Ink)
                }
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("粘贴漫画网页地址", color = InkFaint, fontSize = 13.sp) },
                    textStyle = TextStyle(fontSize = 13.sp, color = Ink),
                    singleLine = true,
                    shape = RoundedCornerShape(4.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Ink,
                        unfocusedBorderColor = Hairline,
                        cursorColor = Vermilion,
                        focusedContainerColor = PaperLight,
                        unfocusedContainerColor = PaperLight,
                        focusedTextColor = Ink,
                        unfocusedTextColor = Ink,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "打开",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (urlText.isBlank()) InkFaint else Vermilion,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = urlText.isNotBlank(),
                        ) { loadUrl(urlText) }
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                )
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(PaperDim)) {
                if (progress in 1..99) {
                    Box(Modifier.fillMaxWidth(progress / 100f).height(2.dp).background(Vermilion))
                }
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // 软件层渲染：模拟器和部分国产 ROM 上硬件层会把白底盖到整个窗口
                        setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        addJavascriptInterface(bridge, "ModuBridge")
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank() && url.startsWith("http")) {
                                    currentUrl = url
                                    urlText = url
                                }
                                pageTitle = view?.title.orEmpty()
                                progress = 100
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame == true) {
                                    scanHint = "网页打不开：${error?.description ?: "网络错误"}"
                                }
                            }
                        }
                        holder.view = this
                        if (initialUrl.isNotBlank()) loadUrl(initialUrl)
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }

        // 底部：扫描本页图片
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xE62A2723))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { doScan() }
                .padding(horizontal = 18.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (scanning) {
                CircularProgressIndicator(Modifier.size(12.dp), color = PaperLight, strokeWidth = 1.6.dp)
                Spacer(Modifier.width(9.dp))
            }
            Text(
                if (scanning) "正在找这一页的图…" else "扫描本页图片",
                color = PaperLight,
                fontSize = 13.sp,
                letterSpacing = 1.sp,
            )
        }

        var hint by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(scanHint) { hint = scanHint }
        AnimatedVisibility(
            visible = hint != null && !scanning,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 66.dp),
        ) {
            hint?.let { StatusPill(it, spinner = false) }
        }

        if (importing) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFF282521))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = PaperLight, strokeWidth = 1.6.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(importProgress, color = PaperLight, fontSize = 13.sp, letterSpacing = 1.sp)
                }
            }
        }
    }

    val images = scanned
    if (images != null) {
        ModalBottomSheet(
            onDismissRequest = { scanned = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = PaperLight,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            tonalElevation = 0.dp,
            scrimColor = Color(0x99000000),
            dragHandle = {
                Box(
                    Modifier
                        .padding(top = 10.dp, bottom = 4.dp)
                        .size(width = 34.dp, height = 4.dp)
                        .background(Hairline, RoundedCornerShape(2.dp))
                )
            },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 22.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (images.isEmpty()) "没找到图片" else "这一页找到 ${images.size} 张图",
                        fontFamily = Serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "重新扫描",
                        fontSize = 13.sp,
                        color = InkSoft,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                scanned = null
                                doScan()
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "点一张只导入那一张；整页导入会按顺序存成一本书，直接进阅读器开翻。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = InkSoft,
                )
                Spacer(Modifier.height(14.dp))
                if (images.isNotEmpty()) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(images) { idx, img ->
                            WebThumb(
                                idx = idx,
                                img = img,
                                referer = currentUrl,
                                cache = thumbs,
                                onClick = {
                                    scanned = null
                                    importImages(listOf(img))
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Ink)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                scanned = null
                                importImages(images)
                            }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "整页导入并翻译",
                            color = PaperLight,
                            fontSize = 15.sp,
                            letterSpacing = 1.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WebThumb(
    idx: Int,
    img: WebImage,
    referer: String,
    cache: ConcurrentHashMap<String, Bitmap>,
    onClick: () -> Unit,
) {
    var bmp by remember(img.url) { mutableStateOf<Bitmap?>(cache[img.url]) }
    LaunchedEffect(img.url) {
        if (bmp == null) {
            val loaded = WebFetcher.loadThumb(img.url, referer)
            if (loaded != null) {
                cache[img.url] = loaded
                bmp = loaded
            }
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(0.74f)
            .clip(RoundedCornerShape(4.dp))
            .background(PaperDim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp)
                .background(Color(0xAA000000), RoundedCornerShape(2.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            Text("${idx + 1}", fontSize = 10.sp, color = Color.White)
        }
    }
}