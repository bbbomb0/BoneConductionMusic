package com.k80uu.boneconduction

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.Arrays
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Exact divisor of both 120 Hz (6 VSyncs) and 60 Hz (3 VSyncs) for smooth decay at ~1/3 GPU cost.
private const val ACTIVE_INTERVAL_NS = 50_000_000L   // 20 fps
private const val BACKOFF_INTERVAL_NS = 80_000_000L  // 12.5 fps thermal/jank backoff
private const val REDUCED_INTERVAL_NS = 100_000_000L // 10 fps reduced motion
private const val VSYNC_LEAD_NS = 6_000_000L
private const val STALL_SLACK_NS = 40_000_000L
private const val BACKOFF_DURATION_NS = 2_000_000_000L
private const val DESCRIPTION_INTERVAL_NS = 1_000_000_000L
private const val BAR_EPSILON = 0.005f               // ~<1 px on 64 dp bar span

/** Custom Foundation Canvas under the existing Miuix theme/card; no additional host. */
@Composable
internal fun DigitalSpectrumView(running: Boolean, pcm: Boolean, source: Int, reducedMotion: Boolean) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val envelope = remember { SpectrumEnvelope() }
    val lastLevels = remember { FloatArray(SpectrumAnalyzer.BANDS) }
    val lastPeaks = remember { FloatArray(SpectrumAnalyzer.BANDS) }
    val redraw = remember { mutableLongStateOf(0L) }
    val descriptionState = remember { mutableStateOf("已停止") }
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val gradientColors = remember(primary) { listOf(primary, primary.copy(alpha = .64f)) }
    val peakColor = remember(primary) { primary.copy(alpha = .55f) }
    val idleBarColor = remember(muted) { muted.copy(alpha = .3f) }
    val canStream = running && pcm

    LaunchedEffect(lifecycleOwner, canStream, source, reducedMotion) {
        fun resetBars() {
            envelope.reset()
            Arrays.fill(lastLevels, 0f)
            Arrays.fill(lastPeaks, 0f)
            if (redraw.longValue != 0L) redraw.longValue = 0L
        }

        fun updateDescription(active: Boolean, frame: RealtimeSpectrum.Frame?, now: Long) {
            val next = SpectrumPresentation.describe(running, pcm, active, frame, now)
            if (descriptionState.value != next) descriptionState.value = next
        }

        if (!canStream) {
            resetBars()
            updateDescription(active = false, frame = null, now = System.nanoTime())
            return@LaunchedEffect
        }

        // Completely suspends (0 wakeups, unobserving FFT worker) when paused, backgrounded, or screen-off.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            RealtimeSpectrum.observe()
            try {
                var drawSeq = 0L
                var previousDraw = 0L
                var previousDescription = 0L
                var lowerRateUntil = 0L
                var hasVisibleBars = false
                while (isActive) {
                    val now = System.nanoTime()
                    val active = RealtimeSpectrum.foreground() && RealtimeSpectrum.active()
                    val frame = if (active) RealtimeSpectrum.latest() else null
                    val fresh = active && frame != null && frame.fresh(now)
                    var allZero = true
                    if (fresh && frame != null) {
                        for (i in 0 until SpectrumAnalyzer.BANDS) {
                            if (frame.band(i) != 0f) {
                                allZero = false
                                break
                            }
                        }
                    }

                    if (!fresh || (allZero && !hasVisibleBars)) {
                        if (hasVisibleBars || redraw.longValue != 0L) {
                            resetBars()
                            hasVisibleBars = false
                        }
                        previousDraw = 0L
                        if (previousDescription == 0L || now - previousDescription >= DESCRIPTION_INTERVAL_NS ||
                            !active || (fresh && allZero)
                        ) {
                            updateDescription(active, frame, now)
                            previousDescription = now
                        }
                        // No Choreographer VSync registration while waiting or silent.
                        delay(if (active) 150L else 120L)
                        continue
                    }

                    // Sleep off the frame clock between draws so 120 Hz VSync callbacks do not fire idly,
                    // then align the single draw to the next VSync boundary via withFrameNanos.
                    val targetIntervalNs = when {
                        reducedMotion -> REDUCED_INTERVAL_NS
                        now < lowerRateUntil -> BACKOFF_INTERVAL_NS
                        else -> ACTIVE_INTERVAL_NS
                    }
                    if (previousDraw != 0L) {
                        val sleepMs = (targetIntervalNs - (now - previousDraw) - VSYNC_LEAD_NS) / 1_000_000L
                        if (sleepMs > 0L) delay(sleepMs)
                    }

                    withFrameNanos {
                        val drawNow = System.nanoTime()
                        if (previousDraw != 0L && drawNow - previousDraw > targetIntervalNs + STALL_SLACK_NS &&
                            RealtimeSpectrum.active()
                        ) {
                            lowerRateUntil = drawNow + BACKOFF_DURATION_NS
                        }
                        previousDraw = drawNow
                        val currentActive = RealtimeSpectrum.foreground() && RealtimeSpectrum.active()
                        val currentFrame = if (currentActive) RealtimeSpectrum.latest() else null
                        val currentFresh = currentActive && currentFrame != null && currentFrame.fresh(drawNow)
                        if (currentFresh) {
                            envelope.step(currentFrame, drawNow, reducedMotion)
                            val levels = envelope.levels
                            val peaks = envelope.peaks
                            var anyVisible = false
                            var changed = redraw.longValue == 0L
                            for (i in 0 until SpectrumAnalyzer.BANDS) {
                                val lv = levels[i]
                                val pk = peaks[i]
                                if (lv > .001f || (!reducedMotion && pk > lv + .04f)) {
                                    anyVisible = true
                                }
                                if (!changed && (
                                        abs(lv - lastLevels[i]) >= BAR_EPSILON ||
                                            (!reducedMotion && abs(pk - lastPeaks[i]) >= BAR_EPSILON)
                                    )
                                ) {
                                    changed = true
                                }
                            }
                            if (!anyVisible) {
                                if (hasVisibleBars || redraw.longValue != 0L) resetBars()
                                hasVisibleBars = false
                            } else {
                                hasVisibleBars = true
                                if (changed) {
                                    System.arraycopy(levels, 0, lastLevels, 0, SpectrumAnalyzer.BANDS)
                                    System.arraycopy(peaks, 0, lastPeaks, 0, SpectrumAnalyzer.BANDS)
                                    drawSeq++
                                    if (drawSeq == 0L) drawSeq = 1L
                                    redraw.longValue = drawSeq
                                }
                            }
                        } else {
                            if (hasVisibleBars || redraw.longValue != 0L) resetBars()
                            hasVisibleBars = false
                        }
                        if (previousDescription == 0L || drawNow - previousDescription >= DESCRIPTION_INTERVAL_NS ||
                            !currentActive
                        ) {
                            previousDescription = drawNow
                            updateDescription(currentActive, currentFrame, drawNow)
                        }
                    }
                }
            } finally {
                RealtimeSpectrum.unobserve()
                resetBars()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .semantics {
                    contentDescription = "数字频谱，低频在左，高频在右"
                    stateDescription = descriptionState.value
                }
                .graphicsLayer()
                .drawWithCache {
                    val stride = size.width / SpectrumAnalyzer.BANDS
                    val width = (stride * .63f).coerceAtLeast(1f)
                    val halfGap = (stride - width) * 0.5f
                    val base = 2.dp.toPx()
                    val peakThickness = 1.dp.toPx()
                    val bottom = size.height - base
                    val idleTop = bottom - base
                    val span = bottom - base
                    val barCorner = CornerRadius(width * 0.5f)
                    val idleCorner = CornerRadius(base * 0.5f)
                    val peakCorner = CornerRadius(peakThickness * 0.5f)
                    val barXs = FloatArray(SpectrumAnalyzer.BANDS) { i -> stride * i + halfGap }
                    val gradient = if (reducedMotion) null else Brush.verticalGradient(
                        colors = gradientColors,
                        startY = base,
                        endY = bottom,
                    )
                    onDrawBehind {
                        redraw.longValue // draw-phase observation: zero recomposition
                        val levels = envelope.levels
                        val peaks = envelope.peaks
                        for (i in 0 until SpectrumAnalyzer.BANDS) {
                            val value = levels[i]
                            val x = barXs[i]
                            if (value > .001f) {
                                val barHeight = base + span * value
                                val top = bottom - barHeight
                                if (gradient == null) {
                                    drawRoundRect(primary, Offset(x, top), Size(width, barHeight), barCorner)
                                } else {
                                    drawRoundRect(gradient, Offset(x, top), Size(width, barHeight), barCorner)
                                }
                            } else {
                                drawRoundRect(idleBarColor, Offset(x, idleTop), Size(width, base), idleCorner)
                            }
                            if (!reducedMotion) {
                                val peak = peaks[i]
                                if (peak > value + .04f) {
                                    drawRoundRect(
                                        peakColor,
                                        Offset(x, (idleTop - peak * span).coerceAtLeast(0f)),
                                        Size(width, peakThickness),
                                        peakCorner,
                                    )
                                }
                            }
                        }
                    }
                },
        )
        // Frequency orientation stays physical left-to-right even in an RTL locale.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "低频\n47–234 Hz",
                    modifier = Modifier.weight(1f),
                    style = MiuixTheme.textStyles.footnote2,
                    color = muted,
                    textAlign = TextAlign.Start,
                )
                Text(
                    "中频\n234 Hz–2.16 kHz",
                    modifier = Modifier.weight(1.4f),
                    style = MiuixTheme.textStyles.footnote2,
                    color = muted,
                    textAlign = TextAlign.Center,
                )
                Text(
                    "高频\n2.16–16 kHz",
                    modifier = Modifier.weight(1f),
                    style = MiuixTheme.textStyles.footnote2,
                    color = muted,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}
