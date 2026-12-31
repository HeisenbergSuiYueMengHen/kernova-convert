package com.kernova.convert

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kernova.kui.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: Workspace by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            val dark =
                if (vm.editing) true
                else
                    when (vm.appearance) {
                        1 -> false
                        2 -> true
                        else -> isSystemInDarkTheme()
                    }
            SideEffect {
                val style =
                    if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
            KTheme(dark, vm.dynamic) { Convert(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    @Suppress("DEPRECATION")
    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE)
            return
        val files =
            runCatching {
                    val streams =
                        if (intent.action == Intent.ACTION_SEND_MULTIPLE)
                            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                        else listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                    streams
                        .ifEmpty {
                            intent.clipData
                                ?.let { c ->
                                    (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri }
                                }
                                .orEmpty()
                        }
                        .filter { it.scheme == "content" }
                }
                .getOrDefault(emptyList())
        if (files.isEmpty()) vm.error = "分享内容没有可读取的文件" else vm.pendingShare = files
    }
}

@Composable
fun Confirm(title: String, body: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onYes) { Text(yes) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun Bar(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 62.dp)
            .padding(start = if (back == null) 20.dp else 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) KButtonIcon(Glyph.Back, "返回", action = back)
        Text(title, style = type.headlineMedium, modifier = Modifier.weight(1f))
        actions()
    }
}

