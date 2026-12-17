package com.s22recorder.pro

import android.content.Context
import android.media.MediaRecorder

enum class SegmentDuration(val label: String, val shortLabel: String, val durationMs: Int) {
    MIN_1("1 Dakika", "1 dk", 1 * 60 * 1000),
    MIN_3("3 Dakika", "3 dk", 3 * 60 * 1000),
    MIN_5("5 Dakika", "5 dk", 5 * 60 * 1000),
    CONTINUOUS("Kesintisiz", "Sürekli", 0)
}

enum class VideoFps(val label: String, val shortLabel: String, val fps: Int) {
    FPS_15("15 FPS", "15", 15),
    FPS_25("25 FPS", "25", 25),
    FPS_30("30 FPS", "30", 30),
    FPS_50("50 FPS", "50", 50),
    FPS_60("60 FPS", "60", 60)
}

enum class VideoCodec(val label: String, val shortLabel: String, val encoder: Int) {
    H264("H.264 (AVC)", "H.264", MediaRecorder.VideoEncoder.H264),
    H265("H.265 (HEVC)", "H.265", MediaRecorder.VideoEncoder.HEVC)
}

enum class OrientationMode(val label: String, val shortLabel: String) {
    AUTO("Otomatik", "Oto"),
    PORTRAIT("Dikey Sabit", "Dikey"),
    LANDSCAPE("Yatay Sabit", "Yatay")
}

enum class VolumeTriggerMode(val label: String, val shortLabel: String, val requiredPresses: Int) {
    OFF("Kapalı", "Kapalı", 0),
    DOUBLE_PRESS("Ses Kısma 2× Basış", "2× Basış", 2),
    TRIPLE_PRESS("Ses Kısma 3× Basış", "3× Basış", 3)
}

enum class MotionSensitivity(val label: String, val threshold: Float) {
    LOW("Düşük", 26f),
    MEDIUM("Orta", 16f),
    HIGH("Yüksek", 9f)
}

enum class AppIconOption(val label: String, val aliasClassName: String) {
    DEFAULT("BloCam (Varsayılan)", "com.s22recorder.pro.LauncherDefault"),
    CALCULATOR("Hesap Makinesi", "com.s22recorder.pro.LauncherCalculator"),
    NOTES("Notlarım", "com.s22recorder.pro.LauncherNotes"),
    WEATHER("Hava Durumu", "com.s22recorder.pro.LauncherWeather"),
    CLOCK("Saat", "com.s22recorder.pro.LauncherClock"),
    MUSIC("Müzik", "com.s22recorder.pro.LauncherMusic"),
    CALENDAR("Takvim", "com.s22recorder.pro.LauncherCalendar"),
    FILES("Dosyalar", "com.s22recorder.pro.LauncherFiles")
}

object RecorderPrefs {
    private const val PREF_NAME = "blocam_prefs"

