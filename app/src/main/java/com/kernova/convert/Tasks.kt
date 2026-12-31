package com.kernova.convert

import android.os.Build
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.net.toUri
import com.kernova.kui.*
import java.text.SimpleDateFormat
import java.util.*

@Composable
private fun EmptyWorkspace(history: Boolean, choose: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.dp,Alignment.CenterVertically)) {
        val target = if (history) Glyph.History else Glyph.Plus
        Box(Modifier.size(126.dp,110.dp), contentAlignment=Alignment.Center) {
            Box(Modifier.offset(x=(-11).dp).rotate(-13f).size(80.dp,94.dp)
                .background(colors.secondaryContainer,tokens.panel))
            Box(Modifier.offset(x=10.dp).rotate(8f).size(80.dp,94.dp)
                .background(colors.primaryContainer,tokens.panel)
                .border(2.dp,colors.background,tokens.panel),contentAlignment=Alignment.Center) {
                KIcon(target,modifier=Modifier.size(40.dp),tint=colors.onPrimaryContainer)
            }
        }
        Text(if (history) "暂无记录" else "暂无任务", style=type.headlineSmall)
        Button(onClick=choose,modifier=Modifier.heightIn(min=52.dp)) {
            KIcon(Glyph.Folder)
            Spacer(Modifier.width(12.dp))
            Text("选择文件",style=type.titleMedium)
        }
    }
}

