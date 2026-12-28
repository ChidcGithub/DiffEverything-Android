package io.github.chidc.diffeverything

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.io.path.createTempDirectory

class DomainTest {
    private val notes = AppRecord("example.notes","笔记","1",1,100,20,false,true,26,37,"",
        listOf("read"),listOf("read"),listOf("key"),listOf("Main"),
        listOf(Part("base.apk",2,"a".repeat(64))))
    private val clock = notes.copy(id="example.clock")
    private fun snap(vararg apps: AppRecord) = AppSnapshot(
        SnapshotInfo(uid(),"副本",123,"model",36,0,0,0,0), apps.toList()).normalized()

    @Test fun classifiesUpdatesAndMetadata() {
        assertEquals(Change.ADDED, PackageChange(null,notes).change)
        assertEquals(Change.REMOVED, PackageChange(notes,null).change)
        assertEquals(Change.UPGRADE, PackageChange(notes,notes.copy(code=2)).change)
        assertEquals(Change.DOWNGRADE, PackageChange(notes,notes.copy(code=0)).change)
        val a = PackageChange(notes, notes.copy(grants=emptyList(),components=listOf("More"),signatures = listOf("other")))
        assertTrue(a.hasPermissionChange)
        assertEquals(listOf("授权状态","签名","组件"),a.changes)
        assertEquals(Change.MODIFIED,a.change)
    }
    @Test fun deviceShortcutAndPreviousVersionIgnoreRedundantSaves() {
        val full = snap(notes,clock).info
        val single = snap(notes).info.copy(packageFilter = notes.id)
        assertEquals(full,listOf(single,full).homeSnapshot())
        assertEquals(single,listOf(single).homeSnapshot())
        assertNull(emptyList<SnapshotInfo>().homeSnapshot())
        val current = Version(full,notes.versionLabel,notes.bytes,false,false)
        val saved = current.copy(snapshot = single,retained = true)
        val previous = current.copy(name = "0.9 (0)")
        val archived = previous.copy(snapshot = single,retained = true)
        assertEquals(archived,listOf(current,saved,previous,archived).suggestedFor(notes))
        assertEquals(previous,listOf(saved,previous).suggestedFor(notes))
        assertEquals(saved,listOf(current,saved).suggestedFor(notes))
        assertNull(emptyList<Version>().suggestedFor(notes))
    }
    @Test fun onlyComparesAvailableDigests() {
        val initial = notes.parts.first()
        val without = notes.copy(parts = listOf(initial.copy(digest = "")))
        val changed = notes.copy(parts = listOf(initial.copy(digest = "b".repeat(64))))
        assertEquals(Change.SAME,PackageChange(notes,without).change)
        assertEquals(listOf("内容摘要"),PackageChange(notes,changed).changes)
        assertEquals(Change.SAME,PackageChange(notes,notes.copy(parts = listOf(initial.copy(stored = true)))).change)
    }

