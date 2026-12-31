package com.kernova.convert

import android.graphics.ColorMatrixColorFilter
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.kernova.kui.*
import kotlin.math.*
import kotlinx.coroutines.*
import sh.calvin.reorderable.*

fun Crop.rect() = Rect(l, t, r, b)

fun Rect.asCrop() =
    Crop(
        left.coerceIn(0f, 1f),
        top.coerceIn(0f, 1f),
        right.coerceIn(0f, 1f),
        bottom.coerceIn(0f, 1f),
    )

fun fitRatio(ratio: Float, imageRatio: Float): Crop {
    if (ratio == 0f) return Crop()
    val fraction = ratio / imageRatio
    val w = min(fraction, 1f)
    val h = min(1 / fraction, 1f)
    return Crop((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
}

@Composable
fun CropInspector(s: Source, revise: (Source) -> Unit, rotate: () -> Unit) {
    if (s.kind == Kind.AUDIO) {
        StudioHint("音频没有可裁剪的画面")
        return
    }
    val ratios = listOf(0f, 1f, 3f / 4, 4f / 3, 9f / 16, 16f / 9, 2f / 3, 3f / 2)
    val current =
        if (!s.crop.active) 0 else ratios.indexOfFirst { abs(s.w.toFloat() / s.h - it) < .005f }
    var sizing by remember(s.id) { mutableStateOf(false) }
    if(sizing) CropBounds(s, { sizing=false }) { revise(s.copy(crop=it)); sizing=false }
    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
        TextButton(onClick={sizing=true},modifier=Modifier.weight(1f)) {
            KIcon(Glyph.Resize,"精确裁剪",tint=studioBlue)
            Spacer(Modifier.width(8.dp))
            Text("${s.w} × ${s.h} ${if(s.page>=0)"pt" else "px"}",style=type.titleSmall,color=Color.White)
        }
        if (s.kind != Kind.VIDEO) KButtonIcon(Glyph.Rotate,"旋转",action=rotate)
        KButtonIcon(Glyph.Undo,"重置裁剪",s.crop.active) { revise(s.copy(crop=Crop())) }
    }
    KChoiceStrip(listOf("原始", "1:1", "3:4", "4:3", "9:16", "16:9", "2:3", "3:2"), current) {
        revise(s.copy(crop = fitRatio(ratios[it], s.fullW.toFloat() / s.fullH)))
    }
}

@Composable
fun CropCanvas(
    bitmap: ImageBitmap,
    s: Source,
    cropping: Boolean,
    bg: Backdrop,
    update: (Source) -> Unit,
    modifier: Modifier,
    adjust: Options? = null,
    pen: Color? = null,
    thickness: Float = .007f,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val c = if (cropping) Crop() else s.crop
        val ratio = bitmap.width.toFloat() * c.width / (bitmap.height * c.height)
        val width = minOf(maxWidth, maxHeight * ratio)
        val height = minOf(maxHeight, maxWidth / ratio)
        val fx =
            remember(adjust) {
                adjust?.let { ColorMatrixColorFilter(colorAdjust(it)).asComposeColorFilter() }
            }
        Box(Modifier.size(width, height)) {
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                if (bg == Backdrop.TRANSPARENT) {
                    drawRect(Color(0xfffafafa))
                    val step = 10.dp.toPx()
                    for (y in 0..(size.height / step).toInt()) for (x in
                        0..(size.width / step).toInt()) if ((x + y) % 2 == 0)
                        drawRect(Color(0xffe3e6ec), Offset(x * step, y * step), Size(step, step))
                } else drawRect(Color(bg.argb))
                drawImage(
                    bitmap,
                    srcOffset =
                        IntOffset(
                            (bitmap.width * c.l).roundToInt(),
                            (bitmap.height * c.t).roundToInt(),
                        ),
                    srcSize =
                        IntSize(
                            max(1, (bitmap.width * c.width).roundToInt()),
                            max(1, (bitmap.height * c.height).roundToInt()),
                        ),
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                    colorFilter = fx,
                )
            }
            if (s.ink.isNotEmpty() || pen != null) {
                val factor = min(s.fullW, s.fullH) / min(s.fullW * c.width, s.fullH * c.height)
                val lines =
                    remember(s.ink, s.turn, c) {
                        s.ink.map { stroke ->
                            KStroke(
                                stroke.xy.chunked(2).map { point ->
                                    val (x, y) = rotatedPoint(point[0], point[1], s.turn)
                                    Offset((x - c.l) / c.width, (y - c.t) / c.height)
                                },
                                Color(stroke.color),
                                stroke.thickness * factor,
                            )
                        }
                    }
                KInkLayer(lines, pen ?: Color.Black, thickness * factor, pen != null) { points ->
                    val xy =
                        points.flatMap { p ->
                            val (x, y) =
                                rotatedPoint(c.l + p.x * c.width, c.t + p.y * c.height, -s.turn)
                            listOf(x, y)
                        }
                    if (pen != null) update(s.copy(ink = s.ink + Ink(pen.toArgb(), thickness, xy)))
                }
            }
            if (cropping)
                KCropOverlay(s.crop.rect(), Modifier.fillMaxSize()) {
                    update(s.copy(crop = it.asCrop()))
                }
        }
    }
}