@Composable
private fun FileRow(vm: Workspace, file: Output, reveal: KRevealState, modifier: Modifier,
    group: String? = null, distinction: String? = null, open: () -> Unit, share: () -> Unit) {
    val id = if (group==null) file.storageKey else "$group/${file.storageKey}"
    val focus = remember(id) { FocusRequester() }
    LaunchedEffect(vm.restoredKey) {
        if (vm.restoredKey == id) {
            withFrameNanos { }
            focus.requestFocus()
            vm.restoredKey = null
        }
    }
    val icon = mimeIcon(file.mime)
    val tone = when(icon) {
        Glyph.Image -> accent(0)
        Glyph.Audio -> accent(2)
        Glyph.Video -> colors.primary
        else -> if (file.mime=="application/pdf") accent(1) else colors.primary
    }
    KRevealRow(id,file.displayName,reveal, if (group==null) "从任务移除" else "移除记录",open,
        { if (group==null) vm.removeOutput(file.storageKey) else vm.forget(group,file.storageKey) },
        modifier.focusRequester(focus),actions={
            KButtonIcon(Glyph.Share,"分享 ${file.displayName}",action=share)
        }) {
        if (icon == Glyph.Image && group == null) {
            Box(Modifier.size(44.dp).clip(tokens.control)) {
                KBadge(icon, tone)
                coil3.compose.AsyncImage(model=vm.engine.result(file),contentDescription=null,
                    contentScale=androidx.compose.ui.layout.ContentScale.Crop,modifier=Modifier.fillMaxSize())
            }
        } else KBadge(icon,tone)
        Column(Modifier.weight(1f).padding(start=12.dp,end=4.dp)) {
            Text(file.displayName, style=type.titleMedium, maxLines=3,overflow=TextOverflow.Ellipsis)
            if (distinction != null) Text(distinction, style=type.bodyLarge,color=colors.onSurfaceVariant,
                maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun Tasks(vm: Workspace, save: () -> Unit, share: (List<Output>) -> Unit,
    open: (Output) -> Unit, edit: () -> Unit, choose: () -> Unit) {
    val d=vm.draft
    val p=vm.progress
    val r=vm.result
    val reveal=rememberRevealState()
    val listState=rememberLazyListState()
    val mode=when {
        p!=null -> 1
        d==null -> 0
        r==null -> 2
        else -> 3
    }
    val entrance = remember(mode) { Animatable(0f) }
    LaunchedEffect(mode) {
        reveal.close()
        entrance.animateTo(1f, tween(185))
    }
    if (mode==0) { EmptyWorkspace(false,choose); return }
    if (p!=null) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.padding(20.dp),contentAlignment=Alignment.Center) {
            KTaskRow(d?.tool?.label ?: "导入文件",p.text,p.done,p.total,p.stopping,if(vm.canCancel()) vm::stop else null)
        }
        return
    }
    if (d==null) return
    if (r==null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)) {
            KPanel {
                Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        KBadge(Glyph.Pen)
                        Text(d.tool.label+"草稿",style=type.titleMedium)
                    }
                    Text(d.items.first().name,style=type.titleLarge,maxLines=3,overflow=TextOverflow.Ellipsis)
                    Button(onClick=vm::edit,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=tokens.control) {
                        Text("继续编辑",style=type.titleMedium)
                    }
                }
            }
        }
        return
    }
    val files=r.outputs
    val left=files.count { it.saved.isEmpty() }
    LaunchedEffect(listState.isScrollInProgress) { if(listState.isScrollInProgress) reveal.close() }
    Column(Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.revealHost(reveal)) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,
            contentPadding=PaddingValues(start=16.dp,end=16.dp,top=8.dp,bottom=90.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            item("status") {
                Row(Modifier.fillMaxWidth().padding(start=4.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    val pending=left>0
                    val title=when {
                        files.isEmpty() -> if (r.errors.isEmpty()) "已移除所有结果" else "转换未完成"
                        pending -> if (left==1) "待保存" else "$left 项待保存"
                        else -> "已保存"
                    }
                    KIcon(if (files.isEmpty()) Glyph.File else if (pending) Glyph.Save else Glyph.Done,
                        tint=if (!pending && files.isNotEmpty()) tokens.success else colors.primary)
                    Text(title,Modifier.weight(1f),style=type.titleMedium)
                    if (files.size>1) KButtonIcon(Glyph.Share,"全部分享") { share(files) }
                    KButtonIcon(Glyph.Pen,"返回编辑",action=edit)
                }
            }
            items(files,key={ it.storageKey }) { f ->
                FileRow(vm,f,reveal,Modifier.animateItem(),distinction=
                    if (left in 1 until files.size) (if(f.saved.isEmpty()) "待保存" else "已保存") else null,
                    open={ open(f) },share={ share(listOf(f)) })
            }
            if (r.errors.isNotEmpty()) {
                item("retry") {
                    FilledTonalButton(onClick={ vm.runConversion(true) },modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)) {
                        Text("重试失败项",style=type.titleMedium)
                    }
                }
                items(r.errors) { issue ->
                    Text("第 ${issue.index+1} 项 · ${issue.message}",color=colors.error,style=type.bodyLarge)
                }
            } else if (files.isEmpty()) item {
                FilledTonalButton(onClick=edit,modifier=Modifier.fillMaxWidth()) { Text("重新编辑") }
            }
        }
        // Keep the save button stationary while the undo action is available.
        if (vm.tab == 1) RemovalBar(vm)
        AnimatedVisibility(left>0,enter=expandVertically()+fadeIn(),exit=shrinkVertically()+fadeOut()) {
            Button(onClick=save,enabled=left>0,shape=tokens.panel,
                modifier=Modifier.fillMaxWidth().padding(16.dp).heightIn(min=56.dp)) {
                KIcon(Glyph.Save)
                Spacer(Modifier.width(10.dp))
                Text(if(left>1) "全部保存" else "保存",style=type.titleMedium)
            }
        }
    }
}

@Composable
fun HistoryMenu(vm: Workspace) {
    var more by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    if (vm.history.isEmpty()) return
    Box {
        KButtonIcon(Glyph.More,"历史操作"){ more=true }
        DropdownMenu(more,{more=false}) {
            DropdownMenuItem(text={Text("清空历史记录",color=colors.error)},onClick={ more=false; clear=true })
        }
    }
    if(clear) Confirm("清空历史记录？","只移除记录，已保存的文件仍会保留。","清空",{clear=false}) {
        vm.clearHistory()
        clear=false
    }
}

