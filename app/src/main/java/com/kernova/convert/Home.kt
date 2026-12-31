package com.kernova.convert

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.kernova.kui.*

@Composable
fun HomeHeader(settings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KLogo()
        Spacer(Modifier.width(10.dp))
        if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.23f) {
            Text(
                "Convert",
                fontWeight = FontWeight.Bold,
                style = type.titleMedium,
                modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                "Kernova",
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                letterSpacing = (-.7).sp,
            )
            Text(
                " Convert",
                fontWeight = FontWeight.Medium,
                fontSize = 20.sp,
                color = colors.primary,
                letterSpacing = (-.6).sp,
                modifier = Modifier.weight(1f),
            )
        }
        IconButton(onClick = settings, modifier = Modifier.size(48.dp)) {
            KIcon(Glyph.Settings, "设置", tint = colors.onBackground)
        }
    }
}

@Composable
fun Home(choose: (Request) -> Unit, hasDraft: Boolean, toTask: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 740.dp
        val narrow =
            maxWidth < 355.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.35f
        val inset = if (maxWidth < 360.dp) 16.dp else tokens.inset
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = inset)
                .padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (wide) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Hero(false) { choose(Request.PDF) }
                        PairTools(choose, false)
                    }
                    Column(
                        Modifier.weight(.92f),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Shortcuts(choose)
                    }
                }
            } else {
                Hero(narrow) { choose(Request.PDF) }
                PairTools(
                    choose,
                    narrow && androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.35f,
                )
                Shortcuts(choose)
            }
            if (hasDraft)
                KPanel { KToolEntry(Glyph.Tasks, "查看当前任务", "继续编辑或保存转换结果", action = toTask) }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                KIcon(Glyph.Shield, modifier = Modifier.size(15.dp), tint = colors.onSurfaceVariant)
                Spacer(Modifier.width(5.dp))
                Text("文件仅在本机处理", style = type.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Shortcuts(choose: (Request) -> Unit) {
    val items =
        listOf(
            Triple("PDF 转图片", Glyph.Pages, Request.PAGES),
            Triple("合并 PDF", Glyph.Plus, Request.MERGE),
            Triple("拆分 PDF", Glyph.Scissors, Request.SPLIT),
            Triple("裁剪图片", Glyph.Crop, Request.CROP),
            Triple("压缩图片", Glyph.Compress, Request.COMPRESS),
            Triple("调整尺寸", Glyph.Resize, Request.RESIZE),
            Triple("提取音频", Glyph.Audio, Request.SOUND),
            Triple("视频转 GIF", Glyph.Video, Request.GIF),
            Triple("文档转换", Glyph.Text, Request.DOCUMENT),
            Triple("打包 ZIP", Glyph.Zip, Request.PACK),
            Triple("解压文件", Glyph.Folder, Request.UNPACK),
            Triple("字幕转换", Glyph.Swap, Request.DOCUMENT),
        )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("快捷工具", style = type.titleMedium, modifier = Modifier.weight(1f))
        Text(
            "全部文件  ›",
            color = colors.primary,
            style = type.bodyMedium,
            modifier = Modifier.clickable { choose(Request.AUTO) }.padding(vertical = 8.dp),
        )
    }
    KPanel {
        val cols = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f) 2 else 4
        items.chunked(cols).forEachIndexed { n, row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEachIndexed { idx, (name, icon, req) ->
                    Column(
                        Modifier.weight(1f).clickable { choose(req) }.padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        KIcon(
                            icon,
                            modifier = Modifier.size(23.dp),
                            tint =
                                when ((n * cols + idx) / 3) {
                                    0 -> accent(1)
                                    1 -> accent(0)
                                    2 -> accent(2)
                                    else -> colors.primary
                                },
                        )
                        Text(
                            name,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            if (n < items.size / cols - 1)
                HorizontalDivider(
                    Modifier.padding(horizontal = 14.dp),
                    color = colors.outlineVariant,
                )
        }
    }
}

@Composable
private fun accent(i: Int): Color =
    if (tokens.dark) listOf(0xffc3afff, 0xffffa08d, 0xff75dbc3, 0xffffc385)[i].let(::Color)
    else listOf(0xff7250d9, 0xffd94b43, 0xff00866f, 0xffbc6609)[i].let(::Color)

@Composable
private fun PairTools(choose: (Request) -> Unit, stack: Boolean) {
    val titles = listOf("PDF 编辑", "图片转换", "视频转换", "音频转换")
    val hints = listOf("整理 · 裁剪 · 标注", "PNG · JPG · HEIC", "MP4 · MOV · MKV", "MP3 · FLAC · WAV")
    val icons = listOf(Glyph.Pen, Glyph.Image, Glyph.Video, Glyph.Audio)
    val req = listOf(Request.EDIT, Request.IMAGE, Request.VIDEO, Request.AUDIO)
    val tints = listOf(accent(1), accent(0), colors.primary, accent(2))
    if (stack)
        KPanel {
            titles.indices.forEach { i ->
                KToolEntry(icons[i], titles[i], hints[i], tints[i]) { choose(req[i]) }
            }
        }
    else
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (pair in titles.indices.chunked(2)) Row(
                Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { i ->
                    SmallTool(titles[i], hints[i], icons[i], tints[i]) { choose(req[i]) }
                }
            }
        }
}

@Composable
private fun RowScope.SmallTool(
    title: String,
    hint: String,
    icon: Glyph,
    tint: Color,
    onTap: () -> Unit,
) {
    Surface(
        onClick = onTap,
        modifier = Modifier.weight(1f).fillMaxHeight(),
        color = colors.surface,
        shape = tokens.panel,
    ) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 11.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                KBadge(icon, tint, 38)
                KIcon(Glyph.UpRight, modifier = Modifier.size(18.dp), tint = colors.outline)
            }
            Spacer(Modifier.height(9.dp))
            Text(title, style = type.titleMedium)
            Spacer(Modifier.height(3.dp))
            Text(hint, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun Hero(narrow: Boolean, action: () -> Unit) {
    val dark = tokens.dark
    val brush =
        if (dark) listOf(Color(0xff182f53), Color(0xff204073))
        else listOf(Color(0xffe7f2ff), Color(0xffcbdeff))
    val fg = if (dark) Color.White else Color(0xff112d59)
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(brush))
            .clickable(onClick = action)
    ) {
        val art = if (narrow) .35f else .46f
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.align(Alignment.CenterEnd)
                    .fillMaxWidth(art)
                    .widthIn(max = 230.dp)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                PdfArt()
            }
        }
        Column(
            Modifier.fillMaxWidth(1f - art + .07f)
                .padding(start = if (narrow) 16.dp else 22.dp, top = 18.dp, bottom = 18.dp)
        ) {
            Text(
                "图片转 PDF",
                fontSize = if (narrow) 22.sp else 25.sp,
                lineHeight = 33.sp,
                fontWeight = FontWeight.Bold,
                color = fg,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "多张图片合成一份文档",
                style = type.bodyMedium,
                color = if (dark) Color(0xffc2d8f9) else Color(0xff3b577d),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.heightIn(min = 48.dp)
                    .background(Color(0xff1553bb), RoundedCornerShape(14.dp))
                    .padding(horizontal = 17.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("选择图片", style = type.labelLarge, color = Color.White)
                Spacer(Modifier.width(9.dp))
                KIcon(Glyph.Arrow, modifier = Modifier.size(18.dp), tint = Color.White)
            }
        }
    }
}

