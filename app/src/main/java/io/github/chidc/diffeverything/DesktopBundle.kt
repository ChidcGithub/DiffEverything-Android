package io.github.chidc.diffeverything

import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private val windowsReserved = Regex("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?")

internal fun portableLeaf(name: String) = validLeaf(name) && !windowsReserved.matches(name) &&
    name.none { it in "<>:\"|?*" } && !name.endsWith(' ') && !name.endsWith('.')

private fun ZipOutputStream.document(path: String, value: String) {
    putNextEntry(ZipEntry(path))
    write(value.toByteArray())
    closeEntry()
}

private fun ZipOutputStream.input(prefix: String, src: Source, f: File, progress: Progress): String {
    if (f.isFile) {
        val name = when {
            src.isApp -> "base.apk"
            portableLeaf(f.name) -> f.name
            else -> "input" + f.extension.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,18}")) }?.let { ".$it" }.orEmpty()
        }
        val path = "$prefix/$name"
        file(f,path) { progress("正在打包 $name",null) }
        return path
    }
    require(f.isDirectory) { "输入已不可用，请重新选择" }
    val paths = hashSetOf<String>()
    for (item in f.walkTopDown()) {
        val relative = item.relativeTo(f).invariantSeparatorsPath
        require(relative.isBlank() || relative.split('/').all(::portableLeaf)) { "桌面文件名不兼容 · $relative" }
        require(paths.add(relative.lowercase())) { "目录含同名且只有大小写不同的文件 · $relative" }
        val path = if (relative.isEmpty()) prefix else "$prefix/$relative"
        progress(relative,null)
        if (item.isDirectory) {
            putNextEntry(ZipEntry("$path/"))
            closeEntry()
        } else file(item,path) { progress("正在打包 $relative",null) }
    }
    return prefix
}

val ResultData.canTransfer get() = recipe?.let { r ->
    r.task == Task.DIFF && r.complete && r.sources.none { it.type == Origin.LINK } &&
        File(directory,"desktop-session.json").isFile
} == true

/**
 * Re-read only explicit inputs. Do not include remote addresses, saved passwords,
 * known_hosts, URI grants or executable scripts. Session paths are relative to
 * the extraction directory, as expected by the original CLI.
 */
fun desktopBundle(data: ResultData, docs: Documents, packages: Packages, cache: File): WriteRequest {
    require(data.canTransfer)
    val recipe = requireNotNull(data.recipe)
    return WriteRequest("DiffEverything-Desktop-${stamp(data.entry.created,"yyyyMMdd-HHmm")}.zip","application/zip") { out,progress ->
        val temp = File(cache,"jobs/${uid()}").apply { mkdirs() }
        try {
            val session = JSONObject(File(data.directory,"desktop-session.json").readText())
            ZipOutputStream(out.buffered()).use { zip ->
                fun add(side: String, src: Source): String {
                    val f = docs.materialize(src,File(temp,side),packages,progress)
                    return zip.input(side,src,f,progress)
                }
                val left = add("A",requireNotNull(recipe.left))
                val right = add("B",requireNotNull(recipe.right))
                session.put("left",left)
                session.put("right",right)
                recipe.mapping?.let { session.getJSONObject("options").put("mapping",add("mapping",it)) }
                zip.document("session.json",session.toString(2))
                zip.document("README.txt", """
                    DiffEverything ${BuildConfig.ENGINE_VERSION} · 桌面会话

                    将 ZIP 解压到一个新目录，进入该目录后用桌面版运行下列命令。

                    diff-everything --load-session session.json
                    diff-everything --load-session session.json --format tui
                    diff-everything --load-session session.json --format html --output report.html

                    如已安装对应的桌面工具，可按需使用以下参数。
                    --security-scan        调用 Kaspersky 检查输入
                    --external-tool        将两边交给指定的本地程序
                    --patch-format hdiff   使用桌面端的 hdiffz / hpatchz

                    文件来自导出时重新读取的输入。只运行信任的桌面程序。
                    已保留引擎会话中的比较规则。界面筛选、临时授权与远程登录信息不随包转移。
                """.trimIndent()+"\n")
            }
        } finally { temp.deleteRecursively() }
    }
}
