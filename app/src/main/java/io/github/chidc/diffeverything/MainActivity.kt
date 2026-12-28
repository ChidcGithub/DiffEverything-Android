package io.github.chidc.diffeverything

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import java.io.File

val LocalHost = staticCompositionLocalOf<MainActivity> { error("Missing activity") }
val LocalModel = staticCompositionLocalOf<DiffModel> { error("Missing application model") }

class MainActivity : ComponentActivity() {
    private val vm by viewModels<DiffModel>()
    private val files = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { receive(it) }
    private val file = registerForActivityResult(ActivityResultContracts.OpenDocument()) { receive(listOfNotNull(it)) }
    private val tree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { receive(listOfNotNull(it)) }
    private val network = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val task = vm.pendingNetwork
        vm.pendingNetwork = null
        if (allowed && task != null) vm.runCompare(input = task)
        else if (!allowed) vm.error = "无法连接局域网设备。请在系统设置的应用权限中允许访问附近设备，或选择本地文件。"
    }
    fun requestNetwork() {
        if (android.os.Build.VERSION.SDK_INT >= 37)
            network.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
    }
    private val create = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val request = vm.pendingWrite
        vm.pendingWrite = null
        val uri = it.data?.data
        if (it.resultCode == RESULT_OK && request != null && uri != null) vm.saveTo(uri,request)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!vm.attached) {
            savedInstanceState?.getString("draft")?.let { runCatching { vm.resumeDraft(it) } }
            vm.attached = true
        }
        setContent {
            CompositionLocalProvider(LocalHost provides this, LocalModel provides vm) {
                DiffTheme(vm) { Shell(vm) }
            }
        }
        if (savedInstanceState == null) incoming(intent)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        vm.saveDraft()?.let { outState.putString("draft",it) }
    }
    override fun onResume() {
        super.onResume()
        vm.loadApps()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming(intent)
    }
    private fun incoming(intent: Intent?) {
        if (vm.work != null || intent == null) return
        when(intent.action) {
            "$packageName.APPS" -> {
                vm.restore(Recipe(options = vm.savedOptions))
                vm.quick = Quick.APPS
                vm.pickThenCompare = true
                vm.pickApp(Slot.LEFT)
            }
            "$packageName.SNAPSHOT" -> { vm.tab(Page.SNAPSHOTS); vm.showCapture() }
            "$packageName.TEXT" -> {
                vm.restore(Recipe(options = vm.savedOptions))
                vm.quick = Quick.TEXT
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val streams = if (intent.action == Intent.ACTION_SEND_MULTIPLE)
                    IntentCompat.getParcelableArrayListExtra(intent,Intent.EXTRA_STREAM,Uri::class.java).orEmpty()
                else listOfNotNull(IntentCompat.getParcelableExtra(intent,Intent.EXTRA_STREAM,Uri::class.java))
                val safe = streams.filter { it.scheme == "content" && it.authority != "$packageName.exports" }
                if (safe.isNotEmpty()) {
                    vm.loadDocuments(safe.take(2),"share",Slot.LEFT,true)
                    if (safe.size > 2) vm.notice("已选用前两个文件")
                } else {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                    if (text.isNotBlank()) {
                        val second = vm.recipe.left?.type == Origin.TEXT && vm.recipe.right == null
                        val src = Source(Origin.TEXT,if (second) "B.txt" else "A.txt", text)
                        vm.restore(if (second) vm.recipe.copy(right = src) else Recipe(left = src,options = vm.savedOptions))
                        vm.quick = Quick.TEXT
                    }
                }
            }
        }
    }

    private fun receive(values: List<Uri>) {
        if (values.size > 2) vm.notice("已选用前两个文件")
        val reason = vm.pendingPick
        val prior = vm.pendingFirst
        vm.pendingFirst = null
        if (reason == "pair-tree" || reason == "pair-file") {
            if (values.isEmpty()) return
            if (prior == null && values.size == 1) {
                // Hold the first selection until both sides are ready. Cancelling either
                // picker leaves the previous comparison and text drafts untouched.
                vm.pendingFirst = values.single()
                pick(Slot.RIGHT,reason)
                return
            }
            vm.loadDocuments((listOfNotNull(prior) + values).take(2),reason,Slot.LEFT)
        } else vm.loadDocuments(values.take(2),reason,vm.pendingSlot,reason == "apk")
    }

    fun pick(where: Slot, reason: String = "file", multiple: Boolean = false) {
        vm.overlay = Overlay.NONE
        if (where != Slot.RIGHT || !reason.startsWith("pair-")) vm.pendingFirst = null
        vm.pendingPick = reason
        vm.pendingSlot = where
        val types = when {
            reason == "apk" -> arrayOf("application/vnd.android.package-archive","application/octet-stream","application/zip")
            vm.recipe.task == Task.IMAGE && reason == "file" -> arrayOf("image/*")
            vm.recipe.task == Task.VISUAL && reason == "file" -> arrayOf("application/pdf")
            else -> arrayOf("*/*")
        }
        runCatching {
            if (reason == "tree" || reason == "pair-tree") tree.launch(null)
            else if (multiple) files.launch(types) else file.launch(types)
        }.onFailure { vm.pendingFirst = null; vm.error = it.localizedMessage }
    }

    fun choose(where: Slot, quick: Boolean) {
        val r = vm.recipe
        when (r.task) {
            Task.SYNC -> pick(where,"tree")
            Task.VISUAL,Task.IMAGE,Task.OCR -> pick(where,"file", where == Slot.LEFT && r.right == null)
            Task.GIT -> vm.showSources(where)
            Task.APPLY -> if (where == Slot.RIGHT) pick(where) else vm.showSources(where)
            Task.DIFF -> {
                if (!quick || vm.source(where) != null) vm.showSources(where)
                else when(vm.quick) {
                    Quick.APPS -> vm.pickApp(where)
                    Quick.FILES -> pick(where,"file",where == Slot.LEFT && r.right == null)
                    Quick.TEXT -> vm.edit(where,Origin.TEXT)
                    Quick.OTHER -> vm.showSources(where)
                }
            }
            else -> vm.showSources(where)
        }
    }
    fun start() {
        val r = vm.recipe
        if (r.complete) vm.runCompare()
        else {
            vm.pickThenCompare = true
            choose(when { r.left == null -> Slot.LEFT; r.right == null -> Slot.RIGHT; else -> Slot.BASE },true)
        }
    }

    fun save(request: WriteRequest) {
        vm.overlay = Overlay.NONE
        vm.pendingWrite = request
        create.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = request.mime
            putExtra(Intent.EXTRA_TITLE,request.name)
        })
    }
    fun save(file: File) = save(fileRequest(file))

    private fun openShare(files: List<File>, mime: String) {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(this,"$packageName.exports",it) })
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM,uris[0])
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris)
            clipData = ClipData.newRawUri(files[0].name,uris[0]).also { clip ->
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send,"分享"))
    }
    fun share(request: WriteRequest) {
        vm.overlay = Overlay.NONE
        vm.launchWork("正在准备分享", { p ->
            val folder = File(cacheDir,"share/${uid()}").apply { mkdirs() }
            File(folder,cleanLeaf(request.name)).also { dst -> dst.outputStream().use { request.writer(it,p) } }
        }) { openShare(listOf(it),request.mime) }
    }
    fun share(file: File) = share(fileRequest(file))
    fun externalCompare() {
        val r = vm.recipe
        val inputs = listOfNotNull(r.left,r.right)
        if (inputs.size != 2 || inputs.any { it.type == Origin.LINK }) {
            vm.notice("请先选择两个本地输入")
            return
        }
        vm.launchWork("正在准备两份输入", { p ->
            val share = File(cacheDir,"share/${uid()}").apply { mkdirs() }
            inputs.mapIndexed { index, src ->
                val folder = File(share, if (index == 0) "A" else "B")
                val file = vm.docs.materialize(src,folder,vm.packages,p)
                when {
                    file.isDirectory -> File(folder,"${folder.name}.zip").also { zipFolder(file,it,p) }
                    src.isApp -> file.copyTo(File(folder,cleanLeaf("${src.value}.apk")))
                    else -> file
                }
            }
        }) { openShare(it,"*/*") }
    }
    fun packageDetails(id: String) {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,"package:$id".toUri())) }
            .onFailure { vm.notice("系统无法打开应用详情") }
    }
}
fun mime(file: File) = when(file.extension.lowercase()) {
    "apk" -> "application/vnd.android.package-archive"
    "html" -> "text/html"
    "json" -> "application/json"
    "txt","diff","ansi" -> "text/plain"
    "md" -> "text/markdown"
    "png" -> "image/png"
    "pdf" -> "application/pdf"
    "zip" -> "application/zip"
    else -> "application/octet-stream"
}
fun fileRequest(file: File) = WriteRequest(file.name,mime(file)) { out,p ->
    file.inputStream().use { src -> src.transferChecked(out) { n ->
        p("${file.name} · ${bytes(n)}", n.toFloat() / file.length().coerceAtLeast(1)) } }
}
fun textRequest(name: String,text: String) = WriteRequest(name,mime(File(name))) { out,_ -> out.write(text.toByteArray()) }
