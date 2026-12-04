package com.k80uu.boneconduction

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class SceneEntry(val index: Int, val title: String, val summary: String)

private val SCENE_ENTRIES = listOf(
    SceneEntry(1, "0916C 均衡参考（推荐）", "谐振陷波、低中频去糊、分频动态与前瞻限幅，低频弹性与中高频清晰兼顾"),
    SceneEntry(3, "0916C 澎湃低频", "保留更多低频下潜与大鼓冲击，搭配谐振陷波、分频动态与前瞻限幅"),
    SceneEntry(11, "纯净原曲防削波", "零频响染色、100% 保留原曲三频，仅启用软膝与前瞻限幅消除硬削波"),
    SceneEntry(2, "原声现场 · Hotel California Live", "针对 0916C 谐振陷波、去糊与高频柔和滚降，保留现场大动态与细节"),
    SceneEntry(4, "人声清澈", "高通与中低频去糊、高频柔和滚降，突出播客与人声清晰度"),
    SceneEntry(5, "ACG / 流行清亮", "整理女声与合成器低中频，收敛齿音与高响度母带毛刺"),
    SceneEntry(6, "摇滚 / 金属瞬态", "保留双踩攻击与电吉他密度，收紧 0916C 机械共振"),
    SceneEntry(7, "古典 / 交响大动态", "低压缩比与宽松动态预算，温和抑制谐振尾音"),
    SceneEntry(8, "影音大片 · 对白 + LFE", "兼顾对白清晰度与低频冲击，搭配分频动态与前瞻限幅"),
    SceneEntry(9, "游戏极速瞬态", "关闭前瞻限幅以降低处理延迟；输出缓冲请在“输出缓冲”单独切换"),
    SceneEntry(10, "深夜轻听", "温和压缩与谐振抑制，适合低增益贴耳或收敛桌面共振"),
)

