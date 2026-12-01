package com.k80uu.miuixhapticsreference

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem

@Composable
internal fun ReferenceNavigation(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("基础触感", "手势与转场", "交互设置")
    val icons = listOf(R.drawable.ic_playback, R.drawable.ic_tune, R.drawable.ic_settings)
    NavigationBar(showDivider = false) {
        labels.forEachIndexed { index, label ->
            NavigationBarItem(selected = index == selected, onClick = { onSelect(index) },
                icon = ImageVector.vectorResource(icons[index]), label = label)
        }
    }
}
