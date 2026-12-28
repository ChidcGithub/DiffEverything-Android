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
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipOutputStream

@Composable
fun Modals(vm: DiffModel) {
    when(vm.overlay) {
        Overlay.SOURCE -> SelectSource(vm)
        Overlay.CAPTURE -> CaptureSheet(vm)
        Overlay.SELECT_SNAPSHOT -> SelectSnapshot(vm)
        Overlay.ARCHIVED -> vm.archived?.let { ArchivePicker(vm,it) }
        Overlay.APP_MENU -> vm.menuApp?.let { AppMenu(vm,it) }
        Overlay.VERSIONS -> vm.menuApp?.let { VersionPicker(vm,it) }
        Overlay.EXAMPLE -> ExampleMenu(vm)
        Overlay.EXPORT -> ExportView(vm)
        else -> Unit
    }
}
private fun title(f: File) = when(f.name) {
    "report.json" -> "JSON 报告"
    "report.html" -> "HTML 报告"
    "report.md" -> "Markdown"
    "report.diff" -> "统一差异"
    "report.txt" -> "纯文本报告"
    "report.ansi" -> "彩色 ANSI"
    "paths.txt" -> "仅变化路径"
    "summary.json" -> "摘要 JSON"
    "desktop-session.json" -> "桌面会话参数"
    "session.json" -> "移动端会话"
    "plan.json" -> "同步清单"
    "backup.zip" -> "同步前备份"
    "result.txt" -> "执行日志"
    "result.zip" -> "输出文件夹"
    "merged.txt" -> "合并文件"
    "patched.bin" -> "还原文件"
    "result.patch" -> "补丁文件"
    "report.pdf" -> "PDF 报告"
    "report-overlay.pdf" -> "PDF 叠加图"
    "report-vector.pdf" -> "矢量 PDF"
    "heatmap.png" -> "热力图"
    "comparison.png" -> "并排图片"
    else -> f.name
}
private fun fileIcon(name: String): Int = when(name.substringAfterLast('.')) {
    "json","diff" -> R.drawable.ic_data_object
    "html" -> R.drawable.ic_language
    "pdf" -> R.drawable.ic_picture_as_pdf
    "zip" -> R.drawable.ic_folder_zip
    "png" -> R.drawable.ic_image
    else -> R.drawable.ic_description
}

