package com.k80uu.boneconduction

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Custom Foundation Canvas under the existing Miuix theme/card; no additional host. */
@Composable
internal fun DigitalSpectrumView(running: Boolean, pcm: Boolean, source: Int, reducedMotion: Boolean) {
    val envelope = remember { SpectrumEnvelope() }
    val redraw = remember { mutableLongStateOf(0) }
    var description by remember { mutableStateOf("已停止") }
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val gradient = remember(primary) { Brush.verticalGradient(listOf(primary, primary.copy(alpha = .64f))) }
    DisposableEffect(Unit) {
        RealtimeSpectrum.observe()
        onDispose { RealtimeSpectrum.unobserve() }
    }
    LaunchedEffect(running, pcm, source, reducedMotion) {
        var previousDraw = 0L
        var previousDescription = 0L
        var previousFrame = 0L
        var lowerRateUntil = 0L
        while (isActive) {
            val beforeFrame = System.nanoTime()
            val initial = if (running && pcm && RealtimeSpectrum.foreground() && RealtimeSpectrum.active())
                RealtimeSpectrum.latest() else null
            if (initial == null || !initial.fresh(beforeFrame) ||
                (0 until SpectrumAnalyzer.BANDS).all { initial.band(it) == 0f }) {
                envelope.reset()
                if (redraw.longValue != 0L) redraw.longValue = 0L
                val state = SpectrumPresentation.describe(running, pcm,
                    RealtimeSpectrum.active() && RealtimeSpectrum.foreground(), initial, beforeFrame)
                if (description != state) description = state
                delay(100L)
                continue
            }
            // Frame clock drives only this Canvas, not MainActivity or the page tree.
            withFrameNanos { clock ->
                val now = System.nanoTime()
                if (previousFrame != 0L && clock - previousFrame > 40_000_000L && RealtimeSpectrum.active())
                    lowerRateUntil = now + 1_000_000_000L
                previousFrame = clock
                val interval = when {
                    reducedMotion -> 100_000_000L
                    now < lowerRateUntil -> 40_000_000L
                    else -> 16_000_000L
                }
                if (clock - previousDraw >= interval) {
                    previousDraw = clock
                    val frame = if (pcm) RealtimeSpectrum.latest() else null
                    val active = running && pcm && RealtimeSpectrum.active() && RealtimeSpectrum.foreground()
                    val fresh = active && frame?.fresh(now) == true
                    if (fresh) envelope.step(frame, now, reducedMotion) else envelope.reset()
                    // Idle/stale has no persistent redraw or invented motion.
                    if (fresh || redraw.longValue != 0L) redraw.longValue = if (fresh) clock else 0L
                    if (now - previousDescription >= 1_000_000_000L || !active) {
                        previousDescription = now
                        description = SpectrumPresentation.describe(running, pcm, active, frame, now)
                    }
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics {
            contentDescription = "数字频谱，低频在左，高频在右"
            stateDescription = description
        }) {
            redraw.longValue // draw-phase observation: no per-frame composition
            val stride = size.width / SpectrumAnalyzer.BANDS
            val width = (stride * .63f).coerceAtLeast(1f)
            val bottom = size.height - 2.dp.toPx()
            val base = 2.dp.toPx()
            for (i in 0 until SpectrumAnalyzer.BANDS) {
                val value = envelope.levels[i]
                val height = base + (bottom - base) * value
                val x = stride * i + (stride - width) / 2
                if (value > .001f) {
                    if (reducedMotion) drawRoundRect(primary,
                        Offset(x, bottom - height), Size(width, height), CornerRadius(width / 2))
                    else drawRoundRect(gradient, Offset(x, bottom - height), Size(width, height), CornerRadius(width / 2))
                } else drawRoundRect(muted.copy(alpha = .3f), Offset(x, bottom - base), Size(width, base), CornerRadius(width / 2))
                val peak = envelope.peaks[i]
                if (!reducedMotion && peak > value + .04f) drawRoundRect(primary.copy(alpha = .55f),
                    Offset(x, (bottom - base - peak * (bottom - base)).coerceAtLeast(0f)),
                    Size(width, 1.dp.toPx()), CornerRadius(width / 2))
            }
        }
        // Frequency orientation stays physical left-to-right even in an RTL locale.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("低频\n47–234 Hz", modifier = Modifier.weight(1f),
                    style = MiuixTheme.textStyles.footnote2, color = muted, textAlign = TextAlign.Start)
                Text("中频\n234 Hz–2.16 kHz", modifier = Modifier.weight(1.4f),
                    style = MiuixTheme.textStyles.footnote2, color = muted, textAlign = TextAlign.Center)
                Text("高频\n2.16–16 kHz", modifier = Modifier.weight(1f),
                    style = MiuixTheme.textStyles.footnote2, color = muted, textAlign = TextAlign.End)
            }
        }
    }
}
