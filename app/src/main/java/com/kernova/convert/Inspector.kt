package com.kernova.convert

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import com.kernova.kui.*
import kotlin.math.*
import kotlinx.coroutines.*

@Composable
fun ColumnScope.TextStage(engine: Engine, d: Draft) {
    val item = d.items.first()
    val doc = d.tool == Tool.DOCUMENT
    val contents by
        produceState<String?>(null, item, d.options.encoding) {
            value =
                withContext(artworkDispatcher) {
                    runCatching {
                            if (doc)
                                DocumentEngine.text(engine.source(item), item, d.options).take(5000)
                            else if (d.options.target == "ZIP")
                                d.items.joinToString("\n\n") { it.name }
                            else if (item.container.startsWith("gz"))
                                item.name.substringBeforeLast('.')
                            else
                                java.util.zip.ZipFile(engine.source(item)).use { zip ->
                                    zip.entries()
                                        .asSequence()
                                        .filterNot { it.isDirectory }
                                        .take(1000)
                                        .joinToString("\n\n") { it.name.take(220) }
                                }
                        }
                        .getOrElse { it.readable() }
                }
        }
    Column(
        Modifier.weight(1f)
            .fillMaxWidth()
            .padding(16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (doc) Color(0xfff8f9fc) else panel)
            .padding(18.dp)
            .verticalScroll(rememberScrollState())
    ) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(
                contents ?: "正在读取…",
                style = type.bodyMedium,
                color = if (doc) stage else Color.White,
            )
        }
    }
    if (doc)
        StudioHint(
            if (item.container in DocumentEngine.office) "仅提取正文重新排版，不保留插图与原版式"
            else "源文本预览 · 最多显示 5,000 个字符"
        )
}

@Composable
fun DocumentControls(d: Draft, sourceMode: Boolean, settings: (Options) -> Unit) {
    val o = d.options
    val item = d.items.first()
    if (d.tool == Tool.ARCHIVE) {
        StudioHint(
            if (o.target == "ZIP") "将 ${d.items.size} 个文件打包到同一个 ZIP" else "逐个解压到同一目录 · 重名自动编号"
        )
        StudioHint("点右上角导出，完成后选择保存位置")
    } else {
        if (sourceMode && item.container !in DocumentEngine.office) {
            StudioHint("输入编码 · 文字乱码时可手动选择")
            val enc = listOf("自动", "UTF-8", "GB18030", "UTF-16", "UTF-16LE", "Big5", "ISO-8859-1")
            KChoiceStrip(enc, enc.indexOf(o.encoding)) { settings(o.copy(encoding = enc[it])) }
        } else {
            StudioHint("输出格式")
            val targets = DocumentEngine.targets(item)
            KChoiceStrip(targets, targets.indexOf(o.target)) {
                settings(o.copy(target = targets[it]))
            }
            if (item.container == "json") StudioHint("转表格时请使用对象数组")
        }
    }
}

@Composable
fun PdfOutputs(o: Options, settings: (Options) -> Unit) {
    val formats = listOf("PDF", "PNG", "JPEG", "WEBP", "TXT")
    KChoiceStrip(formats, formats.indexOf(o.target)) { settings(o.copy(target = formats[it])) }
    when (o.target) {
        "PDF" -> {
            KChoiceStrip(listOf("合成一份", "按页拆分"), if (o.pdfSplit) 1 else 0) {
                settings(o.copy(pdfSplit = it == 1))
            }
            StudioHint("裁剪只改变可见范围，不能用于遮盖敏感信息")
        }
        "TXT" -> StudioHint("读取所选整页的文字层，包含裁剪区域外的文字。扫描件需要 OCR。")
        else -> {
            val dpi = listOf(72, 96, 150, 200, 300, 450, 600)
            KChoiceStrip(dpi.map { "$it dpi" }, dpi.indexOf(o.dpi)) {
                settings(o.copy(dpi = dpi[it]))
            }
            if (o.target != "PNG")
                StudioSlider("质量", o.quality.toFloat(), 1f..100f, "%") {
                    settings(o.copy(quality = it.roundToInt(), lossless = false))
                }
        }
    }
}

@Composable
fun RangeDialog(value: String, count: Int, dismiss: () -> Unit, apply: (String) -> Unit) {
    var input by remember { mutableStateOf(value) }
    val result = remember(input, count) { runCatching { pages(input, count) } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("选择导出页") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("按当前排列顺序导出，共 $count 页。留空表示全部。")
                OutlinedTextField(
                    input,
                    { input = it.take(30000) },
                    placeholder = { Text("例如 1,3-5,8") },
                    isError = result.isFailure,
                    maxLines = 4,
                )
                Text(
                    result.fold({ "已选 ${it.size} 页" }, { it.message.orEmpty() }),
                    color = if (result.isFailure) colors.error else studioBlue,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = result.isSuccess, onClick = { apply(input) }) { Text("应用") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutputSettings(d: Draft, dismiss: () -> Unit, apply: (Options) -> Unit, advanced: () -> Unit) {
    var o by remember { mutableStateOf(d.options) }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = panel,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Text("输出设置", style = type.titleLarge)
            if (o.target != "解压")
                OutlinedTextField(
                    o.prefix,
                    { o = o.copy(prefix = it.take(100)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("文件名或批量前缀") },
                    placeholder = { Text("留空使用默认名称") },
                    singleLine = true,
                )
            when (d.tool) {
                Tool.EDIT -> {
                    PdfOutputs(o) { o = it }
                    Note("不支持重排签名文档。交互表单可能失效，请保留原件。")
                }
                Tool.MEDIA -> MediaFormats(d.copy(options = o)) { o = it }
                Tool.DOCUMENT,
                Tool.ARCHIVE -> DocumentControls(d.copy(options = o), false) { o = it }
                else -> {
                    Note(o.summary(d.tool))
                    TextButton(
                        onClick = {
                            apply(o)
                            advanced()
                        }
                    ) {
                        Text("更多转换选项  ›")
                    }
                }
            }
            Button(
                onClick = { apply(o) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp),
            ) {
                Text("应用")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
