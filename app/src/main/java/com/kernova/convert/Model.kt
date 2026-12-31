package com.kernova.convert

import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.serialization.Serializable

enum class Tool(val label: String) {
    PDF("图片转 PDF"),
    IMAGE("图片转格式"),
    PAGES("PDF 转图片"),
    EDIT("PDF 编辑"),
    MEDIA("音视频转换"),
    DOCUMENT("文档转换"),
    ARCHIVE("压缩与解压"),
}

enum class Format(val ext: String, val mime: String) {
    PNG("png", "image/png"),
    JPEG("jpg", "image/jpeg"),
    WEBP("webp", "image/webp"),
    BMP("bmp", "image/bmp"),
    TIFF("tiff", "image/tiff"),
    GIF("gif", "image/gif"),
    ICO("ico", "image/x-icon"),
    TGA("tga", "image/x-tga"),
    QOI("qoi", "image/qoi"),
    PPM("ppm", "image/x-portable-pixmap"),
    HEIF("heic", "image/heic"),
    AVIF("avif", "image/avif");

    val alpha
        get() = this in listOf(PNG, WEBP, TIFF, ICO, TGA, QOI)

    val direct
        get() = this in listOf(PNG, JPEG) || this == WEBP && android.os.Build.VERSION.SDK_INT >= 30
}

enum class Paper(val label: String) {
    FIT("适合图片"),
    A4("A4"),
    LETTER("Letter"),
}

enum class Direction(val label: String) {
    AUTO("自动"),
    PORTRAIT("纵向"),
    LANDSCAPE("横向"),
}

enum class Fidelity(val label: String) {
    CLEAR("清晰"),
    BALANCED("均衡"),
    SMALL("小文件"),
}

enum class Backdrop(val label: String, val argb: Int) {
    WHITE("白色", -1),
    BLACK("黑色", -16777216),
    TRANSPARENT("透明", 0),
}

@Serializable
data class Options(
    val paper: Paper = Paper.FIT,
    val direction: Direction = Direction.AUTO,
    val margin: Int = 0,
    val fidelity: Fidelity = Fidelity.CLEAR,
    val background: Backdrop = Backdrop.WHITE,
    val format: Format = Format.PNG,
    val quality: Int = 90,
    val lossless: Boolean = true,
    val edge: String = "",
    val range: String = "",
    val dpi: Int = 150,
    val prefix: String = "",
    val target: String = "",
    val bitrate: Int = 160,
    val sampleRate: Int = 0,
    val mute: Boolean = false,
    val fps: Int = 0,
    val channels: Int = 0,
    val pdfSplit: Boolean = false,
    val encoding: String = "自动",
    val effect: Int = 0,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
)

@Serializable data class Ink(val color: Int, val thickness: Float, val xy: List<Float>)

fun rotatedPoint(x: Float, y: Float, turns: Int): Pair<Float, Float> =
    when ((turns % 4 + 4) % 4) {
        1 -> 1f - y to x
        2 -> 1f - x to 1f - y
        3 -> y to 1f - x
        else -> x to y
    }

enum class Kind {
    IMAGE,
    PDF,
    VIDEO,
    AUDIO,
    DOCUMENT,
    ARCHIVE,
}

@Serializable
data class Crop(val l: Float = 0f, val t: Float = 0f, val r: Float = 1f, val b: Float = 1f) {
    val width
        get() = r - l

    val height
        get() = b - t

    fun rotate() = Crop(1f - b, l, 1f - t, r)

    fun rotated(count: Int): Crop {
        var c = this
        repeat((count % 4 + 4) % 4) { c = c.rotate() }
        return c
    }

    val active
        get() = width < .99999f || height < .99999f
}

@Serializable
data class Source(
    val name: String,
    val key: String,
    val width: Int,
    val height: Int,
    val pages: Int = 0,
    val turn: Int = 0,
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind = if (pages > 0) Kind.PDF else Kind.IMAGE,
    val page: Int = -1,
    val crop: Crop = Crop(),
    val wide: Boolean = false,
    val info: String = "",
    val duration: Long = 0L,
    val start: Long = 0L,
    val end: Long = 0L,
    val audio: Boolean = false,
    val container: String = "",
    val animated: Boolean = false,
    val mirror: Boolean = false,
    val ink: List<Ink> = emptyList(),
) {
    val fullW
        get() = if (turn % 2 == 0) width else height

    val fullH
        get() = if (turn % 2 == 0) height else width

    val w
        get() = max(1, (fullW * crop.width).roundToInt())

    val h
        get() = max(1, (fullH * crop.height).roundToInt())

    val untilMs
        get() = if (end > 0) end else duration

    fun rotated() = copy(turn = (turn + if (mirror) 3 else 1) % 4, crop = crop.rotate())

    val media
        get() = kind == Kind.VIDEO || kind == Kind.AUDIO
}

@Serializable
data class Draft(val tool: Tool, val items: List<Source>, val options: Options = Options())

@Serializable
data class Output(
    val index: Int,
    val name: String,
    val mime: String,
    val bytes: Long,
    val saved: String = "",
    val displayName: String = name,
    val storageKey: String = name,
)

internal const val JSON_TABLE_HINT = "无法读取表格，请选择由对象组成的 JSON 数组"

@Serializable data class Issue(val index: Int, val message: String)

