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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.input.KeyboardType
import android.os.Build
import java.io.File

private fun detail(t: Task) = when(t) {
    Task.DIFF -> "结构化、格式感知的本地比较"
    Task.SYNC -> "复制差异或镜像目录，写入前预览变更"
    Task.MERGE -> "基于共同版本合并两份文件或目录"
    Task.PATCH -> "从 A 到 B 生成文件或目录的增量补丁"
    Task.APPLY -> "使用 A 和补丁生成新文件，保留原件"
    Task.IMAGE -> "计算像素差异，导出热力图与并排图"
    Task.OCR -> "在本地识别图片或 PDF 中的文字并比较"
    Task.VISUAL -> "逐页渲染，导出叠加图和可视化报告"
    Task.GIT -> "比较仓库的 HEAD、引用与提交记录"
    Task.BENCH -> "运行引擎内置的 13 项基准测试"
}

@Composable
fun ToolsView(vm: DiffModel) {
    val host = LocalHost.current
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 28.dp)) {
        item {
            PageTitle("工具")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (task in listOf(Task.IMAGE,Task.OCR)) {
                    val first = task == Task.IMAGE
                    val fg = if (first) c.onPrimaryContainer else c.onTertiaryContainer
                    Surface(onClick = { vm.tool(task) }, color = if (first) c.primaryContainer else c.tertiaryContainer,
                        shape = cardShape,modifier = Modifier.weight(1f).fillMaxHeight()) {
                        Column(Modifier.padding(17.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                                Flower(taskIcon(task),if (first) c.primary else c.tertiary,
                                    if (first) c.onPrimary else c.onTertiary, if (first) MaterialShapes.Cookie7Sided else MaterialShapes.Slanted,50.dp)
                                Symbol(R.drawable.ic_arrow_outward,size = 19.dp,color = fg)
                            }
                            Gap(2)
                            Text(task.title,style = type.titleMedium,color = fg)
                            Text(if (first) "像素与热力图" else "离线中英文 OCR",style = type.bodySmall,color = fg)
                        }
                    }
                }
            }
            Gap(8)
        }
        val categories = listOf("文件操作" to listOf(Task.MERGE,Task.SYNC,Task.PATCH,Task.APPLY),
            "深入对比" to listOf(Task.VISUAL,Task.GIT))
        for ((title, list) in categories) {
            item { GroupTitle(title) }
            itemsIndexed(list) { i,t ->
                Tile(t.title,detail(t),taskIcon(t),i,list.size) { vm.tool(t) }
            }
        }
        item {
            Tile("仅比较摘要","SHA-128 或 SHA-256",R.drawable.ic_fingerprint,modifier = Modifier.padding(top = 6.dp)) {
                vm.restore(Recipe(options = Options().set("mode","sha256")))
                vm.quick = Quick.FILES
            }
            GroupTitle("会话与引擎")
            Tile("载入会话","恢复移动端会话，或读取桌面版比较参数",R.drawable.ic_file_open,0,5) { host.pick(Slot.LEFT,"session") }
            Tile("试用示例","使用离线样本查看不同报告",R.drawable.ic_science,1,5) { vm.overlay = Overlay.EXAMPLE }
            Tile("支持的格式","按扩展名查看引擎能力",R.drawable.ic_book_2,2,5) { vm.showHelp("support") }
            Tile("命令行参考","DiffEverything 原版参数说明",R.drawable.ic_terminal,3,5) { vm.showHelp("help") }
            Tile(Task.BENCH.title,detail(Task.BENCH),taskIcon(Task.BENCH),4,5) { vm.tool(Task.BENCH) }
        }
    }
}
@Composable fun TaskIntro(task: Task) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp),verticalAlignment = Alignment.CenterVertically) {
        Flower(taskIcon(task),size = 62.dp)
        Spacer(Modifier.width(14.dp))
        Text(detail(task),style = type.bodyLarge,color = c.onSurfaceVariant, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ToolRules(vm: DiffModel) {
    val task = vm.recipe.task
    val opts = vm.recipe.options
    fun set(k: String, v: String) { vm.recipe = vm.recipe.copy(options = vm.recipe.options.set(k,v)) }
    Gap(10)
    when(task) {
        Task.SYNC -> {
            GroupTitle("同步方向")
            val reverse = opts["sync"].endsWith("right-to-left")
            val mirror = opts["sync"].startsWith("mirror")
            fun update(r: Boolean,m: Boolean) = set("sync",(if (m) "mirror-" else "") + if (r) "right-to-left" else "left-to-right")
            Segment(listOf("A → B","B → A"),if (reverse) 1 else 0) { update(it == 1,mirror) }
            Gap(10)
            ToggleLine("镜像模式","同时删除目标中独有的文件",mirror) { update(reverse,it) }
        }
        Task.MERGE -> InfoText("冲突将标记在合并结果里。文件夹结果保存为 ZIP。")
        Task.PATCH,Task.APPLY -> {
            GroupTitle("补丁格式")
            val formats = listOf("hdiff-rust","hdiff","bsdiff")
            val selected = opts["patch-format"]
            val rust = selected == "hdiff-rust"
            Segment(listOf("Rust HDiff","HDiffPatch","BSDiff"),formats.indexOf(selected)) { set("patch-format",formats[it]) }
            if (task == Task.PATCH && rust) {
                GroupTitle("压缩方式")
                Choices(listOf("none" to "无","zstd" to "Zstd","zlib" to "Zlib","lzma2" to "LZMA2","bzip2" to "Bzip2"),
                    opts["patch-compress"]) { set("patch-compress",it) }
            }
            InfoText(when(selected) {
                "hdiff" -> "使用内置 HDiffPatch 5.1.3 工具生成或还原文件与目录补丁。"
                "hdiff-rust" -> "使用原项目的纯 Rust 实现，支持 HDIFF13 文件补丁和 HDIFF19 目录补丁。"
                else -> "文件使用 BSDiff，目录使用 DiffEverything 文件夹补丁。"
            })
        }
        Task.IMAGE -> {
            GroupTitle("颜色容差")
            val current = opts["image-threshold"].toFloatOrNull() ?: 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                val slider = remember { SliderState(current.coerceIn(0f,1f)) }
                LaunchedEffect(current) { slider.value = current.coerceIn(0f,1f) }
                Slider(slider,modifier = Modifier.weight(1f),onValueChange = {
                    slider.value = it
                    set("image-threshold",it.toString())
                })
                Spacer(Modifier.width(12.dp))
                Text("%.1f%%".format(current * 100),style = type.titleMedium)
            }
        }
        Task.OCR, Task.VISUAL -> {
            if (task == Task.OCR) {
                GroupTitle("识别语言")
                Choices(listOf("chi_sim+eng" to "中英文","chi_sim" to "简体中文","eng" to "英文"),opts["ocr-language"]) {
                    set("ocr-language",it)
                }
            }
            Gap(6)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EntryField(opts["pdf-dpi"],"PDF 分辨率",Modifier.weight(1f),if (task == Task.OCR) "180" else "100",
                    keyboard = KeyboardType.Number) { set("pdf-dpi",it) }
                EntryField(opts["pdf-max-pages"],"页数上限",Modifier.weight(1f),"50",keyboard = KeyboardType.Number) {
                    set("pdf-max-pages",it)
                }
            }
        }
        Task.GIT -> InfoText("输入两个 Git 仓库地址或通过系统选择器选择含 .git 的目录。远程仓库将临时下载，记录中仅保留比较报告。")
        else -> Unit
    }
}

