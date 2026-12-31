package com.kernova.convert

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.util.Xml
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.zip.*
import kotlin.math.*
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

object DocumentEngine {
    val textInputs =
        setOf(
            "txt",
            "md",
            "markdown",
            "log",
            "csv",
            "tsv",
            "srt",
            "ass",
            "ssa",
            "vtt",
            "json",
            "xml",
            "html",
            "htm",
            "yaml",
            "yml",
            "ini",
            "sql",
            "css",
            "js",
            "kt",
            "java",
            "py",
            "tex",
            "lrc",
            "properties",
        )
    val office = setOf("docx", "pptx", "xlsx", "odt", "odp", "ods", "epub")

    fun targets(s: Source): List<String> =
        when (s.container) {
            "srt",
            "ass",
            "ssa",
            "vtt" -> listOf("SRT", "VTT", "ASS", "TXT", "PDF")
            "csv",
            "tsv",
            "json" -> listOf("JSON", "CSV", "TSV", "TXT", "PDF")
            else -> listOf("TXT", "PDF", "HTML", "MD")
        }

    fun source(file: File, suffix: String, name: String): Source {
        require(file.length() <= (if (suffix in office) 100L else 8L) * 1024 * 1024) { "文档过大，建议拆分" }
        return Source(
            name,
            file.name,
            1,
            1,
            kind = Kind.DOCUMENT,
            container = suffix,
            info = suffix.uppercase(),
        )
    }

