package com.kernova.convert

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.kernova.kui.*
import kotlin.math.*
import kotlinx.coroutines.*
import sh.calvin.reorderable.*

val stage = Color(0xff10141d)
val panel = Color(0xff191f2b)
val studioBlue = Color(0xffa7cdff)
val secondaryInk = Color(0xffb3bfd2)
val artworkDispatcher = Dispatchers.IO.limitedParallelism(2)

private enum class Mode(val title: String, val glyph: Glyph) {
    SHEETS("页面", Glyph.Pages),
    CROP("裁剪", Glyph.Crop),
    ROTATION("旋转", Glyph.Rotate),
    LAYOUT("纸张", Glyph.Paper),
    FORMAT("格式", Glyph.Swap),
    SELECT("选页", Glyph.Done),
    FILTER("调色", Glyph.Sliders),
    SIZE("尺寸", Glyph.Resize),
    CUT("截取", Glyph.Scissors),
    SOUND("声音", Glyph.Audio),
    VIDEO("画质", Glyph.Video),
    INK("标注", Glyph.Pen),
    FILE("文件", Glyph.File),
    SETTINGS("输出", Glyph.Sliders),
}

@Composable
fun Studio(
    vm: Workspace,
    d: Draft,
    choose: (Request) -> Unit,
    back: () -> Unit,
    snack: SnackbarHostState,
) {
    val o = d.options
    val media = d.tool == Tool.MEDIA
    val pdf = d.tool == Tool.EDIT
    val photos = d.tool == Tool.IMAGE || d.tool == Tool.PDF
    val modes =
        when (d.tool) {
            Tool.PDF -> listOf(Mode.SHEETS, Mode.CROP, Mode.ROTATION, Mode.LAYOUT, Mode.SETTINGS)
            Tool.IMAGE -> listOf(Mode.FORMAT, Mode.CROP, Mode.SIZE, Mode.FILTER, Mode.ROTATION)
            Tool.EDIT,
            Tool.PAGES -> listOf(Mode.SHEETS, Mode.CROP, Mode.INK, Mode.SELECT, Mode.SETTINGS)
            Tool.MEDIA ->
                if (d.items.all { it.kind == Kind.AUDIO }) listOf(Mode.CUT, Mode.FORMAT, Mode.SOUND)
                else listOf(Mode.CUT, Mode.CROP, Mode.FORMAT, Mode.VIDEO, Mode.SOUND)
            Tool.DOCUMENT,
            Tool.ARCHIVE -> listOf(Mode.FILE, Mode.SETTINGS)
        }
    var focusId by rememberSaveable { mutableStateOf(d.items.first().id) }
    val i = d.items.indexOfFirst { it.id == focusId }.coerceAtLeast(0)
    val item = d.items[i]
    val startMode =
        when (vm.request) {
            Request.PAGES -> Mode.SELECT
            Request.CROP -> Mode.CROP
            Request.SPLIT,
            Request.COMPRESS -> Mode.SETTINGS
            Request.RESIZE -> Mode.SIZE
            else -> modes.first()
        }
    var slot by
        rememberSaveable(d.tool) { mutableIntStateOf(modes.indexOf(startMode).coerceAtLeast(0)) }
    val mode = modes[slot.coerceIn(modes.indices)]
    var grid by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var inkColor by rememberSaveable { mutableIntStateOf(0) }
    var inkSize by rememberSaveable { mutableIntStateOf(1) }
    val inks =
        listOf(
            Color(0xfff0393d),
            Color(0xff1464ed),
            Color(0xff179755),
            Color(0xffffa526),
            Color(0xff111725),
            Color.White,
        )
    val widths = listOf(.0035f, .007f, .015f)
    var editingRange by remember { mutableStateOf(false) }
    var adjustment by remember { mutableStateOf<Options?>(null) }
    LaunchedEffect(mode) { adjustment = null }
    var preview by remember { mutableStateOf(false) }
    val valid =
        remember(d) {
            if (pdf) runCatching { pages(o.range, d.items.size) }.getOrNull() else emptyList()
        }
    val darkDock = modes.map { KDestination(it.title, it.glyph) }
    fun select(n: Int) {
        focusId = d.items[n.coerceIn(d.items.indices)].id
    }
    fun revise(s: Source) {
        vm.update(d.copy(items = d.items.toMutableList().apply { set(i, s) }))
    }
    fun settings(next: Options) {
        vm.update(d.copy(options = next))
    }
    fun append() {
        choose(if (pdf) Request.ADD_PDF else Request.APPEND)
    }
    fun rotate() {
        vm.rotate(setOf(item.id))
    }
    var confirmStill by remember { mutableStateOf(false) }
    val requestExport = {
        if (valid == null) vm.error = "请检查页码范围"
        else if (d.items.any { it.animated } && photos) confirmStill = true else vm.runConversion()
    }
    LaunchedEffect(Unit) {
        if (vm.request == Request.COMPRESS || vm.request == Request.RESIZE) vm.showOptions = true
    }
    androidx.activity.compose.BackHandler(grid || preview) {
        grid = false
        preview = false
    }
    val summary =
        when (d.tool) {
            Tool.IMAGE -> o.format.name
            Tool.EDIT -> o.target
            Tool.MEDIA -> Preset.of(o).label
            Tool.PDF -> "PDF"
            else -> o.target
        }
    val title =
        when {
            grid -> "整理页面"
            pdf -> "PDF 编辑"
            media && item.kind == Kind.AUDIO -> "音频编辑"
            media -> "视频编辑"
            else -> d.tool.label
        }
    Box(Modifier.fillMaxSize().background(stage).safeDrawingPadding().imePadding()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val availableH = maxHeight
            val availableW = maxWidth
            val wide = maxWidth >= 560.dp && maxWidth > maxHeight
            val compact = maxWidth < 365.dp || LocalDensity.current.fontScale > 1.3f
            Column(Modifier.fillMaxSize()) {
                if (!preview)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 58.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KButtonIcon(
                            if (grid) Glyph.Back else Glyph.Close,
                            if (grid) "返回编辑" else "关闭并保留草稿",
                        ) {
                            if (grid) grid = false else back()
                        }
                        if (!compact || grid)
                            Text(
                                title,
                                Modifier.weight(1f),
                                color = Color.White,
                                style = type.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        else Spacer(Modifier.weight(1f))
                        KButtonIcon(Glyph.Undo, "撤销", vm.previous.isNotEmpty()) {
                            vm.historyStep(true)
                        }
                        KButtonIcon(Glyph.Redo, "重做", vm.forward.isNotEmpty()) {
                            vm.historyStep(false)
                        }
                        if (!grid) KButtonIcon(Glyph.More, "输出设置与文件名") { more = true }
                        Button(
                            onClick = { if (grid) grid = false else requestExport() },
                            enabled = (grid || valid != null) && vm.progress == null,
                            shape = RoundedCornerShape(13.dp),
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = Color(0xff2867dc),
                                    contentColor = Color.White,
                                ),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
                            modifier = Modifier.padding(end = 8.dp).heightIn(min = 42.dp),
                        ) {
                            Text(
                                if (grid) "完成" else "导出",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                if (grid)
                    Organize(
                        vm,
                        d,
                        {
                            select(it)
                            grid = false
                        },
                        ::append,
                    )
                else {
                    val canvas: @Composable (Modifier) -> Unit = { mod ->
                        Column(mod) {
                            if (!wide && !preview && (item.wide || d.items.any { it.wide }))
                                StudioHint("广色域或高位深输入  ·  导出为 8 位 sRGB")
                            if (!preview && (!wide || availableH > 430.dp))
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (pdf) "${item.name}  ·  第 ${item.page+1} 页"
                                        else item.name,
                                        Modifier.weight(1f),
                                        color = secondaryInk,
                                        style = type.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "  →  $summary",
                                        style = type.bodySmall,
                                        color = studioBlue,
                                    )
                                }
                            when (d.tool) {
                                Tool.MEDIA ->
                                    MediaStage(vm.engine, item, mode == Mode.CROP, ::revise, vm)
                                Tool.ARCHIVE,
                                Tool.DOCUMENT -> TextStage(vm.engine, d)
                                else ->
                                    Artwork(
                                        vm.engine,
                                        adjustment?.let { d.copy(options = it) } ?: d,
                                        item,
                                        mode == Mode.CROP && !preview,
                                        ::revise,
                                        { preview = !preview },
                                        preview,
                                        if (mode == Mode.INK && !preview) inks[inkColor] else null,
                                        widths[inkSize],
                                    )
                            }
                        }
                    }
                    val controls: @Composable (Modifier) -> Unit = { mod ->
                        Column(
                            mod.background(
                                panel,
                                RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                            )
                        ) {
                            if ((media && d.items.size > 1) || pdf || photos)
                                PageStrip(
                                    vm.engine,
                                    d,
                                    i,
                                    ::select,
                                    if (pdf || photos) ::append else null,
                                    if (pdf || photos) {
                                        { grid = true }
                                    } else null,
                                    if (pdf && mode == Mode.SELECT)
                                        { page ->
                                            val before = valid.orEmpty().toSet()
                                            val after =
                                                if (page in before) before - page else before + page
                                            when (after.size) {
                                                0 -> vm.message = "请至少选择一页"
                                                d.items.size -> settings(o.copy(range = ""))
                                                else -> settings(o.copy(range = compact(after)))
                                            }
                                        }
                                    else null,
                                )
                            KInspector(mode.name) { modeName ->
                                val m = Mode.valueOf(modeName)
                                Column(
                                    Modifier.fillMaxWidth()
                                        .heightIn(
                                            max =
                                                if (wide) maxOf(80.dp, availableH - 230.dp)
                                                else maxOf(78.dp, minOf(175.dp, availableH * .24f))
                                        )
                                        .verticalScroll(rememberScrollState())
                                        .padding(vertical = 5.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    when (m) {
                                        Mode.SHEETS -> {
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState())
                                                    .padding(horizontal = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Action(Glyph.Tools, "整理") { grid = true }
                                                Action(Glyph.Rotate, "旋转", ::rotate)
                                                Action(Glyph.Pages, "复制") { vm.duplicate(i) }
                                                Action(Glyph.Delete, "删除") {
                                                    vm.remove(setOf(item.id))
                                                    if (i > 0) select(i - 1)
                                                }
                                                Action(
                                                    Glyph.Plus,
                                                    if (pdf) "合并" else "添加",
                                                    ::append,
                                                )
                                            }
                                        }
                                        Mode.CROP -> CropInspector(item, ::revise, ::rotate)
                                        Mode.ROTATION -> {
                                            StudioHint("旋转角度  ${item.turn*90}°")
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.Center,
                                            ) {
                                                Action(Glyph.Undo, "向左") {
                                                    revise(item.rotated().rotated().rotated())
                                                }
                                                Action(Glyph.Redo, "向右", ::rotate)
                                                if (photos)
                                                    Action(Glyph.Flip, "镜像") {
                                                        revise(
                                                            item.copy(
                                                                mirror = !item.mirror,
                                                                crop =
                                                                    item.crop.copy(
                                                                        l = 1 - item.crop.r,
                                                                        r = 1 - item.crop.l,
                                                                    ),
                                                            )
                                                        )
                                                    }
                                                Action(Glyph.Rotate, "重置") {
                                                    revise(
                                                        item.copy(
                                                            turn = 0,
                                                            mirror = false,
                                                            crop = Crop(),
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                        Mode.INK -> {
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState())
                                                    .padding(horizontal = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                inks.forEachIndexed { j, col ->
                                                    Box(
                                                        Modifier.size(46.dp)
                                                            .clip(CircleShape)
                                                            .clickable { inkColor = j }
                                                            .semantics {
                                                                contentDescription =
                                                                    listOf(
                                                                        "红色",
                                                                        "蓝色",
                                                                        "绿色",
                                                                        "橙色",
                                                                        "黑色",
                                                                        "白色",
                                                                    )[j]
                                                            }
                                                            .padding(6.dp)
                                                            .border(
                                                                if (j == inkColor) 2.dp else .5.dp,
                                                                if (j == inkColor) studioBlue
                                                                else Color.Gray,
                                                                CircleShape,
                                                            )
                                                            .padding(4.dp)
                                                            .background(col, CircleShape)
                                                    )
                                                }
                                                TextButton(
                                                    onClick = {
                                                        revise(item.copy(ink = emptyList()))
                                                    },
                                                    enabled = item.ink.isNotEmpty(),
                                                ) {
                                                    Text("清空")
                                                }
                                            }
                                            KChoiceStrip(listOf("细笔", "标准", "粗笔"), inkSize) {
                                                inkSize = it
                                            }
                                            if (o.target == "TXT") StudioHint("纯文本不包含手绘标注")
                                        }
                                        Mode.SELECT -> {
                                            TextButton(
                                                onClick = { editingRange = true },
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    "点缩略图选页    ·    已选 ${valid?.size?:0} / ${d.items.size} 页   ›",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            val group =
                                                when {
                                                    o.range.isBlank() -> 0
                                                    o.range == "${i+1}" -> 1
                                                    valid == (1..d.items.size step 2).toList() -> 2
                                                    valid == (2..d.items.size step 2).toList() -> 3
                                                    else -> 4
                                                }
                                            KChoiceStrip(
                                                listOf("全部", "当前页", "奇数页", "偶数页", "自定义"),
                                                group,
                                            ) {
                                                if (it == 3 && d.items.size < 2)
                                                    vm.error = "此文档没有偶数页"
                                                else if (it == 4) editingRange = true
                                                else
                                                    settings(
                                                        o.copy(
                                                            range =
                                                                when (it) {
                                                                    0 -> ""
                                                                    1 -> "${i+1}"
                                                                    else ->
                                                                        (1..d.items.size)
                                                                            .filter { n ->
                                                                                n % 2 == (3 - it)
                                                                            }
                                                                            .joinToString(",")
                                                                }
                                                        )
                                                    )
                                            }
                                        }
                                        Mode.FORMAT ->
                                            if (media) MediaFormats(d, ::settings)
                                            else {
                                                val formats = remember {
                                                    Format.entries.filter { it.available() }
                                                }
                                                StudioHint(
                                                    if (o.format == Format.ICO) "图标最大边 256 px"
                                                    else if (!o.format.alpha) "透明区域会使用所选底色"
                                                    else "选择输出格式 · 可左右滑动"
                                                )
                                                KChoiceStrip(
                                                    formats.map { it.name },
                                                    formats.indexOf(o.format),
                                                ) {
                                                    val f = formats[it]
                                                    settings(
                                                        o.copy(
                                                            format = f,
                                                            background =
                                                                if (f.alpha) Backdrop.TRANSPARENT
                                                                else Backdrop.WHITE,
                                                        )
                                                    )
                                                }
                                                if (o.format == Format.WEBP)
                                                    KChoiceStrip(
                                                        listOf("无损", "有损"),
                                                        if (o.lossless) 0 else 1,
                                                    ) {
                                                        settings(o.copy(lossless = it == 0))
                                                    }
                                                if (
                                                    o.format in
                                                        listOf(
                                                            Format.JPEG,
                                                            Format.HEIF,
                                                            Format.AVIF,
                                                        ) || o.format == Format.WEBP && !o.lossless
                                                )
                                                    StudioSlider(
                                                        "质量",
                                                        o.quality.toFloat(),
                                                        1f..100f,
                                                        "%",
                                                    ) {
                                                        settings(
                                                            o.copy(
                                                                quality = it.roundToInt(),
                                                                lossless = false,
                                                            )
                                                        )
                                                    }
                                            }
                                        Mode.LAYOUT -> {
                                            KChoiceStrip(
                                                Paper.entries.map { it.label },
                                                o.paper.ordinal,
                                            ) {
                                                settings(
                                                    o.copy(
                                                        paper = Paper.entries[it],
                                                        margin = if (it == 0) 0 else 10,
                                                    )
                                                )
                                            }
                                            StudioSlider("边距", o.margin.toFloat(), 0f..30f, " mm") {
                                                settings(o.copy(margin = it.roundToInt()))
                                            }
                                            if (o.paper != Paper.FIT)
                                                KChoiceStrip(
                                                    Direction.entries.map { it.label },
                                                    o.direction.ordinal,
                                                ) {
                                                    settings(
                                                        o.copy(direction = Direction.entries[it])
                                                    )
                                                }
                                        }
                                        Mode.SIZE -> {
                                            StudioHint("最长边 · 只缩小不放大")
                                            val edges =
                                                listOf("", "640", "1080", "1920", "2560", "3840")
                                            KChoiceStrip(
                                                listOf("原图") + edges.drop(1) + listOf("自定"),
                                                edges.indexOf(o.edge),
                                            ) {
                                                if (it == edges.size) vm.showOptions = true
                                                else settings(o.copy(edge = edges[it]))
                                            }
                                        }
                                        Mode.FILTER -> {
                                            KChoiceStrip(listOf("原色", "黑白", "鲜艳"), o.effect) {
                                                settings(o.copy(effect = it))
                                            }
                                            StudioSlider(
                                                "亮度",
                                                o.brightness * 100,
                                                -60f..60f,
                                                "",
                                                {
                                                    adjustment =
                                                        it?.let { n ->
                                                            o.copy(brightness = n / 100)
                                                        }
                                                },
                                            ) {
                                                settings(o.copy(brightness = it / 100))
                                            }
                                            StudioSlider(
                                                "对比度",
                                                o.contrast * 100,
                                                35f..180f,
                                                "%",
                                                {
                                                    adjustment =
                                                        it?.let { n -> o.copy(contrast = n / 100) }
                                                },
                                            ) {
                                                settings(o.copy(contrast = it / 100))
                                            }
                                        }
                                        Mode.CUT,
                                        Mode.SOUND,
                                        Mode.VIDEO ->
                                            MediaControls(d, item, m.title, ::settings, ::revise)
                                        Mode.FILE,
                                        Mode.SETTINGS ->
                                            when {
                                                pdf -> PdfOutputs(o, ::settings)
                                                photos -> {
                                                    KChoiceStrip(
                                                        Fidelity.entries.map { it.label },
                                                        o.fidelity.ordinal,
                                                    ) {
                                                        settings(
                                                            o.copy(
                                                                fidelity = Fidelity.entries[it],
                                                                background =
                                                                    if (it == 2) Backdrop.WHITE
                                                                    else o.background,
                                                            )
                                                        )
                                                    }
                                                    Row(
                                                        verticalAlignment =
                                                            Alignment.CenterVertically
                                                    ) {
                                                        TextButton(
                                                            onClick = { vm.showOptions = true }
                                                        ) {
                                                            Text("纸张与背景  ›")
                                                        }
                                                        Note(o.summary(d.tool))
                                                    }
                                                }
                                                else ->
                                                    DocumentControls(d, m == Mode.FILE, ::settings)
                                            }
                                    }
                                }
                            }
                            KSpringDock(darkDock, slot, { slot = it }, editor = true)
                        }
                    }
                    if (preview) canvas(Modifier.fillMaxSize())
                    else if (wide)
                        Row(
                            Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            canvas(Modifier.weight(1f).fillMaxHeight())
                            controls(
                                Modifier.width(minOf(450.dp, availableW * .46f))
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                    else {
                        canvas(Modifier.weight(1f).fillMaxWidth())
                        controls(Modifier.fillMaxWidth())
                    }
                }
            }
        }
        SnackbarHost(snack, modifier = Modifier.align(Alignment.TopCenter).padding(top = 60.dp))
    }
    if (confirmStill)
        Confirm("仅使用动图首帧", "当前模式只处理静态画面。若要保留动画，请从音视频转换导入。", "继续导出", { confirmStill = false }) {
            confirmStill = false
            vm.runConversion()
        }
    if (more)
        OutputSettings(
            d,
            { more = false },
            {
                settings(it)
                more = false
            },
            {
                more = false
                vm.showOptions = true
            },
        )
    if (editingRange)
        RangeDialog(o.range, d.items.size, { editingRange = false }) {
            settings(o.copy(range = it))
            editingRange = false
        }
}

@Composable
fun StudioHint(text: String) {
    Text(
        text,
        color = secondaryInk,
        style = type.bodySmall,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
fun Action(icon: Glyph, name: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(tokens.control)
            .clickable(onClick = onClick)
            .widthIn(min = 72.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        KIcon(icon, tint = Color(0xffdfebff), modifier = Modifier.size(22.dp))
        Text(name, fontSize = 13.sp, color = Color(0xffd8e4f9))
    }
}

@Composable
fun StudioSlider(
    label: String,
    value: Float,
    limits: ClosedFloatingPointRange<Float>,
    unit: String,
    live: ((Float?) -> Unit)? = null,
    commit: (Float) -> Unit,
) {
    var now by remember(value) { mutableFloatStateOf(value) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = type.bodyMedium, color = Color.White)
        Slider(
            now.coerceIn(limits),
            {
                now = it
                live?.invoke(it)
            },
            modifier = Modifier.weight(1f),
            valueRange = limits,
            onValueChangeFinished = {
                live?.invoke(null)
                commit(now)
            },
        )
        Text("${now.roundToInt()}$unit", color = studioBlue, style = type.bodyMedium)
    }
}
