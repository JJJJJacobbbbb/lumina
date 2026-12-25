package com.genui.learn.feature.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.annotation.RequiresApi

/**
 * Minimal, privacy-preserving AccessibilityService used exclusively for one-tap, zero-dialog
 * screen capture on Android 11+ (API 30+).
 * Subscribes to zero accessibility events and inspects no window content.
 */
class LuminaScreenshotAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: this service only provides on-demand screenshot capture.
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: LuminaScreenshotAccessibilityService? = null

        fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        fun isRunning(): Boolean = instance != null

        fun openAccessibilitySettings(context: Context) {
            Toast.makeText(
                context.applicationContext,
                "请在「已安装的服务」中开启「Lumina 截屏助手」",
                Toast.LENGTH_LONG,
            ).show()
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }

        @RequiresApi(Build.VERSION_CODES.R)
        fun captureScreen(onResult: (Bitmap?) -> Unit) {
            val svc = instance
            if (svc == null) {
                onResult(null)
                return
            }
            try {
                svc.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    svc.mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val buffer = screenshot.hardwareBuffer
                            val soft = try {
                                val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                                hw?.recycle()
                                copy
                            } catch (_: Throwable) {
                                null
                            } finally {
                                runCatching { buffer.close() }
                            }
                            onResult(soft)
                        }

                        override fun onFailure(errorCode: Int) {
                            onResult(null)
                        }
                    },
                )
            } catch (_: Throwable) {
                onResult(null)
            }
        }
    }
}
