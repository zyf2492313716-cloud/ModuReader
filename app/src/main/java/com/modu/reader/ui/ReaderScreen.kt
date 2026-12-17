package com.modu.reader.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.RectF
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import com.modu.reader.App
import com.modu.reader.data.Book
import com.modu.reader.model.BlockStyle
import com.modu.reader.model.TextBlock
import com.modu.reader.reader.PageState
import com.modu.reader.reader.ReaderController
import com.modu.reader.translate.TargetLang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(app: App, book: Book, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val translateOn by app.settings.translateEnabled.collectAsState()
    val serviceId by app.settings.service.collectAsState()
    val zoomOn by app.settings.zoomEnabled.collectAsState()
    val targetLang by app.settings.targetLang.collectAsState()
    val prefetchOn by app.settings.prefetchEnabled.collectAsState()
    val dimLevel by app.settings.dimLevel.collectAsState()
    val controller = remember(book.id, targetLang) { ReaderController(app, book) }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    val states by controller.states.collectAsState()
    val startPage = remember(book.id) {
        app.settings.progress(book.id).coerceIn(0, (book.pages.size - 1).coerceAtLeast(0))
    }
    val pagerState = rememberPagerState(initialPage = startPage, pageCount = { book.pages.size })
    var controlsVisible by remember { mutableStateOf(true) }
    var showSheet by remember { mutableStateOf(false) }
    var zoomBlock by remember { mutableStateOf<TextBlock?>(null) }
    val context = LocalContext.current
    val pageDensity = LocalDensity.current
    val exportMeasurer = rememberTextMeasurer()
    val speaker = remember { PageSpeaker(context) }
    var speaking by remember { mutableStateOf(false) }
    var tipHint by remember { mutableStateOf<String?>(null) }
    DisposableEffect(speaker) {
        speaker.onDone = { speaking = false }
        speaker.onError = {
            speaking = false
            tipHint = "这台设备没有可用的朗读引擎"
        }
        onDispose { speaker.shutdown() }
    }

    val page = pagerState.currentPage
    val pageState = states[page] ?: PageState.Idle
    LaunchedEffect(page) { app.settings.setProgress(book.id, page) }
    LaunchedEffect(page, translateOn) {
        if (speaking) {
            speaker.stop()
            speaking = false
        }
    }
    LaunchedEffect(tipHint) {
        if (tipHint != null) {
            delay(2800)
            tipHint = null
        }
    }
    fun toggleRead() {
        if (speaking) {
            speaker.stop()
            speaking = false
            return
        }
        val blocks = when (val st = pageState) {
            is PageState.Ready -> st.blocks
            is PageState.Working -> st.blocks
            else -> emptyList()
        }
        val text = blocks
            .filter { it.translation?.isNotBlank() == true && !it.style.hidden }
            .sortedWith(compareBy<TextBlock>({ it.rect.top }, { -it.rect.right }))
            .mapNotNull { it.translation?.trim() }
            .joinToString("。")
        if (text.isBlank()) {
            tipHint = "这一页还没有可朗读的译文"
            return
        }
        speaking = true
        speaker.speak(text, targetLang)
    }

    // 当前页和前后页的位图，翻页时不至于白屏
    val bitmaps = remember(book.id) { mutableStateMapOf<Int, Bitmap>() }
    LaunchedEffect(page) {
        withContext(Dispatchers.IO) {
            val want = listOf(page, page + 1, page - 1, page + 2).filter { it in book.pages.indices }
            for (i in want) {
                if (bitmaps[i] == null) {
                    runCatching { ReaderController.decodeBitmap(book.pages[i], 1800) }.getOrNull()?.let { bitmaps[i] = it }
                }
            }
            val keep = (page - 1..page + 2).toSet()
            bitmaps.keys.filter { it !in keep }.forEach { bitmaps.remove(it) }
        }
    }

    // 打开开关就处理当前页；当前页好了并且开了自动预翻，就顺手准备下一页
    LaunchedEffect(page, translateOn, targetLang) {
        if (translateOn) controller.request(page)
    }
    LaunchedEffect(page, translateOn, targetLang, pageState, prefetchOn) {
        if (translateOn && prefetchOn && pageState is PageState.Ready && page + 1 < book.pages.size) {
            controller.request(page + 1)
        }
    }

    fun exportTranslatedPage(share: Boolean) {
        val blocks = when (val st = pageState) {
            is PageState.Ready -> st.blocks
            is PageState.Working -> st.blocks
            else -> emptyList()
        }.filter { it.translation?.isNotBlank() == true && !it.style.hidden }
        val bmp = bitmaps[page]
        if (bmp == null || blocks.isEmpty()) {
            tipHint = "这一页还没有可导出的译文"
            return
        }
        tipHint = "正在导出译图"
        scope.launch {
            try {
                val out = PageExporter.render(bmp, blocks, exportMeasurer, pageDensity)
                val name = PageExporter.fileName(book.title, page)
                if (share) {
                    val uri = withContext(Dispatchers.IO) { PageExporter.writeShareFile(context, out, name) }
                    PageExporter.openShareSheet(context, uri)
                    tipHint = "已生成译图，选择应用分享"
                } else {
                    tipHint = withContext(Dispatchers.IO) { PageExporter.saveToGallery(context, out, name) }
                }
            } catch (e: Exception) {
                tipHint = "导出失败：${e.message ?: "未知原因"}"
            }
        }
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        ctl?.isAppearanceLightStatusBars = false
        ctl?.isAppearanceLightNavigationBars = false
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            ctl?.isAppearanceLightStatusBars = true
            ctl?.isAppearanceLightNavigationBars = true
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    BackHandler { if (zoomBlock != null) zoomBlock = null else onBack() }

    Box(Modifier.fillMaxSize().background(ReaderBg)) {
        HorizontalPager(
            state = pagerState,
            reverseLayout = true,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
        ) { idx ->
            val bmp = bitmaps[idx]
            if (bmp != null) {
                PageView(
                    bitmap = bmp,
                    state = if (translateOn) states[idx] else null,
                    zoomOn = zoomOn,
                    onZoom = { zoomBlock = it },
                    onZone = { zone ->
                        if (zone == 0) {
                            controlsVisible = !controlsVisible
                        } else {
                            val target = pagerState.currentPage + if (zone > 0) 1 else -1
                            if (target in book.pages.indices) {
                                scope.launch { pagerState.animateScrollToPage(target) }
                            }
                        }
                    },
                )
            } else {
                Box(Modifier.fillMaxSize())
            }
        }

        // 画面压暗只盖在漫画页上，不挡触摸，也不压暗上下栏
        if (dimLevel > 0) {
            val dimAlpha = when (dimLevel) {
                1 -> 0.16f
                2 -> 0.30f
                else -> 0.46f
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dimAlpha)))
        }

        // 顶栏
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC0E0D0C))
                    .statusBarsPadding()
                    .height(52.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = PaperLight)
                }
                Text(
                    book.title,
                    color = PaperLight,
                    fontSize = 15.sp,
                    fontFamily = Serif,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${page + 1} / ${book.pages.size}",
                    color = PaperLight.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
        }

        // 底栏：左边版式，右边中文开关
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC0E0D0C))
                    .navigationBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "版式",
                    color = PaperLight,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showSheet = true }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                )
                Spacer(Modifier.width(22.dp))
                Text(
                    if (speaking) "停止" else "朗读",
                    color = if (speaking) Color(0xFFF0B0A0) else PaperLight,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { toggleRead() }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .border(
                            1.dp,
                            if (translateOn) Vermilion else PaperLight.copy(alpha = 0.35f),
                            RoundedCornerShape(4.dp),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { app.settings.setTranslateEnabled(!translateOn) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .background(if (translateOn) Vermilion else PaperLight.copy(alpha = 0.4f), CircleShape)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        when {
                            !translateOn -> "原文"
                            targetLang == TargetLang.ENGLISH -> "英文"
                            targetLang == TargetLang.TRADITIONAL -> "繁體"
                            else -> "中文"
                        },
                        color = PaperLight,
                        fontSize = 13.sp,
                        letterSpacing = 1.sp,
                    )
                }
            }
        }

        // 处理中的状态条
        val working = pageState as? PageState.Working
        AnimatedVisibility(
            visible = translateOn && working != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp),
        ) {
            if (working != null) StatusPill(working.label, spinner = true)
        }

        // 短暂提示：同语言跳过 / 没识别到文字 / 只有拟声词
        var hint by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(pageState, translateOn, targetLang) {
            hint = when {
                !translateOn -> null
                pageState is PageState.Ready && pageState.note == "same_language" -> "这一页看起来已经是中文，已跳过"
                pageState is PageState.Ready && pageState.blocks.isEmpty() -> "这一页没有找到日文对白"
                pageState is PageState.Ready && pageState.note == "no_dialogue" -> "这一页只有拟声词，已保留原文"
                else -> null
            }
            if (hint != null) {
                delay(3200)
                hint = null
            }
        }
        AnimatedVisibility(
            visible = translateOn && hint != null && working == null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp),
        ) {
            hint?.let { StatusPill(it, spinner = false) }
        }

        AnimatedVisibility(
            visible = tipHint != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 112.dp),
        ) {
            tipHint?.let { StatusPill(it, spinner = false) }
        }

        // 失败或部分失败常驻一条提示，带重试按钮，不再三秒后自己消失
        val retryText = when {
            !translateOn || working != null -> null
            pageState is PageState.Failed -> pageState.message
            pageState is PageState.Ready && pageState.note == "partial" -> "部分文字未能翻译，已保留原文"
            else -> null
        }
        AnimatedVisibility(
            visible = retryText != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp),
        ) {
            retryText?.let {
                StatusPill(it, spinner = false, action = "重试", onAction = { controller.retry(page) })
            }
        }

        // 对话放大：整屏盖在阅读器上，把气泡放大成一张卡片，不另开窗口
        val target = zoomBlock
        if (target != null) {
            ZoomOverlay(
                block = target,
                textMeasurer = rememberTextMeasurer(),
                onDismiss = { zoomBlock = null },
                onSave = { newText ->
                    controller.updateTranslation(page, target, newText)
                    zoomBlock = target.copy(translation = newText.trim(), failed = false)
                },
                onStyle = { newStyle ->
                    controller.updateStyle(page, target, newStyle)
                    zoomBlock = target.copy(style = newStyle)
                },
                onNotice = { tipHint = it },
            )
        }
    }

    if (showSheet) {
        val sheetBlocks = when (val st = pageState) {
            is PageState.Ready -> st.blocks
            is PageState.Working -> st.blocks
            else -> emptyList()
        }
        val hiddenCount = sheetBlocks.count { it.style.hidden }
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 26.dp)
            ) {
                Text("版式", fontFamily = Serif, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(18.dp))
                Text("阅读辅助", fontSize = 12.sp, color = InkFaint, letterSpacing = 2.sp)
                Spacer(Modifier.height(4.dp))
                ToggleRow(
                    title = "漫画翻译",
                    sub = "识别日文，把中文放回气泡里",
                    checked = translateOn,
                    onChange = { app.settings.setTranslateEnabled(it) },
                )
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                ToggleRow(
                    title = "对话放大",
                    sub = "轻点气泡，放大看译文，还能随手改译文",
                    checked = zoomOn,
                    onChange = { app.settings.setZoomEnabled(it) },
                )
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                ToggleRow(
                    title = "自动预翻下一页",
                    sub = "这一页翻完，后台提前把下一页也处理了",
                    checked = prefetchOn,
                    onChange = { app.settings.setPrefetchEnabled(it) },
                )
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                Spacer(Modifier.height(14.dp))
                Text("画面", fontSize = 12.sp, color = InkFaint, letterSpacing = 2.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "原亮", 1 to "柔和", 2 to "暗", 3 to "夜读").forEach { (value, label) ->
                        StyleChip(label, dimLevel == value) { app.settings.setDimLevel(value) }
                    }
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                Spacer(Modifier.height(14.dp))
                Text("当前页", fontSize = 12.sp, color = InkFaint, letterSpacing = 2.sp)
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetAction("保存译图") {
                        showSheet = false
                        exportTranslatedPage(share = false)
                    }
                    SheetAction("分享译图") {
                        showSheet = false
                        exportTranslatedPage(share = true)
                    }
                    SheetAction("重新识别") {
                        showSheet = false
                        controller.reanalyze(page)
                    }
                }
                if (hiddenCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    SheetAction("恢复隐藏的 $hiddenCount 格") {
                        showSheet = false
                        controller.clearHidden(page)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "译图按整页原图加译文导成 PNG；重新识别会丢掉这一页的手工改译文。",
                    fontSize = 11.sp,
                    color = InkFaint,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                Spacer(Modifier.height(14.dp))
                Text(
                    "文字识别在本机完成，只有识别出来的文字会发给翻译服务，当前用的是「${com.modu.reader.translate.Providers.byId(serviceId)?.name ?: "免费接口"}」。",
                    fontSize = 12.sp,
                    color = InkFaint,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun PageView(
    bitmap: Bitmap,
    state: PageState?,
    zoomOn: Boolean,
    onZoom: (TextBlock) -> Unit,
    onZone: (Int) -> Unit,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val textMeasurer = rememberTextMeasurer()
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    Box(Modifier.fillMaxSize()) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center,
        )
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(state, zoomOn, canvasSize) {
                    detectTapGestures { pos ->
                        if (canvasSize.width == 0 || canvasSize.height == 0) return@detectTapGestures
                        val t = ViewTransform.of(bitmap.width, bitmap.height, canvasSize.width.toFloat(), canvasSize.height.toFloat())
                        val blocks = when (state) {
                            is PageState.Ready -> state.blocks
                            is PageState.Working -> state.blocks
                            else -> emptyList()
                        }
                        val hit = blocks.firstOrNull { it.translation != null && !it.style.hidden && t.contains(it.rect, pos) }
                        if (hit != null && zoomOn) {
                            onZoom(hit)
                        } else {
                            val fx = pos.x / canvasSize.width
                            when {
                                fx < 0.28f -> onZone(1)   // 左侧轻点，往后翻
                                fx > 0.72f -> onZone(-1)  // 右侧轻点，往前翻
                                else -> onZone(0)
                            }
                        }
                    }
                }
        ) {
            val blocks = when (state) {
                is PageState.Ready -> state.blocks
                is PageState.Working -> state.blocks
                else -> emptyList()
            }
            if (blocks.any { it.translation != null }) {
                val t = ViewTransform.of(bitmap.width, bitmap.height, size.width, size.height)
                drawBlocks(blocks, t, textMeasurer)
            }
        }
    }
}

