package com.kernova.convert

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Request(val tool: Tool?) {
    AUTO(null),
    VIDEO(Tool.MEDIA),
    AUDIO(Tool.MEDIA),
    SOUND(Tool.MEDIA),
    GIF(Tool.MEDIA),
    EDIT(Tool.EDIT),
    MERGE(Tool.EDIT),
    SPLIT(Tool.EDIT),
    ADD_PDF(Tool.EDIT),
    DOCUMENT(Tool.DOCUMENT),
    PACK(Tool.ARCHIVE),
    UNPACK(Tool.ARCHIVE),
    CROP(Tool.IMAGE),
    PDF(Tool.PDF),
    IMAGE(Tool.IMAGE),
    PAGES(Tool.PAGES),
    COMPRESS(Tool.IMAGE),
    RESIZE(Tool.IMAGE),
    APPEND(null),
    REPLACE(null),
}

@Serializable
private data class Snapshot(val draft: Draft?, val result: ResultSet?, val working: Boolean)

class Workspace(app: Application) : AndroidViewModel(app) {
    val engine = Engine(File(app.filesDir, "workspace"))
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("convert", 0)
    private val codec = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val saved =
        runCatching { codec.decodeFromString<Snapshot>(prefs.getString("draft", "").orEmpty()) }
            .getOrNull()
    var draft by mutableStateOf(saved?.draft)
        private set

    var result by mutableStateOf(saved?.result?.cleanRestoredIssues(draft))
        private set

    var history by
        mutableStateOf(
            runCatching {
                    codec.decodeFromString<List<Receipt>>(prefs.getString("history", "[]")!!)
                }
                .getOrDefault(emptyList())
        )
        private set

    var record by mutableStateOf(prefs.getBoolean("record", true))
        private set

    var appearance by mutableIntStateOf(prefs.getInt("appearance", 0))
        private set

    var dynamic by mutableStateOf(prefs.getBoolean("dynamic", false))
        private set

    var progress by mutableStateOf<Progress?>(null)
        private set

    var error by
        mutableStateOf<String?>(if (saved?.working == true) "上次操作中断，已恢复草稿。请核对保存位置后再试。" else null)
    var message by mutableStateOf<String?>(null)
    var editing by mutableStateOf(false)
    var tab by mutableIntStateOf(if (draft != null) 1 else 0)
    var request by mutableStateOf(Request.AUTO)
    var replaceId by mutableStateOf<String?>(null)
    var pickKind by mutableStateOf(false)
    var showOptions by mutableStateOf(false)
    var undo by mutableStateOf<Draft?>(null)
    var pendingShare by mutableStateOf(emptyList<Uri>())
    private val cancelled = AtomicBoolean(false)
    private var saving = false

    init {
        draft?.let { old ->
            if (old.tool == Tool.PAGES && old.items.size == 1) {
                val s = old.items.single()
                draft =
                    old.copy(
                        tool = Tool.EDIT,
                        items =
                            List(s.pages) {
                                s.copy(page = it, id = java.util.UUID.randomUUID().toString())
                            },
                        options = old.options.copy(target = old.options.format.name),
                    )
            }
        }
        val retain = draft?.items?.map { it.key }?.toSet().orEmpty()
        val out = result?.outputs?.map { it.storageKey }?.toSet().orEmpty()
        val cutoff = System.currentTimeMillis()
        viewModelScope.launch(Dispatchers.IO) {
            engine.inputs
                .listFiles()
                ?.filter { it.lastModified() < cutoff && it.name !in retain }
                ?.forEach { it.delete() }
            engine.outputs
                .listFiles()
                ?.filter { it.lastModified() < cutoff && it.name !in out }
                ?.forEach { it.delete() }
        }
    }

    private fun persist(working: Boolean = progress != null) {
        prefs
            .edit()
            .putString("draft", codec.encodeToString(Snapshot(draft, result, working)))
            .apply()
    }

