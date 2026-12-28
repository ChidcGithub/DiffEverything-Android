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
import androidx.compose.ui.text.input.KeyboardType

@Composable
private fun OptionGroup(name: String, description: String, icon: Int, show: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(name) { mutableStateOf(show) }
    val angle by animateFloatAsState(if (expanded) 180f else 0f, movement.fastSpatialSpec(),label = "disclosure")
    Surface(shape = cardShape, color = panel, modifier = Modifier.fillMaxWidth()) {
        Column {
            Tile(name,description,icon,bg = panel,trailing = {
                Symbol(R.drawable.ic_keyboard_arrow_down,modifier = Modifier.graphicsLayer { rotationZ = angle })
            }) { expanded = !expanded }
            AnimatedVisibility(expanded) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp,end = 14.dp,bottom = 16.dp),content = content)
            }
        }
    }
}

@Composable
fun SettingsForm(vm: DiffModel) {
    val host = LocalHost.current
    val r = vm.recipe
    val defaults = vm.stack.lastOrNull() == Page.SETTINGS
    val opts = if (defaults) vm.editingDefaults else r.options
    fun update(change: (Options) -> Options) {
        if (defaults) vm.editingDefaults = change(vm.editingDefaults)
        else vm.recipe = vm.recipe.copy(options = change(vm.recipe.options))
    }
    fun set(key: String,value: String) = update { it.set(key,value) }
    @Composable fun field(key: String, title: String,hint: String? = null,multi: Boolean = false, numeric: Boolean = false) {
        Gap(7)
        EntryField(opts[key],title,hint = hint,multiline = multi,keyboard = if (numeric) KeyboardType.Decimal else KeyboardType.Text) {
            set(key,it)
        }
    }
    @Composable fun switch(key: String,title: String,sub: String? = null) {
        ToggleLine(title,sub,opts.on(key)) { value -> update { it.flag(key,value) } }
    }
    @Composable fun select(key: String,vararg list: Pair<String,String>) {
        Choices(list.toList(),opts[key]) { set(key,it) }
    }
    @Composable fun attach(slot: Slot,name: String,desc: String) {
        if (defaults) return
        val src = vm.source(slot)
        Tile(name,src?.name ?: desc,R.drawable.ic_attach_file,bg = c.surfaceContainerLow,
            trailing = if (src != null) {{ IconAction(R.drawable.ic_close,"移除文件") { vm.recipe = vm.recipe.with(slot,null) } }} else null
        ) { host.pick(slot) }
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f),contentPadding = PaddingValues(start = 18.dp,end = 18.dp,top = 10.dp,bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                SectionCard {
                    Text("比较模式",style = type.titleMedium)
                    Gap(8)
                    val mode = opts["mode"]
                    val names = listOf("text","token","tree","graph")
                    Segment(listOf("自动","词元","语法树","图"),names.indexOf(mode)) { set("mode",names[it]) }
                    Choices(listOf("sha128" to "SHA-128","sha256" to "SHA-256"),mode) {
                        set("mode",if (opts.hash && opts["mode"] == it) "text" else it)
                    }
                    Text(when (mode) {
                        "token" -> "按代码词元比较，适合排除格式变化。"
                        "tree" -> "使用内置 Tree-sitter 语法树比较源代码。"
                        "graph" -> "对比程序的图事件，观察结构之间的变化。"
                        "sha128" -> "只比较 SHA-256 的前 128 位，不分析内容。"
                        "sha256" -> "只比较完整 SHA-256 摘要，不分析内容。"
                        else -> "自动识别文件格式，纯文本按行对比。"
                    },color = c.onSurfaceVariant,style = type.bodySmall)
                    if (opts.hash && r.task != Task.DIFF) InfoText("摘要模式仅用于普通文件对比。当前工具仍按内容分析。",ink = warm)
                    Gap(18)
                    Text("报告详细程度",style = type.titleMedium)
                    Gap(8)
                    Segment(listOf("精简","完整","自定义"),when(opts["detail"]) { "concise" -> 0; "full" -> 1; else -> 2 }) {
                        set("detail",listOf("concise","full","25")[it])
                    }
                    if (opts["detail"] !in listOf("concise","full")) field("detail","每项最多显示的变更数","10",numeric = true)
                    else Text(if (opts.full) "保留上下文，支持 DEX 与原生代码分析。资源限制仍然生效。" else
                        "每项最多保留 10 处变化，隐藏相同的上下文。",color = c.onSurfaceVariant,
                        style = type.bodySmall,modifier = Modifier.padding(top = 8.dp))
                }
            }
            item {
                OptionGroup("文本与过滤","忽略规则、上下文、路径与内容",R.drawable.ic_filter_list) {
                    switch("ignore-whitespace","忽略空白")
                    switch("ignore-case","忽略大小写")
                    switch("ignore-comments","忽略注释","支持的语言自动使用词元比较")
                    field("context","上下文行数","3",numeric = true)
                    field("exclude","排除路径","**/build/**，每行一个 glob",multi = true)
                    field("filter","内容过滤","匹配路径、标签或内容，每行一个",multi = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EntryField(opts["head"],"仅保留前 N 项",Modifier.weight(1f),keyboard = KeyboardType.Number) { set("head",it) }
                        EntryField(opts["last"],"仅保留后 N 项",Modifier.weight(1f),keyboard = KeyboardType.Number) { set("last",it) }
                    }
                    InfoText("内容过滤只影响报告显示，不改变比较统计。")
                }
            }
            item {
                OptionGroup("表格与图片","主键、忽略列、公式与容差",R.drawable.ic_table_chart) {
                    field("key","CSV / TSV 主键列","id")
                    field("ignore-columns","忽略列","B,D")
                    field("numeric-tolerance","数值容差","0",numeric = true)
                    field("image-threshold","颜色容差（0 到 1）","0",numeric = true)
                    switch("compare-formulas","比较公式","对比电子表格中的公式和缓存值")
                }
            }
            item {
                OptionGroup("应用与代码","APK 分析、DEX、原生代码与映射",R.drawable.ic_android) {
                    InfoText("代码分析在完整报告中启用。请仅分析有权查看的软件。")
                    switch("no-decompile","关闭全部代码还原")
                    if (!opts.on("no-decompile")) {
                        switch("no-dex-decompile","跳过 DEX 还原")
                        switch("no-native-disasm","跳过原生反汇编")
                        GroupTitle("自动生成的 DEX 类")
                        select("generated","auto" to "默认","include" to "包含","ignore" to "忽略")
                        attach(Slot.MAPPING,"ProGuard / R8 映射","选择 mapping.txt")
                    }
                }
            }
            item {
                OptionGroup("性能与限制","低内存模式、线程与扫描上限",R.drawable.ic_speed) {
                    switch("lazy","低内存模式","按需加载解析器，默认单线程")
                    switch("progress","显示引擎进度")
                    field("jobs","线程数","留空使用默认值，0 为所有核心",numeric = true)
                    switch("no-limits","移除所有分析限制","大文件可能导致内存耗尽或长时间无响应")
                    if (!opts.on("no-limits")) {
                        switch("no-file-size-limit","移除单文件大小限制")
                        if (!opts.on("no-file-size-limit")) field("max-file-bytes","单文件分析上限（字节）","67108864",numeric = true)
                        switch("no-entry-limit","移除目录与归档条目限制")
                        if (!opts.on("no-entry-limit")) field("max-entries","最大条目数","引擎默认值",numeric = true)
                        listOf(Triple("max-rows","明细 / 十六进制行数","200"),
                            Triple("max-table-rows","表格变化行数","500"),Triple("max-workbook-cells","工作簿单元格数","5000"),
                            Triple("max-depth","最大递归深度","32"),Triple("max-expanded-bytes","累计展开字节数","1073741824"),
                            Triple("max-inflight-bytes","并行读入字节数","268435456")).forEach { (key,title,hint) ->
                            field(key,title,hint,numeric = true)
                        }
                    }
                }
            }
            item {
                OptionGroup("远程登录","HTTP(S)、WebDAV、SMB、SFTP 和 Git",R.drawable.ic_language) {
                    if (!defaults) {
                        EntryField(vm.login.user,"用户名") { vm.login = vm.login.copy(user = it) }
                        Gap(7)
                        EntryField(vm.login.password,"密码",secret = true) { vm.login = vm.login.copy(password = it) }
                        InfoText("登录信息仅本次有效，不保存到会话。远程地址请勿包含密码。")
                    } else InfoText("登录信息仅在单次比较时填写。")
                    attach(Slot.KNOWN,"SFTP 主机列表","选择 OpenSSH known_hosts")
                    field("download-timeout","下载超时（秒）","600",numeric = true)
                }
            }
            item {
                OptionGroup("OCR 与 PDF","识别语言、外部模型与渲染精度",R.drawable.ic_document_scanner) {
                    field("ocr-language","语言代码","chi_sim+eng")
                    attach(Slot.TESSDATA,"额外语言模型","选择 Tesseract .traineddata")
                    field("pdf-dpi","PDF 分辨率（DPI）","100，OCR 默认 180",numeric = true)
                    field("pdf-max-pages","最大渲染页数","50",numeric = true)
                    InfoText("使用工具页的文字识别或 PDF 视觉对比时生效。")
                }
            }
            item {
                OptionGroup("报告与会话","结果视图、终端样式和会话导出",R.drawable.ic_description) {
                    GroupTitle("初始视图")
                    select("output","full" to "详细","summary" to "概要","names" to "路径","quiet" to "仅状态")
                    GroupTitle("终端文本样式")
                    select("style","plain" to "简洁","rich" to "丰富")
                    InfoText("报告始终保存完整的可用数据，导出时可选彩色 ANSI 或无色文本。")
                    if (!defaults) Tile("保存当前会话","包含输入文本和引用，不包含远程密码",R.drawable.ic_save,bg = c.surfaceContainerLow) {
                        host.save(textRequest("DiffEverything-session.json",r.encode().toString(2)))
                    }
                    Gap(6)
                    if (!defaults) Tile("交给其他应用比较","通过系统分享发送两份输入",R.drawable.ic_open_in_new,bg = c.surfaceContainerLow) {
                        host.externalCompare()
                    }
                }
            }
            item {
                if (!defaults) OutlinedButton(onClick = { vm.defaults(opts) },modifier = Modifier.fillMaxWidth()) {
                    Text("将参数设为默认值")
                }
            }
        }
        Surface(color = c.surface) {
            Box(Modifier.padding(horizontal = 18.dp,vertical = 10.dp)) {
                Primary(if (defaults) "保存默认设置" else "完成设置",R.drawable.ic_check) {
                    val detail = opts["detail"]
                    when {
                        detail !in listOf("concise","full") && (detail.toIntOrNull() ?: 0) <= 0 -> vm.error = "自定义详细程度需要填写正整数。"
                        opts["image-threshold"].isNotBlank() && (opts["image-threshold"].toDoubleOrNull() ?: -1.0) !in 0.0..1.0 -> vm.error = "颜色容差应在 0 到 1 之间。"
                        else -> { if (defaults) vm.defaults(opts); vm.back() }
                    }
                }
            }
        }
    }
}
