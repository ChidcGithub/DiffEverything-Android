package io.github.chidc.diffeverything

import org.json.JSONObject

enum class RowKind { NODE, FIELD, LINE, HUNK, NOTE, WAVEFORM }
data class ReportRow(
    val kind: RowKind, val key: String, val old: String? = null, val new: String? = null,
    val tag: String = "", val data: JSONObject? = null, val group: Int = 0, val ending: String = ""
) {
    fun matches(query: String) = query.isBlank() || key.contains(query,true) || old?.contains(query,true) == true ||
        new?.contains(query,true) == true || ending.contains(query,true)
}

private const val MAX_ROWS = 60_000
private const val MAX_VALUE = 16_000
private fun String.preview(): String = if (length <= MAX_VALUE) this else
    take(MAX_VALUE).dropLastWhile { it.isHighSurrogate() } + "…（其余 ${length - MAX_VALUE} 字符请查看原始报告）"
private fun JSONObject.valText(key: String): String? = optNullable(key)?.preview()
private fun JSONObject.pair(key: String) = valText("left_$key") to valText("right_$key")
private fun String.changeName() = when(this) {
    "added" -> "新增"
    "removed" -> "移除"
    "changed" -> "修改"
    "moved" -> "移动"
    else -> this
}
private fun JSONObject.bounds() = "起点 (${optInt("x")}, ${optInt("y")}) · ${optInt("width")} × ${optInt("height")}"
private fun JSONObject.percent(key: String) = optDouble(key).takeIf { it.isFinite() }
    ?.let { "%.3f%%".format(java.util.Locale.ROOT,it * 100) }.orEmpty()
private fun JSONObject.label() = optNullable("path") ?: optNullable("key") ?: optNullable("column") ?: "数值"

class ReportRows {
    private val rows = mutableListOf<ReportRow>()
    private var current = 0
    private fun row(kind: RowKind,key: String,old: String? = null,new: String? = null,tag: String = "",data: JSONObject? = null) {
        if (rows.size < MAX_ROWS) rows += ReportRow(kind,key.preview(),old?.preview(),new?.preview(),tag,data,current)
    }
    private fun note(text: String) { if (text.isNotBlank()) row(RowKind.NOTE,text) }
    private fun field(key: String,old: String?,new: String?,tag: String = "") {
        if (old != null || new != null) row(RowKind.FIELD,key,old,new,tag)
    }
    private fun difference(key: String,pair: Pair<String?,String?>) {
        if (pair.first != pair.second) field(key,pair.first,pair.second)
    }
    private fun lines(body: JSONObject) {
        difference("文本编码",body.valText("encoding_left") to body.valText("encoding_right"))
        fun finalNewline(key: String) = if (body.optBoolean(key)) "有" else "无"
        difference("末尾换行",finalNewline("left_final_newline") to finalNewline("right_final_newline"))
        for (hunk in body.objects("hunks")) {
            row(RowKind.HUNK,"@@  -${hunk.optInt("old_start")},${hunk.optInt("old_len")}   +${hunk.optInt("new_start")},${hunk.optInt("new_len")}  @@")
            val list = hunk.objects("lines")
            val endings = list.filter { it.optString("tag") != "equal" }.mapNotNull { it.optNullable("ending") }.toSet()
            val showEnding = endings.size > 1 || "no_newline" in endings || "cr" in endings
            for (line in list) {
                val tag = line.optString("tag")
                val text = line.optString("text").preview()
                val ending = if (!showEnding || tag == "equal") "" else when(line.optString("ending")) {
                    "crlf" -> "CRLF"
                    "lf" -> "LF"
                    "cr" -> "CR"
                    "no_newline" -> "无换行"
                    else -> ""
                }
                row(RowKind.LINE, line.optNullable("new_lineno") ?: line.optNullable("old_lineno").orEmpty(),
                    if (tag != "insert") text else null, if (tag != "delete") text else null,tag,line)
                if (ending.isNotEmpty() && rows.size < MAX_ROWS) {
                    rows[rows.lastIndex] = rows.last().copy(ending = ending)
                }
            }
        }
        if (body.optBoolean("truncated")) note("部分文本明细受输出上限限制")
    }

