package com.kernova.convert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.*
import org.json.JSONObject

class ConvertApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MediaEngine.bin = File(applicationInfo.nativeLibraryDir)
        PDFBoxResourceLoader.init(this)
    }
}

enum class Preset(
    val label: String,
    val suffix: String,
    val mime: String,
    val codec: String,
    val sound: String = "",
) {
    MP4("MP4", "mp4", "video/mp4", "libx264", "aac"),
    HEVC("MP4 · H.265", "mp4", "video/mp4", "libx265", "aac"),
    AV1("MP4 · AV1", "mp4", "video/mp4", "libaom-av1", "aac"),
    MOV("MOV", "mov", "video/quicktime", "libx264", "aac"),
    MKV("MKV", "mkv", "video/x-matroska", "libx264", "aac"),
    WEBM("WebM", "webm", "video/webm", "libvpx-vp9", "libopus"),
    AVI("AVI", "avi", "video/x-msvideo", "mpeg4", "libmp3lame"),
    FLV("FLV", "flv", "video/x-flv", "libx264", "aac"),
    TS("TS", "ts", "video/mp2t", "libx264", "aac"),
    MPEG("MPEG", "mpg", "video/mpeg", "mpeg2video", "mp2"),
    M4V("M4V", "m4v", "video/x-m4v", "libx264", "aac"),
    WMV("WMV", "wmv", "video/x-ms-wmv", "wmv2", "wmav2"),
    GP3("3GP", "3gp", "video/3gpp", "libx264", "aac"),
    GIF("GIF", "gif", "image/gif", "gif"),
    WEBP("动态 WebP", "webp", "image/webp", "libwebp_anim"),
    MP3("MP3", "mp3", "audio/mpeg", "libmp3lame"),
    M4A("M4A", "m4a", "audio/mp4", "aac"),
    AAC("AAC", "aac", "audio/aac", "aac"),
    FLAC("FLAC", "flac", "audio/flac", "flac"),
    WAV("WAV", "wav", "audio/wav", "pcm_s16le"),
    OGG("OGG", "ogg", "audio/ogg", "vorbis"),
    OPUS("Opus", "opus", "audio/opus", "libopus"),
    AIFF("AIFF", "aiff", "audio/aiff", "pcm_s16be"),
    ALAC("ALAC", "m4a", "audio/mp4", "alac"),
    AC3("AC3", "ac3", "audio/ac3", "ac3"),
    WMA("WMA", "wma", "audio/x-ms-wma", "wmav2"),
    MP2("MP2", "mp2", "audio/mpeg", "mp2");

    val audio
        get() = mime.startsWith("audio/")

    val animated
        get() = mime.startsWith("image/")

    val lossless
        get() = this in listOf(ALAC, WAV, FLAC, AIFF)

    companion object {
        fun of(o: Options) = entries.firstOrNull { it.name == o.target } ?: MP4
    }
}

fun timeCode(ms: Long): String =
    String.format(Locale.ROOT, "%02d:%02d.%d", ms / 60000, (ms / 1000) % 60, (ms % 1000) / 100)

object MediaEngine {
    lateinit var bin: File
    private val allowed =
        "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,avi,asf,flv,ogg,mp3,mp2,mpc,mpc8,mpc7,ac3,eac3,dts,dts_hd,dts,dtshd,amr,amrnb,amrwb,ape,wav,w64,flac,aac,aiff,alaw,mpeg,mpegts,mpegtsraw,rm,tta,dsf,iff,au,opus,m4v,mjpeg,h264,hevc,asf_o,flv,shn,caf,wv,loas,smacker,thp,mxf,video4linux2,gif,apng,image2,image2pipe,bmp_pipe,dds_pipe,dpx_pipe,exr_pipe,j2k_pipe,jpeg_pipe,jpegls_pipe,jpegxl_pipe,pam_pipe,pbm_pipe,pcx_pipe,pgm_pipe,pgmyuv_pipe,photocd_pipe,pictor_pipe,png_pipe,ppm_pipe,psd_pipe,qoi_pipe,sgi_pipe,tiff_pipe,webp_pipe,xbm_pipe,xpm_pipe,ico,ass,srt,webvtt,subviewer,microdvd,ssa,sami,mpl2,sup,ttml"
    private val inputGuard = listOf("-protocol_whitelist", "file", "-format_whitelist", allowed)

