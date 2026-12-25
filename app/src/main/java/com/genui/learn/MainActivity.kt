package com.genui.learn

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.genui.learn.core.design.LuminaTheme
import com.genui.learn.core.design.ThemeMode
import com.genui.learn.feature.chat.MainChatScreen
import com.genui.learn.feature.overlay.FloatingChatService
import com.genui.learn.feature.overlay.LuminaScreenshotAccessibilityService

class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        openBatteryOptimizationPromptIfNeeded()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val coordinator = (application as LuminaApplication).coordinator

        setContent {
            val settings by coordinator.settings.collectAsStateWithLifecycle()
            val themeMode = when (settings.themeMode) {
                "DARK" -> ThemeMode.DARK
                "LIGHT" -> ThemeMode.LIGHT
                else -> ThemeMode.SYSTEM
            }
            val isDark = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
            }

            LuminaTheme(themeMode = themeMode, fontScale = settings.fontScale) {
                MainChatScreen(
                    coordinator = coordinator,
                    onToggleFloatingWindow = { enable ->
                        if (enable) startFloatingService(FloatingChatService.ACTION_START)
                        else stopService(Intent(this, FloatingChatService::class.java))
                    },
                    onRequestRegionCapture = {
                        startFloatingService(FloatingChatService.ACTION_CAPTURE_REGION)
                    },
                    isAccessibilityCaptureEnabled = {
                        LuminaScreenshotAccessibilityService.isRunning()
                    },
                    onOpenAccessibilitySettings = {
                        LuminaScreenshotAccessibilityService.openAccessibilitySettings(this)
                    },
                    isBackgroundKeepAliveReady = {
                        isBackgroundKeepAliveReady()
                    },
                    onRequestBackgroundKeepAlive = {
                        requestBackgroundKeepAlive()
                    },
                )
            }
        }
    }

    private fun startFloatingService(action: String) {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            startActivity(intent)
            return
        }
        startForegroundService(Intent(this, FloatingChatService::class.java).apply {
            this.action = action
        })
    }

    private fun isNotificationGranted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun isBackgroundKeepAliveReady(): Boolean =
        isNotificationGranted() && isIgnoringBatteryOptimizations()

    private fun requestBackgroundKeepAlive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isNotificationGranted()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!isIgnoringBatteryOptimizations()) {
            openBatteryOptimizationPromptIfNeeded()
            return
        }
        // Both notification and AOSP Doze exemption are granted: open App Info so the user
        // can also enable OEM-specific background battery / network unrestricted policy.
        openAppDetailsSettings()
    }

    private fun openBatteryOptimizationPromptIfNeeded() {
        if (isIgnoringBatteryOptimizations()) return
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(direct) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }
    }
}