@Composable
internal fun StatusPill(
    text: String,
    spinner: Boolean,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xE62A2723))
            .padding(start = 14.dp, end = if (action != null) 8.dp else 14.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (spinner) {
            CircularProgressIndicator(Modifier.size(12.dp), color = PaperLight, strokeWidth = 1.6.dp)
            Spacer(Modifier.width(9.dp))
        }
        Text(text, color = PaperLight, fontSize = 12.sp, letterSpacing = 0.5.sp)
        if (action != null && onAction != null) {
            Box(
                Modifier
                    .padding(start = 12.dp, end = 4.dp)
                    .width(1.dp)
                    .height(12.dp)
                    .background(PaperLight.copy(alpha = 0.24f))
            )
            Text(
                action,
                color = Color(0xFFF0B0A0),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onAction,
                    )
                    .padding(start = 12.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
            )
        }
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onChange(!checked) }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Ink)
            Spacer(Modifier.height(3.dp))
            Text(sub, fontSize = 12.sp, color = InkSoft)
        }
        Spacer(Modifier.width(12.dp))
        // 方角开关，和纸面一样的直角风格
        Box(
            Modifier
                .size(width = 44.dp, height = 24.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (checked) Vermilion else PaperDim)
                .padding(3.dp)
        ) {
            Box(
                Modifier
                    .size(18.dp)
                    .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (checked) PaperLight else Color(0xFFFDFCF8))
            )
        }
    }
}

