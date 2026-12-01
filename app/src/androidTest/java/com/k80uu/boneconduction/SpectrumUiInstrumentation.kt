package com.k80uu.boneconduction

import android.app.Instrumentation
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Test APK only. The target's PCM service MUST be stopped. No audio/haptic APIs are used. */
class SpectrumUiInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = Bundle()
        try {
            check(!HapticService.isRunning()) { "Stop real PCM before synthetic UI tests" }
            // The recorded device did not resume an in-process launch while
            // instrumented. The host runner waits for READY_FOR_HOST_LAUNCH and
            // launches this Activity with adb; no production startup code changes.
            val resumed = CountDownLatch(1)
            val current = AtomicReference<MainActivity>()
            val app = targetContext.applicationContext as Application
            val callbacks = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    if (activity is MainActivity) { current.set(activity); resumed.countDown() }
                }
                override fun onActivityCreated(a: Activity, b: Bundle?) {}
                override fun onActivityStarted(a: Activity) {}
                override fun onActivityPaused(a: Activity) {}
                override fun onActivityStopped(a: Activity) {}
                override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
                override fun onActivityDestroyed(a: Activity) {}
            }
            app.registerActivityLifecycleCallbacks(callbacks)
            android.util.Log.i("SpectrumUiTest", "READY_FOR_HOST_LAUNCH")
            sendStatus(1, Bundle().apply { putString("state", "READY_FOR_HOST_LAUNCH") })
            check(resumed.await(15, TimeUnit.SECONDS)) { "MainActivity resume timeout" }
            app.unregisterActivityLifecycleCallbacks(callbacks)
            val activity = checkNotNull(current.get())
            val folder = File(targetContext.getExternalFilesDir(null), "spectrum-ui").apply { mkdirs() }
            data class Case(val name: String, val theme: ColorSchemeMode, val scale: Float,
                val rtl: Boolean = false, val reduced: Boolean = false, val hz: Int = 1000,
                val running: Boolean = true, val pcm: Boolean = true, val source: Int = Prefs.SOURCE_SYSTEM,
                val width: Int = 320)
            val cases = listOf(
                Case("light-100hz", ColorSchemeMode.Light, 1f, hz = 100),
                Case("dark-8khz", ColorSchemeMode.Dark, 1f, hz = 8000),
                Case("monet-large-rtl", ColorSchemeMode.MonetLight, 1.5f, rtl = true),
                Case("dark-reduced", ColorSchemeMode.Dark, 1.5f, reduced = true, hz = 250),
                Case("microphone-1khz", ColorSchemeMode.Dark, 1f, source = Prefs.SOURCE_MIC),
                Case("compatible-no-pcm", ColorSchemeMode.Light, 1f, pcm = false, hz = 0),
                Case("silence", ColorSchemeMode.Light, 1f, hz = 0),
                Case("stopped", ColorSchemeMode.Dark, 1f, running = false),
                Case("narrow-240dp", ColorSchemeMode.Light, 1.5f, width = 240),
            )
            for (case in cases) {
                android.util.Log.i("SpectrumUiTest", "CASE_BEGIN ${case.name}")
                val parentCompositions = AtomicInteger()
                val tap = if (case.running && case.pcm) RealtimeSpectrum().also { it.start() } else null
                val feeding = AtomicBoolean(true)
                val producer = Thread({
                    var frame = 0L
                    while (feeding.get()) {
                        val pcm = ByteArray(1024)
                        for (i in 0 until 512) {
                            val sample = if (case.hz == 0) 0 else (4096 * kotlin.math.sin(2 * Math.PI * case.hz * (frame + i) / 48000)).toInt()
                            pcm[2 * i] = sample.toByte(); pcm[2 * i + 1] = (sample shr 8).toByte()
                        }
                        tap?.offer(pcm); frame += 512; Thread.sleep(10)
                    }
                }, "synthetic-ui-fixture")
                runOnMainSync {
                    activity.setContent {
                        SideEffect { parentCompositions.incrementAndGet() }
                        val density = LocalDensity.current.density
                        MiuixTheme(controller = ThemeController(case.theme)) {
                            CompositionLocalProvider(
                                LocalDensity provides Density(density, case.scale),
                                LocalLayoutDirection provides if (case.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Card(Modifier.widthIn(max = case.width.dp).padding(12.dp)) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Text("合成信号 UI 验证 · ${case.name}")
                                            DigitalSpectrumView(case.running, case.pcm, case.source, case.reduced)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                RealtimeSpectrum.foreground(true); producer.start()
                Thread.sleep(1600)
                check(parentCompositions.get() <= 3) { "Unexpected parent recomposition: ${parentCompositions.get()}" }
                val semantics = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    if (node.contentDescription?.toString()?.contains("数字频谱，低频在左") == true)
                        semantics.add(node.stateDescription?.toString().orEmpty())
                    for (i in 0 until node.childCount) collect(node.getChild(i))
                }
                collect(uiAutomation.rootInActiveWindow)
                val expected = when {
                    !case.running -> "已停止"
                    !case.pcm -> "当前输出路径未提供 PCM 数字频谱"
                    case.hz == 0 -> "数字静音"
                    else -> "低频"
                }
                check(semantics.any { it.contains(expected) }) { "Missing accessibility state $expected: $semantics" }
                val image = checkNotNull(uiAutomation.takeScreenshot())
                File(folder, "${case.name}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle(); feeding.set(false); producer.join(500); tap?.close()
                result.putString(case.name, "SCREENSHOT_SAVED parent_compositions=${parentCompositions.get()} semantics=$semantics")
            }
            result.putString("path", folder.absolutePath)
            runOnMainSync { activity.finish() }
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            result.putString("error", failure.stackTraceToString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
