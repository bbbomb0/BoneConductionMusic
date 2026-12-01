package com.k80uu.boneconduction

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal data class AccentPalette(val name: String, val seed: Color?)
// Keep the first three persisted indices compatible with previous builds.
internal val accentPalettes = listOf(
    AccentPalette("澎湃蓝", Color(0xFF3482FF)),
    AccentPalette("共振青", Color(0xFF168B8B)),
    AccentPalette("星轨靛", Color(0xFF6554C0)),
    AccentPalette("跟随壁纸", null),
    AccentPalette("暖日橙", Color(0xFFBB5823)),
    AccentPalette("雾樱粉", Color(0xFFB34A76)),
)

@Composable
internal fun BoneConductionApp(activity: MainActivity) {
    val palette = accentPalettes[activity.accentPalette.coerceIn(accentPalettes.indices)]
    val nativePalette = activity.accentPalette == 0
    val colorMode = when (activity.themeMode) {
        1 -> if (nativePalette) ColorSchemeMode.Light else ColorSchemeMode.MonetLight
        2 -> if (nativePalette) ColorSchemeMode.Dark else ColorSchemeMode.MonetDark
        else -> if (nativePalette) ColorSchemeMode.System else ColorSchemeMode.MonetSystem
    }
    val controller = remember(colorMode, palette.seed) { ThemeController(colorMode, keyColor = palette.seed) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showBufferPicker by rememberSaveable { mutableStateOf(false) }
    var labExpanded by rememberSaveable { mutableStateOf(false) }
    val lists = listOf(rememberLazyListState(), rememberLazyListState(), rememberLazyListState())
    val pageStates = rememberSaveableStateHolder()
    val scrollBehaviors = listOf(MiuixScrollBehavior(), MiuixScrollBehavior(), MiuixScrollBehavior())
    val scrollBehavior = scrollBehaviors[page]
    val pcmAvailable = activity.isK80U && (activity.directPcmRoute ||
        (activity.serviceRunning && activity.activeSource == Prefs.SOURCE_MIC))
    val titles = listOf("声动引擎", "声音调校", "设置")
    val navTitles = listOf("播放", "调校", "设置")
    val icons = listOf(R.drawable.ic_playback, R.drawable.ic_tune, R.drawable.ic_settings)
    MiuixTheme(controller = controller) {
        CompositionLocalProvider(LocalReducedMotion provides activity.reducedMotion) {
          UiFeedbackScope(allowed = activity::uiHapticsAllowed) {
            val uiHaptics = rememberUiHaptics()
            BackHandler(enabled = page != 0) { uiHaptics.pageNavigation(); page = 0 }
            Scaffold(
                modifier = Modifier.fillMaxSize(), containerColor = MiuixTheme.colorScheme.surface,
                topBar = {
                    TopAppBar(title = titles[page], largeTitle = titles[page], scrollBehavior = scrollBehavior,
                        actions = { IconButton(onClick = { showAbout = true }) {
                            Icon(painterResource(R.drawable.ic_about), "关于声动引擎", tint = MiuixTheme.colorScheme.onSurface)
                        } })
                },
                bottomBar = {
                    NavigationBar(showDivider = false) {
                        navTitles.forEachIndexed { index, title ->
                            NavigationBarItem(selected = page == index, onClick = {
                                if (page != index) uiHaptics.pageNavigation()
                                page = index
                            },
                                icon = ImageVector.vectorResource(icons[index]), label = title)
                        }
                    }
                },
            ) { insets ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    DirectionalPageHost(page = page, reducedMotion = activity.reducedMotion) { visiblePage ->
                      pageStates.SaveableStateProvider(visiblePage) {
                        LazyColumn(
                            state = lists[visiblePage],
                            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize()
                                .nestedScroll(scrollBehaviors[visiblePage].nestedScrollConnection)
                                .scrollEndHaptic()
                                .consumeWindowInsets(insets),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp,
                                top = insets.calculateTopPadding() + 8.dp, bottom = insets.calculateBottomPadding() + 20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when (visiblePage) {
                                0 -> {
                                    item(key = "hero") { PlaybackCard(activity) }
                                    item { SmallTitle("输出强度") }
                                    item {
                                        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                            SliderPreference(value = activity.gainPercent.toFloat(), onValueChange = activity::previewGain,
                                                onValueChangeFinished = activity::commitGain, valueRange = 10f..200f,
                                                title = "增益", valueText = "${activity.gainPercent}%",
                                                summary = "控制输出强度；高增益可能损坏振动单元，请从低值开始")
                                        }
                                    }
                                    if (pcmAvailable) {
                                        item { SmallTitle("跟上音乐") }
                                        item(key = "sync") { AudioSyncCard(activity) }
                                    }
                                    item {
                                        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                            if (pcmAvailable) ArrowPreference(title = "输出缓冲",
                                                summary = "${PcmBufferConfig.at(activity.pcmBufferIndex).choice()} · 播放中也可切换",
                                                enabled = !activity.safetyExiting, onClick = { showBufferPicker = true })
                                            ArrowPreference(title = "声音与震动效果", summary = "人声清晰、频率和强弱调整", onClick = {
                                                uiHaptics.pageNavigation()
                                                page = 1
                                            })
                                        }
                                    }
                                    item { SupportingText("扬声器音量由你控制；启动与调节不会自动改变系统音量") }
                                }
                                1 -> {
                                    item { SupportingText("保留歌曲原本内容，只调整你开启的效果；展开参数不会开启功能，收起也不会关闭") }
                                    if (pcmAvailable) {
                                        item { DspControls(activity) }
                                    } else {
                                        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                            BasicComponent(title = "声音调校用于 PCM 输出", summary = "在设置中启用 PCM 直接输出后，可调整人声、频率与音频同步")
                                        } }
                                    }
                                }
                                2 -> {
                                    item { SmallTitle("外观") }
                                    item { AppearanceCard(activity) }
                                    item { SmallTitle("输出方式") }
                                    item {
                                        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                            if (activity.isK80U) {
                                                SwitchPreference(checked = activity.directPcmRoute, onCheckedChange = activity::setDirectPcmRoute,
                                                    title = "PCM 直接输出", summary = "把捕获声音送到振动单元；切换方式需要先停止输出", enabled = !activity.serviceRunning)
                                                ArrowPreference(title = "输出缓冲", summary = activity.pcmBufferStatus,
                                                    onClick = { showBufferPicker = true }, enabled = !activity.safetyExiting)
                                            }
                                            if (!activity.directPcmRoute) {
                                                SwitchPreference(checked = activity.replayAudio, onCheckedChange = activity::setReplayAudio,
                                                    title = "回放捕获的声音", summary = "在兼容通路播放捕获音频，可能听到延迟的第二路声音", enabled = !activity.serviceRunning)
                                                SwitchPreference(checked = activity.earpiece, onCheckedChange = activity::setEarpiece,
                                                    title = "从听筒回放", summary = "仅改变兼容回放的输出位置", enabled = activity.replayAudio && !activity.serviceRunning)
                                            }
                                            ArrowPreference(title = "通知与后台运行", summary = "管理通知权限和后台运行设置", onClick = activity::openNotificationSettings)
                                        }
                                    }
                                    item { SmallTitle("检查与维护") }
                                    item { DigitalDiagnostics(activity) }
                                    if (activity.isK80U) item {
                                        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                            DisclosureRow("引擎自检", "有声测试；运行前先停止实时输出", labExpanded, { labExpanded = !labExpanded })
                                            Reveal(labExpanded) {
                                                ArrowPreference(title = activity.selfTestButtonText, summary = activity.selfTestStatus, onClick = activity::toggleSelfTest)
                                                ArrowPreference(title = activity.micTestButtonText, summary = activity.micTestStatus, onClick = activity::toggleMicLoopbackTest)
                                            }
                                        }
                                    }
                                    item { ResetSettingsCard(activity) }
                                    item { SupportingText("${if (activity.isK80U) "REDMI K80 Ultra · 0916C PCM\n" else ""}只有实际听到声音或感到振动，才能确认硬件响应；受保护内容可能不允许捕获") }
                                }
                            }
                        }
                      }
                    }
                }
                AboutBottomSheet(show = showAbout, onDismissRequest = { showAbout = false })
                PcmBufferDialog(show = showBufferPicker, selectedIndex = activity.pcmBufferIndex,
                    enabled = !activity.safetyExiting, onSelect = {
                        uiHaptics.selection()
                        activity.setPcmBuffer(it)
                    }, onDismissRequest = { showBufferPicker = false })
                GainSafetyDialog(activity)
            }
          }
        }
    }
}

