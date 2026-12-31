package com.kernova.convert

import android.graphics.Bitmap
import java.io.File
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Image-only PDF 1.4. All syntax is generated locally. No input bytes are interpreted as PDF
 * commands.
 */
internal class ImagePdf(file: File) : AutoCloseable {
    private val sink =
        object : OutputStream() {
            val stream = file.outputStream().buffered(65536)
            var position = 0L

            override fun write(b: Int) {
                stream.write(b)
                position++
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                stream.write(b, off, len)
                position += len
            }

            override fun close() = stream.close()
        }
    private val offsets = mutableListOf(0L, 0L, 0L)
    private val pageIds = mutableListOf<Int>()

    private fun allocate(): Int {
        offsets.add(0L)
        return offsets.lastIndex
    }

    private fun text(s: String) = sink.write(s.toByteArray(Charsets.ISO_8859_1))

    private fun start(id: Int) {
        offsets[id] = sink.position
        text("$id 0 obj\n")
    }

    private fun obj(id: Int, body: String) {
        start(id)
        text("$body\nendobj\n")
    }

    init {
        text("%PDF-1.4\n%âãÏÓ\n")
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
    }

    // An indirect Length lets us flush each stream immediately, including its optional soft mask.
    private fun raster(
        bitmap: Bitmap,
        alpha: Boolean,
        small: Boolean,
        mask: Int?,
        checkStop: () -> Unit,
    ): Int {
        val id = allocate()
        val lengthId = allocate()
        val w = bitmap.width
        val h = bitmap.height
        val cs = if (alpha) "DeviceGray" else "DeviceRGB"
        val filter = if (small) "DCTDecode" else "FlateDecode"
        val smask = mask?.let { "/SMask $it 0 R" }.orEmpty()
        start(id)
        text(
            "<< /Type /XObject /Subtype /Image /Width $w /Height $h /BitsPerComponent 8 /ColorSpace /$cs /Filter /$filter $smask /Length $lengthId 0 R >>\nstream\n"
        )
        val begin = sink.position
        if (small) {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, sink)) { "JPEG 编码失败" }
        } else {
            val deflater = Deflater(4)
            try {
                val zip = DeflaterOutputStream(sink, deflater, 32768)
                val pixels = IntArray(w)
                val line = ByteArray(w * if (alpha) 1 else 3)
                for (y in 0 until h) {
                    if (y % 64 == 0) checkStop()
                    bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
                    var k = 0
                    for (p in pixels) {
                        if (alpha) line[k++] = (p ushr 24).toByte()
                        else {
                            line[k++] = (p ushr 16).toByte()
                            line[k++] = (p ushr 8).toByte()
                            line[k++] = p.toByte()
                        }
                    }
                    zip.write(line)
                }
                zip.finish()
            } finally {
                deflater.end()
            }
        }
        val length = sink.position - begin
        text("\nendstream\nendobj\n")
        obj(lengthId, length.toString())
        return id
    }

    fun add(bitmap: Bitmap, area: Sheet, opts: Options, checkStop: () -> Unit) {
        val mask =
            if (opts.background == Backdrop.TRANSPARENT && bitmap.hasAlpha())
                raster(bitmap, true, false, null, checkStop)
            else null
        val img = raster(bitmap, false, opts.fidelity == Fidelity.SMALL, mask, checkStop)
        val background =
            when (opts.background) {
                Backdrop.TRANSPARENT -> ""
                Backdrop.WHITE -> "1 g 0 0 ${area.w} ${area.h} re f\n"
                Backdrop.BLACK -> "0 g 0 0 ${area.w} ${area.h} re f\n"
            }
        val draw =
            background +
                String.format(
                    Locale.US,
                    "q %.5f 0 0 %.5f %.5f %.5f cm /Im Do Q\n",
                    area.imageW,
                    area.imageH,
                    area.x,
                    area.y,
                )
        val content = allocate()
        obj(content, "<< /Length ${draw.length} >>\nstream\n${draw}endstream")
        val page = allocate()
        obj(
            page,
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${area.w} ${area.h}] /Resources << /XObject << /Im $img 0 R >> >> /Contents $content 0 R >>",
        )
        pageIds.add(page)
    }

    fun finish() {
        require(pageIds.isNotEmpty())
        obj(
            2,
            "<< /Type /Pages /Count ${pageIds.size} /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] >>",
        )
        val pos = sink.position
        text("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
        for (offset in offsets.drop(1)) {
            require(offset in 1..9999999999L) { "文件过大，请拆批生成" }
            text(offset.toString().padStart(10, '0') + " 00000 n \n")
        }
        text("trailer\n<< /Size ${offsets.size} /Root 1 0 R >>\nstartxref\n$pos\n%%EOF\n")
    }

    override fun close() = sink.close()
}
