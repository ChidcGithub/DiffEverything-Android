package io.github.chidc.diffeverything

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class Version(val snapshot: SnapshotInfo, val name: String, val size: Long,
                   val retained: Boolean, val split: Boolean)

/** Prefer a previous version with a usable APK over a duplicate of the current install. */
internal fun List<Version>.suggestedFor(app: AppRecord): Version? {
    val previous = filter { it.name != app.versionLabel }
    return previous.firstOrNull { it.retained } ?: previous.firstOrNull()
        ?: firstOrNull { it.retained } ?: firstOrNull()
}

typealias Progress = (String, Float?) -> Unit
val silent: Progress = { _, _ -> }
enum class Capture(val label: String) { METADATA("基本信息"), HASH("校验摘要"), ARCHIVE("保留 APK") }

fun InputStream.transferChecked(out: OutputStream? = null, max: Long = Long.MAX_VALUE,
                                digest: MessageDigest? = null, tick: (Long) -> Unit = {}): Long {
    val block = ByteArray(128 * 1024)
    var count = 0L
    while (true) {
        val n = read(block)
        if (n < 0) break
        count += n
        require(count <= max) { "输入超过允许大小 ${bytes(max)}" }
        out?.write(block, 0, n)
        digest?.update(block, 0, n)
        tick(count)
    }
    return count
}
fun InputStream.boundedText(max: Long): String = java.io.ByteArrayOutputStream().also {
    transferChecked(it, max)
}.toString("UTF-8")

@Suppress("DEPRECATION")
class Packages(private val context: Context) {
    private val pm get() = context.packageManager
    private val dir = File(context.filesDir, "snapshots").apply { mkdirs() }
    private val store = File(context.filesDir, "packages").apply { mkdirs() }
    private val baseFlags = PackageManager.MATCH_DISABLED_COMPONENTS
    private val metaFlags = baseFlags or PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
        PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or PackageManager.GET_RECEIVERS or
        (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)

    fun installed(): List<AppRecord> = pm.getInstalledPackages(baseFlags).mapNotNull {
        runCatching { record(it, null, false) }.getOrNull()
    }.sortedWith(compareBy<AppRecord> { it.system }.thenByDescending { it.updated }.thenBy { it.label })

    private fun apkFiles(info: ApplicationInfo): Map<String, File> = buildMap {
        info.sourceDir?.let { put("base.apk", File(it)) }
        info.splitSourceDirs?.forEachIndexed { i, path ->
            var name = cleanLeaf(File(path).name, "split-$i.apk")
            if (!name.endsWith(".apk") || containsKey(name)) name = "split-$i.apk"
            put(name, File(path))
        }
    }.toSortedMap()
    fun apkFiles(id: String) = apkFiles(pm.getApplicationInfo(id, baseFlags))
    fun open(id: String): AppRecord = record(pm.getPackageInfo(id, metaFlags), null, true)
    fun inspect(file: File): AppRecord? = runCatching {
        val info = pm.getPackageArchiveInfo(file.absolutePath, metaFlags) ?: return null
        info.applicationInfo?.apply { sourceDir = file.path; publicSourceDir = file.path }
        record(info, file, true)
    }.getOrNull()

