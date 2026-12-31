package com.kernova.convert

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.kernova.kui.*
import java.text.DateFormat
import java.util.Date

@Composable
fun Tasks(
    vm: Workspace,
    save: () -> Unit,
    share: (List<Output>) -> Unit,
    open: (Output) -> Unit,
    edit: () -> Unit,
) {
    val d = vm.draft
    val p = vm.progress
    val r = vm.result
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (p != null)
            item {
                KTaskRow(
                    d?.tool?.label ?: "导入文件",
                    p.text,
                    p.done,
                    p.total,
                    p.stopping,
                    if (vm.canCancel()) vm::stop else null,
                )
                Spacer(Modifier.height(12.dp))
                Note("请保持应用在前台。中断后可从草稿重新开始。")
            }
        else if (d == null)
            item {
                KPanel {
                    KStatePanel(Glyph.Tasks, "暂无任务", "选择文件后，在这里查看转换进度和结果。", "去选文件") { vm.tab = 0 }
                }
            }
        else if (r == null)
            item {
                KPanel {
                    KToolEntry(
                        when (d.tool) {
                            Tool.MEDIA ->
                                if (Preset.of(d.options).audio) Glyph.Audio else Glyph.Video
                            Tool.IMAGE -> Glyph.Image
                            Tool.ARCHIVE -> Glyph.Zip
                            else -> Glyph.File
                        },
                        d.tool.label + " · 草稿",
                        "${d.items.size} ${if(d.tool==Tool.EDIT) "页" else "个文件"} · ${d.options.summary(d.tool)}",
                    ) {
                        vm.edit()
                    }
                    Button(
                        onClick = vm::edit,
                        modifier =
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 16.dp),
                        shape = tokens.control,
                    ) {
                        Text("继续编辑")
                    }
                }
            }
        else {
            val list = r.outputs
            val left = list.count { it.saved.isBlank() }
            val failed = r.errors.size
            val label =
                when {
                    list.isEmpty() -> "转换未完成"
                    failed > 0 -> "${list.size} 项成功，$failed 项失败"
                    left == 0 -> "已保存 ${list.size} 个文件"
                    left < list.size -> "还有 $left 项待保存"
                    else -> "转换完成 · 待保存"
                }
            item {
                KResultPanel(
                    label,
                    d.tool.label +
                        "  ·  " +
                        (when (d.tool) {
                            Tool.PDF -> "${d.items.size} 页"
                            Tool.IMAGE,
                            Tool.PAGES -> "${list.size} 张"
                            else -> "${list.size} 个文件"
                        }) +
                        "  ·  " +
                        sizeLabel(list.sumOf { it.bytes }),
                    failed == 0,
                ) {
                    if (left > 0) {
                        Button(
                            onClick = save,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            shape = tokens.control,
                        ) {
                            Text(
                                if (left > 1) "保存 $left 个文件到文件夹"
                                else
                                    "保存 " +
                                        list
                                            .first { it.saved.isBlank() }
                                            .name
                                            .substringAfterLast('.')
                                            .uppercase()
                            )
                        }
                    }
                    if (list.isNotEmpty())
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (list.size == 1)
                                FilledTonalButton(
                                    onClick = { open(list.single()) },
                                    modifier = Modifier.weight(1f),
                                    shape = tokens.control,
                                ) {
                                    Text("打开")
                                }
                            OutlinedButton(
                                onClick = { share(list) },
                                modifier = Modifier.weight(1f),
                                shape = tokens.control,
                            ) {
                                KIcon(Glyph.Share, modifier = Modifier.size(18.dp))
                                Text(if (list.size > 1) " 全部分享" else " 分享")
                            }
                        }
                    Row {
                        if (failed > 0)
                            TextButton(onClick = { vm.runConversion(true) }) { Text("重试失败项") }
                        TextButton(onClick = edit) { Text("返回编辑") }
                    }
                }
            }
            if (failed > 0) {
                item { Text("失败项", style = type.titleMedium) }
                items(r.errors) { issue ->
                    KPanel {
                        Text(
                            "第 ${issue.index+1} 项 · ${issue.message}",
                            color = colors.error,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
            if (list.isNotEmpty()) {
                item { Text("输出文件", style = type.titleMedium) }
                items(list, key = { it.index }) { o ->
                    OutputRow(o, { open(o) }, { share(listOf(o)) })
                }
                item { Note("临时结果留在应用内，清除或替换任务时会删除。另存的文件不受影响。") }
            }
        }
    }
}

@Composable
private fun OutputRow(o: Output, open: () -> Unit, share: () -> Unit) {
    Surface(onClick = open, shape = tokens.control, color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KBadge(mimeIcon(o.mime), side = 40)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    o.displayName,
                    style = type.titleSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Note(sizeLabel(o.bytes) + " · " + if (o.saved.isEmpty()) "待保存" else "已保存")
                if (o.saved.isNotEmpty()) {
                    val location =
                        o.saved.toUri().lastPathSegment.orEmpty().substringBeforeLast('/', "")
                    if (location.isNotBlank()) Note(location.replace("primary:", "内部存储 / "))
                }
            }
            KButtonIcon(Glyph.Share, "分享 ${o.displayName}", action = share)
        }
    }
}

