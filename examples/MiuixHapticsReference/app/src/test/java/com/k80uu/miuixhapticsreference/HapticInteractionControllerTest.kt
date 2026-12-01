package com.k80uu.miuixhapticsreference

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticInteractionControllerTest {
    private class RecordingFeedback : HapticFeedback {
        val events = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            events += hapticFeedbackType
        }
    }

    @Test fun mapsUiActionsToMiuixFeedbackTypes() {
        val recorder = RecordingFeedback()
        var now = 0L
        val controller = HapticInteractionController(recorder, { true }, { now })

        controller.switch(true)
        now += 50
        controller.switch(false)
        now += 50
        controller.selection()
        now += 50
        controller.expand()
        now += 50
        controller.pageNavigation()
        now += 50
        controller.longPress()
        now += 50
        controller.dragBoundary()

        assertEquals(listOf(
            HapticFeedbackType.ToggleOn,
            HapticFeedbackType.ToggleOff,
            HapticFeedbackType.SegmentTick,
            HapticFeedbackType.TextHandleMove,
            HapticFeedbackType.GestureThresholdActivate,
            HapticFeedbackType.GestureThresholdActivate,
            HapticFeedbackType.GestureThresholdActivate,
        ), recorder.events)
    }

    @Test fun suppressesOutputWhenPcmOwnsMotorAndDebouncesRapidEvents() {
        val recorder = RecordingFeedback()
        var pcmOwnsMotor = true
        var now = 100L
        val controller = HapticInteractionController(recorder, { !pcmOwnsMotor }, { now })

        controller.selection()
        assertTrue(recorder.events.isEmpty())
        pcmOwnsMotor = false
        controller.selection()
        controller.pageNavigation()
        assertEquals(listOf(HapticFeedbackType.SegmentTick), recorder.events)
        now += 50
        controller.pageNavigation()
        assertEquals(listOf(HapticFeedbackType.SegmentTick, HapticFeedbackType.GestureThresholdActivate), recorder.events)
    }
}
