package io.github.chidc.diffeverything

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
import java.util.Locale
import kotlin.math.abs

private fun SnapshotInfo.stats(): String = buildList {
    add("$count 个应用")
    when {
        retained > 0 -> add("$retained 份安装包")
        hashed > 0 -> add("$hashed 份摘要")
        else -> add("基本信息")
    }
    if (imported) add("导入")
    if (errors > 0) add("$errors 条提示")
}.joinToString(" · ")

@Composable
fun SnapshotsView(vm: DiffModel) {
    val host = LocalHost.current
    val apps = vm.apps
    val total = apps.size
    val users = apps.count { !it.system }
    var query by rememberSaveable { mutableStateOf("") }
    val list = vm.snaps.filter { it.name.contains(query,true) || it.device.contains(query,true) }
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 32.dp)) {
        item {
            PageTitle("应用快照") {
                IconAction(R.drawable.ic_refresh,"刷新设备应用",true) { vm.loadApps() }
            }
            Surface(shape = RoundedCornerShape(34.dp), color = c.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth()) {
                    Surface(shape = MaterialShapes.Cookie12Sided.toShape(),color = c.primary.copy(alpha = .095f),
                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 24.dp,y = (-28).dp).size(182.dp).rotate(10f)) {}
                    Box(Modifier.align(Alignment.TopEnd).padding(top = 14.dp,end = 21.dp)) {
                        Flower(R.drawable.ic_layers_fill,c.primary,c.onPrimary,MaterialShapes.Cookie9Sided,88.dp,-7f)
                    }
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        Text("当前设备",style = type.titleSmall,color = c.onPrimaryContainer)
                        Gap(6)
                        Row(verticalAlignment = Alignment.Bottom) {
                            AnimatedContent(if (vm.loadingApps && total == 0) "…" else total.toString(),label = "apps") {
                                Text(it,fontSize = 52.sp,lineHeight = 58.sp,fontWeight = FontWeight.Bold,letterSpacing = (-2).sp,
                                    color = c.onPrimaryContainer)
                            }
                            Text(" 个应用",style = type.titleMedium,modifier = Modifier.padding(bottom = 6.dp),color = c.onPrimaryContainer)
                        }
                        Text("用户应用 $users   ·   系统应用 ${total-users}",style = type.bodyMedium,color = c.onPrimaryContainer)
                        Gap(18)
                        Primary("创建全应用快照",R.drawable.ic_add) { vm.showCapture() }
                    }
                }
            }
            Gap(10)
            GroupTitle("我的快照 · ${vm.snaps.size}",more = "导入") { host.pick(Slot.LEFT,"snapshot") }
            if (vm.snaps.size >= 5) {
                FindBar(query,"搜索快照名称或设备") { query = it }
                Gap()
            }
        }
        if (list.isEmpty()) item {
            if (vm.snaps.isEmpty()) Empty(R.drawable.ic_photo_camera,"记录现在的版本","创建快照后，可以查看应用的新增、移除、版本、签名和权限变化。")
            else Empty(R.drawable.ic_search_off,"没有匹配的快照","试试其他关键词")
        }
        itemsIndexed(list, key = { _,s -> s.id }) { i,s ->
            var menu by remember { mutableStateOf(false) }
            Surface(shape = cardShape,color = panel,modifier = movingRow().fillMaxWidth().padding(bottom = 10.dp)) {
                Column {
                    Tile(s.name,"${s.stats()}\n${stamp(s.created,"yyyy-MM-dd HH:mm")} · ${s.device}",lines = 3,
                        leading = { Flower(if (s.retained > 0) R.drawable.ic_inventory_2 else R.drawable.ic_layers,
                            if (i % 2 == 0) c.tertiaryContainer else c.primaryContainer,
                            if (i % 2 == 0) c.onTertiaryContainer else c.onPrimaryContainer,
                            if (i % 2 == 0) MaterialShapes.Slanted else MaterialShapes.Cookie7Sided,48.dp) },
                        trailing = {
                            Box {
                                IconAction(R.drawable.ic_more_vert,"快照操作") { menu = true }
                                DropdownMenu(menu,{ menu = false }) {
                                    DropdownMenuItem({ Text("查看快照") },{ menu = false; vm.openSnapshot(s.id) })
                                    DropdownMenuItem({ Text("重命名") },{ menu = false; vm.rename(s) })
                                    DropdownMenuItem({ Text("导出") },{
                                        menu = false
                                        vm.launchWork("正在读取快照",{vm.packages.read(s.id)}) {
                                            vm.active = it; vm.exportChange = false; vm.overlay = Overlay.EXPORT
                                        }
                                    })
                                    DropdownMenuItem({ Text("删除",color = c.error) },{ menu = false; vm.remove(s) })
                                }
                            }
                        }) { vm.openSnapshot(s.id) }
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp,end = 14.dp,bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ vm.compareSnapshots(s.id) },shapes = ButtonDefaults.shapes(),modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)) { Text("与当前对比") }
                        if (vm.snaps.size > 1) OutlinedButton({
                            vm.snapshotFrom = s.id
                            vm.overlay = Overlay.SELECT_SNAPSHOT
                        },modifier = Modifier.weight(1f),contentPadding = PaddingValues(horizontal = 4.dp)) { Text("与其他快照对比") }
                    }
                }
            }
        }
        item { InfoText("覆盖系统允许当前用户查看的应用，包括已停用的应用。不会读取应用私有数据。") }
    }
}

