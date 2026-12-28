package io.github.chidc.diffeverything

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Morph
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

internal class BadgeMorph(val morph: Morph,val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val p = morph.toPath(t.coerceIn(0f,1f))
        p.transform(Matrix().apply { scale(size.width,size.height) })
        p.translate(size.center - p.getBounds().center)
        return Outline.Generic(p)
    }
}

@Composable
private fun SourceCard(vm: DiffModel, where: Slot, modifier: Modifier, rotation: Float, compact: Boolean) {
    val host = LocalHost.current
    val left = where == Slot.LEFT
    val src = vm.source(where)
    val task = vm.recipe.task
    val bg by animateColorAsState(if (left) c.primaryContainer else c.tertiaryContainer, label = "side")
    val fg = if (left) c.primary else c.tertiary
    val ink = if (left) c.onPrimaryContainer else c.onTertiaryContainer
    val solid = if (left) c.onPrimary else c.onTertiary
    val role = when {
        task == Task.MERGE -> if (left) "分支 A" else "分支 B"
        task == Task.APPLY -> if (left) "原文件" else "补丁"
        task == Task.SYNC -> if (left) "左侧" else "右侧"
        else -> if (left) "基准" else "对比"
    }
    val title = when (task) {
        Task.SYNC -> "选择文件夹"
        Task.VISUAL -> "选择 PDF"
        Task.IMAGE -> "选择图片"
        Task.OCR -> "选择文件"
        Task.GIT -> "选择仓库"
        Task.APPLY -> if (left) "选择输入" else "选择补丁"
        Task.DIFF -> when (vm.quick) {
            Quick.APPS -> "选择应用"
            Quick.FILES -> "选择文件"
            Quick.TEXT -> "输入文本"
            Quick.OTHER -> "选择来源"
        }
        else -> "选择输入"
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = LocalMotion.current
    val spec = movement.fastSpatialSpec<Float>()
    val round by animateFloatAsState(if (pressed && motion) 40f else 10f, spec,label = "round")
    val amount by animateFloatAsState(if (src != null || pressed) 1f else 0f,
        if (motion) movement.defaultSpatialSpec() else snap(),label = "morph")
    val target = when (src?.type) {
        Origin.ARCHIVED, Origin.APP -> MaterialShapes.Circle
        Origin.TREE, Origin.FILE -> MaterialShapes.Slanted
        Origin.LINK -> MaterialShapes.Gem
        else -> if (left) MaterialShapes.Clover4Leaf else MaterialShapes.Cookie7Sided
    }
    val morph = remember(left,target) { Morph(if (left) MaterialShapes.Cookie9Sided else MaterialShapes.PuffyDiamond, target) }
    val inner = round.dp
    val outer = 32.dp
    val shape = if (left) RoundedCornerShape(outer,inner,inner,outer) else RoundedCornerShape(inner,outer,outer,inner)
    Surface(onClick = { vm.pickThenCompare = false; host.choose(where,true) },
        modifier = modifier.heightIn(min = if (compact) 164.dp else 202.dp).semantics {
            contentDescription = "$role · ${src?.title ?: title}"
        },interactionSource = interaction,shape = shape,color = bg,contentColor = ink) {
        Box(contentAlignment = Alignment.Center) {
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = 18.dp,end = 4.dp,top = 5.dp)
                .height(42.dp),verticalAlignment = Alignment.CenterVertically) {
                Text(if (left) "A" else "B",style = type.titleMedium,fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.width(5.dp))
                Text(role,style = type.labelMedium,fontWeight = FontWeight.SemiBold,modifier = Modifier.weight(1f))
                if (src != null) IconAction(R.drawable.ic_close,"移除$role") { vm.recipe = vm.recipe.with(where,null) }
            }
            Column(Modifier.fillMaxWidth().padding(top = 42.dp,bottom = 19.dp,start = 12.dp,end = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(if (compact) 61.dp else 82.dp),contentAlignment = Alignment.Center) {
                    Surface(Modifier.matchParentSize().graphicsLayer {
                        rotationZ = (if (left) -9f else 8f) + rotation * (if (left) 1f else -1f) + amount * 18f
                    },shape = BadgeMorph(morph,amount),color = if (src?.isApp == true) panel else fg) {}
                    AnimatedContent(src, label = "source", transitionSpec = {
                        if (!motion) EnterTransition.None togetherWith ExitTransition.None
                        else (fadeIn() + scaleIn(initialScale = .56f)) togetherWith (fadeOut() + scaleOut(targetScale = .68f))
                    }) { value ->
                        if (value != null && value.isApp) AppIcon(value.value,if (compact) 48.dp else 66.dp)
                        else Symbol(value?.let { originIcon(it.type) } ?: if (left) R.drawable.ic_remove else R.drawable.ic_add,
                            size = if (compact) 34.dp else 42.dp,color = solid)
                    }
                }
                Gap(if (compact) 10 else 15)
                Text(src?.title ?: title,style = type.titleMedium,fontWeight = FontWeight.Bold,maxLines = 1,
                    overflow = TextOverflow.Ellipsis,textAlign = TextAlign.Center)
                if (src != null) {
                    val caption = src.remark.ifBlank {
                        when(src.type) {
                            Origin.TEXT -> "${src.value.length} 字符"
                            Origin.APP -> src.value
                            Origin.ARCHIVED -> "来自快照"
                            Origin.FILE -> "本地文件"
                            Origin.TREE -> "本地文件夹"
                            Origin.EXAMPLE -> "示例文件"
                            Origin.LINK -> "远程输入"
                        }
                    }
                    Text(caption, style = type.bodySmall,color = ink.copy(alpha = .84f),maxLines = 1,overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun PairInput(vm: DiffModel,compact: Boolean) {
    val haptic = LocalHapticFeedback.current
    var turns by remember { mutableIntStateOf(0) }
    val rotation by animateFloatAsState(turns * 180f,if (LocalMotion.current) movement.slowSpatialSpec() else snap(),label = "swap")
    val r = vm.recipe
    Box(Modifier.fillMaxWidth().animateContentSize(),contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SourceCard(vm,Slot.LEFT,Modifier.weight(1f).fillMaxHeight(),rotation,compact)
            SourceCard(vm,Slot.RIGHT,Modifier.weight(1f).fillMaxHeight(),rotation,compact)
        }
        if (r.task != Task.APPLY) {
            Surface(shape = CircleShape,color = c.surface) {
                FilledIconButton(onClick = {
                    turns++
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.recipe = r.copy(left = r.right,right = r.left)
                },shapes = IconButtonDefaults.shapes(), colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = panel, contentColor = c.onSurface),modifier = Modifier.padding(2.dp)) {
                    Symbol(R.drawable.ic_compare_arrows_fill,"交换两侧",26.dp,color = c.primary,modifier = Modifier.rotate(rotation))
                }
            }
        }
    }
}

@Composable
private fun QuickText(vm: DiffModel) {
    val r = vm.recipe
    val both = listOf(Slot.LEFT,Slot.RIGHT)
    both.forEachIndexed { index,slot ->
        val isLeft = index == 0
        val src = vm.source(slot)
        val text = src?.takeIf { it.type == Origin.TEXT }?.value.orEmpty()
        val name = if (isLeft) "A.txt" else "B.txt"
        OutlinedTextField(boundText(text) { value ->
            vm.recipe = vm.recipe.with(slot,Source(Origin.TEXT,src?.name ?: name,value))
        },Modifier.fillMaxWidth(),lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.MultiLine(3,7),
            label = { Text(if (isLeft) "A  基准文本" else "B  对比文本") },placeholder = { Text("输入或粘贴文本") },
            trailingIcon = { IconAction(R.drawable.ic_edit_note,"全屏编辑") { vm.edit(slot,Origin.TEXT) } },
            shape = RoundedCornerShape(22.dp),textStyle = type.bodyMedium.copy(fontFamily = mono),
            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = panel, focusedContainerColor = panel,
                unfocusedBorderColor = c.outlineVariant))
        if (isLeft) {
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.Center) {
                IconAction(R.drawable.ic_swap_vert,"交换文本") { vm.recipe = r.copy(left = r.right,right = r.left) }
            }
        }
    }
}

@Composable
fun CompareView(vm: DiffModel,home: Boolean) {
    val host = LocalHost.current
    val r = vm.recipe
    val task = r.task
    val isText = task == Task.DIFF && vm.quick == Quick.TEXT
    val recent = vm.entries.maxByOrNull { it.created }
    val snap = vm.snaps.homeSnapshot()
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val narrow = with(androidx.compose.ui.platform.LocalDensity.current) { window.width.toDp() < 365.dp }
    LazyColumn(Modifier.fillMaxSize(),contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 28.dp)) {
        if (home) item {
            PageTitle("快速对比") {
                FilledTonalButton(onClick = { vm.to(Page.OPTIONS) },shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 14.dp,vertical = 8.dp)) {
                    Symbol(R.drawable.ic_tune,size = 19.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(when {
                        r.options.hash -> r.options["mode"].uppercase()
                        r.options.full -> "完整"
                        r.options.values.isNotEmpty() -> "自定义"
                        else -> "精简"
                    })
                }
            }
            Segment(Quick.entries.map { it.title },vm.quick.ordinal,icons = if (narrow) emptyList() else
                listOf(R.drawable.ic_apps,R.drawable.ic_description,R.drawable.ic_edit_note,R.drawable.ic_more_horiz)) {
                val mode = Quick.entries[it]
                vm.switchQuick(mode)
                if (mode == Quick.OTHER) vm.showSources(if (vm.recipe.left == null) Slot.LEFT else Slot.RIGHT)
            }
            Gap(14)
        }
        if (!home) item {
            TaskIntro(task)
            Gap(18)
        }
        item {
            AnimatedContent(isText, label = "input type", transitionSpec = {
                (fadeIn() + expandVertically(expandFrom = Alignment.Top)) togetherWith fadeOut()
            }) { edit ->
                if (edit) Column(Modifier.fillMaxWidth()) { QuickText(vm) }
                else PairInput(vm,narrow)
            }
            if (task == Task.MERGE) {
                Gap(10)
                Tile("共同基准",r.base?.name ?: "选择两个分支的原始文件或文件夹",R.drawable.ic_call_split) { vm.showSources(Slot.BASE) }
            }
            if (!home) ToolRules(vm)
            Gap(14)
            val start: () -> Unit = {
                if (isText) {
                    val latest = vm.recipe
                    vm.recipe = latest.copy(left = latest.left ?: Source(Origin.TEXT,"A.txt",""), right = latest.right ?: Source(Origin.TEXT,"B.txt",""))
                }
                host.start()
            }
            if (home) StartComparison(vm,start)
            else Primary(when(task) {
                Task.SYNC -> "预览同步计划"
                Task.MERGE -> "生成合并结果"
                Task.APPLY -> "应用到副本"
                Task.PATCH -> "生成补丁"
                else -> "开始对比"
            },if (r.isReport) R.drawable.ic_difference else taskIcon(task),onClick = start)
            if (!home) {
                Gap(14)
                Tile("比较设置","过滤、忽略规则、报告和资源限制",R.drawable.ic_tune) { vm.to(Page.OPTIONS) }
            }
        }
        if (home) {
            item {
                Gap(14)
                GroupTitle("应用快照",more = if (snap == null) "查看全部" else "${vm.snaps.size} 份") {
                    vm.tab(Page.SNAPSHOTS)
                }
                SnapshotTeaser(vm,snap)
            }
            item {
                Gap(10)
                GroupTitle(if (recent != null) "最近对比" else "快速开始",more = if (recent != null) "全部记录" else null) {
                    vm.tab(Page.HISTORY)
                }
                if (recent != null) EntryTile(vm,recent)
                else {
                    Tile("安装包与已安装应用","选择 APK，自动匹配同名包",R.drawable.ic_apk_install,0,2) {
                        host.pick(Slot.RIGHT,"apk")
                    }
                    Tile("试用示例","文本、结构化数据、图片和表格",R.drawable.ic_science,1,2) { vm.overlay = Overlay.EXAMPLE }
                }
            }
        }
    }
}

