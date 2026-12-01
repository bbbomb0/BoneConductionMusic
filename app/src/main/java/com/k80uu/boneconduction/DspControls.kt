package com.k80uu.boneconduction

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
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

@Composable
internal fun DspControls(activity: MainActivity) {
    val p = activity.dspParameters
    val enabled = HighGainConsent.isGainAllowed(activity.gainPercent) && !activity.gainWarningVisible && !activity.safetyExiting
    // Exactly one parameter group is expanded. Switches never write this presentation state.
    var openGroup by rememberSaveable { mutableStateOf("") }
    fun apply(next: DspParameters, save: Boolean = false) = activity.updateDsp(next, save)
    fun toggle(key: String) { openGroup = if (openGroup == key) "" else key }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            BasicComponent(title = "原曲模式", summary = "保留原始内容，不改变芯片固件")
            SwitchPreference(checked = p.voiceClarity, onCheckedChange = { apply(p.buildUpon().voiceClarity(it).build(), true) },
                title = "人声清晰", summary = "减弱部分低频，让人声更容易分辨", enabled = enabled)
        }
        SmallTitle("频率与音色")
        EffectCard("高通 · 减少低频", "减少截止频率以下的低频", p.highPass,
            { apply(p.buildUpon().highPass(it, if (p.lowPass) minOf(p.highPassHz, p.lowPassHz - 1) else p.highPassHz, p.highPassOrder).build(), true) },
            "${p.highPassHz.toInt()} Hz · ${p.highPassOrder} 阶", openGroup == "hp", { toggle("hp") }, enabled) {
            ParameterSlider("截止频率", p.highPassHz, 20f..(if (p.lowPass) minOf(1000.0, p.lowPassHz - 1) else 1000.0).toFloat(), "Hz", enabled && p.highPass, activity::saveDsp,
                "数值越高，减少的低频越多") { apply(p.buildUpon().highPass(p.highPass, it, p.highPassOrder).build()) }
            OverlayDropdownPreference(title = "削减程度", summary = "阶数越高，截止频率以下衰减越明显", items = listOf("1 阶", "2 阶", "3 阶", "4 阶"),
                selectedIndex = p.highPassOrder - 1, enabled = enabled && p.highPass,
                onSelectedIndexChange = { apply(p.buildUpon().highPass(p.highPass, p.highPassHz, it + 1).build(), true) })
            ParameterSlider("低频混回", p.lowMix * 100, 0f..100f, "%", enabled && p.highPass, activity::saveDsp,
                "混回少量未经高通处理的声音") { apply(p.buildUpon().lowMix(it / 100).build()) }
        }
        EffectCard("低通 · 减少高频", "减少截止频率以上的高频", p.lowPass,
            { apply(p.buildUpon().lowPass(it, if (p.highPass) maxOf(p.lowPassHz, p.highPassHz + 1) else p.lowPassHz).build(), true) },
            "${p.lowPassHz.toInt()} Hz", openGroup == "lp", { toggle("lp") }, enabled) {
            ParameterSlider("截止频率", p.lowPassHz, (if (p.highPass) maxOf(80.0, p.highPassHz + 1) else 80.0).toFloat()..20000f, "Hz", enabled && p.lowPass, activity::saveDsp,
                "数值越低，减少的高频越多；Hz 表示频率") { apply(p.buildUpon().lowPass(p.lowPass, it).build()) }
        }
        SmallTitle("强弱与细节")
        EffectCard("弱音抑制", "减弱安静片段和底噪，也可能减弱尾音", p.gate,
            { apply(p.buildUpon().gate(it, p.gateDb).build(), true) }, "${p.gateDb.toInt()} dBFS", openGroup == "gate", { toggle("gate") }, enabled) {
            ParameterSlider("抑制门限", p.gateDb, -90f..-20f, "dBFS", enabled && p.gate, activity::saveDsp,
                "越接近 0，越多弱音被抑制；dBFS 是相对数字最大电平") { apply(p.buildUpon().gate(p.gate, it).build()) }
        }
        EffectCard("压低过强的部分", "减弱超过阈值的强音，不提高整体音量", p.compressor,
            { apply(p.buildUpon().compressor(it, p.thresholdDb, p.ratio, p.attackMs, p.releaseMs).build(), true) },
            "${p.thresholdDb.toInt()} dBFS · ${p.ratio}:1", openGroup == "compressor", { toggle("compressor") }, enabled) {
            ParameterSlider("压缩阈值", p.thresholdDb, -60f..0f, "dBFS", enabled && p.compressor, activity::saveDsp) {
                apply(p.buildUpon().compressor(p.compressor, it, p.ratio, p.attackMs, p.releaseMs).build()) }
            ParameterSlider("压缩比例", p.ratio, 1f..20f, ":1", enabled && p.compressor, activity::saveDsp,
                "3:1 表示超出阈值的部分每增加 3dB，输出只增加 1dB") { apply(p.buildUpon().compressor(p.compressor, p.thresholdDb, it, p.attackMs, p.releaseMs).build()) }
            ParameterSlider("起音", p.attackMs, 0.1f..200f, "ms", enabled && p.compressor, activity::saveDsp) {
                apply(p.buildUpon().compressor(p.compressor, p.thresholdDb, p.ratio, it, p.releaseMs).build()) }
            ParameterSlider("释放", p.releaseMs, 5f..2000f, "ms", enabled && p.compressor, activity::saveDsp) {
                apply(p.buildUpon().compressor(p.compressor, p.thresholdDb, p.ratio, p.attackMs, it).build()) }
        }
        EffectCard("柔和限制峰值", "平滑压低瞬间峰值，可能改变强音音色", p.softClip,
            { apply(p.buildUpon().softClip(it, p.softCeiling).build(), true) }, "${(p.softCeiling * 100).toInt()}% FS", openGroup == "peak", { toggle("peak") }, enabled) {
            ParameterSlider("峰值上限", p.softCeiling * 100, 5f..100f, "% FS", enabled && p.softClip, activity::saveDsp,
                "相对数字最大电平的比例，数值越低限制越明显") { apply(p.buildUpon().softClip(p.softClip, it / 100).build()) }
        }
        SupportingText("关闭功能会保留参数；所有处理共用最终增益和输出限幅；切换不会自动提高音量")
    }
}

