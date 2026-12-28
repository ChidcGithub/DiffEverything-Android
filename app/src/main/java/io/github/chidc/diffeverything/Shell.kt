package io.github.chidc.diffeverything

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private data class Destination(val page: Page, val label: String, val normal: Int, val filled: Int)
private val destinations = listOf(
    Destination(Page.HOME,"对比",R.drawable.ic_difference,R.drawable.ic_difference_fill),
    Destination(Page.SNAPSHOTS,"快照",R.drawable.ic_layers,R.drawable.ic_layers_fill),
    Destination(Page.TOOLS,"工具",R.drawable.ic_widgets,R.drawable.ic_widgets_fill),
    Destination(Page.HISTORY,"记录",R.drawable.ic_history,R.drawable.ic_history_fill)
)

@Composable private fun DestIcon(dest: Destination, selected: Boolean) {
    val spring = movement.fastSpatialSpec<Float>()
    val scale by animateFloatAsState(if (selected) 1.07f else .95f, if (LocalMotion.current) spring else snap(), label = "selection")
    Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
        SwitchingSymbol(dest.normal,dest.filled,selected,24.dp)
    }
}

@Composable
fun Shell(vm: DiffModel) {
    val host = LocalHost.current
    val bar = remember { SnackbarHostState() }
    val states = rememberSaveableStateHolder()
    val tab = destinations.any { vm.page == it.page } && vm.stack.isEmpty()
    val view = LocalView.current
    LaunchedEffect(vm) {
        vm.notices.collectLatest { bar.showSnackbar(it, duration = SnackbarDuration.Short) }
    }
    LaunchedEffect(vm.pendingQuick) {
        if (vm.pendingQuick) {
            // Let the previous picker finish its exit animation before opening the next one.
            // Changing the effect key before delay would cancel this coroutine.
            delay(if (vm.motion) 260 else 1)
            vm.pendingQuick = false
            if (vm.pickThenCompare && vm.page in listOf(Page.HOME, Page.TASK)) host.start()
        }
    }
    LaunchedEffect(vm.work != null) { view.keepScreenOn = vm.work != null }
    LaunchedEffect(vm.requestNetwork) {
        if (vm.requestNetwork) {
            vm.requestNetwork = false
            host.requestNetwork()
        }
    }
    BackHandler(enabled = (vm.page != Page.HOME || vm.stack.isNotEmpty()) && vm.overlay == Overlay.NONE) { vm.back() }
    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface)) {
        val wide = maxWidth >= 720.dp
        Row(Modifier.fillMaxSize()) {
            if (wide && tab) {
                NavigationRail(containerColor = c.surfaceContainerLow, header = {
                    BrandMark(38.dp,vm.page)
                    Gap(14)
                }) {
                    for (dest in destinations) {
                        val on = vm.page == dest.page
                        NavigationRailItem(on, { vm.tab(dest.page) }, { DestIcon(dest,on) },label = { Text(dest.label) })
                    }
                }
            }
            Scaffold(Modifier.fillMaxSize().imePadding(),containerColor = c.surface, snackbarHost = { SnackbarHost(bar) },
                topBar = { AppHeader(vm,tab) },
                bottomBar = {
                    if (!wide && tab) {
                        ShortNavigationBar(containerColor = c.surfaceContainerLow) {
                            for (dest in destinations) {
                                val on = vm.page == dest.page
                                ShortNavigationBarItem(on,{ vm.tab(dest.page) },
                                    colors = ShortNavigationBarItemDefaults.colors(selectedIconColor = c.onPrimary,
                                        selectedIndicatorColor = c.primary, selectedTextColorTopIconPosition = c.primary),
                                    icon = { DestIcon(dest,on) },label = { Text(dest.label,fontWeight = if (on) FontWeight.Bold else FontWeight.Medium) })
                            }
                        }
                    }
                }
            ) { pad ->
                val motion = LocalMotion.current
                val backwards = vm.backwards
                val spatial = movement.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
                val effects = movement.fastEffectsSpec<Float>()
                val zoom = movement.defaultSpatialSpec<Float>()
                SharedTransitionLayout(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
                    val shared = this
                    Box(Modifier.fillMaxSize(),contentAlignment = Alignment.TopCenter) {
                    AnimatedContent(vm.page, Modifier.widthIn(max = if (vm.page == Page.RESULT) 1040.dp else 720.dp).fillMaxSize(),
                        label = "navigation",transitionSpec = {
                            if (!motion) EnterTransition.None togetherWith ExitTransition.None
                            else {
                                val isTab = initialState in destinations.map { it.page } && targetState in destinations.map { it.page }
                                val direction = when {
                                    isTab -> if (targetState.ordinal > initialState.ordinal) 1 else -1
                                    backwards -> -1
                                    else -> 1
                                }
                                ((slideInHorizontally(spatial) { it * direction / if (isTab) 9 else 5 } + fadeIn(effects)
                                    + scaleIn(zoom,initialScale = if (isTab) .965f else .945f))
                                    togetherWith (slideOutHorizontally(spatial) { -it * direction / 8 } + fadeOut(effects)
                                    + scaleOut(zoom,targetScale = .965f)))
                                    .using(SizeTransform(clip = false) { _,_ -> snap() })
                            }
                        }) { target ->
                        CompositionLocalProvider(LocalSharedScope provides shared, LocalPageScope provides this) {
                        states.SaveableStateProvider(target.name) {
                            when(target) {
                                Page.HOME -> CompareView(vm,true)
                                Page.SNAPSHOTS -> SnapshotsView(vm)
                                Page.TOOLS -> ToolsView(vm)
                                Page.HISTORY -> HistoryView(vm)
                                Page.TASK -> CompareView(vm,false)
                                Page.PICK_APP -> AppPicker(vm)
                                Page.EDIT -> InputEditor(vm)
                                Page.OPTIONS -> SettingsForm(vm)
                                Page.SETTINGS -> Preferences(vm)
                                Page.ABOUT -> AboutView(vm)
                                Page.SNAPSHOT -> vm.active?.let { SnapshotView(vm,it) }
                                Page.DELTA -> vm.delta?.let { DeltaView(vm,it) }
                                Page.APP_CHANGE -> vm.change?.let { ChangeView(vm,it) }
                                Page.RESULT -> vm.result?.let { ResultView(vm,it) }
                                Page.FILE -> vm.preview?.let { FileView(it) }
                                Page.HELP -> HelpView(vm)
                            }
                        }
                        }
                    }
                    }
                }
            }
        }
    }
    Modals(vm)
    SystemDialogs(vm)
}