private val HP_ORDER_ITEMS = listOf("1 阶", "2 阶", "3 阶", "4 阶")
private val WAVE_STROKE = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
internal fun DspControls(
    p: DspParameters,
    enabled: Boolean,
    onUpdate: (DspParameters, Boolean) -> Unit,
    onSave: () -> Unit,
) {
    // Exactly one parameter group is expanded. Switches never write this presentation state.
    var openGroup by rememberSaveable { mutableStateOf("") }
    fun toggle(key: String) { openGroup = if (openGroup == key) "" else key }
    val activeScene = remember(p) { matchedScenePreset(p) }
    val bypass = activeScene == 0
    val schema2Summary = remember(p) { formatSchema2Summary(p) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            ArrowPreference(
                title = "原曲模式${if (bypass) " · 当前" else ""}",
                summary = "完全直通 A/B 基准：关闭全部处理、EQ 与限幅，逐比特兼容旧版路径",
                enabled = enabled,
                onClick = { onUpdate(applyScenePreset(p, 12), true) },
            )
            SCENE_ENTRIES.forEach { entry ->
                ArrowPreference(
                    title = "${entry.title}${if (activeScene == entry.index) " · 当前" else ""}",
                    summary = entry.summary,
                    enabled = enabled,
                    onClick = { onUpdate(applyScenePreset(p, entry.index), true) },
                )
            }
        }
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            if (schema2Summary.isNotEmpty()) {
                BasicComponent(
                    title = "当前参考预设增强",
                    summary = schema2Summary,
                )
            }
            SwitchPreference(
                checked = p.gainStaging,
                onCheckedChange = { staging ->
                    onUpdate(
                        p.buildUpon()
                            .gainStaging(staging)
                            .highGainConsent(hasActiveHighGainConsent(p.gainPercent))
                            .build(),
                        true,
                    )
                },
                title = "增益自适应护航",
                summary = "按低 / 中 / 高增益区间平滑微调；66% 以上仅在安全确认后生效，原曲直通始终零干预",
                enabled = enabled && !bypass,
            )
        }
        SmallTitle("频率与音色")
        EffectCard(
            title = "高通 · 减少低频",
            summary = "减少截止频率以下的低频",
            checked = p.highPass,
            onCheckedChange = {
                val safeHp = if (p.lowPass) minOf(p.highPassHz, p.lowPassHz - 1) else p.highPassHz
                onUpdate(p.buildUpon().highPass(it, safeHp, p.highPassOrder).build(), true)
            },
            parameterSummary = "${p.highPassHz.toInt()} Hz · ${p.highPassOrder} 阶",
            expanded = openGroup == "hp",
            toggle = { toggle("hp") },
            enabled = enabled,
        ) {
            ParameterSlider(
                title = "截止频率",
                value = p.highPassHz,
                range = 20f..(if (p.lowPass) minOf(1000.0, p.lowPassHz - 1) else 1000.0).toFloat(),
                unit = "Hz",
                enabled = enabled && p.highPass,
                save = onSave,
                summary = "数值越高，减少的低频越多",
            ) { onUpdate(p.buildUpon().highPass(p.highPass, it, p.highPassOrder).build(), false) }
            OverlayDropdownPreference(
                title = "削减程度",
                summary = "阶数越高，截止频率以下衰减越明显",
                items = HP_ORDER_ITEMS,
                selectedIndex = p.highPassOrder - 1,
                enabled = enabled && p.highPass,
                onSelectedIndexChange = { onUpdate(p.buildUpon().highPass(p.highPass, p.highPassHz, it + 1).build(), true) },
            )
            ParameterSlider(
                title = "低频混回",
                value = p.lowMix * 100,
                range = 0f..100f,
                unit = "%",
                enabled = enabled && p.highPass,
                save = onSave,
                summary = "混回少量未经高通处理的声音",
            ) { onUpdate(p.buildUpon().lowMix(it / 100).build(), false) }
        }
        EffectCard(
            title = "低通 · 减少高频",
            summary = "减少截止频率以上的高频",
            checked = p.lowPass,
            onCheckedChange = {
                val safeLp = if (p.highPass) maxOf(p.lowPassHz, p.highPassHz + 1) else p.lowPassHz
                onUpdate(p.buildUpon().lowPass(it, safeLp).build(), true)
            },
            parameterSummary = "${p.lowPassHz.toInt()} Hz",
            expanded = openGroup == "lp",
            toggle = { toggle("lp") },
            enabled = enabled,
        ) {
            ParameterSlider(
                title = "截止频率",
                value = p.lowPassHz,
                range = (if (p.highPass) maxOf(80.0, p.highPassHz + 1) else 80.0).toFloat()..20000f,
                unit = "Hz",
                enabled = enabled && p.lowPass,
                save = onSave,
                summary = "数值越低，减少的高频越多；Hz 表示频率",
            ) { onUpdate(p.buildUpon().lowPass(p.lowPass, it).build(), false) }
        }
        SmallTitle("强弱与细节")
        EffectCard(
            title = "弱音抑制",
            summary = "减弱安静片段和底噪，也可能减弱尾音",
            checked = p.gate,
            onCheckedChange = { onUpdate(p.buildUpon().gate(it, p.gateDb).build(), true) },
            parameterSummary = "${p.gateDb.toInt()} dBFS",
            expanded = openGroup == "gate",
            toggle = { toggle("gate") },
            enabled = enabled,
        ) {
            ParameterSlider(
                title = "抑制门限",
                value = p.gateDb,
                range = -90f..-20f,
                unit = "dBFS",
                enabled = enabled && p.gate,
                save = onSave,
                summary = "越接近 0，越多弱音被抑制；dBFS 是相对数字最大电平",
            ) { onUpdate(p.buildUpon().gate(p.gate, it).build(), false) }
        }
        EffectCard(
            title = "压低过强的部分",
            summary = "减弱超过阈值的强音，不提高整体音量",
            checked = p.compressor,
            onCheckedChange = { onUpdate(p.buildUpon().compressor(it, p.thresholdDb, p.ratio, p.attackMs, p.releaseMs).build(), true) },
            parameterSummary = "${p.thresholdDb.toInt()} dBFS · ${String.format(Locale.ROOT, "%.1f", p.ratio)}:1",
            expanded = openGroup == "compressor",
            toggle = { toggle("compressor") },
            enabled = enabled,
        ) {
            ParameterSlider("压缩阈值", p.thresholdDb, -60f..0f, "dBFS", enabled && p.compressor, onSave) {
                onUpdate(p.buildUpon().compressor(p.compressor, it, p.ratio, p.attackMs, p.releaseMs).build(), false)
            }
            ParameterSlider(
                title = "压缩比例",
                value = p.ratio,
                range = 1f..20f,
                unit = ":1",
                enabled = enabled && p.compressor,
                save = onSave,
                summary = "3:1 表示超出阈值的部分每增加 3dB，输出只增加 1dB",
            ) { onUpdate(p.buildUpon().compressor(p.compressor, p.thresholdDb, it, p.attackMs, p.releaseMs).build(), false) }
            ParameterSlider("起音", p.attackMs, 0.1f..200f, "ms", enabled && p.compressor, onSave) {
                onUpdate(p.buildUpon().compressor(p.compressor, p.thresholdDb, p.ratio, it, p.releaseMs).build(), false)
            }
            ParameterSlider("释放", p.releaseMs, 5f..2000f, "ms", enabled && p.compressor, onSave) {
                onUpdate(p.buildUpon().compressor(p.compressor, p.thresholdDb, p.ratio, p.attackMs, it).build(), false)
            }
        }
        EffectCard(
            title = "柔和限制峰值",
            summary = "平滑压低瞬间峰值，可能改变强音音色",
            checked = p.softClip,
            onCheckedChange = { onUpdate(p.buildUpon().softClip(it, p.softCeiling).build(), true) },
            parameterSummary = "${(p.softCeiling * 100).toInt()}% FS",
            expanded = openGroup == "peak",
            toggle = { toggle("peak") },
            enabled = enabled,
        ) {
            ParameterSlider(
                title = "峰值上限",
                value = p.softCeiling * 100,
                range = 5f..100f,
                unit = "% FS",
                enabled = enabled && p.softClip,
                save = onSave,
                summary = "相对数字最大电平的比例，数值越低限制越明显",
            ) { onUpdate(p.buildUpon().softClip(p.softClip, it / 100).build(), false) }
        }
        SupportingText("关闭功能会保留参数；所有处理共用最终增益和输出限幅；切换不会自动提高音量")
    }
}