    private fun fields(list: List<JSONObject>, pre: String = "", structured: Boolean = false) {
        for (f in list) {
            val label = pre + f.label()
            val kind = f.optString("kind")
            // A JSON null on the present side is a value. The absent side is
            // represented by the change kind, even if both keys serialize to null.
            fun value(side: String): String? {
                if (!structured) return f.valText(side)
                if ((side == "left" && kind == "added") || (side == "right" && kind == "removed")) return null
                val v = f.opt(side)
                return if (v is String) JSONObject.quote(v.preview()) else f.valText(side) ?: "null"
            }
            field(label,value("left"),value("right"),if (f.optBoolean("breaking")) "breaking" else kind)
            difference("$label · 公式",f.pair("formula"))
        }
    }
    private fun nested(body: JSONObject,key: String,title: String) {
        body.optJSONObject(key)?.let { field(title,it.valText("left"),it.valText("right")) }
    }
    private fun addRemove(body: JSONObject,key: String,title: String) {
        for (n in body.strings("${key}_added")) field("新增$title",null,n)
        for (n in body.strings("${key}_removed")) field("移除$title",n,null)
    }
    private fun moves(body: JSONObject,key: String,title: String,unit: String = "index") {
        for (m in body.objects("${key}_moved")) {
            val name = m.optNullable("name")?.let { " · $it" }.orEmpty()
            val (old,new) = m.pair(unit)
            field("${title}移动$name",old,new,"moved")
        }
    }
    private fun limits(body: JSONObject) {
        when {
            body.optBoolean("input_truncated") -> note("受资源上限限制，仅比较了部分输入")
            body.optBoolean("truncated") -> note("此项的明细受输出上限限制")
        }
    }
    private fun table(body: JSONObject,prefix: String = "") {
        if (prefix.isNotEmpty()) row(RowKind.HUNK,prefix)
        difference("数据行数",body.pair("rows"))
        addRemove(body,"columns","列")
        moves(body,"columns","列")
        body.optNullable("implicit_key")?.takeIf { it.isNotBlank() }?.let { note("匹配列 · $it") }
        if (body.optBoolean("key_missing")) note("缺少指定的匹配列，部分行可能无法对齐")
        val duplicates = body.strings("duplicate_keys")
        if (duplicates.isNotEmpty()) note("重复键 · " + duplicates.joinToString("、",limit = 32))
        for (r in body.objects("rows")) {
            val label = r.optString("key")
            val cells = r.objects("cells")
            if (cells.isEmpty()) note("$label · ${r.optString("kind").changeName()}")
            else fields(cells,"$label · ")
        }
        limits(body)
    }

    private fun workbook(body: JSONObject) {
        addRemove(body,"sheets","工作表")
        for (r in body.objects("sheets_renamed")) field("工作表重命名",r.valText("from"),r.valText("to"))
        moves(body,"sheets","工作表")
        fields(body.objects("defined_names"),"定义名称 · ")
        for (s in body.objects("sheets")) {
            val title = s.optString("name")
            row(RowKind.HUNK,"工作表 · $title")
            fun dimensions(side: String) = "${s.optInt("${side}_rows")} 行 × ${s.optInt("${side}_columns")} 列"
            fun visibility(side: String) = if (s.optBoolean("${side}_hidden")) "隐藏" else "显示"
            difference("$title · 尺寸",dimensions("left") to dimensions("right"))
            difference("$title · 可见性",visibility("left") to visibility("right"))
            moves(s,"rows","行","row")
            moves(s,"columns","列","column")
            addRemove(s,"merges","合并区域")
            addRemove(s,"drawings","绘图")
            addRemove(s,"conditional_formats","条件格式")
            fields(s.objects("hidden_dimensions"),"$title · 隐藏行列 · ")
            fields(s.objects("chart_changes"),"$title · 图表 · ")
            fields(s.objects("cells"),"$title · ")
            limits(s)
        }
    }

    private fun media(m: JSONObject) {
        val title = m.optString("path","媒体")
        val (a,b) = m.pair("sha256")
        field(title,a,b)
        difference("$title · 大小",m.pair("size"))
    }

