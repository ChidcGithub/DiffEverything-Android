package io.github.chidc.diffeverything

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.drawable.toBitmap
import androidx.graphics.shapes.RoundedPolygon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Symbol(@DrawableRes icon: Int, label: String? = null, size: Dp = 24.dp, color: Color = LocalContentColor.current,
           modifier: Modifier = Modifier) {
    Icon(painterResource(icon),label,modifier.size(size),tint = color)
}

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, tonal: Boolean = false, enabled: Boolean = true,
               modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val motion = LocalMotion.current
    val pulse by animateFloatAsState(if (pressed && motion) .78f else 1f,
        if (motion) movement.fastSpatialSpec() else snap(), label = "icon press")
    val shapes = IconButtonDefaults.shapes(shape = if (tonal) RoundedCornerShape(15.dp) else CircleShape,
        pressedShape = if (tonal) CircleShape else RoundedCornerShape(12.dp))
    val content: @Composable () -> Unit = {
        Symbol(icon,label,if (tonal) 23.dp else 24.dp,modifier = Modifier.graphicsLayer {
            scaleX = pulse; scaleY = pulse
            if (icon == R.drawable.ic_settings_fill) rotationZ = (1 - pulse) * 120f
        })
    }
    if (tonal) FilledTonalIconButton(onClick,shapes,modifier,enabled,interactionSource = source,content = content)
    else IconButton(onClick = onClick, shapes = shapes, modifier = modifier, enabled = enabled,
        interactionSource = source,content = content)
}

@Composable
fun Primary(label: String, @DrawableRes icon: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
            onClick: () -> Unit) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(onClick = onClick, shapes = ButtonDefaults.shapesFor(height), enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = height),
        contentPadding = PaddingValues(horizontal = 20.dp,vertical = 13.dp)) {
        Symbol(icon, size = 24.dp)
        Spacer(Modifier.width(10.dp))
        Text(label, style = type.titleMedium)
    }
}

@Composable
fun Flower(@DrawableRes icon: Int, bg: Color = c.primaryContainer, fg: Color = c.onPrimaryContainer,
           shape: RoundedPolygon = MaterialShapes.Cookie9Sided, size: Dp = 48.dp, tilt: Float = 0f) {
    val motion = LocalMotion.current
    var entered by remember(icon,shape) { mutableStateOf(!motion) }
    LaunchedEffect(icon,shape) { entered = true }
    val t by animateFloatAsState(if (entered) 1f else 0f,
        if (motion) movement.slowSpatialSpec() else snap(),label = "shape reveal")
    val outline = shape.toShape()
    Box(Modifier.size(size).graphicsLayer {
        scaleX = .7f + .3f * t; scaleY = scaleX
    },contentAlignment = Alignment.Center) {
        Surface(shape = outline,color = bg,modifier = Modifier.matchParentSize().graphicsLayer {
            rotationZ = tilt + (t - 1f) * 48f
        }) {}
        Symbol(icon,size = size * .52f,color = fg)
    }
}

@Composable
fun Pill(text: String, fg: Color = c.primary, bg: Color = tone(fg), icon: Int? = null) {
    Surface(shape = CircleShape,color = bg,contentColor = fg) {
        Row(Modifier.padding(horizontal = 10.dp,vertical = 5.dp),verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Symbol(icon,size = 14.dp)
                Spacer(Modifier.width(4.dp))
            }
            Text(text, style = type.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun GroupTitle(label: String, modifier: Modifier = Modifier, more: String? = null, onMore: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style = type.titleMedium)
        if (more != null) TextButton(onClick = onMore) { Text(more); Symbol(R.drawable.ic_chevron_right,size = 18.dp) }
    }
}

@Composable
fun PageTitle(label: String, subtitle: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp,bottom = 18.dp),verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label,style = type.headlineLarge)
            if (!subtitle.isNullOrBlank()) Text(subtitle,Modifier.padding(top = 4.dp),
                color = c.onSurfaceVariant,style = type.bodyMedium)
        }
        trailing()
    }
}

