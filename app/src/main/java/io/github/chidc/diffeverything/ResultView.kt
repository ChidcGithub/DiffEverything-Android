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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale

private fun percent(value: Double) = when {
    value == 1.0 -> "100%"
    value == 0.0 -> "0%"
    value < .001 -> "<0.1%"
    value > .999 -> ">99.9%"
    else -> String.format(Locale.ROOT,"%.1f%%",value * 100)
}
private val countNames = linkedMapOf("files_compared" to "比较项目","files_changed" to "修改项目",
    "files_added" to "新增项目","files_removed" to "移除项目","files_equal" to "相同项目",
    "structured_changes" to "字段变化","lines_added" to "新增行","lines_removed" to "删除行","bytes_differing" to "变化字节",
    "table_rows_added" to "新增数据行","table_rows_removed" to "删除数据行","table_rows_changed" to "修改数据行",
    "table_cells_changed" to "变化单元格","workbook_cells_changed" to "工作簿单元格",
    "tokens_added" to "新增词元","tokens_removed" to "删除词元","tree_added" to "新增节点",
    "tree_removed" to "移除节点","tree_modified" to "修改节点","tree_moved" to "移动节点",
    "notebook_cells_added" to "新增单元","notebook_cells_removed" to "删除单元","notebook_cells_changed" to "变化单元",
    "notebook_cells_moved" to "移动单元","audio_tag_changes" to "音频标签","audio_property_changes" to "音频属性")
private fun verdict(key: String) = when(key) {
    "identical" -> "相同"
    "minimal_changes" -> "极少变化"
    "minor_changes" -> "少量变化"
    "different" -> "有差异"
    "mostly_different" -> "大部分不同"
    "completely_different" -> "几乎完全不同"
    "unsupported" -> "不支持此格式"
    else -> ""
}
@Composable
private fun ResultHero(res: ResultData) {
    val entry = res.entry
    val report = res.report
    val fg = stateColor(entry)
    val bg = when {
        entry.uncertain -> warmBg
        entry.status in listOf("equal","done","synced") -> c.tertiaryContainer
        entry.status in listOf("conflict","error") -> c.errorContainer
        else -> c.primaryContainer
    }
    val ratio = report?.optDouble("difference_ratio")?.takeIf { it.isFinite() && it in 0.0..1.0 }
    var visible by remember(entry.id) { mutableStateOf(false) }
    LaunchedEffect(entry.id) { visible = true }
    val display = if (entry.uncertain || entry.verdict.isEmpty()) entry.state else verdict(entry.verdict).ifBlank { entry.state }
    val labels = listOf(entry.left,entry.right).mapIndexed { i, name ->
        val app = if (i == 0) res.leftApp else res.rightApp
        if (app == null) name else "$name  ·  ${app.version.ifBlank { app.code.toString() }}"
    }
    SectionCard(bg = bg) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(display,style = type.headlineSmall,maxLines = 2)
                Gap(5)
                val summary = res.summary
                val meta = buildList {
                    if (res.hasApps) add("APK")
                    else report?.optJSONObject("left")?.optString("kind")?.uppercase()?.takeIf { it.isNotBlank() }?.let { add(it) }
                    if (summary != null) {
                        val count = summary.optInt("files_compared")
                        if (count > 1) add("$count 项")
                        val fields = summary.optInt("structured_changes")
                        if (fields > 0) add("$fields 处变化")
                    }
                    add(if (entry.elapsed < 1000) "${entry.elapsed} ms" else "%.2f 秒".format(entry.elapsed / 1000.0))
                }
                Text(meta.joinToString("  ·  "),style = type.bodySmall,color = c.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            if (ratio != null && !entry.uncertain && entry.status != "equal") {
                val pct by animateFloatAsState(if (visible) ratio.toFloat() else 0f,if (LocalMotion.current) tween(700) else snap(),label = "ratio")
                Box(Modifier.size(80.dp),contentAlignment = Alignment.Center) {
                    CircularWavyProgressIndicator({pct},Modifier.fillMaxSize(),color = fg,trackColor = fg.copy(alpha = .16f),
                        waveSpeed = 0.dp,amplitude = { .65f })
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(percent(ratio),style = type.titleSmall,color = fg)
                        Text("差异",style = type.labelSmall,color = fg)
                    }
                }
            } else Flower(when {
                entry.uncertain -> R.drawable.ic_info
                entry.status in listOf("equal","done","synced") -> R.drawable.ic_check
                else -> taskIcon(entry.task)
            }, fg,if (isDark) c.surface else Color.White,MaterialShapes.Cookie9Sided,70.dp)
        }
        if (entry.right.isNotBlank()) {
            Gap(14)
            for (i in 0..1) {
                val source = report?.optJSONObject(if (i == 0) "left" else "right")
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape,color = panel,modifier = Modifier.size(23.dp)) {
                        Box(contentAlignment = Alignment.Center) { Text(if (i==0) "A" else "B",style = type.labelSmall,color = fg) }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(labels[i],style = type.bodyMedium,modifier = Modifier.weight(1f),maxLines = 1,overflow = TextOverflow.Ellipsis)
                    if (source != null && source.optString("kind") !in listOf("directory","git_history")) {
                        Text(bytes(source.optLong("size")),style = type.bodySmall,color = c.onSurfaceVariant)
                    }
                }
            }
        }
    }
    when(entry.completeness) {
        "truncated" -> InfoText("本次只比较了部分输入。受限制的内容未计入结果，无法确认整体一致。",icon = R.drawable.ic_warning,ink = warm)
        "detail_truncated" -> InfoText("已完成内容比较，部分明细受显示上限限制。",ink = warm)
    }
}

