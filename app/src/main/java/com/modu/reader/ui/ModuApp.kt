package com.modu.reader.ui

import android.app.Activity
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.modu.reader.App
import com.modu.reader.Incoming
import com.modu.reader.data.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Screen {
    data object Shelf : Screen
    data class Reader(val bookId: String) : Screen
    data object Settings : Screen
    data class Web(val url: String) : Screen
}

@Composable
fun ModuApp() {
    val context = LocalContext.current
    val app = remember { context.applicationContext as App }
    val scope = rememberCoroutineScope()

    var screen by remember { mutableStateOf<Screen>(Screen.Shelf) }
    var books by remember { mutableStateOf<List<Book>>(emptyList()) }
    var importing by remember { mutableStateOf(false) }

    suspend fun reload() {
        books = withContext(Dispatchers.IO) { app.store.listBooks() }
    }

    fun refresh() {
        scope.launch { reload() }
    }

    LaunchedEffect(Unit) { reload() }

    // 别的应用分享进来的图片 / 网址，或者系统「打开方式」进来的文件
    val incoming by app.incoming.collectAsState()
    LaunchedEffect(incoming) {
        val inc = incoming ?: return@LaunchedEffect
        // 注意：不能先清空 incoming，否则 key 一变这个协程会被取消，导入做到一半就断了
        when (inc) {
            is Incoming.Web -> screen = Screen.Web(inc.url)
            is Incoming.Files -> {
                if (!importing) {
                    importing = true
                    val added = try {
                        withContext(Dispatchers.IO) {
                            runCatching { app.store.import(inc.uris) }.getOrDefault(0)
                        }
                    } finally {
                        importing = false
                    }
                    reload()
                    if (added > 0) books.firstOrNull()?.let { screen = Screen.Reader(it.id) }
                }
            }
        }
        app.clearIncoming()
    }

    // 书架、设置、网页是纸色底，状态栏图标用深色；阅读器是黑底，交给阅读页自己切成浅色
    val view = LocalView.current
    DisposableEffect(screen) {
        val window = (view.context as? Activity)?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, view) }
        if (screen is Screen.Shelf || screen is Screen.Settings || screen is Screen.Web) {
            ctl?.isAppearanceLightStatusBars = true
            ctl?.isAppearanceLightNavigationBars = true
        }
        onDispose { }
    }

    when (val s = screen) {
        is Screen.Shelf -> ShelfScreen(
            app = app,
            books = books,
            importing = importing,
            onOpen = { screen = Screen.Reader(it.id) },
            onImport = { uris: List<Uri> ->
                if (!importing) {
                    importing = true
                    scope.launch {
                        val added = withContext(Dispatchers.IO) { runCatching { app.store.import(uris) }.getOrDefault(0) }
                        importing = false
                        reload()
                        if (added > 0) books.firstOrNull()?.let { screen = Screen.Reader(it.id) }
                    }
                }
            },
            onDelete = { book ->
                scope.launch {
                    withContext(Dispatchers.IO) { app.store.delete(book) }
                    reload()
                }
            },
            onOpenSettings = { screen = Screen.Settings },
            onOpenWeb = { screen = Screen.Web("") },
        )

        is Screen.Settings -> SettingsScreen(
            app = app,
            onBack = { screen = Screen.Shelf },
        )

        is Screen.Web -> WebScreen(
            app = app,
            initialUrl = s.url,
            onBack = { screen = Screen.Shelf; refresh() },
            onOpenBook = { book ->
                scope.launch {
                    reload()
                    screen = Screen.Reader(book.id)
                }
            },
        )

        is Screen.Reader -> {
            val book = books.firstOrNull { it.id == s.bookId }
            if (book == null) {
                LaunchedEffect(s.bookId) {
                    reload()
                    if (books.none { it.id == s.bookId }) screen = Screen.Shelf
                }
            } else {
                // 阅读器在外部导入新书时会原地换书，用 book.id 做 key，分页状态和加载协程才会跟着重来
                key(book.id) {
                    ReaderScreen(
                        app = app,
                        book = book,
                        onBack = {
                            screen = Screen.Shelf
                            refresh()
                        },
                    )
                }
            }
        }
    }
}