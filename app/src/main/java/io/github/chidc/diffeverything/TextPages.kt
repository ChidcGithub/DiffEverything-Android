package io.github.chidc.diffeverything

import java.io.File

private val terminalCodes = Regex("\u001b\\[[0-9;]*m")
data class PageCursor(val offset: Long = 0, val prefix: String = "")
data class TextPage(val lines: List<String>,val next: PageCursor,val end: Boolean)

private fun String.splitForDisplay(): List<String> {
    if (length <= 4096) return listOf(this)
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < length) {
        var stop = minOf(length,start + 4096)
        if (stop < length && this[stop-1].isHighSurrogate()) stop--
        chunks += substring(start,stop)
        start = stop
    }
    return chunks
}

// Scan on demand instead of retaining all hits or allocating a huge line.
// Only the trailing characters of a line split at a byte boundary are carried.
fun File.nextTextPage(cursor: PageCursor,query: String,chunkSize: Int = 48*1024,check: () -> Unit = {}): TextPage {
    require(chunkSize >= 8)
    require(query.length <= 4096)
    var (offset,prefix) = cursor
    val total = length()
    val filtering = query.isNotBlank()
    do {
        check()
        val (block,next) = page(offset,chunkSize)
        val text = prefix + block.replace(terminalCodes,"")
        val eligible = text.lineSequence().filter { !filtering || it.contains(query,true) }
        val lines = eligible.flatMap { line ->
            if (filtering && line.length > 4096) {
                val at = line.indexOf(query,ignoreCase = true)
                val start = (at-512).coerceAtLeast(0)
                val end = minOf(line.length,at + query.length + 512)
                listOf((if (start>0) "…" else "") + line.substring(start,end) + (if (end<line.length) "…" else ""))
            } else line.splitForDisplay()
        }.toList()
        val finished = next >= total || next <= offset
        prefix = if (!filtering || text.endsWith('\n') || text.endsWith('\r')) ""
            else text.takeLast(query.length-1).substringAfterLast('\n').substringAfterLast('\r')
        offset = next
        if (lines.isNotEmpty() || finished) return TextPage(lines,PageCursor(next,prefix),finished)
    } while (true)
}
