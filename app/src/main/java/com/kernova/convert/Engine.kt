package com.kernova.convert

import android.content.ContentResolver
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.heifwriter.HeifWriter
import com.caverock.androidsvg.SVG
import java.io.*
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.*

fun Throwable.readable(): String =
    when (this) {
        is org.json.JSONException -> "文件信息无法解析，请检查格式后重试"
        is SecurityException -> "访问权限已失效，请重新选择文件"
        is FileNotFoundException -> "找不到文件，请重新选择"
        is OutOfMemoryError -> "可用内存不足，请降低分辨率或拆批"
        is ImageDecoder.DecodeException -> "图片不完整或无法解码"
        is IOException ->
            if (message?.contains("ENOSPC") == true) "存储空间不足，请清理后重试" else "读写失败，请检查文件和剩余空间"
        else -> message?.takeIf { it.length <= 240 } ?: "文件无法处理，请检查格式后重试"
    }

internal fun openPdf(file: File): PdfRenderer {
    val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    try {
        return PdfRenderer(fd)
    } catch (e: Exception) {
        fd.close()
        error(if (e is SecurityException) "PDF 带有密码或访问限制，请先解除保护" else "PDF 损坏或不受支持")
    }
}

private fun File.isAnimatedPng(): Boolean =
    RandomAccessFile(this, "r").use { f ->
        f.seek(8)
        while (f.filePointer + 12 <= f.length()) {
            val len = f.readInt()
            when (f.readInt()) {
                0x6163544c -> return true // acTL
                0x49444154 -> return false // IDAT
            }
            if (len < 0) break
            f.seek(f.filePointer + len + 4L)
        }
        false
    }

class Engine(val root: File) {
    val inputs = File(root, "input").apply { mkdirs() }
    val outputs = File(root, "output").apply { mkdirs() }

    fun source(s: Source) = File(inputs, s.key)

    fun result(o: Output) = File(outputs, o.storageKey)

    fun importFile(
        resolver: ContentResolver,
        uri: Uri,
        stop: () -> Unit,
        opaque: Boolean = false,
    ): Source {
        require(
            uri.scheme == ContentResolver.SCHEME_CONTENT &&
                uri.authority != "com.kernova.convert.files"
        ) {
            "请选择外部文件"
        }
        val name =
            runCatching {
                    resolver
                        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }
                .getOrNull()
                ?.take(180)
                ?.replace(Regex("[\\p{Cc}\\p{Cf}]"), "") ?: "未命名文件"
        val file = File(inputs, UUID.randomUUID().toString())
        try {
            val limit = min(12L shl 30, inputs.usableSpace - (64L shl 20))
            val src = resolver.openInputStream(uri) ?: error("无法读取 $name")
            src.use { stream ->
                file.outputStream().use { dest ->
                    var total = 0L
                    val buf = ByteArray(65536)
                    while (true) {
                        stop()
                        val n = stream.read(buf)
                        if (n < 0) break
                        total += n
                        require(total <= limit) { "单个文件超过 12 GB 或剩余空间不足" }
                        dest.write(buf, 0, n)
                    }
                }
            }
            return if (opaque) Source(name, file.name, 1, 1, kind = Kind.ARCHIVE)
            else probe(file, name, stop)
        } catch (e: Throwable) {
            file.delete()
            if (e is CancellationException) throw e
            throw IllegalArgumentException("$name · ${e.readable()}", e)
        }
    }