@Composable
fun Tile(title: String, sub: String? = null, icon: Int? = null, index: Int = 0, count: Int = 1,
         fg: Color = c.primary, bg: Color = panel, modifier: Modifier = Modifier, enabled: Boolean = true,
         leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
         lines: Int = 2, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    ListItem(onClick = onClick, onLongClick = onLong, enabled = enabled, interactionSource = interaction,
        modifier = modifier.fillMaxWidth().padding(bottom = if (index < count - 1) 2.dp else 0.dp),
        shapes = ListItemDefaults.segmentedShapes(index,count),
        colors = ListItemDefaults.segmentedColors(containerColor = bg,contentColor = c.onSurface,
            supportingContentColor = c.onSurfaceVariant, leadingContentColor = fg),
        contentPadding = PaddingValues(horizontal = 16.dp,vertical = if (sub == null) 11.dp else 12.dp),
        leadingContent = leading ?: icon?.let { value -> { ActionBadge(value,pressed,fg,if (sub == null) 37.dp else 43.dp) } },
        trailingContent = trailing ?: { Symbol(R.drawable.ic_chevron_right,size = 19.dp,color = c.onSurfaceVariant) },
        supportingContent = sub?.let { s -> { Text(s, style = type.bodySmall, maxLines = lines, overflow = TextOverflow.Ellipsis) } }
    ) {
        Text(title,style = type.titleMedium,maxLines = 2,overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ToggleLine(title: String, sub: String?, on: Boolean, index: Int = 0, count: Int = 1,
               enabled: Boolean = true, icon: Int? = null, change: (Boolean) -> Unit) {
    Tile(title,sub,icon,index,count, enabled = enabled, lines = 4, trailing = {
        Switch(checked = on, onCheckedChange = null, enabled = enabled,
            thumbContent = if (on) {{ Symbol(R.drawable.ic_check, size = 16.dp) }} else null)
    }) { change(!on) }
}

@Composable
fun Segment(labels: List<String>, selected: Int, modifier: Modifier = Modifier,
            icons: List<Int> = emptyList(), onSelect: (Int) -> Unit) {
    Row(modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        labels.forEachIndexed { index, value ->
            val checked = index == selected
            val interactions = remember { MutableInteractionSource() }
            val down by interactions.collectIsPressedAsState()
            val motion = LocalMotion.current
            val width by animateFloatAsState(if (down && motion) 1.17f else 1f,
                if (motion) movement.fastSpatialSpec() else snap(),label = "segment stretch")
            val shapes = when(index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(checked, { onSelect(index) }, Modifier.weight(width.coerceAtLeast(.9f)).heightIn(min = 44.dp),
                interactionSource = interactions,
                shapes = shapes, contentPadding = PaddingValues(horizontal = 3.dp,vertical = 8.dp),
                colors = ToggleButtonDefaults.colors(containerColor = c.surfaceContainerHigh,
                    contentColor = c.onSurfaceVariant,checkedContainerColor = c.primary,checkedContentColor = c.onPrimary)) {
                if (icons.isNotEmpty()) {
                    val normal = icons[index]
                    val filled = when(normal) {
                        R.drawable.ic_apps -> R.drawable.ic_apps_fill
                        R.drawable.ic_description -> R.drawable.ic_description_fill
                        R.drawable.ic_edit_note -> R.drawable.ic_edit_note_fill
                        else -> normal
                    }
                    SwitchingSymbol(normal,filled,checked,19.dp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(value, maxLines = 1, style = type.labelLarge,overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun Choices(choices: List<Pair<String,String>>, current: String, modifier: Modifier = Modifier,
            change: (String) -> Unit) {
    Row(modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((id,label) in choices) {
            val chosen = current == id
            FilterChip(chosen,{change(id)},label = { Text(label) },shape = CircleShape,
                leadingIcon = if (chosen) {{ Symbol(R.drawable.ic_check,size = 17.dp) }} else null)
        }
    }
}

private class FieldBinding(initial: String) {
    val state = TextFieldState(initial)
    var sent = initial
    var owner = initial
}

@Composable
internal fun boundText(value: String, change: (String) -> Unit): TextFieldState {
    // Preserve IME composition and the current selection across recompositions. The owner
    // can still replace text (clear, swap or restore) without a second edit event.
    val binding = remember { FieldBinding(value) }
    val field = binding.state
    val onEdit by rememberUpdatedState(change)
    SideEffect {
        // An IME may have produced another keystroke before the owner acknowledges
        // the previous one. Never write that older acknowledgement into the field.
        if (value != binding.owner) {
            binding.owner = value
            if (value != binding.sent) {
                binding.sent = value
                if (field.text.toString() != value) field.setTextAndPlaceCursorAtEnd(value)
            }
        }
    }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect { text ->
            if (text != binding.sent) {
                binding.sent = text
                onEdit(text)
            }
        }
    }
    return field
}

@Composable
fun EntryField(value: String, label: String, modifier: Modifier = Modifier, hint: String? = null,
               multiline: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, secret: Boolean = false,
               change: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val state = boundText(value,change)
    if (secret) {
        OutlinedSecureTextField(state,modifier.fillMaxWidth(),label = { Text(label) },
            shape = RoundedCornerShape(18.dp),
            textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            trailingIcon = { IconAction(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                if (visible) "隐藏密码" else "显示密码") { visible = !visible } })
    } else {
        OutlinedTextField(state,modifier.fillMaxWidth(), label = { Text(label,maxLines = 1,overflow = TextOverflow.Ellipsis) },
            placeholder = hint?.let { { Text(it) } },
            lineLimits = if (multiline) TextFieldLineLimits.MultiLine(minHeightInLines = 2) else TextFieldLineLimits.SingleLine,
            shape = RoundedCornerShape(18.dp), keyboardOptions = KeyboardOptions(keyboardType = keyboard))
    }
}
@Composable
fun FindBar(query: String, hint: String, modifier: Modifier = Modifier, update: (String) -> Unit) {
    TextField(boundText(query,update),modifier.fillMaxWidth(),lineLimits = TextFieldLineLimits.SingleLine, shape = CircleShape,
        leadingIcon = { Symbol(R.drawable.ic_search) },placeholder = { Text(hint, maxLines = 1,overflow = TextOverflow.Ellipsis) },
        trailingIcon = if (query.isNotEmpty()) {{ IconAction(R.drawable.ic_close,"清空搜索") { update("") } }} else null,
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent,unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = c.surfaceContainerHigh,unfocusedContainerColor = c.surfaceContainer))
}
@Composable
fun InfoText(msg: String, modifier: Modifier = Modifier, icon: Int = R.drawable.ic_info,
             ink: Color = c.onSurfaceVariant) {
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp,horizontal = 4.dp),verticalAlignment = Alignment.Top) {
        Symbol(icon,size = 17.dp,color = ink)
        Spacer(Modifier.width(8.dp))
        Text(msg,style = type.bodySmall,color = ink)
    }
}
@Composable
fun Empty(icon: Int, title: String, note: String, modifier: Modifier = Modifier,
          action: @Composable ColumnScope.() -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Flower(icon,shape = MaterialShapes.Cookie9Sided,size = 106.dp,tilt = -10f)
        Text(title,style = type.titleLarge)
        Text(note,style = type.bodyMedium,color = c.onSurfaceVariant,textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action()
    }
}
@Composable
fun Gap(height: Int = 14) { Spacer(Modifier.height(height.dp)) }
@Composable
fun Fact(key: String, value: String, color: Color = c.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),verticalAlignment = Alignment.Top) {
        Text(key,style = type.bodyMedium,color = c.onSurfaceVariant,modifier = Modifier.weight(.38f))
        Spacer(Modifier.width(10.dp))
        Text(value,style = type.bodyMedium,color = color,fontWeight = FontWeight.Medium,modifier = Modifier.weight(.62f))
    }
}

private val icons = LruCache<String, Bitmap>(144)
@Composable
fun AppIcon(id: String, size: Dp = 44.dp, version: Long = 0L) {
    val context = LocalContext.current.applicationContext
    val key = "$id/$version"
    val image by produceState<Bitmap?>(icons.get(key),key) {
        value = icons.get(key) ?: withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(id)
                .toBitmap(144,144,Bitmap.Config.ARGB_8888).also { icons.put(key,it) } }.getOrNull()
        }
    }
    val img = image
    if (img != null) Image(img.asImageBitmap(),null,Modifier.size(size))
    else Flower(R.drawable.ic_android,c.secondaryContainer,c.onSecondaryContainer,MaterialShapes.Cookie7Sided,size)
}

@Composable
fun Thumb(file: java.io.File, modifier: Modifier = Modifier, max: Int = 1100) {
    val bitmap by produceState<Bitmap?>(null,file,max) {
        value = withContext(Dispatchers.IO) {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path,options)
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (maxOf(options.outWidth,options.outHeight) / options.inSampleSize > max) options.inSampleSize *= 2
            android.graphics.BitmapFactory.decodeFile(file.path,options)
        }
    }
    val img = bitmap
    if (img != null) Image(img.asImageBitmap(),file.name,modifier.clip(RoundedCornerShape(14.dp)))
    else Box(modifier.height(80.dp),contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, bg: Color = panel, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(),shape = cardShape,color = bg) {
        Column(Modifier.padding(18.dp),content = content)
    }
}

@Composable
fun DialogSheet(title: String, onDismiss: () -> Unit = { }, body: @Composable ColumnScope.() -> Unit) {
    val state = rememberBottomSheetState(SheetValue.Hidden,setOf(SheetValue.Hidden,SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onDismiss,sheetState = state,containerColor = c.surface,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().imePadding()) {
            Text(title,style = type.headlineSmall)
            Gap()
            body()
            Gap(20)
        }
    }
}