    private fun document(body: JSONObject) {
        difference("页数",body.pair("pages"))
        fields(body.objects("metadata"))
        for (block in body.objects("blocks")) {
            val title = block.optString("path")
            block.optNullable("moved_from")?.let { field("内容移动",it,title,"moved") }
            val inline = block.optJSONObject("inline")
            if (inline != null && inline.objects("hunks").isNotEmpty()) {
                row(RowKind.HUNK,title)
                lines(inline)
            } else difference(title,block.valText("left") to block.valText("right"))
            nested(block,"style","$title · 样式")
            nested(block,"position","$title · 位置")
        }
        for (t in body.objects("tables")) t.optJSONObject("table")?.let { table(it,t.optString("path")) }
        for (m in body.objects("media")) media(m)
        body.optJSONObject("visual")?.let { visual ->
            note("已比较 ${visual.optInt("pages_compared")} 页 · 变化 ${visual.optInt("changed_pages")} · 新增 ${visual.optInt("pages_added")} · 移除 ${visual.optInt("pages_removed")}")
            for (p in visual.objects("pages")) {
                if (p.optLong("differing_pixels") > 0) note("第 ${p.optInt("page")} 页 · ${p.optLong("differing_pixels")} 像素变化 · ${p.percent("diff_ratio")}")
            }
        }
    }

    private fun presentation(body: JSONObject) {
        difference("幻灯片数量",body.pair("slides"))
        for (slide in body.objects("slides")) {
            val index = slide.optNullable("right_index") ?: slide.optNullable("left_index")
            row(RowKind.HUNK,"幻灯片 $index · ${slide.optString("change").changeName()}  ${slide.optNullable("title").orEmpty()}")
            slide.optNullable("moved_from")?.let { field("幻灯片移动",it,index,"moved") }
            nested(slide,"layout","版式")
            nested(slide,"visibility","可见性")
            for (shape in slide.objects("shapes")) {
                val name = shape.optString("name").ifBlank { shape.optString("path") }
                note("$name · ${shape.optString("kind")} · ${shape.optString("change").changeName()}")
                nested(shape,"geometry","$name · 位置和尺寸")
                nested(shape,"font","$name · 字体")
                shape.optJSONObject("text")?.let(::lines)
                shape.optJSONObject("table")?.let { table(it,name) }
                shape.optJSONObject("media")?.let(::media)
            }
            slide.optJSONObject("notes")?.let { row(RowKind.HUNK,"备注"); lines(it) }
        }
    }

    private fun image(body: JSONObject) {
        if (!body.optBoolean("metadata_only")) {
            note("${body.optLong("differing_pixels")} / ${body.optLong("total_pixels")} 像素变化 · 最大通道偏差 ${body.optInt("max_channel_delta")}")
            field("尺寸","${body.optInt("left_width")} × ${body.optInt("left_height")}","${body.optInt("right_width")} × ${body.optInt("right_height")}","size")
            body.optJSONObject("bounding_box")?.let { note("最小包围框 · " + it.bounds()) }
            val regions = body.objects("regions")
            for ((index,rect) in regions.withIndex()) note("区域 ${index + 1} · ${rect.bounds()}")
            if (body.optBoolean("regions_truncated")) note("仅列出部分变化区域")
        }
        fields(body.objects("metadata"))
        body.optJSONObject("animation")?.let { a ->
            row(RowKind.HUNK,"动画 · ${a.optInt("frames_changed")} / ${a.optInt("frames_compared")} 帧变化")
            difference("动画格式",a.pair("format"))
            difference("动画帧数",a.pair("frame_count"))
            note("${a.optLong("total_differing_pixels")} 像素变化 · ${a.percent("changed_ratio")} · ${a.optString("decode_mode")}")
            for (f in a.objects("frames")) {
                if (!f.optBoolean("changed")) continue
                val name = "帧 ${f.optInt("index")}"
                val left = f.optJSONObject("left")
                val right = f.optJSONObject("right")
                fun details(frame: JSONObject?) = frame?.run {
                    "${optInt("width")} × ${optInt("height")} · ${optInt("duration_ms")} ms · (${optInt("offset_x")}, ${optInt("offset_y")})"
                }
                field(name,details(left),details(right))
                f.optNullable("differing_pixels")?.let { note("$name · $it 像素变化 · ${f.percent("diff_ratio")}") }
                fields(f.objects("metadata"),"$name · ")
                for ((key,title) in listOf("disposal" to "处置方式","blend" to "混合方式","transparent" to "透明度",
                    "digest" to "内容摘要","decoded_sha256" to "解码后 SHA-256")) {
                    difference("$name · $title",left?.valText(key) to right?.valText(key))
                }
            }
            limits(a)
        }
    }