    fun probe(file: File, name: String, stop: () -> Unit = {}): Source {
        val bytes = file.inputStream().use { input -> ByteArray(1024).also { input.read(it) } }
        if (String(bytes, Charsets.ISO_8859_1).trimStart().startsWith("%PDF-")) {
            return openPdf(file).use { renderer ->
                require(renderer.pageCount in 1..5000) { "仅支持 1 至 5000 页的 PDF" }
                renderer.openPage(0).use {
                    Source(name, file.name, it.width, it.height, renderer.pageCount)
                }
            }
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in DocumentEngine.office || ext in DocumentEngine.textInputs)
            return DocumentEngine.source(file, ext, name)
        if (ext in listOf("zip", "jar", "cbz", "gz", "gzip"))
            return Source(
                name,
                file.name,
                1,
                1,
                kind = Kind.ARCHIVE,
                container = ext,
                info = ext.uppercase(),
            )
        if (ext == "tga") {
            fun word(i: Int) = (bytes[i].toInt() and 255) or ((bytes[i + 1].toInt() and 255) shl 8)
            val w = word(12)
            val h = word(14)
            require(
                w > 0 &&
                    h > 0 &&
                    w.toLong() * h <= 160_000_000 &&
                    bytes[2].toInt() in listOf(1, 2, 3, 9, 10, 11)
            ) {
                "TGA 头无效"
            }
            return Source(name, file.name, w, h, container = "tga", info = "TGA")
        }
        if (ext == "svg") {
            require(file.length() < 8_000_000L) { "SVG 文件过大" }
            val svg = svg(file)
            val vb = svg.documentViewBox
            val w = svg.documentWidth.takeIf { it > 0 } ?: vb?.width() ?: 1024f
            val h = svg.documentHeight.takeIf { it > 0 } ?: vb?.height() ?: w
            return Source(
                name,
                file.name,
                w.roundToInt().coerceIn(1, 30000),
                h.roundToInt().coerceIn(1, 30000),
                container = "svg",
                info = "SVG",
            )
        }
        var item: Source? = null
        var animation = false
        var headerRead = false
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    headerRead = true
                    val w = info.size.width
                    val h = info.size.height
                    require(w in 1..100000 && h in 1..100000 && w.toLong() * h <= 160_000_000L) {
                        "分辨率过高，请先缩小图片"
                    }
                    animation =
                        info.isAnimated || (info.mimeType == "image/png" && file.isAnimatedPng())
                    val wide =
                        info.colorSpace?.isWideGamut == true ||
                            (info.mimeType == "image/png" && bytes[24].toInt() > 8)
                    item =
                        Source(
                            name,
                            file.name,
                            w,
                            h,
                            wide = wide,
                            info = info.mimeType.substringAfter('/').uppercase(),
                            animated = animation,
                        )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                    decoder.setTargetSize(1, 1)
                }
                .recycle()
        } catch (e: Exception) {
            if (headerRead && item == null) throw e
            item = null
        }
        if (item != null && !animation) return item
        if (animation && item?.info == "WEBP" && file.parentFile == inputs) {
            // Replace only the app-owned import copy. The document provider is never written to.
            MediaEngine.decodeWebp(file, stop)
        }
        val probed =
            runCatching { MediaEngine.inspect(file, name, stop) }
                .getOrElse {
                    stop()
                    return item ?: error("未识别文件，请检查格式、内容和读取权限")
                }
        if (animation)
            return probed.copy(animated = true, kind = Kind.VIDEO, info = probed.info + " 动图")
        if (
            probed.kind == Kind.VIDEO &&
                (String(bytes, 4, 8, Charsets.US_ASCII) in
                    setOf("ftypavif", "ftypheic", "ftypmif1") ||
                    probed.container.endsWith("_pipe") ||
                    probed.container in setOf("ico", "image2", "image2pipe") ||
                    (probed.duration == 0L &&
                        ext in
                            setOf(
                                "avif",
                                "heic",
                                "heif",
                                "tif",
                                "tiff",
                                "psd",
                                "tga",
                                "qoi",
                                "jp2",
                            )))
        ) {
            return probed.copy(kind = Kind.IMAGE, container = "raster", info = ext.uppercase())
        }
        return probed
    }

    private fun svg(file: File): SVG {
        val data = file.readText()
        require(!data.contains("<!ENTITY", true)) { "不支持外部实体" }
        return SVG.getFromString(data)
    }

    private fun checkMemory(w: Int, h: Int, rotate: Boolean = false) {
        val budget = min(144L shl 20, Runtime.getRuntime().maxMemory() / 2)
        require(
            w in 1..100000 && h in 1..100000 && w.toLong() * h * (if (rotate) 8 else 4) <= budget
        ) {
            "预计需要较多内存，请降低分辨率、选均衡或缩小尺寸"
        }
    }

    private fun decode(
        item: Source,
        maxSide: Int,
        background: Backdrop,
        opts: Options = Options(),
    ): Bitmap {
        val factor = min(1.0, maxSide.toDouble() / max(item.w, item.h))
        val width = max(1, (item.width * factor).roundToInt())
        val height = max(1, (item.height * factor).roundToInt())
        checkMemory(
            width,
            height,
            item.wide || item.turn != 0 || item.crop.active || opts.effect != 0 || item.mirror,
        )
        val file = source(item)
        val raw =
            when (item.container) {
                "svg" ->
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                        val doc = svg(file)
                        doc.documentWidth = width.toFloat()
                        doc.documentHeight = height.toFloat()
                        doc.renderToCanvas(Canvas(this))
                    }
                "tga" -> MediaEngine.frame(file, 0, max(width, height), targa = true)
                "raster" -> MediaEngine.frame(file, 0, max(width, height))
                else ->
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = true
                        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                        decoder.setTargetSize(width, height)
                    }
            }
        return transform(raw, item, background, opts)
    }

    private fun renderEdited(item: Source, edge: Int = 0, dpi: Int = 0): Bitmap {
        val raw = openPdf(source(item)).use { render(it, item.page, dpi, edge) }
        if (item.ink.isNotEmpty()) {
            val canvas = Canvas(raw)
            val pen =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
            for (stroke in item.ink) {
                pen.color = stroke.color
                pen.strokeWidth = stroke.thickness * min(raw.width, raw.height)
                val path = Path()
                for (i in 0 until stroke.xy.size - 1 step 2) {
                    val x = stroke.xy[i] * raw.width
                    val y = stroke.xy[i + 1] * raw.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, pen)
            }
        }
        return transform(raw, item, Backdrop.WHITE, Options())
    }

    private fun render(pdf: PdfRenderer, index: Int, dpi: Int, edge: Int = 0): Bitmap =
        pdf.openPage(index).use { page ->
            val scale = if (edge > 0) edge.toDouble() / max(page.width, page.height) else dpi / 72.0
            val w = max(1, (page.width * scale).roundToInt())
            val h = max(1, (page.height * scale).roundToInt())
            checkMemory(w, h)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
                page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }

    @Synchronized
    fun preview(item: Source, index: Int, edge: Int): Bitmap =
        if (item.media) MediaEngine.frame(source(item), item.start, edge)
        else if (item.page >= 0) renderEdited(item, edge)
        else if (item.pages > 0) openPdf(source(item)).use { render(it, index, 0, edge) }
        else decode(item, edge, Backdrop.TRANSPARENT)

    private fun makePdf(d: Draft, file: File, stop: () -> Unit, report: (Progress) -> Unit) {
        val total = d.items.size
        val o = d.options
        ImagePdf(file).use { writer ->
            d.items.forEachIndexed { i, item ->
                stop()
                report(Progress("正在排版第 ${i+1} 页", i, total))
                try {
                    val page = sheet(item, o)
                    val limit =
                        when (o.fidelity) {
                            Fidelity.CLEAR -> Int.MAX_VALUE
                            Fidelity.BALANCED ->
                                (max(page.imageW, page.imageH) * 150 / 72).roundToInt()
                            Fidelity.SMALL -> (max(page.imageW, page.imageH) * 96 / 72).roundToInt()
                        }
                    val image = decode(item, limit, o.background, o)
                    try {
                        writer.add(image, page, o, stop)
                    } finally {
                        image.recycle()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    error("第 ${i+1} 页 · ${e.readable()}")
                }
            }
            writer.finish()
        }
        stop()
        report(Progress("正在校验 PDF", total, total))
        openPdf(file).use { pdf ->
            check(pdf.pageCount == total) { "输出页数与选择不一致" }
            for (i in d.items.indices) {
                stop()
                val area = sheet(d.items[i], o)
                pdf.openPage(i).use { page ->
                    check(page.width == area.w && page.height == area.h) { "第 ${i+1} 页尺寸校验失败" }
                }
                if (i == 0 || i == total / 2 || i == total - 1) render(pdf, i, 0, 256).recycle()
            }
        }
    }

    private fun encode(bitmap: Bitmap, file: File, options: Options) {
        if (options.format == Format.HEIF) {
            val writer =
                HeifWriter.Builder(
                        file.path,
                        bitmap.width,
                        bitmap.height,
                        HeifWriter.INPUT_MODE_BITMAP,
                    )
                    .setQuality(options.quality)
                    .setMaxImages(1)
                    .build()
            writer.use {
                writer.start()
                writer.addBitmap(bitmap)
                writer.stop(30000)
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            check(bounds.outWidth == bitmap.width && bounds.outHeight == bitmap.height) {
                "此设备无法编码此尺寸的 HEIC"
            }
            return
        }
        if (!options.format.direct) {
            MediaEngine.image(bitmap, file, options)
            return
        }
        val format =
            when (options.format) {
                Format.JPEG -> Bitmap.CompressFormat.JPEG
                Format.PNG -> Bitmap.CompressFormat.PNG
                Format.WEBP ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        if (options.lossless) Bitmap.CompressFormat.WEBP_LOSSLESS
                        else Bitmap.CompressFormat.WEBP_LOSSY
                    } else error("WebP 编码需要 Android 11 或更高版本")
                else -> error("不支持的图片格式")
            }
        file.outputStream().buffered().use {
            check(bitmap.compress(format, options.quality, it)) { "图片编码失败" }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        check(
            bounds.outWidth == bitmap.width &&
                bounds.outHeight == bitmap.height &&
                bounds.outMimeType == options.format.mime &&
                file.length() > 0
        ) {
            "输出图片校验失败"
        }
    }

    fun convert(
        d: Draft,
        keep: List<Output> = emptyList(),
        excluded: Set<Int> = emptySet(),
        stop: () -> Unit = {},
        report: (Progress) -> Unit = {},
    ): ResultSet {
        require(d.items.isNotEmpty()) { "请先选择文件" }
        if (d.tool in setOf(Tool.MEDIA, Tool.EDIT, Tool.ARCHIVE, Tool.DOCUMENT))
            return extended(d, keep, excluded, stop, report)
        val used = keep.map { it.name.lowercase() }.toMutableSet()
        val finished = keep.map { it.index }.toSet() + excluded
        val jobs =
            (if (d.tool == Tool.PDF) listOf(0) else d.positions()).filterNot { it in finished }
        val results = keep.toMutableList()
        val errors = mutableListOf<Issue>()
        val pdf = if (d.tool == Tool.PAGES) openPdf(source(d.items.first())) else null
        val opts = d.options
        try {
            for ((step, i) in jobs.withIndex()) {
                stop()
                val requested = d.outputName(i)
                var name = requested
                var n = 1
                while (name.lowercase() in used) {
                    n++
                    name =
                        requested.substringBeforeLast('.') +
                            "_$n." +
                            requested.substringAfterLast('.')
                }
                used.add(name.lowercase())
                // Avoid sharing a URI with a later result of the same display name.
                val file =
                    File(outputs, UUID.randomUUID().toString() + "." + name.substringAfterLast('.'))
                try {
                    check(outputs.usableSpace > (16L shl 20)) { "剩余空间不足" }
                    if (d.tool == Tool.PDF) makePdf(d, file, stop, report)
                    else {
                        report(
                            Progress(
                                if (pdf != null) "正在渲染第 ${i+1} 页" else "正在转换第 ${i+1} 张",
                                step,
                                jobs.size,
                            )
                        )
                        val bitmap =
                            if (pdf != null) render(pdf, i, opts.dpi)
                            else
                                decode(
                                    d.items[i],
                                    opts.edge.toIntOrNull() ?: Int.MAX_VALUE,
                                    opts.background,
                                    opts,
                                )
                        try {
                            encode(bitmap, file, opts)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    stop()
                    results +=
                        Output(
                            i,
                            name,
                            if (d.tool == Tool.PDF) "application/pdf" else opts.format.mime,
                            file.length(),
                            storageKey = file.name,
                        )
                } catch (e: Throwable) {
                    file.delete()
                    if (e !is Exception || e is CancellationException || d.tool == Tool.PDF) throw e
                    errors += Issue(i, e.readable())
                }
            }
        } catch (t: Throwable) {
            // A cancelled conversion is atomic with respect to its existing results.
            results.filterNot { it.index in finished }.forEach { result(it).delete() }
            throw t
        } finally {
            pdf?.close()
        }
        return ResultSet(results.sortedBy { it.index }, errors, excluded)
    }

    private fun extended(
        d: Draft,
        keep: List<Output>,
        excluded: Set<Int>,
        stop: () -> Unit,
        report: (Progress) -> Unit,
    ): ResultSet {
        val o = d.options
        val active = d.items
        val completed = keep.toMutableList()
        val errors = mutableListOf<Issue>()
        val names = keep.map { it.name.lowercase() }.toMutableSet()
        fun export(index: Int, name: String, mime: String, action: (File) -> Unit) {
            if (index in excluded || keep.any { it.index == index }) return
            stop()
            var n = name
            var i = 1
            while (!names.add(n.lowercase())) n =
                name.substringBeforeLast('.') + "_" + (++i) + "." + name.substringAfterLast('.')
            val file = File(outputs, UUID.randomUUID().toString() + "." + n.substringAfterLast('.'))
            try {
                action(file)
                stop()
                check(file.isFile) { "未生成文件" }
                completed += Output(index, n, mime, file.length(), storageKey = file.name)
            } catch (t: Throwable) {
                file.delete()
                if (t is CancellationException || t !is Exception) throw t
                errors += Issue(index, t.readable())
            }
        }
        val first = active.first()
        val prefix = cleanStem(o.prefix.ifBlank { first.name.substringBeforeLast('.') })
        try {
            when (d.tool) {
                Tool.MEDIA -> {
                    val p = Preset.of(o)
                    active.forEachIndexed { i, item ->
                        val stem =
                            if (o.prefix.isBlank()) cleanStem(item.name.substringBeforeLast('.'))
                            else prefix + if (active.size > 1) "_${i+1}" else ""
                        export(i, "$stem.${p.suffix}", p.mime) { dest ->
                            val span = (item.untilMs - item.start).coerceAtLeast(1)
                            fun progress(ms: Long) =
                                report(
                                    Progress(
                                        "${p.label} · ${i+1} / ${active.size}",
                                        (100 * ms / span).toInt().coerceIn(0, 100),
                                        if (span > 1) 100 else 0,
                                    )
                                )
                            progress(0)
                            MediaEngine.convert(source(item), item, dest, o, stop, ::progress)
                        }
                    }
                }
                Tool.EDIT -> {
                    val selected = pages(o.range, active.size).map { active[it - 1] }
                    val files = selected.associate { it.key to source(it) }
                    when (o.target) {
                        "PDF" ->
                            if (o.pdfSplit)
                                selected.forEachIndexed { i, s ->
                                    export(
                                        i,
                                        "${prefix}_${(i+1).toString().padStart(3,'0')}.pdf",
                                        "application/pdf",
                                    ) {
                                        DocumentEngine.writePages(files, listOf(s), it, stop) {}
                                        report(Progress("拆分 PDF", i + 1, selected.size))
                                    }
                                }
                            else
                                export(0, "$prefix.pdf", "application/pdf") {
                                    DocumentEngine.writePages(files, selected, it, stop, report)
                                }
                        "TXT" ->
                            export(0, "$prefix.txt", "text/plain") {
                                DocumentEngine.extractText(files, selected, it, stop)
                            }
                        else -> {
                            val fmt = Format.valueOf(o.target)
                            val useOriginalNumbers =
                                files.size == 1 &&
                                    selected.zipWithNext().all { (a, b) -> a.page < b.page }
                            selected.forEachIndexed { i, s ->
                                val number = if (useOriginalNumbers) s.page + 1 else i + 1
                                export(
                                    i,
                                    "${prefix}_${number.toString().padStart(3,'0')}.${fmt.ext}",
                                    fmt.mime,
                                ) { dest ->
                                    report(Progress("导出第 ${s.page+1} 页", i, selected.size))
                                    val bitmap = renderEdited(s, dpi = o.dpi)
                                    try {
                                        encode(bitmap, dest, o.copy(format = fmt))
                                    } finally {
                                        bitmap.recycle()
                                    }
                                }
                            }
                        }
                    }
                }
                Tool.DOCUMENT -> {
                    val ext = o.target.lowercase()
                    export(0, "$prefix.$ext", mimeOf(ext)) { dest ->
                        report(Progress("转换为 ${o.target}", 0, 0))
                        DocumentEngine.document(source(first), first, o, dest, stop)
                    }
                }
                Tool.ARCHIVE -> {
                    if (o.target == "ZIP")
                        export(0, "$prefix.zip", "application/zip") { dest ->
                            val used = mutableSetOf<String>()
                            java.util.zip.ZipOutputStream(dest.outputStream().buffered()).use { zip
                                ->
                                active.forEachIndexed { i, s ->
                                    val raw = cleanStem(s.name)
                                    var path = raw
                                    var j = 1
                                    while (!used.add(path)) path = "${++j}_$raw"
                                    zip.putNextEntry(java.util.zip.ZipEntry(path))
                                    report(Progress("打包文件", i, active.size))
                                    source(s).inputStream().use {
                                        copyArchive(it, zip, Long.MAX_VALUE, stop)
                                    }
                                    zip.closeEntry()
                                }
                            }
                        }
                    else {
                        var remaining = min(outputs.usableSpace / 2, 2L shl 30)
                        fun extract(i: Int, title: String, input: InputStream) {
                            require(i < 1000) { "只支持解压 1000 项以内的文件" }
                            val base =
                                cleanStem(title.substringAfterLast('/').substringAfterLast('\\'))
                            val ext = base.substringAfterLast('.', "").lowercase()
                            val safe = if (ext.isBlank()) "$base.bin" else base
                            export(i, safe, mimeOf(ext)) { dest ->
                                report(Progress("解压第 ${i+1} 项", 0, 0))
                                dest.outputStream().use {
                                    remaining -= copyArchive(input, it, remaining, stop)
                                }
                            }
                        }
                        if (first.container.startsWith("gz"))
                            java.util.zip.GZIPInputStream(source(first).inputStream()).use {
                                extract(0, prefix, it)
                            }
                        else
                            java.util.zip.ZipFile(source(first)).use { zip ->
                                require(zip.size() <= 1000) { "解压条目超过 1000 项" }
                                val entries =
                                    zip.entries().asSequence().filterNot { it.isDirectory }.toList()
                                require(entries.isNotEmpty()) { "没有可解压的文件" }
                                entries.forEachIndexed { i, e ->
                                    stop()
                                    require(e.size in 0..remaining) { "解压空间不足或超过 2 GB 限制" }
                                    zip.getInputStream(e).use { extract(i, e.name, it) }
                                }
                            }
                    }
                }
                else -> error("无效的转换方式")
            }
        } catch (t: Throwable) {
            completed.filter { it !in keep }.forEach { result(it).delete() }
            throw t
        }
        return ResultSet(completed.sortedBy { it.index }, errors, excluded)
    }
}

private fun copyArchive(
    input: InputStream,
    out: OutputStream,
    limit: Long,
    stop: () -> Unit,
): Long {
    var count = 0L
    val buf = ByteArray(65536)
    while (true) {
        stop()
        val n = input.read(buf)
        if (n < 0) return count
        count += n
        require(count <= limit) { "文件超过解压上限" }
        out.write(buf, 0, n)
    }
}

fun mimeOf(ext: String) =
    android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        ?: when (ext) {
            "json" -> "application/json"
            "vtt",
            "md",
            "ass",
            "srt",
            "csv",
            "tsv" -> "text/plain"
            else -> "application/octet-stream"
        }

fun colorAdjust(o: Options): ColorMatrix {
    val matrix = ColorMatrix()
    if (o.effect == 1) matrix.setSaturation(0f)
    if (o.effect == 2) matrix.setSaturation(1.45f)
    val v = o.contrast
    val b = 128f * (1 - v) + o.brightness * 255
    matrix.postConcat(
        ColorMatrix(
            floatArrayOf(v, 0f, 0f, 0f, b, 0f, v, 0f, 0f, b, 0f, 0f, v, 0f, b, 0f, 0f, 0f, 1f, 0f)
        )
    )
    return matrix
}

private fun transform(raw: Bitmap, s: Source, bg: Backdrop, o: Options): Bitmap {
    val adjust = o.effect != 0 || o.brightness != 0f || o.contrast != 1f
    if (
        s.turn == 0 &&
            !s.mirror &&
            !s.crop.active &&
            !adjust &&
            raw.config == Bitmap.Config.ARGB_8888 &&
            raw.colorSpace?.isSrgb == true
    ) {
        if (!raw.hasAlpha() || bg == Backdrop.TRANSPARENT) return raw
        if (raw.isMutable) {
            Canvas(raw).drawColor(bg.argb, PorterDuff.Mode.DST_OVER)
            raw.setHasAlpha(false)
            return raw
        }
    }
    try {
        val w = if (s.turn % 2 == 0) raw.width else raw.height
        val h = if (s.turn % 2 == 0) raw.height else raw.width
        val bitmap =
            Bitmap.createBitmap(
                max(1, (w * s.crop.width).roundToInt()),
                max(1, (h * s.crop.height).roundToInt()),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        canvas.drawColor(bg.argb)
        canvas.translate(w * (.5f - s.crop.l), h * (.5f - s.crop.t))
        if (s.mirror) canvas.scale(-1f, 1f)
        canvas.rotate(s.turn * 90f)
        canvas.drawBitmap(
            raw,
            -raw.width * .5f,
            -raw.height * .5f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply {
                if (adjust) colorFilter = ColorMatrixColorFilter(colorAdjust(o))
            },
        )
        if (bg != Backdrop.TRANSPARENT) bitmap.setHasAlpha(false)
        return bitmap
    } finally {
        raw.recycle()
    }
}

fun heifAvailable(): Boolean =
    android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any {
        it.isEncoder &&
            it.supportedTypes.any { t -> t == "image/vnd.android.heic" || t == "video/hevc" }
    }

fun Format.available(): Boolean = this != Format.HEIF || heifAvailable()
