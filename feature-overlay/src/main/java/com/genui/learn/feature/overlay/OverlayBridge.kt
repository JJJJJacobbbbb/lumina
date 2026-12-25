package com.genui.learn.feature.overlay

import com.genui.learn.feature.chat.ChatCoordinator

object OverlayBridge {
    @Volatile
    var coordinator: ChatCoordinator? = null

    @Volatile
    var mainActivityClass: Class<*>? = null
}
