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

private data class AccentPalette(val name: String, val seed: Color)

private val accentPalettes = listOf(
    AccentPalette("澎湃蓝", Color(0xFF3482FF)),
    AccentPalette("共振青", Color(0xFF168B8B)),
    AccentPalette("星轨靛", Color(0xFF6554C0)),
)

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
    private var pendingSource = Prefs.SOURCE_SYSTEM
    private var testEngine: PcmSelfTestEngine? = null
    private var micLoopbackEngine: MicLoopbackTestEngine? = null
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
    internal var voiceClarity by mutableStateOf(false)
        private set
    internal var musicMode by mutableIntStateOf(PcmLeveler.RAW)
        private set
    internal var gainPercent by mutableIntStateOf(100)
        private set
    internal var replayAudio by mutableStateOf(false)
        private set
    internal var earpiece by mutableStateOf(false)
        private set
    internal var themeMode by mutableIntStateOf(0)
        private set
    internal var accentPalette by mutableIntStateOf(0)
        private set
    internal var selfTestButtonText by mutableStateOf("低电平单音自检")
        private set
    internal var selfTestStatus by mutableStateOf("通过 0916C PCM 输出低电平 2.5 kHz 测试音；不会使用 VibrationEffect")
        private set
    internal var micTestButtonText by mutableStateOf("麦克风 → 0916C 联测音")
        private set
    internal var micTestStatus by mutableStateOf("会短暂播放低音量 2.5 kHz 检查音，经麦克风送入马达；请先停止实时引擎。")
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        gainPercent = prefs.gainPercent()
        directPcmRoute = prefs.directPcmRoute()
        voiceClarity = prefs.voiceClarity()
        musicMode = prefs.musicMode()
        replayAudio = prefs.replayAudio()
        earpiece = prefs.earpiece()
        themeMode = prefs.themeMode()
        accentPalette = prefs.accentPalette()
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
    internal fun stopHaptics() = HapticService.stop(this)

    internal fun previewGain(value: Float) {
        gainPercent = value.roundToInt().coerceIn(10, 200)
    }

    internal fun commitGain() {
        if (safetyExiting || gainWarningVisible) return
        if (requireHighGainConsent(GainAction.Commit, force = true)) return
        prefs.setGainPercent(gainPercent)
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

    internal fun toggleVoiceClarity(value: Boolean) {
        prefs.setVoiceClarity(value)
        voiceClarity = value
    }

    internal fun selectMusicMode(value: Int) {
        prefs.setMusicMode(value)
        musicMode = value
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
        val micUsesPcm = isK80U && serviceRunning && activeSource == Prefs.SOURCE_MIC
        val outputPath = if (isK80U && (directPcmRoute || micUsesPcm)) "输出：0916C PCM 直通" else "输出：Android 兼容触觉"
        statusText = HapticService.status() + "\n" + outputPath
    }

    override fun onResume() {
        super.onResume()
        updateSystemBarAppearance()
        handler.removeCallbacks(refreshTask)
        handler.post(refreshTask)
    }

    override fun onPause() {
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

@Composable
private fun BoneConductionApp(activity: MainActivity) {
    val palette = accentPalettes[activity.accentPalette.coerceIn(0, accentPalettes.lastIndex)]
    val nativePalette = activity.accentPalette == 0
    val colorMode = when (activity.themeMode) {
        1 -> if (nativePalette) ColorSchemeMode.Light else ColorSchemeMode.MonetLight
        2 -> if (nativePalette) ColorSchemeMode.Dark else ColorSchemeMode.MonetDark
        else -> if (nativePalette) ColorSchemeMode.System else ColorSchemeMode.MonetSystem
    }
    val themeController = remember(colorMode, palette.seed) {
        ThemeController(colorMode, keyColor = palette.seed)
    }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = MiuixScrollBehavior()

    MiuixTheme(controller = themeController) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MiuixTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    title = "声动引擎",
                    largeTitle = "声动引擎",
                    scrollBehavior = scrollBehavior,
                    subtitle = if (activity.isK80U) "K80 Ultra · 0916C 实时 PCM" else "实时音频 · 触觉反馈",
                    actions = {
                        IconButton(onClick = { showAbout = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_about),
                                contentDescription = "关于声动引擎",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    },
                )
            },
        ) { scaffoldPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MiuixTheme.colorScheme.surface)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .consumeWindowInsets(scaffoldPadding),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = scaffoldPadding.calculateTopPadding() + 8.dp,
                    bottom = scaffoldPadding.calculateBottomPadding() + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    HeroCard(activity)
                }

                item { SmallTitle(text = "实时输入") }
                item {
                    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "选择声音来源",
                                style = MiuixTheme.textStyles.title4,
                                color = MiuixTheme.colorScheme.onSurfaceContainer,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = activity::startSystemAudio,
                                    modifier = Modifier.weight(1f),
                                ) { Text("系统音频") }
                                Button(
                                    onClick = activity::startMicrophone,
                                    modifier = Modifier.weight(1f),
                                ) { Text("麦克风") }
                            }
                            Text(
                                text = if (activity.serviceRunning) {
                                    "${if (activity.activeSource == Prefs.SOURCE_SYSTEM) "系统音频" else "麦克风"}正在送往马达"
                                } else {
                                    "系统音频需授权屏幕 / 音频捕获；麦克风需录音权限。"
                                },
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            if (activity.serviceRunning) {
                                TextButton(
                                    text = "停止输出",
                                    onClick = activity::stopHaptics,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                item { SmallTitle(text = "马达输出") }
                item {
                    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                        if (activity.isK80U) {
                            SwitchPreference(
                                checked = activity.directPcmRoute,
                                onCheckedChange = activity::setDirectPcmRoute,
                                title = "0916C 原始 PCM 直通",
                                summary = "系统音频可切换通路；K80U 麦克风始终直送 CS40L26 PCM。启动失败会明确报错，不会自动切回波形。",
                            )
                            SwitchPreference(
                                checked = activity.voiceClarity,
                                onCheckedChange = activity::toggleVoiceClarity,
                                title = "人声清晰对比",
                                summary = "只对实时 PCM 直通生效。开启减弱低频，关闭取消滤波，可在播放时切换。",
                            )
                            if (activity.directPcmRoute) {
                                OverlayDropdownPreference(
                                    title = "系统音频动态",
                                    items = listOf("原声", "只限峰，不增响", "柔和增响"),
                                    selectedIndex = activity.musicMode,
                                    onSelectedIndexChange = activity::selectMusicMode,
                                )
                            }
                        } else {
                            Text(
                                text = "此设备未匹配 K80U / dali。0916C PCM 直通不会启用。",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }

                item { SmallTitle(text = "强度") }
                item {
                    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                        SliderPreference(
                            value = activity.gainPercent.toFloat(),
                            onValueChange = activity::previewGain,
                            onValueChangeFinished = activity::commitGain,
                            valueRange = 10f..200f,
                            title = "PCM 增益",
                            summary = if (activity.isK80U && activity.directPcmRoute) {
                                "写入马达前硬限幅至 ±8192 / 32767；建议先从低值开始。"
                            } else {
                                "兼容触觉输出增益。"
                            },
                            valueText = "${activity.gainPercent}%",
                        )
                    }
                }

                item { SmallTitle(text = "调校与外观") }
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().animateContentSize(folmeSpring(damping = 0.94f, response = 0.34f)),
                        insideMargin = PaddingValues(0.dp),
                    ) {
                        ArrowPreference(
                            title = if (advancedExpanded) "收起高级设置" else "展开高级设置",
                            summary = "外观、回放与引擎自检",
                            onClick = { advancedExpanded = !advancedExpanded },
                        )
                        AnimatedVisibility(
                            visible = advancedExpanded,
                            enter = expandVertically(folmeSpring(damping = 0.94f, response = 0.34f)) + fadeIn(folmeSpring(damping = 1f, response = 0.2f)),
                            exit = shrinkVertically(folmeSpring(damping = 0.96f, response = 0.26f)) + fadeOut(folmeSpring(damping = 1f, response = 0.16f)),
                        ) {
                            Column {
                                if (!activity.directPcmRoute) {
                                    SwitchPreference(
                                        checked = activity.replayAudio,
                                        onCheckedChange = activity::setReplayAudio,
                                        title = "回放捕获音频",
                                        summary = "开启后可能听到延迟的第二路声音。",
                                    )
                                    SwitchPreference(
                                        checked = activity.earpiece,
                                        onCheckedChange = activity::setEarpiece,
                                        title = "从听筒回放",
                                        summary = "仅影响兼容回放通路。",
                                    )
                                } else {
                                    BasicComponent(
                                        title = "PCM 路径",
                                        summary = "0916C 直通不经过扬声器回放控制。媒体音量设为 0 时，已验证的 PCM 路径仍可驱动马达；源应用必须允许系统捕获。",
                                    )
                                }

                                OverlayDropdownPreference(
                                    title = "外观模式",
                                    items = listOf("跟随系统", "浅色", "深色"),
                                    selectedIndex = activity.themeMode,
                                    onSelectedIndexChange = activity::setThemeMode,
                                )
                                OverlayDropdownPreference(
                                    title = "强调色",
                                    items = accentPalettes.map { it.name },
                                    selectedIndex = activity.accentPalette,
                                    onSelectedIndexChange = activity::setAccentPalette,
                                )

                                if (activity.isK80U && activity.directPcmRoute) {
                                    ArrowPreference(
                                        title = activity.selfTestButtonText,
                                        summary = activity.selfTestStatus,
                                        onClick = activity::toggleSelfTest,
                                    )
                                    ArrowPreference(
                                        title = activity.micTestButtonText,
                                        summary = activity.micTestStatus,
                                        onClick = activity::toggleMicLoopbackTest,
                                    )
                                }
                                ArrowPreference(
                                    title = "通知与后台运行设置",
                                    onClick = activity::openNotificationSettings,
                                )
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = if (activity.isK80U) {
                            "KernelSU 仅在启动 0916C 直通时按需授权。系统不会自动静音扬声器，媒体音量可由你手动调节。"
                        } else {
                            "系统音频受 DRM / 源应用录音策略限制。通用兼容触觉不等同于原始歌曲 PCM。"
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            AboutBottomSheet(
                show = showAbout,
                onDismissRequest = { showAbout = false },
            )
            GainSafetyDialog(activity)
        }
    }
}

@Composable
private fun HeroCard(activity: MainActivity) {
    val peak = activity.inputPeak.coerceIn(0, 32767)
    val level = (peak / 8192f).coerceIn(0f, 1f)
    val statusLabel = when {
        activity.serviceRunning -> "正在输出"
        activity.statusText.contains("失败") || activity.statusText.contains("错误") -> "需要处理"
        else -> "已就绪"
    }
    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (activity.isK80U) "0916C · CS40L26" else "实时触觉引擎",
                        style = MiuixTheme.textStyles.title3,
                        color = MiuixTheme.colorScheme.onSurfaceContainer,
                    )
                    Text(
                        text = if (activity.isK80U) "REDMI K80 Ultra · PCM 音频直达" else "系统音频 / 麦克风输入",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MiuixTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = statusLabel,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Text(
                text = "让声音直接驱动马达，而不是把歌曲压成振动波形。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = activity.statusText,
                style = MiuixTheme.textStyles.footnote1,
                color = if (statusLabel == "需要处理") MiuixTheme.colorScheme.error
                else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("输入电平", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Text("$peak / 32767", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(MiuixTheme.colorScheme.secondaryContainer),
            ) {
                if (level > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(level)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}
