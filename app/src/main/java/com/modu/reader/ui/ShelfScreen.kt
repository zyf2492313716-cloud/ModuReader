package com.modu.reader.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.modu.reader.App
import com.modu.reader.data.Book
import com.modu.reader.reader.ReaderController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfScreen(
    app: App,
    books: List<Book>,
    importing: Boolean,
    onOpen: (Book) -> Unit,
    onImport: (List<Uri>) -> Unit,
    onDelete: (Book) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWeb: () -> Unit,
) {
    var showAddMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Book?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImport(uris)
    }
    val openPicker = { launcher.launch(arrayOf("*/*")) }

    Box(Modifier.fillMaxSize().background(Paper)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 22.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(26.dp).background(Vermilion, RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("墨", color = PaperLight, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = Serif)
                }
                Spacer(Modifier.width(12.dp))
                Text("书架", fontFamily = Serif, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
                if (books.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${books.size} 本",
                        fontSize = 13.sp,
                        color = InkFaint,
                        modifier = Modifier.offset(y = 5.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "网页",
                    fontSize = 14.sp,
                    color = InkSoft,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenWeb,
                        )
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "设置",
                    fontSize = 14.sp,
                    color = InkSoft,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenSettings,
                        )
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                )
            }

            if (books.isEmpty()) {
                EmptyShelf(Modifier.fillMaxWidth().weight(1f), onImport = openPicker, onWeb = onOpenWeb)
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 110.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    items(books, key = { it.id }) { book ->
                        BookCell(
                            book = book,
                            readPage = app.settings.progress(book.id),
                            onClick = { onOpen(book) },
                            onLongClick = { deleting = book },
                        )
                    }
                }
            }
        }

        if (books.isNotEmpty()) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 24.dp, bottom = 26.dp)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Ink)
                    .clickable { showAddMenu = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Add, contentDescription = "添加漫画", tint = PaperLight)
            }
        }

        if (importing) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                Surface(color = Color(0xFF282521), shape = RoundedCornerShape(4.dp)) {
                    Row(
                        Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = PaperLight, strokeWidth = 1.6.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在导入", color = PaperLight, fontSize = 13.sp, letterSpacing = 1.sp)
                    }
                }
            }
        }
    }

    if (showAddMenu) {
        ModalBottomSheet(
            onDismissRequest = { showAddMenu = false },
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
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 26.dp),
            ) {
                Text("添加漫画", fontFamily = Serif, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(14.dp))
                AddMenuItem(
                    title = "本地图片或 CBZ",
                    sub = "从文件管理器、相册或者其他应用里选",
                    onClick = {
                        showAddMenu = false
                        openPicker()
                    },
                )
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                AddMenuItem(
                    title = "打开网页漫画",
                    sub = "粘贴网址，扫出网页里的图一键导入",
                    onClick = {
                        showAddMenu = false
                        onOpenWeb()
                    },
                )
            }
        }
    }
    deleting?.let { book ->
        DeleteDialog(
            book = book,
            onDismiss = { deleting = null },
            onConfirm = {
                onDelete(book)
                deleting = null
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookCell(book: Book, readPage: Int, onClick: () -> Unit, onLongClick: () -> Unit) {
    var cover by remember(book.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(book.id) {
        val bmp = withContext(Dispatchers.IO) {
            runCatching { ReaderController.decodeBitmap(book.pages.first(), 360) }.getOrNull()
        }
        if (bmp != null) cover = bmp.asImageBitmap()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.71f)
                .clip(RoundedCornerShape(5.dp))
                .background(PaperDim)
        ) {
            cover?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            // 书脊的阴影，让封面看起来像一本摊平放着的书
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(6.dp)
                    .background(Color(0x22000000))
            )
            Box(Modifier.fillMaxSize().border(1.dp, Color(0x18000000), RoundedCornerShape(5.dp)))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            book.title,
            fontFamily = Serif,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        val total = book.pages.size
        val saved = readPage.coerceIn(0, (total - 1).coerceAtLeast(0))
        Text(
            if (saved > 0) "已读 ${saved + 1} / $total 页" else "$total 页",
            fontSize = 12.sp,
            color = InkFaint,
        )
    }
}

@Composable
private fun EmptyShelf(modifier: Modifier, onImport: () -> Unit, onWeb: () -> Unit) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(Modifier.size(104.dp, 126.dp)) {
            val w = size.width
            val h = size.height
            rotate(-5f, pivot = Offset(w / 2, h / 2)) {
                drawRoundRect(
                    color = Color(0xFFEAE3D4),
                    topLeft = Offset(w * 0.18f, h * 0.07f),
                    size = Size(w * 0.66f, h * 0.86f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                drawRoundRect(
                    color = InkFaint.copy(alpha = 0.5f),
                    topLeft = Offset(w * 0.18f, h * 0.07f),
                    size = Size(w * 0.66f, h * 0.86f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
            }
            rotate(3f, pivot = Offset(w / 2, h / 2)) {
                drawRoundRect(
                    color = PaperLight,
                    topLeft = Offset(w * 0.2f, h * 0.12f),
                    size = Size(w * 0.64f, h * 0.82f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                drawRoundRect(
                    color = Ink.copy(alpha = 0.45f),
                    topLeft = Offset(w * 0.2f, h * 0.12f),
                    size = Size(w * 0.64f, h * 0.82f),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
                for (i in 0..2) {
                    drawLine(
                        color = InkFaint.copy(alpha = 0.6f),
                        start = Offset(w * 0.32f, h * (0.34f + i * 0.14f)),
                        end = Offset(w * (0.72f - i * 0.09f), h * (0.34f + i * 0.14f)),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                // 页角折起
                drawLine(
                    color = InkFaint.copy(alpha = 0.6f),
                    start = Offset(w * 0.74f, h * 0.84f),
                    end = Offset(w * 0.84f, h * 0.74f),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }
        Spacer(Modifier.height(30.dp))
        Text("书架还空着", fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Spacer(Modifier.height(10.dp))
        Text(
            "导入漫画图片、CBZ 压缩包，或者直接打开在线漫画网页，\n翻页时就能把日文换成中文。",
            fontSize = 13.sp,
            lineHeight = 21.sp,
            color = InkSoft,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Ink)
                .clickable(onClick = onImport)
                .padding(horizontal = 28.dp, vertical = 12.dp)
        ) {
            Text("导入漫画", color = PaperLight, fontSize = 15.sp, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, Ink, RoundedCornerShape(4.dp))
                .clickable(onClick = onWeb)
                .padding(horizontal = 28.dp, vertical = 11.dp)
        ) {
            Text("打开网页", color = Ink, fontSize = 15.sp, letterSpacing = 1.sp)
        }
    }
}

@Composable
private fun AddMenuItem(title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Ink)
            Spacer(Modifier.height(3.dp))
            Text(sub, fontSize = 12.sp, color = InkSoft)
        }
        Text("›", fontSize = 20.sp, color = InkFaint)
    }
}

@Composable
private fun DeleteDialog(book: Book, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(8.dp), color = PaperLight) {
            Column(Modifier.padding(22.dp)) {
                Text("删除这本书？", fontFamily = Serif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    "《${book.title}》共 ${book.pages.size} 页，删掉就找不回来了。",
                    fontSize = 13.sp,
                    color = InkSoft,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "取消",
                        fontSize = 14.sp,
                        color = InkSoft,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "删除",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Vermilion,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onConfirm,
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}
