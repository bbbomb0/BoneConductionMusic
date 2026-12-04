package com.k80uu.boneconduction

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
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
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Immutable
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

private val PAGE_TITLES = listOf("声动引擎", "声音调校", "设置")
private val NAV_TITLES = listOf("播放", "调校", "设置")
private val NAV_ICONS = listOf(R.drawable.ic_playback, R.drawable.ic_tune, R.drawable.ic_settings)
private val THEME_ITEMS = listOf("跟随系统", "浅色", "深色")
private val SAFE_GAIN_PRESETS = listOf(35 to "35% 标准", 50 to "50% 均衡", 60 to "60% 饱满")

@Composable
internal fun BoneConductionApp(
    playback: PlaybackUiState,
    appearance: AppearanceUiState,
    outputRoute: OutputRouteUiState,
    isPcmTestRunning: Boolean,
    gainWarningVisible: Boolean,
    pcmBufferStatusProvider: () -> String,
    selfTestProvider: () -> SelfTestUiState,
    diagnosticsProvider: () -> DiagnosticsUiState,
    gainWarningProvider: () -> GainWarningUiState,
    dspParameters: DspParameters,
    gainPercent: Int,
    actions: EngineActions,
) {
    val palette = accentPalettes[appearance.accentPalette.coerceIn(accentPalettes.indices)]
    val nativePalette = appearance.accentPalette == 0
    val colorMode = when (appearance.themeMode) {
        1 -> if (nativePalette) ColorSchemeMode.Light else ColorSchemeMode.MonetLight
        2 -> if (nativePalette) ColorSchemeMode.Dark else ColorSchemeMode.MonetDark
        else -> if (nativePalette) ColorSchemeMode.System else ColorSchemeMode.MonetSystem
    }
    val controller = remember(colorMode, palette.seed) { ThemeController(colorMode, keyColor = palette.seed) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showBufferPicker by rememberSaveable { mutableStateOf(false) }
    var labExpanded by rememberSaveable { mutableStateOf(false) }
    val list0 = rememberLazyListState()
    val list1 = rememberLazyListState()
    val list2 = rememberLazyListState()
    val lists = remember(list0, list1, list2) { listOf(list0, list1, list2) }
    val pageStates = rememberSaveableStateHolder()
    val scroll0 = MiuixScrollBehavior()
    val scroll1 = MiuixScrollBehavior()
    val scroll2 = MiuixScrollBehavior()
    val scrollBehaviors = remember(scroll0, scroll1, scroll2) { listOf(scroll0, scroll1, scroll2) }
    val scrollBehavior = scrollBehaviors[page]
    val pcmAvailable = playback.pcmAvailable
    val controlsEnabled = HighGainConsent.isGainAllowed(gainPercent) && !gainWarningVisible && !playback.safetyExiting
    val isBalancedReferenceActive = remember(dspParameters) { matchedScenePreset(dspParameters) == 1 }

    MiuixTheme(controller = controller) {
        CompositionLocalProvider(LocalReducedMotion provides appearance.reducedMotion) {
            UiFeedbackScope(allowed = actions.uiHapticsAllowed) {
                val uiHaptics = rememberUiHaptics()
                BackHandler(enabled = page != 0) { uiHaptics.pageNavigation(); page = 0 }
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MiuixTheme.colorScheme.surface,
                    topBar = {
                        TopAppBar(
                            title = PAGE_TITLES[page],
                            largeTitle = PAGE_TITLES[page],
                            scrollBehavior = scrollBehavior,
                            actions = {
                                IconButton(onClick = { showAbout = true }) {
                                    Icon(
                                        painterResource(R.drawable.ic_about),
                                        "关于声动引擎",
                                        tint = MiuixTheme.colorScheme.onSurface,
                                    )
                                }
                            },
                        )
                    },
                    bottomBar = {
                        NavigationBar(showDivider = false) {
                            NAV_TITLES.forEachIndexed { index, title ->
                                NavigationBarItem(
                                    selected = page == index,
                                    onClick = {
                                        if (page != index) uiHaptics.pageNavigation()
                                        page = index
                                    },
                                    icon = ImageVector.vectorResource(NAV_ICONS[index]),
                                    label = title,
                                )
                            }
                        }
                    },
                ) { insets ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        DirectionalPageHost(page = page, reducedMotion = appearance.reducedMotion) { visiblePage ->
                            pageStates.SaveableStateProvider(visiblePage) {
                                LazyColumn(
                                    state = lists[visiblePage],
                                    modifier = Modifier.widthIn(max = 680.dp).fillMaxSize()
                                        .nestedScroll(scrollBehaviors[visiblePage].nestedScrollConnection)
                                        .scrollEndHaptic()
                                        .consumeWindowInsets(insets),
                                    contentPadding = PaddingValues(
                                        start = 12.dp,
                                        end = 12.dp,
                                        top = insets.calculateTopPadding() + 8.dp,
                                        bottom = insets.calculateBottomPadding() + 20.dp,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    when (visiblePage) {
                                        0 -> {
                                            item(key = "hero") { PlaybackCard(playback, actions) }
                                            item(key = "gain_title") { SmallTitle("输出强度") }
                                            item(key = "gain_card") {
                                                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                                    SliderPreference(
                                                        value = gainPercent.toFloat(),
                                                        onValueChange = actions.previewGain,
                                                        onValueChangeFinished = actions.commitGain,
                                                        valueRange = 10f..200f,
                                                        title = "增益",
                                                        valueText = "$gainPercent%",
                                                        summary = "控制输出强度；高增益可能损坏振动单元，建议高动态音乐试 50%–60%（<66% 安全区）",
                                                    )
                                                    Row(
                                                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        SAFE_GAIN_PRESETS.forEach { (g, label) ->
                                                            TextButton(
                                                                text = label,
                                                                onClick = {
                                                                    uiHaptics.selection()
                                                                    actions.setSafeGain(g)
                                                                },
                                                                enabled = !gainWarningVisible && !playback.safetyExiting,
                                                                colors = if (gainPercent == g) ButtonDefaults.textButtonColorsPrimary()
                                                                    else ButtonDefaults.textButtonColors(),
                                                                modifier = Modifier.weight(1f),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            if (pcmAvailable) {
                                                item(key = "sync_title") { SmallTitle("跟上音乐") }
                                                item(key = "sync") {
                                                    AudioSyncCard(
                                                        delayMs = dspParameters.delayMs,
                                                        enabled = controlsEnabled,
                                                        hapticsBlocked = playback.serviceRunning || isPcmTestRunning,
                                                        onChange = { ms, save ->
                                                            actions.updateDsp(
                                                                dspParameters.buildUpon().delay(ms.coerceIn(AudioSync.MIN_MS, AudioSync.MAX_MS)).build(),
                                                                save,
                                                            )
                                                        },
                                                        onSave = actions.saveDsp,
                                                        lookaheadMs = AudioSync.lookaheadMs(
                                                            dspParameters.lookahead && !dspParameters.isSignalBypass(),
                                                            48000,
                                                        ),
                                                    )
                                                }
                                            }
                                            item(key = "quick_links") {
                                                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                                    if (pcmAvailable) ArrowPreference(
                                                        title = "0916C 均衡参考方案${if (isBalancedReferenceActive) " · 当前" else ""}",
                                                        summary = "谐振陷波、分频动态与前瞻限幅 + 256×3 缓冲（保留当前增益与同步）",
                                                        enabled = controlsEnabled,
                                                        onClick = {
                                                            uiHaptics.selection()
                                                            actions.applyHifiPreset()
                                                        },
                                                    )
                                                    if (pcmAvailable) ArrowPreference(
                                                        title = "输出缓冲",
                                                        summary = "${PcmBufferConfig.at(outputRoute.pcmBufferIndex).choice()} · 播放中也可切换",
                                                        enabled = !outputRoute.safetyExiting,
                                                        onClick = { showBufferPicker = true },
                                                    )
                                                    ArrowPreference(
                                                        title = "声音与震动效果",
                                                        summary = "场景预设、频率和强弱调整",
                                                        onClick = {
                                                            uiHaptics.pageNavigation()
                                                            page = 1
                                                        },
                                                    )
                                                }
                                            }
                                            item(key = "volume_note") {
                                                SupportingText("扬声器音量由你控制；启动与调节不会自动改变系统音量")
                                            }
                                        }
                                        1 -> {
                                            item(key = "dsp_intro") {
                                                SupportingText("保留歌曲原本内容，只调整你开启的效果；展开参数不会开启功能，收起也不会关闭")
                                            }
                                            if (pcmAvailable) {
                                                item(key = "dsp_controls") {
                                                    DspControls(
                                                        p = dspParameters,
                                                        enabled = controlsEnabled,
                                                        onUpdate = actions.updateDsp,
                                                        onSave = actions.saveDsp,
                                                    )
                                                }
                                            } else {
                                                item(key = "dsp_unavailable") {
                                                    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                                        BasicComponent(
                                                            title = "声音调校用于 PCM 输出",
                                                            summary = "在设置中启用 PCM 直接输出后，可调整人声、频率与音频同步",
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        2 -> {
                                            item(key = "appearance_title") { SmallTitle("外观") }
                                            item(key = "appearance_card") { AppearanceCard(appearance, actions) }
                                            item(key = "output_title") { SmallTitle("输出方式") }
                                            item(key = "output_card") {
                                                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                                    if (outputRoute.isK80U) {
                                                        SwitchPreference(
                                                            checked = outputRoute.directPcmRoute,
                                                            onCheckedChange = actions.setDirectPcmRoute,
                                                            title = "PCM 直接输出",
                                                            summary = "把捕获声音送到振动单元；切换方式需要先停止输出",
                                                            enabled = !outputRoute.serviceRunning && !outputRoute.isTransitioning,
                                                        )
                                                        OutputBufferStatusRow(
                                                            statusProvider = pcmBufferStatusProvider,
                                                            enabled = !outputRoute.safetyExiting,
                                                            onClick = { showBufferPicker = true },
                                                        )
                                                    }
                                                    if (!outputRoute.directPcmRoute) {
                                                        SwitchPreference(
                                                            checked = outputRoute.replayAudio,
                                                            onCheckedChange = actions.setReplayAudio,
                                                            title = "回放捕获的声音",
                                                            summary = "在兼容通路播放捕获音频，可能听到延迟的第二路声音",
                                                            enabled = !outputRoute.serviceRunning && !outputRoute.isTransitioning,
                                                        )
                                                        SwitchPreference(
                                                            checked = outputRoute.earpiece,
                                                            onCheckedChange = actions.setEarpiece,
                                                            title = "从听筒回放",
                                                            summary = "仅改变兼容回放的输出位置",
                                                            enabled = outputRoute.replayAudio && !outputRoute.serviceRunning && !outputRoute.isTransitioning,
                                                        )
                                                    }
                                                    ArrowPreference(
                                                        title = "通知与后台运行",
                                                        summary = "管理通知权限和后台运行设置",
                                                        onClick = actions.openNotificationSettings,
                                                    )
                                                }
                                            }
                                            item(key = "maintenance_title") { SmallTitle("检查与维护") }
                                            item(key = "diagnostics_card") {
                                                DigitalDiagnostics(
                                                    diagnosticsProvider = diagnosticsProvider,
                                                    onExport = actions.exportDiagnostics,
                                                    onExpandedChanged = actions.onDiagnosticsExpandedChanged,
                                                )
                                            }
                                            if (outputRoute.isK80U) item(key = "self_test_card") {
                                                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                                    DisclosureRow("引擎自检", "有声测试；运行前先停止实时输出", labExpanded) {
                                                        labExpanded = !labExpanded
                                                    }
                                                    Reveal(labExpanded) {
                                                        SelfTestRows(
                                                            selfTestProvider = selfTestProvider,
                                                            onToggleSelfTest = actions.toggleSelfTest,
                                                            onToggleMicLoopbackTest = actions.toggleMicLoopbackTest,
                                                        )
                                                    }
                                                }
                                            }
                                            item(key = "reset_card") {
                                                ResetSettingsCard(
                                                    resetEnabled = !gainWarningVisible && !playback.safetyExiting,
                                                    clearEnabled = !outputRoute.serviceRunning && !outputRoute.isTransitioning &&
                                                        !isPcmTestRunning && !gainWarningVisible && !playback.safetyExiting,
                                                    onReset = actions.resetModeDsp,
                                                    onClear = actions.clearPersonalSettings,
                                                )
                                            }
                                            item(key = "device_note") {
                                                SupportingText("${if (outputRoute.isK80U) "REDMI K80 Ultra · 0916C PCM\n" else ""}只有实际听到声音或感到振动，才能确认硬件响应；受保护内容可能不允许捕获")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    AboutBottomSheet(show = showAbout, onDismissRequest = { showAbout = false })
                    PcmBufferDialog(
                        show = showBufferPicker,
                        selectedIndex = outputRoute.pcmBufferIndex,
                        enabled = !outputRoute.safetyExiting,
                        onSelect = {
                            uiHaptics.selection()
                            actions.setPcmBuffer(it)
                        },
                        onDismissRequest = { showBufferPicker = false },
                    )
                    GainSafetyDialogHost(
                        stateProvider = gainWarningProvider,
                        onAccept = actions.acceptHighGainTap,
                        onReject = actions.rejectHighGainAndExit,
                    )
                }
            }
        }
    }
}

@Composable
private fun OutputBufferStatusRow(
    statusProvider: () -> String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = "输出缓冲",
        summary = statusProvider(),
        onClick = onClick,
        enabled = enabled,
    )
}

@Composable
private fun SelfTestRows(
    selfTestProvider: () -> SelfTestUiState,
    onToggleSelfTest: () -> Unit,
    onToggleMicLoopbackTest: () -> Unit,
) {
    val selfTest = selfTestProvider()
    ArrowPreference(
        title = selfTest.selfTestButtonText,
        summary = selfTest.selfTestStatus,
        onClick = onToggleSelfTest,
    )
    ArrowPreference(
        title = selfTest.micTestButtonText,
        summary = selfTest.micTestStatus,
        onClick = onToggleMicLoopbackTest,
    )
}

@Composable
private fun GainSafetyDialogHost(
    stateProvider: () -> GainWarningUiState,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    GainSafetyDialog(
        state = stateProvider(),
        onAccept = onAccept,
        onReject = onReject,
    )
}

@Composable
private fun PlaybackCard(state: PlaybackUiState, actions: EngineActions) {
    val needsAttention = state.needsAttention
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val status = when {
        needsAttention -> "需要处理"
        state.phase == HapticService.Phase.STARTING -> "正在启动"
        state.phase == HapticService.Phase.STOPPING -> "正在停止"
        state.serviceRunning -> "正在输出"
        else -> "已停止"
    }
    val pillColor = when {
        needsAttention -> MiuixTheme.colorScheme.errorContainer
        state.serviceRunning || state.phase == HapticService.Phase.STARTING -> MiuixTheme.colorScheme.tertiaryContainer
        else -> MiuixTheme.colorScheme.secondaryContainer
    }
    val pillText = when {
        needsAttention -> MiuixTheme.colorScheme.onErrorContainer
        state.serviceRunning || state.phase == HapticService.Phase.STARTING -> MiuixTheme.colorScheme.onTertiaryContainer
        else -> MiuixTheme.colorScheme.onSecondaryContainer
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("随音乐而动", style = MiuixTheme.textStyles.title2)
                    Text(
                        if (state.serviceRunning) {
                            "${if (state.activeSource == Prefs.SOURCE_SYSTEM) "系统音频" else "麦克风"} · ${if (state.directPcmRoute || state.activeSource == Prefs.SOURCE_MIC) "PCM 输出" else "兼容触觉"}"
                        } else {
                            "让声音，成为触感"
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = muted,
                    )
                }
                Text(
                    status,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(pillColor).padding(horizontal = 12.dp, vertical = 7.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = pillText,
                )
            }
            DigitalSpectrumView(
                running = state.serviceRunning,
                pcm = state.directPcmRoute || state.activeSource == Prefs.SOURCE_MIC,
                source = state.activeSource,
                reducedMotion = state.reducedMotion,
            )
            if (needsAttention) {
                Text(
                    "${state.statusText.substringBefore('\n')}；请到设置查看运行详情",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            } else if (state.xrunWarning != null) {
                Text(
                    state.xrunWarning,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            if (state.serviceRunning || state.phase == HapticService.Phase.STOPPING) {
                Button(
                    onClick = actions.stopHaptics,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.phase != HapticService.Phase.STOPPING,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(if (state.phase == HapticService.Phase.STOPPING) "正在停止…" else "停止输出")
                }
            } else {
                val startEnabled = !needsAttention && !state.safetyExiting && !state.isTransitioning
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = actions.startSystemAudio,
                        modifier = Modifier.weight(1f),
                        enabled = startEnabled,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(if (state.phase == HapticService.Phase.STARTING) "正在启动…" else "系统音频") }
                    Button(
                        onClick = actions.startMicrophone,
                        modifier = Modifier.weight(1f),
                        enabled = startEnabled,
                    ) { Text("麦克风") }
                }
                Text("选择声音来源开始，系统音频需要屏幕捕获授权", style = MiuixTheme.textStyles.footnote1, color = muted)
            }
        }
    }
}

@Composable
private fun AppearanceCard(state: AppearanceUiState, actions: EngineActions) {
    val haptics = rememberUiHaptics()
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        OverlayDropdownPreference(
            title = "深浅外观",
            items = THEME_ITEMS,
            selectedIndex = state.themeMode,
            onSelectedIndexChange = actions.setThemeMode,
        )
        BasicComponent(
            title = "主题色",
            summary = "${accentPalettes[state.accentPalette].name} · 自动搭配文字、卡片与控件",
        )
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).selectableGroup()) {
            val columns = if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.3f) 2 else 3
            val rows = remember(columns) { accentPalettes.chunked(columns) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEachIndexed { row, entries ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.forEachIndexed { column, palette ->
                            val index = row * columns + column
                            val selected = state.accentPalette == index
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) MiuixTheme.colorScheme.tertiaryContainer else MiuixTheme.colorScheme.surface)
                                    .selectable(selected, role = Role.RadioButton, onClick = {
                                        if (!selected) haptics.selection()
                                        actions.setAccentPalette(index)
                                    })
                                    .padding(horizontal = 4.dp, vertical = 12.dp).heightIn(min = 54.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Box(
                                    Modifier.size(24.dp).clip(CircleShape)
                                        .background(palette.seed ?: MiuixTheme.colorScheme.primary)
                                        .then(if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.onTertiaryContainer, CircleShape) else Modifier),
                                )
                                Text(
                                    palette.name,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = if (selected) MiuixTheme.colorScheme.onTertiaryContainer else MiuixTheme.colorScheme.onSurfaceContainer,
                                )
                            }
                        }
                    }
                }
            }
        }
        SwitchPreference(
            checked = state.reducedMotion,
            onCheckedChange = actions.setReducedMotion,
            title = "减少动态效果",
            summary = "页面与展开内容即时切换，同时停用界面触感",
        )
        SwitchPreference(
            checked = state.uiHapticsEnabled,
            onCheckedChange = actions.setUiHaptics,
            title = "界面触感",
            summary = "轻触反馈随系统设置；输出和自检期间自动暂停，不影响音乐振动",
            enabled = !state.reducedMotion,
        )
    }
}
