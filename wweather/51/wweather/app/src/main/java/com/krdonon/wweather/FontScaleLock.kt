package com.krdonon.wweather

import android.content.Context
import android.content.res.Configuration

/**
 * Keeps text size fixed at fontScale = 1.0f regardless of Android Display font size settings,
 * preventing text overflow or layout misalignment across cards and buttons.
 */
object FontScaleLock {
    fun wrap(base: Context): Context {
        val currentConfig = base.resources.configuration
        if (currentConfig.fontScale == 1.0f) return base
        val fixedConfig = Configuration(currentConfig).apply {
            fontScale = 1.0f
        }
        return base.createConfigurationContext(fixedConfig)
    }
}
