package io.github.chidc.diffeverything

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// On a large directory diff even summary.json can exceed the Java heap.
// Stream the path list and keep the verdict and completeness from the engine.
internal fun File.readReportSummary(): JSONObject {
    if (length() <= 768 * 1024) return JSONObject(readText())
    val summary = JSONObject()
    var chars = 0
    var limited = false
    JsonReader(bufferedReader()).use { reader ->
        fun value(depth: Int, name: String = ""): Any {
            require(depth < 6) { "引擎摘要嵌套异常" }
            return when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val obj = JSONObject()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        obj.put(key,value(depth+1,key))
                    }
                    reader.endObject()
                    obj
                }
                JsonToken.BEGIN_ARRAY -> {
                    val list = JSONArray()
                    val paths = name == "changed_paths"
                    reader.beginArray()
                    while (reader.hasNext()) {
                        if ((paths && (list.length() >= 6000 || chars >= 512 * 1024)) || (!paths && list.length() >= 200)) {
                            if (paths) limited = true
                            reader.skipValue()
                        } else list.put(value(depth+1))
                    }
                    reader.endArray()
                    list
                }
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NUMBER -> reader.nextString().let { it.toLongOrNull() ?: it.toDouble() }
                JsonToken.STRING -> reader.nextString().take(16384).also { chars += it.length }
                JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
                else -> error("引擎摘要格式异常")
            }
        }
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            summary.put(key,value(1,key))
        }
        reader.endObject()
    }
    if (limited) summary.put("paths_limited",true)
    return summary
}