    private fun audio(body: JSONObject) {
        fields(body.objects("tags"))
        for ((key,name) in mapOf("format" to "格式","duration_ms" to "时长（毫秒）","bitrate" to "比特率","sample_rate" to "采样率","channels" to "声道")) {
            val (a,b) = body.pair(key)
            field(name,a,b)
        }
        if (body.optBoolean("content_differs")) note("音频内容不同")
        body.optJSONObject("waveform")?.let { wave ->
            val title = "波形 · ${wave.optInt("changed_windows")} 个窗口变化"
            row(RowKind.WAVEFORM,title,tag = if (wave.optInt("changed_windows") > 0) "changed" else "equal",data = wave)
            limits(wave)
        }
    }

    private fun binary(body: JSONObject) {
        note("${body.optLong("differing_bytes")} 个字节不同")
        difference("长度（字节）",body.pair("len"))
        if (!body.isNull("first_difference")) note("首个差异偏移 · 0x${body.optLong("first_difference").toString(16)}")
        for (line in body.objects("rows")) {
            fun hex(side: String): String? {
                val hex = line.valText("${side}_hex") ?: return null
                val ascii = line.valText("${side}_ascii")
                return if (ascii.isNullOrEmpty()) hex else "$hex\n$ascii"
            }
            field("0x${line.optLong("offset").toString(16).padStart(8,'0')}",hex("left"),hex("right"))
        }
        body.optJSONObject("tail")?.let { tail ->
            val text = buildString {
                append("从 0x${tail.optLong("start").toString(16)} 开始 · ${tail.optLong("length")} 字节")
                if (!tail.isNull("repeated_byte")) append(" · 重复值 0x${tail.optInt("repeated_byte").toString(16).padStart(2,'0')}")
            }
            val left = tail.optString("side") == "left_only"
            field("多出的尾部",text.takeIf { left },text.takeUnless { left })
        }
    }

    private fun notebook(body: JSONObject) {
        difference("单元数量",body.pair("cells"))
        note("新增 ${body.optInt("cells_added")} · 移除 ${body.optInt("cells_removed")} · 移动 ${body.optInt("cells_moved")}")
        for (cell in body.objects("changed_cells")) {
            row(RowKind.HUNK,"单元 ${cell.optInt("index")} · ${cell.optString("cell_type")}")
            if (cell.optBoolean("outputs_changed")) note("单元输出发生变化")
            if (cell.optBoolean("execution_changed")) note("执行编号发生变化")
            cell.optJSONObject("source")?.let(::lines)
        }
    }

    private fun numeric(n: JSONObject) {
        val detail = buildList {
            add(n.optString("path"))
            add(n.optString("dtype"))
            add("${if (n.optBoolean("sampled")) "抽样" else "比较"} ${n.optLong("compared_elements")} / ${n.optLong("elements")}")
            add("变化 ${n.optLong("changed_values")}")
            add("最大偏差 ${n.optDouble("max_abs_delta")}")
            add("平均偏差 ${n.optDouble("mean_abs_delta")}")
            n.optNullable("relative_l2")?.let { add("相对 L2 $it") }
            n.optNullable("cosine_similarity")?.let { add("余弦相似度 $it") }
        }
        note(detail.joinToString(" · "))
    }