@Composable
fun HistoryView(vm: DiffModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val list = remember(vm.entries,query,selected) {
        vm.entries.filter {
            (query.isBlank() || it.title.contains(query,true) || it.task.title.contains(query) ||
                it.packageId.contains(query,true) || it.otherId.contains(query,true)) &&
                when(selected) { 1 -> it.pinned; 2 -> it.packageId.isNotBlank() || it.otherId.isNotBlank(); else -> true }
        }
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 28.dp)) {
        item {
            PageTitle("对比记录","${vm.entries.size} 份本地报告  ·  ${bytes(vm.storage.second)}")
            if (vm.entries.isNotEmpty()) {
                FindBar(query,"搜索文件名或包名") { query = it }
                Gap(8)
                Segment(listOf("全部","收藏","应用"),selected) { selected = it }
                Gap()
            }
        }
        if (list.isEmpty()) item {
            if (vm.entries.isEmpty()) Empty(R.drawable.ic_history,"还没有对比记录","完成对比后，报告会自动保存到这里。") {
                FilledTonalButton({ vm.tab(Page.HOME) },shapes = ButtonDefaults.shapes()) { Text("去对比") }
            } else Empty(R.drawable.ic_search_off,"没有匹配的记录","试试其他关键词或筛选条件")
        }
        itemsIndexed(list, key = { _,entry -> entry.id }) { i, e -> EntryTile(vm,e,i,list.size) }
    }
}
@Composable
fun EntryTile(vm: DiffModel,e: Entry,i: Int = 0,n: Int = 1) {
    var menu by remember { mutableStateOf(false) }
    val color = stateColor(e)
    Tile(e.title, "${stamp(e.created,"MM-dd HH:mm")}  ·  ${e.task.title}  ·  ${e.state}",index = i, count = n,
        leading = {
            if (e.packageId.isNotBlank()) AppIcon(e.packageId,42.dp)
            else Flower(taskIcon(e.task),tone(color),color,if (e.status == "equal") MaterialShapes.Circle else MaterialShapes.Cookie7Sided,44.dp)
        },trailing = {
            Box {
                IconAction(if (e.pinned) R.drawable.ic_star_fill else R.drawable.ic_more_vert,"记录操作") { menu = true }
                DropdownMenu(menu,{ menu = false }) {
                    DropdownMenuItem({ Text(if (e.pinned) "取消收藏" else "收藏") },{ menu = false; vm.togglePin(e) })
                    DropdownMenuItem({ Text("重命名") }, {
                        menu = false
                        vm.editName = EditName("报告名称",e.title) { name ->
                            vm.launchWork("正在保存",{ vm.history.save(e.copy(label = name)) })
                        }
                    })
                    DropdownMenuItem({ Text("删除",color = c.error) },{ menu = false; vm.remove(e) })
                }
            }
        },onLong = { menu = true }) { vm.load(e) }
}

