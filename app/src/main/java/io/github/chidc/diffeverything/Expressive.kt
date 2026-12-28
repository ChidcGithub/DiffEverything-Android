package io.github.chidc.diffeverything

import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import kotlinx.coroutines.launch

// The two layers keep the same silhouettes and colours as the adaptive icon.
@Composable
internal fun BrandMark(size: Dp, key: Any, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val rear = remember { Animatable(if (motion) 0f else 1f) }
    val front = remember { Animatable(if (motion) 0f else 1f) }
    val spring = movement.defaultSpatialSpec<Float>()
    val settle = movement.slowSpatialSpec<Float>()
    LaunchedEffect(key,motion) {
        if (motion) {
            launch { rear.animateTo(1f,spring,initialVelocity = -6f) }
            launch { front.animateTo(1f,settle,initialVelocity = -8f) }
        } else {
            rear.snapTo(1f)
            front.snapTo(1f)
        }
    }
    Box(modifier.size(size)) {
        Image(painterResource(R.drawable.brand_minus),null,Modifier.matchParentSize().graphicsLayer {
            transformOrigin = TransformOrigin(.34f,.39f)
            rotationZ = (1f - rear.value) * 35f
            scaleX = .72f + rear.value * .28f
            scaleY = scaleX
        })
        Image(painterResource(R.drawable.brand_plus),null,Modifier.matchParentSize().graphicsLayer {
            transformOrigin = TransformOrigin(.65f,.64f)
            rotationZ = (front.value - 1f) * 62f
            scaleX = .52f + front.value * .48f
            scaleY = scaleX
        })
    }
}

internal val LocalSharedScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
internal val LocalPageScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@Composable
internal fun SnapshotAppIcon(app: AppRecord, size: Dp = 44.dp) {
    val scope = LocalSharedScope.current
    val page = LocalPageScope.current
    val motion = LocalMotion.current
    val modifier = if (motion && scope != null && page != null) with(scope) {
        val spatial = movement.defaultSpatialSpec<androidx.compose.ui.geometry.Rect>()
        Modifier.sharedElement(rememberSharedContentState("snapshot:${app.id}"),page,
            boundsTransform = BoundsTransform { _,_ -> spatial })
    } else Modifier
    Box(modifier.size(size)) { AppIcon(app.id,size,app.updated) }
}

@Composable
internal fun LazyItemScope.movingRow(): Modifier = if (!LocalMotion.current) Modifier else
    Modifier.animateItem(fadeInSpec = movement.fastEffectsSpec(),placementSpec = movement.defaultSpatialSpec(),
        fadeOutSpec = movement.fastEffectsSpec())

// Use a small set of related shapes to identify the same action across screens.
private fun iconOutline(@DrawableRes icon: Int): RoundedPolygon = when (icon) {
    R.drawable.ic_folder, R.drawable.ic_folder_zip, R.drawable.ic_apk_install, R.drawable.ic_file_open,
    R.drawable.ic_inventory_2, R.drawable.ic_attach_file, R.drawable.ic_install_desktop,
    R.drawable.ic_description, R.drawable.ic_storage, R.drawable.ic_save -> MaterialShapes.Slanted
    R.drawable.ic_code, R.drawable.ic_terminal, R.drawable.ic_data_object, R.drawable.ic_account_tree,
    R.drawable.ic_table_chart, R.drawable.ic_view_timeline, R.drawable.ic_view_column -> MaterialShapes.Gem
    R.drawable.ic_sync, R.drawable.ic_call_merge, R.drawable.ic_call_split, R.drawable.ic_extension,
    R.drawable.ic_compare_arrows, R.drawable.ic_tune, R.drawable.ic_fingerprint -> MaterialShapes.Clover4Leaf
    R.drawable.ic_edit_note, R.drawable.ic_android, R.drawable.ic_apps, R.drawable.ic_apps_fill,
    R.drawable.ic_imagesmode, R.drawable.ic_layers, R.drawable.ic_layers_fill -> MaterialShapes.Cookie7Sided
    R.drawable.ic_science, R.drawable.ic_photo_camera, R.drawable.ic_palette, R.drawable.ic_animation,
    R.drawable.ic_picture_as_pdf, R.drawable.ic_image -> MaterialShapes.SoftBurst
    R.drawable.ic_replay, R.drawable.ic_history, R.drawable.ic_speed, R.drawable.ic_info,
    R.drawable.ic_language, R.drawable.ic_link -> MaterialShapes.Circle
    else -> MaterialShapes.Cookie9Sided
}

