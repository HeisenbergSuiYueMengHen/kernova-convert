package com.kernova.convert

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kernova.kui.*
import kotlin.math.*
import kotlinx.coroutines.*

@Composable
private fun VideoSurface(mp: MediaPlayer, ratio: Float) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener =
                        object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                texture: SurfaceTexture,
                                w: Int,
                                h: Int,
                            ) {
                                val surface = Surface(texture)
                                try {
                                    runCatching { mp.setSurface(surface) }
                                } finally {
                                    surface.release()
                                }
                            }

                            override fun onSurfaceTextureSizeChanged(
                                texture: SurfaceTexture,
                                w: Int,
                                h: Int,
                            ) {}

                            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

                            override fun onSurfaceTextureDestroyed(
                                texture: SurfaceTexture
                            ): Boolean {
                                runCatching { mp.setSurface(null) }
                                return true
                            }
                        }
                }
            },
            modifier =
                Modifier.size(
                    minOf(maxWidth, maxHeight * ratio),
                    minOf(maxHeight, maxWidth / ratio),
                ),
        )
    }
}

@Composable
fun ColumnScope.MediaStage(
    engine: Engine,
    item: Source,
    cropping: Boolean,
    revise: (Source) -> Unit,
    vm: Workspace,
) {
    key(item.id) {
        val video = item.kind == Kind.VIDEO
        val duration = item.duration
        val file = remember { engine.source(item) }
        var pos by remember { mutableLongStateOf(item.start) }
        var playing by remember { mutableStateOf(false) }
        var ready by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val player = remember { MediaPlayer() }
        DisposableEffect(player) {
            player.setOnErrorListener { _, _, _ ->
                failed = true
                ready = false
                playing = false
                true
            }
            player.setOnCompletionListener { playing = false }
            player.setOnPreparedListener { ready = true }
            runCatching {
                    player.setDataSource(file.path)
                    player.prepareAsync()
                }
                .onFailure { failed = true }
            onDispose { player.release() }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = false }
        LaunchedEffect(cropping, item.start, item.end, vm.progress != null) {
            playing = false
            if (pos < item.start || pos >= item.untilMs) pos = item.start
        }
        LaunchedEffect(playing, ready) {
            if (!ready) return@LaunchedEffect
            if (!playing) {
                runCatching { if (player.isPlaying) player.pause() }
                return@LaunchedEffect
            }
            if (pos < item.start || pos >= item.untilMs - 60) pos = item.start
            try {
                player.seekTo(pos, MediaPlayer.SEEK_CLOSEST)
                player.start()
                delay(95)
                while (isActive && playing) {
                    pos = player.currentPosition.toLong()
                    if (item.untilMs > 0 && pos >= item.untilMs) playing = false
                    delay(45)
                }
            } catch (e: IllegalStateException) {
                failed = true
                playing = false
            }
        }
        val frame by
            produceState<ImageBitmap?>(null, playing, pos) {
                if (video && !playing) {
                    delay(90)
                    value =
                        withContext(artworkDispatcher) {
                            val job = currentCoroutineContext()
                            runCatching {
                                    MediaEngine.frame(
                                            file,
                                            min(pos, max(0L, duration - 100)),
                                            1200,
                                        ) {
                                            job.ensureActive()
                                        }
                                        .asImageBitmap()
                                }
                                .getOrNull() ?: value
                        }
                }
            }
        val wave by
            produceState<ImageBitmap?>(null) {
                if (!video)
                    value =
                        withContext(artworkDispatcher) {
                            val job = currentCoroutineContext()
                            runCatching {
                                    MediaEngine.waveform(file, duration) { job.ensureActive() }
                                        .asImageBitmap()
                                }
                                .getOrNull()
                        }
            }
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (video && playing) VideoSurface(player, item.width.toFloat() / item.height)
            else if (video && frame != null)
                CropCanvas(frame!!, item, cropping, Backdrop.BLACK, revise, Modifier.fillMaxSize())
            else if (video) KIcon(Glyph.Video, tint = secondaryInk, modifier = Modifier.size(49.dp))
            else
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.weight(1f, fill = false)
                            .size(202.dp)
                            .aspectRatio(1f)
                            .background(
                                Brush.radialGradient(listOf(Color(0xff274e83), Color(0xff192b46))),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val pen =
                                androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = 3.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            drawCircle(Color(0xff3b5375), style = pen)
                            drawCircle(
                                Color(0xff7095c6).copy(.26f),
                                radius = size.minDimension * .416f,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                            )
                            if (duration > 0)
                                drawArc(studioBlue, -90f, 360f * pos / duration, false, style = pen)
                        }
                        KIcon(Glyph.Audio, tint = studioBlue, modifier = Modifier.fillMaxSize(.43f))
                    }
                    Text(timeCode(pos), fontSize = 32.sp, color = Color.White)
                    StudioHint(item.info)
                }
        }
        if (failed) StudioHint("系统播放器无法试听此编码，仍可尝试导出")
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            KButtonIcon(
                if (playing) Glyph.Pause else Glyph.Play,
                if (playing) "暂停" else "播放原片",
                ready,
            ) {
                playing = !playing
            }
            Text(timeCode(pos), style = type.titleSmall, color = studioBlue)
            Text("/  " + timeCode(duration), style = type.bodySmall, color = secondaryInk)
            Spacer(Modifier.weight(1f))
            Text(
                if (playing) "原片预览"
                else if (video) "${item.w} × ${item.h}" else item.container.uppercase(),
                style = type.bodySmall,
                color = secondaryInk,
            )
        }
        if (duration > 0) {
            val length = duration.toFloat()
            KTrimTimeline(
                item.start / length,
                item.untilMs / length,
                pos / length,
                min(1f, 120f / length),
                {
                    playing = false
                    pos = (it * duration).roundToLong().coerceIn(0L, duration)
                },
                { a, b ->
                    revise(
                        item.copy(
                            start = (a * duration).roundToLong(),
                            end = if (b >= 1) 0 else (b * duration).roundToLong(),
                        )
                    )
                },
            ) {
                if (video)
                    Row(Modifier.fillMaxSize()) {
                        repeat(8) { index ->
                            val sample = remember {
                                item.copy(crop = Crop(), start = duration * index / 8, end = 0)
                            }
                            Thumb(engine, sample, Modifier.weight(1f).fillMaxHeight(), 140)
                        }
                    }
                else
                    wave?.let {
                        Image(
                            it,
                            "音频波形",
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds,
                        )
                    }
                        ?: Text(
                            "音频轨道",
                            color = secondaryInk,
                            modifier = Modifier.align(Alignment.Center),
                        )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
fun MediaFormats(d: Draft, settings: (Options) -> Unit) {
    val o = d.options
    val p = Preset.of(o)
    val groups = buildList {
        if (d.items.all { it.kind == Kind.VIDEO }) add("视频")
        if (d.items.all { it.audio }) add("音频")
        if (d.items.all { it.kind == Kind.VIDEO }) add("动图")
    }
    fun category(p: Preset) =
        when {
            p.audio -> "音频"
            p.animated -> "动图"
            else -> "视频"
        }
    val group = category(p)
    fun formats(g: String) = Preset.entries.filter { category(it) == g }
    fun change(target: Preset) =
        settings(
            o.copy(
                target = target.name,
                bitrate =
                    if (target == Preset.WMA || target == Preset.WMV) min(o.bitrate, 192)
                    else o.bitrate,
            )
        )
    if (groups.size > 1)
        KChoiceStrip(groups, groups.indexOf(group)) { change(formats(groups[it]).first()) }
    val list = formats(group)
    KChoiceStrip(list.map { it.label }, list.indexOf(p)) { change(list[it]) }
    StudioHint(
        when {
            p.animated -> "无声循环 · 默认最长边 720 px / 12 fps"
            p.audio -> if (p.lossless) "无损编码" else "${o.bitrate} kbps"
            else ->
                "${p.codec.removePrefix("lib").uppercase()}  ·  " +
                    if (o.mute || !d.items.any { it.audio }) "无声"
                    else p.sound.removePrefix("lib").uppercase()
        }
    )
}

@Composable
fun MediaControls(
    d: Draft,
    item: Source,
    mode: String,
    settings: (Options) -> Unit,
    revise: (Source) -> Unit,
) {
    val o = d.options
    val p = Preset.of(o)
    when (mode) {
        "截取" -> {
            var dialog by remember { mutableStateOf(false) }
            if (item.duration > 0) {
                StudioHint("拖动两端截取 · 已选 ${timeCode(item.untilMs-item.start)}")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    TextButton(onClick = { dialog = true }) {
                        Text("${timeCode(item.start)}  –  ${timeCode(item.untilMs)}   ›")
                    }
                    TextButton(onClick = { revise(item.copy(start = 0, end = 0)) }) { Text("重置") }
                }
                if (dialog) {
                    var a by remember { mutableStateOf((item.start / 1000.0).toString()) }
                    var b by remember { mutableStateOf((item.untilMs / 1000.0).toString()) }
                    fun read(v: String) =
                        v.replace(',', '.')
                            .toDoubleOrNull()
                            ?.takeIf { it.isFinite() }
                            ?.let { (it * 1000).roundToLong() } ?: -1L
                    AlertDialog(
                        onDismissRequest = { dialog = false },
                        title = { Text("精确截取") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    a,
                                    { a = it },
                                    label = { Text("起点（秒）") },
                                    singleLine = true,
                                    keyboardOptions =
                                        KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                )
                                OutlinedTextField(
                                    b,
                                    { b = it },
                                    label = { Text("终点（秒）") },
                                    singleLine = true,
                                    keyboardOptions =
                                        KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                )
                                Text("总时长 ${item.duration/1000.0} 秒")
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = read(a) in 0L until read(b) && read(b) <= item.duration,
                                onClick = {
                                    revise(item.copy(start = read(a), end = read(b)))
                                    dialog = false
                                },
                            ) {
                                Text("应用")
                            }
                        },
                    )
                }
            } else StudioHint("时长未知，将转换整个文件")
        }
        "声音" -> {
            if (p.animated || !d.items.any { it.audio }) StudioHint("此输入或输出格式不含音频")
            else {
                if (!p.audio)
                    KChoiceStrip(listOf("保留音轨", "静音"), if (o.mute) 1 else 0) {
                        settings(o.copy(mute = it == 1))
                    }
                if (p.audio || !o.mute) {
                    val codec = if (p.audio) p.codec else p.sound
                    if (!p.lossless) {
                        val rates =
                            listOf(96, 128, 160, 192, 256, 320).filter {
                                codec != "wmav2" || it <= 192
                            }
                        KChoiceStrip(rates.map { "$it kbps" }, rates.indexOf(o.bitrate)) {
                            settings(o.copy(bitrate = rates[it]))
                        }
                    }
                    if (codec !in listOf("libopus", "ac3", "mp2"))
                        KChoiceStrip(
                            listOf("自动采样", "44.1 kHz", "48 kHz"),
                            listOf(0, 44100, 48000).indexOf(o.sampleRate),
                        ) {
                            settings(o.copy(sampleRate = listOf(0, 44100, 48000)[it]))
                        }
                    if (codec != "vorbis")
                        KChoiceStrip(
                            listOf(if (p.lossless) "源声道" else "默认双声道", "单声道", "立体声"),
                            o.channels,
                        ) {
                            settings(o.copy(channels = it))
                        }
                }
            }
        }
        else ->
            if (p.audio) StudioHint("仅提取音频，画面设置不生效")
            else {
                val edges = listOf("", "480", "720", "1080", "1280", "1920", "2560", "3840")
                val fps = listOf(0, 10, 12, 15, 24, 25, 30, 50, 60)
                KChoiceStrip(
                    listOf(if (p.animated) "默认" else "原尺寸") + edges.drop(1).map { "$it px" },
                    edges.indexOf(o.edge),
                ) {
                    settings(o.copy(edge = edges[it]))
                }
                if (p != Preset.MPEG)
                    KChoiceStrip(
                        listOf("默认帧率") + fps.drop(1).map { "$it fps" },
                        fps.indexOf(o.fps),
                    ) {
                        settings(o.copy(fps = fps[it]))
                    }
                if (p != Preset.GIF)
                    StudioSlider("画质", o.quality.toFloat(), 1f..100f, "%") {
                        settings(o.copy(quality = it.roundToInt()))
                    }
            }
    }
}
