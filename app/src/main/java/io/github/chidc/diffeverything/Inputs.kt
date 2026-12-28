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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import java.util.Locale

@Composable
fun AppPicker(vm: DiffModel) {
    val host = LocalHost.current
    var query by rememberSaveable(vm.slot) { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var order by rememberSaveable { mutableIntStateOf(0) }
    val matching = remember(vm.apps,query,filter,order) {
        val q = query.trim().lowercase(Locale.ROOT)
        val list = vm.apps.filter { a ->
            (filter == 0 || if (filter == 1) !a.system else a.system) &&
                (q.isBlank() || a.label.contains(q,true) || a.id.contains(q,true))
        }
        when(order) {
            1 -> list.sortedBy { it.label.lowercase(Locale.ROOT) }
            2 -> list.sortedByDescending { it.bytes }
            else -> list.sortedByDescending { it.updated }
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query,filter,order) { list.scrollToItem(0) }
    val other = vm.source(if (vm.slot == Slot.LEFT) Slot.RIGHT else Slot.LEFT)
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        FindBar(query,"搜索应用名或包名",Modifier.padding(top = 6.dp)) { query = it }
        Gap(10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Segment(listOf("全部","用户","系统"),filter, Modifier.weight(1f)) { filter = it }
            Spacer(Modifier.width(8.dp))
            IconAction(R.drawable.ic_sort,"排序方式",true) { order = (order + 1) % 3 }
        }
        if (vm.loadingApps) LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f),state = list,contentPadding = PaddingValues(bottom = 28.dp)) {
            if (vm.slot == Slot.RIGHT && other?.isApp == true && query.isBlank()) {
                item {
                    Gap(12)
                    val current = vm.apps.firstOrNull { it.id == other.value }
                    val history = current != null && vm.snaps.isNotEmpty() && other.type == Origin.APP && vm.recipe.task == Task.DIFF
                    Tile("与本地 APK 对比",other.name, R.drawable.ic_apk_install,0,if (history) 2 else 1,
                        bg = c.tertiaryContainer) { host.pick(vm.slot) }
                    if (history) Tile("与历史版本对比","查看此应用的所有快照", R.drawable.ic_view_timeline,1,2,
                        bg = c.tertiaryContainer) { vm.showVersions(current) }
                }
            }
            item {
                GroupTitle("${matching.size} 个应用 · ${listOf("最近更新","名称","安装包大小")[order]}")
            }
            if (!vm.loadingApps && matching.isEmpty()) item { Empty(R.drawable.ic_search_off,"没有找到应用","换个关键词或选择其他分类") }
            itemsIndexed(matching,key = { _,a -> a.id }) { i,a ->
                Tile(a.label, a.id + "\n" + a.version.ifBlank { "${a.code}" } + "  ·  " + bytes(a.bytes), index = i, count = matching.size,
                    modifier = movingRow(), leading = { AppIcon(a.id,46.dp,a.updated) },
                    trailing = { IconAction(R.drawable.ic_more_vert,"${a.label} 的操作") {
                        vm.menuApp = a; vm.overlay = Overlay.APP_MENU
                    } },
                    onLong = { vm.menuApp = a; vm.overlay = Overlay.APP_MENU }) {
                    vm.chooseApp(a)
                }
            }
        }
    }
}