    private fun persistHistory() =
        prefs.edit().putString("history", codec.encodeToString(history)).apply()

    fun settings(theme: Int = appearance, useDynamic: Boolean = dynamic, keep: Boolean = record) {
        appearance = theme
        dynamic = useDynamic
        record = keep
        prefs
            .edit()
            .putInt("appearance", theme)
            .putBoolean("dynamic", dynamic)
            .putBoolean("record", record)
            .apply()
    }

    // Only transactions from the current workspace can be undone. LIFO preserves exact order.
    class Removal(val label: String, val focus: String?, val previousResult: ResultSet? = null,
        val previousHistory: List<Receipt>? = null, val file: Output? = null)
    private val changes = mutableStateListOf<Removal>()
    val pendingRemoval get() = changes.lastOrNull()
    var restoredKey by mutableStateOf<String?>(null)
    var restoredGroup by mutableStateOf<String?>(null)

    fun removeOutput(key: String) {
        val before = result ?: return
        if (progress != null) return
        val file = before.outputs.singleOrNull { it.storageKey == key } ?: return
        changes.add(Removal(file.displayName, key, previousResult=before, file=file))
        result = before.without(key)
        persist()
    }

    fun forget(group: String, key: String? = null) {
        if (progress != null) return
        val receipt = history.firstOrNull { it.id == group } ?: return
        val file = if (key == null) null else receipt.outputs.singleOrNull { it.storageKey == key } ?: return
        changes.add(Removal(file?.displayName ?: "${receipt.outputs.size} 条记录", group + "/" +
            (key ?: receipt.outputs.first().storageKey), previousHistory=history))
        history = history.without(group, key)
        persistHistory()
    }

    fun clearHistory() {
        if (history.isEmpty() || progress != null) return
        changes.add(Removal("全部记录", null, previousHistory=history))
        history = emptyList()
        persistHistory()
    }

    fun restore(entry: Removal) {
        if (progress != null || pendingRemoval !== entry) return
        entry.previousResult?.let { before ->
            val file = entry.file ?: return
            if (!engine.result(file).isFile) {
                error = "临时文件已失效，请重新转换"
                return
            }
            result = before
            persist()
        }
        entry.previousHistory?.let {
            history = it
            persistHistory()
            restoredGroup = entry.focus?.substringBefore('/')
        }
        changes.removeAt(changes.lastIndex)
        restoredKey = entry.focus
    }

    fun commitRemovals() {
        if (changes.isEmpty()) return
        val files = changes.mapNotNull { it.file }.filter { old ->
            result?.outputs?.none { it.storageKey == old.storageKey } != false
        }
        val before = changes.firstNotNullOfOrNull { it.previousHistory }.orEmpty()
        changes.clear()
        viewModelScope.launch(Dispatchers.IO) { files.forEach { engine.result(it).delete() } }
        releaseUnusedGrants(before)
    }

