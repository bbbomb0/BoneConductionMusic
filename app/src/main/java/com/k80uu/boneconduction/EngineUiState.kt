package com.k80uu.boneconduction

import androidx.compose.runtime.Immutable
import java.util.Locale

private val ATTENTION_KEYWORDS = arrayOf("未确认", "失败", "错误", "请勿")

internal fun isAttentionStatus(statusText: String): Boolean {
    for (keyword in ATTENTION_KEYWORDS) {
        if (statusText.contains(keyword)) return true
    }
    return false
}

internal fun hasActiveHighGainConsent(gainPercent: Int): Boolean =
    gainPercent >= HighGainConsent.THRESHOLD_PERCENT && HighGainConsent.isGainAllowed(gainPercent)

internal fun isTrueBypass(p: DspParameters): Boolean = p.isSignalBypass()

/** Ensures highGainConsent is never set without active in-session high-gain approval (>= 66%). */
internal fun sanitizeGainConsent(p: DspParameters): DspParameters =
    if (p.highGainConsent && !hasActiveHighGainConsent(p.gainPercent)) {
        p.buildUpon().highGainConsent(false).build()
    } else {
        p
    }

/** Commits a safe gain (< 66%) without granting highGainConsent or promoting schema=1 to schema=2. */
internal fun applySafeGainCommit(current: DspParameters, gainPercent: Int): DspParameters {
    val safe = gainPercent.coerceIn(10, HighGainConsent.THRESHOLD_PERCENT - 1)
    return current.buildUpon()
        .gain(safe)
        .highGainConsent(false)
        .build()
}

/**
 * Delegates to [DspParameters.scenePresetPreservingPrefs] so every schema-1 and schema-2 DSP field
 * is replaced cleanly without stale flag leakage, while keeping caller gain, delayMs, user
 * gainStaging (on non-bypass presets), and live session-verified highGainConsent.
 */
internal fun applyScenePreset(
    current: DspParameters,
    presetIndex: Int,
    delayMs: Double = current.delayMs,
): DspParameters {
    val base = DspParameters.scenePresetPreservingPrefs(presetIndex, current)
    if (base.isSignalBypass()) {
        return if (delayMs == base.delayMs) base else base.buildUpon().delay(delayMs).build()
    }
    val activeConsent = hasActiveHighGainConsent(current.gainPercent)
    if (delayMs == base.delayMs && base.highGainConsent == activeConsent) return base
    return base.buildUpon()
        .delay(delayMs)
        .highGainConsent(activeConsent)
        .build()
}

/** Returns 0 for pure bypass, 1..11 for matching scenePreset(k), or -1 for custom parameters. */
internal fun matchedScenePreset(p: DspParameters): Int {
    if (p.isSignalBypass()) return 0
    for (index in 1..11) {
        if (samePresetTone(p, DspParameters.scenePreset(index, p.gainPercent))) return index
    }
    return -1
}

private fun samePresetTone(a: DspParameters, b: DspParameters): Boolean =
    a.mode == b.mode &&
        a.voiceClarity == b.voiceClarity &&
        a.highPass == b.highPass &&
        a.highPassHz == b.highPassHz &&
        a.highPassOrder == b.highPassOrder &&
        a.lowPass == b.lowPass &&
        a.lowPassHz == b.lowPassHz &&
        a.lowMix == b.lowMix &&
        a.gate == b.gate &&
        a.gateDb == b.gateDb &&
        a.compressor == b.compressor &&
        a.thresholdDb == b.thresholdDb &&
        a.ratio == b.ratio &&
        a.attackMs == b.attackMs &&
        a.releaseMs == b.releaseMs &&
        a.softClip == b.softClip &&
        a.softCeiling == b.softCeiling &&
        a.carrier == b.carrier &&
        a.carrierHz == b.carrierHz &&
        a.splitDynamics == b.splitDynamics &&
        a.lookahead == b.lookahead &&
        a.stereoSafeMix == b.stereoSafeMix &&
        a.subsonicHz == b.subsonicHz &&
        a.eq1Enabled == b.eq1Enabled &&
        (!a.eq1Enabled || (a.eq1Hz == b.eq1Hz && a.eq1Q == b.eq1Q && a.eq1GainDb == b.eq1GainDb)) &&
        a.eq2Enabled == b.eq2Enabled &&
        (!a.eq2Enabled || (a.eq2Hz == b.eq2Hz && a.eq2Q == b.eq2Q && a.eq2GainDb == b.eq2GainDb)) &&
        a.eq3Enabled == b.eq3Enabled &&
        (!a.eq3Enabled || (a.eq3Hz == b.eq3Hz && a.eq3Q == b.eq3Q && a.eq3GainDb == b.eq3GainDb))