// ------------------------------------------------------------------ 坐标换算与绘制

data class ViewTransform(val scale: Float, val dx: Float, val dy: Float) {
    fun contains(r: RectF, p: Offset): Boolean {
        val l = dx + r.left * scale
        val t = dy + r.top * scale
        val rr = dx + r.right * scale
        val b = dy + r.bottom * scale
        return p.x >= l && p.x <= rr && p.y >= t && p.y <= b
    }

    companion object {
        fun of(bw: Int, bh: Int, cw: Float, ch: Float): ViewTransform {
            val s = min(cw / bw, ch / bh)
            return ViewTransform(s, (cw - bw * s) / 2f, (ch - bh * s) / 2f)
        }
    }
}

fun DrawScope.drawBlocks(blocks: List<TextBlock>, t: ViewTransform, measurer: TextMeasurer) {
    for (b in blocks) {
        if (b.style.hidden) continue
        val translated = b.translation?.takeIf { it.isNotBlank() } ?: continue
        val left = t.dx + b.rect.left * t.scale
        val top = t.dy + b.rect.top * t.scale
        val w = (b.rect.right - b.rect.left) * t.scale
        val h = (b.rect.bottom - b.rect.top) * t.scale
        if (w < 2f || h < 2f) continue
        val fill = Color(b.fillColor)
        val radius = min(w, h) * 0.24f
        drawRoundRect(
            color = fill,
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = CornerRadius(radius, radius),
        )
        val lum = 0.299f * fill.red + 0.587f * fill.green + 0.114f * fill.blue
        val autoText = if (lum < 0.42f) Color(0xFFF5F1E6) else Color(0xFF1C1A16)
        val style = b.style
        val textColor = style.inkColor?.let { Color(it) } ?: autoText
        val rot = ((style.rotation % 360) + 360) % 360
        val padH = w * 0.05f
        val padV = h * 0.05f
        // 横着旋转 90 或 270 度时，可排字的框也转过来：原来宽度换高度
        val boxW = if (rot == 90 || rot == 270) h - padV * 2 else w - padH * 2
        val boxH = if (rot == 90 || rot == 270) w - padH * 2 else h - padV * 2
        val layout = fitText(measurer, translated, boxW, boxH, textColor, style.fontScale) ?: continue
        val cx = left + w / 2f
        val cy = top + h / 2f
        val outline = if (lum < 0.42f) Color(0xE6FFFDF7) else Color(0xE6201E1A)
        if (rot == 0) {
            paintLayout(
                layout,
                Offset(left + (w - layout.size.width) / 2f, top + (h - layout.size.height) / 2f),
                style.stroke,
                outline,
            )
        } else {
            rotate(rot.toFloat(), Offset(cx, cy)) {
                paintLayout(
                    layout,
                    Offset(cx - layout.size.width / 2f, cy - layout.size.height / 2f),
                    style.stroke,
                    outline,
                )
            }
        }
    }
}