@Composable
private fun PlaybackCard(activity: MainActivity) {
    val needsAttention = activity.statusText.let { it.contains("未确认") || it.contains("失败") || it.contains("错误") || it.contains("请勿") }
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val status = when { needsAttention -> "需要处理"; activity.serviceRunning -> "正在输出"; else -> "已停止" }
    val pillColor = if (needsAttention) MiuixTheme.colorScheme.errorContainer else if (activity.serviceRunning) MiuixTheme.colorScheme.tertiaryContainer else MiuixTheme.colorScheme.secondaryContainer
    val pillText = if (needsAttention) MiuixTheme.colorScheme.onErrorContainer else if (activity.serviceRunning) MiuixTheme.colorScheme.onTertiaryContainer else MiuixTheme.colorScheme.onSecondaryContainer
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("随音乐而动", style = MiuixTheme.textStyles.title2)
                    Text(if (activity.serviceRunning) "${if (activity.activeSource == Prefs.SOURCE_SYSTEM) "系统音频" else "麦克风"} · ${if (activity.directPcmRoute || activity.activeSource == Prefs.SOURCE_MIC) "PCM 输出" else "兼容触觉"}" else "让声音，成为触感",
                        style = MiuixTheme.textStyles.footnote1, color = muted)
                }
                Text(status, modifier = Modifier.clip(RoundedCornerShape(50)).background(pillColor).padding(horizontal = 12.dp, vertical = 7.dp),
                    style = MiuixTheme.textStyles.footnote1, color = pillText)
            }
            DigitalSpectrumView(activity.serviceRunning,
                activity.directPcmRoute || activity.activeSource == Prefs.SOURCE_MIC,
                activity.activeSource, activity.reducedMotion)
            if (needsAttention) Text("${activity.statusText.substringBefore('\n')}；请到设置查看运行详情",
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
            if (activity.serviceRunning) {
                Button(onClick = activity::stopHaptics, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) { Text("停止输出") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = activity::startSystemAudio, modifier = Modifier.weight(1f), enabled = !needsAttention && !activity.safetyExiting,
                        colors = ButtonDefaults.buttonColorsPrimary()) { Text("系统音频") }
                    Button(onClick = activity::startMicrophone, modifier = Modifier.weight(1f), enabled = !needsAttention && !activity.safetyExiting) { Text("麦克风") }
                }
                Text("选择声音来源开始，系统音频需要屏幕捕获授权", style = MiuixTheme.textStyles.footnote1, color = muted)
            }
        }
    }
}