@Composable
private fun EffectCard(title: String, summary: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit,
    parameterSummary: String, expanded: Boolean, toggle: () -> Unit, enabled: Boolean, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(checked = checked, onCheckedChange = onCheckedChange, title = title, summary = summary, enabled = enabled)
        DisclosureRow("参数", "$parameterSummary${if (checked) "" else " · 开启后生效"}", expanded, toggle)
        Reveal(expanded) { content() }
    }
}

@Composable
private fun ParameterSlider(title: String, value: Double, range: ClosedFloatingPointRange<Float>, unit: String,
    enabled: Boolean, save: () -> Unit, summary: String? = null, change: (Double) -> Unit) {
    SliderPreference(value = value.toFloat(), onValueChange = { change(it.toDouble()) }, onValueChangeFinished = save,
        title = title, summary = summary, valueText = "${String.format(java.util.Locale.ROOT, "%.1f", value)} $unit", valueRange = range, enabled = enabled)
}

@Composable
internal fun ResetSettingsCard(activity: MainActivity) {
    val haptics = rememberUiHaptics()
    var clearDialog by rememberSaveable { mutableStateOf(false) }
    var resetDialog by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        ArrowPreference(title = "重置本模式设置", summary = "关闭额外处理，音频同步归零；保留增益和外观",
            enabled = !activity.gainWarningVisible && !activity.safetyExiting, onClick = { resetDialog = true })
        ArrowPreference(title = "清除全部设置", summary = "停止输出后可用，增益恢复 35%",
            enabled = !activity.serviceRunning && !activity.isPcmTestRunning && !activity.gainWarningVisible && !activity.safetyExiting,
            onClick = { clearDialog = true })
    }
    OverlayDialog(show = resetDialog, title = "重置本模式设置？", summary = "将关闭本模式的额外处理并恢复 0ms，增益和外观保持不变",
        onDismissRequest = { resetDialog = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", onClick = { resetDialog = false }, modifier = Modifier.weight(1f))
            TextButton(text = "重置", onClick = { haptics.selection(); activity.resetModeDsp(); resetDialog = false },
                modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
    OverlayDialog(show = clearDialog, title = "清除全部设置？", summary = "将清除增益、外观、输出方式和处理设置，增益恢复 35%；请先停止输出和自检",
        onDismissRequest = { clearDialog = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", onClick = { clearDialog = false }, modifier = Modifier.weight(1f))
            TextButton(text = "清除", onClick = { haptics.selection(); activity.clearPersonalSettings(); clearDialog = false },
                modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColors(
                    color = MiuixTheme.colorScheme.errorContainer, textColor = MiuixTheme.colorScheme.onErrorContainer))
        }
    }
}

@Composable
internal fun DigitalDiagnostics(activity: MainActivity) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val color = MiuixTheme.colorScheme.primary
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        DisclosureRow("运行详情", "输入、输出、欠载计数与错误记录", expanded, { expanded = !expanded })
        Reveal(expanded) {
            BasicComponent(title = "运行状态", summary = activity.statusText)
            BasicComponent(title = "数字信号", summary = activity.diagnosticsText)
            Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                val wave = activity.outputWave
                for (i in 1 until wave.size) drawLine(color,
                    Offset((i - 1) * size.width / 63, (size.height / 2 * (1 - wave[i - 1])).toFloat()),
                    Offset(i * size.width / 63, (size.height / 2 * (1 - wave[i])).toFloat()), strokeWidth = 2f)
            }
            BasicComponent(title = "输出数字采样", summary = "最近 64 个 mono 采样，不代表马达位移或声压；软件输出不等于硬件响应")
            ArrowPreference(title = "导出诊断", summary = "包含参数和计数，不包含捕获音频", onClick = activity::exportDiagnostics)
        }
    }
}