@Composable fun SnapshotTeaser(vm: DiffModel, snap: SnapshotInfo?) {
    val count = if (vm.loadingApps && vm.apps.isEmpty()) "正在读取应用列表" else
        "${vm.apps.size} 个应用  ·  ${vm.apps.count { !it.system }} 个用户应用"
    Surface(onClick = { if (snap == null) vm.showCapture() else vm.compareSnapshots(snap.id) },
        shape = cardShape,color = panel,modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp,end = 13.dp,top = 16.dp,bottom = 16.dp),verticalAlignment = Alignment.CenterVertically) {
            Flower(R.drawable.ic_layers_fill,c.tertiaryContainer,c.onTertiaryContainer,MaterialShapes.Cookie9Sided,54.dp,-7f)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val action = when {
                    snap == null -> "创建全应用快照"
                    snap.isFullDevice -> "与当前设备对比"
                    else -> "与当前版本对比"
                }
                Text(action,style = type.titleMedium,maxLines = 1,overflow = TextOverflow.Ellipsis)
                Text(if (snap == null) count else "${snap.name}  ·  ${snap.count} 个应用",style = type.bodySmall,
                    color = c.onSurfaceVariant,maxLines = 2,overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(3.dp))
            IconAction(R.drawable.ic_add,"创建快照",true) { vm.showCapture() }
        }
    }
}
