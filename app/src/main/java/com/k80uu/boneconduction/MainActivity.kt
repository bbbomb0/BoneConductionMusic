package com.k80uu.boneconduction

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.app.ActivityManager
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.graphics.Color as PlatformColor
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import androidx.compose.ui.res.painterResource

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START = "auto_start"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.all { it }) continueStart() else toast("需要麦克风与通知权限才能启动引擎")
    }
    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            HapticService.startSystem(this, result.resultCode, result.data)
        } else {
            toast("未授予系统音频捕获权限")
        }
    }
    private val refreshTask = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 1_500L)
        }
    }
    private val selfTestRefresh = object : Runnable {
        override fun run() {
            val engine = testEngine ?: return
            selfTestStatus = engine.result()
            if (engine.isRunning) {
                handler.postDelayed(this, 120L)
            } else {
                testEngine = null
                selfTestButtonText = "低电平单音自检"
            }
        }
    }
    private val micTestRefresh = object : Runnable {
        override fun run() {
            val engine = micLoopbackEngine ?: return
            micTestStatus = engine.result()
            if (engine.isRunning) {
                handler.postDelayed(this, 150L)
            } else {
                micLoopbackEngine = null
                micTestButtonText = "麦克风 → 0916C 联测音"
            }
        }
    }

    private lateinit var prefs: Prefs
    internal var dspParameters by mutableStateOf(DspParameters.original(35))
        private set
    internal var diagnosticsText by mutableStateOf("尚无本次 PCM 数字采样")
        private set
    internal var pcmBufferIndex by mutableIntStateOf(PcmBufferConfig.DEFAULT_INDEX)
        private set
    internal var pcmBufferStatus by mutableStateOf("下次启动使用 128×4")
        private set
    internal var outputWave by mutableStateOf(DoubleArray(64))
        private set
    private var exportPayload = ""
    private val diagnosticsLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) Thread({
            runCatching { contentResolver.openOutputStream(uri)?.use { it.write(exportPayload.toByteArray(Charsets.UTF_8)) } }
                .onFailure { runOnUiThread { toast("诊断导出失败：${it.message}") } }
        }, "diagnostic-export").start()
    }
    private var pendingSource = Prefs.SOURCE_SYSTEM
    private var testEngine: PcmSelfTestEngine? = null
    private var micLoopbackEngine: MicLoopbackTestEngine? = null
    private var uiFeedbackBlockedUntil = 0L
    private enum class GainAction { Commit, SystemAudio, Microphone, SelfTest, MicTest }
    private val gainConsent = HighGainConsent()
    private var gainAction = GainAction.Commit
    internal var gainWarningVisible by mutableStateOf(false)
        private set
    internal var gainWarningSeconds by mutableIntStateOf(30)
        private set
    internal var safetyExiting by mutableStateOf(false)
        private set
    private val gainWarningTick = object : Runnable {
        override fun run() {
            if (!gainWarningVisible || safetyExiting) return
            gainWarningSeconds = gainConsent.secondsRemaining(SystemClock.elapsedRealtime())
            if (!finishHighGainConsent()) handler.postDelayed(this, 100L)
        }
    }

    internal val isK80U: Boolean get() = K80UDevice.isTarget()
    internal var statusText by mutableStateOf("正在检查引擎…")
        private set
    internal var serviceRunning by mutableStateOf(false)
        private set
    internal var activeSource by mutableIntStateOf(Prefs.SOURCE_SYSTEM)
        private set
    internal var inputPeak by mutableIntStateOf(0)
        private set
    internal var directPcmRoute by mutableStateOf(false)
        private set
    internal var gainPercent by mutableIntStateOf(100)
        private set
    internal var replayAudio by mutableStateOf(false)
        private set
    internal var earpiece by mutableStateOf(false)
        private set
    internal var themeMode by mutableIntStateOf(0)
        private set
    internal var reducedMotion by mutableStateOf(false)
        private set
    internal var uiHapticsEnabled by mutableStateOf(true)
        private set
    internal var accentPalette by mutableIntStateOf(0)
        private set
    internal var selfTestButtonText by mutableStateOf("低电平单音自检")
        private set
    internal var selfTestStatus by mutableStateOf("通过 0916C PCM 输出低电平 2.5 kHz 测试音；不会使用 VibrationEffect")
        private set
    internal var micTestButtonText by mutableStateOf("麦克风 → 0916C 联测音")
        private set
    internal val isPcmTestRunning: Boolean
        get() = testEngine?.isRunning == true || micLoopbackEngine?.isRunning == true
    internal var micTestStatus by mutableStateOf("会短暂播放低音量 2.5 kHz 检查音，经麦克风送入马达；请先停止实时引擎")
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pcmBufferIndex = prefs.pcmBufferConfig().index
        gainPercent = prefs.gainPercent()
        dspParameters = prefs.dspParameters()
        HapticService.applyParameters(dspParameters)
        directPcmRoute = prefs.directPcmRoute()
        replayAudio = prefs.replayAudio()
        earpiece = prefs.earpiece()
        themeMode = prefs.themeMode()
        accentPalette = prefs.accentPalette()
        reducedMotion = prefs.reducedMotion()
        uiHapticsEnabled = prefs.uiHaptics()
        enableEdgeToEdge()
        updateSystemBarAppearance()
        setContent { BoneConductionApp(this) }
        if (savedInstanceState?.getBoolean("gain_warning_visible") == true) {
            gainConsent.restore(
                savedInstanceState.getInt("gain_warning_gain"),
                savedInstanceState.getLong("gain_warning_deadline"),
                savedInstanceState.getInt("gain_warning_taps"),
            )
            gainPercent = gainConsent.gain()
            gainAction = GainAction.valueOf(savedInstanceState.getString("gain_warning_action") ?: "Commit")
            showHighGainWarning()
        } else if (!HighGainConsent.isGainAllowed(gainPercent)) {
            requireHighGainConsent(GainAction.Commit)
        }
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
            handler.postDelayed({ beginStart(prefs.lastSource()) }, 350L)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) beginStart(prefs.lastSource())
    }

    internal fun startSystemAudio() = beginStart(Prefs.SOURCE_SYSTEM)
    internal fun startMicrophone() = beginStart(Prefs.SOURCE_MIC)
    internal fun stopHaptics() {
        uiFeedbackBlockedUntil = SystemClock.uptimeMillis() + 2_000L
        HapticService.stop(this)
    }

    internal fun previewGain(value: Float) {
        gainPercent = value.roundToInt().coerceIn(10, 200)
        // Unconfirmed high gain stays a UI draft; it never reaches a running sink.
        if (HighGainConsent.isGainAllowed(gainPercent) && !gainWarningVisible) {
            val p = dspParameters.buildUpon().gain(gainPercent).build()
            if (HapticService.applyParameters(p)) dspParameters = p
        }
    }

    internal fun commitGain() {
        if (safetyExiting || gainWarningVisible) return
        if (requireHighGainConsent(GainAction.Commit, force = true)) return
        prefs.setGainPercent(gainPercent)
        updateDsp(dspParameters.buildUpon().gain(gainPercent).build(), persist = true)
        HapticService.reload(this)
    }

    private fun requireHighGainConsent(action: GainAction, force: Boolean = false): Boolean {
        if (safetyExiting) return true
        if (gainWarningVisible) {
            if (action != GainAction.Commit) gainAction = action
            return true
        }
        if (gainPercent < HighGainConsent.THRESHOLD_PERCENT || (!force && HighGainConsent.isGainAllowed(gainPercent))) return false
        gainAction = action
        gainConsent.begin(gainPercent, SystemClock.elapsedRealtime())
        showHighGainWarning()
        return true
    }

    private fun showHighGainWarning() {
        gainWarningVisible = true
        gainWarningSeconds = gainConsent.secondsRemaining(SystemClock.elapsedRealtime())
        handler.removeCallbacks(gainWarningTick)
        handler.post(gainWarningTick)
    }

    internal fun acceptHighGainTap() {
        if (!gainWarningVisible || safetyExiting) return
        gainConsent.acceptTap()
        finishHighGainConsent()
    }

    private fun finishHighGainConsent(): Boolean {
        if (!gainConsent.complete(SystemClock.elapsedRealtime())) return false
        val action = gainAction
        gainPercent = gainConsent.gain()
        prefs.setGainPercent(gainPercent)
        updateDsp(dspParameters.buildUpon().gain(gainPercent).build(), persist = true)
        gainWarningVisible = false
        handler.removeCallbacks(gainWarningTick)
        gainConsent.cancel()
        when (action) {
            GainAction.Commit -> HapticService.reload(this)
            GainAction.SystemAudio -> beginStart(Prefs.SOURCE_SYSTEM)
            GainAction.Microphone -> beginStart(Prefs.SOURCE_MIC)
            GainAction.SelfTest -> toggleSelfTest()
            GainAction.MicTest -> toggleMicLoopbackTest()
        }
        return true
    }

    internal fun rejectHighGainAndExit() {
        if (safetyExiting) return
        safetyExiting = true
        HighGainConsent.revokeAll()
        gainConsent.cancel()
        handler.removeCallbacksAndMessages(null)
        testEngine?.stop()
        micLoopbackEngine?.stop()
        HapticService.stopForSafetyExit()
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        finishAndRemoveTask()
        Handler(Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 400L)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("gain_warning_visible", gainWarningVisible && !safetyExiting)
        if (gainWarningVisible && !safetyExiting) {
            outState.putInt("gain_warning_gain", gainConsent.gain())
            outState.putLong("gain_warning_deadline", gainConsent.deadline())
            outState.putInt("gain_warning_taps", gainConsent.taps())
            outState.putString("gain_warning_action", gainAction.name)
        }
        super.onSaveInstanceState(outState)
    }

    internal fun setDirectPcmRoute(value: Boolean) {
        if (!isK80U) return
        directPcmRoute = value
        prefs.setDirectPcmRoute(value)
        HapticService.reload(this)
        if (!value) toast("已切换到通用兼容触觉；K80U歌曲直通请保持此开关开启")
    }
    internal fun setPcmBuffer(index: Int) {
        val config = PcmBufferConfig.at(index)
        prefs.setPcmBufferConfig(index)
        pcmBufferIndex = index
        pcmBufferStatus = if (serviceRunning) "已请求 ${config.label()}，等待本次输出确认" else "下次启动使用 ${config.label()}"
        HapticService.updateBuffer(this)
    }

    internal fun setReplayAudio(value: Boolean) {
        replayAudio = value
        prefs.setReplayAudio(value)
        HapticService.reload(this)
    }

    internal fun setEarpiece(value: Boolean) {
        earpiece = value
        prefs.setEarpiece(value)
        HapticService.reload(this)
    }

    internal fun setReducedMotion(value: Boolean) { reducedMotion = value; prefs.setReducedMotion(value) }
    internal fun setUiHaptics(value: Boolean) { uiHapticsEnabled = value; prefs.setUiHaptics(value) }

    // Read at feedback time, not just at a 1.5-second UI status refresh.
    internal fun uiHapticsAllowed(): Boolean = uiHapticsEnabled && !reducedMotion && !safetyExiting &&
        !gainWarningVisible && !HapticService.isAlive() && !HapticService.isRunning() &&
        testEngine == null && micLoopbackEngine == null && SystemClock.uptimeMillis() >= uiFeedbackBlockedUntil &&
        !HapticService.status().contains("未确认") && !selfTestStatus.contains("释放未确认") && !micTestStatus.contains("释放未确认")

    internal fun setThemeMode(value: Int) {
        themeMode = value.coerceIn(0, 2)
        prefs.setThemeMode(themeMode)
        updateSystemBarAppearance()
    }

    internal fun setAccentPalette(value: Int) {
        accentPalette = value.coerceIn(0, accentPalettes.lastIndex)
        prefs.setAccentPalette(accentPalette)
    }

    internal fun toggleSelfTest() {
        uiFeedbackBlockedUntil = SystemClock.uptimeMillis() + 2_000L
        val current = testEngine
        if (current?.isRunning == true) {
            current.stop()
            selfTestStatus = current.result()
            testEngine = null
            selfTestButtonText = "低电平单音自检"
            return
        }
        if (requireHighGainConsent(GainAction.SelfTest)) return
        if (!isK80U || !directPcmRoute) {
            selfTestStatus = "请先在 K80U 开启 0916C PCM 直通"
            return
        }
        if (HapticService.isRunning()) {
            selfTestStatus = "请先停止实时引擎，避免同时打开 PCM 设备"
            return
        }
        val next = PcmSelfTestEngine(this, gainPercent)
        testEngine = next
        if (next.start()) {
            selfTestButtonText = "停止单音自检"
            handler.post(selfTestRefresh)
        } else {
            selfTestStatus = next.result()
            testEngine = null
        }
    }

    internal fun toggleMicLoopbackTest() {
        uiFeedbackBlockedUntil = SystemClock.uptimeMillis() + 2_000L
        if (requireHighGainConsent(GainAction.MicTest)) return
        val current = micLoopbackEngine
        if (current?.isRunning == true) {
            current.stop()
            micTestStatus = current.result()
            micLoopbackEngine = null
            micTestButtonText = "麦克风 → 0916C 联测音"
            return
        }
        if (!isK80U || !directPcmRoute) {
            micTestStatus = "请先在 K80U 开启 0916C PCM 直通"
            return
        }
        if (HapticService.isRunning() || testEngine?.isRunning == true) {
            micTestStatus = "请先停止实时引擎或另一项自检，避免同时占用 PCM 设备"
            return
        }
        val next = MicLoopbackTestEngine(this, gainPercent)
        micLoopbackEngine = next
        if (next.start()) {
            micTestButtonText = "停止麦克风联测"
            handler.post(micTestRefresh)
        } else {
            micTestStatus = next.result()
            micLoopbackEngine = null
        }
    }

    internal fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    private fun beginStart(source: Int) {
        if (requireHighGainConsent(if (source == Prefs.SOURCE_MIC) GainAction.Microphone else GainAction.SystemAudio)) return
        pendingSource = source
        val permissions = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (permissions.isNotEmpty()) permissionLauncher.launch(permissions.toTypedArray()) else continueStart()
    }

    private fun continueStart() {
        uiFeedbackBlockedUntil = SystemClock.uptimeMillis() + 2_000L
        if (pendingSource == Prefs.SOURCE_MIC) {
            HapticService.startMicrophone(this)
        } else {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        }
    }

    private fun refreshStatus() {
        serviceRunning = HapticService.isRunning()
        activeSource = HapticService.activeSource()
        inputPeak = HapticService.inputPeak()
        diagnosticsText = EngineDiagnostics.summary()
        pcmBufferStatus = if (serviceRunning) EngineDiagnostics.bufferStatus() else "下次启动使用 ${PcmBufferConfig.at(pcmBufferIndex).label()}"
        EngineDiagnostics.latest()?.let { outputWave = it.waveform() }
        val micUsesPcm = isK80U && serviceRunning && activeSource == Prefs.SOURCE_MIC
        val outputPath = if (isK80U && (directPcmRoute || micUsesPcm)) "输出：0916C PCM 直通" else "输出：Android 兼容触觉"
        statusText = HapticService.status() + "\n" + outputPath
    }

    override fun onResume() {
        super.onResume()
        RealtimeSpectrum.foreground(true)
        updateSystemBarAppearance()
        handler.removeCallbacks(refreshTask)
        handler.post(refreshTask)
    }

    override fun onPause() {
        RealtimeSpectrum.foreground(false)
        handler.removeCallbacks(refreshTask)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(gainWarningTick)
        handler.removeCallbacks(selfTestRefresh)
        handler.removeCallbacks(micTestRefresh)
        testEngine?.stop()
        micLoopbackEngine?.stop()
        super.onDestroy()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    internal fun updateDsp(p: DspParameters, persist: Boolean = false) {
        if (p.mode == DspParameters.Mode.TACTILE && !ParameterStore.TACTILE_UI_ENABLED) return
        if (!HapticService.applyParameters(p)) return
        dspParameters = p
        if (persist) prefs.setDspParameters(p)
    }

    internal fun saveDsp() { prefs.setDspParameters(dspParameters) }
    internal fun resetModeDsp() {
        updateDsp(DspParameters.original(dspParameters.gainPercent), persist = true)
    }
    internal fun clearPersonalSettings() {
        if (HapticService.isAlive() || testEngine != null || micLoopbackEngine != null) {
            toast("请先停止输出和自检，再清除全部设置")
            return
        }
        prefs.clearPersonalSettings()
        gainPercent = prefs.gainPercent()
        dspParameters = prefs.dspParameters()
        HapticService.applyParameters(dspParameters)
        directPcmRoute = prefs.directPcmRoute()
        replayAudio = prefs.replayAudio(); earpiece = prefs.earpiece()
        themeMode = prefs.themeMode(); accentPalette = prefs.accentPalette(); reducedMotion = prefs.reducedMotion()
        uiHapticsEnabled = prefs.uiHaptics()
        pcmBufferIndex = prefs.pcmBufferConfig().index
        updateSystemBarAppearance()
    }
    internal fun exportDiagnostics() {
        val json = org.json.JSONObject()
        json.put("schema", 1).put("application_version", packageManager.getPackageInfo(packageName, 0).versionName)
            .put("candidate_hardware_acceptance", "PENDING")
            .put("algorithm", dspParameters.mode.name).put("backend", if (isK80U && directPcmRoute) "PCM_MONO" else "COMPATIBILITY")
            .put("parameters", DspSettings.encode(dspParameters)).put("gain_percent", dspParameters.gainPercent)
            .put("status", HapticService.status()).put("digital_telemetry", EngineDiagnostics.summary())
            .put("physical_response", "UNVERIFIED").put("native_frames_semantics", "successful pcm_write calls; not motor response")
            .put("wall_clock_ms", System.currentTimeMillis())
        EngineDiagnostics.latest()?.let { s ->
            json.put("digital_counts", org.json.JSONObject()
                .put("captured_frames", s.capturedFrames).put("processed_frames", s.processedFrames)
                .put("submitted_frames", s.submittedFrames).put("completed_pipe_frames", s.pipeFrames)
                .put("alsa_success_frames", if (s.nativeFrames < 0) org.json.JSONObject.NULL else s.nativeFrames)
                .put("native_recovered_xruns", if (s.nativeRecoveredXruns < 0) org.json.JSONObject.NULL else s.nativeRecoveredXruns)
                .put("native_discarded_frames", s.nativeDiscardedFrames).put("native_resyncs", s.nativeResyncs)
                .put("native_observed_age_ms", if (s.nativeObservedNanos == 0L) org.json.JSONObject.NULL else (System.nanoTime() - s.nativeObservedNanos) / 1_000_000)
                .put("writer_queue_frames", s.queuedFrames).put("writer_queue_ms", s.queuedFrames / 48.0)
                .put("processing_queue_upper_frames", s.processingQueueFrames).put("processing_drop_frames", s.processingDroppedFrames)
                .put("writer_drop_frames", s.droppedFrames).put("hard_clipped_samples", s.clipped)
                .put("input_stereo_rms_processed_blocks", s.inputRms).put("output_mono_rms", s.outputRms)
                .put("observed_age_ms", (System.nanoTime() - s.observedNanos) / 1_000_000).put("lifecycle", s.lifecycle))
        }
        exportPayload = json.toString(2)
        diagnosticsLauncher.launch("soundengine-diagnostics.json")
    }

    private fun updateSystemBarAppearance() {
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val useDarkSurfaces = when (themeMode) {
            1 -> false
            2 -> true
            else -> night == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !useDarkSurfaces
            isAppearanceLightNavigationBars = !useDarkSurfaces
        }
        window.statusBarColor = PlatformColor.TRANSPARENT
        window.navigationBarColor = PlatformColor.TRANSPARENT
    }
}

