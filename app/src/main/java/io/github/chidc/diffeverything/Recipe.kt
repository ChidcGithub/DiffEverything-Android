package io.github.chidc.diffeverything

import org.json.JSONObject
import java.net.URI

enum class Origin { APP, ARCHIVED, FILE, TREE, TEXT, LINK, EXAMPLE }

data class Source(
    val type: Origin, val name: String, val value: String, val remark: String = "",
    val snapshot: String = "", val part: String = "base.apk"
) {
    val isApp get() = type == Origin.APP || type == Origin.ARCHIVED
    val title get() = if (type == Origin.LINK) publicUrl(value) else name
    val packageName get() = if (isApp) value else null
    fun encode(): JSONObject = json("type" to type.name, "name" to title,
        "value" to if (type == Origin.LINK) publicUrl(value) else value,
        "remark" to if (type == Origin.LINK) "" else remark, "snapshot" to snapshot, "part" to part)

    companion object {
        fun app(a: AppRecord, snapshot: String = "", part: String = "base.apk") =
            Source(if (snapshot.isBlank()) Origin.APP else Origin.ARCHIVED, a.label, a.id,
                a.version.ifBlank { "${a.code}" } + (if (part == "base.apk") "" else " · $part"), snapshot, part)
        fun parse(o: JSONObject): Source {
            val type = Origin.valueOf(o.getString("type"))
            val value = o.getString("value")
            val src = Source(type, o.getString("name").take(230), value, o.optString("remark").take(256),
                o.optString("snapshot"), o.optString("part", "base.apk"))
            when(type) {
                Origin.APP, Origin.ARCHIVED -> {
                    require(validLeaf(value) && value.matches(Regex("[A-Za-z0-9_.]+")))
                    require(src.part == "*" || validLeaf(src.part))
                    if (type == Origin.ARCHIVED) require(safeId(src.snapshot))
                }
                Origin.FILE, Origin.TREE -> {
                    val uri = URI(value)
                    require(uri.scheme == "content" && !uri.authority.isNullOrBlank() && uri.userInfo == null)
                }
                Origin.LINK -> {
                    validateUrl(value)
                    return Source(type,publicUrl(value),value)
                }
                Origin.EXAMPLE -> require(validLeaf(value))
                Origin.TEXT -> require(value.length <= 4_000_000)
            }
            return src
        }
    }
}

fun validateUrl(raw: String): URI {
    val uri = runCatching { URI(raw) }.getOrNull()
    require(uri != null && uri.scheme in listOf("https", "http", "webdav", "webdavs", "sftp", "smb", "ssh", "git")
        && !uri.host.isNullOrBlank()) { "请输入完整的 HTTP(S)、WebDAV、SFTP、SMB 或 Git 地址" }
    require(uri.userInfo == null) { "请将账号、密码填入「比较设置」中的远程登录栏" }
    require(uri.port == -1 || uri.port in 1..65535) { "端口应在 1 到 65535 之间" }
    return uri
}
fun publicUrl(value: String) = value.substringBefore('?').substringBefore('#')

// Match literal private addresses and explicit local names without doing a DNS
// lookup while the user edits a URL. Loopback needs no nearby-device access.
fun URI.isLocalTarget(): Boolean {
    val name = host.orEmpty().lowercase().removeSurrounding("[","]").trimEnd('.')
    if (name.isBlank() || name == "localhost" || name.endsWith(".localhost")) return false
    if (':' in name) {
        val first = name.substringBefore(':').toIntOrNull(16) ?: return false
        return first in 0xfc00..0xfdff || first in 0xfe80..0xfebf
    }
    val parts = name.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
    }
    return parts.size == 1 || parts.last() in setOf("local","lan","home","internal") || name.endsWith(".home.arpa")
}
fun String.words() = split('\n').map { it.trim() }.filter { it.isNotBlank() }

enum class Task(val title: String) {
    DIFF("快速对比"), IMAGE("图片对比"), VISUAL("PDF 视觉对比"), OCR("文字识别对比"), GIT("Git 历史"),
    MERGE("三方合并"), SYNC("文件夹同步"), PATCH("生成补丁"), APPLY("应用补丁"), BENCH("性能测试")
}
enum class Slot { LEFT, RIGHT, BASE, MAPPING, KNOWN, TESSDATA }

data class Login(val user: String = "", val password: String = "")

