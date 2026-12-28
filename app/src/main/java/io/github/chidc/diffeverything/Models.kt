package io.github.chidc.diffeverything

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

fun uid() = UUID.randomUUID().toString()
fun stamp(time: Long, pattern: String = "MM 月 dd 日  HH:mm"): String =
    SimpleDateFormat(pattern, Locale.SIMPLIFIED_CHINESE).format(Date(time))
fun bytes(count: Long): String {
    if (count < 0) return "−" + bytes(abs(count.coerceAtLeast(-Long.MAX_VALUE)))
    if (count < 1024) return "$count B"
    var value = count.toDouble()
    var index = -1
    val unit = listOf("KB", "MB", "GB", "TB", "PB", "EB")
    do { value /= 1024; index++ } while (value >= 1024 && index < unit.lastIndex)
    return String.format(Locale.ROOT, if (value >= 100) "%.0f %s" else "%.1f %s", value, unit[index])
}
fun ByteArray.hex(): String = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
fun json(vararg pairs: Pair<String, Any?>): JSONObject = JSONObject().also { obj ->
    pairs.forEach { (key, value) -> obj.put(key, value) }
}
fun JSONObject.objects(key: String): List<JSONObject> = optJSONArray(key)?.let { arr ->
    List(arr.length()) { i -> arr.getJSONObject(i) }
}.orEmpty()
fun JSONObject.strings(key: String): List<String> = optJSONArray(key)?.let { arr ->
    List(arr.length()) { i -> arr.getString(i) }
}.orEmpty()
fun File.writeAtomic(text: String) {
    parentFile!!.mkdirs()
    val temp = File(parentFile, ".$name.${uid()}.part")
    try {
        temp.outputStream().use { stream ->
            stream.write(text.toByteArray())
            stream.fd.sync()
        }
        check(temp.renameTo(this)) { "无法保存 $name" }
    } finally { temp.delete() }
}
fun validLeaf(s: String) = s.length in 1..240 && s != "." && s != ".." &&
    s.none { it == '/' || it == '\\' || it.code < 32 } && s.toByteArray().size <= 255
fun cleanLeaf(s: String, fallback: String = "file.bin"): String = s.replace(Regex("""[\\/\p{Cc}]"""), "_")
    .take(150).let { if (validLeaf(it)) it else fallback }
fun safeId(s: String) = s.matches(Regex("[a-zA-Z0-9_-]{1,80}"))
fun validHash(s: String) = s.matches(Regex("[a-f0-9]{64}"))

data class Part(val name: String, val size: Long, val digest: String = "", val stored: Boolean = false) {
    fun encode() = json("name" to name, "bytes" to size, "sha256" to digest, "stored" to stored)
    companion object {
        fun parse(obj: JSONObject) = Part(obj.getString("name"), obj.getLong("bytes"),
            obj.optString("sha256"), obj.optBoolean("stored")).also {
            require(validLeaf(it.name) && it.name.endsWith(".apk") && it.size in 0..(1L shl 42))
            require(if (it.stored) validHash(it.digest) else it.digest.isBlank() || validHash(it.digest))
        }
    }
}

data class AppRecord(
    val id: String, val label: String, val version: String, val code: Long,
    val updated: Long, val installed: Long, val system: Boolean, val enabled: Boolean,
    val min: Int, val target: Int, val installer: String,
    val permissions: List<String>, val grants: List<String>, val signatures: List<String>,
    val components: List<String>, val parts: List<Part>, val partial: Boolean = false,
    val metadataKnown: Boolean = !partial, val onDevice: Boolean = installed > 0 || updated > 0
) {
    val bytes get() = parts.sumOf { it.size }
    val retained get() = parts.isNotEmpty() && parts.all { it.stored && validHash(it.digest) }
    val versionLabel get() = if (version.isBlank()) code.toString() else "$version ($code)"
    fun encode() = json("package" to id, "label" to label, "versionName" to version, "versionCode" to code,
        "updated" to updated, "installed" to installed, "system" to system, "enabled" to enabled,
        "minSdk" to min, "targetSdk" to target, "installer" to installer, "partial" to partial,
        "metadataKnown" to metadataKnown, "onDevice" to onDevice,
        "permissions" to JSONArray(permissions), "granted" to JSONArray(grants),
        "signatures" to JSONArray(signatures), "components" to JSONArray(components),
        "parts" to JSONArray(parts.map(Part::encode)))
    companion object {
        fun parse(o: JSONObject) = AppRecord(o.getString("package"), o.getString("label"), o.optString("versionName"),
            o.getLong("versionCode"), o.optLong("updated"), o.optLong("installed"), o.optBoolean("system"),
            o.optBoolean("enabled", true), o.optInt("minSdk"), o.optInt("targetSdk"), o.optString("installer"),
            o.strings("permissions").sorted(), o.strings("granted").sorted(), o.strings("signatures").sorted(),
            o.strings("components").sorted(), o.objects("parts").map(Part::parse), o.optBoolean("partial"),
            o.optBoolean("metadataKnown",!o.optBoolean("partial")),
            o.optBoolean("onDevice",o.optLong("installed") > 0 || o.optLong("updated") > 0)).also { app ->
            require(app.id.matches(Regex("[A-Za-z0-9_.]+")) && validLeaf(app.id))
            require(app.parts.map { it.name }.distinct().size == app.parts.size && app.parts.size <= 4096)
        }
    }
}