@Composable
fun CaptureSheet(vm: DiffModel) {
    val single = vm.singleCapture
    val now = remember { System.currentTimeMillis() }
    var name by remember { mutableStateOf(single?.let { "${it.label} ${it.version}" } ?: stamp(now,"MM-dd HH:mm") + " 设备快照") }
    var mode by remember { mutableStateOf(if (single != null) Capture.ARCHIVE else Capture.METADATA) }
    val size = single?.bytes ?: vm.apps.sumOf { it.bytes }
    DialogSheet(if (single == null) "创建全应用快照" else "保存应用版本", { vm.overlay = Overlay.NONE }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            EntryField(name,"快照名称") { name = it.take(100) }
            Gap(14)
            if (single == null) Segment(Capture.entries.map { it.label },mode.ordinal) { mode = Capture.entries[it] }
            Gap(12)
            AnimatedContent(mode,label = "capture option") { selected ->
                SectionCard(bg = if (selected == Capture.ARCHIVE) warmBg else c.secondaryContainer) {
                    val ink = if (selected == Capture.ARCHIVE) warm else c.onSecondaryContainer
                    Text(when(selected) {
                        Capture.METADATA -> "版本、权限、签名和组件"
                        Capture.HASH -> "附加所有分片的 SHA-256"
                        Capture.ARCHIVE -> "最多需要约 ${bytes(size)}"
                    },style = type.titleMedium,color = ink)
                    Gap(6)
                    Text(when(selected) {
                        Capture.METADATA -> "快速记录所有可见应用的信息。不会复制安装包，适合日常比较。"
                        Capture.HASH -> "逐个读取安装包计算摘要，可发现版本号未变的内容变化。不会保留安装包。"
                        Capture.ARCHIVE -> "同时保存 APK 和分片，可在升级后继续比较包内文件。相同内容只保存一份。"
                    },style = type.bodyMedium,color = ink)
                }
            }
            Gap(18)
            Primary(if (single != null) "保存此版本" else "创建快照",R.drawable.ic_photo_camera,enabled = name.isNotBlank()) {
                vm.capture(name.trim(),mode)
            }
        }
    }
}
@Composable
fun SelectSnapshot(vm: DiffModel) {
    val base = vm.snapshotFrom
    val scope = vm.snaps.find { it.id == base }?.packageFilter.orEmpty()
    val list = vm.snaps.filter {
        if (base == null) it.retained > 0 else it.id != base &&
            (scope.isEmpty() || it.packageFilter.isEmpty() || scope == it.packageFilter)
    }
    DialogSheet(if (base == null) "选择含 APK 的快照" else "选择另一份快照",{ vm.overlay = Overlay.NONE }) {
        if (list.isEmpty()) Empty(R.drawable.ic_inventory_2,"没有可用的快照",if (base == null)
            "创建快照时启用「保留 APK」，即可随时选择历史版本。" else "请选择相同应用的快照，或创建全应用快照。")
        else LazyColumn {
            itemsIndexed(list) { i,s ->
                Tile(s.name, s.stats(),R.drawable.ic_layers,i,list.size) {
                    if (base == null) vm.openSnapshot(s.id,true) else {
                        val a = vm.snaps.first { it.id == base }
                        if (a.created <= s.created) vm.compareSnapshots(base,s.id)
                        else vm.compareSnapshots(s.id,base)
                    }
                }
            }
        }
    }
}

