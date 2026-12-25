package com.genui.learn

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.genui.learn.core.data.*
import com.genui.learn.core.design.initMathEngine
import com.genui.learn.feature.chat.ChatCoordinator
import com.genui.learn.feature.overlay.OverlayBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LuminaApplication : Application() {
    lateinit var coordinator: ChatCoordinator
        private set

    private val _isAppInForeground = MutableStateFlow(true)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private var startedActivityCount = 0

    override fun onCreate() {
        super.onCreate()
        initMathEngine(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) {
                startedActivityCount++
                _isAppInForeground.value = true
            }
            override fun onActivityResumed(activity: Activity) {
                _isAppInForeground.value = true
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0) {
                    _isAppInForeground.value = false
                }
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })

        val db = AppDatabase.create(this)
        val keyStore = SecureKeyStore(this)
        val attachmentStore = AttachmentStore(this, db.attachmentDao())
        // Unconditionally purge any leftover Temporary Chat ephemeral attachments on cold start
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { attachmentStore.clearEphemeralAttachments() }
        }
        val prefs = AppPreferences(this)
        val repo = ChatRepository(db, keyStore, attachmentStore, prefs)
        coordinator = ChatCoordinator(
            repository = repo,
            onGenerationActiveChanged = { active ->
                GenerationKeepAliveService.sync(this, active)
            },
            isAppInForeground = isAppInForeground,
        )

        OverlayBridge.coordinator = coordinator
        OverlayBridge.mainActivityClass = MainActivity::class.java
    }
}