@Composable
fun History(vm: Workspace, open: (Output) -> Unit, share: (List<Output>) -> Unit, choose: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Receipt?>(null) }
    val reveal=rememberRevealState()
    val list=rememberLazyListState()
    val duplicates=remember(vm.history) { vm.history.flatMap { it.outputs }.groupingBy { it.displayName }.eachCount() }
    val clock=remember { SimpleDateFormat("MM/dd HH:mm:ss",Locale.getDefault()) }
    LaunchedEffect(vm.restoredGroup) {
        vm.restoredGroup?.let { expanded=it; vm.restoredGroup=null }
    }
    LaunchedEffect(list.isScrollInProgress) { if(list.isScrollInProgress) reveal.close() }
    if(vm.history.isEmpty()) { EmptyWorkspace(true,choose); return }
    LazyColumn(Modifier.fillMaxSize().revealHost(reveal),state=list,
        contentPadding=PaddingValues(start=16.dp,end=16.dp,top=8.dp,bottom=106.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        vm.history.forEach { batch ->
            val grouped=batch.outputs.size>1
            if(grouped) {
                item("batch/"+batch.id) {
                    KPanel(Modifier.animateItem()) {
                        KFoldRow(Glyph.Folder,batch.outputs.first().displayName,expanded==batch.id,
                            { expanded=if(it) batch.id else null },"${batch.outputs.size} 个文件") {
                            FlowRow(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                                TextButton(onClick={share(batch.outputs)}) { Text("全部分享",style=type.titleSmall) }
                                TextButton(onClick={confirm=batch}) { Text("移除整组",style=type.titleSmall,color=colors.error) }
                            }
                        }
                    }
                }
            }
            if(!grouped || expanded==batch.id)
                items(batch.outputs,key={ batch.id+"/"+it.storageKey }) { file ->
                    FileRow(vm,file,reveal,Modifier.animateItem().padding(start=if(grouped) 14.dp else 0.dp),
                        batch.id, if((duplicates[file.displayName] ?: 0)>1) clock.format(Date(batch.time)) else null,
                        { open(file) }, { share(listOf(file)) })
                }
        }
    }
    confirm?.let { group ->
        Confirm("移除整组记录？","仅移除这组 ${group.outputs.size} 条记录，文件会保留。","移除",{confirm=null}) {
            vm.forget(group.id)
            confirm=null
        }
    }
}

@Composable
fun RemovalHost(vm: Workspace, snack: SnackbarHostState) {
    val item=vm.pendingRemoval
    val accessibility=LocalAccessibilityManager.current
    LaunchedEffect(item) {
        if(item!=null) {
            val ms=accessibility?.calculateRecommendedTimeoutMillis(9000L,true,true,true) ?: 9000L
            kotlinx.coroutines.delay(ms)
            if(vm.pendingRemoval===item) vm.commitRemovals()
        }
    }
    if (item == null) SnackbarHost(snack)
    if (vm.tab != 1 || vm.result == null || vm.progress != null) RemovalBar(vm)
}

@Composable
private fun RemovalBar(vm: Workspace) {
    AnimatedContent(
        targetState = vm.pendingRemoval,
        transitionSpec = { (fadeIn(tween(135)) + slideInVertically(tween(170)) { it / 4 }) togetherWith fadeOut(tween(90)) },
        label = "撤销移除"
    ) { item ->
        if (item == null) Spacer(Modifier.fillMaxWidth())
        else Surface(
            Modifier.fillMaxWidth().padding(12.dp),
            color = colors.inverseSurface,
            contentColor = colors.inverseOnSurface,
            shape = tokens.panel,
        ) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically) {
                Text("已移除 ${item.label}", Modifier.weight(1f), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, style = type.bodyLarge)
                TextButton(onClick = { vm.restore(item) }) {
                    Text("撤销", color = colors.inversePrimary, style = type.titleMedium)
                }
            }
        }
    }
}

