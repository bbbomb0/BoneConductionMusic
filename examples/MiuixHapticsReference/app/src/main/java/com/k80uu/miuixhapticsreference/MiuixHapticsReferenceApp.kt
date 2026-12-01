package com.k80uu.miuixhapticsreference

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.roundToInt

/** Complete Android sample: one theme, one popup host, UI feedback only; no PCM device API. */
@Composable
fun MiuixHapticsReferenceApp() {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var enabled by rememberSaveable { mutableStateOf(true) }
    var reduced by rememberSaveable { mutableStateOf(false) }
    var pcmBusy by rememberSaveable { mutableStateOf(false) }
    var dark by rememberSaveable { mutableStateOf(false) }
    val lists = listOf(rememberLazyListState(), rememberLazyListState(), rememberLazyListState())
    val states = rememberSaveableStateHolder()
    val controller = remember(dark) { ThemeController(if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light) }
    BackHandler(page != 0) { page = 0 }

    MiuixTheme(controller = controller) {
        UiFeedbackScope(allowed = { enabled && !reduced && !pcmBusy }) {
            val haptics = rememberUiHaptics()
            Scaffold(topBar = { TopAppBar(title = "Miuix 触感实验室") }, bottomBar = {
                ReferenceNavigation(page) {
                    if (page != it) haptics.pageNavigation()
                    page = it
                }
            }) { padding ->
                DirectionalPageHost(page, reduced, Modifier.fillMaxSize()) { visible ->
                    states.SaveableStateProvider(visible) {
                        LazyColumn(state = lists[visible], modifier = Modifier.fillMaxSize().scrollEndHaptic(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp,
                                top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            item { BasicComponent(title = if (pcmBusy) "模拟 PCM 占用：触感已暂停" else "仅测试界面触感",
                                summary = "本工程不打开音频、PCM 或 Root 设备，不会调整系统媒体音量。系统关闭触感时不会强制开启。") }
                            when (visible) {
                                0 -> {
                                    item { SmallTitle("开关与刻度") }
                                    item { BasicFeedbackExamples(enabled && !reduced && !pcmBusy) }
                                    item { SmallTitle("展开与确认") }
                                    item { DisclosureExample(reduced) }
                                }
                                1 -> {
                                    item { SmallTitle("长按与拖拽") }
                                    item { GestureExamples() }
                                    item { SmallTitle("页面转场") }
                                    item { BasicComponent(title = "轻移、渐变与细微缩放", summary = "底部导航前进从右入场，返回从左入场；三页状态独立保留。减少动态效果时不播放页面与展开动画。") }
                                    items(10) { index -> BasicComponent(title = "滚动边界示例 ${index + 1}", summary = "快速滑动到列表首尾触发 Miuix scrollEndHaptic；抵达同一边界不重复轰炸。") }
                                }
                                2 -> {
                                    item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                        SwitchPreference(checked = enabled, onCheckedChange = { enabled = it }, title = "界面触感", summary = "统一控制内置组件和自定义手势。")
                                        SwitchPreference(checked = reduced, onCheckedChange = { reduced = it }, title = "减少动态效果", summary = "关闭页面、展开动画与非必要触感。")
                                        SwitchPreference(checked = pcmBusy, onCheckedChange = { pcmBusy = it }, title = "模拟 PCM / 自检占用", summary = "立即拦截后续所有界面触感，退出模拟后恢复。不会实际驱动 PCM。")
                                        SwitchPreference(checked = dark, onCheckedChange = { dark = it }, title = "深色主题", summary = "检查 Miuix 语义颜色与弹窗层级。")
                                    } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BasicFeedbackExamples(hapticsEnabled: Boolean) {
    var checked by rememberSaveable { mutableStateOf(false) }
    var value by rememberSaveable { mutableFloatStateOf(50f) }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(checked = checked, onCheckedChange = { checked = it }, title = "Miuix 原生开关", summary = "使用组件内置 ToggleOn / ToggleOff，不在回调里重复振动。")
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("关键刻度 · ${value.roundToInt()}%", style = MiuixTheme.textStyles.body1)
            Slider(value, onValueChange = { value = it }, valueRange = 0f..100f,
                showKeyPoints = true, keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                hapticEffect = if (hapticsEnabled) SliderDefaults.SliderHapticEffect.Step else SliderDefaults.SliderHapticEffect.None,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "关键刻度示例" })
        }
    }
}

@Composable
private fun DisclosureExample(reduced: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf(false) }
    val haptics = rememberUiHaptics()
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(if (expanded) "收起内容" else "展开内容", onClick = { haptics.expand(); expanded = !expanded }, modifier = Modifier.fillMaxWidth())
            if (reduced) {
                if (expanded) Text("展开只改变显示，不改变业务开关。")
            } else AnimatedVisibility(expanded,
                enter = expandVertically(tween(220)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(100))) { Text("展开只改变显示，不改变业务开关。") }
            TextButton("确认操作示例", onClick = { dialog = true }, modifier = Modifier.fillMaxWidth())
        }
    }
    OverlayDialog(show = dialog, title = "应用这个选择？", summary = "双按钮等宽并排，取消不提交任何内容。", onDismissRequest = { dialog = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("取消", onClick = { dialog = false }, modifier = Modifier.weight(1f))
            TextButton("应用", onClick = { haptics.selection(); dialog = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun GestureExamples() {
    val haptics = rememberUiHaptics()
    var message by rememberSaveable { mutableStateOf("长按这里试试") }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(16.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer)
                .combinedClickable(role = Role.Button, hapticFeedbackEnabled = false,
                    onLongClickLabel = "测试长按触感", onLongClick = { haptics.longPress(); message = "已收到长按" },
                    onClick = { message = "短按不触发长按反馈" }), contentAlignment = Alignment.Center) {
                Text(message)
            }
            Text("左右拖到边界", style = MiuixTheme.textStyles.body1)
            BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(16.dp))
                .background(MiuixTheme.colorScheme.secondaryContainer)) {
                val density = LocalDensity.current
                val limit = with(density) { (maxWidth - 56.dp).toPx().coerceAtLeast(0f) }
                var position by remember { mutableFloatStateOf(0f) }
                var edge by remember { mutableIntStateOf(0) }
                val draggableState = rememberDraggableState { delta ->
                    position = (position + delta).coerceIn(0f, limit)
                    val nextEdge = when { position <= 0f -> -1; position >= limit -> 1; else -> 0 }
                    if (nextEdge != 0 && nextEdge != edge) haptics.dragBoundary()
                    edge = nextEdge
                }
                Box(Modifier.offset { IntOffset(position.coerceIn(0f, limit).roundToInt(), 0) }
                    .size(56.dp).clip(RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.primary)
                    .draggable(draggableState, Orientation.Horizontal)
                    .semantics { contentDescription = "拖拽边界触感示例"; stateDescription = "${if (limit > 0) (position / limit * 100).roundToInt() else 0}%" },
                    contentAlignment = Alignment.Center) { Text("拖动", color = MiuixTheme.colorScheme.onPrimary) }
            }
            Text("长按与边界反馈采用语义触感，不硬编码波形、强度或 Root 马达指令。", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}
