package com.s22recorder.pro

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

object IconSwitcher {
    fun applyIcon(context: Context, selected: AppIconOption) {
        val pm = context.packageManager
        AppIconOption.entries.forEach { option ->
            val state = if (option == selected) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, option.aliasClassName),
                state,
                PackageManager.DONT_KILL_APP
            )
        }
        RecorderPrefs.setAppIcon(context, selected)
    }
}
