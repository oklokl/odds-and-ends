package com.krdonon.microphone

import android.app.Application
import com.krdonon.microphone.utils.AutoCacheCleanupManager
import com.krdonon.microphone.utils.BatteryProtectionPolicy

class MicrophoneApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AutoCacheCleanupManager.init(this)
        BatteryProtectionPolicy.loadPersistedNotice(this)
    }
}
