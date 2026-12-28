package io.github.chidc.diffeverything

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONObject

// Compare the original RMS windows on a common linear scale. Pool peaks only
// for drawing; the slider and its accessibility value read the full sequence.
@Composable
internal fun WaveformCard(title: String, data: JSONObject) {
    val samples = remember(data) {
        listOf("left","right").map { side ->
            val points = data.optJSONArray(side)
            FloatArray(points?.length() ?: 0) { i -> points!!.optDouble(i,0.0).toFloat().coerceIn(0f,1f) }
        }
    }
    val length = maxOf(samples[0].size,samples[1].size)
    val peak = remember(data) { samples.maxOf { it.maxOrNull() ?: 0f }.coerceAtLeast(.001f) }
    val window = data.optLong("window_ms")
    val colors = listOf(c.error,addition)
    val accent = c.primary
    val rule = c.outlineVariant
    var shown by remember(data) { mutableStateOf(false) }
    LaunchedEffect(data) { shown = true }
    val reveal by animateFloatAsState(if (shown) 1f else 0f,
        if (LocalMotion.current) movement.defaultEffectsSpec() else snap(),label = "waveform")
    SectionCard(Modifier.padding(bottom = 8.dp)) {
        Text(title,style = type.titleMedium)
        Gap(4)
        Text("${data.optInt("sample_rate")} Hz · ${data.optInt("channels")} 声道 · $window ms / 窗口",
            style = type.bodySmall,color = c.onSurfaceVariant)
        Text("最大偏差 " + "%.5f".format(Locale.ROOT,data.optDouble("max_delta")),
            style = type.bodySmall,color = c.onSurfaceVariant)
        if (length == 0) return@SectionCard
        val slider = remember(data) { SliderState(0f) }
        val index = (slider.value * (length-1)).roundToInt().coerceIn(0,length-1)
        val stamp = "%.3f 秒".format(Locale.ROOT,index * window / 1000.0)
        val labels = samples.mapIndexed { side,arr ->
            val value = arr.getOrNull(index)?.let { "%.5f".format(Locale.ROOT,it) } ?: "—"
            "${if (side == 0) "A" else "B"}  $value"
        }
        Gap(14)
        Canvas(Modifier.fillMaxWidth().height(118.dp).semantics { contentDescription = "上方为基准波形，下方为对比波形" }) {
            val count = minOf(length,(size.width / 3.dp.toPx()).roundToInt().coerceAtLeast(1))
            val step = size.width / count
            val middle = size.height / 2
            drawLine(rule,Offset(0f,middle),Offset(size.width,middle),strokeWidth = 1.dp.toPx())
            samples.forEachIndexed { side,arr ->
                val direction = if (side == 0) -1f else 1f
                for (i in 0 until count) {
                    var maxValue = 0f
                    val from = (i.toLong() * length / count).toInt()
                    val to = ((i+1L) * length / count).toInt().coerceAtMost(arr.size)
                    if (from >= to) continue
                    for (j in from until to) maxValue = maxOf(maxValue,arr[j])
                    val x = (i + .5f) * step
                    val y = middle + direction * 3.dp.toPx()
                    val height = maxValue / peak * (middle - 6.dp.toPx()) * reveal
                    drawLine(colors[side],Offset(x,y),Offset(x,y + height * direction),cap = StrokeCap.Round,
                        strokeWidth = minOf(6.dp.toPx(),step * .64f))
                }
            }
            val x = size.width * (index + .5f) / length
            drawLine(accent,Offset(x,0f),Offset(x,size.height),strokeWidth = 2.dp.toPx())
        }
        if (length > 1) Slider(slider,modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "定位音频窗口"
            stateDescription = "$stamp，${labels.joinToString("，")}"
        },onValueChange = { slider.value = it })
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stamp,style = type.labelMedium)
            labels.forEachIndexed { i,text -> Text(text,style = type.labelMedium,color = colors[i]) }
        }
    }
}
