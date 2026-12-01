package com.k80uu.miuixhapticsreference

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Test

class GuardedHapticFeedbackTest {
    @Test fun rechecksEveryEventWithoutWaitingForRecomposition() {
        var calls = 0
        var allowed = true
        val recorder = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { calls++ }
        }
        val guarded = GuardedHapticFeedback(recorder) { allowed }
        guarded.performHapticFeedback(HapticFeedbackType.ToggleOn)
        allowed = false
        guarded.performHapticFeedback(HapticFeedbackType.ToggleOff)
        guarded.performHapticFeedback(HapticFeedbackType.SegmentTick)
        assertEquals(1, calls)
        allowed = true
        guarded.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        assertEquals(2, calls)
    }
}