@Composable
private fun EffectCard(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    parameterSummary: String,
    expanded: Boolean,
    toggle: () -> Unit,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(checked = checked, onCheckedChange = onCheckedChange, title = title, summary = summary, enabled = enabled)
        DisclosureRow("参数", "$parameterSummary${if (checked) "" else " · 开启后生效"}", expanded, toggle)
        Reveal(expanded) { content() }
    }
}

@Composable
private fun ParameterSlider(
    title: String,
    value: Double,
    range: ClosedFloatingPointRange<Float>,
    unit: String,
    enabled: Boolean,
    save: () -> Unit,
    summary: String? = null,
    change: (Double) -> Unit,
) {
    SliderPreference(
        value = value.toFloat(),
        onValueChange = { change(it.toDouble()) },
        onValueChangeFinished = save,
        title = title,
        summary = summary,
        valueText = "${String.format(Locale.ROOT, "%.1f", value)} $unit",
        valueRange = range,
        enabled = enabled,
    )
}

@Composable
internal fun ResetSettingsCard(
    resetEnabled: Boolean,
    clearEnabled: Boolean,
    onReset: () -> Unit,
    onClear: () -> Unit,
) {
    val haptics = rememberUiHaptics()
    var clearDialog by rememberSaveable { mutableStateOf(false) }
    var resetDialog by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        ArrowPreference(
            title = "重置本模式设置",
            summary = "关闭额外处理，音频同步归零；保留增益和外观",
            enabled = resetEnabled,
            onClick = { resetDialog = true },
        )
        ArrowPreference(
            title = "清除全部设置",
            summary = "停止输出后可用，增益恢复 35%",
            enabled = clearEnabled,
            onClick = { clearDialog = true },
        )
    }
    OverlayDialog(
        show = resetDialog,
        title = "重置本模式设置？",
        summary = "将关闭本模式的额外处理并恢复 0ms，增益和外观保持不变",
        onDismissRequest = { resetDialog = false },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", onClick = { resetDialog = false }, modifier = Modifier.weight(1f))
            TextButton(
                text = "重置",
                onClick = { haptics.selection(); onReset(); resetDialog = false },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
    OverlayDialog(
        show = clearDialog,
        title = "清除全部设置？",
        summary = "将清除增益、外观、输出方式和处理设置，增益恢复 35%；请先停止输出和自检",
        onDismissRequest = { clearDialog = false },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", onClick = { clearDialog = false }, modifier = Modifier.weight(1f))
            TextButton(
                text = "清除",
                onClick = { haptics.selection(); onClear(); clearDialog = false },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColors(
                    color = MiuixTheme.colorScheme.errorContainer,
                    textColor = MiuixTheme.colorScheme.onErrorContainer,
                ),
            )
        }
    }
}

@Composable
internal fun DigitalDiagnostics(
    diagnosticsProvider: () -> DiagnosticsUiState,
    onExport: () -> Unit,
    onExpandedChanged: (Boolean) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(expanded) { onExpandedChanged(expanded) }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        DisclosureRow("运行详情", "输入、输出、欠载计数与错误记录", expanded) { expanded = !expanded }
        Reveal(expanded) {
            DigitalDiagnosticsContent(diagnosticsProvider, onExport)
        }
    }
}

@Composable
private fun DigitalDiagnosticsContent(
    diagnosticsProvider: () -> DiagnosticsUiState,
    onExport: () -> Unit,
) {
    // Scoped snapshot read: 1 Hz telemetry updates recompose ONLY this expanded panel.
    val diagnostics = diagnosticsProvider()
    val color = MiuixTheme.colorScheme.primary
    val wavePath = remember { Path() }
    BasicComponent(title = "运行状态", summary = diagnostics.statusText)
    BasicComponent(title = "数字信号", summary = diagnostics.diagnosticsText)
    Canvas(Modifier.fillMaxWidth().height(64.dp).graphicsLayer()) {
        val wave = diagnostics.outputWave
        if (wave.size >= 2) {
            val stepX = size.width / (wave.size - 1)
            val midY = size.height * 0.5f
            wavePath.reset()
            wavePath.moveTo(0f, (midY * (1.0 - wave[0])).toFloat())
            for (i in 1 until wave.size) {
                wavePath.lineTo(i * stepX, (midY * (1.0 - wave[i])).toFloat())
            }
            drawPath(wavePath, color = color, style = WAVE_STROKE)
        }
    }
    BasicComponent(title = "输出数字采样", summary = "最近 64 个 mono 采样，不代表马达位移或声压；软件输出不等于硬件响应")
    ArrowPreference(title = "导出诊断", summary = "包含参数和计数，不包含捕获音频", onClick = onExport)
}