    private fun decompiled(dec: JSONObject) {
        difference("代码行数",dec.pair("lines"))
        dec.optJSONObject("text")?.let(::lines)
        if (dec.optBoolean("truncated")) note("代码预览已截断")
    }
    private fun node(node: JSONObject,depth: Int = 0) {
        if (rows.size >= MAX_ROWS) return
        if (depth > 100) { note("嵌套层次超过预览上限，请打开原始 JSON"); return }
        val body = node.optJSONObject("body") ?: return
        val type = body.optString("type")
        val label = node.optString("label")
        if (depth > 0 || label.isNotBlank()) {
            current++
            val kind = when(body.optString("side")) {
                "left_only" -> "removed"
                "right_only" -> "added"
                else -> node.optString("status")
            }
            val meta = when(type) {
                "one_sided" -> "${body.optString("kind")} · ${bytes(body.optLong("size"))}"
                "directory","archive" -> body.optString("format",type) + " · ${body.optInt("total_entries")} 项"
                "tokens","tree" -> body.optString("language",type)
                else -> body.optString("format",type)
            }
            row(RowKind.NODE,label,meta,node.optNullable("renamed_from"),kind)
        }
        when(type) {
            "text" -> lines(body)
            "tokens","tree" -> for (item in body.objects("chunks")) {
                val text = item.optString("text")
                val tag = when(val value = item.optString("tag")) { "added" -> "insert";"removed" -> "delete";else -> value }
                val path = item.optString("path")
                if (path.isNotBlank()) row(RowKind.HUNK,path)
                row(RowKind.LINE,"",text.takeUnless { tag == "insert" },text.takeUnless { tag == "delete" },tag)
            }
            "hash" -> field(body.optString("algorithm").uppercase(),body.optString("left"),body.optString("right"),"hash")
            "directory","archive" -> body.objects("entries").forEach { node(it,depth+1) }
            "structured" -> {
                fields(body.objects("changes"),structured = true)
                body.objects("numeric_comparisons").forEach(::numeric)
            }
            "table" -> table(body)
            "workbook" -> workbook(body)
            "binary" -> binary(body)
            "image" -> image(body)
            "document" -> document(body)
            "presentation" -> presentation(body)
            "audio" -> audio(body)
            "notebook" -> notebook(body)
            "equal","unsupported" -> if (depth == 0 || type == "unsupported") note(body.optString("note"))
        }
        if (type != "text" && type != "table") limits(body)
        node.optJSONObject("decompiled")?.let { dec ->
            row(RowKind.HUNK,"代码 · " + dec.optString("tool"))
            decompiled(dec)
        }
    }

    fun collect(report: JSONObject): List<ReportRow> {
        rows.clear()
        current = 0
        val root = report.optJSONObject("root")
        if (root != null) node(root) else {
            note("报告较大，当前显示摘要和变化路径。完整报告可在「文件」中分页查看。")
            if (report.optBoolean("paths_limited")) note("变化路径过多，完整列表可在 paths.txt 中查看。")
            for (item in report.objects("changed_paths")) {
                current++
                val kind = when(item.optString("marker")) {
                    "+" -> "added"
                    "-" -> "removed"
                    else -> "different"
                }
                row(RowKind.NODE,item.optString("path"),"变化路径",tag = kind)
                if (rows.size >= MAX_ROWS) break
            }
        }
        report.optJSONObject("decompiled")?.let { dec ->
            current++
            row(RowKind.NODE,"代码 · " + dec.optString("tool"),"反编译 / 反汇编",tag = "different")
            decompiled(dec)
        }
        if (rows.size >= MAX_ROWS) rows += ReportRow(RowKind.NOTE,"预览达到上限，请打开文本报告或导出原始 JSON。")
        return rows.toList()
    }
}

data class DisplayRow(val main: ReportRow, val left: ReportRow? = null, val right: ReportRow? = null) {
    val paired get() = left != null || right != null
    val changed get() = when (main.kind) {
        RowKind.LINE -> main.tag != "equal"
        RowKind.FIELD -> main.old != main.new
        RowKind.NODE -> main.tag in setOf("added","removed") || main.new != null || main.old == "变化路径"
        RowKind.WAVEFORM -> main.tag == "changed"
        else -> false
    }
}