@Composable
fun InputEditor(vm: DiffModel) {
    val src = vm.source()?.takeIf { it.type == vm.editor }
    val remote = vm.editor == Origin.LINK
    var text by remember(vm.slot, vm.editor, src) { mutableStateOf(src?.value.orEmpty()) }
    var name by remember(vm.slot, vm.editor, src) { mutableStateOf(src?.name ?: when(vm.slot) {
        Slot.LEFT -> "A.txt"; Slot.RIGHT -> "B.txt"; else -> "base.txt"
    }) }
    val error = if (remote && text.isNotBlank()) runCatching { validateUrl(text) }.exceptionOrNull()?.message else null
    val valid = if (remote) text.isNotBlank() && error == null else validLeaf(name)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        if (remote) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                EntryField(text,"文件或仓库地址",hint = "https://…",keyboard = KeyboardType.Uri) { text = it.trim() }
                InfoText(error ?: "支持 HTTP(S)、WebDAV(S)、SFTP、SMB 文件或文件夹，以及 Git 仓库地址。历史记录会移除链接的查询参数。",
                    ink = if (error != null) c.error else c.onSurfaceVariant)
                GroupTitle("登录信息")
                EntryField(vm.login.user,"用户名（可选）") { vm.login = vm.login.copy(user = it) }
                Gap(8)
                EntryField(vm.login.password,"密码（可选）",secret = true) { vm.login = vm.login.copy(password = it) }
                InfoText("账号和密码仅用于本次比较。SFTP 还需在比较设置中选择 known_hosts。")
                if (vm.recipe.task != Task.GIT) InfoText("远程文件仅下载到本地工作目录。Android 版不会调用 Windows 杀毒程序，请确认来源可靠。",icon = R.drawable.ic_shield)
            }
        } else {
            EntryField(name,"文件名",hint = "例如 settings.json") { name = it }
            InfoText("通过扩展名指定格式，例如 .json、.kt、.csv。")
            OutlinedTextField(boundText(text) { text = it },Modifier.fillMaxWidth().weight(1f),placeholder = { Text("输入或粘贴文本") },
                shape = listShape,textStyle = type.bodyMedium.copy(fontFamily = mono))
            Text("${text.length} 个字符 · ${text.count { it == '\n' } + 1} 行",style = type.bodySmall,color = c.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp))
        }
        Gap(10)
        Primary("使用此输入",R.drawable.ic_check,enabled = valid) {
            val input = if (remote) Source(Origin.LINK,publicUrl(text),text) else Source(Origin.TEXT,name,text)
            vm.setSource(vm.slot,input,true)
        }
        Gap()
    }
}

