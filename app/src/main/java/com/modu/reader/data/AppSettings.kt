package com.modu.reader.data

import android.content.Context
import com.modu.reader.translate.TargetLang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("modu_prefs", Context.MODE_PRIVATE)

    private val _translateEnabled = MutableStateFlow(prefs.getBoolean("translate_enabled", false))
    val translateEnabled: StateFlow<Boolean> = _translateEnabled

    private val _zoomEnabled = MutableStateFlow(prefs.getBoolean("zoom_enabled", true))
    val zoomEnabled: StateFlow<Boolean> = _zoomEnabled

    // 旧版存的是 free / qwen，升级上来映射成新的服务 id
    private val _service = MutableStateFlow(migrateService(prefs.getString("service", null)))
    val service: StateFlow<String> = _service

    private val _targetLang = MutableStateFlow(TargetLang.byId(prefs.getString("target_lang", null)))
    val targetLang: StateFlow<TargetLang> = _targetLang

    private val _prefetchEnabled = MutableStateFlow(prefs.getBoolean("prefetch_enabled", true))
    val prefetchEnabled: StateFlow<Boolean> = _prefetchEnabled

    // 阅读时的画面压暗档位：0 原亮，1 柔和，2 暗，3 夜读
    private val _dimLevel = MutableStateFlow(prefs.getInt("dim_level", 0).coerceIn(0, 3))
    val dimLevel: StateFlow<Int> = _dimLevel

    private val _glossary = MutableStateFlow(prefs.getString("glossary", "").orEmpty())
    val glossary: StateFlow<String> = _glossary

    // 任一服务的 Key、地址、模型改动都自增，设置页拿它触发刷新
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision

    init {
        val old = prefs.getString("qwen_key", "").orEmpty()
        if (old.isNotBlank() && prefs.getString("svc_key_qwen-mt", "").isNullOrBlank()) {
            prefs.edit().putString("svc_key_qwen-mt", old).apply()
        }
    }

    private fun migrateService(raw: String?): String = when (raw) {
        null, "", "free" -> "caiyun"
        "qwen" -> "qwen-mt"
        else -> raw
    }

    fun setTranslateEnabled(value: Boolean) {
        _translateEnabled.value = value
        prefs.edit().putBoolean("translate_enabled", value).apply()
    }

    fun setZoomEnabled(value: Boolean) {
        _zoomEnabled.value = value
        prefs.edit().putBoolean("zoom_enabled", value).apply()
    }

    fun setService(value: String) {
        _service.value = value
        prefs.edit().putString("service", value).apply()
    }

    fun setTargetLang(value: TargetLang) {
        _targetLang.value = value
        prefs.edit().putString("target_lang", value.id).apply()
        _revision.value++
    }

    fun setPrefetchEnabled(value: Boolean) {
        _prefetchEnabled.value = value
        prefs.edit().putBoolean("prefetch_enabled", value).apply()
    }

    fun setDimLevel(value: Int) {
        val v = value.coerceIn(0, 3)
        _dimLevel.value = v
        prefs.edit().putInt("dim_level", v).apply()
    }

    fun setGlossary(value: String) {
        _glossary.value = value
        prefs.edit().putString("glossary", value).apply()
    }

    /** 上次读到第几页（从 0 开始）。 */
    fun progress(bookId: String): Int = prefs.getInt("progress_$bookId", 0)

    fun setProgress(bookId: String, page: Int) {
        if (prefs.getInt("progress_$bookId", 0) == page) return
        prefs.edit().putInt("progress_$bookId", page).apply()
    }

    fun key(id: String): String = prefs.getString("svc_key_$id", "").orEmpty()

    fun base(id: String): String = prefs.getString("svc_base_$id", "").orEmpty()

    fun model(id: String): String = prefs.getString("svc_model_$id", "").orEmpty()

    fun setKey(id: String, value: String) {
        prefs.edit().putString("svc_key_$id", value).apply()
        _revision.value++
    }

    fun setBase(id: String, value: String) {
        prefs.edit().putString("svc_base_$id", value).apply()
        _revision.value++
    }

    fun setModel(id: String, value: String) {
        prefs.edit().putString("svc_model_$id", value).apply()
        _revision.value++
    }
}