// Adjacent delete/insert blocks share a row in split view. Numbered lines
// cannot pair across a hunk, a file boundary, or a line of context.
fun displayRows(input: List<ReportRow>, split: Boolean): List<DisplayRow> {
    if (!split) return input.map { DisplayRow(it) }
    return buildList {
        val old = ArrayList<ReportRow>()
        val new = ArrayList<ReportRow>()
        fun flush() {
            repeat(maxOf(old.size, new.size)) { i ->
                val a = old.getOrNull(i)
                val b = new.getOrNull(i)
                add(DisplayRow(a ?: requireNotNull(b),a,b))
            }
            old.clear()
            new.clear()
        }
        var group = -1
        for (row in input) {
            if (row.group != group) flush()
            group = row.group
            when {
                row.kind != RowKind.LINE -> { flush(); add(DisplayRow(row)) }
                row.tag == "delete" -> {
                    if (new.isNotEmpty() || gapBetween(old.lastOrNull()?.key,row.key)) flush()
                    old += row
                }
                row.tag == "insert" -> {
                    if (gapBetween(new.lastOrNull()?.key,row.key)) flush()
                    new += row
                }
                row.tag == "equal" -> {
                    flush()
                    val l = row.data?.optNullable("old_lineno") ?: row.key
                    val r = row.data?.optNullable("new_lineno") ?: row.key
                    add(DisplayRow(row,row.copy(key=l),row.copy(key=r)))
                }
                else -> { flush(); add(DisplayRow(row)) }
            }
        }
        flush()
    }
}

private fun gapBetween(previous: String?, next: String?): Boolean {
    val a = previous?.toLongOrNull() ?: return false
    val b = next?.toLongOrNull() ?: return false
    return b - a > 1L
}

// Concise reports omit unchanged lines within a single hunk. Consult both
// original line counters before treating neighbouring edits as one block.
fun changeStops(rows: List<DisplayRow>): List<Int> = buildList {
    var old: String? = null
    var new: String? = null
    for ((index,row) in rows.withIndex()) {
        if (!row.changed) continue
        val prev = rows.getOrNull(index-1)
        if (row.main.kind != RowKind.LINE || prev?.changed != true ||
            prev.main.kind != RowKind.LINE || prev.main.group != row.main.group) {
            add(index)
            old = null
            new = null
        }
        if (row.main.kind != RowKind.LINE) continue
        val a = row.left?.key ?: row.main.key.takeIf { row.main.tag == "delete" }
        val b = row.right?.key ?: row.main.key.takeIf { row.main.tag == "insert" }
        if (gapBetween(old,a) || gapBetween(new,b)) {
            add(index)
            old = null
            new = null
        }
        old = a ?: old
        new = b ?: new
    }
}

data class ReportProjection(
    val display: List<DisplayRow> = emptyList(), val stops: List<Int> = emptyList(),
    val groups: Set<Int> = emptySet(), val matches: Int = 0, val canSplit: Boolean = false, val hasPaths: Boolean = false
)

fun projectReport(rows: List<ReportRow>,query: String,type: String,folded: Set<Int>,split: Boolean): ReportProjection {
    val groups = rows.asSequence().filter { it.kind != RowKind.NODE }.map { it.group }.toSet()
    val paths = rows.any { it.kind == RowKind.NODE }
    val canSplit = rows.any {
        (it.kind == RowKind.FIELD && it.old != null && it.new != null) ||
            (it.kind == RowKind.LINE && it.tag in setOf("insert","delete","equal"))
    }
    val matches = filterRows(rows,query,type,folded)
    val display = displayRows(matches,split)
    return ReportProjection(display,changeStops(display),groups,matches.size,canSplit,paths)
}

fun filterRows(rows: List<ReportRow>, query: String, type: String, folded: Set<Int>): List<ReportRow> {
    if (query.isBlank() && type == "all" && folded.isEmpty()) return rows
    val titles = rows.filter { it.kind == RowKind.NODE }.associateBy { it.group }
    val matches = hashSetOf<Int>()
    val filtered = BooleanArray(rows.size)
    rows.forEachIndexed { index,row ->
        val node = titles[row.group]
        val match = when(type) {
            "paths" -> row.kind == RowKind.NODE
            "change" -> row.tag != "equal" && node?.tag != "equal" && (row.kind != RowKind.FIELD || row.old != row.new)
            "insert" -> row.tag in setOf("added","insert") || node?.tag == "added" || (row.kind == RowKind.FIELD && row.new != null)
            "delete" -> row.tag in setOf("removed","delete") || node?.tag == "removed" || (row.kind == RowKind.FIELD && row.old != null)
            else -> true
        }
        filtered[index] = match && (row.matches(query) || node?.matches(query) == true) &&
            (row.group !in folded || row.kind == RowKind.NODE || query.isNotBlank())
        if (filtered[index]) matches.add(row.group)
    }
    return rows.filterIndexed { index,row -> filtered[index] || row.kind == RowKind.NODE && row.group in matches }
}