    private fun releaseUnusedGrants(before: List<Receipt>) {
        // Older receipts may also share a folder without having stored its exact grant.
        if (history.any { it.grant.isEmpty() }) return
        val grants = before.map { it.grant }.filter { it.isNotEmpty() }.toSet() -
            history.map { it.grant }.toSet()
        grants.forEach {
            runCatching { resolver.releasePersistableUriPermission(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    val previous = mutableStateListOf<Draft>()
    val forward = mutableStateListOf<Draft>()

    private fun clearEdits() {
        previous.clear()
        forward.clear()
    }

    fun update(d: Draft, remember: Boolean = true) {
        if (progress != null || draft == d) return
        if (remember)
            draft?.let { old ->
                previous.add(old)
                if (previous.size > 24) previous.removeAt(0)
                forward.clear()
            }
        draft = d
        error = null
        persist()
    }

    fun historyStep(back: Boolean) {
        val from = if (back) previous else forward
        val to = if (back) forward else previous
        if (from.isEmpty() || progress != null) return
        draft?.let { to.add(it) }
        update(from.removeAt(from.lastIndex), false)
    }

    fun reorder(id: String, to: Int) {
        val d = draft ?: return
        val from = d.items.indexOfFirst { it.id == id }
        if (from < 0 || from == to || to !in d.items.indices) return
        val list = d.items.toMutableList()
        list.add(to, list.removeAt(from))
        update(d.copy(items = list, options = d.options.copy(range = "")))
    }

    fun rotate(ids: Set<String>) {
        val d = draft ?: return
        update(d.copy(items = d.items.map { if (it.id in ids) it.rotated() else it }))
    }

    fun remove(ids: Set<String>) {
        val d = draft ?: return
        if (d.items.all { it.id in ids }) {
            message = "至少保留一项"
            return
        }
        update(
            d.copy(items = d.items.filterNot { it.id in ids }, options = d.options.copy(range = ""))
        )
    }

    fun dismissUndo() {
        undo = null
    }

    fun undoRemoval() = historyStep(true)

    fun duplicate(index: Int) {
        val d = draft ?: return
        if (d.items.size >= 5000) return
        val list = d.items.toMutableList()
        list.add(index + 1, list[index].copy(id = java.util.UUID.randomUUID().toString()))
        update(d.copy(items = list, options = d.options.copy(range = "")))
    }

    fun reset() {
        if (progress != null) return
        commitRemovals()
        val old = engine.inputs.listFiles().orEmpty()
        val output = engine.outputs.listFiles().orEmpty()
        clearEdits()
        draft = null
        result = null
        error = null
        undo = null
        editing = false
        pickKind = false
        showOptions = false
        tab = 0
        persist()
        old.forEach { it.delete() }
        output.forEach { it.delete() }
    }

    fun edit() {
        if (progress != null) return
        commitRemovals()
        result?.outputs?.forEach { engine.result(it).delete() }
        result = null
        editing = true
        persist()
    }

    private fun checkStop() {
        if (cancelled.get()) throw CancellationException("cancelled")
    }

    fun stop() {
        if (!saving) {
            cancelled.set(true)
            progress = progress?.copy(stopping = true)
        }
    }

    private fun work(label: String, block: suspend () -> Unit) {
        if (progress != null) return
        commitRemovals()
        cancelled.set(false)
        progress = Progress(label, 0, 0)
        error = null
        persist(true)
        viewModelScope.launch {
            try {
                block()
            } catch (_: CancellationException) {
                message = "操作已取消，原文件未改动"
            } catch (t: Throwable) {
                if (t !is Exception && t !is OutOfMemoryError) throw t
                error = t.readable()
            } finally {
                progress = null
                saving = false
                persist(false)
            }
        }
    }

    fun import(uris: List<Uri>, mode: Request = request) {
        if (uris.isEmpty()) return
        val current = draft
        val append = mode == Request.APPEND || mode == Request.ADD_PDF
        val replace = mode == Request.REPLACE
        val wanted = if (append || replace) current?.tool else mode.tool
        val files = mutableListOf<Source>()
        work("正在检查文件") {
            try {
                require(uris.size <= 500) { "每批最多 500 个文件" }
                withContext(Dispatchers.IO) {
                    for ((i, uri) in uris.withIndex()) {
                        checkStop()
                        withContext(Dispatchers.Main) { progress = Progress("检查文件", i, uris.size) }
                        files.add(
                            engine.importFile(resolver, uri, ::checkStop, mode == Request.PACK)
                        )
                    }
                }
                val first = files.first()
                val tool =
                    when {
                        wanted == Tool.PAGES -> Tool.EDIT
                        wanted != null -> wanted
                        first.kind == Kind.PDF -> Tool.EDIT
                        first.kind == Kind.DOCUMENT -> Tool.DOCUMENT
                        first.kind == Kind.ARCHIVE -> Tool.ARCHIVE
                        first.media -> Tool.MEDIA
                        else -> Tool.PDF
                    }
                val old = current?.items.orEmpty()
                val incoming =
                    when (tool) {
                        Tool.EDIT -> {
                            require(files.all { it.kind == Kind.PDF }) { "请选择 PDF 文档" }
                            require(
                                files.sumOf { it.pages } + (if (append) old.size else 0) <= 5000
                            ) {
                                "总页数上限为 5000"
                            }
                            withContext(Dispatchers.IO) {
                                files.flatMap { s ->
                                    openPdf(engine.source(s)).use { pdf ->
                                        List(s.pages) { n ->
                                            checkStop()
                                            pdf.openPage(n).use { page ->
                                                s.copy(
                                                    width = page.width,
                                                    height = page.height,
                                                    page = n,
                                                    id = java.util.UUID.randomUUID().toString(),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Tool.MEDIA -> {
                            require(files.all { it.kind == Kind.VIDEO } || files.all { it.audio }) {
                                "混合批次中的每一项都需要音轨，请分批导入"
                            }
                            require(files.all { it.media }) { "请选择视频、音频或动图" }
                            if (mode == Request.SOUND)
                                require(files.all { it.audio }) { "有文件不包含音轨，无法提取" }
                            if (mode == Request.GIF)
                                require(files.all { it.kind == Kind.VIDEO }) { "请选择视频或动图" }
                            files.toList()
                        }
                        Tool.ARCHIVE -> {
                            require(
                                mode == Request.PACK ||
                                    (files.size == 1 && first.kind == Kind.ARCHIVE)
                            ) {
                                "请选择 ZIP、JAR、CBZ 或 GZ 文件"
                            }
                            files.toList()
                        }
                        Tool.DOCUMENT -> {
                            require(files.size == 1 && first.kind == Kind.DOCUMENT) {
                                "请选择一份文本、字幕、Office 文档或电子书"
                            }
                            files.toList()
                        }
                        else -> {
                            require(files.all { it.kind == Kind.IMAGE || it.animated }) {
                                "请只选择图片，其他文件可从「选择文件」导入"
                            }
                            files.map { if (it.animated) it.copy(kind = Kind.IMAGE) else it }
                        }
                    }
                val data =
                    when {
                        append -> old + incoming
                        replace ->
                            old.map {
                                if (it.id == replaceId) incoming.single().copy(id = it.id) else it
                            }
                        else -> incoming
                    }
                val opts =
                    when {
                        append || replace -> current!!.options.copy(range = "")
                        mode == Request.COMPRESS -> Options(format = Format.JPEG, quality = 76)
                        mode == Request.RESIZE ->
                            Options(edge = "1920", background = Backdrop.TRANSPARENT)
                        tool == Tool.IMAGE -> Options(background = Backdrop.TRANSPARENT)
                        tool == Tool.EDIT ->
                            Options(
                                target = if (mode == Request.PAGES) "PNG" else "PDF",
                                pdfSplit = mode == Request.SPLIT,
                            )
                        tool == Tool.MEDIA ->
                            Options(
                                target =
                                    when {
                                        mode == Request.GIF -> "GIF"
                                        mode == Request.AUDIO ||
                                            mode == Request.SOUND ||
                                            data.any { it.kind == Kind.AUDIO } -> "MP3"
                                        else -> "MP4"
                                    },
                                quality = 78,
                            )
                        tool == Tool.DOCUMENT ->
                            Options(
                                target =
                                    DocumentEngine.targets(first).let { t ->
                                        t.firstOrNull { it.lowercase() != first.container }
                                            ?: t.first()
                                    }
                            )
                        tool == Tool.ARCHIVE ->
                            Options(target = if (mode == Request.PACK) "ZIP" else "解压")
                        else -> Options()
                    }
                checkStop()
                val keep = data.map { it.key }.toSet()
                val obsolete =
                    if (append || replace) emptyList()
                    else engine.inputs.listFiles().orEmpty().filter { it.name !in keep }
                result?.outputs?.forEach { engine.result(it).delete() }
                if (!append && !replace) clearEdits()
                else if (current != null) {
                    previous.add(current)
                    forward.clear()
                }
                if (!append && !replace) request = mode
                draft = Draft(tool, data, opts)
                result = null
                editing = true
                undo = null
                replaceId = null
                showOptions = false
                pickKind = wanted == null && tool == Tool.PDF
                persist(false)
                obsolete.forEach { it.delete() }
                if (
                    tool in listOf(Tool.IMAGE, Tool.PDF) &&
                        data.map { it.name }.distinct().size < data.size
                )
                    message = "同名图片已独立保留"
            } catch (t: Throwable) {
                files.forEach { engine.source(it).delete() }
                throw t
            }
        }
    }

    fun runConversion(retry: Boolean = false) {
        val d = draft ?: return
        if (progress != null) return
        val keep = if (retry) result?.outputs.orEmpty() else emptyList()
        val excluded = if (retry) result?.excluded.orEmpty() else emptySet()
        editing = false
        tab = 1
        dismissUndo()
        work("准备转换") {
            val job = currentCoroutineContext().job
            result =
                withContext(Dispatchers.Default) {
                    engine.convert(
                        d,
                        keep,
                        excluded,
                        {
                            job.ensureActive()
                            checkStop()
                        },
                    ) { p ->
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            if (progress != null && !cancelled.get()) progress = p
                        }
                    }
                }
        }
    }

    fun temporary(o: Output): Uri =
        FileProvider.getUriForFile(
            getApplication(),
            "com.kernova.convert.files",
            engine.result(o),
            o.name,
        )

    fun save(uri: Uri, folder: Boolean) {
        val initial = result ?: return
        val targets = initial.outputs.filter { it.saved.isEmpty() }
        if (targets.isEmpty() || progress != null) return
        saving = true
        work("正在保存") {
            val stored = mutableListOf<Output>()
            var saveError: String? = null
            try {
                withContext(Dispatchers.IO) {
                    val tree =
                        if (folder)
                            requireNotNull(DocumentFile.fromTreeUri(getApplication(), uri)) {
                                "无法访问该目录"
                            }
                        else null
                    targets.forEachIndexed { i, o ->
                        withContext(Dispatchers.Main) {
                            progress = Progress("保存到所选位置", i, targets.size)
                        }
                        val created = tree?.createFile(o.mime, o.name)
                        val dest =
                            if (folder) requireNotNull(created?.uri) { "无法创建文件，请换一个目录" } else uri
                        try {
                            val out = resolver.openOutputStream(dest, "wt") ?: error("无法写入文件")
                            out.use { sink ->
                                val n =
                                    engine.result(o).inputStream().use { it.copyTo(sink, 65536) }
                                check(n == o.bytes) { "写入长度与原结果不一致" }
                            }
                            val actual =
                                runCatching {
                                        created?.name
                                            ?: DocumentFile.fromSingleUri(getApplication(), dest)
                                                ?.name
                                    }
                                    .getOrNull()
                            if (stored.isEmpty() && record)
                                runCatching {
                                    resolver.takePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                    )
                                }
                            stored.add(
                                o.copy(saved = dest.toString(), displayName = actual ?: o.name)
                            )
                        } catch (e: Exception) {
                            runCatching { created?.delete() }
                            throw e
                        }
                    }
                }
            } catch (e: Exception) {
                saveError = e.readable()
            }
            val map = stored.associateBy { it.index }
            result = initial.copy(outputs = initial.outputs.map { map[it.index] ?: it })
            if (stored.isNotEmpty() && record) {
                val before = history
                history =
                    (listOf(Receipt(System.currentTimeMillis(), draft!!.tool.label, stored, grant = uri.toString())) +
                            history)
                        .take(40)
                persistHistory()
                releaseUnusedGrants(before)
            }
            if (saveError != null) error = "已保存 ${stored.size} 项，其他项可重试。$saveError"
            else message = "已保存 ${stored.size} 个文件"
        }
    }

    fun canCancel() = !saving
}