@Composable
fun OutputTile(file: File, index: Int = 0,count: Int = 1, subtitle: String? = null) {
    val vm = LocalModel.current
    val host = LocalHost.current
    Tile(title(file), (subtitle ?: file.name) + "  ·  " + bytes(file.length()), fileIcon(file.name),index,count,
        trailing = {
            Row {
                IconAction(R.drawable.ic_share,"分享 ${file.name}") { host.share(file) }
                IconAction(R.drawable.ic_download,"保存 ${file.name}") { host.save(file) }
            }
        }) {
        vm.overlay = Overlay.NONE
        if (file.extension in listOf("png","pdf","txt","diff","json","html","md","ansi")) vm.viewFile(file)
        else host.save(file)
    }
}
@Composable
private fun SaveItem(title: String, subtitle: String, icon: Int, req: () -> WriteRequest) {
    val host = LocalHost.current
    Tile(title,subtitle, icon, trailing = {
        Row {
            IconAction(R.drawable.ic_share,"分享$title") { host.share(req()) }
            IconAction(R.drawable.ic_download,"保存$title") { host.save(req()) }
        }
    }) { host.save(req()) }
}
@Composable
fun ExportView(vm: DiffModel) {
    val result = vm.result
    val snapshot = vm.active
    val delta = vm.delta
    val forSnapshot = vm.page == Page.SNAPSHOT || vm.page == Page.SNAPSHOTS
    val label = when {
        vm.page == Page.DELTA -> "导出快照对比"
        forSnapshot -> "导出快照"
        else -> "保存与分享"
    }
    DialogSheet(label,{ vm.overlay = Overlay.NONE }) {
        if (forSnapshot && snapshot != null) {
            val base = cleanLeaf(snapshot.info.name,"snapshot")
            InfoText("快照包含应用清单、版本和权限信息。导出到外部或分享前，请确认接收方。",icon = R.drawable.ic_lock)
            SaveItem("快照清单","JSON · 不含 APK",R.drawable.ic_data_object) {
                WriteRequest("$base.json","application/json") { stream,p -> vm.packages.export(snapshot,stream,false,p) }
            }
            if (snapshot.info.retained > 0) {
                Gap(6)
                SaveItem("完整归档","ZIP · 含 ${snapshot.info.retained} 个应用的安装包",R.drawable.ic_folder_zip) {
                    WriteRequest("$base.zip","application/zip") { stream,p -> vm.packages.export(snapshot,stream,true,p) }
                }
            }
        } else if (vm.page == Page.DELTA && delta != null) {
            InfoText("报告包含有变化的应用、权限与签名信息。")
            SaveItem("Markdown 报告","适合直接阅读",R.drawable.ic_description) {
                WriteRequest("app-changes.md","text/markdown") { out,_ -> out.write(delta.markdown().toByteArray()) }
            }
            Gap(6)
            SaveItem("JSON 报告","保留前后元数据",R.drawable.ic_data_object) {
                WriteRequest("app-changes.json","application/json") { out,_ -> out.write(delta.encode().toString(2).toByteArray()) }
            }
        } else if (result != null) {
            val files = remember(result) { result.artifacts.filter { it.length() > 0 || it.name !in listOf("paths.txt","result.txt") } }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    SaveItem("打包所有结果","ZIP · 含会话、输入文本和所有输出",R.drawable.ic_folder_zip) {
                        WriteRequest("DiffEverything-${stamp(result.entry.created,"yyyyMMdd-HHmm")}.zip","application/zip") { stream,p ->
                            ZipOutputStream(stream.buffered()).use { out ->
                                result.directory.walk().filter { it.isFile && !it.name.startsWith('.') }.forEach { f ->
                                    out.file(f,f.relativeTo(result.directory).invariantSeparatorsPath) { p("正在打包 ${f.name}",null) }
                                }
                            }
                        }
                    }
                    if (result.canTransfer) {
                        Gap(6)
                        val host = LocalHost.current
                        Tile("转到电脑继续对比","ZIP · 重新读取两份输入并附桌面会话",R.drawable.ic_install_desktop) {
                            vm.ask = Ask("打包两份输入？",
                                "将重新读取 A、B 和指定的映射文件。文件夹会包含子目录和隐藏文件。若安装包或文件已更新，导出的是当前内容。请只在可信设备上解压。","选择保存位置") {
                                host.save(desktopBundle(result,vm.docs,vm.packages,host.cacheDir))
                            }
                        }
                    }
                    InfoText("点按文件可查看文本与图片，使用右侧按钮单独分享或保存。")
                }
                items(files) { file -> OutputTile(file,subtitle = file.relativeTo(result.directory).invariantSeparatorsPath) }
            }
        }
    }
}

internal fun renderReportPage(file: File,index: Int): Pair<Bitmap,Int> {
    return PdfRenderer(ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
        pdf.openPage(index).use { page ->
            val side = if (Runtime.getRuntime().maxMemory() < 200L*1024*1024) 1520 else 2150
            val ratio = side.toFloat() / maxOf(page.width,page.height).coerceAtLeast(1)
            val bitmap = createBitmap((page.width*ratio).toInt().coerceAtLeast(1),(page.height*ratio).toInt().coerceAtLeast(1))
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap to pdf.pageCount
        }
    }
}

