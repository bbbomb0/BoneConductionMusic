package com.k80uu.miuixhapticsreference

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import android.os.SystemClock
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/** UI-only feedback. PCM/self-test output is kept independent from this channel. */
internal class HapticInteractionController(
    private val feedback: HapticFeedback,
    private val allowed: () -> Boolean = { true },
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
) {
    private var lastFeedback = Long.MIN_VALUE
    fun pageNavigation() = emit(HapticFeedbackType.GestureThresholdActivate)
    fun selection() = emit(HapticFeedbackType.SegmentTick)
    fun expand() = emit(HapticFeedbackType.TextHandleMove)
    fun longPress() = emit(HapticFeedbackType.GestureThresholdActivate)
    fun dragBoundary() = emit(HapticFeedbackType.GestureThresholdActivate)
    fun switch(on: Boolean) = emit(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

    private fun emit(type: HapticFeedbackType) {
        if (!allowed()) return
        val now = clock()
        if (lastFeedback != Long.MIN_VALUE && now - lastFeedback < 45L) return
        lastFeedback = now
        feedback.performHapticFeedback(type)
    }
}

/** Miuix controls read LocalHapticFeedback themselves; this wrapper is used by app-owned rows. */
@Composable
internal fun rememberUiHaptics(enabled: Boolean = true): HapticInteractionController {
    val feedback = LocalHapticFeedback.current
    val currentEnabled = rememberUpdatedState(enabled)
    return remember(feedback) { HapticInteractionController(feedback, { currentEnabled.value }) }
}

/** Also intercepts feedback emitted internally by Miuix Switch, Slider and scrollEndHaptic. */
internal class GuardedHapticFeedback(
    private val delegate: HapticFeedback,
    private val allowed: () -> Boolean,
) : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        if (allowed()) delegate.performHapticFeedback(hapticFeedbackType)
    }
}

@Composable
internal fun UiFeedbackScope(allowed: () -> Boolean, content: @Composable () -> Unit) {
    val delegate = LocalHapticFeedback.current
    val latestAllowed = rememberUpdatedState(allowed)
    val guarded = remember(delegate) { GuardedHapticFeedback(delegate) { latestAllowed.value() } }
    CompositionLocalProvider(LocalHapticFeedback provides guarded, content = content)
}
