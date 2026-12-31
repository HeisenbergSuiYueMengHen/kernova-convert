package com.kernova.convert

import android.graphics.*
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.*
import org.junit.Assert.*

class ConversionTest {
    private val dir =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "conversion-test")
    private val engine = Engine(dir)

    private fun picture(i: Int): Source {
        val f = File(engine.inputs, "img$i.png")
        val bm = Bitmap.createBitmap(480, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bm)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, i * 14, 175) }
        canvas.drawRect(0f, 0f, 240f, 360f, paint)
        paint.color = Color.WHITE
        paint.textSize = 64f
        canvas.drawText("页 $i", 25f, 160f, paint)
        f.outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bm.recycle()
        return engine.probe(f, f.name)
    }

    @Test
    fun roundTrip() {
        val items = (1..12).map { picture(if (it == 12) 1 else it) }.toMutableList()
        assertNotEquals(items.first().id, items.last().id)
        items[1] = items[1].copy(turn = 1)
        val result =
            engine.convert(
                Draft(
                    Tool.PDF,
                    items,
                    Options(background = Backdrop.TRANSPARENT, prefix = "twelve"),
                )
            )
        val pdf = engine.result(result.outputs.single())
        val input =
            engine.probe(pdf.copyTo(File(engine.inputs, pdf.name), overwrite = true), pdf.name)
        assertEquals(12, input.pages)
        val extracted =
            engine.convert(
                Draft(Tool.PAGES, listOf(input), Options(range = "1,2-5,8,12", dpi = 72))
            )
        assertTrue(extracted.errors.isEmpty())
        assertEquals(7, extracted.outputs.size)
        extracted.outputs.forEach { out ->
            val image = BitmapFactory.decodeFile(engine.result(out).path)
            assertEquals(595, image.width)
            val rotated = out.index == 1
            assertEquals(if (rotated) 397 else 893, image.height)
            val p = image.getPixel(if (rotated) 550 else 5, 5)
            assertNear(14 * (if (out.index == 11) 1 else out.index + 1), Color.green(p), 2)
            assertEquals(Color.WHITE, image.getPixel(590, image.height - 2))
            image.recycle()
        }
    }

    @Test
    fun imageBatchAndRetry() {
        val good = picture(5)
        val broken = good.copy(key = "absent", name = "gone.png")
        val opts = Options(format = Format.JPEG, quality = 95, edge = "320")
        val draft = Draft(Tool.IMAGE, listOf(good, broken, good.copy(id = "other")), opts)
        val result = engine.convert(draft)
        assertEquals(2, result.outputs.map { it.name }.toSet().size)
        assertEquals(1, result.errors.single().index)
        val jpg = BitmapFactory.decodeFile(engine.result(result.outputs.first()).path)
        assertEquals(320, jpg.height)
        assertTrue(Color.red(jpg.getPixel(200, 310)) > 245)
        val fixed = engine.convert(draft.copy(items = listOf(good, good, good)), result.outputs)
        assertEquals(3, fixed.outputs.size)
        assertTrue(fixed.errors.isEmpty())
        val trimmed = result.without(result.outputs.first().storageKey)
        val retried = engine.convert(
            draft.copy(items = listOf(good, good, good)), trimmed.outputs, trimmed.excluded
        )
        assertEquals(listOf(1, 2), retried.outputs.map { it.index })
        assertEquals(setOf(0), retried.excluded)
        assertTrue(retried.errors.isEmpty())
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val webp =
                engine.convert(
                    Draft(
                        Tool.IMAGE,
                        listOf(good),
                        Options(format = Format.WEBP, background = Backdrop.TRANSPARENT),
                    )
                )
            assertEquals(
                0,
                Color.alpha(
                    BitmapFactory.decodeFile(engine.result(webp.outputs.single()).path)
                        .getPixel(450, 500)
                ),
            )
        }
    }

    @Test
    fun presetsAndCancel() {
        val d =
            Draft(
                Tool.PDF,
                listOf(picture(4)),
                Options(paper = Paper.A4, margin = 10, prefix = "small", fidelity = Fidelity.SMALL),
            )
        val file = engine.result(engine.convert(d).outputs.single())
        assertEquals(842, engine.probe(file, "small.pdf").height)
        val other =
            d.copy(options = d.options.copy(fidelity = Fidelity.BALANCED, prefix = "balanced"))
        val before = engine.outputs.listFiles()!!.toSet()
        var n = 0
        val error =
            runCatching {
                    engine.convert(other, stop = { if (++n > 3) throw CancellationException() })
                }
                .exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(before, engine.outputs.listFiles()!!.toSet())
        assertTrue(engine.convert(other).outputs.isNotEmpty())
    }

    @Test
    fun damagedPageFailsWholeDocument() {
        val item = picture(3)
        val before = engine.outputs.listFiles()!!.toSet()
        val items = List(12) { if (it == 6) item.copy(key = "bad") else item }
        val error =
            runCatching { engine.convert(Draft(Tool.PDF, items, Options(prefix = "damaged"))) }
                .exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("第 7 页"))
        assertEquals(before, engine.outputs.listFiles()!!.toSet())
    }

    private fun assertNear(expected: Int, actual: Int, delta: Int) {
        assertTrue("expected $expected, got $actual", kotlin.math.abs(expected - actual) <= delta)
    }

    @Test
    fun cameraOrientationAndPrivacy() {
        val file = File(engine.inputs, "camera.jpg")
        val image = Bitmap.createBitmap(360, 240, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.WHITE)
        Canvas(image).drawRect(0f, 0f, 180f, 120f, Paint().apply { color = Color.RED })
        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 98, it) }
        image.recycle()
        android.media.ExifInterface(file).apply {
            setAttribute("Orientation", "6")
            setAttribute("GPSLatitude", "12/1,20/1,30/1")
            setAttribute("GPSLatitudeRef", "N")
            setAttribute("GPSLongitude", "120/1,1/1,10/1")
            setAttribute("GPSLongitudeRef", "E")
            saveAttributes()
        }
        assertNotNull(android.media.ExifInterface(file).getAttribute("GPSLatitude"))
        val s = engine.probe(file, "camera.jpg")
        assertEquals(240, s.w)
        val result =
            engine.convert(
                Draft(Tool.IMAGE, listOf(s), Options(format = Format.JPEG, prefix = "safe"))
            )
        val out = engine.result(result.outputs.single())
        assertNull(android.media.ExifInterface(out).getAttribute("GPSLatitude"))
        val bm = BitmapFactory.decodeFile(out.path)
        assertEquals(240, bm.width)
        assertEquals(360, bm.height)
        assertTrue(Color.green(bm.getPixel(200, 60)) < 15)
        assertTrue(Color.green(bm.getPixel(30, 300)) > 240)
    }

    @Test
    fun hundredPageBatch() {
        val file = File(engine.inputs, "large.jpg")
        val image = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.WHITE)
        val canvas = Canvas(image)
        val paint =
            Paint().apply {
                color = Color.BLUE
                textSize = 320f
            }
        canvas.drawText("4000 × 3000", 450f, 1200f, paint)
        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        image.recycle()
        val s = engine.probe(file, "large.jpg")
        val repeated = List(100) { s.copy(id = it.toString()) }
        val pdf =
            engine.convert(
                Draft(Tool.PDF, repeated, Options(fidelity = Fidelity.BALANCED, prefix = "stress"))
            )
        assertEquals(100, engine.probe(engine.result(pdf.outputs.single()), "stress.pdf").pages)
    }
}