@Composable
private fun AppHeader(vm: DiffModel, tab: Boolean) {
    val host = LocalHost.current
    val label = when(vm.page) {
        Page.TASK -> vm.recipe.task.title
        Page.OPTIONS -> "比较设置"
        Page.PICK_APP -> when(vm.slot) { Slot.LEFT -> "选择基准应用"; Slot.RIGHT -> "选择对比应用"; else -> "选择应用" }
        Page.EDIT -> if (vm.editor == Origin.LINK) "远程地址" else "编辑文本"
        Page.SETTINGS -> "设置"
        Page.ABOUT -> "关于"
        Page.SNAPSHOT -> "快照详情"
        Page.DELTA -> "快照对比"
        Page.APP_CHANGE -> "应用详情"
        Page.RESULT -> when(vm.result?.entry?.task) {
            Task.SYNC -> "同步计划"
            Task.MERGE -> "合并结果"
            Task.BENCH -> "性能测试"
            Task.PATCH,Task.APPLY -> "补丁结果"
            else -> "对比结果"
        }
        Page.FILE -> vm.preview?.name.orEmpty()
        Page.HELP -> vm.helpTitle
        else -> "DiffEverything"
    }
    TopAppBar(title = {
        if (tab) Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(34.dp,vm.page)
            Spacer(Modifier.width(9.dp))
            Text("DiffEverything",fontWeight = FontWeight.Bold,letterSpacing = (-.75).sp,fontSize = 22.sp,
                maxLines = 1,overflow = TextOverflow.Ellipsis)
        } else Text(label,style = type.titleLarge,maxLines = 1,overflow = TextOverflow.Ellipsis)
    }, navigationIcon = {
        if (!tab) IconAction(R.drawable.ic_arrow_back,"返回") { vm.back() }
    }, actions = {
        if (tab) {
            if (vm.page == Page.SNAPSHOTS) IconAction(R.drawable.ic_file_open,"导入快照") { host.pick(Slot.LEFT,"snapshot") }
            if (vm.page == Page.HISTORY) IconAction(R.drawable.ic_file_open,"载入会话") { host.pick(Slot.LEFT,"session") }
            IconAction(R.drawable.ic_settings_fill,"设置",true) { vm.to(Page.SETTINGS) }
        } else when(vm.page) {
            Page.PICK_APP -> IconAction(R.drawable.ic_refresh,"刷新列表") { vm.loadApps() }
            Page.TASK -> IconAction(R.drawable.ic_tune,"比较设置") { vm.to(Page.OPTIONS) }
            Page.RESULT -> vm.result?.let { res ->
                IconAction(if (res.entry.pinned) R.drawable.ic_star_fill else R.drawable.ic_star,"收藏") { vm.togglePin(res.entry) }
                IconAction(R.drawable.ic_ios_share,"导出结果") { vm.exportChange = false; vm.overlay = Overlay.EXPORT }
            }
            Page.SNAPSHOT -> vm.active?.info?.let { s ->
                IconAction(R.drawable.ic_edit,"重命名") { vm.rename(s) }
                IconAction(R.drawable.ic_ios_share,"导出快照") { vm.exportChange = false; vm.overlay = Overlay.EXPORT }
                IconAction(R.drawable.ic_delete,"删除快照") { vm.remove(s) }
            }
            Page.DELTA -> IconAction(R.drawable.ic_ios_share,"导出对比") { vm.exportChange = true; vm.overlay = Overlay.EXPORT }
            Page.OPTIONS -> TextButton(onClick = {
                if (vm.stack.lastOrNull() == Page.SETTINGS) vm.editingDefaults = Options()
                else {
                    vm.recipe = vm.recipe.copy(options = Options(), mapping = null,known = null,tessdata = null)
                    vm.login = Login()
                }
                vm.notice("已恢复初始设置")
            }) { Text("重置") }
            Page.FILE -> vm.preview?.let { file ->
                IconAction(R.drawable.ic_download,"保存文件") { host.save(file) }
                IconAction(R.drawable.ic_share,"分享") { host.share(file) }
            }
            Page.HELP -> IconAction(R.drawable.ic_share,"分享说明") { host.share(textRequest("DiffEverything.txt",vm.help)) }
            else -> Unit
        }
    },colors = TopAppBarDefaults.topAppBarColors(containerColor = c.surface))
}

