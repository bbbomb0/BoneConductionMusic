package com.k80uu.boneconduction

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun GainSafetyDialog(activity: MainActivity) {
    OverlayDialog(
        show = activity.gainWarningVisible,
        title = "高增益安全警告",
        summary = "你正准备将 PCM 增益设为 ${activity.gainPercent}%；高增益可能增加马达负荷、发热和失真，长时间使用可能缩短寿命或造成硬件损坏；现有限幅不代表任意增益均安全\n\n请认真阅读说明；倒计时结束后，将视为接受并应用该增益；选择“不接受”会停止输出、关闭本应用并清除其后台任务，不会删除个人设置",
        onDismissRequest = {},
    ) {
        BackHandler(enabled = activity.gainWarningVisible) { /* Confirmation cannot be bypassed. */ }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "剩余 ${activity.gainWarningSeconds}s",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "不接受",
                    onClick = activity::rejectHighGainAndExit,
                    modifier = androidx.compose.ui.Modifier.weight(1f),
                    enabled = !activity.safetyExiting,
                )
                TextButton(
                    text = "接受",
                    onClick = activity::acceptHighGainTap,
                    modifier = androidx.compose.ui.Modifier.weight(1f),
                    enabled = !activity.safetyExiting,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