    private fun exec(
        probe: Boolean,
        args: List<String>,
        stop: () -> Unit = {},
        timeout: Long = 120,
        onTime: (Long) -> Unit = {},
    ): String {
        stop()
        val tool = File(bin, if (probe) "libffprobe.so" else "libffmpeg.so")
        require(tool.canExecute()) { "此安装包没有适合当前设备的媒体引擎" }
        val flags =
            if (probe) listOf("-v", "error")
            else listOf("-nostdin", "-loglevel", "error", "-y", "-filter_threads", "2", "-nostats")
        val process =
            ProcessBuilder(listOf(tool.path) + flags + args).redirectErrorStream(true).start()
        val log = StringBuilder()
        val reader =
            thread(isDaemon = true) {
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.startsWith("out_time_us="))
                                line.substringAfter('=').toLongOrNull()?.let { onTime(it / 1000) }
                            else if (log.length < 256000 && (probe || !line.contains('=')))
                                log.appendLine(line)
                        }
                    }
                }
            }
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout)
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                stop()
                check(System.nanoTime() < deadline) { "处理超时，请缩短片段或降低分辨率" }
            }
            reader.join()
            stop()
            if (process.exitValue() != 0) {
                val detail =
                    log.lines()
                        .firstOrNull { it.isNotBlank() }
                        .orEmpty()
                        .replace(Regex("/[^ ]+"), "文件")
                        .take(150)
                error(
                    when {
                        log.contains("No space left") -> "设备空间不足"
                        probe -> "未识别出可读取的媒体流，请检查文件或编码"
                        else -> "编码失败，请换用其他格式或分辨率。$detail"
                    }
                )
            }
            return log.toString()
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(3, TimeUnit.SECONDS)
            }
            process.inputStream.close()
        }
    }

    fun decodeWebp(input: File, stop: () -> Unit) {
        val temp = File.createTempFile("anim", ".apng", input.parentFile)
        try {
            val process =
                ProcessBuilder(File(bin, "libanimation.so").path, input.path, temp.path).start()
            try {
                val end = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
                while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                    stop()
                    check(System.nanoTime() < end) { "动图解码超时" }
                }
                check(process.exitValue() == 0 && temp.renameTo(input)) {
                    "动态 WebP 解码失败，请检查文件、大小或可用空间"
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        } finally {
            temp.delete()
        }
    }

    fun inspect(file: File, name: String, stop: () -> Unit = {}): Source {
        val result =
            exec(
                true,
                inputGuard +
                    listOf(
                        "-show_entries",
                        "format=format_name,duration:stream=codec_name,codec_type,width,height,sample_rate,channels,duration:stream_disposition=attached_pic:stream_side_data=rotation",
                        "-of",
                        "json",
                        file.path,
                    ),
                stop,
                30,
            )
        val json = JSONObject(result.substringAfter("{", "").let { "{" + it })
        val streams = json.getJSONArray("streams")
        val format = json.getJSONObject("format")
        val all = (0 until streams.length()).map { streams.getJSONObject(it) }
        val video =
            all.firstOrNull {
                it.optString("codec_type") == "video" &&
                    it.optJSONObject("disposition")?.optInt("attached_pic") != 1
            }
        val audio = all.firstOrNull { it.optString("codec_type") == "audio" }
        val s = video ?: audio ?: error("没有音视频轨道")
        val duration =
            (format.optDouble("duration", s.optDouble("duration", 0.0)) * 1000)
                .toLong()
                .coerceAtLeast(0)
        val rot =
            abs(s.optJSONArray("side_data_list")?.optJSONObject(0)?.optInt("rotation") ?: 0) % 180
        val w = s.optInt("width", 1)
        val h = s.optInt("height", 1)
        require(w > 0 && h > 0 && w.toLong() * h <= 160_000_000L) { "像素数超限" }
        return Source(
            name,
            file.name,
            if (rot == 90) h else w,
            if (rot == 90) w else h,
            kind = if (video == null) Kind.AUDIO else Kind.VIDEO,
            duration = duration,
            audio = audio != null,
            container = format.optString("format_name").substringBefore(','),
            info =
                listOfNotNull(
                        video?.optString("codec_name"),
                        audio?.optString("codec_name"),
                        if (video == null) "${s.optInt("sample_rate")} Hz" else null,
                    )
                    .joinToString(" · ")
                    .uppercase(),
        )
    }

    private fun seconds(ms: Long) = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun scaled(edge: Int, even: Boolean = true): String {
        val n = if (even) -2 else -1
        return "scale=w='if(gte(iw,ih),min($edge,iw),$n)':h='if(gte(iw,ih),$n,min($edge,ih))'"
    }

    fun still(
        file: File,
        dest: File,
        at: Long = 0,
        edge: Int = 0,
        stop: () -> Unit = {},
        targa: Boolean = false,
    ) {
        val args = buildList {
            if (at > 0) addAll(listOf("-ss", seconds(at)))
            addAll(inputGuard)
            if (targa) addAll(listOf("-f", "image2", "-pattern_type", "none", "-c:v", "targa"))
            addAll(listOf("-threads", "2", "-i", file.path, "-map", "0:v:0", "-frames:v", "1"))
            if (edge > 0) addAll(listOf("-vf", scaled(edge, false)))
            addAll(
                listOf("-threads", "1", "-c:v", "png", "-f", "image2", "-update", "1", dest.path)
            )
        }
        exec(false, args, stop, 40)
        check(dest.length() > 0) { "没有找到可预览的画面" }
    }

    fun frame(
        file: File,
        at: Long,
        edge: Int,
        targa: Boolean = false,
        stop: () -> Unit = {},
    ): Bitmap {
        val temp = File.createTempFile("frame", ".png", file.parentFile)
        try {
            still(file, temp, at, edge, stop, targa)
            return BitmapFactory.decodeFile(temp.path) ?: error("预览失败")
        } finally {
            temp.delete()
        }
    }

    fun waveform(file: File, ms: Long, stop: () -> Unit): Bitmap {
        val png = File.createTempFile("envelope", ".png", file.parentFile)
        try {
            require(ms in 1..7200000)
            exec(
                false,
                inputGuard +
                    listOf(
                        "-i",
                        file.path,
                        "-filter_complex",
                        "[0:a:0]aresample=4000,aformat=channel_layouts=mono,showwavespic=s=960x160:colors=0x95c5ff:scale=sqrt",
                        "-frames:v",
                        "1",
                        "-threads",
                        "1",
                        "-c:v",
                        "png",
                        "-f",
                        "image2",
                        "-update",
                        "1",
                        png.path,
                    ),
                stop,
                40,
            )
            return BitmapFactory.decodeFile(png.path) ?: error("无法绘制波形")
        } finally {
            png.delete()
        }
    }

    fun subtitle(input: File, output: File, format: String, stop: () -> Unit) {
        val codec =
            when (format) {
                "VTT" -> "webvtt"
                "ASS" -> "ass"
                else -> "subrip"
            }
        exec(
            false,
            inputGuard + listOf("-i", input.path, "-map", "0:s:0", "-c:s", codec, output.path),
            stop,
        )
        require(output.length() > 0) { "没有可读取的字幕" }
    }

    fun image(bitmap: Bitmap, dest: File, options: Options) {
        val tmp = File.createTempFile("img", ".png", dest.parentFile)
        try {
            tmp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val f = options.format
            val code =
                when (f) {
                    Format.AVIF -> "libaom-av1"
                    Format.ICO -> "png"
                    Format.WEBP -> "libwebp"
                    Format.TGA -> "targa"
                    else -> f.ext
                }
            val flags =
                when (f) {
                    Format.AVIF ->
                        listOf(
                            "-pix_fmt",
                            "yuv420p",
                            "-cpu-used",
                            "7",
                            "-still-picture",
                            "1",
                            "-crf",
                            (60 - options.quality * .55).roundToInt().toString(),
                            "-b:v",
                            "0",
                            "-threads",
                            "3",
                            "-f",
                            "avif",
                        )
                    Format.ICO -> listOf("-vf", scaled(256, false), "-pix_fmt", "rgba", "-f", "ico")
                    Format.WEBP ->
                        listOf(
                            "-lossless",
                            if (options.lossless) "1" else "0",
                            "-quality",
                            options.quality.toString(),
                            "-f",
                            "webp",
                        )
                    else -> listOf("-f", "image2", "-update", "1")
                }
            exec(
                false,
                inputGuard +
                    listOf("-i", tmp.path, "-frames:v", "1", "-c:v", code) +
                    flags +
                    dest.path,
            )
            check(dest.length() > 8) { "图片写入失败" }
        } finally {
            tmp.delete()
        }
    }

    fun convert(
        file: File,
        item: Source,
        dest: File,
        o: Options,
        stop: () -> Unit,
        onTime: (Long) -> Unit,
    ) {
        val p = Preset.of(o)
        require(!p.audio || item.audio) { "此文件没有音轨" }
        require(p.audio || item.kind == Kind.VIDEO) { "此文件没有视频轨道" }
        val args = buildList {
            addAll(listOf("-progress", "pipe:1"))
            if (item.start > 0) addAll(listOf("-ss", seconds(item.start)))
            addAll(inputGuard)
            addAll(
                listOf(
                    "-threads",
                    "3",
                    "-i",
                    file.path,
                    "-map_metadata",
                    "-1",
                    "-map_chapters",
                    "-1",
                    "-sn",
                    "-dn",
                )
            )
            if (item.end > 0)
                addAll(listOf("-t", seconds((item.end - item.start).coerceAtLeast(10))))
            if (p.audio) add("-vn")
            else {
                addAll(listOf("-map", "0:V:0", "-c:v", p.codec, "-threads:v", "3"))
                val filters = mutableListOf<String>()
                when (item.turn) {
                    1 -> filters += "transpose=clock"
                    2 -> {
                        filters += "hflip"
                        filters += "vflip"
                    }
                    3 -> filters += "transpose=cclock"
                }
                if (item.crop.active) {
                    val c = item.crop
                    filters +=
                        "crop=${item.w}:${item.h}:${(c.l*item.fullW).roundToInt()}:${(c.t*item.fullH).roundToInt()}"
                }
                val edge = o.edge.toIntOrNull() ?: if (p.animated) 720 else 0
                if (edge > 0) filters += scaled(edge)
                filters += "scale=trunc(iw/2)*2:trunc(ih/2)*2"
                filters += "setsar=1"
                if (o.fps > 0 || p.animated || p == Preset.MPEG)
                    filters += "fps=" + (if (p == Preset.MPEG) 25 else if (o.fps > 0) o.fps else 12)
                addAll(listOf("-vf", filters.joinToString(",")))
                if (!p.animated) addAll(listOf("-pix_fmt", "yuv420p"))
                val crf = (40 - o.quality * 0.22).roundToInt()
                when (p.codec) {
                    "libx264",
                    "libx265" -> {
                        addAll(listOf("-preset", "veryfast", "-crf", crf.toString()))
                        if (p == Preset.HEVC)
                            addAll(
                                listOf(
                                    "-tag:v",
                                    "hvc1",
                                    "-x265-params",
                                    "pools=2:frame-threads=2:log-level=error",
                                )
                            )
                    }
                    "libaom-av1" ->
                        addAll(
                            listOf(
                                "-crf",
                                (crf + 7).toString(),
                                "-b:v",
                                "0",
                                "-usage",
                                "realtime",
                                "-cpu-used",
                                "8",
                                "-row-mt",
                                "1",
                            )
                        )
                    "libvpx-vp9" ->
                        addAll(
                            listOf(
                                "-crf",
                                (crf + 8).toString(),
                                "-b:v",
                                "0",
                                "-deadline",
                                "realtime",
                                "-cpu-used",
                                "6",
                            )
                        )
                    "gif" -> addAll(listOf("-loop", "0"))
                    "libwebp_anim" -> addAll(listOf("-loop", "0", "-quality", o.quality.toString()))
                    else -> addAll(listOf("-q:v", (2 + (100 - o.quality) / 6).toString()))
                }
                if (p in listOf(Preset.MP4, Preset.MOV, Preset.M4V, Preset.AV1, Preset.HEVC))
                    addAll(listOf("-movflags", "+faststart"))
            }
            if (p.audio || item.audio && !o.mute && !p.animated) {
                val codec = if (p.audio) p.codec else p.sound
                addAll(listOf("-map", "0:a:0", "-c:a", codec))
                if (!p.lossless)
                    addAll(
                        listOf(
                            "-b:a",
                            (if (codec == "wmav2") o.bitrate.coerceAtMost(192) else o.bitrate)
                                .toString() + "k",
                        )
                    )
                if (codec == "vorbis") addAll(listOf("-strict", "experimental"))
                val sr =
                    when {
                        codec in listOf("libopus", "ac3", "mp2") -> 48000
                        o.sampleRate > 0 -> o.sampleRate
                        codec in listOf("wmav2", "libmp3lame", "vorbis") -> 44100
                        else -> 0
                    }
                if (sr > 0) addAll(listOf("-ar", sr.toString()))
                if (codec == "vorbis" || o.channels > 0 || !p.lossless)
                    addAll(listOf("-ac", if (o.channels == 1 && codec != "vorbis") "1" else "2"))
            } else add("-an")
            add(dest.path)
        }
        exec(false, args, stop, 86400, onTime)
        check(dest.length() > 16) { "输出为空，请调整截取范围" }
        if (p == Preset.WEBP) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(dest.path, bounds)
            check(bounds.outWidth > 0 && bounds.outHeight > 0) { "动态 WebP 输出无法打开" }
        } else {
            val actual = inspect(dest, dest.name, stop)
            check(if (p.audio) actual.audio else actual.kind == Kind.VIDEO) { "输出轨道校验失败" }
        }
    }
}