@Composable
private fun StatsView(res: ResultData) {
    val vm = LocalModel.current
    val report = res.report
    val summary = res.summary
    if (summary != null) {
        GroupTitle("比较统计")
        SectionCard {
            countNames.forEach { (key,title) -> summary.optLong(key).takeIf { it > 0 }?.let { Fact(title,it.toString()) } }
            report?.optLong("expanded_bytes")?.takeIf { it > 0 }?.let { Fact("已展开",bytes(it)) }
            report?.optLong("elapsed_ms")?.let { Fact("引擎耗时","$it ms") }
            Fact("比较时间",stamp(res.entry.created,"yyyy-MM-dd HH:mm:ss"))
        }
    }
    if (res.warnings.isNotEmpty()) {
        GroupTitle("引擎提示 · ${res.warnings.size}")
        SectionCard(bg = warmBg) {
            for (line in res.warnings.take(40)) InfoText(line,ink = warm)
            if (res.warnings.size > 40) Text("更多提示请查看原始报告。")
        }
    }
    Gap()
    if (res.recipe != null) Tile("重新载入会话","保留比较参数，重新读取两侧输入",R.drawable.ic_replay) { vm.restore(res.recipe) }
    Gap(6)
    Tile("删除本条记录",icon = R.drawable.ic_delete,fg = c.error) { vm.remove(res.entry) }
}

@Composable
private fun LineRow(row: ReportRow, compact: Boolean = false) {
    val color = when(row.tag) { "delete" -> c.error; "insert" -> addition; "modified","moved" -> c.primary; else -> c.onSurfaceVariant }
    val bg = if (row.tag == "equal") panel else tone(color)
    val tag = when(row.tag) { "delete" -> "−";"insert" -> "+";"modified" -> "~";"moved" -> "↔";else -> " " }
    val data = remember(row,color) {
        val spans = row.data?.objects("spans").orEmpty()
        buildAnnotatedString {
            val value = row.new ?: row.old ?: ""
            if (spans.isEmpty() || value.length > 16000) append(value)
            else for (s in spans) {
                val text = s.optString("text")
                if (s.optBoolean("changed")) withStyle(SpanStyle(background = color.copy(alpha = .18f),fontWeight = FontWeight.Bold)) { append(text) }
                else append(text)
            }
            if (row.ending.isNotEmpty()) withStyle(SpanStyle(background = color.copy(alpha = .12f),
                fontWeight = FontWeight.Bold,fontSize = 10.sp)) { append("  ${row.ending} ") }
        }
    }
    Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = if (compact) 5.dp else 10.dp,vertical = 5.dp),verticalAlignment = Alignment.Top) {
        if (row.key.isNotBlank()) Text(row.key,Modifier.widthIn(min = if (compact) 17.dp else 26.dp).padding(end = 3.dp),
            fontFamily = mono,style = type.bodySmall,color = c.onSurfaceVariant)
        if (!compact || row.key.isBlank()) Text(tag,Modifier.width(20.dp),fontFamily = mono,style = type.bodyMedium,color = color,fontWeight = FontWeight.Bold)
        SelectionContainer { Text(data,fontFamily = mono,style = if (compact) type.bodySmall else type.bodyMedium,color = color) }
    }
}