internal fun ResultSet.cleanRestoredIssues(draft: Draft?): ResultSet {
    if (errors.isEmpty()) return this
    return copy(errors = errors.map { issue ->
        val source = draft?.items?.getOrNull(issue.index)
        when {
            draft?.tool == Tool.DOCUMENT && source?.container == "json" &&
                (issue.message.startsWith("Value ") || " of character " in issue.message ||
                 " at character " in issue.message || "End of input" in issue.message) ->
                issue.copy(message = JSON_TABLE_HINT)
            issue.message.length > 240 -> issue.copy(message = "文件无法处理，请检查格式后重试")
            else -> issue
        }
    })
}

@Serializable
data class ResultSet(
    val outputs: List<Output> = emptyList(),
    val errors: List<Issue> = emptyList(),
    val excluded: Set<Int> = emptySet(),
)

@Serializable
data class Receipt(
    val time: Long, val label: String, val outputs: List<Output>,
    val id: String = UUID.randomUUID().toString(),
    val grant: String = "",
)

internal fun ResultSet.without(key: String): ResultSet {
    val item = outputs.singleOrNull { it.storageKey == key } ?: return this
    return copy(outputs = outputs - item, excluded = excluded + item.index)
}

internal fun List<Receipt>.without(group: String, key: String?): List<Receipt> = mapNotNull { r ->
    when {
        r.id != group -> r
        key == null -> null
        else -> r.copy(outputs = r.outputs.filterNot { it.storageKey == key })
            .takeIf { it.outputs.isNotEmpty() }
    }
}

data class Progress(val text: String, val done: Int, val total: Int, val stopping: Boolean = false)

data class Sheet(
    val w: Int,
    val h: Int,
    val x: Float,
    val y: Float,
    val imageW: Float,
    val imageH: Float,
)

fun sheet(item: Source, o: Options): Sheet {
    val ratio = item.h.toDouble() / item.w
    val margin = o.margin * 72f / 25.4f
    val (short, long) =
        when (o.paper) {
            Paper.FIT ->
                595 to (((595 - margin * 2) * ratio + margin * 2).roundToInt().coerceAtLeast(1))
            Paper.A4 -> 595 to 842
            Paper.LETTER -> 612 to 792
        }
    require(long <= 14400) { "截图过长，请改用 A4 或 Letter 纸张" }
    val flip =
        o.paper != Paper.FIT &&
            (o.direction == Direction.LANDSCAPE ||
                (o.direction == Direction.AUTO && item.w > item.h))
    val w = if (flip) long else short
    val h = if (flip) short else long
    val scale = min((w - margin * 2) / item.w, (h - margin * 2) / item.h)
    require(scale > 0) { "请减小页边距" }
    val iw = item.w * scale
    val ih = item.h * scale
    return Sheet(w, h, (w - iw) / 2, (h - ih) / 2, iw, ih)
}

fun pages(expression: String, count: Int): List<Int> {
    require(count in 1..5000) { "仅支持 1 至 5000 页的文档" }
    if (expression.isBlank()) return (1..count).toList()
    val set = sortedSetOf<Int>()
    val pattern = Regex("""(\d+)(?:\s*[-–]\s*(\d+))?""")
    expression.replace('，', ',').split(',').forEach { part ->
        val m = pattern.matchEntire(part.trim()) ?: error("页码格式有误，例如 1,3-5,8")
        val start = m.groupValues[1].toIntOrNull() ?: 0
        val end = (m.groupValues[2].ifEmpty { m.groupValues[1] }).toIntOrNull() ?: 0
        require(start in 1..count && end in start..count) { "页码需在 1 至 $count 之间，范围从小到大" }
        for (i in start..end) set.add(i)
    }
    return set.toList()
}

fun compact(numbers: Collection<Int>): String {
    val sorted = numbers.sorted()
    val groups = mutableListOf<String>()
    var i = 0
    while (i < sorted.size) {
        val first = sorted[i]
        while (i + 1 < sorted.size && sorted[i] + 1 == sorted[i + 1]) i++
        groups += if (first == sorted[i]) "$first" else "$first-${sorted[i]}"
        i++
    }
    return groups.joinToString(",")
}

private val digits = Regex("[0-9]+")

fun natural(s: Source) =
    digits.replace(s.name.lowercase(Locale.ROOT)) {
        val n = it.value.trimStart('0')
        n.length.toString().padStart(6, '0') + n
    }

fun cleanStem(value: String) =
    value
        .map { if (it < ' ' || it in "\\/:*?\"<>|" || it in '\u202a'..'\u202e') '_' else it }
        .joinToString("")
        .trim(' ', '.')
        .take(60)
        .ifBlank { "Kernova" }

fun Draft.outputName(index: Int): String {
    val prefix = options.prefix.trim()
    val counter = (index + 1).toString().padStart(3, '0')
    val stem = cleanStem(items[if (tool == Tool.IMAGE) index else 0].name.substringBeforeLast('.'))
    return when (tool) {
        Tool.EDIT,
        Tool.DOCUMENT,
        Tool.ARCHIVE,
        Tool.MEDIA -> error("此类任务需用独立的输出方案")
        Tool.PDF -> cleanStem(prefix.ifBlank { "图片合并" }) + ".pdf"
        Tool.PAGES -> cleanStem(prefix.ifBlank { stem }) + "_" + counter + "." + options.format.ext
        Tool.IMAGE ->
            (if (prefix.isEmpty()) stem else cleanStem(prefix) + "_" + counter) +
                "." +
                options.format.ext
    }
}

fun Draft.positions() =
    if (tool == Tool.PAGES) pages(options.range, items.first().pages).map { it - 1 }
    else items.indices.toList()

fun sizeLabel(bytes: Long) =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1048576 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1048576.0)
    }