private fun DrawScope.paintLayout(
    layout: TextLayoutResult,
    topLeft: Offset,
    stroke: Int,
    outline: Color,
) {
    if (stroke > 0) {
        val px = layout.layoutInput.style.fontSize.toPx()
        val width = px * if (stroke == 1) 0.028f else 0.055f
        drawText(
            textLayoutResult = layout,
            color = outline,
            topLeft = topLeft,
            drawStyle = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    drawText(textLayoutResult = layout, topLeft = topLeft)
}

private fun DrawScope.fitText(
    measurer: TextMeasurer,
    text: String,
    maxW: Float,
    maxH: Float,
    color: Color,
    fontScale: Float = 1f,
): TextLayoutResult? {
    if (maxW < 4f || maxH < 4f) return null
    // 标准字号留一点边距，调「大」时还能再涨一截，调「小」时明显收进去
    val maxPx = (min(maxH, maxW) * 0.82f * fontScale.coerceIn(0.6f, 1.4f)).coerceAtLeast(6f)
    val maxWpx = maxW.toInt().coerceAtLeast(1)

    // 英文这类带空格的译文：先把字号压到最长单词能整个放进一行，免得单词被从中间折断
    val longestWord = if (text.contains(' ')) text.split(Regex("\\s+")).maxByOrNull { it.length } else null
    val startPx = if (longestWord != null && longestWord.length > 2) {
        val probe = measurer.measure(
            text = AnnotatedString(longestWord),
            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium),
        )
        // probe 是按 10sp 量的像素宽，换算成「每 1px 字号占多宽」
        val basePx = 10f * density * fontScale
        val perPx = probe.size.width / basePx
        if (perPx > 0.01f) min(maxPx, maxW * 0.92f / perPx).coerceAtLeast(6f) else maxPx
    } else maxPx

    fun measurePx(px: Float): TextLayoutResult {
        val sp = (px / density / fontScale).sp
        val lineSp = (px * 1.14f / density / fontScale).sp
        return measurer.measure(
            text = AnnotatedString(text),
            style = TextStyle(
                color = color,
                fontSize = sp,
                lineHeight = lineSp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                letterSpacing = (0.3f / density / fontScale).sp,
            ),
            overflow = TextOverflow.Clip,
            softWrap = true,
            constraints = Constraints(maxWidth = maxWpx),
        )
    }

    val first = measurePx(startPx)
    if (first.size.height <= maxH) return first

    var lo = 5f
    var hi = startPx
    var best: TextLayoutResult? = null
    repeat(9) {
        val mid = (lo + hi) / 2f
        val res = measurePx(mid)
        if (res.size.height <= maxH) {
            best = res
            lo = mid
        } else {
            hi = mid
        }
    }
    if (best != null) return best
    val tiny = measurePx(5f)
    return if (tiny.size.height <= maxH) tiny else null
}

// ------------------------------------------------------------------ 对话放大

@Composable
private fun ZoomOverlay(
    block: TextBlock,
    textMeasurer: TextMeasurer,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onStyle: (BlockStyle) -> Unit,
    onNotice: (String) -> Unit,
) {
    val density = LocalDensity.current
    var shown by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var styling by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(160), label = "zoomAlpha")
    val translated = block.translation?.takeIf { it.isNotBlank() } ?: block.source

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(0x0C0B0A).copy(alpha = 0.95f * alpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val maxW = constraints.maxWidth * 0.86f
        val maxH = constraints.maxHeight * 0.56f
        val aspect = (block.rect.width() / block.rect.height().coerceAtLeast(1f)).coerceIn(0.55f, 2.4f)
        var cardW = maxW
        var cardH = cardW / aspect
        if (cardH > maxH) {
            cardH = maxH
            cardW = cardH * aspect
        }
        cardW = cardW.coerceAtLeast(constraints.maxWidth * 0.52f).coerceAtMost(maxW)
        cardH = cardH.coerceAtLeast(constraints.maxHeight * 0.22f).coerceAtMost(maxH)
        val cardWdp = with(density) { cardW.toDp() }
        val cardHdp = with(density) { cardH.toDp() }
        val shape = RoundedCornerShape(cardHdp * 0.16f)
        val fill = Color(block.fillColor)
        val lum = 0.299f * fill.red + 0.587f * fill.green + 0.114f * fill.blue
        val borderColor = if (lum < 0.42f) Color(0x33FFFFFF) else Color(0x22000000)

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer { this.alpha = alpha },
        ) {
            // 只画这一块气泡本身：按采到的气泡底色铺底，文字放大铺满，不带周围画面
            Box(
                Modifier
                    .size(cardWdp, cardHdp)
                    .clip(shape)
                    .background(fill)
                    .border(1.dp, borderColor, shape),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val bw = block.rect.width().coerceAtLeast(1f)
                    val bh = block.rect.height().coerceAtLeast(1f)
                    val k = min(size.width / bw, size.height / bh)
                    val dx = (size.width - bw * k) / 2f - block.rect.left * k
                    val dy = (size.height - bh * k) / 2f - block.rect.top * k
                    val zoomBlock = block.copy(
                        translation = translated,
                        style = block.style.copy(hidden = false),
                    )
                    drawBlocks(listOf(zoomBlock), ViewTransform(k, dx, dy), textMeasurer)
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                "原文　${block.source}",
                color = PaperLight.copy(alpha = 0.66f),
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 28.dp),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OverlayAction("改译文") { editing = true }
                OverlayAction("排版") { styling = true }
                OverlayAction(if (block.style.hidden) "显示这格" else "隐藏这格") {
                    val next = block.style.copy(hidden = !block.style.hidden)
                    onStyle(next)
                    onNotice(if (next.hidden) "已隐藏这一格，版式面板里可以恢复" else "已显示这一格")
                    onDismiss()
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("轻点空白处关闭", color = PaperLight.copy(alpha = 0.34f), fontSize = 11.sp)
        }
    }

    if (editing) {
        EditTranslationDialog(
            source = block.source,
            initial = translated,
            onDismiss = { editing = false },
            onSave = { text ->
                onSave(text)
                editing = false
            },
        )
    }

    if (styling) {
        BlockStyleDialog(
            initial = block.style,
            onDismiss = { styling = false },
            onSave = { style ->
                onStyle(style)
                styling = false
            },
        )
    }
}

