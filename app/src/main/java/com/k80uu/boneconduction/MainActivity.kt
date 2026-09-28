package com.k80uu.boneconduction

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.audiofx.HapticGenerator
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.ArrayList
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START = "auto_start"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.all { it }) {
            continueStart()
        } else {
            toast("需要麦克风和通知权限才能稳定运行")
        }
    }
    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            HapticService.startSystem(this, result.resultCode, result.data)
        } else {
            toast("未授予录屏/系统音频捕获权限")
        }
    }
    private val refreshTask = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 1_000L)
        }
    }
    private val selfTestRefresh = object : Runnable {
        override fun run() {
            val engine = testEngine ?: return
            selfTestStatus = engine.result()
            if (engine.isRunning) {
                handler.postDelayed(this, 100L)
            } else {
                testEngine = null
                selfTestButtonText = "触觉输出自检"
            }
        }
    }

    private lateinit var prefs: Prefs
    private var pendingSource = Prefs.SOURCE_SYSTEM
    private var testEngine: SelfTestEngine? = null

    internal var statusText by mutableStateOf("正在读取状态…")
        private set
    internal var shizukuButtonText by mutableStateOf("检查 Shizuku")
        private set
    internal var selfTestButtonText by mutableStateOf("触觉输出自检")
        private set
    internal var selfTestStatus by mutableStateOf("触觉自检：尚未运行")
        private set
    internal var gainPercent by mutableIntStateOf(120)
        private set
    internal var muteOriginal by mutableStateOf(true)
        private set
    internal var replayAudio by mutableStateOf(false)
        private set
    internal var earpiece by mutableStateOf(false)
        private set
    internal var forceAndroidOgg by mutableStateOf(false)
        private set
    internal var showShizukuMissingDialog by mutableStateOf(false)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        gainPercent = prefs.gainPercent()
        muteOriginal = prefs.muteOriginal()
        replayAudio = prefs.replayAudio()
        earpiece = prefs.earpiece()
        forceAndroidOgg = prefs.forceAndroidOggHaptics()
        enableEdgeToEdge()
        setContent { BoneConductionApp(this) }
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
        prefs.setGainPercent(gainPercent)
        HapticService.reload(this)
    }

    internal fun setMuteOriginal(value: Boolean) {
        muteOriginal = value
        prefs.setMuteOriginal(value)
        HapticService.reload(this)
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

    internal fun setForceAndroidOgg(value: Boolean) {
        forceAndroidOgg = value
        prefs.setForceAndroidOggHaptics(value)
        HapticService.reload(this)
        if (value) {
            toast("实验模式只跳过能力标志，固定按 USAGE_MEDIA 试播且不会修改系统/HAL；请确认机身是否震动")
        }
    }

    internal fun handleShizuku() {
        when {
            ShizukuBridge.hasPermission() -> toast("Shizuku 已授权")
            ShizukuBridge.binderAlive() -> {
                ShizukuBridge.requestPermission()
                toast("请在 Shizuku 授权窗口中允许")
            }
            ShizukuBridge.openManager(this) -> toast("已打开 Shizuku，请启动服务并授权本应用")
            else -> showShizukuMissingDialog = true
        }
    }

    internal fun dismissShizukuDialog() {
        showShizukuMissingDialog = false
    }

    internal fun toggleSelfTest() {
        val engine = testEngine
        if (engine != null && engine.isRunning) {
            engine.stop()
            selfTestStatus = engine.result()
            testEngine = null
            selfTestButtonText = "触觉输出自检"
            return
        }
        val next = SelfTestEngine(this, prefs.gainPercent(), prefs.forceAndroidOggHaptics())
        testEngine = next
        if (next.start()) {
            selfTestButtonText = "停止自检"
            handler.post(selfTestRefresh)
        } else {
            selfTestStatus = next.result()
            toast("触觉自检启动失败")
            testEngine = null
        }
    }

    internal fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    private fun beginStart(source: Int) {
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
        if (permissions.isNotEmpty()) {
            permissionLauncher.launch(permissions.toTypedArray())
            return
        }
        continueStart()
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
        var hapticPlayback = false
        var generator = false
        try {
            hapticPlayback = AudioManager.isHapticPlaybackSupported()
            if (Build.VERSION.SDK_INT >= 31) generator = HapticGenerator.isAvailable()
        } catch (_: Throwable) {
        }
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        val engine = "音频触觉支持=$hapticPlayback" +
            " / OGG 强制试验=" + (if (prefs.forceAndroidOggHaptics()) "开" else "关") +
            " / HapticGenerator=$generator" +
            " / 马达=" + (vibrator?.hasVibrator() == true)
        statusText = (if (HapticService.isRunning()) "运行中\n" else "已停止\n") +
            HapticService.status() + "\n" + engine + "\n" + ShizukuBridge.statusText()
        shizukuButtonText = if (ShizukuBridge.hasPermission()) "Shizuku 已授权" else "配置 Shizuku"
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(refreshTask)
        handler.post(refreshTask)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshTask)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(selfTestRefresh)
        testEngine?.stop()
        super.onDestroy()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun BoneConductionApp(activity: MainActivity) {
    val themeController = remember { ThemeController(ColorSchemeMode.MonetSystem) }
    MiuixTheme(controller = themeController) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                SmallTopAppBar(
                    title = "骨传导音乐",
                    subtitle = "Shizuku 版 · 实时音频触觉",
                )
            },
        ) { scaffoldPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MiuixTheme.colorScheme.background)
                    .padding(scaffoldPadding)
                    .consumeWindowInsets(scaffoldPadding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        text = "系统音频 / 麦克风 → 音频触觉 → 手机马达",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }

                item { SmallTitle(text = "运行状态") }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = activity.statusText,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }

                item { SmallTitle(text = "播放控制") }
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(0.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = activity::startSystemAudio,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(text = "启动系统音频")
                            }
                            Button(
                                onClick = activity::startMicrophone,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(text = "启动麦克风")
                            }
                        }
                        TextButton(
                            text = "停止骨传导",
                            onClick = activity::stopHaptics,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 8.dp),
                        )
                    }
                }

                item { SmallTitle(text = "触觉参数") }
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(0.dp),
                    ) {
                        SliderPreference(
                            value = activity.gainPercent.toFloat(),
                            onValueChange = activity::previewGain,
                            onValueChangeFinished = activity::commitGain,
                            valueRange = 10f..200f,
                            title = "震感强度",
                            summary = "调节振幅波形与音频触觉输出增益",
                            valueText = "${activity.gainPercent}%",
                        )
                        SwitchPreference(
                            checked = activity.muteOriginal,
                            onCheckedChange = activity::setMuteOriginal,
                            title = "用 Shizuku 静音原声",
                            summary = "避免系统声音与捕获回放叠加",
                        )
                        SwitchPreference(
                            checked = activity.replayAudio,
                            onCheckedChange = activity::setReplayAudio,
                            title = "回放捕获到的音频",
                            summary = "开启后可能听到第二个延迟声音",
                        )
                        SwitchPreference(
                            checked = activity.earpiece,
                            onCheckedChange = activity::setEarpiece,
                            title = "从听筒回放",
                        )
                        SwitchPreference(
                            checked = activity.forceAndroidOgg,
                            onCheckedChange = activity::setForceAndroidOgg,
                            title = "强制试播 Android OGG 触觉",
                            summary = "实验功能：忽略系统能力标志，不修改系统或 HAL",
                        )
                    }
                }

                item { SmallTitle(text = "权限与自检") }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            text = activity.shizukuButtonText,
                            onClick = activity::handleShizuku,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            text = activity.selfTestButtonText,
                            onClick = activity::toggleSelfTest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        )
                        StatusCaption(activity.selfTestStatus)
                        TextButton(
                            text = "通知与前台服务设置",
                            onClick = activity::openNotificationSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        )
                    }
                }

                item { SmallTitle(text = "使用说明") }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "• 系统音频模式需要录屏授权，但不会保存屏幕画面。\n" +
                                "• 原生 HapticGenerator 可用时延迟较低；否则使用振幅波形兼容模式。\n" +
                                "• DRM 或禁止录音策略保护的应用可能无法被捕获。\n" +
                                "• Shizuku 静音能力依赖设备音效实现，部分 ROM 可能拒绝处理外部音频会话。\n" +
                                "• OGG 被系统解析或记录不代表马达实际输出，请以机身反馈为准。",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            OverlayDialog(
                show = activity.showShizukuMissingDialog,
                title = "未找到 Shizuku",
                summary = "请先安装并启动 Shizuku。未配置 Shizuku 时，应用仍可运行触觉输出，但无法自动静音系统原声。",
                onDismissRequest = activity::dismissShizukuDialog,
            ) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    TextButton(
                        text = "知道了",
                        onClick = activity::dismissShizukuDialog,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusCaption(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}
