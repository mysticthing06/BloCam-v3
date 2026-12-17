package com.s22recorder.pro

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

class VolumeKeyAccessibilityService : AccessibilityService() {

    private var pressCount = 0
    private var lastPressTimeMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Yalnızca donanım tuş olayları dinlenir
    }

    override fun onInterrupt() {
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val mode = RecorderPrefs.getVolumeTrigger(this)
        if (mode == VolumeTriggerMode.OFF) {
            return super.onKeyEvent(event)
        }

        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastPressTimeMs <= MULTI_PRESS_WINDOW_MS) {
                pressCount++
            } else {
                pressCount = 1
            }
            lastPressTimeMs = now

            if (pressCount >= mode.requiredPresses) {
                pressCount = 0
                toggleRecordingFromHardwareKey()
                return true
            }
        }
        return super.onKeyEvent(event)
    }

    private fun toggleRecordingFromHardwareKey() {
        if (RecordingService.isRunning) {
            val stopIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_STOP
            }
            startService(stopIntent)
        } else {
            val startIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_START
            }
            ContextCompat.startForegroundService(this, startIntent)
        }
    }

    companion object {
        private const val MULTI_PRESS_WINDOW_MS = 1200L
    }
}