@Composable
fun FileView(file: File) {
    if (file.extension in setOf("png","pdf")) {
        val pdf = file.extension == "pdf"
        var index by rememberSaveable(file.path) { mutableIntStateOf(0) }
        var count by rememberSaveable(file.path) { mutableIntStateOf(1) }
        var scale by remember(file,index) { mutableFloatStateOf(1f) }
        var x by remember(file,index) { mutableFloatStateOf(0f) }
        var y by remember(file,index) { mutableFloatStateOf(0f) }
        fun reset() { scale = 1f; x = 0f; y = 0f }
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().clip(listShape).background(c.surfaceContainer)
                .pointerInput(file,index) {
                    detectTapGestures(onDoubleTap = { point ->
                        if (scale > 1f) reset()
                        else {
                            scale = 2.5f
                            x = (size.width / 2f - point.x) * (scale - 1)
                            y = (size.height / 2f - point.y) * (scale - 1)
                        }
                    })
                }
                .pointerInput(file,index) {
                    detectTransformGestures { focus,pan,zoom,_ ->
                        val previous = scale
                        scale = (scale * zoom).coerceIn(1f,8f)
                        val factor = scale / previous
                        val maxX = (scale - 1) * size.width / 2
                        val maxY = (scale - 1) * size.height / 2
                        x = (x * factor + pan.x + (size.width / 2f - focus.x) * (factor - 1)).coerceIn(-maxX,maxX)
                        y = (y * factor + pan.y + (size.height / 2f - focus.y) * (factor - 1)).coerceIn(-maxY,maxY)
                    }
                },contentAlignment = Alignment.Center) {
                val zoom = Modifier.fillMaxSize().graphicsLayer { scaleX = scale;scaleY = scale;translationX = x;translationY = y }
                if (!pdf) Thumb(file,zoom,2500)
                else key(index) {
                    val page by produceState<Result<Pair<Bitmap,Int>>?>(null,file,index) {
                        value = withContext(Dispatchers.IO) { runCatching { renderReportPage(file,index) } }
                    }
                    val rendered = page?.getOrNull()
                    if (rendered != null) {
                        SideEffect { count = rendered.second }
                        Image(rendered.first.asImageBitmap(),"报告第 ${index+1} 页",zoom,contentScale = ContentScale.Fit)
                    } else if (page?.isFailure == true) InfoText("无法预览此页，可通过右上角保存后查看。")
                    else LoadingIndicator()
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pdf && count > 1) {
                    IconAction(R.drawable.ic_chevron_left,"上一页",enabled = index > 0) { index-- }
                    Text("${index+1} / $count",style = type.labelLarge)
                    IconAction(R.drawable.ic_chevron_right,"下一页",enabled = index+1 < count) { index++ }
                }
                val hint = if (count > 1) "" else "双击或双指缩放 · "
                Text("$hint${(scale * 100).toInt()}%",Modifier.weight(1f),style = type.bodySmall,color = c.onSurfaceVariant)
                TextButton({ reset() }) { Text("复位") }
            }
        }
    } else {
        var query by rememberSaveable(file.path) { mutableStateOf("") }
        var wrap by rememberSaveable(file.path) { mutableStateOf(true) }
        val normal = remember(file) { mutableStateListOf(PageCursor()) }
        val filtered = remember(file,query) { mutableStateListOf(PageCursor()) }
        val search = query.isNotBlank()
        val pages = if (search) filtered else normal
        val offset = pages.last()
        val piece by produceState<TextPage?>(null,file,offset,query) {
            value = null
            if (search && offset.offset == 0L) delay(160)
            value = withContext(Dispatchers.IO) {
                file.nextTextPage(offset,query) { ensureActive() }
            }
        }
        val lines = piece?.lines.orEmpty()
        val list = rememberLazyListState()
        val scroll = rememberScrollState()
        LaunchedEffect(offset,query) { list.scrollToItem(0) }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FindBar(query,"查找整个文件",Modifier.weight(1f)) { query = it.take(4096) }
                IconAction(R.drawable.ic_wrap_text,"自动换行",wrap) { wrap = !wrap }
            }
            Gap()
            if (piece == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            else if (search && lines.isEmpty()) InfoText(if (pages.size > 1) "没有更多匹配行" else "没有找到匹配行")
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.horizontalScroll(scroll)),state = list) {
                    items(lines) { line ->
                        val fg = when {
                            line.startsWith("+") -> addition
                            line.startsWith("-") -> c.error
                            line.startsWith("@@") -> c.primary
                            else -> c.onSurface
                        }
                        val mark = c.tertiaryContainer
                        val ink = c.onTertiaryContainer
                        val text = remember(line,query,mark,ink) {
                            buildAnnotatedString {
                                append(line)
                                if (search) {
                                    var i = line.indexOf(query,ignoreCase = true)
                                    while (i >= 0) {
                                        addStyle(SpanStyle(background = mark,color = ink,fontWeight = FontWeight.Bold),i,i + query.length)
                                        i = line.indexOf(query,i+query.length,true)
                                    }
                                }
                            }
                        }
                        Text(text,fontFamily = mono,style = type.bodySmall,color = fg,modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.SpaceBetween) {
                IconAction(R.drawable.ic_chevron_left,"上一页",enabled = pages.size > 1) { pages.removeAt(pages.lastIndex) }
                val info = if (search) "此页 ${lines.size} 行" else "第 ${pages.size} 页"
                Text("$info  ·  ${bytes(piece?.next?.offset ?: offset.offset)} / ${bytes(file.length())}",style = type.labelMedium)
                IconAction(R.drawable.ic_chevron_right,if (search) "继续查找" else "下一页",enabled = piece?.end == false) {
                    piece?.let { pages.add(it.next) }
                }
            }
        }
    }
}