// Original illustration in a square reference grid. All lettering is drawn as paths.
@Composable
private fun PdfArt() {
    Canvas(Modifier.aspectRatio(1f).padding(end = 4.dp)) {
        scale(size.minDimension / 180f, pivot = Offset.Zero) {
            fun rect(c: Color, x: Float, y: Float, w: Float, h: Float, r: Float = 4f) =
                drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r))
            fun star(x: Float, y: Float, r: Float, tint: Color) {
                drawPath(
                    Path().apply {
                        moveTo(x, y - r)
                        quadraticTo(x + 1, y - 1, x + r, y)
                        quadraticTo(x + 1, y + 1, x, y + r)
                        quadraticTo(x - 1, y + 1, x - r, y)
                        quadraticTo(x - 1, y - 1, x, y - r)
                    },
                    tint,
                )
            }
            drawCircle(Color.White.copy(.17f), 77f, Offset(96f, 91f))
            drawCircle(Color.White.copy(.58f), 71f, Offset(96f, 91f), style = Stroke(1f))
            rotate(-14f, Offset(67f, 89f)) {
                for (i in 1..6) rect(
                    Color(0xff365ba8).copy(.033f),
                    16f - i,
                    39f + i,
                    98f + i * 2,
                    103f,
                    13f,
                )
                rect(Color.White, 16f, 35f, 99f, 103f, 12f)
                val shape =
                    Path().apply {
                        addRoundRect(RoundRect(Rect(23f, 42f, 108f, 119f), CornerRadius(7f)))
                    }
                clipPath(shape) {
                    drawRect(
                        Brush.verticalGradient(
                            listOf(Color(0xff5a9cff), Color(0xffc8e8ff)),
                            42f,
                            115f,
                        )
                    )
                    drawCircle(Color(0xffffdf77), 10f, Offset(46f, 63f))
                    drawPath(
                        Path().apply {
                            moveTo(22f, 103f)
                            lineTo(51f, 78f)
                            quadraticTo(56f, 74f, 60f, 79f)
                            lineTo(98f, 115f)
                            lineTo(98f, 122f)
                            lineTo(22f, 122f)
                        },
                        Color(0xff4882e7),
                    )
                    drawPath(
                        Path().apply {
                            moveTo(16f, 120f)
                            lineTo(77f, 74f)
                            quadraticTo(82f, 70f, 85f, 74f)
                            lineTo(114f, 101f)
                            lineTo(114f, 124f)
                            lineTo(16f, 124f)
                        },
                        Color(0xff2056bc),
                    )
                }
            }
            rotate(10f, Offset(114f, 99f)) {
                for (i in 1..7) rect(
                    Color(0xff173b8d).copy(.028f),
                    74f - i,
                    49f + i,
                    81f + i * 1.5f,
                    103f,
                    11f,
                )
                drawPath(
                    Path().apply {
                        moveTo(85f, 44f)
                        lineTo(130f, 44f)
                        lineTo(155f, 69f)
                        lineTo(155f, 139f)
                        quadraticTo(155f, 150f, 144f, 150f)
                        lineTo(85f, 150f)
                        quadraticTo(74f, 150f, 74f, 139f)
                        lineTo(74f, 55f)
                        quadraticTo(74f, 44f, 85f, 44f)
                    },
                    Brush.verticalGradient(listOf(Color.White, Color(0xffeef5ff))),
                )
                drawPath(
                    Path().apply {
                        moveTo(130f, 44f)
                        lineTo(130f, 61f)
                        quadraticTo(130f, 69f, 138f, 69f)
                        lineTo(155f, 69f)
                    },
                    Color(0xffa2c4ff),
                )
                rect(Color(0xffb4caf0), 86f, 78f, 50f, 5f)
                rect(Color(0xffccdafa), 86f, 89f, 39f, 5f)
                rect(Color(0xffff525a), 64f, 104f, 71f, 31f, 7f)
                val word =
                    Path().apply {
                        moveTo(79f, 126f)
                        lineTo(79f, 113f)
                        lineTo(85f, 113f)
                        cubicTo(91f, 113f, 91f, 121f, 85f, 121f)
                        lineTo(79f, 121f)
                        moveTo(95f, 113f)
                        lineTo(95f, 126f)
                        lineTo(99f, 126f)
                        cubicTo(108f, 126f, 108f, 113f, 99f, 113f)
                        close()
                        moveTo(112f, 126f)
                        lineTo(112f, 113f)
                        lineTo(121f, 113f)
                        moveTo(112f, 119f)
                        lineTo(119f, 119f)
                    }
                drawPath(
                    word,
                    Color.White,
                    style = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            star(132f, 23f, 9f, Color(0xff4a87fa))
            star(15f, 128f, 8f, Color.White)
            star(164f, 97f, 6f, Color.White)
            drawCircle(Color(0xff77aaff), 3f, Offset(40f, 154f))
        }
    }
}