@Composable
fun History(vm: Workspace, open: (Output) -> Unit, share: (List<Output>) -> Unit) {
    var expanded by remember { mutableLongStateOf(-1L) }
    var ask by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (vm.history.isEmpty())
            item {
                KPanel {
                    KStatePanel(
                        Glyph.History,
                        "暂无记录",
                        if (vm.record) "保存成功的文件会显示在这里。" else "历史记录已关闭，可在设置中开启。",
                        "返回工具",
                    ) {
                        vm.tab = 0
                    }
                }
            }
        else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "最近 ${vm.history.size} 次保存",
                        style = type.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { ask = true }) { Text("清空记录") }
                }
            }
            vm.history.forEach { receipt ->
                item {
                    KPanel {
                        KToolEntry(
                            mimeIcon(receipt.outputs.first().mime),
                            "${receipt.label} · ${receipt.outputs.size} 项",
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(receipt.time)),
                        ) {
                            expanded = if (expanded == receipt.time) -1 else receipt.time
                        }
                    }
                }
                if (expanded == receipt.time)
                    items(receipt.outputs) { output ->
                        OutputRow(output, { open(output) }, { share(listOf(output)) })
                    }
            }
        }
    }
    if (ask)
        Confirm("清空历史记录？", "不会删除已经保存的原件和转换文件。", "清空", { ask = false }) {
            vm.clearHistory()
            ask = false
        }
}

@Composable
fun Settings(vm: Workspace) {
    var notices by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    if (notices) {
        val licenses by
            produceState("读取中…") {
                value =
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        listOf("Libraries.txt", "Apache-2.0.txt", "Codecs.txt").joinToString(
                            "\n"
                        ) { file ->
                            context.assets.open(file).bufferedReader().use { it.readText() }
                        }
                    }
            }
        AlertDialog(
            onDismissRequest = { notices = false },
            title = { Text("开源许可") },
            text = {
                val paragraphs = remember(licenses) { licenses.split("\n\n") }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(paragraphs) { Text(it, style = type.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { notices = false }) { Text("关闭") } },
        )
    }
    Column(
        Modifier.fillMaxSize()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        KPanel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Choices("主题", listOf("跟随系统", "浅色", "深色"), vm.appearance) { vm.settings(theme = it) }
                if (Build.VERSION.SDK_INT >= 31)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("使用系统动态配色", modifier = Modifier.weight(1f))
                        Switch(vm.dynamic, { vm.settings(useDynamic = it) })
                    }
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("记录保存历史", modifier = Modifier.weight(1f))
                    Switch(vm.record, { vm.settings(keep = it) })
                }
                Note("最多保留最近 40 次保存记录。关闭后不再新增，可在历史页清空已有记录。")
            }
        }
        KPanel {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KBadge(Glyph.Shield)
                Text("本机处理与隐私", style = type.titleMedium)
                Note("仅手动在线检查更新时访问 GitHub。导入文件、草稿和待保存的结果保存在应用私有空间。可在任务页清除。")
                Note("如果选择云盘中的文件或保存到云目录，系统文件提供方可能联网。需要完全离线时请选择本地目录。")
            }
        }
        TextButton(onClick = { notices = true }) { Text("查看开源许可") }
        com.kernova.updates.UpdateRow(
            com.kernova.updates.UpdateSource(
                "HeisenbergSuiYueMengHen/kernova-convert",
                "Kernova-Convert",
            )
        )
    }
}

private fun mimeIcon(mime: String): Glyph =
    when (mime.substringBefore('/')) {
        "video" -> Glyph.Video
        "audio" -> Glyph.Audio
        "image" -> Glyph.Image
        "text" -> Glyph.Text
        else -> if (mime == "application/zip") Glyph.Zip else Glyph.File
    }
