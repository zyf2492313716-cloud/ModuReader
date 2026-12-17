package com.modu.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.modu.reader.App
import com.modu.reader.translate.ProviderGroup
import com.modu.reader.translate.ProviderInfo
import com.modu.reader.translate.ProviderKind
import com.modu.reader.translate.Providers
import com.modu.reader.translate.TargetLang
import com.modu.reader.translate.Translators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun SettingsScreen(app: App, onBack: () -> Unit) {
    val selected by app.settings.service.collectAsState()
    val targetLang by app.settings.targetLang.collectAsState()
    // 设置项改动后 revision 自增，这里读一下让整页重组
    val revision by app.settings.revision.collectAsState()
    var glossary by remember { mutableStateOf(app.settings.glossary.value) }
    var cacheInfo by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        cacheInfo = withContext(Dispatchers.IO) {
            val st = app.store.translationCacheStats()
            st.files to st.bytes
        }
    }
    BackHandler(onBack = onBack)

    Box(Modifier.fillMaxSize().background(Paper)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onBack,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text("翻译服务", fontFamily = Serif, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink)
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .navigationBarsPadding(),
            ) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "文字识别在本机做完，换语言这一步发给下面的服务。免费接口不用 Key，哪家抽风就顺位换下一家。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = InkSoft,
                )

                Spacer(Modifier.height(22.dp))
                GroupLabel("目标语言", "译文写成哪种语言")
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    TargetLang.values().forEachIndexed { i, lang ->
                        val on = targetLang == lang
                        Box(
                            Modifier
                                .weight(1f)
                                .padding(start = if (i == 0) 0.dp else 8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (on) PaperLight else androidx.compose.ui.graphics.Color.Transparent)
                                .border(1.dp, if (on) Vermilion else Hairline, RoundedCornerShape(4.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { app.settings.setTargetLang(lang) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                lang.label,
                                fontSize = 13.5.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (on) Ink else InkSoft,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "换语言后会按新语言重新翻译，识别结果接着用，不用再等 OCR。",
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    color = InkFaint,
                )

                Spacer(Modifier.height(24.dp))
                GroupLabel("术语表", "统一人名、地名和招式名")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = glossary,
                    onValueChange = {
                        val next = it.take(4000)
                        glossary = next
                        app.settings.setGlossary(next)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp, max = 220.dp),
                    placeholder = {
                        Text(
                            "每行一条，用等号隔开\nルフィ=路飞\nゾロ=索隆",
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = InkFaint,
                        )
                    },
                    textStyle = TextStyle(fontSize = 13.5.sp, color = Ink, lineHeight = 21.sp),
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
                Spacer(Modifier.height(8.dp))
                Text(
                    "通义千问 MT 和大模型接口会按术语表用词，等号或箭头都行，# 开头的行当注释。改完术语表，旧译文会按新术语重翻。",
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    color = InkFaint,
                )

                Spacer(Modifier.height(24.dp))

                GroupLabel("免费接口", "不用注册，直接可用")
                Spacer(Modifier.height(2.dp))
                val freeList = Providers.all.filter { it.group == ProviderGroup.FREE }
                freeList.forEachIndexed { i, info ->
                    ProviderRow(
                        info = info,
                        selected = selected == info.id,
                        onSelect = { app.settings.setService(info.id) },
                    )
                    AnimatedVisibility(visible = selected == info.id) {
                        ProviderConfig(app = app, info = info, revision = revision)
                    }
                    if (i < freeList.lastIndex) HorizontalDivider(color = Hairline, thickness = 1.dp)
                }

                Spacer(Modifier.height(28.dp))
                GroupLabel("自己的接口", "填自己的 Key，译文更稳")
                Spacer(Modifier.height(2.dp))
                val keyList = Providers.all.filter { it.group == ProviderGroup.KEY }
                keyList.forEachIndexed { i, info ->
                    ProviderRow(
                        info = info,
                        selected = selected == info.id,
                        onSelect = {
                            if (app.settings.base(info.id).isBlank() && info.defaultBase.isNotBlank()) {
                                app.settings.setBase(info.id, info.defaultBase)
                            }
                            if (app.settings.model(info.id).isBlank() && info.defaultModel.isNotBlank()) {
                                app.settings.setModel(info.id, info.defaultModel)
                            }
                            app.settings.setService(info.id)
                        },
                    )
                    AnimatedVisibility(visible = selected == info.id) {
                        ProviderConfig(app = app, info = info, revision = revision)
                    }
                    if (i < keyList.lastIndex) HorizontalDivider(color = Hairline, thickness = 1.dp)
                }

                Spacer(Modifier.height(24.dp))
                GroupLabel("缓存", "识别结果和译文分开存")
                Spacer(Modifier.height(10.dp))
                val info = cacheInfo
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                info == null -> "正在统计…"
                                info.first == 0 -> "还没有译文缓存"
                                else -> "译文缓存 ${info.first} 个文件，共 ${formatBytes(info.second)}"
                            },
                            fontSize = 13.5.sp,
                            color = Ink,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "清理只删译文，识别结果还在，下次打开会重新翻译。",
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            color = InkFaint,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    val canClear = !clearing && info != null && info.first > 0
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .border(1.dp, if (canClear) Ink else Hairline, RoundedCornerShape(3.dp))
                            .clickable(enabled = canClear) {
                                if (!canClear) return@clickable
                                clearing = true
                                scope.launch {
                                    cacheInfo = withContext(Dispatchers.IO) {
                                        app.store.clearTranslationCaches()
                                        val st = app.store.translationCacheStats()
                                        st.files to st.bytes
                                    }
                                    clearing = false
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            if (clearing) "正在清理…" else "清译文缓存",
                            fontSize = 12.5.sp,
                            color = if (canClear) Ink else InkFaint,
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
                Text(
                    "Key 只存在这台手机里。免费接口被限流时会自动换下一家，译文质量各有差别，翻得顺不顺可以点「试一句」比一比。",
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    color = InkFaint,
                )
                Spacer(Modifier.height(36.dp))
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
}

@Composable
private fun GroupLabel(title: String, sub: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(Vermilion))
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = 1.sp)
        Spacer(Modifier.width(10.dp))
        Text(sub, fontSize = 11.sp, color = InkFaint)
    }
}

@Composable
private fun ProviderRow(info: ProviderInfo, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onSelect,
            )
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Canvas(Modifier.padding(top = 3.dp).size(18.dp)) {
            val r = size.minDimension / 2f
            drawCircle(
                color = if (selected) Vermilion else InkFaint,
                radius = r - 0.8.dp.toPx(),
                style = Stroke(1.3.dp.toPx()),
            )
            if (selected) drawCircle(color = Vermilion, radius = r * 0.44f)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                info.name,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = Ink,
            )
            Spacer(Modifier.height(3.dp))
            Text(info.note, fontSize = 12.sp, lineHeight = 17.sp, color = InkSoft)
        }
    }
}