data class SnapshotInfo(
    val id: String, val name: String, val created: Long, val device: String, val sdk: Int,
    val count: Int, val users: Int, val retained: Int, val totalSize: Long, val errors: Int = 0,
    val hashed: Int = 0, val imported: Boolean = false, val packageFilter: String = ""
) {
    val isFullDevice get() = packageFilter.isEmpty()
    fun encode() = json("id" to id, "name" to name, "created" to created, "device" to device, "sdk" to sdk,
        "count" to count, "users" to users, "retained" to retained, "bytes" to totalSize, "errors" to errors,
        "hashed" to hashed, "imported" to imported, "packageFilter" to packageFilter)
    companion object {
        fun parse(o: JSONObject) = SnapshotInfo(o.getString("id"), o.getString("name").take(100),
            o.getLong("created"), o.optString("device").take(100), o.getInt("sdk"), o.optInt("count"),
            o.optInt("users"), o.optInt("retained"), o.optLong("bytes"), o.optInt("errors"),
            o.optInt("hashed"), o.optBoolean("imported"), o.optString("packageFilter")).also {
                require(safeId(it.id) && (it.packageFilter.isEmpty() ||
                    validLeaf(it.packageFilter) && it.packageFilter.matches(Regex("[A-Za-z0-9_.]+"))))
            }
    }
}

// Saving a single APK should not replace the whole-device shortcut on the home screen.
internal fun List<SnapshotInfo>.homeSnapshot(): SnapshotInfo? =
    firstOrNull { it.isFullDevice } ?: firstOrNull()

data class AppSnapshot(val info: SnapshotInfo, val apps: List<AppRecord>, val issues: List<String> = emptyList()) {
    val scope get() = info.packageFilter.ifBlank { apps.singleOrNull()?.id.orEmpty() }
    fun focused(id: String): AppSnapshot {
        if (id.isBlank()) return this
        require(scope.isBlank() || scope == id) { "两份单应用快照来自不同应用，请改用安装包对比。" }
        return copy(info = info.copy(packageFilter = id), apps = apps.filter { it.id == id },
            issues = issues.filter { it.startsWith("$id ·") }).normalized()
    }
    fun normalized() = copy(info = info.copy(count = apps.size, users = apps.count { !it.system },
        retained = apps.count { it.retained }, totalSize = apps.sumOf { it.bytes }, errors = issues.size,
        hashed = apps.count { it.parts.isNotEmpty() && it.parts.all { p -> validHash(p.digest) } }))
    fun encode() = json("format" to "DiffEverything.apps", "schema" to 1, "info" to info.encode(),
        "apps" to JSONArray(apps.map(AppRecord::encode)), "issues" to JSONArray(issues))
    companion object {
        fun parse(o: JSONObject): AppSnapshot {
            require(o.optString("format") == "DiffEverything.apps" && o.optInt("schema") == 1) {
                "不是可识别的 DiffEverything 应用快照"
            }
            val apps = o.objects("apps").map(AppRecord::parse)
            require(apps.size <= 20000 && apps.distinctBy { it.id }.size == apps.size) { "快照中有重复应用或项目过多" }
            val info = SnapshotInfo.parse(o.getJSONObject("info"))
            require(info.packageFilter.isEmpty() || apps.all { it.id == info.packageFilter }) { "快照的采集范围不一致" }
            return AppSnapshot(info, apps, o.strings("issues")).normalized()
        }
    }
}

enum class Change(val title: String) {
    ADDED("新增"), REMOVED("移除"), UPGRADE("升级"), DOWNGRADE("降级"), MODIFIED("变化"), INCOMPLETE("待核对"), SAME("未变")
}

