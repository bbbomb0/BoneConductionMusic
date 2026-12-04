package com.k80uu.boneconduction

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Captures the actual release UI while stopped, without SystemUI or synthetic content. */
class ReadmeScreenshotInstrumentation : Instrumentation() {
    private var captureRunning = false
    private var supporterOnly = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        captureRunning = arguments?.getString("capture_running") == "true"
        supporterOnly = arguments?.getString("supporter_only") == "true"
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            check(!HapticService.isRunning()) { "Stop PCM before README capture" }
            val latch = CountDownLatch(1)
            val current = AtomicReference<MainActivity>()
            val app = targetContext.applicationContext as Application
            val callbacks = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(a: Activity) {
                    if (a is MainActivity) { current.set(a); latch.countDown() }
                }
                override fun onActivityCreated(a: Activity, b: Bundle?) {}
                override fun onActivityStarted(a: Activity) {}
                override fun onActivityPaused(a: Activity) {}
                override fun onActivityStopped(a: Activity) {}
                override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
                override fun onActivityDestroyed(a: Activity) {}
            }
            app.registerActivityLifecycleCallbacks(callbacks)
            sendStatus(1, Bundle().apply { putString("state", "READY_FOR_HOST_LAUNCH") })
            check(latch.await(20, TimeUnit.SECONDS)) { "MainActivity resume timeout" }
            app.unregisterActivityLifecycleCallbacks(callbacks)
            val activity = checkNotNull(current.get())
            check(activity.packageManager.getPackageInfo(activity.packageName, 0).versionName == "1.3.5")
            val folder = File(targetContext.getExternalFilesDir(null), "readme-1.3.5").apply { mkdirs() }
            fun nodes(): List<AccessibilityNodeInfo> {
                val all = mutableListOf<AccessibilityNodeInfo>()
                fun visit(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    all.add(node)
                    for (i in 0 until node.childCount) visit(node.getChild(i))
                }
                visit(uiAutomation.rootInActiveWindow)
                return all
            }
            fun tap(label: String): Boolean {
                val node = nodes().firstOrNull { it.text?.toString() == label || it.contentDescription?.toString() == label } ?: return false
                val rect = Rect(); node.getBoundsInScreen(rect)
                val time = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    check(uiAutomation.injectInputEvent(event, true)); event.recycle()
                }
                Thread.sleep(1000)
                return true
            }
            fun capture(name: String) {
                check(HapticService.isRunning() == captureRunning)
                Thread.sleep(700)
                val size = IntArray(2)
                runOnMainSync { size[0] = activity.window.decorView.width; size[1] = activity.window.decorView.height }
                val bitmap = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888)
                val done = CountDownLatch(1)
                var status = -1
                runOnMainSync { PixelCopy.request(activity.window, bitmap, { status = it; done.countDown() }, Handler(Looper.getMainLooper())) }
                check(done.await(5, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS) { "PixelCopy failed $status" }
                File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                bitmap.recycle()
                result.putString(name, "actual_app_window ${size[0]}x${size[1]}")
            }
            Thread.sleep(1600)
            if (supporterOnly) {
                check(tap("关于声动引擎")); capture("about")
                var supporter = nodes().any { it.text?.toString() == "代码贡献者 · 本地主机" }
                repeat(6) {
                    if (!supporter) {
                        nodes().filter { it.isScrollable }.lastOrNull()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        Thread.sleep(700)
                        supporter = nodes().any { it.text?.toString() == "代码贡献者 · 本地主机" }
                    }
                }
                check(supporter) { "Code contributor row missing" }
                capture("contributors")
                var opened = tap("版本记录")
                repeat(6) {
                    if (!opened) {
                        nodes().filter { it.isScrollable }.lastOrNull()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        Thread.sleep(700); opened = tap("版本记录")
                    }
                }
                check(opened)
                check(nodes().any { it.text?.contains("1.3.5 · 2026-12-04") == true }) { "Missing 1.3.5 release history" }
                check(nodes().any { it.text?.contains("1.3.0 · 2026-12-01") == true }) { "Missing 1.3.0 release history" }
                capture("history")
                result.putString("contributor", "Code contributor and PR #2 visible; original attribution retained")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (captureRunning) {
                sendStatus(1, Bundle().apply { putString("state", "WAITING_FOR_REAL_PCM") })
                val deadline = SystemClock.elapsedRealtime() + 240_000
                while (SystemClock.elapsedRealtime() < deadline &&
                    !(activity.serviceRunning && activity.directPcmRoute && activity.inputPeak > 0)) Thread.sleep(300)
                check(activity.serviceRunning && activity.directPcmRoute && activity.inputPeak > 0) { "No real PCM input before deadline" }
                Thread.sleep(1500)
                capture("playback-running")
                result.putString("real_pcm", "running=${activity.serviceRunning} peak=${activity.inputPeak} gain=${activity.gainPercent} buffer=${activity.pcmBufferIndex} source=${activity.activeSource}")
                check(tap("停止输出")) { "Stop button not found" }
                val stopDeadline = SystemClock.elapsedRealtime() + 15_000
                while (HapticService.isRunning() && SystemClock.elapsedRealtime() < stopDeadline) Thread.sleep(200)
                check(!HapticService.isRunning()) { "PCM did not stop" }
                result.putString("audio", "Real captured PCM; normal stop requested after capture")
                result.putString("path", folder.absolutePath)
                finish(Activity.RESULT_OK, result)
                return
            }
            capture("playback")
            check(tap("调校")); capture("tuning")
            check(tap("设置")); capture("settings")
            check(tap("关于声动引擎")); capture("about")
            var opened = tap("版本记录")
            repeat(6) {
                if (!opened) {
                    nodes().filter { it.isScrollable }.lastOrNull()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    Thread.sleep(700); opened = tap("版本记录")
                }
            }
            check(opened) { "Version history entry not visible" }
            check(nodes().any { it.text?.contains("1.3.5 · 2026-12-04") == true }) { "Missing 1.3.5 release history" }
            check(nodes().any { it.text?.contains("1.3.0 · 2026-12-01") == true }) { "Missing 1.3.0 release history" }
            capture("history")
            result.putString("path", folder.absolutePath)
            result.putString("audio", "PCM stayed stopped; settings untouched")
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            result.putString("error", failure.stackTraceToString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
