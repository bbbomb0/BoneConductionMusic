package com.k80uu.boneconduction

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalReducedMotion = staticCompositionLocalOf { false }

/** Presentation-only disclosure. Expanding never enables, disables or resets an effect. */
@Composable
internal fun DisclosureRow(title: String, summary: String?, expanded: Boolean, onClick: () -> Unit) {
    val haptics = rememberUiHaptics()
    val angle by animateFloatAsState(
        if (expanded) 180f else 0f,
        animationSpec = if (LocalReducedMotion.current) snap() else folmeSpring(damping = 0.94f, response = 0.28f),
        label = "disclosure",
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(role = Role.Button, onClickLabel = if (expanded) "收起" else "展开", onClick = {
                haptics.expand()
                onClick()
            })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurfaceContainer)
            if (!summary.isNullOrBlank()) Text(summary, style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Icon(painterResource(R.drawable.ic_expand), contentDescription = null,
            modifier = Modifier.size(20.dp).rotate(angle), tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
    }
}

/** A single size animation owns the layout; no second animateContentSize spring. */
@Composable
internal fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    if (LocalReducedMotion.current) {
        if (visible) Column { content() }
    } else {
        AnimatedVisibility(visible,
            enter = expandVertically(folmeSpring(damping = 0.94f, response = 0.30f)) + fadeIn(),
            exit = shrinkVertically(folmeSpring(damping = 0.96f, response = 0.24f)) + fadeOut()) {
            Column { content() }
        }
    }
}

@Composable
internal fun SupportingText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