data class PackageChange(val before: AppRecord?, val after: AppRecord?, val missingData: Boolean = false) {
    val app get() = after ?: requireNotNull(before)
    val comparableMetadata get() = before?.metadataKnown == true && after?.metadataKnown == true
    val comparableDevice get() = before?.onDevice == true && after?.onDevice == true
    val confirmed get() = change != Change.SAME && change != Change.INCOMPLETE
    val changes: List<String> by lazy {
        val a = before ?: return@lazy emptyList()
        val b = after ?: return@lazy emptyList()
        buildList {
            if (a.version != b.version || a.code != b.code) add("版本")
            if (comparableMetadata && a.permissions != b.permissions) add("声明权限")
            if (comparableMetadata && comparableDevice && a.grants != b.grants) add("授权状态")
            if (comparableMetadata && a.signatures != b.signatures) add("签名")
            if (comparableDevice && a.enabled != b.enabled) add("启用状态")
            if (comparableDevice && a.system != b.system) add("应用类型")
            if (a.min != b.min || a.target != b.target) add("SDK")
            if (comparableMetadata && a.components != b.components) add("组件")
            if (a.label != b.label) add("名称")
            if (comparableMetadata && comparableDevice && a.installer != b.installer) add("安装来源")
            if (partsKnown && a.parts.associate { it.name to it.size } != b.parts.associate { it.name to it.size }) add("安装包")
            val hashes = b.parts.associate { it.name to it.digest }
            if (a.parts.any { p -> p.digest.isNotBlank() && !hashes[p.name].isNullOrBlank() && hashes[p.name] != p.digest }) add("内容摘要")
            if (comparableDevice && a.installed != b.installed) add("安装时间")
            if (comparableDevice && a.updated != b.updated) add("更新时间")
        }
    }
    val change: Change by lazy {
        when {
            missingData -> Change.INCOMPLETE
            before == null -> Change.ADDED
            after == null -> Change.REMOVED
            before.code < after.code -> Change.UPGRADE
            before.code > after.code -> Change.DOWNGRADE
            changes.isNotEmpty() -> Change.MODIFIED
            before.partial || after.partial || !comparableMetadata -> Change.INCOMPLETE
            else -> Change.SAME
        }
    }
    val partsKnown get() = !missingData && listOfNotNull(before,after).all { app ->
        app.parts.isNotEmpty() && app.parts.all { it.size > 0 }
    }
    val sizeDelta get() = if (partsKnown) (after?.bytes ?: 0) - (before?.bytes ?: 0) else 0L
    val hasPermissionChange get() = "声明权限" in changes || "授权状态" in changes
}

data class SnapshotDiff(val left: AppSnapshot, val right: AppSnapshot, val now: Boolean = false) {
    companion object {
        fun scoped(a: AppSnapshot, b: AppSnapshot, now: Boolean = false, appId: String = ""): SnapshotDiff {
            val scope = appId.ifBlank { a.scope.ifBlank { b.scope } }
            return SnapshotDiff(a.focused(scope), b.focused(scope), now)
        }
    }
    val netBytes get() = items.sumOf { it.sizeDelta }
    val items: List<PackageChange> by lazy {
        val a = left.apps.associateBy { it.id }
        val b = right.apps.associateBy { it.id }
        val unreadableA = left.issues.map { it.substringBefore(" ·") }.toSet()
        val unreadableB = right.issues.map { it.substringBefore(" ·") }.toSet()
        (a.keys + b.keys).map { PackageChange(a[it], b[it],
            (it !in a && it in unreadableA) || (it !in b && it in unreadableB)) }
            .sortedWith(compareBy<PackageChange> { it.change.ordinal }.thenBy { it.app.system }.thenBy { it.app.label })
    }
    val count get() = items.count { it.confirmed }
    fun summary() = Change.entries.associateWith { kind -> items.count { it.change == kind } }
    fun encode() = json("format" to "DiffEverything.app-diff", "schema" to 1,
        "left" to left.info.encode(), "right" to right.info.encode(), "changes" to JSONArray(items.filter {
            it.change != Change.SAME
        }.map { json("kind" to it.change.name, "changes" to JSONArray(it.changes),
            "before" to it.before?.encode(), "after" to it.after?.encode()) }))
    fun markdown() = buildString {
        appendLine("# 应用快照对比\n")
        appendLine("${left.info.name} → ${right.info.name}\n")
        appendLine(summary().entries.joinToString(" · ") { "${it.key.title} ${it.value}" })
        if (left.scope.isNotEmpty()) appendLine("\n仅比较 ${left.scope}")
        appendLine("\n安装包合计变化 ${bytes(netBytes)}")
        if (left.issues.isNotEmpty() || right.issues.isNotEmpty()) appendLine("\n部分应用采集不完整，请结合快照记录核对。")
        for (item in items.filter { it.change != Change.SAME }) {
            appendLine("\n## ${item.change.title} · ${item.app.label} (${item.app.id})")
            appendLine("\n${item.before?.versionLabel ?: "—"} → ${item.after?.versionLabel ?: "—"}")
            if (item.changes.isNotEmpty()) appendLine("\n" + item.changes.joinToString("、"))
            if (item.before != null && item.after != null && item.comparableMetadata) {
                for ((label, a, b) in listOf(Triple("声明", item.before.permissions, item.after.permissions),
                    Triple("授权", item.before.grants, item.after.grants), Triple("签名", item.before.signatures, item.after.signatures),
                    Triple("组件", item.before.components, item.after.components))) {
                    if (label == "授权" && !item.comparableDevice) continue
                    for (v in b - a.toSet()) appendLine("- 新增$label $v")
                    for (v in a - b.toSet()) appendLine("- 移除$label $v")
                }
            }
        }
    }
}