    private const val KEY_DARK_MODE = "dark_mode"
    private const val KEY_CAMERA_ID = "camera_id"
    private const val KEY_RES_WIDTH = "res_width"
    private const val KEY_RES_HEIGHT = "res_height"
    private const val KEY_SEGMENT = "segment"
    private const val KEY_FPS = "fps"
    private const val KEY_CODEC = "codec"
    private const val KEY_ORIENTATION = "orientation"
    private const val KEY_AUDIO = "audio_enabled"
    private const val KEY_ICON = "app_icon"
    private const val KEY_VOLUME_TRIGGER = "volume_trigger"
    private const val KEY_MOTION_ENABLED = "motion_enabled"
    private const val KEY_MOTION_SENSITIVITY = "motion_sensitivity"
    private const val KEY_SCHED_ENABLED = "sched_enabled"
    private const val KEY_SCHED_START_H = "sched_start_h"
    private const val KEY_SCHED_START_M = "sched_start_m"
    private const val KEY_SCHED_STOP_H = "sched_stop_h"
    private const val KEY_SCHED_STOP_M = "sched_stop_m"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isDarkMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DARK_MODE, true)

    fun setDarkMode(context: Context, dark: Boolean) {
        prefs(context).edit().putBoolean(KEY_DARK_MODE, dark).apply()
    }

    fun getCameraId(context: Context): String? =
        prefs(context).getString(KEY_CAMERA_ID, null)

    fun setCameraId(context: Context, id: String) {
        prefs(context).edit().putString(KEY_CAMERA_ID, id).apply()
    }

    fun getResWidth(context: Context): Int = prefs(context).getInt(KEY_RES_WIDTH, 1920)
    fun getResHeight(context: Context): Int = prefs(context).getInt(KEY_RES_HEIGHT, 1080)

    fun setResolutionSize(context: Context, width: Int, height: Int) {
        prefs(context).edit()
            .putInt(KEY_RES_WIDTH, width)
            .putInt(KEY_RES_HEIGHT, height)
            .apply()
    }

    fun getSegment(context: Context): SegmentDuration =
        SegmentDuration.entries.getOrElse(prefs(context).getInt(KEY_SEGMENT, 2)) { SegmentDuration.MIN_5 }

    fun setSegment(context: Context, value: SegmentDuration) {
        prefs(context).edit().putInt(KEY_SEGMENT, value.ordinal).apply()
    }

    fun getFps(context: Context): VideoFps =
        VideoFps.entries.getOrElse(prefs(context).getInt(KEY_FPS, 2)) { VideoFps.FPS_30 }

    fun setFps(context: Context, value: VideoFps) {
        prefs(context).edit().putInt(KEY_FPS, value.ordinal).apply()
    }

    fun getCodec(context: Context): VideoCodec =
        VideoCodec.entries.getOrElse(prefs(context).getInt(KEY_CODEC, 0)) { VideoCodec.H264 }

    fun setCodec(context: Context, value: VideoCodec) {
        prefs(context).edit().putInt(KEY_CODEC, value.ordinal).apply()
    }

    fun getOrientation(context: Context): OrientationMode =
        OrientationMode.entries.getOrElse(prefs(context).getInt(KEY_ORIENTATION, 0)) { OrientationMode.AUTO }

    fun setOrientation(context: Context, value: OrientationMode) {
        prefs(context).edit().putInt(KEY_ORIENTATION, value.ordinal).apply()
    }

    fun getVolumeTrigger(context: Context): VolumeTriggerMode =
        VolumeTriggerMode.entries.getOrElse(prefs(context).getInt(KEY_VOLUME_TRIGGER, 1)) { VolumeTriggerMode.DOUBLE_PRESS }

    fun setVolumeTrigger(context: Context, value: VolumeTriggerMode) {
        prefs(context).edit().putInt(KEY_VOLUME_TRIGGER, value.ordinal).apply()
    }

    fun isMotionEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MOTION_ENABLED, false)

    fun setMotionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MOTION_ENABLED, enabled).apply()
    }

    fun getMotionSensitivity(context: Context): MotionSensitivity =
        MotionSensitivity.entries.getOrElse(prefs(context).getInt(KEY_MOTION_SENSITIVITY, 1)) { MotionSensitivity.MEDIUM }

    fun setMotionSensitivity(context: Context, value: MotionSensitivity) {
        prefs(context).edit().putInt(KEY_MOTION_SENSITIVITY, value.ordinal).apply()
    }

    fun isAudioEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUDIO, true)

    fun setAudioEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUDIO, enabled).apply()
    }

    fun getAppIcon(context: Context): AppIconOption =
        AppIconOption.entries.getOrElse(prefs(context).getInt(KEY_ICON, 0)) { AppIconOption.DEFAULT }

    fun setAppIcon(context: Context, option: AppIconOption) {
        prefs(context).edit().putInt(KEY_ICON, option.ordinal).apply()
    }

    fun saveSchedule(
        context: Context,
        enabled: Boolean,
        startH: Int,
        startM: Int,
        stopH: Int,
        stopM: Int
    ) {
        prefs(context).edit()
            .putBoolean(KEY_SCHED_ENABLED, enabled)
            .putInt(KEY_SCHED_START_H, startH)
            .putInt(KEY_SCHED_START_M, startM)
            .putInt(KEY_SCHED_STOP_H, stopH)
            .putInt(KEY_SCHED_STOP_M, stopM)
            .apply()
    }

    fun isScheduleEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_SCHED_ENABLED, false)
    fun getStartHour(context: Context): Int = prefs(context).getInt(KEY_SCHED_START_H, 17)
    fun getStartMinute(context: Context): Int = prefs(context).getInt(KEY_SCHED_START_M, 30)
    fun getStopHour(context: Context): Int = prefs(context).getInt(KEY_SCHED_STOP_H, 18)
    fun getStopMinute(context: Context): Int = prefs(context).getInt(KEY_SCHED_STOP_M, 0)

    fun resetCameraDefaults(context: Context) {
        setSegment(context, SegmentDuration.MIN_5)
        setFps(context, VideoFps.FPS_30)
        setCodec(context, VideoCodec.H264)
        setOrientation(context, OrientationMode.AUTO)
        setAudioEnabled(context, true)
        setResolutionSize(context, 1920, 1080)
    }
}