@Composable
private fun ProviderConfig(app: App, info: ProviderInfo, revision: Int) {
    val scope = rememberCoroutineScope()
    var key by remember(info.id) { mutableStateOf(app.settings.key(info.id)) }
    var base by remember(info.id) {
        mutableStateOf(app.settings.base(info.id).ifBlank { info.defaultBase })
    }
    var model by remember(info.id) {
        mutableStateOf(app.settings.model(info.id).ifBlank { info.defaultModel })
    }
    var showKey by remember(info.id) { mutableStateOf(false) }
    var testing by remember(info.id) { mutableStateOf(false) }
    var result by remember(info.id) { mutableStateOf<String?>(null) }
    var resultOk by remember(info.id) { mutableStateOf(false) }

    val hasModel = info.kind in setOf(
        ProviderKind.QWEN_MT, ProviderKind.OPENAI_CHAT, ProviderKind.GEMINI, ProviderKind.CLAUDE,
    )
    val hasBase = info.group == ProviderGroup.KEY
    val hasKey = info.group == ProviderGroup.KEY

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 30.dp, bottom = 12.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(PaperLight)
            .border(1.dp, Hairline, RoundedCornerShape(4.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (hasModel) {
            FieldLabel("模型")
            SettingField(
                value = model,
                onValue = {
                    model = it
                    app.settings.setModel(info.id, it)
                },
                placeholder = info.defaultModel.ifBlank { "模型名" },
            )
            Spacer(Modifier.height(10.dp))
        }
        if (hasBase) {
            FieldLabel("接口地址")
            SettingField(
                value = base,
                onValue = {
                    base = it
                    app.settings.setBase(info.id, it)
                },
                placeholder = "https://…",
                keyboardType = KeyboardType.Uri,
            )
            Spacer(Modifier.height(10.dp))
        }
        if (hasKey) {
            FieldLabel(
                "Key",
                trailing = if (showKey) "隐藏" else "显示",
                onTrailing = { showKey = !showKey },
            )
            SettingField(
                value = key,
                onValue = {
                    key = it
                    app.settings.setKey(info.id, it)
                },
                placeholder = info.keyHint,
                masked = !showKey,
            )
            Spacer(Modifier.height(12.dp))
        } else {
            Spacer(Modifier.height(2.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .border(1.dp, if (testing) InkFaint else Ink, RoundedCornerShape(3.dp))
                    .clickable(enabled = !testing) {
                        if (testing) return@clickable
                        if (hasKey) app.settings.setKey(info.id, key.trim())
                        if (hasBase) app.settings.setBase(info.id, base.trim())
                        if (hasModel) app.settings.setModel(info.id, model.trim())
                        testing = true
                        result = null
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching { Translators.test(info.id, app.settings) }
                            }
                            testing = false
                            resultOk = r.isSuccess
                            result = r.fold(
                                onSuccess = { "译成：$it" },
                                onFailure = { "没通：${it.message?.take(40) ?: "未知原因"}" },
                            )
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 7.dp),
            ) {
                Text(if (testing) "正在试…" else "试一句", fontSize = 13.sp, color = if (testing) InkFaint else Ink)
            }
            Spacer(Modifier.width(12.dp))
            result?.let {
                Text(
                    it,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = if (resultOk) InkSoft else Vermilion,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun FieldLabel(text: String, trailing: String? = null, onTrailing: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(text, fontSize = 11.sp, color = InkFaint, letterSpacing = 1.sp)
        if (trailing != null && onTrailing != null) {
            Spacer(Modifier.weight(1f))
            Text(
                trailing,
                fontSize = 11.sp,
                color = InkSoft,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onTrailing,
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SettingField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    masked: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, color = InkFaint, fontSize = 13.sp) },
        textStyle = TextStyle(fontSize = 13.5.sp, color = Ink),
        singleLine = true,
        shape = RoundedCornerShape(4.dp),
        visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions.Default.copy(keyboardType = if (masked) KeyboardType.Password else keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Ink,
            unfocusedBorderColor = Hairline,
            cursorColor = Vermilion,
            focusedContainerColor = Paper,
            unfocusedContainerColor = Paper,
            focusedTextColor = Ink,
            unfocusedTextColor = Ink,
        ),
    )
}