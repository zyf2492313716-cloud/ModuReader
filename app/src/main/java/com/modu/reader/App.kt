package com.modu.reader

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import com.modu.reader.data.AppSettings
import com.modu.reader.data.BookStore
import com.modu.reader.ocr.OcrEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface Incoming {
    data class Files(val uris: List<Uri>) : Incoming
    data class Web(val url: String) : Incoming
}

private val URL_IN_TEXT = Regex("https?://[^\\s\\u3000\"'<>）】]+")

class App : Application() {
    lateinit var store: BookStore
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var ocr: OcrEngine
        private set

    private val _incoming = MutableStateFlow<Incoming?>(null)
    val incoming: StateFlow<Incoming?> = _incoming

    fun clearIncoming() {
        _incoming.value = null
    }

    override fun onCreate() {
        super.onCreate()
        store = BookStore(this)
        settings = AppSettings(this)
        ocr = OcrEngine(this)
    }

    /** 处理分享面板、「打开方式」递过来的 Intent。 */
    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                if (type.startsWith("image/")) {
                    val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    if (uri != null) _incoming.value = Incoming.Files(listOf(uri))
                } else if (type.startsWith("text/")) {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                        ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    val url = text?.let { URL_IN_TEXT.find(it)?.value }
                    if (url != null) _incoming.value = Incoming.Web(url)
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val type = intent.type.orEmpty()
                if (type.startsWith("image/") || type.contains("zip") || type.contains("cbz")) {
                    val list = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    if (!list.isNullOrEmpty()) _incoming.value = Incoming.Files(list)
                }
            }

            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme == "http" || data.scheme == "https") {
                    _incoming.value = Incoming.Web(data.toString())
                } else {
                    _incoming.value = Incoming.Files(listOf(data))
                }
            }
        }
    }
}