data class Options(val values: Map<String, String> = emptyMap()) {
    operator fun get(key: String): String = values[key] ?: when(key) {
        "detail" -> "concise"
        "mode" -> "text"
        "lazy", "progress" -> "true"
        "style" -> "plain"
        "patch-format" -> "hdiff-rust"
        "patch-compress" -> "zstd"
        "sync" -> "left-to-right"
        "ocr-language" -> "chi_sim+eng"
        "generated" -> "auto"
        "output" -> "full"
        else -> ""
    }
    fun on(key: String) = this[key] == "true"
    fun set(key: String, value: String): Options {
        val map = values.toMutableMap()
        if (Options()[key] == value) map.remove(key) else map[key] = value
        return Options(map)
    }
    fun flag(key: String, enabled: Boolean) = set(key, if (Options().on(key) == enabled) Options()[key] else enabled.toString())
    val full get() = this["detail"] == "full"
    val hash get() = this["mode"] in listOf("sha128", "sha256")
    fun encode() = JSONObject(values)

    fun args(task: Task): List<String> = buildList {
        fun arg(key: String) { if (this@Options[key].isNotBlank()) add("--$key=${this@Options[key].trim()}") }
        fun flag(key: String) { if (on(key)) add("--$key") }
        val diff = task in listOf(Task.DIFF, Task.GIT, Task.IMAGE, Task.OCR, Task.VISUAL)
        add("--no-color")
        add("--verdict")
        add(if (on("progress")) "--progress" else "--no-progress")
        if (task == Task.BENCH) { add("--bench"); return@buildList }
        flag("lazy")
        flag("yes")
        arg("download-timeout")
        arg("jobs")
        if (!on("no-limits")) {
            listOf("max-rows", "max-table-rows", "max-workbook-cells", "max-depth", "max-expanded-bytes",
                "max-inflight-bytes", "pdf-max-pages").forEach { arg(it) }
            if (on("no-file-size-limit")) flag("no-file-size-limit") else arg("max-file-bytes")
            if (on("no-entry-limit")) flag("no-entry-limit") else arg("max-entries")
        } else add("--no-limits")
        this@Options["exclude"].words().forEach { add("--exclude=$it") }
        if (diff) {
            arg("detail")
            arg("style")
            if (hash && task == Task.DIFF) {
                add("--${this@Options["mode"]}")
                return@buildList
            }
            if (!hash) arg("mode")
            arg("context")
            listOf("ignore-comments", "ignore-whitespace", "ignore-case", "compare-formulas", "no-decompile",
                "no-native-disasm", "no-dex-decompile").forEach { flag(it) }
            when (this@Options["generated"]) {
                "ignore" -> add("--ignore-dex-generated")
                "include" -> add("--include-dex-generated")
            }
            listOf("key","ignore-columns","numeric-tolerance","image-threshold").forEach { arg(it) }
            if (task != Task.VISUAL) {
                arg("head")
                arg("last")
                this@Options["filter"].words().forEach { add("--filter=$it") }
            }
        }
        when(task) {
            Task.OCR -> { add("--ocr"); arg("ocr-language"); arg("pdf-dpi") }
            Task.VISUAL -> { add("--pdf-visual"); arg("pdf-dpi") }
            Task.GIT -> add("--git-history")
            Task.PATCH, Task.APPLY -> {
                arg("patch-format")
                if (this@Options["patch-format"] == "hdiff-rust") arg("patch-compress")
            }
            Task.SYNC -> arg("sync")
            else -> Unit
        }
    }

    companion object {
        fun parse(obj: JSONObject) = Options(obj.keys().asSequence().associateWith { obj.getString(it) })
        fun desktop(obj: JSONObject): Options {
            var o = Options()
            val keys = listOf("context", "max_rows", "max_table_rows", "max_workbook_cells", "numeric_tolerance",
                "compare_formulas","ignore_whitespace","ignore_case","ignore_comments","max_file_bytes",
                "max_depth","max_expanded_bytes","max_inflight_bytes","image_threshold","lazy","jobs")
            for (key in keys) if (obj.has(key) && !obj.isNull(key)) o = o.set(key.replace('_','-'), obj.getStringOrNumber(key))
            return o.set("mode", (obj.optNullable("hash_algorithm") ?: obj.optNullable("mode") ?: "text").lowercase())
                .set("key", obj.optNullable("key_column").orEmpty())
                .set("exclude", obj.strings("excludes").joinToString("\n"))
                .set("ignore-columns", obj.strings("ignore_columns").joinToString(","))
                .set("max-entries", obj.optNullable("max_dir_entries").orEmpty())
                .set("detail", obj.optNullable("concise_limit") ?: "full")
        }
    }
}
fun JSONObject.optNullable(key: String): String? = if (isNull(key)) null else opt(key)?.toString()
private fun JSONObject.getStringOrNumber(key: String) = get(key).toString()