    @Test fun missingMetadataIsNotAnUninstallOrPermissionRevocation() {
        val basic = notes.copy(permissions=emptyList(),grants=emptyList(),components=emptyList(),signatures=emptyList(),
            parts=emptyList(),partial=true,metadataKnown=false)
        val unknown = PackageChange(notes,basic)
        assertFalse(unknown.hasPermissionChange)
        assertEquals(Change.INCOMPLETE,unknown.change)
        assertEquals(0L,unknown.sizeDelta)
        assertEquals(Change.UPGRADE,PackageChange(notes,basic.copy(code=3)).change)
        val diff = SnapshotDiff(snap(notes,clock),snap(clock).copy(issues=listOf("example.notes · 无法读取")))
        assertEquals(0,diff.count)
        assertEquals(1,diff.summary()[Change.INCOMPLETE])
        assertFalse(SnapshotDiff(snap(notes),snap(basic)).markdown().contains("移除声明"))
        val apk = notes.copy(onDevice=false,installed=0,updated=0,grants=emptyList())
        assertFalse(PackageChange(notes,apk).hasPermissionChange)
    }
    @Test fun scopesFullAndSingleSnapshotsBothWays() {
        val all = snap(notes,clock)
        val single = snap(notes.copy(version = "1.1",code = 2))
        assertEquals(Change.UPGRADE,SnapshotDiff.scoped(all,single).items.single().change)
        assertEquals(Change.DOWNGRADE,SnapshotDiff.scoped(single,all).items.single().change)
        assertEquals(Change.REMOVED,SnapshotDiff.scoped(single,snap(),true).items.single().change)
        assertThrows(IllegalArgumentException::class.java) { SnapshotDiff.scoped(single,snap(clock)) }
    }
    @Test fun reportsChangesInBothDirections() {
        val old = snap(notes,clock)
        val newer = snap(notes.copy(permissions=listOf("camera")),clock.copy(id = "new",parts = listOf(Part("base.apk",5))))
        val result = SnapshotDiff(old,newer)
        assertEquals(3L,result.netBytes)
        assertEquals(-3L,SnapshotDiff(newer,old).netBytes)
        assertEquals(3,result.encode().objects("changes").size)
        assertTrue(result.markdown().contains("新增声明 camera"))
        assertEquals(3,result.count)
    }
    @Test fun validatesImportedSnapshots() {
        val a = snap(notes,clock)
        assertEquals(a,AppSnapshot.parse(JSONObject(a.encode().toString())))
        assertThrows(IllegalArgumentException::class.java) { AppSnapshot.parse(snap(notes,notes).encode()) }
        assertThrows(IllegalArgumentException::class.java) { Part.parse(Part("../base.apk",1).encode()) }
        assertThrows(IllegalArgumentException::class.java) { Part.parse(Part("base.apk",1,"",true).encode()) }
        assertThrows(IllegalArgumentException::class.java) { SnapshotInfo.parse(a.info.encode().put("id","../")) }
        assertFalse(validLeaf(".")); assertFalse(validLeaf("..")); assertFalse(validLeaf("A\u0000B"))
    }
    @Test fun flagsAndModes() {
        assertEquals(Options(),Options().flag("yes",false))
        assertEquals(Options(),Options().flag("lazy",false).flag("lazy",true))
        assertFalse("--lazy" in Options().flag("lazy",false).args(Task.DIFF))
        assertTrue("--sha256" in Options().set("mode","sha256").args(Task.DIFF))
        assertTrue("--ocr" in Options().args(Task.OCR))
        assertTrue("--git-history" in Options().args(Task.GIT))
        assertTrue("--sync=left-to-right" in Options().args(Task.SYNC))
        val args = Options().set("exclude","tmp/**\nfile with space").args(Task.DIFF)
        assertTrue(args.containsAll(listOf("--exclude=tmp/**","--exclude=file with space")))
    }
    @Test fun sessionDoesNotIncludeUrlQueries() {
        val session = Recipe(left=Source(Origin.LINK,"URL","https://example.test/doc?id=redacted#fragment"),
            right=Source(Origin.TEXT,"B.txt","hello"))
        val json = session.encode()
        assertFalse(json.toString().contains("redacted"))
        assertEquals("https://example.test/doc",Recipe.parse(json).left?.value)
        assertThrows(IllegalArgumentException::class.java) { validateUrl("https://login:password@example.test/") }
        assertThrows(IllegalArgumentException::class.java) { validateUrl("file:///private") }
        assertThrows(IllegalArgumentException::class.java) { Source.parse(Source(Origin.EXAMPLE,"bad","../x").encode()) }
    }
    @Test fun desktopRulesArePortable() {
        val native = json("version" to 1, "left" to "x", "right" to "y","options" to
            json("ignore_case" to true, "max_dir_entries" to 80,"mode" to "Token","concise_limit" to 9))
        val r = Recipe.parse(native)
        assertFalse(r.complete)
        assertTrue(r.options.on("ignore-case"))
        assertEquals("80",r.options["max-entries"])
        assertEquals("token",r.options["mode"])
    }

    @Test fun importedSessionsNeverAuthorizeActions() {
        val options = Options().flag("yes",true).flag("no-limits",true).flag("no-entry-limit",true).set("mode","token")
        val link = Source(Origin.LINK,"https://example.test/view?code=private","https://example.test/view?code=private","private")
        val raw = Recipe(left=link,options=options).encode()
        assertFalse(raw.toString().contains("private"))
        val session = Recipe.imported(raw)
        assertFalse(session.options.on("yes") || session.options.on("no-limits") || session.options.on("no-entry-limit"))
        assertEquals("token",session.options["mode"])
        assertThrows(IllegalArgumentException::class.java) { Recipe.imported(Recipe(Task.BENCH).encode()) }
        assertThrows(IllegalArgumentException::class.java) { Recipe.imported(Recipe(Task.SYNC,left=link).encode()) }
        assertThrows(IllegalArgumentException::class.java) { Recipe.imported(Recipe(known=link).encode()) }
        assertThrows(IllegalArgumentException::class.java) { Recipe.imported(Recipe(mapping=link).encode()) }
    }

