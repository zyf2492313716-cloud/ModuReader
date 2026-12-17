package com.modu.reader.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.modu.reader.translate.TargetLang
import java.util.Locale

/** 用系统自带的朗读引擎念本页译文，没有引擎或语言包时安静地报错，不崩。 */
class PageSpeaker(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var failed = false
    private var pendingText: String? = null
    private var pendingLang: TargetLang = TargetLang.SIMPLIFIED

    init {
        tts = runCatching { TextToSpeech(context.applicationContext, this) }.getOrNull()
        if (tts == null) failed = true
    }

    var onDone: (() -> Unit)? = null
    var onError: (() -> Unit)? = null

    override fun onInit(status: Int) {
        val engine = tts
        if (engine == null) {
            failed = true
            onError?.invoke()
            return
        }
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { onDone?.invoke() }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { onError?.invoke() }
                override fun onError(utteranceId: String?, errorCode: Int) { onError?.invoke() }
            })
            val text = pendingText
            pendingText = null
            if (text != null) speakNow(text, pendingLang)
        } else {
            failed = true
            pendingText = null
            onError?.invoke()
        }
    }

    fun speak(text: String, lang: TargetLang) {
        if (failed) {
            onError?.invoke()
            return
        }
        if (!ready) {
            pendingText = text
            pendingLang = lang
            return
        }
        speakNow(text, lang)
    }

    private fun speakNow(text: String, lang: TargetLang) {
        val engine = tts ?: return
        val locale = when (lang) {
            TargetLang.ENGLISH -> Locale.US
            TargetLang.TRADITIONAL -> Locale.TRADITIONAL_CHINESE
            else -> Locale.SIMPLIFIED_CHINESE
        }
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            failed = true
            onError?.invoke()
            return
        }
        engine.setSpeechRate(0.95f)
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
        if (result == TextToSpeech.ERROR) onError?.invoke()
    }

    fun stop() {
        pendingText = null
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        pendingText = null
        onDone = null
        onError = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }

    companion object {
        private const val UTTERANCE_ID = "modu_page"
    }
}