@Composable
fun ColumnScope.Artwork(
    engine: Engine,
    d: Draft,
    s: Source,
    cropping: Boolean,
    update: (Source) -> Unit,
    toggle: () -> Unit,
    full: Boolean,
    pen: Color?,
    thickness: Float,
) {
    val raw = s.copy(crop = Crop(), ink = emptyList())
    val key = raw.id + raw.key + raw.turn + raw.mirror
    val image by
        produceState<Result<ImageBitmap>?>(null, key) {
            value = null
            value =
                withContext(artworkDispatcher) {
                    runCatching {
                        engine.preview(raw, raw.page.coerceAtLeast(0), 1920).asImageBitmap()
                    }
                }
        }
    val bitmap = image?.getOrNull()
    var scale by remember(key, cropping) { mutableFloatStateOf(1f) }
    var pan by remember(key, cropping) { mutableStateOf(Offset.Zero) }
    val paper =
        if (!cropping && d.tool == Tool.PDF) runCatching { sheet(s, d.options) }.getOrNull()
        else null
    val bg = if (d.tool == Tool.EDIT) Backdrop.WHITE else d.options.background
    Box(
        Modifier.weight(1f)
            .fillMaxWidth()
            .clipToBounds()
            .background(Brush.radialGradient(listOf(Color(0xff232c3d), stage), radius = 1200f))
            .then(
                if (cropping || pen != null) Modifier
                else
                    Modifier.pointerInput(key) {
                            detectTapGestures(
                                onDoubleTap = {
                                    scale = if (scale > 1) 1f else 2.2f
                                    pan = Offset.Zero
                                },
                                onTap = { toggle() },
                            )
                        }
                        .transformable(
                            rememberTransformableState { z, offset, _ ->
                                scale = (scale * z).coerceIn(1f, 6f)
                                pan = if (scale <= 1f) Offset.Zero else pan + offset
                            }
                        )
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(if (full) 0.dp else 19.dp).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                },
                contentAlignment = Alignment.Center,
            ) {
                val ratio = paper?.let { it.w.toFloat() / it.h }
                val frame =
                    if (ratio == null) Modifier.fillMaxSize()
                    else
                        Modifier.size(
                                minOf(maxWidth, maxHeight * ratio),
                                minOf(maxHeight, maxWidth / ratio),
                            )
                            .shadow(10.dp)
                            .background(Color(bg.argb))
                Box(frame, contentAlignment = Alignment.Center) {
                    val bounds =
                        if (paper == null) Modifier.fillMaxSize()
                        else
                            Modifier.fillMaxWidth(paper.imageW / paper.w)
                                .fillMaxHeight(paper.imageH / paper.h)
                    CropCanvas(bitmap, s, cropping, bg, update, bounds, d.options, pen, thickness)
                }
            }
            if (!cropping && pen == null)
                IconButton(
                    onClick = toggle,
                    modifier =
                        Modifier.align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .background(Color(0xaa111723), CircleShape),
                ) {
                    KIcon(
                        if (full) Glyph.Close else Glyph.Resize,
                        "切换全屏",
                        tint = Color.White,
                        modifier = Modifier.size(19.dp),
                    )
                }
        } else if (image == null) CircularProgressIndicator(Modifier.size(27.dp))
        else Text("无法预览 · ${image?.exceptionOrNull()?.readable()}", color = Color.White)
    }

    if (!cropping && d.tool == Tool.PDF && paper == null) StudioHint("超长图片请改用固定纸张")
}

@Composable
fun Thumb(engine: Engine, s: Source, modifier: Modifier, edge: Int = 160) {
    if (s.kind in listOf(Kind.AUDIO, Kind.DOCUMENT, Kind.ARCHIVE)) {
        Box(modifier, contentAlignment = Alignment.Center) {
            KIcon(if (s.audio) Glyph.Audio else Glyph.File, tint = studioBlue)
        }
        return
    }
    val bm by
        produceState<ImageBitmap?>(null, s, edge) {
            value = null
            value =
                withContext(artworkDispatcher) {
                    runCatching { engine.preview(s, s.page.coerceAtLeast(0), edge).asImageBitmap() }
                        .getOrNull()
                }
        }
    Box(modifier, contentAlignment = Alignment.Center) {
        bm?.let { Image(it, null, Modifier.fillMaxSize()) }
            ?: KIcon(Glyph.Image, tint = secondaryInk, modifier = Modifier.size(16.dp))
    }
}

