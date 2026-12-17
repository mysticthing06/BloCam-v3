package com.s22recorder.pro

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * Kamera görüntüsünü düşük çözünürlükte (320x240) analiz eder.
 * Hareket / görüntü değişimi algıladığında kamerayı serbest bırakıp
 * RecordingService'i 10 dakikalık otomatik kayıt modunda başlatır.
 */
class MotionDetectionService : Service() {

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var previousSample: ByteArray? = null
    private var lastAnalyzedTimeMs = 0L
    private var startedAtMs = 0L
    private var consecutiveHits = 0
    private var isTriggered = false
    private var isStopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!isRunning) {
                    val hasCamera = ContextCompat.checkSelfPermission(
                        this, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasCamera) {
                        sendStatusBroadcast("Hareket algılama için kamera izni gerekli.")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    if (RecordingService.isRunning) {
                        sendStatusBroadcast("Kayıt zaten devam ediyor; hareket algılama beklemede.")
                        stopSelf()
                        return START_NOT_STICKY
                    }

                    startForegroundNotification()
                    acquireWakeLock()
                    startBackgroundThread()
                    isRunning = true
                    isStopping = false
                    isTriggered = false
                    previousSample = null
                    consecutiveHits = 0
                    startedAtMs = SystemClock.elapsedRealtime()
                    sendStatusBroadcast("Hareket algılama aktif — görüntü bekleniyor...")
                    openMotionCamera()
                }
            }
            ACTION_STOP -> {
                stopDetection("Hareket algılama durduruldu.")
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "BloCam Hareket Algılama",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val stopIntent = Intent(this, MotionDetectionService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 10, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 11, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("BloCam Hareket Algılama Aktif")
            .setContentText("Hareket algılanınca 10 dk otomatik kayıt başlar")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Durdur", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BloCam::MotionWakeLock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("BloCamMotionBg").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
        } catch (_: InterruptedException) {
        }
        backgroundThread = null
        backgroundHandler = null
    }

    @SuppressLint("MissingPermission")
    private fun openMotionCamera() {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val savedId = RecorderPrefs.getCameraId(this)
            val available = CameraHelper.getAvailableCameras(this)
            val cameraId = if (savedId != null && available.any { it.id == savedId }) {
                savedId
            } else {
                available.firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_BACK }?.id
                    ?: available.first().id
            }

            // Düşük çözünürlük ile çok düşük pil ve CPU tüketimi
            imageReader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val image = try {
                        reader.acquireLatestImage()
                    } catch (_: Exception) {
                        null
                    } ?: return@setOnImageAvailableListener

                    try {
                        analyzeFrame(image.planes[0].buffer, image.width, image.height, image.planes[0].rowStride)
                    } finally {
                        image.close()
                    }
                }, backgroundHandler)
            }

            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (isStopping) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    startPreviewStream(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                    stopDetection("Kamera bağlantısı kesildi.")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    Log.e(TAG, "Motion camera error: $error")
                    camera.close()
                    cameraDevice = null
                    stopDetection("Hareket algılama kamera hatası (Kod: $error).")
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start motion camera", e)
            stopDetection("Hareket algılama başlatılamadı: ${e.localizedMessage}")
        }
    }

    private fun startPreviewStream(camera: CameraDevice) {
        val surface = imageReader?.surface ?: return
        try {
            val requestBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
            }
            camera.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (isStopping) return
                        captureSession = session
                        try {
                            session.setRepeatingRequest(requestBuilder.build(), null, backgroundHandler)
                        } catch (e: Exception) {
                            Log.e(TAG, "Motion repeating request failed", e)
                            stopDetection("Hareket izleme başlatılamadı.")
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        stopDetection("Hareket algılama oturumu kurulamadı.")
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            stopDetection("Hareket algılama hatası: ${e.localizedMessage}")
        }
    }

    private fun analyzeFrame(yBuffer: java.nio.ByteBuffer, width: Int, height: Int, rowStride: Int) {
        if (isTriggered || isStopping) return
        val now = SystemClock.elapsedRealtime()
        // Saniyede ~3 kare analiz et (pil tasarrufu)
        if (now - lastAnalyzedTimeMs < SAMPLE_INTERVAL_MS) return
        lastAnalyzedTimeMs = now

        val step = 8
        val cols = width / step
        val rows = height / step
        val sample = ByteArray(cols * rows)
        var idx = 0
        for (r in 0 until rows) {
            val rowOffset = r * step * rowStride
            for (c in 0 until cols) {
                val pos = rowOffset + c * step
                if (pos < yBuffer.limit()) {
                    sample[idx++] = yBuffer.get(pos)
                }
            }
        }

        // İlk 2.5 saniye pozlama oturması için ısınma süresi
        if (now - startedAtMs < WARMUP_MS) {
            previousSample = sample
            return
        }

        val prev = previousSample
        previousSample = sample
        if (prev == null || prev.size != sample.size) return

        var totalDiff = 0L
        for (i in sample.indices) {
            val v1 = sample[i].toInt() and 0xFF
            val v2 = prev[i].toInt() and 0xFF
            totalDiff += abs(v1 - v2)
        }
        val avgDiff = totalDiff.toFloat() / sample.size.toFloat()
        val threshold = RecorderPrefs.getMotionSensitivity(this).threshold

        if (avgDiff >= threshold) {
            consecutiveHits++
            if (consecutiveHits >= 2) {
                isTriggered = true
                onMotionTriggered()
            }
        } else {
            consecutiveHits = 0
        }
    }

    private fun onMotionTriggered() {
        Log.i(TAG, "Hareket algılandı! 10 dakikalık kayıt başlatılıyor...")
        sendStatusBroadcast("Hareket algılandı! 10 dakikalık otomatik kayıt başlatılıyor...")

        // Önce kamerayı tamamen serbest bırak
        closeCameraResources()

        // Xiaomi/Android kamera donanımının serbest kalması için kısa bekleme, ardından kaydı başlat
        val starterHandler = Handler(mainLooper)
        starterHandler.postDelayed({
            try {
                val recordIntent = Intent(this, RecordingService::class.java).apply {
                    action = RecordingService.ACTION_START
                    putExtra(RecordingService.EXTRA_AUTO_STOP_MS, AUTO_RECORD_DURATION_MS)
                    putExtra(RecordingService.EXTRA_RESUME_MOTION_AFTER, true)
                }
                ContextCompat.startForegroundService(this, recordIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Otomatik kayıt başlatılamadı", e)
                sendStatusBroadcast("Hareket algılandı fakat kayıt başlatılamadı.")
            }
            stopDetectionSilently()
        }, 450L)
    }

    private fun closeCameraResources() {
        try {
            captureSession?.stopRepeating()
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
    }

    private fun stopDetection(message: String) {
        isStopping = true
        isRunning = false
        closeCameraResources()
        stopBackgroundThread()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        wakeLock = null
        sendStatusBroadcast(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopDetectionSilently() {
        isStopping = true
        isRunning = false
        closeCameraResources()
        stopBackgroundThread()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sendStatusBroadcast(message: String) {
        val intent = Intent(RecordingService.BROADCAST_STATUS).apply {
            putExtra(RecordingService.EXTRA_IS_RECORDING, RecordingService.isRunning)
            putExtra(RecordingService.EXTRA_STATUS_MESSAGE, message)
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }

    override fun onDestroy() {
        if (isRunning) stopDetectionSilently()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BloCamMotion"
        private const val CHANNEL_ID = "blocam_motion_channel"
        private const val NOTIFICATION_ID = 2028
        private const val SAMPLE_INTERVAL_MS = 350L
        private const val WARMUP_MS = 2500L
        const val AUTO_RECORD_DURATION_MS = 10 * 60 * 1000L // 10 Dakika

        const val ACTION_START = "com.s22recorder.pro.MOTION_START"
        const val ACTION_STOP = "com.s22recorder.pro.MOTION_STOP"

        @Volatile
        var isRunning: Boolean = false
    }
}
