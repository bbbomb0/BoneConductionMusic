package com.k80uu.boneconduction

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Compact choices use the existing Scaffold's Miuix popup host. */
@Composable
internal fun PcmBufferDialog(
    show: Boolean,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onDismissRequest: () -> Unit,
) {
    OverlayDialog(
        show = show,
        title = "输出缓冲",
        onDismissRequest = onDismissRequest,
    ) {
        // All nine choices fit in three rows on the phone. Reflow for large text;
        // scrolling is a fallback for unusually short windows, not the normal UI.
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "当前选择：${PcmBufferConfig.at(selectedIndex).choice()}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = "每块帧数 × 缓冲段数：128×4（10.7 ms）为低延迟平衡推荐，256×3（16.0 ms）抗欠载最稳；128×2（5.3 ms）低于系统采集突发周期易引发欠载破音；播放中点选即切换",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val columns = if (maxWidth / LocalDensity.current.fontScale < 240.dp) 2 else 3
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0 until 9).chunked(columns).forEach { indices ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            indices.forEach { index ->
                                val config = PcmBufferConfig.at(index)
                                Button(
                                    modifier = Modifier.weight(1f).semantics {
                                        selected = index == selectedIndex
                                        if (index == PcmBufferConfig.DEFAULT_INDEX) stateDescription = "默认配置"
                                    },
                                    minWidth = 0.dp,
                                    minHeight = 56.dp,
                                    insideMargin = PaddingValues(horizontal = 4.dp, vertical = 12.dp),
                                    colors = if (index == selectedIndex) ButtonDefaults.buttonColorsPrimary()
                                        else ButtonDefaults.buttonColors(),
                                    enabled = enabled,
                                    onClick = {
                                        onSelect(index)
                                        onDismissRequest()
                                    },
                                ) { Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) { Text(config.label(), style = MiuixTheme.textStyles.button); Text(String.format(java.util.Locale.ROOT, "%.1f ms", config.ringMs()), style = MiuixTheme.textStyles.footnote2) } }
                            }
                            repeat(columns - indices.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            TextButton(
                text = "取消",
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismissRequest,
            )
        }
    }
}