    private fun xml(
        data: ByteArray,
        shared: List<String> = emptyList(),
        strings: Boolean = false,
    ): String {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(data.inputStream(), null)
        val b = StringBuilder()
        var link = false
        var field = ""
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    field = parser.name
                    when (field) {
                        "c" -> link = parser.getAttributeValue(null, "t") == "s"
                        "br" -> b.append('\n')
                        "tab" -> b.append('\t')
                    }
                }
                XmlPullParser.TEXT ->
                    if (!parser.isWhitespace) {
                        val t = parser.text
                        if (field == "v" && link)
                            b.append(shared.getOrNull(t.toIntOrNull() ?: -1).orEmpty())
                        else if (field != "f") b.append(t)
                    }
                XmlPullParser.END_TAG ->
                    when (parser.name) {
                        "p",
                        "row",
                        "h",
                        "li",
                        "tr" -> if (!strings) b.append('\n')
                        "si" -> b.append('\n')
                        "c",
                        "td" -> b.append('\t')
                    }
            }
            parser.next()
        }
        return b.toString()
    }

    private fun officeText(file: File, ext: String): String =
        ZipFile(file).use { zip ->
            var left = 24 * 1024 * 1024
            fun read(e: ZipEntry): ByteArray {
                require(e.size in 0..left.toLong()) { "解压后的文本过大" }
                val bytes = zip.getInputStream(e).use { it.readBounded(left) }
                left -= bytes.size
                return bytes
            }
            val shared =
                zip.getEntry("xl/sharedStrings.xml")
                    ?.let { xml(read(it), strings = true).lines() }
                    .orEmpty()
            val parts =
                zip.entries()
                    .asSequence()
                    .filter {
                        val n = it.name
                        when (ext) {
                            "docx" -> n == "word/document.xml"
                            "pptx" -> Regex("""ppt/slides/slide\d+\.xml""").matches(n)
                            "xlsx" -> Regex("""xl/worksheets/sheet\d+\.xml""").matches(n)
                            "epub" -> n.endsWith(".xhtml") || n.endsWith(".html")
                            else -> n == "content.xml"
                        }
                    }
                    .take(1000)
                    .sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 0 }
            parts
                .joinToString("\n") { xml(read(it), shared) }
                .also { require(it.isNotBlank()) { "未读到正文，文件可能加密或只含图片" } }
        }

    private fun InputStream.readBounded(limit: Int): ByteArray {
        val b = ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val n = read(block)
            if (n < 0) break
            require(b.size() + n <= limit) { "文件超过解压上限" }
            b.write(block, 0, n)
        }
        return b.toByteArray()
    }

    fun text(file: File, s: Source, o: Options): String {
        if (s.container in office) return officeText(file, s.container)
        val bytes = file.readBytes()
        val charset =
            when {
                o.encoding != "自动" -> o.encoding
                bytes.size > 1 &&
                    ((bytes[0].toInt() == -1 && bytes[1].toInt() == -2) ||
                        (bytes[0].toInt() == -2 && bytes[1].toInt() == -1)) -> "UTF-16"
                else -> "UTF-8"
            }
        val raw =
            runCatching {
                    Charset.forName(charset).newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                }
                .getOrElse {
                    require(o.encoding == "自动") { "源文件编码不匹配" }
                    String(bytes, Charset.forName("GB18030"))
                }
                .removePrefix("\uFEFF")
                .replace("\r\n", "\n")
                .replace('\r', '\n')
        require('\u0000' !in raw) { "疑似二进制数据，请选择正确的文字编码" }
        return if (s.container in listOf("html", "htm"))
            android.text.Html.fromHtml(raw, android.text.Html.FROM_HTML_MODE_COMPACT).toString()
        else raw
    }

    private fun rows(text: String, separator: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        fun next() {
            row.add(field.toString())
            field.clear()
        }
        while (i < text.length) {
            val c = text[i++]
            when {
                c == '"' ->
                    if (quoted && text.getOrNull(i) == '"') {
                        i++
                        field.append(c)
                    } else quoted = !quoted
                !quoted && c == separator -> next()
                !quoted && c == '\n' -> {
                    next()
                    rows += row
                    row = mutableListOf()
                }
                else -> field.append(c)
            }
            require(row.size <= 2000 && rows.size <= 100000) { "表格超过处理上限" }
        }
        require(!quoted) { "CSV 引号未闭合" }
        if (row.isNotEmpty() || field.isNotEmpty()) {
            next()
            rows += row
        }
        return rows
    }

    fun table(input: String, ext: String, output: String): String {
        val array =
            if (ext == "json") {
                // Android's parser may quote the entire source in its exception.
                try {
                    JSONArray(input)
                } catch (_: org.json.JSONException) {
                    throw IllegalArgumentException(JSON_TABLE_HINT)
                }
            } else {
                val data = rows(input, if (ext == "tsv") '\t' else ',')
                require(data.isNotEmpty()) { "表格为空，请选择包含列名的文件" }
                val head = data.first()
                require(head.distinct().size == head.size && head.none { it.isBlank() }) {
                    "首行需要不重复的列名"
                }
                JSONArray().apply {
                    data.drop(1).forEach { line ->
                        require(line.size == head.size) { "列数不一致，请检查分隔符" }
                        put(JSONObject().apply { head.forEachIndexed { i, h -> put(h, line[i]) } })
                    }
                }
            }
        if (output == "JSON") return array.toString(2)
        val objects =
            (0 until array.length()).map { array.optJSONObject(it) ?: error("请选择由对象组成的 JSON 数组") }
        val header = objects.flatMap { it.keys().asSequence().toList() }.distinct()
        val sep = if (output == "CSV") "," else "\t"
        fun encode(row: List<String>) =
            row.joinToString(sep) { v -> "\"" + v.replace("\"", "\"\"") + "\"" }
        return (listOf(encode(header)) +
                objects.map { obj -> encode(header.map { obj.optString(it, "") }) })
            .joinToString("\r\n")
    }

    fun writeTextPdf(text: String, dest: File, stop: () -> Unit) {
        require(text.length <= 500000) { "请先拆分超长文本" }
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 12f
                color = Color.BLACK
            }
        val doc = PdfDocument()
        try {
            var pageNo = 0
            fun begin(): PdfDocument.Page {
                return doc.startPage(PdfDocument.PageInfo.Builder(595, 842, ++pageNo).create())
            }
            var page = begin()
            var y = 50f
            try {
                text.lineSequence().forEach {
                    stop()
                    val line = it.replace("\t", "    ")
                    var i = 0
                    do {
                        if (y > 797) {
                            doc.finishPage(page)
                            page = begin()
                            y = 50f
                        }
                        val count =
                            if (line.isEmpty()) 0
                            else max(1, paint.breakText(line, i, line.length, true, 511f, null))
                        page.canvas.drawText(line, i, i + count, 42f, y, paint)
                        i += count
                        y += 19f
                    } while (i < line.length)
                }
            } finally {
                doc.finishPage(page)
            }
            dest.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        openPdf(dest).use { check(it.pageCount > 0) }
    }

    fun document(file: File, s: Source, o: Options, dest: File, stop: () -> Unit) {
        val target = o.target
        if (target in listOf("VTT", "SRT", "ASS")) {
            val temp = File.createTempFile("subtitle", "." + s.container, dest.parentFile)
            try {
                temp.writeText(text(file, s, o))
                MediaEngine.subtitle(temp, dest, target, stop)
            } finally {
                temp.delete()
            }
            return
        }
        val value = text(file, s, o)
        when (target) {
            "PDF" -> writeTextPdf(value, dest, stop)
            "JSON",
            "CSV",
            "TSV" -> dest.writeText(table(value, s.container, target))
            "HTML" ->
                dest.writeText(
                    "<!doctype html><meta charset=utf-8><pre>" +
                        android.text.TextUtils.htmlEncode(value) +
                        "</pre>"
                )
            else -> dest.writeText(value)
        }
    }

    fun writePages(
        files: Map<String, File>,
        items: List<Source>,
        dest: File,
        stop: () -> Unit,
        report: (Progress) -> Unit,
    ) {
        require(files.size <= 48) { "一次最多合并 48 份 PDF" }
        val opened = mutableMapOf<String, PDDocument>()
        fun buffer() = MemoryUsageSetting.setupMixed(12L * 1024 * 1024).setTempDir(dest.parentFile)
        try {
            PDDocument(buffer()).use { out ->
                items.forEachIndexed { i, item ->
                    stop()
                    report(Progress("正在整理第 ${i+1} 页", i, items.size))
                    val doc =
                        opened.getOrPut(item.key) {
                            PDDocument.load(files.getValue(item.key), buffer())
                        }
                    require(!doc.isEncrypted && doc.currentAccessPermission.canAssembleDocument()) {
                        "受保护 PDF 不支持页面编辑"
                    }
                    require(doc.signatureDictionaries.isEmpty()) { "重新排版会使签名失效，请使用未签名的副本" }
                    val original = doc.getPage(item.page)
                    val page = out.importPage(original)
                    page.resources = original.resources
                    val rotation = (original.rotation + item.turn * 90 + 360) % 360
                    page.rotation = rotation
                    if (item.ink.isNotEmpty()) {
                        val b = original.cropBox
                        PDPageContentStream(
                                out,
                                page,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            )
                            .use { pen ->
                                pen.setLineCapStyle(1)
                                pen.setLineJoinStyle(1)
                                for (stroke in item.ink) {
                                    val c = stroke.color
                                    pen.setStrokingColor(
                                        Color.red(c) / 255f,
                                        Color.green(c) / 255f,
                                        Color.blue(c) / 255f,
                                    )
                                    pen.setLineWidth(stroke.thickness * min(b.width, b.height))
                                    for (j in 0 until stroke.xy.size - 1 step 2) {
                                        val (u, v) =
                                            rotatedPoint(
                                                stroke.xy[j],
                                                stroke.xy[j + 1],
                                                -original.rotation / 90,
                                            )
                                        val x = b.lowerLeftX + u * b.width
                                        val y = b.lowerLeftY + (1 - v) * b.height
                                        if (j == 0) pen.moveTo(x, y) else pen.lineTo(x, y)
                                    }
                                    pen.stroke()
                                }
                            }
                    }
                    if (item.crop.active) {
                        val c = item.crop.rotated(-rotation / 90)
                        val b = original.cropBox
                        fun snap(x: Float) = round(x * 1000) / 1000
                        val rect =
                            PDRectangle(
                                snap(b.lowerLeftX + c.l * b.width),
                                snap(b.lowerLeftY + (1 - c.b) * b.height),
                                snap(c.width * b.width),
                                snap(c.height * b.height),
                            )
                        page.cropBox = rect
                        page.mediaBox = rect
                    }
                }
                stop()
                out.save(dest)
            }
        } finally {
            opened.values.forEach { it.close() }
        }
        openPdf(dest).use { check(it.pageCount == items.size) { "文档页数校验失败" } }
    }

    fun extractText(files: Map<String, File>, items: List<Source>, dest: File, stop: () -> Unit) {
        dest.bufferedWriter().use { writer ->
            var current: String? = null
            var active: PDDocument? = null
            try {
                items.forEach { s ->
                    stop()
                    if (s.key != current) {
                        active?.close()
                        active =
                            PDDocument.load(
                                files.getValue(s.key),
                                MemoryUsageSetting.setupMixed(12L shl 20)
                                    .setTempDir(dest.parentFile),
                            )
                        current = s.key
                    }
                    val doc = checkNotNull(active)
                    require(doc.currentAccessPermission.canExtractContent()) { "文档不允许提取文本" }
                    doc.getPage(s.page).rotation = 0
                    val strip =
                        PDFTextStripper().apply {
                            startPage = s.page + 1
                            endPage = s.page + 1
                        }
                    writer.appendLine(strip.getText(doc))
                }
            } finally {
                active?.close()
            }
        }
        require(dest.inputStream().bufferedReader().useLines { it.any(String::isNotBlank) }) {
            "未检测到文字层，扫描件需要 OCR"
        }
    }
}
