package com.k80uu.boneconduction

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val SYNC_KEY_POINTS = listOf(-1f, 0f, 1f)

@Composable
internal fun AudioSyncCard(
    delayMs: Double,
    enabled: Boolean,
    hapticsBlocked: Boolean,
    onChange: (Double, Boolean) -> Unit,
    onSave: () -> Unit,
    lookaheadMs: Double = 0.0,
) {
    var details by rememberSaveable { mutableStateOf(false) }
    val label = when {
        delayMs < 0 -> "更早 ${formatSync(-delayMs)} ms"
        delayMs > 0 -> "更晚 ${formatSync(delayMs)} ms"
        else -> "0 ms"
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("音频同步", modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.title4)
                Text(label, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.primary)
            }
            Text("向左减少采集等待，向右增加等待", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Slider(
                value = AudioSync.toSlider(delayMs).toFloat(),
                onValueChange = { onChange(AudioSync.fromSlider(it.toDouble()), false) },
                onValueChangeFinished = onSave,
                valueRange = -1f..1f,
                enabled = enabled,
                showKeyPoints = true,
                keyPoints = SYNC_KEY_POINTS,
                hapticEffect = if (hapticsBlocked) SliderDefaults.SliderHapticEffect.None
                    else SliderDefaults.SliderHapticEffect.Step,
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "音频同步"
                    stateDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo(delayMs.toFloat(), -8f..100f)
                    if (enabled) setProgress { value -> onChange(value.toDouble(), true); true }
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("−8 ms", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Text("0", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Text("+100 ms", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            val baseHint = when {
                delayMs < 0 -> "减少的是应用分块等待，实际同步改善因设备而异"
                delayMs == 0.0 -> "不额外添加等待；采集和硬件仍有延迟"
                else -> "已增加 ${formatSync(delayMs)} ms 等待，不改变其他效果"
            }
            val hint = if (lookaheadMs > 0.0) {
                val effective = delayMs + lookaheadMs
                val effectiveText = when {
                    effective < 0 -> "−${formatSync(-effective)}"
                    effective > 0 -> "+${formatSync(effective)}"
                    else -> "0"
                }
                "$baseHint（当前含 +${formatSync(lookaheadMs)} ms 前瞻限幅，等效 $effectiveText ms）"
            } else {
                baseHint
            }
            Text(
                hint,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(text = "早 1ms", onClick = { onChange(delayMs - 1, true) }, enabled = enabled && delayMs > AudioSync.MIN_MS, modifier = Modifier.weight(1f))
                TextButton(text = "恢复 0ms", onClick = { onChange(0.0, true) }, enabled = enabled && delayMs != 0.0, modifier = Modifier.weight(1f))
                TextButton(text = "晚 1ms", onClick = { onChange(delayMs + 1, true) }, enabled = enabled && delayMs < AudioSync.MAX_MS, modifier = Modifier.weight(1f))
            }
        }
        DisclosureRow("调整范围说明", null, details) { details = !details }
        Reveal(details) {
            SupportingText("左侧 −8～0ms：在 48kHz 下，将采集读取从 512 帧逐步缩至 128 帧，最多减少 8ms 分块等待预算；不是端到端延迟实测值；更小分块增加调度频率，若出现断续可恢复 0ms\n右侧 0～100ms：增加输出等待；两侧刻度不同，0ms 始终位于中央\n无法提前取得其他应用尚未播放的音频；这里不会延后扬声器，不会改变增益、系统音量或输出缓冲")
        }
    }
}

private fun formatSync(ms: Double) = if (ms == Math.rint(ms)) ms.toInt().toString() else String.format(java.util.Locale.ROOT, "%.1f", ms)
