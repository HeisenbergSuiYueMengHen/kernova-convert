package com.kernova.convert

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kernova.kui.*

@Composable
fun Choices(title: String, labels: List<String>, selected: Int, change: (Int) -> Unit) {
    Column {
        Text(title, style = type.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { i, label ->
                FilterChip(selected == i, { change(i) }, { Text(label) }, shape = tokens.control)
            }
        }
    }
}

@Composable
fun Note(text: String, warn: Boolean = false) {
    Text(
        text,
        style = type.bodySmall,
        color = if (warn) tokens.warning else colors.onSurfaceVariant,
    )
}

fun Options.summary(t: Tool): String {
    val qualityText =
        when {
            format == Format.GIF -> "索引色"
            format in listOf(Format.JPEG, Format.HEIF, Format.AVIF) ||
                format == Format.WEBP && !lossless -> "质量 $quality%"
            else -> "无损编码"
        }
    return when (t) {
        Tool.MEDIA -> Preset.of(this).label
        Tool.DOCUMENT,
        Tool.EDIT,
        Tool.ARCHIVE -> target
        Tool.PDF ->
            "${paper.label} · ${fidelity.label} · ${if(margin==0) "无边距" else "$margin mm"} · ${background.label}"
        Tool.IMAGE ->
            "${format.name} · $qualityText · ${if(edge.isBlank()) "原尺寸" else "最长边 $edge px"}"
        Tool.PAGES -> "${format.name} · $dpi dpi · $qualityText"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KOptionsPanel(d: Draft, dismiss: () -> Unit, apply: (Options) -> Unit) {
    var o by remember { mutableStateOf(d.options) }
    val pdf = d.tool == Tool.PDF
    val images = d.tool == Tool.IMAGE
    val invalid = images && o.edge.isNotEmpty() && (o.edge.toIntOrNull() ?: 0) !in 1..30000
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("转换设置", style = type.titleLarge, modifier = Modifier.weight(1f))
            TextButton(
                onClick = {
                    o =
                        Options(
                            range = o.range,
                            background = if (images) Backdrop.TRANSPARENT else Backdrop.WHITE,
                        )
                }
            ) {
                Text("恢复默认")
            }
        }
        Column(
            Modifier.fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (pdf) {
                Choices("纸张", Paper.entries.map { it.label }, o.paper.ordinal) {
                    o = o.copy(paper = Paper.entries[it], margin = if (it == 0) 0 else 10)
                }
                if (o.paper != Paper.FIT)
                    Choices("页面方向", Direction.entries.map { it.label }, o.direction.ordinal) {
                        o = o.copy(direction = Direction.entries[it])
                    }
                val margins = listOf(0, 5, 10, 15, 20)
                Choices("页边距 · 毫米", margins.map { it.toString() }, margins.indexOf(o.margin)) {
                    o = o.copy(margin = margins[it])
                }
                Choices("清晰度", Fidelity.entries.map { it.label }, o.fidelity.ordinal) {
                    o =
                        o.copy(
                            fidelity = Fidelity.entries[it],
                            background =
                                if (it == 2 && o.background == Backdrop.TRANSPARENT) Backdrop.WHITE
                                else o.background,
                        )
                }
                Note(
                    when (o.fidelity) {
                        Fidelity.CLEAR -> "保留原始像素，无损压缩，适合截图和细小文字。"
                        Fidelity.BALANCED -> "最长边按纸张约 150 dpi 缩小，不放大原图。"
                        Fidelity.SMALL -> "约 96 dpi，使用有损 JPEG，细小文字可能模糊。"
                    },
                    o.fidelity == Fidelity.SMALL,
                )
            } else {
                val formats = Format.entries.filter { it.available() }
                Choices("输出格式", formats.map { it.name }, formats.indexOf(o.format)) {
                    val f = formats[it]
                    o =
                        o.copy(
                            format = f,
                            background =
                                if (!f.alpha || !images) Backdrop.WHITE else Backdrop.TRANSPARENT,
                        )
                }
                if (!images) {
                    val resolutions = listOf(72, 150, 300)
                    Choices("分辨率", resolutions.map { "$it dpi" }, resolutions.indexOf(o.dpi)) {
                        o = o.copy(dpi = resolutions[it])
                    }
                    val p = d.items.first()
                    val w = (p.w * o.dpi / 72.0).toLong()
                    val h = (p.h * o.dpi / 72.0).toLong()
                    Note("首页约 $w × $h 像素，像素缓冲约 ${sizeLabel(w*h*4)}。整页渲染，白色背景。")
                }
                if (o.format == Format.WEBP)
                    Choices("编码", listOf("无损", "有损"), if (o.lossless) 0 else 1) {
                        o = o.copy(lossless = it == 0)
                    }
                if (
                    o.format in listOf(Format.JPEG, Format.HEIF, Format.AVIF) ||
                        (o.format == Format.WEBP && !o.lossless)
                ) {
                    Text("图片质量   ${o.quality}%", style = type.titleSmall)
                    Slider(
                        o.quality.toFloat(),
                        { o = o.copy(quality = it.toInt()) },
                        valueRange = 1f..100f,
                    )
                    Note(
                        "有损压缩会丢失部分细节。" +
                            if (images && o.format == Format.JPEG) "透明区域将使用所选底色。" else "",
                        true,
                    )
                }
                if (images)
                    OutlinedTextField(
                        o.edge,
                        { v -> if (v.length <= 5 && v.all { it.isDigit() }) o = o.copy(edge = v) },
                        label = { Text("最长边 · 像素") },
                        placeholder = { Text("留空保持原尺寸") },
                        isError = invalid,
                        supportingText = {
                            Note(if (invalid) "请输入 1 至 30000" else "保留宽高比例，只缩小不放大。", invalid)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = tokens.control,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
            }
            if (images || pdf) {
                val backgrounds =
                    Backdrop.entries.filter {
                        it != Backdrop.TRANSPARENT ||
                            (pdf && o.fidelity != Fidelity.SMALL || images && o.format.alpha)
                    }
                Choices(
                    if (pdf) "页面背景" else "图片背景",
                    backgrounds.map { it.label },
                    backgrounds.indexOf(o.background),
                ) {
                    o = o.copy(background = backgrounds[it])
                }
                if (pdf && o.background == Backdrop.TRANSPARENT) Note("透明区域会保留，部分 PDF 阅读器仍会显示白色纸张。")
            }
            OutlinedTextField(
                o.prefix,
                { o = o.copy(prefix = it.take(48)) },
                Modifier.fillMaxWidth(),
                singleLine = true,
                shape = tokens.control,
                label = { Text(if (pdf) "文档名称" else "文件名前缀") },
                placeholder = { Text(if (pdf) "图片合并" else "留空沿用原文件名") },
            )
            Note("输出会重新编码，不复制源文件定位等元数据。")
        }
        Button(
            onClick = { apply(o) },
            enabled = !invalid,
            shape = tokens.control,
            modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 52.dp),
        ) {
            Text("应用设置")
        }
    }
}