@Composable
fun Settings(vm: Workspace) {
    var notices by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    if (notices) {
        val licenses by
            produceState("读取中…") {
                value =
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        listOf("Libraries.txt", "Apache-2.0.txt", "Codecs.txt").joinToString(
                            "\n"
                        ) { file ->
                            context.assets.open(file).bufferedReader().use { it.readText() }
                        }
                    }
            }
        AlertDialog(
            onDismissRequest = { notices = false },
            title = { Text("开源许可") },
            text = {
                val paragraphs = remember(licenses) { licenses.split("\n\n") }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(paragraphs) { Text(it, style = type.bodyLarge) }
                }
            },
            confirmButton = { TextButton(onClick = { notices = false }) { Text("关闭") } },
        )
    }
    val modes=listOf("跟随系统","浅色","深色")
    var theme by rememberSaveable { mutableStateOf(true) }
    var privacy by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(16.dp)) {
        KPanel {
            KFoldRow(Glyph.Sliders,"主题",theme,{ theme=it },if(theme) "" else modes[vm.appearance]) {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(start=14.dp,end=14.dp,bottom=14.dp)) {
                    val stack=maxWidth < 262.dp * LocalDensity.current.fontScale
                    val option: @Composable (Int,Modifier)->Unit={ index, mod ->
                        val chosen=vm.appearance==index
                        val shade by animateColorAsState(if(chosen) colors.primaryContainer else colors.surfaceContainerLow,label="theme")
                        val border by animateColorAsState(if(chosen) colors.primary else Color.Transparent,label="ring")
                        val label=modes[index]
                        val style=mod.clip(tokens.control).background(shade).border(2.dp,border,tokens.control)
                            .selectable(chosen,role=Role.RadioButton) { vm.settings(theme=index) }.padding(10.dp)
                        val ink=if(chosen) colors.onPrimaryContainer else colors.onSurface
                        val sample:@Composable ()->Unit={
                            Box(Modifier.size(52.dp,40.dp).clip(RoundedCornerShape(10.dp))
                                .background(if(index==2) Color(0xff222c40) else Color.White)) {
                                if(index==0) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.5f)
                                    .background(Color(0xff222c40)))
                                Box(Modifier.padding(6.dp).height(8.dp).width(22.dp).background(Color(0xff5586eb),CircleShape))
                                if(chosen) Box(Modifier.align(Alignment.BottomEnd).size(21.dp).background(colors.primary,CircleShape),
                                    contentAlignment=Alignment.Center) { KIcon(Glyph.Done,modifier=Modifier.size(14.dp),tint=colors.onPrimary) }
                            }
                        }
                        if(stack) Row(style,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            sample()
                            Text(label,style=type.titleMedium,color=ink)
                        } else Column(style,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            sample()
                            Text(label,style=type.titleSmall,color=ink)
                        }
                    }
                    if(stack) Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        modes.indices.forEach { option(it,Modifier.fillMaxWidth()) }
                    } else Row(Modifier.selectableGroup(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        modes.indices.forEach { option(it,Modifier.weight(1f)) }
                    }
                }
            }
            if(Build.VERSION.SDK_INT>=31) KSwitchRow(Glyph.Image,"动态配色",vm.dynamic){ vm.settings(useDynamic=it) }
        }
        KPanel {
            KSwitchRow(Glyph.History,"记录保存历史",vm.record){ vm.settings(keep=it) }
            KFoldRow(Glyph.Shield,"本机处理与隐私",privacy,{privacy=it}) {
                Text("转换在本机完成。清除任务会移除草稿和临时副本。\n\n最多保留 40 次保存记录。关闭记录只影响之后的保存。\n\n检查更新会连接 GitHub。使用云盘时，文件提供方可能联网。",
                    Modifier.padding(start=16.dp,end=16.dp,bottom=16.dp),style=type.bodyLarge)
            }
            Row(Modifier.fillMaxWidth().heightIn(min=66.dp).clickable(role=Role.Button){notices=true}
                .padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                KIcon(Glyph.Text,tint=colors.primary)
                Text("开源许可",Modifier.weight(1f),style=type.titleMedium)
                KIcon(Glyph.Right,modifier=Modifier.size(20.dp),tint=colors.onSurfaceVariant)
            }
        }
        com.kernova.updates.UpdateRow(
            com.kernova.updates.UpdateSource(
                "HeisenbergSuiYueMengHen/kernova-convert",
                "Kernova-Convert",
            )
        )
    }
}

private fun mimeIcon(mime: String): Glyph =
    when (mime.substringBefore('/')) {
        "video" -> Glyph.Video
        "audio" -> Glyph.Audio
        "image" -> Glyph.Image
        "text" -> Glyph.Text
        else -> if (mime == "application/zip") Glyph.Zip else Glyph.File
    }
