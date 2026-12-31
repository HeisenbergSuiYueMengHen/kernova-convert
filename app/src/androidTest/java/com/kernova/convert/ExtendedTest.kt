package com.kernova.convert

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ExtendedTest {
    val ins = InstrumentationRegistry.getInstrumentation()
    val e = Engine(File(ins.targetContext.cacheDir, "v2"))

    fun load(name: String): Source {
        val file = File(e.inputs, name)
        ins.context.assets.open(name).use { f -> file.outputStream().use { f.copyTo(it) } }
        return e.probe(file, name)
    }

    fun run(d: Draft): File {
        val r = e.convert(d)
        assertTrue("${d.options.target} ${r.errors}", r.errors.isEmpty())
        return e.result(r.outputs.single()).also { assertTrue(it.length() > 0) }
    }

    @Test
    fun mediaMatrix() {
        val s = load("landscape.mp4")
        assertTrue(s.audio && s.duration > 3500)
        val failures = mutableListOf<String>()
        for (p in Preset.entries) try {
            val out =
                run(
                    Draft(
                        Tool.MEDIA,
                        listOf(s.copy(start = 500, end = 2000, crop = Crop(.1f, .1f, .9f, .9f))),
                        Options(target = p.name, edge = "240"),
                    )
                )
            if (p == Preset.WEBP) {
                val reloaded =
                    e.probe(out.copyTo(File(e.inputs, "reopen.webp"), true), "reopen.webp")
                assertTrue(reloaded.animated)
                run(Draft(Tool.MEDIA, listOf(reloaded), Options(target = "MP4")))
            } else {
                val m = MediaEngine.inspect(out, out.name)
                if (!p.audio && !p.animated) assertTrue(m.audio)
                if (!p.audio) assertEquals(240, m.width)
                if (m.duration > 0) assertTrue("duration ${m.duration}", m.duration in 1100L..2000L)
            }
        } catch (t: Throwable) {
            failures += "${p.name} ${t.message}"
        }
        assertTrue(failures.joinToString(" | "), failures.isEmpty())
        val a = load("sample.flac")
        assertEquals(Kind.AUDIO, a.kind)
        assertEquals(960, MediaEngine.waveform(e.source(a), a.duration) {}.width)
        val audio = run(Draft(Tool.MEDIA, listOf(a), Options(target = "MP3")))
        assertTrue(MediaEngine.inspect(audio, audio.name).audio)
        val gif = load("animation.gif")
        assertTrue(gif.animated)
        run(Draft(Tool.MEDIA, listOf(gif), Options(target = "MP4")))
    }

    @Test
    fun highBitDepth() {
        val s = load("deep.png")
        assertTrue(s.wide)
        val img = run(Draft(Tool.IMAGE, listOf(s), Options(format = Format.PNG)))
        assertTrue(BitmapFactory.decodeFile(img.path).colorSpace!!.isSrgb)
        val a = load("av1.mkv")
        assertTrue(a.info.contains("AV1"))
        val mp4 = run(Draft(Tool.MEDIA, listOf(a), Options(target = "MP4")))
        assertEquals(160, MediaEngine.inspect(mp4, mp4.name).width)
    }

    @Test
    fun colors() {
        val s = load("P3-1.png")
        assertTrue(s.wide)
        val failures = mutableListOf<String>()
        for (f in Format.entries) try {
            if (!f.available()) continue
            val file =
                run(
                    Draft(
                        Tool.IMAGE,
                        listOf(s.copy(crop = Crop(.25f, .25f, .75f, .75f))),
                        Options(format = f, edge = "320"),
                    )
                )
            assertTrue(file.length() > 15)
            val again =
                e.probe(file.copyTo(File(e.inputs, "result-${f.name}"), true), "img.${f.ext}")
            assertTrue(again.kind == Kind.IMAGE)
            if (f == Format.AVIF) {
                assertEquals(240, again.width)
                assertEquals(320, again.height)
            }
            assertTrue(e.preview(again, 0, 100).width > 0)
            if (f == Format.PNG) {
                val image = BitmapFactory.decodeFile(file.path)
                assertEquals(240, image.width)
                assertEquals(320, image.height)
                assertTrue(image.colorSpace!!.isSrgb)
            }
        } catch (t: Throwable) {
            failures += "${f.name}: ${t.message}"
        }
        assertTrue(failures.joinToString(" / "), failures.isEmpty())
        run(Draft(Tool.PDF, listOf(s), Options(prefix = "wide")))
    }

    @Test
    fun inkRotation() {
        val page =
            load("Field Notes.pdf")
                .copy(
                    page = 0,
                    turn = 1,
                    crop = Crop(.1f, .1f, .9f, .9f),
                    ink = listOf(Ink(0xffff0000.toInt(), .025f, listOf(.2f, .5f, .8f, .5f))),
                )
        val d = Draft(Tool.EDIT, listOf(page), Options(target = "PDF"))
        val pdf = run(d)
        val edited = e.probe(pdf.copyTo(File(e.inputs, "ink.pdf"), true), "ink.pdf")
        val preview = e.preview(edited.copy(page = 0), 0, 512)
        val png =
            BitmapFactory.decodeFile(run(d.copy(options = Options(target = "PNG", dpi = 72))).path)
        for (image in listOf(preview, png)) {
            for (y in listOf(.23f, .5f, .72f)) {
                val pixel = image.getPixel(image.width / 2, (image.height * y).toInt())
                assertTrue(
                    "ink: $pixel",
                    android.graphics.Color.red(pixel) > 240 &&
                        android.graphics.Color.green(pixel) < 20,
                )
            }
        }
    }

    @Test
    fun pagesAndText() {
        val s = load("Field Notes.pdf")
        val selection =
            listOf(s.copy(page = 2, crop = Crop(.1f, .1f, .9f, .9f)), s.copy(page = 0, turn = 1))
        val d = Draft(Tool.EDIT, selection, Options(target = "PDF"))
        val pdf = run(d)
        openPdf(pdf).use {
            assertEquals(2, it.pageCount)
            it.openPage(0).use { p -> assertEquals(384, p.width) }
            it.openPage(1).use { p -> assertEquals(640, p.width) }
        }
        val edited = e.probe(pdf.copyTo(File(e.inputs, "t.pdf"), true), "t.pdf")
        val text =
            run(Draft(Tool.EDIT, listOf(edited.copy(page = 1)), Options(target = "TXT"))).readText()
        assertTrue(text, text.contains("Coastline"))
        assertEquals(2, e.convert(d.copy(options = d.options.copy(pdfSplit = true))).outputs.size)
        val single = run(d.copy(options = Options(target = "PNG", range = "2", dpi = 72)))
        assertEquals(640, BitmapFactory.decodeFile(single.path).width)
    }

    @Test
    fun jsonErrorsDoNotEchoSourceText() {
        for (input in listOf("""{"value":"private-data"}""", """[{"private-data":""")) {
            val failure = runCatching { DocumentEngine.table(input, "json", "CSV") }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals(JSON_TABLE_HINT, failure!!.readable())
            assertFalse(failure.readable().contains("private-data"))
        }
    }

    @Test
    fun documentAndEncoding() {
        val book = File(e.inputs, "note.docx")
        java.util.zip.ZipOutputStream(book.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            zip.write(
                """<w:document xmlns:w="urn:test"><w:body><w:p><w:r><w:t>本地文档</w:t></w:r></w:p></w:body></w:document>"""
                    .toByteArray()
            )
            zip.closeEntry()
        }
        val txt =
            run(Draft(Tool.DOCUMENT, listOf(e.probe(book, book.name)), Options(target = "TXT")))
        assertEquals("本地文档", txt.readText().trim())
        val source = File(e.inputs, "book.txt")
        source.writeBytes("测试文本".toByteArray(charset("GB18030")))
        val doc = e.probe(source, source.name)
        assertEquals("测试文本", DocumentEngine.text(source, doc, Options(encoding = "GB18030")))
    }

    @Test
    fun textAndArchive() {
        val s = load("sample.srt")
        for (t in listOf("VTT", "ASS", "TXT", "PDF", "HTML")) run(
            Draft(Tool.DOCUMENT, listOf(s), Options(target = t))
        )
        val a = e.convert(Draft(Tool.ARCHIVE, listOf(s, s), Options(target = "ZIP")))
        val zip = e.result(a.outputs.single())
        val packed = e.probe(zip.copyTo(File(e.inputs, "archive.zip"), true), "archive.zip")
        val parts = e.convert(Draft(Tool.ARCHIVE, listOf(packed), Options(target = "解压")))
        assertEquals(2, parts.outputs.size)
        assertEquals(e.source(s).readText(), e.result(parts.outputs.first()).readText())
        val table = DocumentEngine.table("one,two\n1,\"test, test\"", "csv", "JSON")
        assertTrue(DocumentEngine.table(table, "json", "TSV").contains("test, test"))
    }
}