@Composable
fun Preferences(vm: DiffModel) {
    val host = LocalHost.current
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 28.dp)) {
        item {
            GroupTitle("外观")
            val modes = listOf("system","light","dark")
            Segment(listOf("跟随系统","浅色","深色"),modes.indexOf(vm.theme)) {
                vm.theme = modes[it]
                vm.saveAppearance()
            }
            Gap()
            if (Build.VERSION.SDK_INT >= 31)
                ToggleLine("动态颜色","从设备壁纸提取主题色",vm.dynamic,0,2,icon = R.drawable.ic_palette) {
                    vm.dynamic = it; vm.saveAppearance()
                }
            ToggleLine("表现力动效","页面切换、形状变化与弹性反馈",vm.motion,1,2,icon = R.drawable.ic_animation) {
                vm.motion = it; vm.saveAppearance()
            }
            GroupTitle("对比")
            Tile("默认比较设置","调整模式、精度、过滤和性能",R.drawable.ic_tune,0,2) { vm.to(Page.OPTIONS) }
            Tile("载入会话","使用已导出的 JSON",R.drawable.ic_description,1,2) { host.pick(Slot.LEFT,"session") }
            GroupTitle("本地数据")
            Tile("应用快照","${vm.snaps.size} 份 · ${bytes(vm.storage.first)}",R.drawable.ic_layers,0,3) { vm.tab(Page.SNAPSHOTS) }
            Tile("对比记录","${vm.entries.size} 份 · ${bytes(vm.storage.second)}",R.drawable.ic_history,1,3) { vm.tab(Page.HISTORY) }
            Tile("清理未收藏的记录","包含生成的补丁和合并结果",R.drawable.ic_cleaning_services,2,3,fg = c.error) {
                val unpinned = vm.entries.filterNot { it.pinned }
                if (unpinned.isEmpty()) vm.notice("没有可清理的记录") else
                    vm.ask = Ask("删除 ${unpinned.size} 份报告？","这些记录中的输出文件将被一起删除。已导出的文件和快照不受影响。","删除") {
                        vm.launchWork("正在清理",{ unpinned.forEach { vm.history.delete(it.id) } })
                    }
            }
            GroupTitle("关于")
            Tile("DiffEverything","Android ${BuildConfig.VERSION_NAME} · ${BuildConfig.ENGINE_CODENAME} ${BuildConfig.ENGINE_VERSION}",R.drawable.ic_info) { vm.to(Page.ABOUT) }
            InfoText("报告、输入文本和快照保存在应用私有目录。仅在你选择远程地址时使用网络。分享前请检查文件内容。",icon = R.drawable.ic_lock)
        }
    }
}

