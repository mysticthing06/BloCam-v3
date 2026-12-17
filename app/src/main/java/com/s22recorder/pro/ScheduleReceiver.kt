package com.s22recorder.pro

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_START_RECORDING -> {
                if (!RecorderPrefs.isScheduleEnabled(context)) return

                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BloCam::ScheduleWakeLock")
                wakeLock.acquire(15_000L)

                try {
                    val serviceIntent = Intent(context, RecordingService::class.java).apply {
                        action = RecordingService.ACTION_START
                    }
                    ContextCompat.startForegroundService(context, serviceIntent)
                } catch (e: Exception) {
                    Log.e(TAG, "Zamanlı kayıt başlatılamadı", e)
                    showFallbackNotification(
                        context,
                        "Zamanlı Kayıt Başlatılamadı",
                        "Pil/arka plan kısıtlaması veya eksik izin olabilir. Açmak için dokunun."
                    )
                }

                // Ertesi gün için zamanlı kaydı yeniden planla
                rescheduleFromPrefs(context)
            }

            ACTION_STOP_RECORDING -> {
                if (RecordingService.isRunning) {
                    try {
                        val serviceIntent = Intent(context, RecordingService::class.java).apply {
                            action = RecordingService.ACTION_STOP
                        }
                        context.startService(serviceIntent)
                    } catch (e: Exception) {
                        Log.e(TAG, "Zamanlı kayıt durdurulamadı", e)
                    }
                }
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                if (RecorderPrefs.isScheduleEnabled(context)) {
                    rescheduleFromPrefs(context)
                }
            }
        }
    }

    private fun showFallbackNotification(context: Context, title: String, message: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelId = "blocam_schedule_alerts"
        val channel = NotificationChannel(
            channelId,
            "BloCam Zamanlayıcı Uyarıları",
            NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(channel)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 99, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        manager.notify(2027, notif)
    }

    companion object {
        private const val TAG = "BloCamSchedule"
        const val ACTION_START_RECORDING = "com.s22recorder.pro.ACTION_SCHEDULE_START"
        const val ACTION_STOP_RECORDING = "com.s22recorder.pro.ACTION_SCHEDULE_STOP"
        private const val REQ_START = 1001
        private const val REQ_STOP = 1002

        fun rescheduleFromPrefs(context: Context) {
            if (!RecorderPrefs.isScheduleEnabled(context)) return
            scheduleDailyOrNext(
                context,
                RecorderPrefs.getStartHour(context),
                RecorderPrefs.getStartMinute(context),
                RecorderPrefs.getStopHour(context),
                RecorderPrefs.getStopMinute(context)
            )
        }

        fun scheduleDailyOrNext(
            context: Context,
            startHour: Int,
            startMinute: Int,
            stopHour: Int,
            stopMinute: Int
        ) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val startCal = nextTriggerCalendar(startHour, startMinute)
            val stopCal = nextTriggerCalendar(stopHour, stopMinute)
            if (stopCal.timeInMillis <= startCal.timeInMillis) {
                stopCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            setReliableAlarm(
                context,
                alarmManager,
                startCal.timeInMillis,
                buildPendingIntent(context, ACTION_START_RECORDING, REQ_START)
            )
            setReliableAlarm(
                context,
                alarmManager,
                stopCal.timeInMillis,
                buildPendingIntent(context, ACTION_STOP_RECORDING, REQ_STOP)
            )
        }

        fun cancelSchedule(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.cancel(buildPendingIntent(context, ACTION_START_RECORDING, REQ_START))
            alarmManager.cancel(buildPendingIntent(context, ACTION_STOP_RECORDING, REQ_STOP))
        }

        private fun nextTriggerCalendar(hour: Int, minute: Int): Calendar {
            val now = Calendar.getInstance()
            return Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                // En az 5 saniye ileriye kur ki hemen aynı dakikada kurulursa kaçmasın
                if (timeInMillis <= now.timeInMillis + 5_000L) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
        }

        /**
         * setAlarmClock() Android 12–15, Xiaomi (MIUI/HyperOS) ve Samsung Doze modunda
         * arka plandan Foreground Service başlatma izni sağladığı için en güvenilir yöntemdir.
         */
        private fun setReliableAlarm(
            context: Context,
            alarmManager: AlarmManager,
            triggerAtMillis: Long,
            pi: PendingIntent
        ) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                    return
                }
                val showIntent = Intent(context, MainActivity::class.java)
                val showPi = PendingIntent.getActivity(
                    context,
                    1003,
                    showIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val alarmInfo = AlarmManager.AlarmClockInfo(triggerAtMillis, showPi)
                alarmManager.setAlarmClock(alarmInfo, pi)
            } catch (e: SecurityException) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        }

        private fun buildPendingIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, ScheduleReceiver::class.java).apply {
                this.action = action
                setPackage(context.packageName)
            }
            return PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