@Composable
private fun AppearanceCard(activity: MainActivity) {
    val haptics = rememberUiHaptics()
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        OverlayDropdownPreference(title = "深浅外观", items = listOf("跟随系统", "浅色", "深色"),
            selectedIndex = activity.themeMode, onSelectedIndexChange = activity::setThemeMode)
        BasicComponent(title = "主题色", summary = "${accentPalettes[activity.accentPalette].name} · 自动搭配文字、卡片与控件")
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).selectableGroup()) {
            val columns = if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.3f) 2 else 3
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                accentPalettes.chunked(columns).forEachIndexed { row, entries ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.forEachIndexed { column, palette ->
                            val index = row * columns + column
                            val selected = activity.accentPalette == index
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                .background(if (selected) MiuixTheme.colorScheme.tertiaryContainer else MiuixTheme.colorScheme.surface)
                                .selectable(selected, role = Role.RadioButton, onClick = {
                                    if (!selected) haptics.selection()
                                    activity.setAccentPalette(index)
                                })
                                .padding(horizontal = 4.dp, vertical = 12.dp).heightIn(min = 54.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Box(Modifier.size(24.dp).clip(CircleShape).background(palette.seed ?: MiuixTheme.colorScheme.primary)
                                    .then(if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.onTertiaryContainer, CircleShape) else Modifier))
                                Text(palette.name, style = MiuixTheme.textStyles.footnote1,
                                    color = if (selected) MiuixTheme.colorScheme.onTertiaryContainer else MiuixTheme.colorScheme.onSurfaceContainer)
                            }
                        }
                    }
                }
            }
        }
        SwitchPreference(checked = activity.reducedMotion, onCheckedChange = activity::setReducedMotion,
            title = "减少动态效果", summary = "页面与展开内容即时切换，同时停用界面触感")
        SwitchPreference(checked = activity.uiHapticsEnabled, onCheckedChange = activity::setUiHaptics,
            title = "界面触感", summary = "轻触反馈随系统设置；输出和自检期间自动暂停，不影响音乐振动",
            enabled = !activity.reducedMotion)
    }
}