    private fun record(pkg: PackageInfo, archive: File?, full: Boolean): AppRecord {
        val info = requireNotNull(pkg.applicationInfo)
        val pkgId = pkg.packageName
        val label = runCatching { info.loadLabel(pm).toString() }.getOrNull().orEmpty()
            .filterNot { it.isISOControl() || it in '\u202a'..'\u202e' }.take(180).ifBlank { pkgId }
        val signatures = if (!full) null else if (Build.VERSION.SDK_INT >= 28)
            pkg.signingInfo?.apkContentsSigners else pkg.signatures
        val digests = signatures.orEmpty().map {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex()
        }.sorted()
        val permissions = pkg.requestedPermissions.orEmpty().toList()
        val granted = permissions.filterIndexed { i, _ ->
            (pkg.requestedPermissionsFlags?.getOrNull(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
        }
        val components = buildList {
            fun putAll(prefix: String, list: Array<out ComponentInfo>?) {
                list?.forEach {
                    add("$prefix ${it.name}" + (if (it.exported) " · exported" else "") +
                        (if (!it.enabled) " · disabled" else "") + (if (it.directBootAware) " · directBoot" else ""))
                }
            }
            putAll("Activity", pkg.activities)
            putAll("Service", pkg.services)
            putAll("Receiver", pkg.receivers)
            putAll("Provider", pkg.providers)
        }.sorted()
        val files = if (archive != null) mapOf("base.apk" to archive) else apkFiles(info)
        val parts = files.map { (name, file) -> Part(name, file.length()) }
        val installer = if (full && archive == null) runCatching {
            if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkgId).installingPackageName
            else pm.getInstallerPackageName(pkgId)
        }.getOrNull().orEmpty() else ""
        return AppRecord(pkgId, label, pkg.versionName.orEmpty(),
            if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong(),
            pkg.lastUpdateTime, pkg.firstInstallTime, info.flags and ApplicationInfo.FLAG_SYSTEM != 0, info.enabled,
            info.minSdkVersion, info.targetSdkVersion, installer, permissions.sorted(), granted.sorted(), digests,
            components, parts, !full || parts.isEmpty() || parts.any { it.size <= 0 },
            metadataKnown = full, onDevice = archive == null)
    }

    private fun blob(digest: String): File {
        require(validHash(digest))
        return File(store, "$digest.apk")
    }
    fun archived(record: AppRecord): Map<String, File> {
        require(record.retained) { "这份快照没有保留安装包" }
        return record.parts.associate { part ->
            part.name to blob(part.digest).also {
                require(it.isFile && it.length() == part.size) { "归档不完整，无法读取 ${part.name}" }
            }
        }
    }

    // A blob is only visible after its SHA-256 and byte length have been checked.
    private fun ingest(input: InputStream, part: Part, save: Boolean, progress: () -> Unit): Part {
        val sha = MessageDigest.getInstance("SHA-256")
        val draft = File(store, ".${uid()}.part")
        try {
            if (save) check(store.usableSpace > part.size + 32L * 1024 * 1024) { "存储空间不足，无法保存安装包" }
            val size = (if (save) draft.outputStream() else null).use { dest ->
                input.transferChecked(dest, part.size, sha) { progress() }
            }
            val digest = sha.digest().hex()
            require(size == part.size && (part.digest.isBlank() || digest == part.digest)) { "安装包校验失败" }
            if (save && !blob(digest).isFile) check(draft.renameTo(blob(digest))) { "无法保存安装包" }
            return part.copy(digest = digest, stored = save)
        } finally { draft.delete() }
    }

    fun capture(name: String, mode: Capture, persist: Boolean, progress: Progress, only: Set<String>? = null): AppSnapshot {
        val start = System.currentTimeMillis()
        val records = ArrayList<AppRecord>()
        val issues = ArrayList<String>()
        progress("正在读取应用列表", null)
        val all = pm.getInstalledPackages(baseFlags).filter { only == null || it.packageName in only }
            .sortedBy { it.packageName }
        require(all.isNotEmpty() || (!persist && !only.isNullOrEmpty())) { "没有可读取的应用" }
        var completed = false
        try {
            for ((i, basic) in all.withIndex()) {
                val id = basic.packageName
                val fraction = i.toFloat() / all.size
                progress("${i + 1} / ${all.size}  ·  $id", fraction)
                val app = try {
                    open(id)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    issues += "$id · 无法完整读取应用信息"
                    runCatching { record(basic, null, false) }.getOrNull() ?: continue
                }
                if (app.partial && issues.lastOrNull()?.startsWith("$id ·") != true)
                    issues += "$id · 安装包信息不完整"
                if (mode == Capture.METADATA) {
                    records += app
                    continue
                }
                try {
                    val files = apkFiles(id)
                    val parts = app.parts.map { part ->
                        files.getValue(part.name).inputStream().use {
                            ingest(it, part, mode == Capture.ARCHIVE) { progress(app.label, fraction) }
                        }
                    }
                    require(pm.getPackageInfo(id, 0).lastUpdateTime == app.updated) { "应用在采集时更新" }
                    records += app.copy(parts = parts)
                } catch (e: Exception) {
                    if (e is CancellationException || e is IllegalStateException) throw e
                    records += app.copy(partial = true)
                    issues += "$id · ${e.localizedMessage ?: "读取 APK 失败"}"
                }
            }
            val snapshot = AppSnapshot(SnapshotInfo(uid(), name.ifBlank { stamp(start) }, start,
                Build.MODEL, Build.VERSION.SDK_INT, 0, 0, 0, 0, packageFilter = only?.singleOrNull().orEmpty()), records, issues).normalized()
            if (persist) {
                progress("正在保存快照", 1f)
                save(snapshot)
            }
            completed = true
            return snapshot
        } finally {
            if (mode == Capture.ARCHIVE && (!completed || issues.isNotEmpty())) collectUnused()
        }
    }

    private fun location(id: String): File {
        require(safeId(id))
        return File(dir, id)
    }
    private fun save(snapshot: AppSnapshot) {
        val folder = location(snapshot.info.id)
        val pending = !File(folder, "info.json").exists()
        folder.mkdirs()
        try {
            File(folder, "snapshot.json").writeAtomic(snapshot.encode().toString())
            val hashes = snapshot.apps.flatMap { app -> app.parts.filter { it.stored }.map { it.digest } }.distinct()
            File(folder, "hashes").writeAtomic(hashes.joinToString("\n"))
            saveIndex(snapshot)
            File(folder, "info.json").writeAtomic(snapshot.info.encode().toString())
        } catch (e: Exception) {
            if (pending) folder.deleteRecursively()
            throw e
        }
    }

    // The index avoids parsing permission and component lists of every other app
    // when opening a package's version history. It can be rebuilt from the manifest.
    private fun saveIndex(snapshot: AppSnapshot): JSONObject {
        val index = JSONObject()
        for (a in snapshot.apps) index.put(a.id, json("name" to a.versionLabel, "size" to a.bytes,
            "retained" to a.retained, "split" to (a.parts.size > 1)))
        File(location(snapshot.info.id), "versions.json").writeAtomic(index.toString())
        return index
    }

    fun versions(packageId: String, progress: Progress): List<Version> {
        val all = snapshots()
        return all.mapIndexedNotNull { i,s ->
            progress(s.name,i.toFloat() / all.size)
            if (s.packageFilter.isNotEmpty() && s.packageFilter != packageId) return@mapIndexedNotNull null
            val file = File(location(s.id),"versions.json")
            val json = runCatching { JSONObject(file.readText()) }.getOrElse { saveIndex(read(s.id)) }
            json.optJSONObject(packageId)?.let { item ->
                Version(s,item.getString("name"),item.getLong("size"),item.optBoolean("retained"),item.optBoolean("split"))
            }
        }
    }

    fun snapshots() = dir.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull {
        runCatching { SnapshotInfo.parse(JSONObject(File(it, "info.json").readText())) }.getOrNull()
    }.sortedByDescending { it.created }

    fun read(id: String): AppSnapshot {
        val file = File(location(id), "snapshot.json")
        require(file.isFile) { "这份快照已被移除" }
        return AppSnapshot.parse(JSONObject(file.readText()))
    }
    fun rename(id: String, name: String) {
        require(name.isNotBlank())
        val src = read(id)
        save(src.copy(info = src.info.copy(name = name.trim().take(100))))
    }
    fun remove(id: String) {
        check(location(id).deleteRecursively()) { "未能删除快照" }
        collectUnused()
    }
    private fun collectUnused() {
        val used = mutableSetOf<String>()
        for (folder in dir.listFiles().orEmpty().filter { File(it, "info.json").isFile }) {
            val hashes = File(folder, "hashes")
            if (!hashes.isFile) return
            used.addAll(hashes.readLines())
        }
        store.listFiles()?.forEach {
            if (it.extension == "part" || (it.extension == "apk" && it.nameWithoutExtension !in used)) it.delete()
        }
    }
    fun usedBytes() = store.listFiles().orEmpty().sumOf { it.length() } + dir.walk().filter { it.isFile }.sumOf { it.length() }

    fun export(snapshot: AppSnapshot, stream: OutputStream, archive: Boolean, progress: Progress) {
        if (!archive) {
            val simple = snapshot.copy(apps = snapshot.apps.map { a -> a.copy(parts = a.parts.map {
                it.copy(stored = false)
            }) }).normalized()
            stream.write(simple.encode().toString().toByteArray())
            return
        }
        val hashes = snapshot.apps.flatMap { a -> a.parts.filter { it.stored }.map { it.digest } }.distinct()
        ZipOutputStream(stream.buffered()).use { out ->
            out.setLevel(0)
            out.putNextEntry(ZipEntry("snapshot.json"))
            out.write(snapshot.encode().toString().toByteArray())
            out.closeEntry()
            hashes.forEachIndexed { i, hash ->
                out.putNextEntry(ZipEntry("apks/$hash.apk"))
                blob(hash).inputStream().use { stream ->
                    stream.transferChecked(out) { progress("正在导出安装包", i.toFloat() / hashes.size) }
                }
                out.closeEntry()
            }
        }
    }

    fun import(stream: InputStream, progress: Progress): AppSnapshot {
        val input = stream.buffered()
        input.mark(8)
        val zip = input.read() == 80 && input.read() == 75
        input.reset()
        val archive = if (zip) ZipInputStream(input) else null
        if (zip) require(archive?.nextEntry?.name == "snapshot.json") { "未找到快照清单" }
        val data = AppSnapshot.parse(JSONObject((archive ?: input).boundedText(48L * 1024 * 1024)))
        val needed = data.apps.flatMap { it.parts }.filter { it.stored }.associateBy { it.digest }.toMutableMap()
        val total = needed.size
        try {
            if (archive != null) {
                while (needed.isNotEmpty()) {
                    val entry = requireNotNull(archive.nextEntry) { "快照缺少安装包" }
                    val key = entry.name.removePrefix("apks/").removeSuffix(".apk")
                    require(validHash(key) && entry.name == "apks/$key.apk") { "归档包含无效文件名" }
                    val part = requireNotNull(needed.remove(key)) { "清单与归档不匹配" }
                    ingest(archive, part, true) { progress("正在检查归档", 1f - needed.size.toFloat() / total) }
                    archive.closeEntry()
                }
            }
            val result = data.copy(info = data.info.copy(id = uid(), imported = true),
                apps = if (zip) data.apps else data.apps.map { it.copy(parts = it.parts.map { p -> p.copy(stored = false) }) }
            ).normalized()
            save(result)
            return result
        } catch (e: Exception) {
            collectUnused()
            throw e
        } finally { archive?.close() }
    }
}