/** Concise read-only summary of active schema-2 DSP stages for UI transparency. */
internal fun formatSchema2Summary(p: DspParameters): String {
    if (p.isSignalBypass()) return ""
    val parts = ArrayList<String>(7)
    if (p.subsonicHz > 0.0) parts.add("次声/DC ${formatHz(p.subsonicHz)}")
    if (p.eq1Enabled) parts.add("F0 陷波 ${formatHz(p.eq1Hz)} (${formatDb(p.eq1GainDb)})")
    if (p.eq2Enabled) parts.add("去糊 ${formatHz(p.eq2Hz)} (${formatDb(p.eq2GainDb)})")
    if (p.eq3Enabled) parts.add("高频搁架 ${formatHz(p.eq3Hz)} (${formatDb(p.eq3GainDb)})")
    if (p.splitDynamics) parts.add("分频动态")
    if (p.stereoSafeMix) parts.add("相位保护混音")
    if (p.lookahead) parts.add("前瞻限幅 ${formatDbOrMs(AudioSync.LOOKAHEAD_MS)}ms")
    return parts.joinToString(" · ")
}

private fun formatDbOrMs(v: Double): String =
    if (v == Math.rint(v)) v.toInt().toString() else String.format(Locale.ROOT, "%.1f", v)

private fun formatHz(hz: Double): String =
    if (hz >= 1000.0 && hz % 1000.0 == 0.0) "${(hz / 1000.0).toInt()}kHz"
    else if (hz >= 1000.0) String.format(Locale.ROOT, "%.1fkHz", hz / 1000.0)
    else "${hz.toInt()}Hz"

private fun formatDb(db: Double): String =
    if (db == Math.rint(db)) "${db.toInt()}dB" else String.format(Locale.ROOT, "%.1fdB", db)

@Immutable
internal class ImmutableWave(val samples: DoubleArray) {
    val size: Int get() = samples.size
    operator fun get(index: Int): Double = samples[index]
}

@Immutable
internal data class PlaybackUiState(
    val statusText: String,
    val serviceRunning: Boolean,
    val phase: HapticService.Phase,
    val activeSource: Int,
    val directPcmRoute: Boolean,
    val isK80U: Boolean,
    val safetyExiting: Boolean,
    val reducedMotion: Boolean,
    val xrunWarning: String? = null,
) {
    val pcmAvailable: Boolean
        get() = isK80U && (directPcmRoute || (serviceRunning && activeSource == Prefs.SOURCE_MIC))

    val needsAttention: Boolean
        get() = isAttentionStatus(statusText)

    val isTransitioning: Boolean
        get() = phase == HapticService.Phase.STARTING || phase == HapticService.Phase.STOPPING
}

@Immutable
internal data class AppearanceUiState(
    val themeMode: Int,
    val accentPalette: Int,
    val reducedMotion: Boolean,
    val uiHapticsEnabled: Boolean,
)

@Immutable
internal data class OutputRouteUiState(
    val isK80U: Boolean,
    val serviceRunning: Boolean,
    val isTransitioning: Boolean,
    val directPcmRoute: Boolean,
    val pcmBufferIndex: Int,
    val pcmBufferStatus: String,
    val replayAudio: Boolean,
    val earpiece: Boolean,
    val safetyExiting: Boolean,
)

@Immutable
internal data class SelfTestUiState(
    val selfTestButtonText: String,
    val selfTestStatus: String,
    val micTestButtonText: String,
    val micTestStatus: String,
    val isPcmTestRunning: Boolean,
)

@Immutable
internal data class DiagnosticsUiState(
    val statusText: String,
    val diagnosticsText: String,
    val outputWave: ImmutableWave,
)

@Immutable
internal data class GainWarningUiState(
    val visible: Boolean,
    val gainPercent: Int,
    val secondsRemaining: Int,
    val safetyExiting: Boolean,
)

@Immutable
internal data class EngineActions(
    val startSystemAudio: () -> Unit,
    val startMicrophone: () -> Unit,
    val stopHaptics: () -> Unit,
    val previewGain: (Float) -> Unit,
    val commitGain: () -> Unit,
    val acceptHighGainTap: () -> Unit,
    val rejectHighGainAndExit: () -> Unit,
    val setDirectPcmRoute: (Boolean) -> Unit,
    val setPcmBuffer: (Int) -> Unit,
    val setReplayAudio: (Boolean) -> Unit,
    val setEarpiece: (Boolean) -> Unit,
    val setThemeMode: (Int) -> Unit,
    val setAccentPalette: (Int) -> Unit,
    val setReducedMotion: (Boolean) -> Unit,
    val setUiHaptics: (Boolean) -> Unit,
    val uiHapticsAllowed: () -> Boolean,
    val toggleSelfTest: () -> Unit,
    val toggleMicLoopbackTest: () -> Unit,
    val openNotificationSettings: () -> Unit,
    val updateDsp: (DspParameters, Boolean) -> Unit,
    val saveDsp: () -> Unit,
    val resetModeDsp: () -> Unit,
    val clearPersonalSettings: () -> Unit,
    val exportDiagnostics: () -> Unit,
    val onDiagnosticsExpandedChanged: (Boolean) -> Unit,
    val applyHifiPreset: () -> Unit,
    val setSafeGain: (Int) -> Unit,
)