@Composable
fun VersionPicker(vm: DiffModel, app: AppRecord) {
    val versions = vm.versions
    var first by remember(versions,app) { mutableStateOf(versions.suggestedFor(app)) }
    var second by remember(versions,app) { mutableStateOf<Version?>(null) }
    var split by remember { mutableStateOf(false) }
    DialogSheet("历史版本",{ vm.overlay = Overlay.NONE }) {
        LazyColumn(Modifier.fillMaxWidth(),contentPadding = PaddingValues(bottom = 12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app.id,56.dp,app.updated)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label,style = type.titleLarge,maxLines = 2,overflow = TextOverflow.Ellipsis)
                        Text("当前 ${app.versionLabel}  ·  ${bytes(app.bytes)}",style = type.bodyMedium,color = c.onSurfaceVariant)
                    }
                    IconAction(R.drawable.ic_add,"保存此版本",true) { vm.showCapture(app) }
                }
                Gap(16)
                val a = first
                val b = second
                if (a == null) {
                    Empty(R.drawable.ic_history,"尚未记录此应用","保存当前安装包，升级后就能比较两个版本。") {
                        Gap(12)
                        Primary("保存此版本",R.drawable.ic_inventory_2) { vm.showCapture(app) }
                    }
                } else {
                    SectionCard(bg = c.primaryContainer) {
                        Text("${a.name}  →  ${b?.name ?: "当前版本"}",style = type.titleMedium,color = c.onPrimaryContainer)
                        val size = (b?.size ?: app.bytes) - a.size
                        Text("安装包大小变化  ${formatDelta(size)}",style = type.bodySmall,color = c.onPrimaryContainer)
                        Gap(12)
                        val both = a.retained && b?.retained != false
                        if (both && (a.split || (b?.split ?: (app.parts.size > 1)))) {
                            ToggleLine("包括所有分片","按目录对比 APK",split) { split = it }
                        }
                        if (both) Primary("对比 APK 内容",R.drawable.ic_difference) { vm.compareVersion(app,a,b,split) }
                        FilledTonalButton({ vm.compareSnapshots(a.snapshot.id,b?.snapshot?.id,app.id) },
                            modifier = Modifier.fillMaxWidth(),shapes = ButtonDefaults.shapes()) { Text("对比应用信息") }
                    }
                    GroupTitle("快照中的记录 · ${versions.size}")
                    if (versions.size > 1) InfoText(if (b == null) "已选 A 与当前版本对比。再选一份可比较两个历史版本。"
                        else "点按 A 或 B 取消该选择，剩余的一份会与当前版本对比。")
                }
            }
            itemsIndexed(versions,key = { _,it -> it.snapshot.id }) { i,v ->
                val chosen = v == first || v == second
                val which = if (v == first) "A" else "B"
                val info = v.snapshot
                Tile(v.name, "${bytes(v.size)}  ·  ${if (v.retained) "保留 APK" else "应用信息"}\n${info.name} · ${stamp(info.created,"yyyy-MM-dd HH:mm")}",
                    lines = 3,
                    index = i,count = versions.size,bg = if (chosen) c.tertiaryContainer else panel,
                    leading = {
                        if (chosen) Pill(which,c.onTertiary,c.tertiary)
                        else Symbol(R.drawable.ic_history)
                    },trailing = { Symbol(if (chosen) R.drawable.ic_check else R.drawable.ic_add,size = 20.dp) }) {
                    val a = first
                    val b = second
                    when {
                        v == b -> second = null
                        v == a && b != null -> { first = b; second = null }
                        v == a -> Unit
                        a == null || b != null -> { first = v; second = null }
                        v.snapshot.created < a.snapshot.created -> { second = a; first = v }
                        else -> second = v
                    }
                }
            }
        }
    }
}

