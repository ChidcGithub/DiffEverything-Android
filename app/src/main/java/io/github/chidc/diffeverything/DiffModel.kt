package io.github.chidc.diffeverything

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.net.toUri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipOutputStream

enum class Page {
    HOME, SNAPSHOTS, TOOLS, HISTORY, TASK, OPTIONS, PICK_APP, EDIT, SETTINGS, RESULT,
    SNAPSHOT, DELTA, APP_CHANGE, HELP, FILE, ABOUT
}
enum class Overlay { SOURCE, CAPTURE, SELECT_SNAPSHOT, ARCHIVED, EXPORT, VERSIONS, EXAMPLE, APP_MENU, NONE }
enum class Quick(val title: String) { APPS("应用"), FILES("文件"), TEXT("文本"), OTHER("更多") }

data class ActivityState(val title: String, val message: String = "", val fraction: Float? = null)
data class Ask(val title: String, val body: String, val action: String, val onConfirm: () -> Unit)
data class EditName(val title: String, val initial: String, val action: (String) -> Unit)
data class WriteRequest(val name: String, val mime: String, val writer: (java.io.OutputStream, Progress) -> Unit)

class DiffModel(application: Application) : AndroidViewModel(application) {
    val packages = Packages(application)
    val docs = Documents(application)
    val history = History(File(application.filesDir, "history"))
    val engine = Engine(application, packages, docs, history)
    private val prefs = application.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var theme by mutableStateOf(prefs.getString("theme","system") ?: "system")
    var dynamic by mutableStateOf(prefs.getBoolean("dynamic",false))
    var motion by mutableStateOf(prefs.getBoolean("motion",true))
    var savedOptions by mutableStateOf(runCatching {
        Options.parse(JSONObject(prefs.getString("options","{}") ?: "{}"))
    }.getOrDefault(Options()))
    var page by mutableStateOf(Page.HOME)
        private set
    val stack = mutableStateListOf<Page>()
    var backwards by mutableStateOf(false)
    var overlay by mutableStateOf(Overlay.NONE)
    var recipe by mutableStateOf(Recipe(options = savedOptions))
    var quick by mutableStateOf(Quick.APPS)
    private var draftInputs = Pair<Source?,Source?>(null,null)
    private var homeDraft: Recipe? = null
    var editingDefaults by mutableStateOf(savedOptions)
    var attached = false
    var login by mutableStateOf(Login())
    var slot by mutableStateOf(Slot.LEFT)
    var editor by mutableStateOf(Origin.TEXT)
    var pickThenCompare = false
    var apps by mutableStateOf<List<AppRecord>>(emptyList())
    var loadingApps by mutableStateOf(true)
    var snaps by mutableStateOf<List<SnapshotInfo>>(emptyList())
    var entries by mutableStateOf<List<Entry>>(emptyList())
    var storage by mutableStateOf(0L to 0L)
    var active by mutableStateOf<AppSnapshot?>(null)
    var archived by mutableStateOf<AppSnapshot?>(null)
    var delta by mutableStateOf<SnapshotDiff?>(null)
    var change by mutableStateOf<PackageChange?>(null)
    var result by mutableStateOf<ResultData?>(null)
    var menuApp by mutableStateOf<AppRecord?>(null)
    var versions by mutableStateOf<List<Version>>(emptyList())
    var help by mutableStateOf("")
    var helpTitle by mutableStateOf("")
    var preview by mutableStateOf<File?>(null)
    var work by mutableStateOf<ActivityState?>(null)
    var error by mutableStateOf<String?>(null)
    var ask by mutableStateOf<Ask?>(null)
    var editName by mutableStateOf<EditName?>(null)
    var pendingWrite: WriteRequest? = null
    var pendingPick: String = ""
    var pendingFirst: Uri? = null
    var pendingSlot: Slot = Slot.LEFT
    var pendingQuick by mutableStateOf(false)
    var pendingNetwork: Recipe? = null
    var requestNetwork by mutableStateOf(false)
    var snapshotFrom: String? = null
    var singleCapture: AppRecord? = null
    var exportChange by mutableStateOf(false)
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 10)
    private var runner: Job? = null
    private var approvalInput: Recipe? = null
    private var appScan: Job? = null

    init {
        refresh()
        loadApps()
        viewModelScope.launch(Dispatchers.IO) {
            val shared = File(application.cacheDir,"share")
            shared.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }
                ?.forEach { it.deleteRecursively() }
            val old = File(application.cacheDir,"jobs")
            old.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60_000L }
                ?.forEach { it.deleteRecursively() }
        }
    }

    fun notice(msg: String) { notices.tryEmit(msg) }
    fun saveAppearance() {
        prefs.edit().putString("theme",theme).putBoolean("dynamic",dynamic).putBoolean("motion",motion).apply()
    }
    fun defaults(value: Options) {
        val previous = savedOptions
        savedOptions = value.flag("yes",false)
        if (recipe.options == previous) recipe = recipe.copy(options = savedOptions)
        if (homeDraft?.options == previous) homeDraft = homeDraft?.copy(options = savedOptions)
        prefs.edit().putString("options",savedOptions.encode().toString()).apply()
        notice("已保存默认设置")
    }
    fun loadApps() {
        if (appScan?.isActive == true) return
        appScan = viewModelScope.launch {
            loadingApps = true
            try {
                apps = withContext(Dispatchers.IO) { packages.installed() }
            } catch (e: Exception) {
                if (e !is CancellationException) error = "无法载入应用列表 · ${e.localizedMessage}"
            } finally { loadingApps = false }
        }
    }
    fun refresh() {
        viewModelScope.launch {
            val (s,h,used) = withContext(Dispatchers.IO) {
                Triple(packages.snapshots(),history.list(),packages.usedBytes() to history.bytesUsed())
            }
            snaps = s
            entries = h
            storage = used
        }
    }
    fun <T> launchWork(title: String, block: (Progress) -> T, finish: (T) -> Unit = {}) {
        if (runner?.isActive == true) return
        work = ActivityState(title)
        runner = viewModelScope.launch {
            val owner = currentCoroutineContext()
            var lastTime = 0L
            val update: Progress = { msg, frac ->
                owner.ensureActive()
                val now = SystemClock.elapsedRealtime()
                if (now - lastTime > 85 || frac == 1f) {
                    lastTime = now
                    work = ActivityState(title,msg,frac?.coerceIn(0f,1f))
                }
            }
            try {
                val value = withContext(Dispatchers.IO) { block(update) }
                finish(value)
            } catch (e: CancellationException) {
                notice("操作已取消")
            } catch (e: NeedsApproval) {
                val retry = approvalInput ?: recipe
                ask = Ask("需要确认", "输入可能包含受保护的软件，或远程文件超过 100 MB。继续前请确认来源及使用权限。\n\n${e.message}",
                    "仅本次继续") { runCompare(true,retry) }
            } catch (e: Throwable) {
                error = when(e) {
                    is SecurityException -> "当前授权无法读取或修改所选文件。请通过系统选择器重新选择。"
                    is OutOfMemoryError -> "可用内存不足，请减少并发或使用精简模式。"
                    else -> e.localizedMessage?.take(2000) ?: "操作未完成 · ${e.javaClass.simpleName}"
                }
            } finally {
                approvalInput = null
                work = null
                refresh()
            }
        }
    }
    fun cancel() { runner?.cancel() }

    // An unconfirmed sync plan owns private, potentially very large copies of
    // the two trees. Keep them while viewing a child screen, not in history.
    private fun discardPlan() {
        val current = result ?: return
        val draft = current.sync ?: return
        if (work != null) return
        result = current.copy(sync = null)
        viewModelScope.launch(Dispatchers.IO) { draft.workspace.deleteRecursively() }
    }

    fun to(target: Page) {
        overlay = Overlay.NONE
        if (target == page) return
        if (page == Page.SETTINGS && target == Page.OPTIONS) editingDefaults = savedOptions
        backwards = false
        stack.add(page)
        page = target
    }
    fun tab(target: Page) {
        discardPlan()
        pickThenCompare = false
        pendingQuick = false
        overlay = Overlay.NONE
        backwards = false
        stack.clear()
        page = target
        if (target == Page.HOME && recipe.task != Task.DIFF) {
            recipe = homeDraft ?: Recipe(options = savedOptions)
            homeDraft = null
            login = Login()
        }
        if (target in listOf(Page.HISTORY,Page.SNAPSHOTS,Page.SETTINGS)) refresh()
        if (target == Page.SNAPSHOTS) loadApps()
    }
    fun switchQuick(value: Quick) {
        if (quick == value) return
        pickThenCompare = false
        pendingQuick = false
        if (value == Quick.TEXT || quick == Quick.TEXT) {
            val current = recipe.left to recipe.right
            recipe = recipe.copy(left = draftInputs.first, right = draftInputs.second)
            draftInputs = current
        }
        quick = value
    }
    fun saveDraft(): String? {
        fun allowed(r: Recipe) = r.sources.none { it.type == Origin.LINK || it.value.length > 48_000 }
        if (!allowed(recipe)) return null
        val draft = Recipe(left = draftInputs.first,right = draftInputs.second)
        return json("r" to recipe.encode(),"quick" to quick.name, "pick" to pendingPick,"slot" to pendingSlot.name,
            "alternate" to draft.takeIf(::allowed)?.encode(),"home" to homeDraft?.takeIf(::allowed)?.encode(),
            "first" to pendingFirst?.toString())
            .toString().takeIf { it.length < 80_000 }
    }
    fun resumeDraft(text: String) {
        val data = JSONObject(text)
        val active = Recipe.parse(data.getJSONObject("r"))
        restore(active)
        quick = Quick.valueOf(data.getString("quick"))
        pendingPick = data.optString("pick")
        pendingFirst = data.optNullable("first")?.let(Uri::parse)
        pendingSlot = Slot.valueOf(data.getString("slot"))
        homeDraft = data.optJSONObject("home")?.let(Recipe::parse)
        data.optJSONObject("alternate")?.let(Recipe::parse)?.let { draftInputs = it.left to it.right }
    }
    fun back() {
        if (overlay != Overlay.NONE) { overlay = Overlay.NONE; return }
        if (page == Page.RESULT) discardPlan()
        backwards = true
        pendingQuick = false
        val previous = stack.removeLastOrNull()
        if (previous == null) tab(Page.HOME) else page = previous
        pickThenCompare = false
    }
    fun tool(task: Task) {
        if (task == Task.BENCH) {
            ask = Ask("运行性能测试", "使用原项目的 13 组样本预热并重复测试。测试可能持续数分钟，期间请保持应用在前台。","运行") {
                if (recipe.task == Task.DIFF) homeDraft = recipe
                recipe = Recipe(task = Task.BENCH)
                runCompare()
            }
            return
        }
        if (recipe.task == Task.DIFF && task != Task.DIFF) homeDraft = recipe
        recipe = Recipe(task, options = savedOptions)
        login = Login()
        to(if (task == Task.DIFF) Page.HOME else Page.TASK)
    }
    fun source(where: Slot = slot) = when(where) {
        Slot.LEFT -> recipe.left
        Slot.RIGHT -> recipe.right
        Slot.BASE -> recipe.base
        Slot.MAPPING -> recipe.mapping
        Slot.KNOWN -> recipe.known
        Slot.TESSDATA -> recipe.tessdata
    }
    fun pickApp(where: Slot) {
        slot = where
        loadApps()
        to(Page.PICK_APP)
    }
    fun edit(where: Slot, kind: Origin) {
        slot = where
        editor = kind
        to(Page.EDIT)
    }
    fun showSources(where: Slot) {
        slot = where
        overlay = Overlay.SOURCE
    }
    fun setSource(where: Slot, source: Source?, fromPicker: Boolean = false) {
        val auto = pickThenCompare
        overlay = Overlay.NONE
        if (fromPicker && page in listOf(Page.PICK_APP,Page.EDIT)) back()
        recipe = recipe.with(where, source)
        pickThenCompare = auto && source != null
        if (pickThenCompare) pendingQuick = true
    }
    fun chooseApp(record: AppRecord, where: Slot = slot) {
        setSource(where,Source.app(record),fromPicker = true)
    }
    fun runCompare(approved: Boolean = false, input: Recipe = recipe) {
        if (!input.complete || runner?.isActive == true) return
        pickThenCompare = false
        pendingQuick = false
        if (Build.VERSION.SDK_INT >= 37 && input.localTarget &&
            getApplication<Application>().checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            pendingNetwork = input
            requestNetwork = true
            return
        }
        val current = input.copy(options = input.options.flag("yes",approved))
        approvalInput = input
        val access = if (input === recipe) login else Login()
        launchWork(current.task.title, { progress -> engine.compare(current,access,progress) }) {
            result = it
            login = Login()
            recipe = recipe.copy(options = recipe.options.flag("yes",false))
            to(Page.RESULT)
        }
    }

    fun load(entry: Entry) {
        launchWork("正在读取报告", { history.load(entry) }) {
            result = it
            to(Page.RESULT)
        }
    }
    fun togglePin(entry: Entry) {
        val updated = entry.copy(pinned = !entry.pinned)
        launchWork("正在保存", { history.save(updated) }) {
            if (result?.entry?.id == entry.id) result = result?.copy(entry = updated)
        }
    }
    fun remove(entry: Entry) {
        ask = Ask("删除这条记录？", "会删除本地报告和相关输出文件，原始输入不受影响。","删除") {
            launchWork("正在删除", { history.delete(entry.id) }) {
                if (page == Page.RESULT) back()
            }
        }
    }
    fun restore(session: Recipe) {
        if (session.task != Task.DIFF && recipe.task == Task.DIFF) homeDraft = recipe
        if (session.task == Task.DIFF) {
            homeDraft = null
            draftInputs = null to null
        }
        tab(if (session.task == Task.DIFF) Page.HOME else Page.TOOLS)
        login = Login()
        recipe = session.copy(options = session.options.flag("yes", false))
        if (session.task == Task.DIFF) {
            val pair = listOfNotNull(session.left,session.right)
            quick = when {
                pair.all { it.isApp } -> Quick.APPS
                pair.all { it.type == Origin.TEXT } -> Quick.TEXT
                pair.all { it.type == Origin.FILE } -> Quick.FILES
                else -> Quick.OTHER
            }
        }
        if (session.task != Task.DIFF) to(Page.TASK)
    }
    fun sync(data: ResultData) {
        val draft = data.sync ?: return
        val copies = draft.actions.count { it.copy }
        val deletes = draft.actions.size - copies
        ask = Ask("确认写入「${draft.dst.name}」？",
            "将从「${draft.src.name}」复制 $copies 个文件，删除 $deletes 个文件。原有内容会先备份到本条记录的 backup.zip。请保持应用在前台。", "备份并同步") {
            launchWork("正在同步", { engine.applySync(data,it) }) {
                result = it
                notice("已完成同步")
            }
        }
    }
    fun viewFile(file: File) { preview = file; to(Page.FILE) }

    fun showVersions(app: AppRecord) {
        overlay = Overlay.NONE
        pickThenCompare = false
        launchWork("正在查找历史版本", { p -> packages.versions(app.id,p) }) {
            menuApp = app
            versions = it
            overlay = Overlay.VERSIONS
        }
    }
    fun compareVersion(app: AppRecord, a: Version, b: Version?, split: Boolean) {
        overlay = Overlay.NONE
        val part = if (split) "*" else "base.apk"
        fun source(v: Version) = Source.app(app,v.snapshot.id,part).copy(remark = v.name)
        runCompare(input = Recipe(left = source(a),right = b?.let(::source) ?: Source.app(app,part = part),
            options = savedOptions))
    }
    fun showCapture(app: AppRecord? = null) {
        singleCapture = app
        overlay = Overlay.CAPTURE
    }
    fun capture(name: String, mode: Capture) {
        val app = singleCapture
        overlay = Overlay.NONE
        launchWork("正在创建快照", { progress ->
            packages.capture(name,mode,true,progress,app?.let { setOf(it.id) })
        }) {
            active = it
            tab(Page.SNAPSHOTS)
            to(Page.SNAPSHOT)
        }
    }
    fun openSnapshot(id: String, forArchive: Boolean = false) {
        overlay = Overlay.NONE
        launchWork("正在读取快照", { packages.read(id) }) {
            if (forArchive) {
                archived = it
                overlay = Overlay.ARCHIVED
            } else {
                active = it
                to(Page.SNAPSHOT)
            }
        }
    }
    fun compareSnapshots(first: String, second: String? = null, appId: String = "") {
        overlay = Overlay.NONE
        launchWork(if (second == null) "正在核对当前应用" else "正在对比快照", { progress ->
            val a = packages.read(first).focused(appId)
            val b = second?.let { packages.read(it) } ?: packages.capture("当前设备",
                if (a.info.hashed > 0) Capture.HASH else Capture.METADATA, false, progress,
                a.scope.takeIf { it.isNotEmpty() }?.let(::setOf))
            SnapshotDiff.scoped(a,b,second == null,appId).also { it.items }
        }) {
            delta = it
            to(Page.DELTA)
        }
    }
    fun openChange(item: PackageChange) {
        change = item
        to(Page.APP_CHANGE)
    }
    fun compareArchived(before: AppRecord, after: AppRecord, a: String, b: String = "", part: String = "base.apk") {
        val live = if (b.isBlank()) apps.find { it.id == after.id } ?: after else after
        val session = Recipe(left = Source.app(before,a,part), right = Source.app(live,b,part), options = savedOptions)
        runCompare(input = session)
    }
    fun remove(s: SnapshotInfo) {
        ask = Ask("删除快照？","将删除「${s.name}」和仅由这份快照保留的 APK。该操作无法撤销。","删除") {
            launchWork("正在删除快照", { packages.remove(s.id) }) {
                if (page == Page.SNAPSHOT) back()
            }
        }
    }
    fun rename(s: SnapshotInfo) {
        editName = EditName("快照名称",s.name) { name ->
            launchWork("正在重命名", { packages.rename(s.id,name); packages.read(s.id) }) {
                if (active?.info?.id == s.id) active = it
            }
        }
    }

    fun showHelp(kind: String, query: String = "") {
        launchWork("正在读取引擎信息", { engine.help(kind,query,it) }) {
            help = it
            helpTitle = when(kind) {
                "version" -> "引擎版本"
                "help" -> "命令行参数"
                "eggs" -> BuildConfig.ENGINE_CODENAME
                else -> if (query.isBlank()) "支持的格式" else query
            }
            to(Page.HELP)
        }
    }

    fun loadDocuments(items: List<Uri>, reason: String, where: Slot, compareInstalled: Boolean = false) {
        if (items.isEmpty()) { pickThenCompare = false; return }
        overlay = Overlay.NONE
        val uri = items.first()
        val isTree = reason == "tree" || reason == "pair-tree"
        if (reason !in setOf("snapshot","session","share"))
            items.forEach { docs.persist(it,isTree && recipe.task == Task.SYNC) }
        when (reason) {
            "snapshot" -> launchWork("正在导入快照", { p -> docs.input(uri).use { packages.import(it,p) } }) {
                active = it
                tab(Page.SNAPSHOTS)
                to(Page.SNAPSHOT)
            }
            "session" -> launchWork("正在导入会话", {
                val json = docs.input(uri).use { JSONObject(it.boundedText(12L * 1024 * 1024)) }
                val restored = Recipe.imported(json)
                val allowed = getApplication<Application>().contentResolver.persistedUriPermissions
                    .filter { it.isReadPermission }.associateBy { it.uri.toString() }
                fun checked(s: Source?): Source? {
                    if (s == null) return null
                    return when(s.type) {
                        Origin.FILE,Origin.TREE -> {
                            val grant = allowed[s.value] ?: return null
                            if (restored.task == Task.SYNC && !grant.isWritePermission) return null
                            runCatching { docs.describe(s.value.toUri(),s.type == Origin.TREE) }.getOrNull()
                        }
                        Origin.LINK -> Source(Origin.LINK,publicUrl(s.value),publicUrl(s.value))
                        Origin.APP -> runCatching { Source.app(packages.open(s.value),part=s.part) }.getOrNull()
                        Origin.ARCHIVED -> runCatching {
                            val app = packages.read(s.snapshot).apps.first { it.id == s.value && it.retained }
                            Source.app(app,s.snapshot,s.part)
                        }.getOrNull()
                        else -> s
                    }
                }
                restored.copy(left = checked(restored.left),right = checked(restored.right),base = checked(restored.base),
                    mapping = checked(restored.mapping),known = checked(restored.known),tessdata = checked(restored.tessdata))
            }) {
                restore(it)
                notice("已载入会话，请核对输入。缺少授权的文件需重新选择。")
            }
            else -> launchWork("正在准备输入", { p ->
                val incoming = items.take(2).map { docs.describe(it,isTree) }
                var match: AppRecord? = null
                if (compareInstalled && incoming.size == 1 && incoming[0].name.endsWith(".apk",ignoreCase = true)) {
                    val scratch = File(getApplication<Application>().cacheDir,uid())
                    try {
                        val apk = docs.materialize(incoming[0],scratch,packages,p)
                        match = packages.inspect(apk)?.let { runCatching { packages.open(it.id) }.getOrNull() }
                    } finally { scratch.deleteRecursively() }
                }
                incoming to match
            }) { (sources,match) ->
                if (reason == "share") {
                    restore(Recipe(options = savedOptions))
                    quick = Quick.FILES
                }
                when (reason) {
                    "pair-file","apk" -> switchQuick(Quick.FILES)
                    "pair-tree" -> switchQuick(Quick.OTHER)
                }
                when {
                    sources.size == 2 -> {
                        recipe = recipe.copy(left = sources[0],right = sources[1])
                        pendingQuick = pickThenCompare
                    }
                    match != null -> {
                        recipe = recipe.copy(left = Source.app(match),right = sources[0])
                        pendingQuick = pickThenCompare
                        notice("已匹配设备中的 ${match.label}")
                    }
                    reason == "apk" -> {
                        recipe = recipe.copy(left = null,right = sources[0])
                        quick = Quick.APPS
                        notice("未找到已安装的同包名应用，可手动选择基准应用")
                    }
                    else -> setSource(where,sources.first(),true)
                }
            }
        }
    }

    fun saveTo(uri: Uri, request: WriteRequest) {
        launchWork("正在保存 ${request.name}", { p -> docs.output(uri).use { request.writer(it,p) } }) {
            notice("文件已保存")
        }
    }
    fun exportSource(src: Source): WriteRequest {
        val set = src.part == "*"
        return WriteRequest(cleanLeaf(if (set) "${src.value}.apks" else "${src.value}.apk"),
            if (set) "application/zip" else "application/vnd.android.package-archive") { dest,p ->
            val files = if (src.type == Origin.ARCHIVED) packages.archived(
                packages.read(src.snapshot).apps.first { it.id == src.value }
            ) else packages.apkFiles(src.value)
            if (set) ZipOutputStream(dest).use { zip ->
                files.forEach { (name,f) -> zip.file(f,name) { p(name,null) } }
            } else files.getValue(src.part).inputStream().use { it.transferChecked(dest) { n -> p(bytes(n),null) } }
        }
    }
}