@Composable private fun ParallelLine(pair: DisplayRow) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (line in listOf(pair.left,pair.right)) {
            val color = when (line?.tag) { "delete" -> tone(c.error); "insert" -> tone(addition); "equal" -> panel; else -> c.surfaceContainerLow }
            Box(Modifier.weight(1f).fillMaxHeight().background(color)) {
                if (line != null) LineRow(line,true)
            }
        }
    }
}

@Composable
private fun DataRow(row: ReportRow, split: Boolean) {
    val flat = row.old != null && row.old == row.new
    val fields = listOfNotNull(row.old?.let { false to it },row.new?.takeUnless { flat }?.let { true to it })
    Surface(shape = listShape,color = panel, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            SelectionContainer {
                Text(row.key,fontFamily = mono,style = type.labelLarge,color = if (row.tag=="breaking") c.error else c.onSurfaceVariant)
            }
            Gap(8)
            @Composable fun cell(isNew: Boolean, value: String, modifier: Modifier) {
                val color = if (flat) c.onSurface else if (isNew) addition else c.error
                Row(modifier.clip(RoundedCornerShape(11.dp)).background(tone(color)).padding(9.dp)) {
                    if (!flat) Text(if (isNew) "+ " else "− ",color = color,style = type.bodyMedium,fontFamily = mono)
                    SelectionContainer { Text(value.ifEmpty { "空字符串" },color = color,fontFamily = mono,style = type.bodyMedium) }
                }
            }
            if (split && fields.size == 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for ((isNew,value) in fields) cell(isNew,value, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((isNew,value) in fields) cell(isNew,value,Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun DiffRow(row: ReportRow, split: Boolean, folded: Boolean, canFold: Boolean, toggle: () -> Unit) {
    when(row.kind) {
        RowKind.FIELD -> DataRow(row,split)
        RowKind.LINE -> LineRow(row)
        RowKind.HUNK -> Text(row.key,Modifier.fillMaxWidth().padding(vertical = 10.dp,horizontal = 6.dp),style = type.labelMedium,fontFamily = mono,color = c.primary)
        RowKind.NOTE -> InfoText(row.key)
        RowKind.WAVEFORM -> WaveformCard(row.key,requireNotNull(row.data))
        RowKind.NODE -> {
            val color = when (row.tag) { "added" -> addition;"removed" -> c.error;"equal" -> c.onSurfaceVariant;else -> c.primary }
            val label = when(row.tag) { "added" -> "新增";"removed" -> "移除";"equal" -> "相同";"unsupported" -> "未支持";else -> "变更" }
            Tile(row.key, (row.old ?: "") + (row.new?.let { " · 原名 $it" } ?: ""),
                modifier = Modifier.padding(vertical = 4.dp),fg = color,
                leading = { Pill(label,color) },trailing = {
                    if (canFold) Symbol(if (folded) R.drawable.ic_keyboard_arrow_down else R.drawable.ic_keyboard_arrow_up)
                },onClick = toggle)
        }
    }
}
@Composable
private fun VisualArtifacts(res: ResultData) {
    val vm = LocalModel.current
    val folder = res.directory
    if (res.entry.task == Task.IMAGE && File(folder,"heatmap.png").isFile) {
        var mode by rememberSaveable(res.entry.id) { mutableIntStateOf(0) }
        SectionCard {
            Segment(listOf("热力图","并排预览"),mode) { mode = it }
            Gap(12)
            val file = File(folder,if (mode == 0) "heatmap.png" else "comparison.png")
            key(file) {
                Thumb(file,Modifier.fillMaxWidth().heightIn(max = 290.dp).clickable { vm.viewFile(file) })
            }
            InfoText(if (mode == 0) "红色表示像素变化，蓝框标出范围。点按图片可放大。" else "左侧为 A，右侧为 B。")
        }
        Gap(8)
    }
    if (res.entry.task == Task.VISUAL) {
        val folderPdf = File(folder,"pages")
        val pages = remember(res) { File(folderPdf,"heatmaps").listFiles().orEmpty().filter {
            it.extension == "png" }.sortedBy { it.nameWithoutExtension.substringAfterLast('-').toIntOrNull() ?: 0 } }
        if (pages.isEmpty()) InfoText("未生成图像，请在概览中检查引擎提示。",ink = warm)
        else {
            var selected by rememberSaveable(res.entry.id) { mutableIntStateOf(0) }
            var mode by rememberSaveable(res.entry.id) { mutableIntStateOf(0) }
            SectionCard {
                Segment(listOf("叠加","热力图","并排"), mode) { mode = it }
                val file = File(folderPdf, listOf("overlays","heatmaps","side-by-side")[mode] + "/" + pages[selected].name)
                Gap(12)
                key(file) { Thumb(file, Modifier.fillMaxWidth().heightIn(max = 320.dp).clickable { vm.viewFile(file) }) }
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween,verticalAlignment = Alignment.CenterVertically) {
                    IconAction(R.drawable.ic_chevron_left,"上一页", enabled = selected > 0) { selected-- }
                    Text("${selected+1} / ${pages.size}",style = type.bodyMedium)
                    IconAction(R.drawable.ic_chevron_right,"下一页",enabled = selected < pages.lastIndex) { selected++ }
                }
            }
            Gap(10)
        }
    }
}

@Composable
private fun ToolOutput(vm: DiffModel,res: ResultData) {
    val dir = res.directory
    val entry = res.entry
    val files = remember(res) { res.artifacts.filter { it.name != "session.json" && it.length() > 0 } }
    if (entry.task == Task.SYNC) {
        val actions = remember(res) { res.sync?.actions ?: runCatching {
            JSONObject(File(dir,"plan.json").readText()).objects("actions").map {
                SyncAction(it.getString("relative"), it.getString("action") == "copy")
            }
        }.getOrDefault(emptyList()) }
        if (res.sync != null) {
            Text("${res.sync.src.name} → ${res.sync.dst.name}",style = type.titleMedium)
            Gap(12)
            Primary("核对并执行同步",R.drawable.ic_sync) { vm.sync(res) }
            InfoText("尚未写入。执行前会重新核对文件，并备份将被替换或删除的内容。")
        } else if (entry.status == "plan") InfoText("这是一份历史计划。请重新载入会话生成新计划，再确认同步。")
        if (actions.isNotEmpty()) {
            var limit by remember(res) { mutableIntStateOf(80) }
            GroupTitle("复制 ${actions.count { it.copy }} · 删除 ${actions.count { !it.copy }}")
            SectionCard {
                actions.take(limit).forEach { item ->
                    Text((if (item.copy) "+  " else "−  ") + item.relative, color = if (item.copy) addition else c.error,
                        style = type.bodyMedium,fontFamily = mono,modifier = Modifier.padding(vertical = 4.dp))
                }
                if (limit < actions.size) TextButton({ limit += 100 }) { Text("继续显示") }
            }
        }
    }
    if (entry.status == "conflict") InfoText("检测到合并冲突。请打开合并结果，检查冲突标记后再使用。",ink = c.error)
    val preview = if (entry.task == Task.MERGE) File(dir,"merged.txt") else File(dir,"result.txt")
    if (preview.isFile && preview.length() > 0) {
        val snippet = remember(preview) { preview.page(0,8192).first.replace(dir.path, "").replace(Regex("/data/[^\\s]+/output"), "结果目录") }
        SectionCard { SelectionContainer { Text(snippet,fontFamily = mono,style = type.bodySmall) } }
    }
    GroupTitle("输出文件")
    files.forEachIndexed { i,f -> OutputTile(f,i,files.size) }
    Gap(10)
    StatsView(res)
}

@Composable
fun ResultView(vm: DiffModel,res: ResultData) {
    val opts = res.recipe?.options ?: Options()
    val tabItems = buildList {
        add("详情")
        if (res.hasApps) add("应用信息")
        add("概览")
        add("文件")
    }
    var tab by rememberSaveable(res.entry.id) { mutableIntStateOf(when {
        opts["output"] == "summary" -> tabItems.indexOf("概览")
        res.hasApps -> 1
        else -> 0
    }) }
    var query by rememberSaveable(res.entry.id) { mutableStateOf("") }
    var typeFilter by rememberSaveable(res.entry.id) { mutableStateOf(if (opts["output"] == "names") "paths" else "all") }
    var showSearch by rememberSaveable(res.entry.id) { mutableStateOf(false) }
    var split by rememberSaveable(res.entry.id) { mutableStateOf(false) }
    var quiet by rememberSaveable(res.entry.id) { mutableStateOf(opts["output"] == "quiet") }
    val folded = remember(res.entry.id) { mutableStateListOf<Int>() }
    val rows by produceState<List<ReportRow>?>(null,res.entry.id) {
        value = withContext(Dispatchers.Default) {
            res.report?.let { runCatching { ReportRows().collect(it) }.getOrNull() }.orEmpty()
        }
    }
    val source = rows.orEmpty()
    val collapse = folded.toSet()
    val projection by produceState(ReportProjection(),source,query,typeFilter,collapse,split) {
        value = withContext(Dispatchers.Default) { projectReport(source,query,typeFilter,collapse,split) }
    }
    val groups = projection.groups
    val display = projection.display
    val stops = projection.stops
    val hasPaths = projection.hasPaths
    val canSplit = projection.canSplit
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isReport = res.entry.task in setOf(Task.DIFF,Task.IMAGE,Task.OCR,Task.VISUAL,Task.GIT)
    val files = remember(res) { res.artifacts.filter { it.length() > 0 } }
    val title = tabItems.getOrNull(tab) ?: tabItems[0]
    val top by remember { derivedStateOf { list.firstVisibleItemIndex > 1 } }
    val jumping = title == "详情" && !quiet && stops.size > 1
    var stop by rememberSaveable(res.entry.id,query,typeFilter,split,tab) { mutableIntStateOf(-1) }
    LaunchedEffect(collapse) { if (collapse.isNotEmpty()) stop = -1 }
    fun jump(step: Int) {
        if (stops.isEmpty()) return
        stop = if (stop < 0) { if (step > 0) 0 else stops.lastIndex } else (stop + step + stops.size) % stops.size
        val index = stops[stop] + 2
        scope.launch {
            if (vm.motion) list.animateScrollToItem(index) else list.scrollToItem(index)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth >= 580.dp && maxHeight in 238.dp..520.dp
        // Keep both arrows in the same place while the page scrolls and the counter changes.
        val showExtra = !jumping || (if (side) maxHeight >= 248.dp else maxWidth >= 265.dp)
        val counterWidth = if (side) 48.dp else (stops.size.toString().length * 16 + 18).dp
            .coerceIn(44.dp, (maxWidth - (if (showExtra) 222.dp else 174.dp)).coerceIn(44.dp,112.dp))
        LazyColumn(Modifier.fillMaxSize(), state = list,contentPadding = PaddingValues(start = 16.dp,
            end = if (side) 92.dp else 16.dp,top = 8.dp,bottom = if (side) 24.dp else 106.dp)) {
            item {
                ResultHero(res)
                Gap(12)
                if (isReport && !quiet) {
                    Segment(tabItems,tab) { tab = it }
                    Gap(12)
                }
                if (quiet) TextButton({ quiet = false }) { Text("展开结果") }
            }
            if (!quiet && isReport) when(title) {
                "概览" -> item { StatsView(res) }
                "应用信息" -> item { MetadataBlock(res.leftApp,res.rightApp,true) }
                "文件" -> itemsIndexed(files) { i,f -> OutputTile(f,i,files.size,f.relativeTo(res.directory).invariantSeparatorsPath) }
                else -> {
                    item {
                        VisualArtifacts(res)
                        if (res.warnings.isNotEmpty()) {
                            TextButton({ tab = tabItems.indexOf("概览") }) {
                                Symbol(R.drawable.ic_info,size = 16.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("查看 ${res.warnings.size} 条引擎提示")
                            }
                        }
                        if (rows == null) LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        else if (source.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                                Text(if (typeFilter == "all" && query.isBlank()) "差异明细" else "筛选结果 · ${projection.matches}",
                                    style = type.titleMedium,modifier = Modifier.weight(1f))
                                if (canSplit) IconAction(if (split) R.drawable.ic_view_agenda else R.drawable.ic_view_column,
                                    "切换并排显示",split) { split = !split }
                                IconAction(if (showSearch) R.drawable.ic_close else R.drawable.ic_search,"搜索与过滤",showSearch) {
                                    if (showSearch) { query = ""; typeFilter = "all" }
                                    showSearch = !showSearch
                                }
                            }
                            AnimatedVisibility(showSearch || typeFilter != "all") {
                                Column {
                                    FindBar(query,"查找路径或内容") { query = it }
                                    val filters = listOf("all" to "全部","change" to "仅变化","insert" to "新增","delete" to "移除") +
                                        if (hasPaths) listOf("paths" to "仅路径") else emptyList()
                                    Choices(filters,typeFilter,Modifier.padding(vertical = 5.dp)) { typeFilter = it }
                                }
                            }
                            if (display.isEmpty()) InfoText("没有符合筛选条件的明细")
                            if (split && display.isNotEmpty()) Row(Modifier.padding(bottom = 5.dp)) {
                                Text("A  基准",Modifier.weight(1f),color = c.error,style = type.labelMedium)
                                Text("B  对比",Modifier.weight(1f),color = addition,style = type.labelMedium)
                            }
                        } else {
                            InfoText(if (res.entry.status == "equal" && !res.entry.uncertain) "在选定的比较规则下没有差异。"
                            else "明细可在原始文本报告中查看。")
                        }
                    }
                    itemsIndexed(display,contentType = { _,item -> item.main.kind }) { index,item ->
                        val row = item.main
                        val marked = stops.getOrNull(stop) == index
                        val line = if (marked) Modifier.border(2.dp,c.primary,RoundedCornerShape(5.dp)) else Modifier
                        Box(line.fillMaxWidth()) {
                            if (item.paired) ParallelLine(item)
                            else DiffRow(row,split,row.group in folded,row.group in groups) {
                                if (!folded.remove(row.group)) folded.add(row.group)
                            }
                        }
                    }
                    item {
                        Gap()
                        val textFile = File(res.directory,"report.txt")
                        if (textFile.exists()) Tile("原始文本报告","打开引擎生成的所有可见明细",R.drawable.ic_terminal) { vm.viewFile(textFile) }
                    }
                }
            } else if (!quiet) item { ToolOutput(vm,res) }
        }
        val actions: @Composable () -> Unit = {
            if (jumping) {
                IconAction(R.drawable.ic_arrow_upward,"上一处变化") { jump(-1) }
                Box(Modifier.height(if (side) 30.dp else 48.dp).width(counterWidth),
                    contentAlignment = Alignment.Center) {
                    Text(if (stop !in stops.indices) "${stops.size} 处" else "${stop + 1}/${stops.size}",
                        style = type.labelMedium,textAlign = TextAlign.Center,
                        maxLines = if (side) 2 else 1,overflow = TextOverflow.Ellipsis)
                }
                IconAction(R.drawable.ic_arrow_downward,"下一处变化") { jump(1) }
            }
            res.recipe?.takeUnless { it.task == Task.BENCH || jumping }?.let { session ->
                IconAction(R.drawable.ic_replay,"载入会话") { vm.restore(session) }
            }
            if (showExtra && !top && res.recipe?.task == Task.DIFF && !opts.full && !opts.hash) {
                IconAction(R.drawable.ic_frame_inspect,"完整对比") {
                    val full = res.recipe.copy(options = opts.set("detail","full"))
                    vm.restore(full)
                    vm.runCompare()
                }
            } else if (showExtra && (top || jumping)) {
                IconAction(R.drawable.ic_vertical_align_top,"回到顶部",enabled = top) {
                    scope.launch { if (vm.motion) list.animateScrollToItem(0) else list.scrollToItem(0) }
                }
            }
            IconAction(R.drawable.ic_download,"保存与分享") { vm.exportChange = false;vm.overlay = Overlay.EXPORT }
            if (!jumping) IconAction(R.drawable.ic_add,"新对比") { vm.restore(Recipe(options = vm.savedOptions));vm.quick = Quick.APPS }
        }
        if (side) VerticalFloatingToolbar(expanded = true,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors()) { actions() }
        else HorizontalFloatingToolbar(expanded = true,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors()) { actions() }
    }
}
