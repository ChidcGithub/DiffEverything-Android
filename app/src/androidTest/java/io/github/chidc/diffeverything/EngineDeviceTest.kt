package io.github.chidc.diffeverything

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CancellationException

/** Tests the installed native executables with the app's UID and its real storage permissions. */
class EngineDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(ctx.cacheDir, "share/test-${uid()}").apply { mkdirs() }
    private val packages = Packages(ctx)
    private val docs = Documents(ctx)
    private val history = History(root)
    private val engine = Engine(ctx, packages, docs, history)
    private val full = Options().set("detail","full")
    private fun text(s: String, name: String = "test.txt") = Source(Origin.TEXT, name, s)
    private fun file(f: File): Source {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", f)
        return docs.describe(uri)
    }
    private fun example(name: String) = Source(Origin.EXAMPLE, name, name)
    private fun run(r: Recipe) = engine.compare(r,Login(),silent)
    private fun demo(ext: String, task: Task = Task.DIFF, opts: Options = full): ResultData {
        val data = run(Recipe(task,example("old.$ext"),example("new.$ext"),options = opts))
        assertEquals(ext, "different", data.entry.status)
        assertNotNull(ext, data.report)
        assertTrue(File(data.directory,"report.json").isFile)
        assertTrue(File(data.directory,"report.html").isFile)
        assertTrue(File(data.directory,"report.md").isFile)
        assertEquals(data.entry,history.load(data.entry).entry)
        return data
    }
    @After fun tearDown() { root.deleteRecursively() }

    private fun cli(vararg args: String): String {
        val executable = File(ctx.applicationInfo.nativeLibraryDir,"libdiff.so")
        val builder = ProcessBuilder(listOf(executable.path)+args.toList()).directory(root).redirectErrorStream(true)
        builder.environment()["TMPDIR"] = root.absolutePath
        builder.environment()["HOME"] = root.absolutePath
        val process = builder.start()
        val log = process.inputStream.bufferedReader().readText()
        assertEquals(log,0,process.waitFor())
        return log
    }

    @Test fun directoryPatchesAndMerge() {
        val old = File(root,"original").apply { mkdirs() }
        val next = File(root,"updated").apply { mkdirs() }
        val a = File(root,"branch-a").apply { mkdirs() }
        val b = File(root,"branch-b").apply { mkdirs() }
        for (dir in listOf(old,next,a,b)) {
            File(dir,"deep").mkdirs()
            File(dir,"deep/notes.txt").writeText(if (dir==a || dir==next) "edited\n" else "old\n")
            File(dir,"same.bin").writeBytes(ByteArray(8192) { (it * 5).toByte() })
            if (dir != next) File(dir,"removed.txt").writeText("remove me")
            if (dir == next || dir == b) File(dir,"new.txt").writeText("new file")
        }
        for (format in listOf("hdiff-rust","hdiff","bsdiff")) {
            val patch = File(root,"$format.patch")
            val output = File(root,"restored-$format")
            val args = listOf("--patch-format",format,"--no-progress","--no-color").toMutableList()
            if (format=="hdiff") {
                for (tool in listOf("hdiffz","hpatchz")) {
                    args.addAll(listOf("--$tool",File(ctx.applicationInfo.nativeLibraryDir,"lib$tool.so").absolutePath))
                }
            }
            cli(old.path,next.path,"--patch-output",patch.path,*args.toTypedArray())
            assertTrue(patch.length() > 0)
            cli(old.path,"--apply-patch",patch.path,"--merge-output",output.path,*args.toTypedArray())
            val names = { f: File -> f.walkTopDown().filter { it.isFile }.map { it.relativeTo(f).path }.toSet() }
            assertEquals(format,names(next),names(output))
            for (name in names(next)) assertArrayEquals(format,File(next,name).readBytes(),File(output,name).readBytes())
        }
        val merged = File(root,"merge")
        cli(a.path,b.path,"--base",old.path,"--merge-output",merged.path)
        assertEquals("edited\n",File(merged,"deep/notes.txt").readText())
        assertEquals("new file",File(merged,"new.txt").readText())
        File(merged,"empty").mkdirs()
        val packed = File(root,"output.zip")
        zipFolder(merged,packed,silent)
        java.util.zip.ZipFile(packed).use { zip ->
            assertTrue(zip.getEntry("empty/").isDirectory)
            assertNotNull(zip.getEntry("deep/notes.txt"))
        }
    }

    @Test fun launcherColorAndAdaptiveMask() {
        val drawable = ctx.packageManager.getApplicationIcon(ctx.packageName)
        assertTrue(drawable is android.graphics.drawable.AdaptiveIconDrawable)
        val size = 512
        val bitmap = android.graphics.Bitmap.createBitmap(size,size,android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0,0,size,size)
        drawable.draw(android.graphics.Canvas(bitmap))
        val center = bitmap.getPixel(256,256)
        assertTrue(android.graphics.Color.blue(center) > android.graphics.Color.red(center))
        assertTrue(android.graphics.Color.green(center) > android.graphics.Color.red(center))
        File(ctx.cacheDir,"adaptive-blue.png").outputStream().use {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
        }
        bitmap.recycle()
    }

    @Test fun largeSummaryReadsVerdictAfterPaths() {
        val summary = File(root,"large-summary.json")
        summary.bufferedWriter().use { out ->
            out.write("{\"changed_paths\":[")
            for (n in 0 until 15000) {
                if (n>0) out.write(",")
                out.write("{\"marker\":\"+\",\"path\":\"some long folder/with subfolders/子目录/test-$n.json\"}")
            }
            out.write("],\"status\":\"equal\",\"completeness\":\"truncated\",\"difference_ratio\":null,\"summary\":{\"files_added\":15000}}")
        }
        val result = summary.readReportSummary()
        assertEquals("equal",result.getString("status"))
        assertEquals("truncated",result.getString("completeness"))
        assertTrue(result.getBoolean("paths_limited"))
        assertEquals(15000,result.getJSONObject("summary").getInt("files_added"))
        assertTrue(result.getJSONArray("changed_paths").length() in 1..6000)
    }

    @Test fun versionAndHelp() {
        val actual = engine.help("version",progress = silent)
        assertTrue(actual,actual.contains("${BuildConfig.ENGINE_VERSION} (${BuildConfig.ENGINE_CODENAME})"))
        assertTrue(actual,actual.contains(BuildConfig.ENGINE_REVISION))
        assertTrue(engine.help("help",progress = silent).contains("--detail"))
        assertTrue(engine.help("support","json",silent).contains("json",true))
    }
    @Test fun desktopSessionPack() {
        val diff = demo("json")
        assertTrue(diff.canTransfer)
        val transfer = desktopBundle(diff,docs,packages,ctx.cacheDir)
        val out = File(ctx.cacheDir,"desktop-test.zip")
        out.outputStream().use { transfer.writer(it,silent) }
        java.util.zip.ZipFile(out).use { zip ->
            val session = JSONObject(zip.getInputStream(zip.getEntry("session.json")).reader().readText())
            assertEquals(1,session.getInt("version"))
            assertNotNull(zip.getEntry(session.getString("left")))
            assertNotNull(zip.getEntry(session.getString("right")))
            assertEquals("full",Recipe.parse(session).options["detail"])
        }
        if (InstrumentationRegistry.getArguments().getString("keepBundle") != "true") out.delete()
    }
    @Test fun loopbackGit() {
        val port = InstrumentationRegistry.getArguments().getString("gitPort")
        org.junit.Assume.assumeTrue(!port.isNullOrBlank())
        fun link(item: String) = Source(Origin.LINK,item,"http://127.0.0.1:$port/$item.git")
        val result = run(Recipe(Task.GIT,link("before"),link("after"),options = full))
        assertEquals("different",result.entry.status)
        val text = File(result.directory,"report.json").readText()
        assertTrue(text.contains("second fixture commit"))
        assertTrue(text.contains("commit_count"))
    }
    @Test fun textAndStructure() {
        demo("json")
        demo("txt")
        demo("csv")
        demo("rs",opts = full.set("mode","tree"))
        val r = Recipe(left = text("Hello\n"),right = text("hello\n"))
        assertEquals("equal",run(r.copy(options = full.flag("ignore-case",true))).entry.status)
        for (mode in listOf("sha128","sha256")) assertEquals("different",run(r.copy(options = full.set("mode",mode))).entry.status)
    }
    @Test fun imageAndOcr() {
        val img = demo("png",Task.IMAGE)
        assertTrue(img.artifacts.any { it.name == "heatmap.png" && it.length() > 0 })
        assertTrue(img.artifacts.any { it.name == "comparison.png" && it.length() > 0 })
        val ocr = demo("ocr.png",Task.OCR)
        val json = File(ocr.directory,"report.json").readText()
        assertTrue(json.contains("Hello") && json.contains("OCR"))
    }
    @Test fun pdfRenderer() {
        val data = demo("pdf",Task.VISUAL)
        assertTrue(data.artifacts.any { it.extension == "pdf" && it.length() > 100 })
        data.artifacts.filter { it.extension == "pdf" }.forEach { report ->
            val (page,count) = renderReportPage(report,0)
            assertTrue(count > 0)
            assertTrue(page.width >= 256 && page.height >= 256)
            page.recycle()
            if (count > 1) renderReportPage(report,count-1).first.recycle()
        }
        assertTrue(data.artifacts.any { it.extension == "png" && it.length() > 100 })
        demo("pdf",Task.OCR,full.set("pdf-max-pages","1").set("pdf-dpi","96").set("ocr-language","eng"))
    }
    @Test fun mergeConflictAndClean() {
        val base = text("one\ntwo\nthree\n")
        val recipe = Recipe(Task.MERGE,text("ONE\ntwo\nthree\n"), text("one\ntwo\nTHREE\n"),base)
        val clean = run(recipe)
        assertEquals("done", clean.entry.status)
        assertEquals("ONE\ntwo\nTHREE\n",File(clean.directory,"merged.txt").readText())
        val conflict = run(recipe.copy(right = text("A\ntwo\nthree\n")))
        assertEquals("conflict", conflict.entry.status)
        assertTrue(File(conflict.directory,"merged.txt").readText().contains("<<<<<<<"))
    }
    @Test fun patchesRoundTrip() {
        val old = text("abcd\n".repeat(80))
        val next = text("abcd\n".repeat(60) + "不同\n")
        for (format in listOf("bsdiff","hdiff-rust","hdiff")) {
            val opts = full.set("patch-format",format)
            val patch = run(Recipe(Task.PATCH,old,next,options = opts))
            val p = File(patch.directory,"result.patch")
            assertTrue(p.length() > 0)
            val result = run(Recipe(Task.APPLY,old,file(p),options = opts))
            assertEquals(next.value,File(result.directory,"patched.bin").readText())
        }
    }
    @Test fun snapshotsRoundTrip() {
        val self = ctx.packageName
        val only = setOf(self)
        val ids = mutableListOf<String>()
        try {
            val a = packages.capture("测试版本",Capture.ARCHIVE,true,silent,only).also { ids += it.info.id }
            val b = packages.capture("当前",Capture.HASH,false,silent,only)
            assertEquals(0, SnapshotDiff.scoped(a,b,true).count)
            assertTrue(a.apps.single().retained)
            val size = packages.usedBytes()
            for (withFiles in listOf(false,true)) {
                val path = File(root, if(withFiles) "export.zip" else "export.json")
                path.outputStream().use { packages.export(a,it,withFiles,silent) }
                val restored = path.inputStream().use { packages.import(it,silent) }.also { ids += it.info.id }
                assertEquals(withFiles,restored.apps.single().retained)
                assertEquals(0,SnapshotDiff.scoped(a,restored).count)
                assertTrue(packages.usedBytes() - size < 2_000_000)
            }
            packages.rename(a.info.id,"改名")
            assertEquals("改名",packages.read(a.info.id).info.name)
            val missing = packages.capture("已卸载",Capture.METADATA,false,silent,setOf("io.diffeverything.fixture.absent"))
            assertTrue(missing.apps.isEmpty())
            val app = a.apps.single()
            val compare = run(Recipe(left = Source.app(app,a.info.id), right = Source.app(app), options = full.set("mode","sha256")))
            assertEquals("equal",compare.entry.status)
            assertTrue(compare.hasApps)
        } finally { ids.forEach { packages.remove(it) } }
    }
    @Test fun canceledWorkLeavesNoReport() {
        try {
            engine.compare(Recipe(left = text("left"),right = text("right")),Login()) { _,_ -> throw CancellationException() }
            fail("cancellation ignored")
        } catch (_: CancellationException) {}
        assertTrue(history.list().isEmpty())
    }

    @Test fun httpAndWebDavInputs() {
        val listener = java.net.ServerSocket(0,8,java.net.InetAddress.getByName("127.0.0.1"))
        val thread = kotlin.concurrent.thread(isDaemon = true) {
            while (!listener.isClosed) {
                val socket = try { listener.accept() } catch (_: java.net.SocketException) { break }
                socket.use { connection ->
                    connection.soTimeout = 5000
                    val reader = connection.getInputStream().bufferedReader()
                    val start = reader.readLine()?.split(" ") ?: return@use
                    val method = start.first()
                    val path = start[1].substringBefore('?')
                    var size = 0
                    while (true) {
                        val h = reader.readLine()
                        if (h.isNullOrBlank()) break
                        if (h.startsWith("content-length:",true)) size = h.substringAfter(':').trim().toInt()
                    }
                    repeat(size) { reader.read() }
                    val prop = method == "PROPFIND"
                    val content = if (path.startsWith("/old")) "{\"value\":10}" else "{\"value\":20}"
                    val body = if (prop) """<?xml version="1.0" encoding="utf-8"?>
                        <d:multistatus xmlns:d="DAV:">
                        <d:response><d:href>$path</d:href><d:propstat><d:prop><d:resourcetype><d:collection /></d:resourcetype></d:prop></d:propstat></d:response>
                        <d:response><d:href>${path.trimEnd('/')}/test.json</d:href><d:propstat><d:prop><d:resourcetype /></d:prop></d:propstat></d:response>
                        </d:multistatus>""" else content
                    val status = if (prop) "207 Multi-Status" else "200 OK"
                    val length = if (path == "/large") 120000000 else body.length
                    val response = "HTTP/1.1 $status\r\nContent-Length: $length\r\nConnection: close\r\n\r\n" +
                        if (method == "HEAD") "" else body
                    connection.getOutputStream().write(response.toByteArray())
                }
            }
        }
        fun remote(path: String, scheme: String) = Source(Origin.LINK,"test","$scheme://127.0.0.1:${listener.localPort}/$path")
        try {
            val one = remote("old.json?q=temporary","http")
            val two = remote("new.json","http")
            val r = run(Recipe(left = one,right = two))
            assertEquals("different",r.entry.status)
            assertTrue(r.artifacts.none { it.readText().contains("q=temporary") })
            val dav = run(Recipe(left = remote("old/","webdav"),right = remote("new/","webdav")))
            assertEquals("different",dav.entry.status)
            assertTrue(File(dav.directory,"report.json").readText().contains("test.json"))
            assertThrows(NeedsApproval::class.java) { run(Recipe(left = remote("large","http"),right = two)) }
        } finally {
            listener.close()
            thread.join(1500)
        }
    }
}