@Composable
fun ArchivePicker(vm: DiffModel, snapshot: AppSnapshot) {
    var query by remember { mutableStateOf("") }
    val apps = snapshot.apps.filter { it.retained && (it.label.contains(query,true) || it.id.contains(query,true)) }
    DialogSheet(snapshot.info.name,{ vm.overlay = Overlay.NONE }) {
        FindBar(query,"搜索归档应用") { query = it }
        Gap(10)
        LazyColumn {
            itemsIndexed(apps) { i,app ->
                Tile(app.label,app.versionLabel + "  ·  " + bytes(app.bytes),index = i,count = apps.size,
                    leading = { AppIcon(app.id) }) {
                    vm.setSource(vm.slot,Source.app(app,snapshot.info.id))
                }
            }
        }
    }
}

@Composable
fun SnapshotView(vm: DiffModel, snapshot: AppSnapshot) {
    val s = snapshot.info
    var query by rememberSaveable(s.id) { mutableStateOf("") }
    var filter by rememberSaveable(s.id) { mutableIntStateOf(0) }
    val apps = remember(snapshot,query,filter) {
        snapshot.apps.filter { app ->
            (app.label.contains(query,true) || app.id.contains(query,true)) && when(filter) {
                1 -> !app.system
                2 -> app.system
                3 -> app.retained
                else -> true
            }
        }.sortedWith(compareBy<AppRecord> { it.system }.thenBy { it.label })
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 18.dp,end = 18.dp,bottom = 30.dp)) {
        item {
            PageTitle(s.name,"${stamp(s.created,"yyyy-MM-dd HH:mm")} · ${s.device} · API ${s.sdk}")
            SectionCard(bg = c.tertiaryContainer) {
                Text(s.stats(),style = type.titleMedium,color = c.onTertiaryContainer)
                Gap(6)
                Text("用户 ${s.users}  ·  系统 ${s.count-s.users}  ·  安装包共 ${bytes(s.totalSize)}",style = type.bodyMedium,color = c.onTertiaryContainer)
            }
            Gap(12)
            Primary("与当前设备对比",R.drawable.ic_compare_arrows) { vm.compareSnapshots(s.id) }
            if (vm.snaps.size > 1) {
                OutlinedButton({
                    vm.snapshotFrom = s.id;vm.overlay = Overlay.SELECT_SNAPSHOT
                },modifier = Modifier.fillMaxWidth()) { Text("与另一份快照对比") }
            }
            if (snapshot.issues.isNotEmpty()) Tile("${s.errors} 项采集提示","点按查看详情",R.drawable.ic_warning,fg = warm) {
                vm.helpTitle = "快照采集提示"; vm.help = snapshot.issues.joinToString("\n");vm.to(Page.HELP)
            }
            Gap()
            FindBar(query,"搜索应用或包名") { query = it }
            Gap(8)
            Segment(listOf("全部","用户","系统","已保留"),filter) { filter = it }
            GroupTitle("快照中的应用 · ${apps.size}")
        }
        itemsIndexed(apps,key = { _,a -> a.id }) { i,app ->
            Tile(app.label,"${app.versionLabel}  ·  ${bytes(app.bytes)}\n${app.id}",index = i,count = apps.size,
                modifier = movingRow(), leading = { SnapshotAppIcon(app) },
                trailing = { Symbol(if (app.retained) R.drawable.ic_inventory_2 else R.drawable.ic_chevron_right,size = 20.dp) }) {
                vm.openChange(PackageChange(app,null))
            }
        }
    }
}

