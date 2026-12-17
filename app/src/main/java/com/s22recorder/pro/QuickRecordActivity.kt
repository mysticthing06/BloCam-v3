package com.s22recorder.pro

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * APK kurulduğunda ana ekranda/uygulama çekmecesinde ayrı bir kısayol ikonu ("Hızlı Kayıt")
 * olarak görünür. Tek tıkla uygulamayı açmadan arka plan video kaydını başlatır veya durdurur.
 */
class QuickRecordActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasCamera = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCamera) {
            Toast.makeText(
                this,
                "BloCam: Önce uygulama içinden kamera izni verin.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }

        if (RecordingService.isRunning) {
            val stopIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_STOP
            }
            startService(stopIntent)
            Toast.makeText(this, "BloCam: Kayıt durduruldu", Toast.LENGTH_SHORT).show()
        } else {
            // Hareket algılama açıksa kamerayı serbest bırakmak için önce durdur
            if (MotionDetectionService.isRunning) {
                startService(Intent(this, MotionDetectionService::class.java).apply {
                    action = MotionDetectionService.ACTION_STOP
                })
            }
            val startIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_START
            }
            ContextCompat.startForegroundService(this, startIntent)
            Toast.makeText(this, "BloCam: Hızlı kayıt başlatıldı", Toast.LENGTH_SHORT).show()
        }

        finish()
    }
}