data class Recipe(
    val task: Task = Task.DIFF,
    val left: Source? = null,
    val right: Source? = null,
    val base: Source? = null,
    val mapping: Source? = null,
    val known: Source? = null,
    val tessdata: Source? = null,
    val options: Options = Options()
) {
    val complete get() = task == Task.BENCH || (left != null && right != null && (task != Task.MERGE || base != null))
    val isReport get() = task in listOf(Task.DIFF, Task.GIT, Task.VISUAL, Task.IMAGE, Task.OCR)
    val sources get() = listOfNotNull(left, right, base, mapping, known, tessdata)
    val localTarget get() = sources.any { it.type == Origin.LINK && validateUrl(it.value).isLocalTarget() }
    fun with(slot: Slot, src: Source?) = when(slot) {
        Slot.LEFT -> copy(left = src)
        Slot.RIGHT -> copy(right = src)
        Slot.BASE -> copy(base = src)
        Slot.MAPPING -> copy(mapping = src)
        Slot.KNOWN -> copy(known = src)
        Slot.TESSDATA -> copy(tessdata = src)
    }
    fun switch(task: Task) = copy(task = task, base = if (task == Task.MERGE) base else null)
    fun encode() = json("format" to "DiffEverything.session", "schema" to 1, "task" to task.name,
        "left" to left?.encode(), "right" to right?.encode(), "base" to base?.encode(),
        "mapping" to mapping?.encode(), "known" to known?.encode(), "tessdata" to tessdata?.encode(),
        "options" to options.encode())
    companion object {
        // Session files can come from a third party. They may describe a task,
        // but cannot grant access, silently lift safeguards, or authorize it.
        fun imported(json: JSONObject): Recipe {
            val r = parse(json)
            require(r.task != Task.BENCH) { "请从工具页手动启动性能测试。" }
            require(listOfNotNull(r.mapping,r.known,r.tessdata).all { it.type == Origin.FILE }) {
                "会话中的附加文件必须是本地文档"
            }
            require(r.base == null || r.task == Task.MERGE) { "仅三方合并可以指定共同基准" }
            val allowed = when (r.task) {
                Task.SYNC -> setOf(Origin.TREE)
                Task.GIT -> setOf(Origin.TREE,Origin.LINK)
                Task.VISUAL, Task.IMAGE, Task.OCR -> setOf(Origin.FILE,Origin.EXAMPLE)
                else -> Origin.entries.toSet()
            }
            require(listOfNotNull(r.left,r.right).all { it.type in allowed }) { "会话的输入类型与任务不匹配" }
            val blocked = setOf("yes","no-limits","no-entry-limit","no-file-size-limit")
            val values = r.options.values.filterKeys { it !in blocked }
            require(values.size <= 80 && values.values.all { it.length <= 65536 && '\u0000' !in it }) { "会话参数过长或无效" }
            val opts = Options(values)
            require(opts["mode"] in setOf("text","token","tree","graph","sha128","sha256")) { "未知的会话比较模式" }
            require(opts["patch-format"] in setOf("hdiff-rust","hdiff","bsdiff")) { "会话使用了未知补丁模式" }
            require(opts["sync"] in setOf("left-to-right","right-to-left","mirror-left-to-right","mirror-right-to-left")) {
                "无效的同步方向"
            }
            return r.copy(options = opts)
        }
        fun parse(o: JSONObject): Recipe {
            if (o.optInt("version") == 1 && o.has("left") && o.has("right")) {
                // Desktop paths have no URI grant on Android. Keep only portable rules.
                return Recipe(options = Options.desktop(o.getJSONObject("options")))
            }
            require(o.optString("format") == "DiffEverything.session" && o.optInt("schema") == 1) { "会话版本不兼容" }
            fun src(key: String) = o.optJSONObject(key)?.let(Source::parse)
            return Recipe(Task.valueOf(o.getString("task")), src("left"), src("right"), src("base"),
                src("mapping"), src("known"), src("tessdata"), Options.parse(o.getJSONObject("options")))
        }
    }
}
