package io.github.chidc.diffeverything

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class NeedsApproval(message: String) : IllegalStateException(message)

class Engine(private val app: Context, private val packages: Packages, private val documents: Documents, private val history: History) {
    private val bin get() = File(app.applicationInfo.nativeLibraryDir, "libdiff.so")
    private val ocr get() = File(app.applicationInfo.nativeLibraryDir, "libocr.so")
    private val scratch get() = File(app.cacheDir, "jobs").apply { mkdirs() }
    private val terminal = Regex("\u001b\\[[0-9;?]*[a-zA-Z]")
    private val sensitiveLink = Regex("""([a-zA-Z]+://[^\s?]+)\?[^\s]+""")
    private fun clean(text: String) = text.replace(terminal, "").replace(sensitiveLink, "$1").trim()
    fun resetScratch() { scratch.listFiles().orEmpty().forEach { it.deleteRecursively() } }

    private fun runNative(
        args: List<String>, work: File, stdout: File, env: Map<String, String>, progress: Progress, timeout: Long = 0
    ): Int {
        require(bin.canExecute()) { "无法打开原生引擎。请检查安装包与设备架构是否匹配。" }
        val stderr = File(work, "log.txt")
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
            .directory(work).redirectOutput(stdout).redirectError(stderr)
        pb.environment().apply {
            put("TMPDIR", work.absolutePath)
            put("HOME", work.absolutePath)
            put("LC_ALL", "C.UTF-8")
            put("NO_COLOR", "1")
            putAll(env)
        }
        val process = pb.start()
        val start = System.currentTimeMillis()
        try {
            process.outputStream.close()
            while (!process.waitFor(180, TimeUnit.MILLISECONDS)) {
                val last = clean(stderr.tailText(2048)).split('\r','\n').lastOrNull { it.isNotBlank() }
                val seconds = (System.currentTimeMillis() - start) / 1000
                val msg = if (last.isNullOrBlank()) "引擎分析中 · ${seconds} 秒" else last.take(125)
                progress(msg, null)
                if (timeout > 0 && seconds > timeout) error("远程操作超时，请检查连接或调整设置")
            }
            val status = process.exitValue()
            if (status !in setOf(0, 1, 3)) {
                val err = clean(stderr.tailText(5000)).replace(work.path,"").takeLast(1750)
                if ("rerun with -y" in err || "requires confirmation" in err || "pass -y" in err) {
                    throw NeedsApproval(err)
                }
                val msg = when {
                    status == 137 || status == 9 -> "系统中止了分析。请尝试精简模式，或调低并发数和展开限制。"
                    "No space left" in err -> "可用空间不足，请清理存储后重试。"
                    err.isBlank() -> "引擎退出，状态码 $status"
                    else -> err
                }
                error(msg)
            }
            return status
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(2,TimeUnit.SECONDS)
            }
        }
    }

    fun help(kind: String, format: String = "", progress: Progress): String {
        val work = File(scratch, uid()).apply { mkdirs() }
        try {
            val out = File(work,"help.txt")
            val args = when(kind) {
                "version" -> listOf("--version")
                "help" -> listOf("--help")
                "eggs" -> listOf("--eggs")
                else -> if (format.isBlank()) listOf("--support") else listOf("--support=$format")
            }
            runNative(args, work, out, emptyMap(), progress)
            return out.readText()
        } finally { work.deleteRecursively() }
    }

    private fun tlsRoots(work: File): File {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val file = File(work,"trust.pem")
        file.bufferedWriter().use { writer ->
            factory.trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }.forEach {
                writer.appendLine("-----BEGIN CERTIFICATE-----")
                writer.appendLine(Base64.encodeToString(it.encoded, Base64.NO_WRAP).chunked(64).joinToString("\n"))
                writer.appendLine("-----END CERTIFICATE-----")
            }
        }
        return file
    }

    private fun setupOcr(recipe: Recipe, work: File, args: MutableList<String>, env: MutableMap<String,String>, progress: Progress) {
        val folder = File(work,"tessdata").apply { mkdirs() }
        val lang = recipe.options["ocr-language"]
        require(lang.matches(Regex("[A-Za-z0-9_-]+(\\+[A-Za-z0-9_-]+)*"))) { "请输入语言代码，如 chi_sim+eng" }
        recipe.tessdata?.let { src ->
            val file = documents.materialize(src,File(work,"model"),packages,progress)
            require(file.isFile && file.name.endsWith(".traineddata")) { "请选择 .traineddata 模型" }
            file.copyTo(File(folder,file.name))
        }
        lang.split('+').distinct().forEach {
            val file = File(folder,"$it.traineddata")
            if (!file.exists()) {
                require(it in setOf("chi_sim","eng")) { "需要导入 $it.traineddata" }
                app.assets.open("tessdata/${file.name}").use { src -> file.outputStream().use { src.copyTo(it) } }
            }
        }
        args += listOf("--tesseract", ocr.path, "--tessdata", folder.path)
        env["DE_OCR_GRAY"] = "1"
    }

    fun compare(recipe: Recipe, login: Login, progress: Progress): ResultData {
        check(recipe.complete) { "请选择两边的输入" }
        val started = System.currentTimeMillis()
        val id = uid()
        val work = File(scratch,id).apply { mkdirs() }
        val out = history.folder(id).apply { mkdirs() }
        var completed = false
        var sync: SyncDraft? = null
        try {
            val opts = recipe.options
            val task = recipe.task
            val args = opts.args(task).toMutableList()
            if (task in setOf(Task.PATCH,Task.APPLY) && opts["patch-format"] == "hdiff") {
                val tool = if (task == Task.PATCH) "hdiffz" else "hpatchz"
                val binary = File(app.applicationInfo.nativeLibraryDir,"lib$tool.so")
                require(binary.canExecute()) { "无法打开 $tool，请检查安装包" }
                args += listOf("--$tool",binary.absolutePath)
            }
            val env = mutableMapOf<String,String>()
            val isRemote = recipe.sources.any { it.type == Origin.LINK }
            if (isRemote) {
                if (login.user.isNotBlank()) env["DE_USER"] = login.user
                if (login.password.isNotBlank()) env["DE_PASSWORD"] = login.password
                env["SSL_CERT_FILE"] = tlsRoots(work).path
                if (login.user.isNotBlank() || login.password.isNotBlank()) {
                    require(recipe.sources.filter { it.type == Origin.LINK }.map { validateUrl(it.value) }
                        .map { Triple(it.scheme,it.host,it.port) }.distinct().size == 1) {
                        "登录信息只可发送给同一台服务器。请先将另一边保存到本地。"
                    }
                    require(recipe.sources.none { it.type == Origin.LINK && validateUrl(it.value).scheme in listOf("http","webdav","git") }) {
                        "发送登录信息时请使用加密连接"
                    }
                }
            }
            if (recipe.left != null && recipe.right != null && task == Task.SYNC) documents.requireDistinct(recipe.left,recipe.right)
            fun stage(src: Source, name: String): String {
                if (src.type == Origin.LINK) {
                    validateUrl(src.value)
                    return src.value
                }
                val file = documents.materialize(src, File(work,name),packages,progress)
                if (name == "A" || name == "B") {
                    val record = when(src.type) {
                        Origin.APP -> runCatching { packages.open(src.value) }.getOrNull()
                        Origin.ARCHIVED -> packages.read(src.snapshot).apps.find { it.id == src.value }
                        else -> if (file.isFile && file.extension.equals("apk", true)) packages.inspect(file) else null
                    }
                    record?.let { File(out, "app-${name.lowercase()}.json").writeText(it.encode().toString()) }
                    if ((task == Task.OCR || task == Task.VISUAL) && file.isFile && (
                        file.extension.equals("pdf",true) || file.inputStream().use { f ->
                            val signature = ByteArray(5)
                            f.read(signature) == 5 && signature.contentEquals("%PDF-".toByteArray())
                        })) {
                        documents.renderPdf(file, opts["pdf-dpi"].toIntOrNull() ?: if (task == Task.OCR) 180 else 100,
                            if (opts.on("no-limits")) Int.MAX_VALUE else opts["pdf-max-pages"].toIntOrNull() ?: 50, progress)
                    }
                }
                return file.absolutePath
            }
            val left = recipe.left?.let { stage(it,"A") }.orEmpty()
            val right = recipe.right?.let { stage(it,"B") }.orEmpty()
            if (task != Task.BENCH) {
                args += left
                if (task != Task.APPLY) args += right
            }
            val a = File(left)
            val b = File(right)
            val folderOutput = File(work,"output")
            val stdout = File(out, if (recipe.isReport) "report.json" else if (task == Task.SYNC) "plan.json" else "result.txt")
            if (recipe.isReport) {
                args += listOf("--format","json","--save-session", File(work,"native-session.json").path)
                env["DE_EXPORT_DIR"] = out.path
                env["DE_LABEL_A"] = recipe.left!!.title
                env["DE_LABEL_B"] = recipe.right!!.title
                recipe.mapping?.let { args += listOf("--mapping", stage(it,"mapping")) }
            }
            if (isRemote) recipe.known?.let {
                val file = File(stage(it,"known"))
                args += listOf("--sftp-known-hosts", file.path)
                file.copyTo(File(work,".ssh/known_hosts"))
            }
            if (task == Task.VISUAL || task == Task.OCR) {
                env["DE_PDF_RENDERER"] = "1"
                args += listOf("--pdftoppm", bin.path)
                if (task == Task.OCR) setupOcr(recipe,work,args,env,progress)
                else args += listOf("--pdf-output-dir",File(out,"pages").path)
            }
            when(task) {
                Task.IMAGE -> args += listOf("--image-heatmap",File(out,"heatmap.png").path,
                    "--image-side-by-side", File(out,"comparison.png").path)
                Task.MERGE -> args += listOf("--base",stage(requireNotNull(recipe.base),"base"),
                    "--merge-output", if (a.isDirectory) folderOutput.path else File(out,"merged.txt").path)
                Task.SYNC -> args += listOf("--format","json")
                Task.PATCH -> args += listOf("--patch-output",File(out,"result.patch").path)
                Task.APPLY -> args += listOf("--apply-patch",right,"--merge-output",
                    if (a.isDirectory) folderOutput.path else File(out,"patched.bin").path)
                else -> Unit
            }
            progress("正在运行 ${task.title}", null)
            val status = runNative(args, work, stdout, env, progress,
                if (isRemote) (opts["download-timeout"].toLongOrNull() ?: 600) * 2 + 600 else 0)
            if (folderOutput.isDirectory) zipFolder(folderOutput,File(out,"result.zip"),progress)
            if (task == Task.SYNC) {
                val plan = JSONObject(stdout.readText())
                val forward = opts["sync"].endsWith("left-to-right")
                val from = if (forward) a else b
                val to = if (forward) b else a
                val actions = plan.objects("actions").map {
                    SyncAction(it.getString("relative"), it.getString("action") == "copy")
                }
                for (key in listOf("left","right")) plan.put(key,if (key == "left") recipe.left!!.title else recipe.right!!.title)
                plan.objects("actions").forEach { obj -> listOf("from","to","path").forEach { obj.remove(it) } }
                stdout.writeText(plan.toString(2))
                if (actions.isNotEmpty()) sync = SyncDraft(if (forward) recipe.left!! else recipe.right!!,
                    if (forward) recipe.right!! else recipe.left!!, from, to, actions, work)
            }
            val summaryFile = File(out,"summary.json")
            if (recipe.isReport) require(summaryFile.isFile && stdout.length() > 2) { "引擎没有返回完整的报告" }
            val summary = if (summaryFile.isFile) summaryFile.readReportSummary() else JSONObject()
            val nativeSession = File(work,"native-session.json")
            if (nativeSession.isFile) {
                val s = JSONObject(nativeSession.readText())
                s.put("left",recipe.left?.title)
                s.put("right",recipe.right?.title)
                val config = s.optJSONObject("options")
                listOf("pdf_visual","pdf_visual_output","mapping","ocr","decompile").forEach { config?.put(it,JSONObject.NULL) }
                File(out,"desktop-session.json").writeText(s.toString(2))
            }
            val resultStatus = when {
                recipe.isReport -> summary.getString("status")
                task == Task.MERGE && status == 1 -> "conflict"
                task == Task.SYNC -> if (status == 0) "equal" else "plan"
                else -> "done"
            }
            val entry = Entry(id, task, recipe.left?.title ?: task.title, recipe.right?.title.orEmpty(), started,
                resultStatus,summary.optString("verdict"),summary.optString("completeness", if (status == 3) "truncated" else "complete"),
                System.currentTimeMillis() - started, packageId = recipe.left?.packageName.orEmpty(),
                otherId = recipe.right?.packageName.orEmpty())
            // A one-time approval must not silently carry over to a replay.
            File(out,"session.json").writeText(recipe.copy(options = opts.flag("yes",false)).encode().toString(2))
            history.save(entry)
            val result = history.load(entry,sync,summary.takeIf { recipe.isReport })
            completed = true
            return result
        } finally {
            if (sync == null || !completed) work.deleteRecursively()
            if (!completed) out.deleteRecursively()
        }
    }

    fun applySync(result: ResultData, progress: Progress): ResultData {
        val draft = requireNotNull(result.sync) { "计划已过期，请重新生成" }
        val backup = File(result.directory,"backup.zip")
        documents.applySync(draft,backup,progress)
        val updated = result.entry.copy(status = "synced")
        history.save(updated)
        draft.workspace.deleteRecursively()
        return history.load(updated)
    }
}