@Composable
fun DeltaView(vm: DiffModel,d: SnapshotDiff) {
    var filter by rememberSaveable(d.left.info.id,d.right.info.id) { mutableStateOf("all") }
    var query by rememberSaveable(d.left.info.id,d.right.info.id) { mutableStateOf("") }
    val counts = remember(d) { d.summary() }
    val changed = d.count
    val groups = listOf("all" to "全部变化","UPGRADE" to "升级 ${counts[Change.UPGRADE]}",
        "DOWNGRADE" to "降级 ${counts[Change.DOWNGRADE]}","MODIFIED" to "其他 ${counts[Change.MODIFIED]}",
        "permission" to "权限","signature" to "签名","SAME" to "未变 ${counts[Change.SAME]}") +
        if (counts.getValue(Change.INCOMPLETE) > 0) listOf("INCOMPLETE" to "待核对 ${counts[Change.INCOMPLETE]}") else emptyList()
    val list = remember(d,filter,query) {
        d.items.filter {
            val valid = when(filter) {
                "all" -> it.change != Change.SAME
                "updated" -> it.before != null && it.after != null && it.confirmed
                "permission" -> it.hasPermissionChange
                "signature" -> "签名" in it.changes
                else -> filter == it.change.name
            }
            valid && (it.app.label.contains(query,true) || it.app.id.contains(query,true))
        }
    }
    val state = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize(),state = state,contentPadding = PaddingValues(start = 18.dp,end = 18.dp,bottom = 28.dp)) {
        item {
            SectionCard(bg = if (changed == 0) c.tertiaryContainer else c.primaryContainer) {
                val ink = if (changed == 0) c.onTertiaryContainer else c.onPrimaryContainer
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("$changed 个应用有变化",style = type.headlineSmall,color = ink)
                        Gap(5)
                        Text("${d.left.info.name}  →  ${d.right.info.name}",color = ink,style = type.bodyMedium)
                    }
                    if (!d.now) IconAction(R.drawable.ic_compare_arrows,"反向比较") {
                        vm.delta = SnapshotDiff(d.right,d.left)
                    }
                }
                Gap(14)
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val values = listOf("新增" to (counts[Change.ADDED] ?: 0),
                        "变更" to (changed - counts.getValue(Change.ADDED) - counts.getValue(Change.REMOVED)),
                        "移除" to (counts[Change.REMOVED] ?: 0))
                    values.forEachIndexed { i,(label,n) ->
                        val id = listOf("ADDED","updated","REMOVED")[i]
                        val on = filter == id
                        val accent = when(i) { 0 -> addition;1 -> c.primary;else -> c.error }
                        val onAccent = when(i) { 0 -> if (isDark) Color(0xff00382A) else Color.White;1 -> c.onPrimary;else -> c.onError }
                        val radius by animateDpAsState(if (on) 30.dp else 18.dp,
                            if (LocalMotion.current) movement.fastSpatialSpec() else snap(),label = "selection")
                        val bg by animateColorAsState(if (on) accent else panel.copy(alpha = .88f), label = "filter")
                        Surface(onClick = { filter = if (on) "all" else id },modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(radius),color = bg) {
                            Column(Modifier.padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween) {
                                    AnimatedContent(n,label = "total",modifier = Modifier.weight(1f)) {
                                        Text(it.toString(),style = type.headlineSmall,color = if (on) onAccent else accent,
                                            maxLines = 1,autoSize = TextAutoSize.StepBased(12.sp,24.sp,1.sp))
                                    }
                                    val symbol = when(i) { 0 -> R.drawable.ic_add; 1 -> R.drawable.ic_update; else -> R.drawable.ic_remove }
                                    Symbol(if (on) R.drawable.ic_check else symbol,size = 17.dp,color = if (on) onAccent else accent)
                                }
                                Text(label,style = type.labelMedium,color = if (on) onAccent else c.onSurfaceVariant)
                            }
                        }
                    }
                }
                Gap(12)
                Text("未变 ${counts[Change.SAME]}  ·  安装包总大小变化 ${formatDelta(d.netBytes)}",
                    color = ink,style = type.bodySmall)
            }
            if (d.left.scope.isNotEmpty()) InfoText("只比较 ${d.left.scope}")
            if (counts.getValue(Change.INCOMPLETE) > 0)
                InfoText("${counts[Change.INCOMPLETE]} 个应用资料不全，已标记为待核对，未计入变化或未变数量。",ink = warm)
            if (d.left.issues.isNotEmpty() || d.right.issues.isNotEmpty()) InfoText("部分应用采集不完整，请结合快照提示核对。",ink = warm)
            if (d.left.info.device != d.right.info.device) InfoText("比较来自不同设备，安装时间和系统应用也可能不同。")
            Gap()
            FindBar(query,"搜索快照变化") { query = it }
            Choices(groups,filter,Modifier.padding(vertical = 5.dp)) { filter = it }
        }
        if (list.isEmpty()) item {
            if (changed == 0 && filter == "all" && query.isBlank())
                Empty(R.drawable.ic_check,"未发现变化","${d.items.size} 个应用在本次采集范围内一致。")
            else Empty(R.drawable.ic_search_off,"没有符合条件的应用","换个筛选条件或搜索词。")
        }
        itemsIndexed(list, key = { _,it -> it.app.id }) { i,item ->
            val versions = when {
                item.before == null || item.after == null -> item.app.versionLabel
                item.before.version == item.after.version -> "${item.before.code} → ${item.after.code}"
                else -> "${item.before.version} → ${item.after.version}"
            }
            Tile(item.app.label,versions + (if (item.changes.isNotEmpty()) "\n" + item.changes.joinToString("、") else "\n" + item.app.id),
                lines = if (item.changes.isNotEmpty()) 4 else 2,
                index = i, count = list.size,modifier = movingRow(),leading = { SnapshotAppIcon(item.app) },trailing = {
                    Pill(item.change.title,changeColor(item.change))
                }) { vm.openChange(item) }
        }
    }
}