@Composable
fun PageStrip(
    engine: Engine,
    d: Draft,
    index: Int,
    select: (Int) -> Unit,
    append: (() -> Unit)?,
    grid: (() -> Unit)?,
    togglePage: ((Int) -> Unit)?,
) {
    val ls = rememberLazyListState()
    val selected =
        remember(d.options.range, d.items.size) {
            runCatching { pages(d.options.range, d.items.size).toSet() }.getOrNull()
        }
    LaunchedEffect(index, d.items.size) {
        if (ls.layoutInfo.visibleItemsInfo.none { it.index == index })
            ls.animateScrollToItem(max(0, index - 1))
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (grid != null)
            Column(
                Modifier.widthIn(min = 54.dp).heightIn(min=48.dp)
                    .clip(tokens.control)
                    .clickable(onClick = grid)
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                KIcon(Glyph.Tools, "页面管理", tint = secondaryInk, modifier = Modifier.size(19.dp))
                Text(
                    "${index+1}/${d.items.size}",
                    color = Color.White,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                )
            }
        LazyRow(
            Modifier.weight(1f),
            state = ls,
            contentPadding = PaddingValues(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(d.items, key = { _, s -> s.id }) { j, s ->
                val active = j == index
                val width by
                    animateDpAsState(
                        if (active) 54.dp else 48.dp,
                        spring(.65f, 460f),
                        label = "page",
                    )
                Box(
                    Modifier.width(width)
                        .height(57.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xff303948))
                        .border(
                            if (active) 2.dp else .5.dp,
                            if (active) studioBlue else Color(0xff485062),
                            RoundedCornerShape(9.dp),
                        )
                        .clickable {
                            select(j)
                            togglePage?.invoke(j + 1)
                        }
                        .semantics {
                            contentDescription = "第 ${j+1} 项 ${s.name}"
                            this.selected = active
                        }
                        .alpha(if (selected == null || j + 1 in selected) 1f else .34f)
                ) {
                    Thumb(engine, s, Modifier.fillMaxSize().padding(4.dp))
                    if (togglePage != null && selected?.contains(j + 1) == true)
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .padding(2.dp)
                                .size(17.dp)
                                .background(Color(0xff2867dc), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            KIcon(Glyph.Done, "已选", Modifier.size(13.dp), Color.White)
                        }
                }
            }
        }
        if (append != null) KButtonIcon(Glyph.Plus, "追加文件", action = append)
    }
    HorizontalDivider(color = Color(0xff2d3645))
}