@Composable
fun SelectSource(vm: DiffModel) {
    val host = LocalHost.current
    val current = vm.source()
    val slot = vm.slot
    val git = vm.recipe.task == Task.GIT
    val options = if (git) listOf(Origin.TREE,Origin.LINK)
        else listOf(Origin.APP,Origin.FILE,Origin.TREE,Origin.TEXT,Origin.LINK,Origin.ARCHIVED)
    val title = when(slot) {
        Slot.LEFT -> "基准输入 A"
        Slot.RIGHT -> "对比输入 B"
        Slot.BASE -> "共同基准"
        else -> "选择来源"
    }
    DialogSheet(title, { vm.overlay = Overlay.NONE; vm.pickThenCompare = false }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (current != null) {
                Tile(current.title, current.remark.ifBlank { "移除此输入" },originIcon(current.type),bg = c.secondaryContainer,
                    trailing = { IconAction(R.drawable.ic_close,"移除输入") { vm.setSource(slot,null) } }) {
                    if (current.type in listOf(Origin.TEXT, Origin.LINK)) vm.edit(slot,current.type)
                    else vm.setSource(slot,null)
                }
                if (current.isApp) {
                    Gap(6)
                    Tile(if (current.part == "*") "只对比主安装包" else "对比全部分片",
                        if (current.part == "*") "base.apk" else "按目录逐项比较 base.apk 与 split APK",R.drawable.ic_layers) {
                        vm.setSource(slot,current.copy(part = if (current.part == "*") "base.apk" else "*",
                            remark = if (current.part == "*") "主安装包" else "全部分片"))
                    }
                }
                Gap()
            }
            options.forEachIndexed { i,item ->
                val label = when(item) {
                    Origin.APP -> "已安装应用"
                    Origin.ARCHIVED -> "快照里的安装包"
                    Origin.FILE -> "本地文件或 APK"
                    Origin.TREE -> if (git) "本地仓库目录" else "文件夹"
                    Origin.TEXT -> "输入文本"
                    Origin.LINK -> if (git) "远程仓库" else "远程链接"
                    Origin.EXAMPLE -> ""
                }
                Tile(label,icon = originIcon(item),index = i,count = options.size) {
                    when(item) {
                        Origin.APP -> vm.pickApp(slot)
                        Origin.FILE -> host.pick(slot)
                        Origin.TREE -> host.pick(slot,"tree")
                        Origin.TEXT,Origin.LINK -> vm.edit(slot,item)
                        Origin.ARCHIVED -> { vm.snapshotFrom = null; vm.overlay = Overlay.SELECT_SNAPSHOT }
                        else -> Unit
                    }
                }
            }
        }
    }
}
@Composable
fun AppMenu(vm: DiffModel, app: AppRecord) {
    val host = LocalHost.current
    var splits by remember(app.id) { mutableStateOf(false) }
    DialogSheet(app.label, { vm.overlay = Overlay.NONE }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(app.id,style = type.bodyMedium,color = c.onSurfaceVariant)
            Gap(6)
            Fact("版本",app.versionLabel)
            Fact("安装包","${bytes(app.bytes)} · ${app.parts.size} 个 APK")
            if (app.updated > 0) Fact("上次更新",stamp(app.updated,"yyyy-MM-dd HH:mm"))
            if (app.parts.size > 1) {
                Gap()
                Segment(listOf("主安装包","全部分片"), if (splits) 1 else 0) { splits = it == 1 }
            }
            val src = Source.app(app, part = if (splits) "*" else "base.apk")
            Gap()
            Primary("选用此应用",R.drawable.ic_check) { vm.setSource(vm.slot,src,true) }
            Gap(12)
            Tile("历史版本","查看快照、对比版本或安装包",R.drawable.ic_view_timeline,0,4) { vm.showVersions(app) }
            Tile("保存此版本","创建单应用快照并保留 APK",R.drawable.ic_inventory_2,1,4) { vm.showCapture(app) }
            Tile("导出安装包",if (splits) "APKS 压缩包" else "base.apk",R.drawable.ic_download,2,4) {
                host.save(vm.exportSource(src))
            }
            Tile("系统应用信息",icon = R.drawable.ic_open_in_new,index = 3,count = 4) { host.packageDetails(app.id) }
        }
    }
}
@Composable
fun ExampleMenu(vm: DiffModel) {
    val items = listOf(
        Triple("结构化配置", "json", R.drawable.ic_data_object),
        Triple("纯文本", "txt", R.drawable.ic_edit_note),
        Triple("像素和热力图", "png", R.drawable.ic_imagesmode),
        Triple("电子表格", "csv", R.drawable.ic_table_chart),
        Triple("源代码", "rs", R.drawable.ic_code),
        Triple("PDF 页面","pdf",R.drawable.ic_picture_as_pdf),
        Triple("文字识别","ocr.png",R.drawable.ic_document_scanner)
    )
    DialogSheet("用示例试一试",{ vm.overlay = Overlay.NONE }) {
        LazyColumn {
            itemsIndexed(items) { i,(name,ext,icon) ->
                Tile(name,icon = icon,index = i,count = items.size) {
                    fun sample(prefix: String) = Source(Origin.EXAMPLE,"$prefix.$ext","$prefix.$ext")
                    val task = when(ext) {
                        "png" -> Task.IMAGE
                        "pdf" -> Task.VISUAL
                        "ocr.png" -> Task.OCR
                        else -> Task.DIFF
                    }
                    vm.restore(Recipe(task,sample("old"),sample("new"),options = Options().set("detail","full")
                        .set("mode",if (ext == "rs") "tree" else "text")))
                    vm.runCompare()
                }
            }
        }
    }
}
