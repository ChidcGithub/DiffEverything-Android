package io.github.chidc.diffeverything

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ReportCompatibilityTest {
    private fun rows(body: String): List<ReportRow> = ReportRows().collect(
        json("root" to json("body" to JSONObject(body),"status" to "different"))
    )

    @Test fun structuredNullIsDifferentFromMissingAndString() {
        val changes = rows("""{"type":"structured","changes":[
            {"path":"add","kind":"added","left":null,"right":null},
            {"path":"remove","kind":"removed","left":null,"right":null},
            {"path":"edit","kind":"changed","left":"null","right":null,"breaking":true}]}""")
        assertEquals(null,changes[0].old)
        assertEquals("null",changes[0].new)
        assertEquals("null",changes[1].old)
        assertNull(changes[1].new)
        assertEquals("\"null\"",changes[2].old)
        assertEquals("null",changes[2].new)
        assertEquals("breaking",changes[2].tag)
        assertEquals(3,changeStops(displayRows(changes,true)).size)
    }

    @Test fun lineEndingsAndEncodingAreVisible() {
        val lines = rows("""{"type":"text","encoding_left":"UTF-8","encoding_right":"UTF-16",
            "left_final_newline":false,"right_final_newline":true,
            "hunks":[{"lines":[{"tag":"delete","text":"same","ending":"no_newline"},
            {"tag":"insert","text":"same","ending":"crlf"}]}]}""")
        assertTrue(lines.any { it.key=="文本编码" })
        assertTrue(lines.any { it.key=="末尾换行" })
        val pair = displayRows(lines,true).last()
        assertEquals("无换行",pair.left?.ending)
        assertEquals("CRLF",pair.right?.ending)
        assertEquals(1,filterRows(lines,"CRLF","all",emptySet()).size)
    }

    @Test fun animatedImagesUseFrameCountWithMetadata() {
        val rows = rows("""{"type":"image","animation":{"frames_changed":2,"frames_compared":4,
            "truncated":true,"frames":[{"index":2,"changed":true,
            "left":{"width":40,"height":40,"duration_ms":20},
            "right":{"width":40,"height":40,"duration_ms":40}}]}}""")
        assertTrue(rows.any { it.key.contains("2 / 4 帧") })
        assertTrue(rows.any { it.old?.contains("20 ms")==true && it.new?.contains("40 ms")==true })
        assertTrue(rows.any { it.key.contains("上限") })
    }

    @Test fun sheetMovementAndStylingHaveRows() {
        val rows = rows("""{"type":"workbook","sheets_renamed":[{"from":"old","to":"new"}],"sheets":[{
          "name":"new","left_hidden":false,"right_hidden":true,"rows_moved":[{"left_row":2,"right_row":4}],
          "merges_added":["A1:A3"],"conditional_formats_removed":["old rule"],
          "chart_changes":[{"path":"title","left":"prev","right":"current"}],
          "cells":[{"column":"B4","left_formula":"=1+2","right_formula":"=3","left":"3","right":"3"}]}]}""")
        assertEquals("new",rows.first().new)
        assertTrue(rows.any { it.key.contains("可见性") && it.new == "隐藏" })
        assertTrue(rows.any { it.key.contains("行移动") && it.new=="4" })
        assertTrue(rows.any { it.new=="A1:A3" })
        assertTrue(rows.any { it.old=="old rule" })
        assertTrue(rows.any { it.new=="current" })
        assertTrue(rows.any { it.old=="=1+2" && it.new=="=3" })
    }

    @Test fun summaryFallbackMaintainsPaths() {
        val rows = ReportRows().collect(JSONObject("""{"changed_paths":[
            {"marker":"+","path":"added.json"},{"marker":"-","path":"removed.txt"},
            {"marker":"M","path":"changed.cpp"}]}"""))
        assertEquals(listOf("added","removed","different"),filterRows(rows,"","paths",emptySet()).map { it.tag })
        assertEquals(3,changeStops(displayRows(rows,false)).size)
    }

    @Test fun mobileViewOfOriginalEngineCorpus() {
        val folder = File("../work/fixture-reports")
        val index = File(folder,"index.txt")
        assumeTrue("Run python tools/fixture_reports.py to enable the engine corpus.",index.isFile)
        val files = index.readLines().filter(String::isNotBlank)
        assertTrue(files.size >= 119)
        for (name in files) {
            val report = JSONObject(File(folder,name).readText())
            val rows = ReportRows().collect(report)
            val kind = report.getJSONObject("root").getJSONObject("body").getString("type")
            if (report.optString("status") == "different") assertTrue(name,rows.isNotEmpty())
            if (kind=="audio" && report.getJSONObject("root").getJSONObject("body").has("waveform"))
                assertTrue(name,rows.any { it.kind==RowKind.WAVEFORM })
            for (split in listOf(false,true)) {
                val display = displayRows(rows,split)
                assertTrue(name,changeStops(display).all { display[it].changed })
                val changed = filterRows(rows,"","change",emptySet())
                assertFalse(name,changed.any { it.kind == RowKind.LINE && it.tag=="equal" })
            }
        }
    }
}