@Composable
fun MetadataBlock(a: AppRecord?,b: AppRecord?,compact: Boolean = false) {
    val pair = a != null && b != null
    val record = b ?: a ?: return
    val fields = listOf<Pair<String,(AppRecord) -> String>>(
        "应用名" to { it.label }, "包名" to { it.id }, "版本" to { it.versionLabel },
        "安装包大小" to { bytes(it.bytes) },"类型" to { if (it.system) "系统" else "用户" },
        "状态" to { if (it.enabled) "启用" else "停用" },
        "最低 / 目标 API" to { "${it.min} / ${it.target}" },
        "安装来源" to { it.installer.ifBlank { "—" } },
        "首次安装" to { if (it.installed > 0) stamp(it.installed,"yyyy-MM-dd HH:mm") else "—" },
        "最近更新" to { if (it.updated > 0) stamp(it.updated,"yyyy-MM-dd HH:mm") else "—" }
    )
    val delta = if (pair) PackageChange(a,b) else null
    SectionCard {
        SelectionContainer {
            Column {
                for ((k,getter) in fields) {
                    val first = a?.let(getter)
                    val second = b?.let(getter)
                    val same = first == second || !pair
                    if (!same || !compact || k in listOf("包名","版本","安装包大小")) {
                        Fact(k,if (same) getter(record) else "$first\n→ $second",if (same) c.onSurface else c.primary)
                    }
                }
                if (delta != null && delta.sizeDelta != 0L) Fact("大小变化",formatDelta(delta.sizeDelta),c.primary)
            }
        }
    }
    if (listOfNotNull(a,b).any { !it.metadataKnown || it.partial })
        InfoText("采集信息不全，缺失的权限、组件或分片不计作移除。",ink = warm)
    val items = listOf<Pair<String,(AppRecord) -> List<String>>>(
        "声明权限" to { it.permissions }, "已授权权限" to { it.grants }, "签名 SHA-256" to { it.signatures },
        "应用组件" to { it.components }, "安装包分片" to { app -> app.parts.map {
            it.name + " · " + bytes(it.size) + if (it.digest.isBlank()) "" else "\n" + it.digest
        } }
    )
    for ((key,get) in items) {
        val known = when(key) {
            "已授权权限" -> delta?.comparableDevice == true && delta.comparableMetadata
            "安装包分片" -> delta?.partsKnown == true
            else -> delta?.comparableMetadata == true
        }
        val compare = pair && known
        fun values(app: AppRecord?,other: AppRecord?): List<String> {
            if (app == null) return emptyList()
            if (!compare || key != "安装包分片") return get(app)
            // Compare only like-for-like values. A missing hash is not a different APK.
            val otherParts = other?.parts.orEmpty().associateBy { it.name }
            return app.parts.map { part ->
                val hash = if (otherParts[part.name]?.digest.isNullOrBlank()) "" else part.digest
                part.name + " · " + bytes(part.size) + if (hash.isBlank()) "" else "\n$hash"
            }
        }
        val first = remember(a,b,key,compare) { values(a,b) }
        val second = remember(a,b,key,compare) { values(b,a) }
        val added = remember(first,second,compare) { if (compare) second - first.toSet() else emptyList() }
        val removed = remember(first,second,compare) { if (compare) first - second.toSet() else emptyList() }
        val unchanged = remember(first,second,compare) {
            if (compare) first.intersect(second.toSet()).toList()
            else if (pair) first.map { "A · $it" } + second.map { "B · $it" }
            else get(record)
        }
        var more by remember(a?.id,b?.id,key) { mutableStateOf(false) }
        var limit by remember(a?.id,b?.id,key) { mutableIntStateOf(50) }
        val all = added.size + removed.size + unchanged.size
        Gap(6)
        Tile(key, if (compare) "新增 ${added.size}  ·  移除 ${removed.size}  ·  相同 ${unchanged.size}"
            else if (pair) "无法直接比较 · 已知 $all 项" else "$all 项",
            trailing = { Symbol(if (more) R.drawable.ic_keyboard_arrow_up else R.drawable.ic_keyboard_arrow_down) }) {
            more = !more
        }
        AnimatedVisibility(more) {
            SectionCard(bg = c.surfaceContainerLow) {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in 0 until minOf(limit,all)) {
                            val (line,ink) = when {
                                i < added.size -> "+ ${added[i]}" to addition
                                i < added.size + removed.size -> "− ${removed[i-added.size]}" to c.error
                                else -> unchanged[i-added.size-removed.size] to c.onSurfaceVariant
                            }
                            Text(line,style = type.bodySmall,fontFamily = mono,color = ink)
                        }
                        if (all == 0) Text("无记录",color = c.onSurfaceVariant)
                    }
                }
                if (limit < all) TextButton({limit += 100}) { Text("继续显示 · 还剩 ${all-limit} 项") }
            }
        }
    }
    if (pair && (a.updated == 0L || b.updated == 0L)) InfoText("未安装的 APK 没有安装来源、系统授权状态和安装时间。")
}
private fun formatDelta(delta: Long) = if (delta > 0) "+${bytes(delta)}" else bytes(delta)