@Composable
fun Organize(vm: Workspace, d: Draft, select: (Int) -> Unit, append: () -> Unit) {
    val state = rememberLazyGridState()
    val reorder =
        rememberReorderableLazyGridState(state) { from, to ->
            vm.reorder(from.key as String, to.index)
        }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var jump by remember { mutableStateOf<Source?>(null) }
    var menu by remember { mutableStateOf<Source?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "共 ${d.items.size} 项",
                Modifier.weight(1f),
                color = secondaryInk,
                style = type.bodyMedium,
            )
            TextButton(
                onClick = {
                    vm.update(
                        d.copy(items = d.items.reversed(), options = d.options.copy(range = ""))
                    )
                }
            ) {
                Text("倒序")
            }
            TextButton(
                onClick = {
                    vm.update(
                        d.copy(
                            items = d.items.sortedBy(::natural),
                            options = d.options.copy(range = ""),
                        )
                    )
                }
            ) {
                Text("按名称")
            }
            TextButton(
                onClick = {
                    chosen = if (chosen.isEmpty()) d.items.map { it.id }.toSet() else emptySet()
                }
            ) {
                Text(if (chosen.isEmpty()) "全选" else "取消选择")
            }
        }

        LazyVerticalGrid(
            GridCells.Adaptive(100.dp),
            Modifier.weight(1f),
            state = state,
            contentPadding = PaddingValues(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(d.items, key = { _, s -> s.id }) { i, s ->
                ReorderableItem(reorder, key = s.id) { dragging ->
                    val checked = s.id in chosen
                    fun toggle() {
                        chosen = if (checked) chosen - s.id else chosen + s.id
                    }
                    Column(
                        Modifier.graphicsLayer {
                                scaleX = if (dragging) 1.06f else 1f
                                scaleY = scaleX
                            }
                            .longPressDraggableHandle()
                            .clip(tokens.control)
                            .background(if (checked) Color(0xff214580) else panel)
                            .clickable { if (chosen.isNotEmpty()) toggle() else select(i) }
                    ) {
                        Box(Modifier.fillMaxWidth().height(119.dp)) {
                            Thumb(vm.engine, s, Modifier.fillMaxSize().padding(9.dp), 280)
                            Box(
                                Modifier.align(Alignment.TopEnd).size(48.dp).clickable { toggle() }
                                    .semantics { contentDescription="选择第 ${i+1} 项"; selected=checked },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(23.dp)
                                        .background(
                                            if (checked) Color(0xff2266dd) else Color(0x88000000),
                                            CircleShape,
                                        )
                                        .border(1.dp, Color.White, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (checked)
                                        KIcon(Glyph.Done, "已选择", Modifier.size(14.dp), Color.White)
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                " ${i+1}",
                                modifier = Modifier.weight(1f).padding(start = 8.dp),
                                color = Color.White,
                            )
                            KButtonIcon(Glyph.More, "第 ${i+1} 项的更多操作") { menu = s }
                            DropdownMenu(menu == s, { menu = null }) {
                                DropdownMenuItem(
                                    { Text("前移") },
                                    {
                                        menu = null
                                        vm.reorder(s.id, i - 1)
                                    },
                                    enabled = i > 0,
                                )
                                DropdownMenuItem(
                                    { Text("后移") },
                                    {
                                        menu = null
                                        vm.reorder(s.id, i + 1)
                                    },
                                    enabled = i < d.items.lastIndex,
                                )
                                DropdownMenuItem(
                                    { Text("移动到…") },
                                    {
                                        menu = null
                                        jump = s
                                    },
                                )
                                DropdownMenuItem(
                                    { Text("复制") },
                                    {
                                        menu = null
                                        vm.duplicate(i)
                                    },
                                )
                                DropdownMenuItem(
                                    { Text("旋转") },
                                    {
                                        menu = null
                                        vm.rotate(setOf(s.id))
                                    },
                                )
                                DropdownMenuItem(
                                    { Text("移除") },
                                    {
                                        menu = null
                                        vm.remove(setOf(s.id))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(panel).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = append) { Text("＋ 添加") }
            Spacer(Modifier.weight(1f))
            if (chosen.isNotEmpty()) {
                Text("已选 ${chosen.size}", color = secondaryInk)
                KButtonIcon(Glyph.Rotate, "旋转所选") { vm.rotate(chosen) }
                KButtonIcon(Glyph.Delete, "删除所选") {
                    vm.remove(chosen)
                    chosen = emptySet()
                }
            }
        }
    }
    jump?.let { s ->
        var number by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { jump = null },
            title = { Text("移动至") },
            text = {
                OutlinedTextField(
                    number,
                    { number = it.take(5) },
                    label = { Text("1 至 ${d.items.size}") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.reorder(s.id, number.toInt() - 1)
                        jump = null
                    },
                    enabled = (number.toIntOrNull() ?: 0) in 1..d.items.size,
                ) {
                    Text("移动")
                }
            },
        )
    }
}

@Composable
private fun CropBounds(s: Source, close: () -> Unit, apply: (Crop) -> Unit) {
    val w=s.fullW
    val h=s.fullH
    val input=remember(s) {
        mutableStateListOf((s.crop.l*w).roundToInt().toString(),(s.crop.t*h).roundToInt().toString(),
            (s.crop.r*w).roundToInt().toString(),(s.crop.b*h).roundToInt().toString())
    }
    val (l,t,r,b)=input.map { it.toIntOrNull() ?: -1 }
    val valid=l>=0 && t>=0 && r in (l+1)..w && b in (t+1)..h
    AlertDialog(onDismissRequest=close,title={ Text("精确裁剪") },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("$w × $h ${if(s.page>=0) "pt" else "px"}",style=type.titleMedium)
            for (row in 0..1) Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                for (i in row*2..row*2+1) OutlinedTextField(input[i],{ text ->
                    if(text.length<=7 && text.all(Char::isDigit)) input[i]=text
                },modifier=Modifier.weight(1f),singleLine=true,label={Text(listOf("左","上","右","下")[i])},
                   keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(
                       keyboardType=androidx.compose.ui.text.input.KeyboardType.Number))
            }
            if (!valid) Text("请在画面范围内设置四边",color=colors.error)
        }
    },confirmButton={TextButton(enabled=valid,onClick={
        apply(Crop(l.toFloat()/w,t.toFloat()/h,r.toFloat()/w,b.toFloat()/h))
    }){Text("应用")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
