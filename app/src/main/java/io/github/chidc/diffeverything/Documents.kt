package io.github.chidc.diffeverything

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

class Documents(private val context: Context) {
    private val resolver get() = context.contentResolver
    fun describe(uri: Uri, tree: Boolean = false): Source {
        require(uri.scheme == "content") { "请选择系统文件选择器中的文件" }
        val doc = if (tree) document(uri, DocumentsContract.getTreeDocumentId(uri)) else uri
        val meta = runCatching {
            resolver.query(doc, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) -1L else it.getLong(1)) else null
            }
        }.getOrNull()
        return Source(if (tree) Origin.TREE else Origin.FILE, cleanLeaf(meta?.first ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "input"), uri.toString(), if (tree) "文件夹" else meta?.second?.takeIf { it >= 0 }?.let(::bytes).orEmpty())
    }
    fun persist(uri: Uri, write: Boolean) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(uri, if (write) read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION else read) }
            .recoverCatching { resolver.takePersistableUriPermission(uri, read) }
    }
    fun input(uri: Uri): InputStream {
        require(uri.scheme == "content")
        return requireNotNull(resolver.openInputStream(uri)) { "文件提供方无法打开输入" }
    }
    fun output(uri: Uri): OutputStream {
        require(uri.scheme == "content")
        return requireNotNull(resolver.openOutputStream(uri, "wt")) { "文件提供方无法写入" }
    }
    private fun document(uri: Uri, id: String) = DocumentsContract.buildDocumentUriUsingTree(uri, id)
    private data class Node(val id: String, val name: String, val folder: Boolean, val size: Long)
    private fun children(uri: Uri, id: String): List<Node> {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        return requireNotNull(resolver.query(childUri, columns, null, null, null)) { "无法列出文件夹" }.use { c ->
            require(!c.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) { "文件提供方正在准备内容，请稍后重试" }
            val result = ArrayList<Node>()
            val names = HashSet<String>()
            while (c.moveToNext()) {
                val name = c.getString(1)
                require(validLeaf(name) && names.add(name)) { "文件夹中有不安全或重复的名称 · $name" }
                result += Node(c.getString(0), name, c.getString(2) == Document.MIME_TYPE_DIR, c.getLong(3))
            }
            result
        }
    }
    fun materialize(src: Source, where: File, packages: Packages, progress: Progress): File {
        where.mkdirs()
        val dest = File(where, cleanLeaf(src.name))
        progress("正在准备 ${src.name}", null)
        when (src.type) {
            Origin.APP, Origin.ARCHIVED -> {
                val files = if (src.type == Origin.APP) packages.apkFiles(src.value) else {
                    val a = packages.read(src.snapshot).apps.firstOrNull { it.id == src.value }
                    packages.archived(requireNotNull(a) { "找不到已归档的应用" })
                }
                if (src.part != "*") {
                    return requireNotNull(files[src.part]) { "找不到选择的 APK 分片，请重新选择" }.also {
                        require(it.isFile && it.canRead()) { "系统不允许读取此 APK" }
                    }
                }
                val folder = File(where, "apk-set").apply { mkdirs() }
                for ((name,file) in files) {
                    val target = File(folder, name)
                    // Installed APKs reside on a separate volume. Never use symlinks
                    // when staging trees. The engine rejects them by design.
                    file.inputStream().use { from -> copy(from, target, "正在复制 $name", progress, file.length()) }
                }
                return folder
            }
            Origin.TEXT -> dest.writeText(src.value)
            Origin.EXAMPLE -> {
                require(validLeaf(src.value))
                context.assets.open("examples/${src.value}").use { copy(it, dest, src.name, progress) }
            }
            Origin.FILE -> input(src.value.toUri()).use { copy(it, dest, src.name, progress) }
            Origin.TREE -> {
                val uri = src.value.toUri()
                val visited = HashSet<String>()
                val queue = ArrayDeque<Pair<String, File>>()
                queue.add(DocumentsContract.getTreeDocumentId(uri) to dest)
                while (queue.isNotEmpty()) {
                    val (id, parent) = queue.removeFirst()
                    require(visited.add(id)) { "选择的文件夹包含循环引用" }
                    check(parent.mkdirs() || parent.isDirectory) { "无法暂存文件夹 ${parent.name}" }
                    progress("正在读取 ${parent.name}", null)
                    for (node in children(uri, id)) {
                        val next = File(parent, node.name)
                        if (node.folder) queue.add(node.id to next)
                        else input(document(uri,node.id)).use { copy(it, next, node.name, progress, node.size) }
                    }
                }
            }
            Origin.LINK -> error("远程输入由引擎读取")
        }
        return dest
    }

    private fun copy(stream: InputStream, file: File, label: String, progress: Progress, size: Long = 0) {
        check(file.parentFile!!.usableSpace > maxOf(0, size) + 16L * 1024 * 1024) { "可用空间不足，无法暂存 $label" }
        file.outputStream().use { out ->
            stream.transferChecked(out) { n -> progress("$label · ${bytes(n)}", if (size > 0) (n.toFloat() / size).coerceAtMost(1f) else null) }
        }
    }

    fun renderPdf(file: File, dpi: Int, pages: Int, progress: Progress) {
        require(dpi in 1..600 && pages > 0) { "PDF 分辨率应在 1 到 600 DPI 之间，页数必须大于 0" }
        val out = File(file.path + ".pages")
        out.mkdirs()
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            val n = minOf(pages, pdf.pageCount)
            for (i in 0 until n) {
                progress("正在渲染 ${file.name} · ${i + 1} / $n", i.toFloat() / n)
                pdf.openPage(i).use { page ->
                    val scale = dpi / 72f
                    val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                    val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                    require(w.toLong() * h <= minOf(48_000_000L, Runtime.getRuntime().maxMemory() / 8)) {
                        "页面尺寸过大，请调低 PDF 分辨率"
                    }
                    val image = createBitmap(w,h)
                    try {
                        image.eraseColor(Color.WHITE)
                        page.render(image, null, Matrix().apply { setScale(scale,scale) }, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        File(out,"page-${i + 1}.png").outputStream().buffered().use {
                            check(image.compress(Bitmap.CompressFormat.PNG,100,it)) { "页面保存失败" }
                        }
                    } finally { image.recycle() }
                }
            }
            File(out, "count").writeText(n.toString())
        }
    }

    private fun live(tree: Uri, relative: String, create: Boolean): Uri? {
        val parts = relative.split('/')
        require(parts.isNotEmpty() && parts.all(::validLeaf)) { "同步路径不安全" }
        var id = DocumentsContract.getTreeDocumentId(tree)
        parts.forEachIndexed { index, name ->
            val isDir = index != parts.lastIndex
            val existing = children(tree, id).firstOrNull { it.name == name }
            if (existing != null) {
                require(existing.folder == isDir) { "$name 的类型已变更" }
                id = existing.id
            } else {
                if (!create) return null
                val created = requireNotNull(DocumentsContract.createDocument(resolver, document(tree, id),
                    if (isDir) Document.MIME_TYPE_DIR else "application/octet-stream", name)) { "无法创建 $name" }
                id = DocumentsContract.getDocumentId(created)
            }
        }
        return document(tree,id)
    }

    fun requireDistinct(a: Source, b: Source) {
        require(a.type == Origin.TREE && b.type == Origin.TREE) { "同步需要选择两个本地文件夹" }
        val x = a.value.toUri()
        val y = b.value.toUri()
        val l = DocumentsContract.getTreeDocumentId(x).trimEnd('/')
        val r = DocumentsContract.getTreeDocumentId(y).trimEnd('/')
        if (x.authority == y.authority) require(l != r && !l.startsWith("$r/") && !r.startsWith("$l/")) {
            "请选择两个互不包含的不同文件夹"
        }
    }

    private fun verify(uri: Uri?, expected: File, tick: () -> Unit) {
        val message = "文件已变化，请重新生成同步计划 · ${expected.name}"
        if (uri == null) {
            check(!expected.exists()) { message }
            return
        }
        check(expected.isFile) { message }
        fun hash(stream: InputStream) = stream.use {
            val md = MessageDigest.getInstance("SHA-256")
            it.transferChecked(digest = md) { tick() }
            md.digest().hex()
        }
        check(hash(input(uri)) == hash(expected.inputStream())) { message }
    }

    // All paths come from the plan generated over our own immutable copies.
    // Back up every target before the first change. Refuse stale plans.
    fun applySync(plan: SyncDraft, backup: File, progress: Progress) {
        requireDistinct(plan.src, plan.dst)
        val dest = plan.dst.value.toUri()
        val source = plan.src.value.toUri()
        for ((i, action) in plan.actions.withIndex()) {
            val name = action.relative
            require(name.split('/').all(::validLeaf))
            val tick = { progress("正在核对 $name", i.toFloat() / plan.actions.size) }
            tick()
            verify(live(dest, name, false), File(plan.to, name), tick)
            verify(live(source, name, false), File(plan.from, name), tick)
        }
        val temporary = File(backup.parentFile,".backup-${uid()}.part")
        try {
            temporary.outputStream().buffered().use { out ->
                ZipOutputStream(out).use { zip ->
                    for (action in plan.actions) {
                        val old = File(plan.to, action.relative)
                        if (old.isFile) zip.file(old, action.relative) { progress("正在备份 ${old.name}", null) }
                    }
                }
            }
            check(temporary.renameTo(backup)) { "无法写入同步备份" }
        } finally { temporary.delete() }
        val done = mutableListOf<SyncAction>()
        try {
            for ((i, action) in plan.actions.withIndex()) {
                val name = action.relative
                val tick = { progress("正在同步 $name", i.toFloat() / plan.actions.size) }
                tick()
                val old = live(dest, name, false)
                verify(old, File(plan.to, name), tick)
                verify(live(source,name,false), File(plan.from,name), tick)
                if (action.copy) {
                    val to = old ?: requireNotNull(live(dest, name, true))
                    done += action
                    val file = File(plan.from, name)
                    output(to).use { destStream ->
                        file.inputStream().use { it.transferChecked(destStream) { tick() } }
                    }
                    verify(to, file, tick)
                } else {
                    check(DocumentsContract.deleteDocument(resolver, requireNotNull(old))) { "无法删除 $name" }
                    done += action
                }
            }
        } catch (e: Exception) {
            val failed = done.asReversed().filter { action ->
                runCatching {
                    val original = File(plan.to, action.relative)
                    if (original.exists()) {
                        val uri = requireNotNull(live(dest, action.relative, true))
                        output(uri).use { original.inputStream().use { src -> src.copyTo(it) } }
                        verify(uri, original) {}
                    } else live(dest, action.relative, false)?.let { check(DocumentsContract.deleteDocument(resolver,it)) }
                }.isFailure
            }
            if (failed.isNotEmpty()) error("有 ${failed.size} 个文件未能恢复。请在报告中导出备份。")
            throw e
        }
    }
}

data class SyncAction(val relative: String, val copy: Boolean)
data class SyncDraft(val src: Source, val dst: Source, val from: File, val to: File, val actions: List<SyncAction>, val workspace: File)

fun ZipOutputStream.file(file: File, name: String, tick: () -> Unit) {
    require(name.split('/').all(::validLeaf))
    putNextEntry(ZipEntry(name))
    file.inputStream().use { it.transferChecked(this) { tick() } }
    closeEntry()
}

fun zipFolder(folder: File, to: File, progress: Progress) {
    to.outputStream().buffered().use { stream ->
        ZipOutputStream(stream).use { zip ->
            folder.walkTopDown().drop(1).forEach { file ->
                val rel = file.relativeTo(folder).invariantSeparatorsPath
                if (file.isDirectory) {
                    require(rel.split('/').all(::validLeaf))
                    zip.putNextEntry(ZipEntry("$rel/"))
                    zip.closeEntry()
                } else if (file.isFile) zip.file(file, rel) { progress("正在打包 $rel", null) }
            }
        }
    }
}