@Composable fun AboutView(vm: DiffModel) {
    val host = LocalHost.current
    val files = remember { host.assets.list("licenses").orEmpty().sorted() }
    var taps by remember { mutableIntStateOf(0) }
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 28.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 22.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                BrandMark(88.dp,taps,Modifier.clickable { if (++taps >= 5) {
                    taps = 0; vm.showHelp("eggs")
                } })
                Gap()
                Text("DiffEverything",style = type.headlineMedium)
                Text("Android ${BuildConfig.VERSION_NAME} · Material 3 Expressive",style = type.bodyMedium,color = c.onSurfaceVariant)
            }
            Tile("引擎信息","DiffEverything ${BuildConfig.ENGINE_VERSION} · ${BuildConfig.ENGINE_CODENAME}\n${BuildConfig.ENGINE_REVISION}",
                R.drawable.ic_memory,0,2) { vm.showHelp("version") }
            Tile("支持的格式",icon = R.drawable.ic_book_2,index = 1,count = 2) { vm.showHelp("support") }
            GroupTitle("开放源代码许可")
        }
        itemsIndexed(files) { i,name ->
            Tile(name.substringBeforeLast('.'),index = i,count = files.size) {
                vm.launchWork("正在打开",{ host.assets.open("licenses/$name").bufferedReader().use { it.readText() } }) {
                    vm.help = it; vm.helpTitle = name.substringBeforeLast('.'); vm.to(Page.HELP)
                }
            }
        }
    }
}

@Composable fun HelpView(vm: DiffModel) {
    var query by remember(vm.help) { mutableStateOf("") }
    val lines = remember(vm.help,query) { vm.help.lines().filter { query.isBlank() || it.contains(query,true) } }
    val list = rememberLazyListState()
    LaunchedEffect(vm.help,query) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        if (vm.help.length > 600 || vm.helpTitle == "支持的格式") {
            FindBar(query,"查找关键词") { query = it }
            if (query.isNotBlank() && vm.helpTitle == "支持的格式")
                TextButton(onClick = { vm.showHelp("support",query.trim()) }) { Text("查询「$query」的详细支持情况") }
            Gap(10)
        }
        SelectionContainer {
            LazyColumn(state = list,contentPadding = PaddingValues(bottom = 25.dp)) {
                items(lines) { line -> Text(line,fontFamily = mono,style = type.bodySmall,modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) }
            }
        }
    }
}
