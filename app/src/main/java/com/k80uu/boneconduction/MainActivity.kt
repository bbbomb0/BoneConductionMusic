package com.k80uu.boneconduction

import android.Manifest
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as PlatformColor
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START = "auto_start"
        private val EMPTY_WAVE = ImmutableWave(DoubleArray(64))
        private const val TELEMETRY_INTERVAL_EXPANDED_MS = 1_000L
        private const val TELEMETRY_INTERVAL_COLLAPSED_MS = 2_000L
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

    // Coalesce service snapshot pushes onto a single reused Runnable (zero per-tick lambda allocs).
    private val pendingSnapshot = AtomicReference<HapticService.Snapshot?>()
    private val snapshotPosted = AtomicBoolean(false)
    private val applyPendingSnapshot = Runnable {
        snapshotPosted.set(false)
        pendingSnapshot.getAndSet(null)?.let { applyServiceSnapshot(it) }
    }
    private val serviceListener = HapticService.StateListener { snap ->
        pendingSnapshot.set(snap)
        if (snapshotPosted.compareAndSet(false, true)) {
            handler.post(applyPendingSnapshot)
        }
    }

    // Sole periodic telemetry owner (no double 1 Hz polling with serviceListener).
    // Runs ONLY while resumed in foreground and engine is running or diagnostics is expanded.
    private val telemetryTick = object : Runnable {
        override fun run() {
            if (!isResumedUi || (!serviceRunning && !diagnosticsExpanded)) return
            refreshTelemetry()
            scheduleTelemetryTick()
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
                syncPcmTestRunning()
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
                syncPcmTestRunning()
            }
        }
    }

    private lateinit var prefs: Prefs
    private var isResumedUi = false
    private var diagnosticsExpanded = false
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
    private val gainWarningTick = object : Runnable {
        override fun run() {
            if (!gainWarningVisible || safetyExiting) return
            gainWarningSeconds = gainConsent.secondsRemaining(SystemClock.elapsedRealtime())
            if (!finishHighGainConsent()) handler.postDelayed(this, 100L)
        }
    }

    internal val isK80U: Boolean get() = K80UDevice.isTarget()
    internal var dspParameters by mutableStateOf(DspParameters.original(35))
        private set
    internal var diagnosticsText by mutableStateOf("尚无本次 PCM 数字采样")
        private set
    private var diagnosticsStatusText by mutableStateOf("正在检查引擎…")
    private var playbackAttentionText by mutableStateOf("")
    internal var pcmBufferIndex by mutableIntStateOf(PcmBufferConfig.DEFAULT_INDEX)
        private set
    internal var pcmBufferStatus by mutableStateOf("下次启动使用 128×4")
        private set
    internal var xrunWarning by mutableStateOf<String?>(null)
        private set
    private var lastXrunCount = -1L
    private var lastXrunNanos = 0L
    internal var outputWave by mutableStateOf(EMPTY_WAVE)
        private set
    internal var gainWarningVisible by mutableStateOf(false)
        private set
    internal var gainWarningSeconds by mutableIntStateOf(30)
        private set
    internal var safetyExiting by mutableStateOf(false)
        private set
    @Volatile
    internal var statusText: String = "正在检查引擎…"
        private set
    internal var serviceRunning by mutableStateOf(false)
        private set
    internal var servicePhase by mutableStateOf(HapticService.Phase.IDLE)
        private set
    internal var activeSource by mutableIntStateOf(Prefs.SOURCE_SYSTEM)
        private set
    @Volatile
    internal var inputPeak: Int = 0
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
    private var isPcmTestRunningState by mutableStateOf(false)
    internal val isPcmTestRunning: Boolean
        get() = testEngine?.isRunning == true || micLoopbackEngine?.isRunning == true
    internal var micTestStatus by mutableStateOf("会短暂播放低音量 2.5 kHz 检查音，经麦克风送入马达；请先停止实时引擎")
        private set

    // Stable sub-state readers keep changing telemetry/countdown strings out of root setContent.
    private val pcmBufferStatusProvider: () -> String = { pcmBufferStatus }
    private val selfTestProvider: () -> SelfTestUiState = {
        SelfTestUiState(
            selfTestButtonText = selfTestButtonText,
            selfTestStatus = selfTestStatus,
            micTestButtonText = micTestButtonText,
            micTestStatus = micTestStatus,
            isPcmTestRunning = isPcmTestRunningState,
        )
    }
    private val diagnosticsProvider: () -> DiagnosticsUiState = {
        DiagnosticsUiState(
            statusText = diagnosticsStatusText,
            diagnosticsText = diagnosticsText,
            outputWave = outputWave,
        )
    }
    private val gainWarningProvider: () -> GainWarningUiState = {
        GainWarningUiState(
            visible = gainWarningVisible,
            gainPercent = gainPercent,
            secondsRemaining = gainWarningSeconds,
            safetyExiting = safetyExiting,
        )
    }

    private val actions: EngineActions by lazy(LazyThreadSafetyMode.NONE) {
        EngineActions(
            startSystemAudio = ::startSystemAudio,
            startMicrophone = ::startMicrophone,
            stopHaptics = ::stopHaptics,
            previewGain = ::previewGain,
            commitGain = ::commitGain,
            acceptHighGainTap = ::acceptHighGainTap,
            rejectHighGainAndExit = ::rejectHighGainAndExit,
            setDirectPcmRoute = ::setDirectPcmRoute,
            setPcmBuffer = ::setPcmBuffer,
            setReplayAudio = ::setReplayAudio,
            setEarpiece = ::setEarpiece,
            setThemeMode = ::setThemeMode,
            setAccentPalette = ::setAccentPalette,
            setReducedMotion = ::setReducedMotion,
            setUiHaptics = ::setUiHaptics,
            uiHapticsAllowed = ::uiHapticsAllowed,
            toggleSelfTest = ::toggleSelfTest,
            toggleMicLoopbackTest = ::toggleMicLoopbackTest,
            openNotificationSettings = ::openNotificationSettings,
            updateDsp = ::updateDsp,
            saveDsp = ::saveDsp,
            resetModeDsp = ::resetModeDsp,
            clearPersonalSettings = ::clearPersonalSettings,
            exportDiagnostics = ::exportDiagnostics,
            onDiagnosticsExpandedChanged = ::onDiagnosticsExpandedChanged,
            applyHifiPreset = ::applyHifiPreset,
            setSafeGain = ::setSafeGain,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pcmBufferIndex = prefs.pcmBufferConfig().index
        pcmBufferStatus = "下次启动使用 ${PcmBufferConfig.at(pcmBufferIndex).label()}"
        gainPercent = prefs.gainPercent()
        val loadedDsp = prefs.dspParameters()
        val sanitizedDsp = sanitizeGainConsent(loadedDsp)
        dspParameters = sanitizedDsp
        // Clean up any stale safe-range highGainConsent flag persisted by an older build.
        if (loadedDsp.highGainConsent && !sanitizedDsp.highGainConsent &&
            gainPercent < HighGainConsent.THRESHOLD_PERCENT
        ) {
            prefs.setDspParameters(sanitizedDsp)
        }
        HapticService.applyParameters(dspParameters)
        directPcmRoute = prefs.directPcmRoute()
        replayAudio = prefs.replayAudio()
        earpiece = prefs.earpiece()
        themeMode = prefs.themeMode()
        accentPalette = prefs.accentPalette()
        reducedMotion = prefs.reducedMotion()
        uiHapticsEnabled = prefs.uiHaptics()
        updateSystemBarAppearance()
        setContent {
            BoneConductionApp(
                playback = PlaybackUiState(
                    statusText = playbackAttentionText,
                    serviceRunning = serviceRunning,
                    phase = servicePhase,
                    activeSource = activeSource,
                    directPcmRoute = directPcmRoute,
                    isK80U = isK80U,
                    safetyExiting = safetyExiting,
                    reducedMotion = reducedMotion,
                    xrunWarning = xrunWarning,
                ),
                appearance = AppearanceUiState(
                    themeMode = themeMode,
                    accentPalette = accentPalette,
                    reducedMotion = reducedMotion,
                    uiHapticsEnabled = uiHapticsEnabled,
                ),
                outputRoute = OutputRouteUiState(
                    isK80U = isK80U,
                    serviceRunning = serviceRunning,
                    isTransitioning = servicePhase == HapticService.Phase.STARTING || servicePhase == HapticService.Phase.STOPPING,
                    directPcmRoute = directPcmRoute,
                    pcmBufferIndex = pcmBufferIndex,
                    pcmBufferStatus = "",
                    replayAudio = replayAudio,
                    earpiece = earpiece,
                    safetyExiting = safetyExiting,
                ),
                isPcmTestRunning = isPcmTestRunningState,
                gainWarningVisible = gainWarningVisible,
                pcmBufferStatusProvider = pcmBufferStatusProvider,
                selfTestProvider = selfTestProvider,
                diagnosticsProvider = diagnosticsProvider,
                gainWarningProvider = gainWarningProvider,
                dspParameters = dspParameters,
                gainPercent = gainPercent,
                actions = actions,
            )
        }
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
        if (servicePhase == HapticService.Phase.STOPPING) return
        uiFeedbackBlockedUntil = SystemClock.uptimeMillis() + 2_000L
        servicePhase = HapticService.Phase.STOPPING
        HapticService.stop(this)
    }

    internal fun previewGain(value: Float) {
        val next = value.roundToInt().coerceIn(10, 200)
        if (next == gainPercent) return
        gainPercent = next
        // Unconfirmed high gain stays a UI draft; it never reaches a running sink.
        if (HighGainConsent.isGainAllowed(gainPercent) && !gainWarningVisible) {
            val p = dspParameters.buildUpon()
                .gain(gainPercent)
                .highGainConsent(hasActiveHighGainConsent(gainPercent))
                .build()
            if (HapticService.applyParameters(p)) dspParameters = p
        }
    }

    internal fun setSafeGain(target: Int) {
        if (safetyExiting || gainWarningVisible) return
        val safe = target.coerceIn(10, HighGainConsent.THRESHOLD_PERCENT - 1)
        HighGainConsent.revokeAll()
        gainPercent = safe
        prefs.setGainPercent(safe)
        updateDsp(applySafeGainCommit(dspParameters, safe), persist = true)
        HapticService.reload(this)
    }

    internal fun commitGain() {
        if (safetyExiting || gainWarningVisible) return
        if (requireHighGainConsent(GainAction.Commit, force = true)) return
        // Reaching here guarantees gainPercent < HighGainConsent.THRESHOLD_PERCENT (safe range).
        // Never grant or persist highGainConsent, and never promote schema=1 configs to schema=2.
        HighGainConsent.revokeAll()
        prefs.setGainPercent(gainPercent)
        updateDsp(applySafeGainCommit(dspParameters, gainPercent), persist = true)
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
        val consented = hasActiveHighGainConsent(gainPercent)
        updateDsp(dspParameters.buildUpon().gain(gainPercent).highGainConsent(consented).build(), persist = true)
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
        if (dspParameters.highGainConsent) {
            dspParameters = dspParameters.buildUpon().highGainConsent(false).build()
        }
        handler.removeCallbacksAndMessages(null)
        testEngine?.stop()
        micLoopbackEngine?.stop()
        syncPcmTestRunning()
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

    // Read at feedback time, not just at a periodic UI status refresh.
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
            syncPcmTestRunning()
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
            syncPcmTestRunning()
            handler.post(selfTestRefresh)
        } else {
            selfTestStatus = next.result()
            testEngine = null
            syncPcmTestRunning()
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
            syncPcmTestRunning()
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
            syncPcmTestRunning()
            handler.post(micTestRefresh)
        } else {
            micTestStatus = next.result()
            micLoopbackEngine = null
            syncPcmTestRunning()
        }
    }

    private fun syncPcmTestRunning() {
        val active = isPcmTestRunning
        if (isPcmTestRunningState != active) isPcmTestRunningState = active
    }

    internal fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    private fun beginStart(source: Int) {
        if (servicePhase == HapticService.Phase.STARTING || servicePhase == HapticService.Phase.STOPPING) return
        if (requireHighGainConsent(if (source == Prefs.SOURCE_MIC) GainAction.Microphone else GainAction.SystemAudio)) return
        pendingSource = source
        val permissions = ArrayList<String>(2)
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
            servicePhase = HapticService.Phase.STARTING
            HapticService.startMicrophone(this)
        } else {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        }
    }

    private fun scheduleTelemetryTick() {
        handler.removeCallbacks(telemetryTick)
        if (isResumedUi && (serviceRunning || diagnosticsExpanded)) {
            val interval = if (diagnosticsExpanded) TELEMETRY_INTERVAL_EXPANDED_MS else TELEMETRY_INTERVAL_COLLAPSED_MS
            handler.postDelayed(telemetryTick, interval)
        }
    }

    private fun applyServiceSnapshot(snap: HapticService.Snapshot) {
        val wasRunning = serviceRunning
        if (serviceRunning != snap.running) serviceRunning = snap.running
        if (servicePhase != snap.phase) servicePhase = snap.phase
        if (activeSource != snap.activeSource) activeSource = snap.activeSource
        inputPeak = snap.inputPeak
        val micUsesPcm = isK80U && snap.running && snap.activeSource == Prefs.SOURCE_MIC
        val outputPath = if (isK80U && (directPcmRoute || micUsesPcm)) "输出：0916C PCM 直通" else "输出：Android 兼容触觉"
        val nextStatus = snap.status + "\n" + outputPath
        statusText = nextStatus
        if (diagnosticsExpanded && diagnosticsStatusText != nextStatus) {
            diagnosticsStatusText = nextStatus
        }
        val nextAttention = if (isAttentionStatus(nextStatus)) nextStatus else ""
        if (playbackAttentionText != nextAttention) {
            playbackAttentionText = nextAttention
        }
        val nextBufferStatus = if (snap.running) {
            EngineDiagnostics.bufferStatus()
        } else {
            "下次启动使用 ${PcmBufferConfig.at(pcmBufferIndex).label()}"
        }
        if (pcmBufferStatus != nextBufferStatus) {
            pcmBufferStatus = nextBufferStatus
        }
        if (!snap.running) {
            if (xrunWarning != null) xrunWarning = null
            lastXrunCount = -1L
            lastXrunNanos = 0L
            if (wasRunning) scheduleTelemetryTick()
        } else if (isResumedUi && !wasRunning) {
            refreshTelemetry()
            scheduleTelemetryTick()
        }
    }

    private fun refreshTelemetry() {
        val snap = if (diagnosticsExpanded || serviceRunning) EngineDiagnostics.latest() else null
        if (diagnosticsExpanded) {
            val nextSummary = EngineDiagnostics.summary()
            if (diagnosticsText != nextSummary) diagnosticsText = nextSummary
            if (snap != null) outputWave = ImmutableWave(snap.waveform())
        }
        if (serviceRunning) {
            val nextBuf = EngineDiagnostics.bufferStatus()
            if (pcmBufferStatus != nextBuf) pcmBufferStatus = nextBuf
            if (snap != null && snap.nativeRecoveredXruns >= 0) {
                val now = System.nanoTime()
                if (lastXrunCount >= 0 && snap.nativeRecoveredXruns >= lastXrunCount && now > lastXrunNanos) {
                    val dtSec = (now - lastXrunNanos) / 1_000_000_000.0
                    if (dtSec >= 0.8) {
                        val rate = (snap.nativeRecoveredXruns - lastXrunCount) / dtSec
                        val nextWarning = if (rate >= 5.0) {
                            String.format(
                                Locale.ROOT,
                                "检测到高频欠载（约 %.0f 次/秒），会造成明显破音；建议切换 128×4 或 256×3 缓冲",
                                rate,
                            )
                        } else null
                        if (xrunWarning != nextWarning) xrunWarning = nextWarning
                        lastXrunCount = snap.nativeRecoveredXruns
                        lastXrunNanos = now
                    }
                } else {
                    lastXrunCount = snap.nativeRecoveredXruns
                    lastXrunNanos = now
                }
            }
        } else {
            if (xrunWarning != null) xrunWarning = null
            lastXrunCount = -1L
            lastXrunNanos = 0L
        }
    }

    private fun onDiagnosticsExpandedChanged(expanded: Boolean) {
        if (diagnosticsExpanded == expanded) return
        diagnosticsExpanded = expanded
        if (expanded) {
            if (diagnosticsStatusText != statusText) diagnosticsStatusText = statusText
            refreshTelemetry()
        }
        scheduleTelemetryTick()
    }

    override fun onStart() {
        super.onStart()
        HapticService.addListener(serviceListener)
    }

    override fun onStop() {
        isResumedUi = false
        RealtimeSpectrum.foreground(false)
        handler.removeCallbacks(telemetryTick)
        handler.removeCallbacks(applyPendingSnapshot)
        snapshotPosted.set(false)
        HapticService.removeListener(serviceListener)
        super.onStop()
    }

    override fun onResume() {
        isResumedUi = true
        RealtimeSpectrum.foreground(true)
        super.onResume()
        updateSystemBarAppearance()
        applyServiceSnapshot(HapticService.snapshot())
        if (serviceRunning || diagnosticsExpanded) {
            refreshTelemetry()
        }
        scheduleTelemetryTick()
    }

    override fun onPause() {
        isResumedUi = false
        RealtimeSpectrum.foreground(false)
        handler.removeCallbacks(telemetryTick)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(gainWarningTick)
        handler.removeCallbacks(selfTestRefresh)
        handler.removeCallbacks(micTestRefresh)
        handler.removeCallbacks(telemetryTick)
        handler.removeCallbacks(applyPendingSnapshot)
        testEngine?.stop()
        micLoopbackEngine?.stop()
        super.onDestroy()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    internal fun updateDsp(p: DspParameters, persist: Boolean = false) {
        if (p.mode == DspParameters.Mode.TACTILE && !ParameterStore.TACTILE_UI_ENABLED) return
        val sanitized = sanitizeGainConsent(p)
        if (!HapticService.applyParameters(sanitized)) return
        dspParameters = sanitized
        if (persist) prefs.setDspParameters(sanitized)
    }

    internal fun saveDsp() { prefs.setDspParameters(sanitizeGainConsent(dspParameters)) }

    internal fun resetModeDsp() {
        updateDsp(DspParameters.original(dspParameters.gainPercent), persist = true)
    }

    /** One-tap 0916C balanced reference (scenePreset 1) + 256x3 buffer, preserving gain, delayMs, gainStaging & active consent. */
    internal fun applyHifiPreset() {
        if (safetyExiting || gainWarningVisible) return
        val hifi = applyScenePreset(dspParameters, presetIndex = 1)
        updateDsp(hifi, persist = true)
        // Index 4 = 256x3 (16.0 ms ring) over shm-v2.
        if (isK80U && pcmBufferIndex != 4) {
            setPcmBuffer(4)
        }
        xrunWarning = null
        toast("已应用 0916C 均衡参考方案（256×3 缓冲，保留当前增益与同步）")
    }

    internal fun clearPersonalSettings() {
        if (HapticService.isAlive() || testEngine != null || micLoopbackEngine != null) {
            toast("请先停止输出和自检，再清除全部设置")
            return
        }
        prefs.clearPersonalSettings()
        gainPercent = prefs.gainPercent()
        dspParameters = sanitizeGainConsent(prefs.dspParameters())
        HapticService.applyParameters(dspParameters)
        directPcmRoute = prefs.directPcmRoute()
        replayAudio = prefs.replayAudio()
        earpiece = prefs.earpiece()
        themeMode = prefs.themeMode()
        accentPalette = prefs.accentPalette()
        reducedMotion = prefs.reducedMotion()
        uiHapticsEnabled = prefs.uiHaptics()
        pcmBufferIndex = prefs.pcmBufferConfig().index
        pcmBufferStatus = "下次启动使用 ${PcmBufferConfig.at(pcmBufferIndex).label()}"
        xrunWarning = null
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
                .put("native_overwritten_doorbells", s.nativeOverwrittenDoorbells)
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
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val useDarkSurfaces = when (themeMode) {
            1 -> false
            2 -> true
            else -> night == Configuration.UI_MODE_NIGHT_YES
        }
        val barStyle = if (useDarkSurfaces) {
            SystemBarStyle.dark(PlatformColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(PlatformColor.TRANSPARENT, PlatformColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
    }
}