@Composable
internal fun ActionBadge(icon: Int, pressed: Boolean, color: Color, size: Dp = 43.dp) {
    val outline = remember(icon) { iconOutline(icon) }
    val alternate = outline == MaterialShapes.Gem || outline == MaterialShapes.Slanted
    val tint = if (alternate && color == c.primary) c.tertiary else color
    val motion = LocalMotion.current
    val active = pressed && motion
    val fraction by animateFloatAsState(if (active) 1f else 0f,
        if (motion) movement.fastSpatialSpec() else snap(),label = "action shape")
    val shape = if (fraction == 0f) outline.toShape() else {
        val end = if (outline == MaterialShapes.Circle) MaterialShapes.Cookie7Sided else MaterialShapes.Circle
        val morph = remember(outline) { Morph(outline,end) }
        BadgeMorph(morph,fraction)
    }
    val bg by animateColorAsState(if (pressed) tint else tone(tint),
        if (motion) movement.fastEffectsSpec() else snap(),label = "action tint")
    val ink by animateColorAsState(if (!pressed) tint else if (isDark) c.surface else Color.White,
        if (motion) movement.fastEffectsSpec() else snap(),label = "action ink")
    Box(Modifier.size(size),contentAlignment = Alignment.Center) {
        Surface(shape = shape,color = bg,modifier = Modifier.matchParentSize().graphicsLayer {
            rotationZ = fraction * 18f
            scaleX = 1f + fraction * .09f
            scaleY = scaleX
        }) {}
        Symbol(icon,size = size * .53f,color = ink,modifier = Modifier.graphicsLayer {
            scaleX = 1f - fraction * .15f
            scaleY = scaleX
        })
    }
}

@Composable
internal fun SwitchingSymbol(@DrawableRes normal: Int, @DrawableRes filled: Int, active: Boolean,
                             size: Dp, color: Color = LocalContentColor.current) {
    val motion = LocalMotion.current
    val spec = movement.defaultSpatialSpec<Float>()
    val effect = movement.fastEffectsSpec<Float>()
    AnimatedContent(active,transitionSpec = {
        if (motion) (fadeIn(effect) + scaleIn(spec,initialScale = .53f)) togetherWith
            (fadeOut(effect) + scaleOut(spec,targetScale = .74f))
        else EnterTransition.None togetherWith ExitTransition.None
    },label = "icon selection") { on ->
        Symbol(if (on) filled else normal,size = size,color = color)
    }
}

@Composable
internal fun StartComparison(vm: DiffModel, run: () -> Unit) {
    val host = LocalHost.current
    var open by remember { mutableStateOf(false) }
    val motion = LocalMotion.current
    val rotation by animateFloatAsState(if (open) 180f else 0f,
        if (motion) movement.defaultSpatialSpec() else snap(),label = "quick menu")
    val height = SplitButtonDefaults.MediumContainerHeight
    val interaction = remember { MutableInteractionSource() }
    val pressing by interaction.collectIsPressedAsState()
    val iconScale by animateFloatAsState(if (motion && pressing) .7f else 1f,
        if (motion) movement.defaultSpatialSpec() else snap(),label = "start comparison")
    Box(Modifier.fillMaxWidth(),contentAlignment = Alignment.CenterEnd) {
        SplitButtonLayout(modifier = Modifier.fillMaxWidth().heightIn(min = height),
            leadingButton = {
                SplitButtonDefaults.LeadingButton(onClick = run,
                    modifier = Modifier.fillMaxWidth().heightIn(min = height),
                    shapes = SplitButtonDefaults.leadingButtonShapesFor(height),interactionSource = interaction) {
                    Symbol(R.drawable.ic_difference_fill,size = 25.dp,modifier = Modifier.graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                        rotationZ = (1f - iconScale) * -48
                    })
                    Spacer(Modifier.width(10.dp))
                    Text("开始对比",style = type.titleMedium,fontWeight = FontWeight.Bold)
                }
            },
            trailingButton = {
                SplitButtonDefaults.TrailingButton(checked = open,onCheckedChange = { open = it },
                    modifier = Modifier.size(height),
                    shapes = SplitButtonDefaults.trailingButtonShapesFor(height),
                    contentPadding = PaddingValues(0.dp)) {
                    Symbol(R.drawable.ic_keyboard_arrow_down,"快捷操作",27.dp,
                        modifier = Modifier.graphicsLayer { rotationZ = rotation })
                }
            })
        Box(Modifier.size(height)) {
            DropdownMenu(open,{open = false},shape = RoundedCornerShape(26.dp),containerColor = c.surfaceContainerLow) {
                fun close() { open = false; vm.pickThenCompare = false }
                DropdownMenuItem(text = { Text("安装包与已安装应用") },
                    leadingIcon = { Symbol(R.drawable.ic_apk_install,color = c.primary) },onClick = {
                        close()
                        host.pick(Slot.RIGHT,"apk")
                    })
                DropdownMenuItem(text = { Text("选择两个文件") },
                    leadingIcon = { Symbol(R.drawable.ic_file_copy,color = c.primary) },onClick = {
                        close()
                        host.pick(Slot.LEFT,"pair-file",multiple = true)
                    })
                DropdownMenuItem(text = { Text("对比文件夹") },
                    leadingIcon = { Symbol(R.drawable.ic_folder_fill,color = c.primary) },onClick = {
                        close()
                        host.pick(Slot.LEFT,"pair-tree")
                    })
                DropdownMenuItem(text = { Text("试用示例") },
                    leadingIcon = { Symbol(R.drawable.ic_science,color = c.primary) },onClick = {
                        close()
                        vm.overlay = Overlay.EXAMPLE
                    })
                if (vm.recipe.left != null || vm.recipe.right != null) {
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                    DropdownMenuItem(text = { Text("清空两侧") },
                        leadingIcon = { Symbol(R.drawable.ic_close) },onClick = {
                            close()
                            vm.recipe = vm.recipe.copy(left = null,right = null)
                            vm.login = Login()
                        })
                }
            }
        }
    }
}
