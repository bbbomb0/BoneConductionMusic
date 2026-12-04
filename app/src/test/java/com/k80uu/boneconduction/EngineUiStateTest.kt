package com.k80uu.boneconduction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineUiStateTest {

    @Test
    fun transitioningPhaseBlocksDuplicateStarts() {
        val starting = PlaybackUiState(
            statusText = "正在启动",
            serviceRunning = false,
            phase = HapticService.Phase.STARTING,
            activeSource = Prefs.SOURCE_SYSTEM,
            directPcmRoute = true,
            isK80U = true,
            safetyExiting = false,
            reducedMotion = false,
        )
        assertTrue(starting.isTransitioning)
        assertFalse(starting.needsAttention)
        assertTrue(starting.pcmAvailable)
    }

    @Test
    fun errorStatusTriggersNeedsAttention() {
        val failed = PlaybackUiState(
            statusText = "引擎启动失败：PCM 路由脚本在完成配置前退出",
            serviceRunning = false,
            phase = HapticService.Phase.IDLE,
            activeSource = Prefs.SOURCE_MIC,
            directPcmRoute = true,
            isK80U = true,
            safetyExiting = false,
            reducedMotion = false,
        )
        assertTrue(failed.needsAttention)
        assertFalse(failed.isTransitioning)
    }

    @Test
    fun safeGainCommitNeverGrantsConsentOrPromotesSchema1() {
        HighGainConsent.revokeAll()
        val s1 = DspParameters.original(35)
        val committed = applySafeGainCommit(s1, 50)
        assertEquals(50, committed.gainPercent)
        assertEquals(1, committed.schemaVersion)
        assertFalse(committed.highGainConsent)

        val clamped = applySafeGainCommit(DspParameters.scenePreset(1, 80).buildUpon().highGainConsent(true).build(), 120)
        assertEquals(HighGainConsent.THRESHOLD_PERCENT - 1, clamped.gainPercent)
        assertFalse(clamped.highGainConsent)

        val stale = DspParameters.scenePreset(1, 80).buildUpon().highGainConsent(true).build()
        assertFalse(sanitizeGainConsent(stale).highGainConsent)
    }

    @Test
    fun applyScenePresetIsolatesSchema2FlagsAndPreservesUserPrefs() {
        HighGainConsent.revokeAll()
        val vocal = DspParameters.scenePreset(4, 52).buildUpon().delay(-8.0).gainStaging(true).build()
        val bass = applyScenePreset(vocal, 3)
        assertFalse(bass.voiceClarity)
        assertFalse(bass.eq3Enabled)
        assertTrue(bass.splitDynamics)
        assertTrue(bass.gainStaging)
        assertEquals(-8.0, bass.delayMs, 0.0)
        assertEquals(52, bass.gainPercent)
        assertEquals(3, matchedScenePreset(bass))

        val hifi = applyScenePreset(vocal, 1)
        assertFalse(hifi.voiceClarity)
        assertFalse(hifi.eq3Enabled)
        assertTrue(hifi.gainStaging)
        assertEquals(1, matchedScenePreset(hifi))
        assertTrue(formatSchema2Summary(hifi).contains("130Hz"))

        val bypass = applyScenePreset(vocal, 12)
        assertTrue(bypass.isSignalBypass())
        assertEquals(0, matchedScenePreset(bypass))
        assertEquals("", formatSchema2Summary(bypass))
    }
}