@Composable
fun ChangeView(vm: DiffModel,item: PackageChange) {
    val host = LocalHost.current
    val fromSnapshot = vm.stack.lastOrNull() == Page.SNAPSHOT
    val d = vm.delta
    val a = item.before
    val b = item.after
    val app = item.app
    val leftId = if (fromSnapshot) vm.active?.info?.id.orEmpty() else d?.left?.info?.id.orEmpty()
    val rightId = if (d?.now == true) "" else d?.right?.info?.id.orEmpty()
    val canCompare = a?.retained == true && if (fromSnapshot) vm.apps.any { it.id == a.id }
        else b != null && (b.retained || d?.now == true)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),verticalAlignment = Alignment.CenterVertically) {
            SnapshotAppIcon(app,68.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label,style = type.titleLarge)
                Gap(4)
                if (fromSnapshot) Text(app.versionLabel,style = type.bodySmall,color = c.onSurfaceVariant)
                else Pill(item.change.title,changeColor(item.change))
            }
        }
        if (canCompare) {
            var splits by remember(app.id) { mutableStateOf(false) }
            if (a.parts.size > 1 || (b?.parts?.size ?: 0) > 1) ToggleLine("包括所有分片","按目录对比安装包",splits) { splits = it }
            Gap(8)
            Primary(if (fromSnapshot) "与当前安装包对比" else "对比 APK 内容",R.drawable.ic_difference) {
                vm.compareArchived(a,b ?: a,leftId,if (fromSnapshot) "" else rightId,if (splits) "*" else "base.apk")
            }
        }
        if (a?.retained == true || b?.retained == true) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a?.retained == true) OutlinedButton({
                    host.save(vm.exportSource(Source.app(a,leftId,if (a.parts.size > 1) "*" else "base.apk")))
                }) { Text(if (fromSnapshot) "导出安装包" else "导出 A") }
                if (b?.retained == true) OutlinedButton({
                    host.save(vm.exportSource(Source.app(b,rightId,if (b.parts.size > 1) "*" else "base.apk")))
                }) { Text("导出 B") }
            }
        } else InfoText("此快照仅含应用信息。保留 APK 的快照支持安装包内容对比。")
        Gap(12)
        MetadataBlock(a,b)
        Gap(28)
    }
}