@Composable
private fun SystemDialogs(vm: DiffModel) {
    vm.ask?.let { req ->
        AlertDialog(onDismissRequest = { vm.ask = null },title = { Text(req.title) },
            text = { Text(req.body,Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { Button(onClick = { vm.ask = null; req.onConfirm() },shapes = ButtonDefaults.shapes()) { Text(req.action) } },
            dismissButton = { TextButton(onClick = { vm.ask = null }) { Text("取消") } })
    }
    vm.editName?.let { req ->
        var name by remember(req) { mutableStateOf(req.initial) }
        AlertDialog(onDismissRequest = { vm.editName = null },title = { Text(req.title) },
            text = { EntryField(name,"名称") { name = it.take(100) } },
            confirmButton = { TextButton(onClick = { vm.editName = null; req.action(name.trim()) },enabled = name.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton(onClick = { vm.editName = null }) { Text("取消") } })
    }
    vm.error?.let { msg ->
        AlertDialog(onDismissRequest = { vm.error = null },icon = { Symbol(R.drawable.ic_info,color = c.error,size = 32.dp) },
            title = { Text("操作未完成") },
            text = { SelectionContainer { Text(msg,Modifier.verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { vm.error = null }) { Text("知道了") } })
    }
    if (vm.work != null) {
        var opened by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(210); opened = true }
        if (opened) vm.work?.let { task ->
            Dialog(onDismissRequest = { }, properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false,dismissOnClickOutside = false)) {
                Surface(color = c.surfaceContainerHigh,shape = RoundedCornerShape(32.dp)) {
                    Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                        LoadingIndicator(modifier = Modifier.size(72.dp))
                        Gap(12)
                        Text(task.title,style = type.titleLarge)
                        Gap(6)
                        Text(task.message,style = type.bodyMedium,maxLines = 3,overflow = TextOverflow.Ellipsis,color = c.onSurfaceVariant)
                        Gap(20)
                        if (task.fraction == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                        else {
                            val p by animateFloatAsState(task.fraction, movement.fastEffectsSpec(),label = "progress")
                            LinearWavyProgressIndicator({p},Modifier.fillMaxWidth())
                        }
                        Gap()
                        TextButton(onClick = vm::cancel) { Text("取消") }
                    }
                }
            }
        }
    }
}