    @Test fun localPermissionOnlyForLocalNetworkTargets() {
        for (s in listOf("192.168.1.3","10.0.2.2","172.16.0.1","[fd01::1]","host.local","files.lan","nas"))
            assertTrue(s,validateUrl("https://$s/input").isLocalTarget())
        for (s in listOf("example.org","127.0.0.1","[::1]","localhost","172.32.1.1","192.169.20.36"))
            assertFalse(s,validateUrl("https://$s/input").isLocalTarget())
    }
    @Test fun incompleteEqualityMustStayUndecided() {
        val record = Entry(uid(),Task.DIFF,"a","b",1,"equal","identical","truncated",0)
        assertTrue(record.uncertain)
        assertFalse(record.copy(completeness = "detail_truncated").uncertain)
        assertFalse(record.copy(status = "different").uncertain)
    }
    @Test fun pagingPreservesUnicodeAndLineEndings() {
        val dir = createTempDirectory().toFile()
        try {
            val text = "中文 😀 café\r\n" + "多字节😀".repeat(100)
            val f = File(dir,"demo.txt").apply { writeText(text) }
            val result = buildString {
                var offset = 0L
                while (offset < f.length()) {
                    val (s,n) = f.page(offset,23)
                    assertTrue(n > offset)
                    append(s)
                    offset = n
                }
            }
            assertEquals(text,result)
        } finally { dir.deleteRecursively() }
    }
    @Test fun fileSearchReachesOtherPagesAndSpansByteBoundaries() {
        val folder = createTempDirectory("reportSearch").toFile()
        try {
            val file = File(folder,"huge.txt")
            file.writeText("header\n" + "nothing here\n".repeat(120) + "a".repeat(30) + "跨页内容\n" +
                "skip\n".repeat(20) + "second 跨页内容 end\n")
            val first = file.nextTextPage(PageCursor(),"跨页内容",32)
            assertTrue(first.lines.single().contains("跨页内容"))
            assertTrue(first.next.offset > 1000)
            assertFalse(first.end)
            val second = file.nextTextPage(first.next,"跨页内容",32)
            assertTrue(second.lines.single().startsWith("second"))
            assertTrue(file.nextTextPage(PageCursor(),"missing",32).lines.isEmpty())
            var blocks = 0
            assertThrows(java.util.concurrent.CancellationException::class.java) {
                file.nextTextPage(PageCursor(),"missing",32) {
                    if (++blocks == 2) throw java.util.concurrent.CancellationException()
                }
            }
        } finally { folder.deleteRecursively() }
    }

    @Test fun searchMaintainsFileContext() {
        val header = ReportRow(RowKind.NODE,"source",tag="different",group=3)
        val changed = ReportRow(RowKind.LINE,"10",new="value",tag="insert",group=3)
        val rows = listOf(header,changed)
        assertEquals(rows,filterRows(rows,"Val","insert",setOf(3)))
        assertEquals(listOf(header),filterRows(rows,"","all",setOf(3)))
        assertTrue(filterRows(rows,"","delete",emptySet()).isEmpty())
    }
    @Test fun conciseChangesNavigateAcrossOmittedContext() {
        val lines = listOf(2,4,6,8,10).flatMap { number -> listOf(
            ReportRow(RowKind.LINE,"$number","before",null,"delete"),
            ReportRow(RowKind.LINE,"$number",null,"after","insert")
        ) }
        assertEquals(listOf(0,2,4,6,8),changeStops(displayRows(lines,false)))
        assertEquals(listOf(0,1,2,3,4),changeStops(displayRows(lines,true)))
        val compact = lines.subList(0,2) + lines.subList(2,4).map { it.copy(key="3") }
        assertEquals(listOf(0),changeStops(displayRows(compact,true)))
    }

    @Test fun splitStopsAtContextAndFileBoundaries() {
        val del = ReportRow(RowKind.LINE,"1","old",null,"delete")
        val add = ReportRow(RowKind.LINE,"1",null,"new","insert")
        val ctx = ReportRow(RowKind.LINE,"2","keep","keep","equal",json("old_lineno" to 3,"new_lineno" to 2))
        val rows = displayRows(listOf(del,del.copy(key="2"),add,ctx,add,del.copy(group=2)),true)
        assertEquals(5,rows.size)
        assertEquals("old",rows[0].left?.old)
        assertEquals("new",rows[0].right?.new)
        assertNull(rows[1].right)
        assertEquals("3",rows[2].left?.key)
        assertEquals("2",rows[2].right?.key)
        assertNull(rows[3].left)
        assertEquals(listOf(0,3,4),changeStops(rows))
    }
}