private fun Context.launchShare(items: List<Pair<Uri, String>>, open: Boolean) {
    val one = items.singleOrNull()
    val mime = items.map { it.second }.distinct().singleOrNull() ?: "*/*"
    val intent =
        if (open && one != null) Intent(Intent.ACTION_VIEW).setDataAndType(one.first, mime)
        else if (one != null)
            Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, one.first)
        else
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType(mime)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.first }))
    val data = ClipData.newUri(contentResolver, "Kernova", items.first().first)
    items.drop(1).forEach { data.addItem(ClipData.Item(it.first)) }
    intent.clipData = data
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(
        if (open) intent
        else
            Intent.createChooser(intent, "分享转换结果")
                .putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS,
                    arrayOf(ComponentName(this, MainActivity::class.java)),
                )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Convert(vm: Workspace = viewModel()) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var settings by rememberSaveable { mutableStateOf(false) }
    var sourceDialog by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf<Request?>(null) }
    var clear by remember { mutableStateOf(false) }
    var backToEdit by remember { mutableStateOf(false) }
    val pickPhotos = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { vm.import(it) }
    val singlePhoto =
        rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
            uri?.let { vm.import(listOf(it)) }
        }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { vm.import(it) }
    val single =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            uri?.let { vm.import(listOf(it)) }
        }
    val folder =
        rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
            uri?.let { vm.save(it, true) }
        }
    val document =
        rememberLauncherForActivityResult(StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK)
                it.data?.data?.let { uri -> vm.save(uri, false) }
        }
    fun choose(r: Request) {
        if (vm.progress != null) {
            vm.tab = 1
            return
        }
        vm.request = r
        when (r) {
            Request.PAGES,
            Request.EDIT,
            Request.SPLIT -> single.launch(arrayOf("application/pdf", "application/octet-stream"))
            Request.MERGE,
            Request.ADD_PDF -> files.launch(arrayOf("application/pdf"))
            Request.PACK,
            Request.AUTO,
            Request.VIDEO,
            Request.AUDIO,
            Request.GIF,
            Request.SOUND -> files.launch(arrayOf("*/*"))
            Request.DOCUMENT,
            Request.UNPACK -> single.launch(arrayOf("*/*"))
            else -> sourceDialog = true
        }
    }
    fun start(r: Request) {
        if (vm.draft != null && vm.progress == null) replacing = r else choose(r)
    }
    fun save() {
        val unsaved = vm.result?.outputs.orEmpty().filter { it.saved.isEmpty() }
        val o = unsaved.singleOrNull()
        if (o == null) folder.launch(null)
        else
            document.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(o.mime)
                    .putExtra(Intent.EXTRA_TITLE, o.name)
            )
    }
    val scope=rememberCoroutineScope()
    fun send(list: List<Output>, history: Boolean, open: Boolean) {
        scope.launch {
            runCatching {
                if (history && open) withContext(Dispatchers.IO) {
                    context.contentResolver.openAssetFileDescriptor(list.single().saved.toUri(), "r")?.close()
                        ?: throw java.io.FileNotFoundException()
                }
                require(list.size <= 200) { "超过 200 项，请保存到目录后分批分享" }
                context.launchShare(
                    list.map { (if (history) it.saved.toUri() else vm.temporary(it)) to it.mime },
                    open,
                )
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                vm.error =
                    when (it) {
                        is java.io.FileNotFoundException, is SecurityException -> "文件已移动或访问已失效，可移除这条记录"
                        is IllegalArgumentException -> it.message
                        is ActivityNotFoundException -> "没有可打开此格式的应用，请使用分享"
                        else -> "无法访问文件，请检查文件是否已移动或权限是否失效"
                    }
            }
        }
    }

    LaunchedEffect(vm.message) {
        val msg = vm.message ?: return@LaunchedEffect
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(msg)
        vm.message = null
    }
    val d = vm.draft
    val editor = vm.editing && d != null
    val busy = vm.progress != null
    val nav =
        if (editor || settings) emptyList()
        else
            listOf(
                KDestination("工具", Glyph.Tools),
                KDestination("任务", Glyph.Tasks),
                KDestination("历史", Glyph.History),
            )
    fun back() {
        when {
            settings -> settings = false
            editor -> {
                vm.editing = false
                vm.tab = 1
            }
            else -> vm.tab = 0
        }
    }
    BackHandler(settings || editor || vm.tab != 0) { back() }
    val pages=rememberSaveableStateHolder()
    val enter = remember(editor) { Animatable(if (editor) 0f else 1f) }
    LaunchedEffect(editor) { enter.animateTo(1f, tween(220)) }
    if (editor) Box(Modifier.fillMaxSize().graphicsLayer {
        translationY=(1f-enter.value)*32.dp.toPx()
        alpha=.5f + .5f*enter.value
    }) { Studio(vm, d, ::choose, ::back, snackbar) }
    else
        KAppScaffold(
            nav,
            vm.tab,
            { vm.tab = it },
            header = {
                when {
                    settings -> Bar("设置", ::back)
                    vm.tab == 0 -> HomeHeader { settings = true }
                    vm.tab == 1 ->
                        Bar("任务") {
                            if (d != null && !busy) {
                                KButtonIcon(Glyph.Plus,"新建任务") { start(Request.AUTO) }
                                var actions by remember { mutableStateOf(false) }
                                Box {
                                    KButtonIcon(Glyph.More,"任务操作") { actions=true }
                                    DropdownMenu(actions,{actions=false}) {
                                        DropdownMenuItem(text={ Text("清除当前任务",color=colors.error) },
                                            onClick={ actions=false; clear=true })
                                    }
                                }
                            }
                        }
                    else -> Bar("历史") { HistoryMenu(vm) }
                }
            },
            bottom = { Spacer(Modifier.navigationBarsPadding()) },
            snackbar = { RemovalHost(vm,snackbar) },
        ) {
            val direction = if (androidx.compose.ui.platform.LocalLayoutDirection.current ==
                androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
            AnimatedContent(
                targetState = if (settings) 3 else vm.tab,
                transitionSpec = {
                    if (targetState==3 || initialState==3) {
                        val sign = if (targetState == 3) direction else -direction
                        (slideInHorizontally(tween(230)){sign*it/3}+fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(170)){-sign*it/5}+fadeOut(tween(145)))
                    } else (fadeIn(tween(160)) + slideInHorizontally(tween(200)) {
                        direction * (if (targetState > initialState) it / 16 else -it / 16)
                    }) togetherWith fadeOut(tween(90))
                },
                label = "工具切换",
            ) { page ->
                pages.SaveableStateProvider(page) { when (page) {
                    3 -> Settings(vm)
                    0 -> Home(::start, d != null) { vm.tab = 1 }
                    1 ->
                        Tasks(
                            vm,
                            ::save,
                            { send(it, false, false) },
                            { send(listOf(it), false, true) },
                            { backToEdit = true },
                            { start(Request.AUTO) },
                        )
                    else -> History(vm, { send(listOf(it), true, true) }, { send(it, true, false) }) { start(Request.AUTO) }
                }
                }
            }
        }
    if (sourceDialog)
        ModalBottomSheet(
            onDismissRequest = { sourceDialog = false },
            containerColor = colors.surface,
        ) {
            Text(
                "从哪里导入？",
                style = type.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            KToolEntry(Glyph.Image, "相册") {
                sourceDialog = false
                val req = PickVisualMediaRequest(PickVisualMedia.ImageOnly)
                if (vm.request == Request.REPLACE) singlePhoto.launch(req)
                else pickPhotos.launch(req)
            }
            KToolEntry(Glyph.Folder, "文件") {
                sourceDialog = false
                if (vm.request == Request.REPLACE) single.launch(arrayOf("*/*"))
                else files.launch(arrayOf("*/*"))
            }
            Spacer(Modifier.height(18.dp))
        }
    if (vm.pickKind && d != null)
        ModalBottomSheet(
            onDismissRequest = { vm.pickKind = false },
            containerColor = colors.surface,
        ) {
            Text(
                "已导入 ${d.items.size} 张图片",
                style = type.titleLarge,
                modifier = Modifier.padding(20.dp),
            )
            KToolEntry(Glyph.File, "合成一份 PDF") { vm.pickKind = false }
            KToolEntry(Glyph.Swap, "分别转换图片") {
                vm.update(
                    d.copy(tool = Tool.IMAGE, options = Options(background = Backdrop.TRANSPARENT))
                )
                vm.pickKind = false
            }
            Spacer(Modifier.height(16.dp))
        }
    if (vm.showOptions && editor && (d.tool == Tool.IMAGE || d.tool == Tool.PDF))
        KOptionsPanel(d, { vm.showOptions = false }) {
            vm.update(d.copy(options = it))
            vm.showOptions = false
        }
    if (vm.pendingShare.isNotEmpty() && !busy)
        Confirm(
            "导入分享的文件",
            "收到 ${vm.pendingShare.size} 个文件。" +
                if (d != null) "继续将替换当前草稿和未保存结果。" else "确认后在本机读取并检查。",
            "导入",
            { vm.pendingShare = emptyList() },
        ) {
            settings = false
            vm.import(vm.pendingShare, Request.AUTO)
            vm.pendingShare = emptyList()
        }
    replacing?.let { r ->
        Confirm("新建任务", "选择新文件后会替换当前草稿和未保存的结果。已保存的文件不受影响。", "继续", { replacing = null }) {
            replacing = null
            choose(r)
        }
    }
    if (clear)
        Confirm("清除当前任务？", "删除应用内的草稿、源文件副本和临时结果。已另存的文件会保留。", "清除", { clear = false }) {
            clear = false
            vm.reset()
        }
    if (backToEdit)
        Confirm("返回编辑？", "重新编辑会清除当前临时结果，已经保存的文件会保留。", "编辑", { backToEdit = false }) {
            backToEdit = false
            vm.edit()
        }
    vm.error?.let {
        AlertDialog(
            onDismissRequest = { vm.error = null },
            title = { Text("操作未完成") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { vm.error = null }) { Text("知道了") } },
        )
    }
    if (busy && (vm.tab != 1 || editor || settings)) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            vm.progress?.let {
                KTaskRow(
                    "正在处理",
                    it.text,
                    it.done,
                    it.total,
                    it.stopping,
                    if (vm.canCancel()) vm::stop else null,
                )
            }
        }
    }
}
