package io.github.chidc.diffeverything

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

data class Entry(
    val id: String, val task: Task, val left: String, val right: String, val created: Long, val status: String,
    val verdict: String, val completeness: String, val elapsed: Long, val pinned: Boolean = false,
    val packageId: String = "", val otherId: String = "", val label: String = ""
) {
    val title get() = label.ifBlank { if (right.isNotBlank()) "$left  →  $right" else left }
    val uncertain get() = completeness == "truncated" && status == "equal"
    val state get() = when {
        uncertain -> "未能判定"
        status == "conflict" -> "存在冲突"
        status == "plan" -> "待同步"
        status == "synced" -> "已同步"
        status == "done" -> "已完成"
        status == "equal" -> "相同"
        status == "different" -> "有差异"
        status == "unsupported" -> "暂不支持"
        else -> "比较异常"
    }
    fun encode() = json("id" to id, "task" to task.name, "left" to left, "right" to right, "created" to created,
        "status" to status, "verdict" to verdict, "completeness" to completeness, "elapsed" to elapsed,
        "pinned" to pinned, "packageId" to packageId, "otherId" to otherId, "label" to label)
    companion object {
        fun parse(o: JSONObject) = Entry(o.getString("id"), Task.valueOf(o.getString("task")), o.getString("left"),
            o.getString("right"), o.getLong("created"), o.getString("status"), o.optString("verdict"),
            o.optString("completeness"), o.optLong("elapsed"), o.optBoolean("pinned"), o.optString("packageId"),
            o.optString("otherId"), o.optString("label")).also { require(safeId(it.id)) }
    }
}

data class ResultData(
    val entry: Entry, val directory: File, val recipe: Recipe?, val report: JSONObject?,
    val leftApp: AppRecord?, val rightApp: AppRecord?, val sync: SyncDraft? = null
) {
    val summary get() = report?.optJSONObject("summary")
    val root get() = report?.optJSONObject("root")
    val warnings get() = report?.strings("warnings").orEmpty()
    val hasApps get() = leftApp != null && rightApp != null
    val artifacts: List<File> get() = directory.walk().filter { it.isFile && !it.name.startsWith(".") &&
        it.name !in setOf("entry.json", "app-a.json", "app-b.json") }.toList().sortedBy { file ->
        when(file.name) {
            "result.zip","merged.txt","report.pdf","backup.zip","result.patch","patched.bin" -> 0
            "report.html" -> 1
            "report.json" -> 2
            "report.md" -> 3
            else -> 4
        }
    }
}

class History(val root: File) {
    init { root.mkdirs() }
    fun folder(id: String): File {
        require(safeId(id))
        return File(root,id)
    }
    fun list() = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull {
        runCatching { Entry.parse(JSONObject(File(it,"entry.json").readText())) }.getOrNull()
    }.sortedWith(compareByDescending<Entry> { it.pinned }.thenByDescending { it.created })
    fun save(entry: Entry) = File(folder(entry.id),"entry.json").writeAtomic(entry.encode().toString())
    fun delete(id: String) {
        check(folder(id).deleteRecursively()) { "未能删除记录" }
    }
    fun load(entry: Entry, sync: SyncDraft? = null, summary: JSONObject? = null): ResultData {
        val dir = folder(entry.id)
        fun read(name: String, cap: Long = 8L * 1024 * 1024): JSONObject? {
            val file = File(dir,name)
            if (!file.isFile || file.length() > cap) return null
            return runCatching { JSONObject(file.readText()) }.getOrNull()
        }
        val cap = (Runtime.getRuntime().maxMemory() / 45).coerceIn(2L * 1024 * 1024, 12L * 1024 * 1024)
        val report = read("report.json",cap) ?: summary ?: File(dir,"summary.json").takeIf { it.isFile }?.let {
            runCatching { it.readReportSummary() }.getOrNull()
        }
        val recipe = read("session.json", 12L * 1024 * 1024)?.let { runCatching { Recipe.parse(it) }.getOrNull() }
        return ResultData(entry,dir,recipe,report,read("app-a.json")?.let(AppRecord::parse),
            read("app-b.json")?.let(AppRecord::parse),sync)
    }
    fun bytesUsed() = root.walk().filter { it.isFile }.sumOf { it.length() }
}

fun File.tailText(max: Int): String {
    if (!isFile) return ""
    return RandomAccessFile(this,"r").use { input ->
        val count = minOf(max.toLong(), input.length()).toInt()
        val data = ByteArray(count)
        input.seek(input.length() - count)
        input.readFully(data)
        String(data,Charsets.UTF_8)
    }
}

fun File.page(offset: Long, limit: Int = 48 * 1024): Pair<String, Long> {
    if (!isFile) return "" to 0L
    return RandomAccessFile(this,"r").use { input ->
        input.seek(offset)
        val data = ByteArray(limit)
        var n = input.read(data)
        if (n <= 0) return@use "" to offset
        if (n == limit && input.filePointer < input.length()) {
            val br = data.indexOfLast { it == '\n'.code.toByte() }
            if (br > 0) n = br + 1
            else {
                var i = n - 1
                while (i > 0 && (data[i].toInt() and 0xc0) == 0x80) i--
                if (data[i].toInt() < 0) n = i
            }
        }
        String(data, 0, n, Charsets.UTF_8) to offset + n
    }
}