@Composable
private fun SheetAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 13.sp,
        color = Ink,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .border(1.dp, Hairline, RoundedCornerShape(3.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun OverlayAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = PaperLight.copy(alpha = 0.82f),
        fontSize = 12.sp,
        letterSpacing = 0.6.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .border(1.dp, PaperLight.copy(alpha = 0.3f), RoundedCornerShape(3.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 7.dp),
    )
}

@Composable
private fun BlockStyleDialog(
    initial: BlockStyle,
    onDismiss: () -> Unit,
    onSave: (BlockStyle) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var fontScale by remember(initial) { mutableStateOf(initial.fontScale) }
        var inkColor by remember(initial) { mutableStateOf(initial.inkColor) }
        var stroke by remember(initial) { mutableStateOf(initial.stroke) }
        var rotation by remember(initial) { mutableStateOf(initial.rotation) }
        val inkOptions = listOf<Pair<String, Int?>>(
            "自动" to null,
            "墨黑" to 0xFF1C1A16.toInt(),
            "纸白" to 0xFFF5F1E6.toInt(),
            "朱红" to 0xFFB23A2A.toInt(),
        )
        Box(
            Modifier.fillMaxSize().padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(PaperLight)
                    .border(1.dp, Hairline, RoundedCornerShape(6.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
            ) {
                Text("排版", fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(6.dp))
                Text("只改这一格，放大卡片和页面里同步生效。", fontSize = 12.sp, color = InkFaint)
                Spacer(Modifier.height(18.dp))

                StyleSection("字号") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0.86f to "小", 1f to "标准", 1.2f to "大").forEach { (value, label) ->
                            StyleChip(label, kotlin.math.abs(fontScale - value) < 0.01f) { fontScale = value }
                        }
                    }
                }
                StyleSection("字色") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        inkOptions.forEach { (label, color) ->
                            StyleChip(
                                label = label,
                                selected = inkColor == color,
                                swatch = color,
                            ) { inkColor = color }
                        }
                    }
                }
                StyleSection("描边") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "无", 1 to "细", 2 to "粗").forEach { (value, label) ->
                            StyleChip(label, stroke == value) { stroke = value }
                        }
                    }
                }
                StyleSection("旋转") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "不转", 90 to "90°", 180 to "180°", 270 to "270°").forEach { (value, label) ->
                            StyleChip(label, rotation == value) { rotation = value }
                        }
                    }
                }
                Text(
                    "换页、重开或者重新翻译这一页，这一格的排版都还在。",
                    fontSize = 11.sp,
                    color = InkFaint,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "恢复默认",
                        fontSize = 13.sp,
                        color = InkSoft,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                fontScale = 1f
                                inkColor = null
                                stroke = 0
                                rotation = 0
                            }
                            .padding(vertical = 9.dp, horizontal = 4.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "取消",
                        fontSize = 14.sp,
                        color = InkSoft,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            )
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Vermilion)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSave(initial.copy(fontScale = fontScale, inkColor = inkColor, stroke = stroke, rotation = rotation)) }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Text("应用", fontSize = 14.sp, color = PaperLight, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(bottom = 14.dp)) {
        Text(title, fontSize = 12.sp, color = InkFaint, letterSpacing = 2.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun StyleChip(
    label: String,
    selected: Boolean,
    swatch: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (selected) PaperDim else Color.Transparent)
            .border(1.dp, if (selected) Vermilion else Hairline, RoundedCornerShape(3.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (swatch != null) {
            Box(
                Modifier
                    .size(11.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color(swatch))
                    .border(1.dp, Color(0x33000000), RoundedCornerShape(1.dp))
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            fontSize = 13.sp,
            color = if (selected) Ink else InkSoft,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun EditTranslationDialog(
    source: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var draft by remember(initial) { mutableStateOf(initial) }
        val canSave = draft.isNotBlank() && draft.trim() != initial.trim()
        Box(
            Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(PaperLight)
                    .border(1.dp, Hairline, RoundedCornerShape(6.dp))
                    .padding(22.dp),
            ) {
                Text("改译文", fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    "原文　$source",
                    fontSize = 12.sp,
                    color = InkSoft,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 200.dp),
                    textStyle = TextStyle(fontSize = 15.sp, color = Ink, lineHeight = 22.sp),
                    shape = RoundedCornerShape(4.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Vermilion,
                        unfocusedBorderColor = Hairline,
                        cursorColor = Vermilion,
                        focusedContainerColor = Color(0x8CFFFFFF),
                        unfocusedContainerColor = Color(0x8CFFFFFF),
                        focusedTextColor = Ink,
                        unfocusedTextColor = Ink,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Text("保存后只改这一格，换页或重新打开都还在。", fontSize = 11.sp, color = InkFaint)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "取消",
                        fontSize = 14.sp,
                        color = InkSoft,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            )
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (canSave) Vermilion else PaperDim)
                            .clickable(
                                enabled = canSave,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSave(draft.trim()) }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Text(
                            "保存",
                            fontSize = 14.sp,
                            color = if (canSave) PaperLight else InkFaint,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}