package com.s22recorder.pro

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class RecordingService : Service() {

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null
    private var currentPfd: ParcelFileDescriptor? = null
    private var currentUri: Uri? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var segmentIndex = 1
    private var isStopping = false
    private var activeCameraId: String = "0"
    private var activeSensorOrientation: Int = 90
    private var activeLensFacing: Int = CameraCharacteristics.LENS_FACING_BACK
    private lateinit var chosenSize: Size
    private var chosenFpsRange: Range<Int> = Range(30, 30)
    private var audioActiveForSession: Boolean = false
    private var resumeMotionAfter: Boolean = false
    private val mainHandler = Handler(android.os.Looper.getMainLooper())
    private val autoStopRunnable = Runnable {
        if (isRunning && !isStopping) {
            stopAllRecording("10 dakikalık otomatik hareket kaydı tamamlandı.")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!isRunning) {
                    val hasCameraPerm = ContextCompat.checkSelfPermission(
                        this, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasCameraPerm) {
                        sendStatusBroadcast(false, "Kamera izni eksik! Lütfen uygulamadan izin verin.")
                        stopSelf()
                        return START_NOT_STICKY
                    }

                    val wantsAudio = RecorderPrefs.isAudioEnabled(this)
                    val hasAudioPerm = ContextCompat.checkSelfPermission(
                        this, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    audioActiveForSession = wantsAudio && hasAudioPerm

                    try {
                        startForegroundNotification()
                    } catch (e: Exception) {
                        Log.e(TAG, "Foreground service start failed", e)
                        sendStatusBroadcast(false, "Arka plan servisi başlatılamadı: ${e.localizedMessage}")
                        stopSelf()
                        return START_NOT_STICKY
                    }

                    acquireWakeLock()
                    startBackgroundThread()
                    isRunning = true
                    isStopping = false
                    segmentIndex = 1
                    val autoStopMs = intent.getLongExtra(EXTRA_AUTO_STOP_MS, 0L)
                    resumeMotionAfter = intent.getBooleanExtra(EXTRA_RESUME_MOTION_AFTER, false)
                    mainHandler.removeCallbacks(autoStopRunnable)
                    if (autoStopMs > 0L) {
                        mainHandler.postDelayed(autoStopRunnable, autoStopMs)
                    }
                    sendStatusBroadcast(true, if (autoStopMs > 0L) "Hareket kaydı başlatılıyor (10 dk)..." else "Kayıt başlatılıyor...")
                    openCameraAndStartRecording()
                }
            }
            ACTION_STOP -> {
                stopAllRecording()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "BloCam Arka Plan Kaydı",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val stopIntent = Intent(this, RecordingService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("BloCam Kaydı Aktif")
            .setContentText("Bölüm #$segmentIndex kaydediliyor (Ekran kapalıyken devam eder)")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Durdur", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceType = if (audioActiveForSession) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            startForeground(NOTIFICATION_ID, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotificationText(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val stopIntent = Intent(this, RecordingService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("BloCam Kaydı Aktif")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Durdur", stopPending)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BloCam::RecordingWakeLock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("BloCamRecorderBg").also { it.start() }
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
    private fun openCameraAndStartRecording() {
        val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val savedId = RecorderPrefs.getCameraId(this)
            val available = CameraHelper.getAvailableCameras(this)
            activeCameraId = if (savedId != null && available.any { it.id == savedId }) {
                savedId
            } else {
                available.firstOrNull { it.facing == CameraCharacteristics.LENS_FACING_BACK }?.id
                    ?: available.first().id
            }

            val chars = cameraManager.getCameraCharacteristics(activeCameraId)
            activeSensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            activeLensFacing = chars.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: throw IllegalStateException("Kamera yapılandırma haritası alınamadı")
            val supportedSizes = map.getOutputSizes(MediaRecorder::class.java)
                ?: throw IllegalStateException("Desteklenen video boyutu bulunamadı")

            val targetW = RecorderPrefs.getResWidth(this)
            val targetH = RecorderPrefs.getResHeight(this)
            chosenSize = CameraHelper.selectSafeSize(supportedSizes, targetW, targetH)
            chosenFpsRange = selectBestFpsRange(chars, RecorderPrefs.getFps(this).fps)

            cameraManager.openCamera(activeCameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    startNewRecordingSession()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                    stopAllRecording("Kamera bağlantısı kesildi.")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    Log.e(TAG, "Camera error: $error")
                    camera.close()
                    cameraDevice = null
                    stopAllRecording("Kamera hatası oluştu (Kod: $error).")
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open camera", e)
            stopAllRecording("Kamera açılamadı: ${e.localizedMessage}")
        }
    }

    private fun startNewRecordingSession() {
        if (isStopping || cameraDevice == null) return
        try {
            releaseRecorderOnly()
            val recorder = createMediaRecorder()
            mediaRecorder = recorder

            val surface: Surface = recorder.surface
            val captureBuilder = cameraDevice!!.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chosenFpsRange)
            }

            cameraDevice!!.createCaptureSession(
                listOf(surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (isStopping) return
                        captureSession = session
                        try {
                            session.setRepeatingRequest(captureBuilder.build(), null, backgroundHandler)
                            recorder.start()
                            val fpsLabel = chosenFpsRange.upper
                            val msg = "Bölüm #$segmentIndex • ${chosenSize.width}×${chosenSize.height} @ ${fpsLabel}fps"
                            updateNotificationText(msg)
                            sendStatusBroadcast(true, msg)
                        } catch (e: Exception) {
                            Log.e(TAG, "Start recording failed", e)
                            stopAllRecording("Kayıt başlatılamadı: ${e.localizedMessage}")
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        Log.e(TAG, "Session configuration failed")
                        stopAllRecording("Kamera oturumu yapılandırılamadı. Farklı bir çözünürlük/FPS deneyin.")
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error setting up recording session", e)
            stopAllRecording("Kayıt oturumu hatası: ${e.localizedMessage}")
        }
    }

    private fun createMediaRecorder(): MediaRecorder {
        val codecPref = RecorderPrefs.getCodec(this)
        val segmentPref = RecorderPrefs.getSegment(this)
        val bitrate = CameraHelper.estimateBitrate(chosenSize.width, chosenSize.height)

        val pfdAndUri = createVideoMediaStoreFile(segmentIndex)
        currentUri = pfdAndUri.first
        currentPfd = pfdAndUri.second

        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        return recorder.apply {
            if (audioActiveForSession) {
                setAudioSource(MediaRecorder.AudioSource.MIC)
            }
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(currentPfd!!.fileDescriptor)
            setVideoEncodingBitRate(bitrate)
            setVideoFrameRate(chosenFpsRange.upper)
            // Xiaomi ve tüm Android cihazlarda en-boy oranının bozulmaması için sensör uyumlu exact Size
            setVideoSize(chosenSize.width, chosenSize.height)
            setVideoEncoder(codecPref.encoder)
            if (audioActiveForSession) {
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000)
                setAudioSamplingRate(44_100)
            }
            setOrientationHint(computeOrientationHint())

            if (segmentPref.durationMs > 0) {
                setMaxDuration(segmentPref.durationMs)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED && !isStopping) {
                        rotateToNextSegment()
                    }
                }
            }
            prepare()
        }
    }

    private fun rotateToNextSegment() {
        backgroundHandler?.post {
            if (isStopping) return@post
            try {
                captureSession?.stopRepeating()
                captureSession?.close()
                captureSession = null
            } catch (_: Exception) {
            }
            releaseRecorderOnly()
            segmentIndex++
            startNewRecordingSession()
        }
    }

    private fun createVideoMediaStoreFile(partNumber: Int): Pair<Uri, ParcelFileDescriptor> {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val filename = "BLOCAM_${timestamp}_P${partNumber}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, filename)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/BloCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore video URI oluşturulamadı")
        val pfd = contentResolver.openFileDescriptor(uri, "w")
            ?: throw IllegalStateException("Dosya tanımlayıcı açılamadı")
        return Pair(uri, pfd)
    }

    private fun finalizeCurrentMediaStoreFile() {
        val uri = currentUri
        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            try {
                contentResolver.update(uri, values, null, null)
            } catch (_: Exception) {
            }
        }
        try {
            currentPfd?.close()
        } catch (_: Exception) {
        }
        currentPfd = null
        currentUri = null
    }

    /**
     * Sensör yönü (SENSOR_ORIENTATION) ve ön/arka kamera bilgisi ile doğru döndürme açısını hesaplar.
     * Xiaomi cihazlarda yayık/yanlış yönlü kayıt sorununu önler.
     */
    private fun computeOrientationHint(): Int {
        val displayDegrees = when (RecorderPrefs.getOrientation(this)) {
            OrientationMode.PORTRAIT -> 0
            OrientationMode.LANDSCAPE -> 90
            OrientationMode.AUTO -> {
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                @Suppress("DEPRECATION")
                when (wm.defaultDisplay.rotation) {
                    Surface.ROTATION_0 -> 0
                    Surface.ROTATION_90 -> 90
                    Surface.ROTATION_180 -> 180
                    Surface.ROTATION_270 -> 270
                    else -> 0
                }
            }
        }

        return if (activeLensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            (activeSensorOrientation + displayDegrees) % 360
        } else {
            (activeSensorOrientation - displayDegrees + 360) % 360
        }
    }

    private fun selectBestFpsRange(chars: CameraCharacteristics, targetFps: Int): Range<Int> {
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return Range(30, 30)

        // 1. Tam sabit aralık [target, target] (örn. [25, 25])
        ranges.firstOrNull { it.lower == targetFps && it.upper == targetFps }?.let { return it }

        // 2. Üst sınırı hedef FPS olan değişken aralık (örn. [15, 25] veya [24, 30])
        ranges.filter { it.upper == targetFps }
            .maxByOrNull { it.lower }?.let { return it }

        // 3. Hedef FPS'yi kapsayan en dar aralık (örn. 25 FPS için [15, 30])
        ranges.filter { it.lower <= targetFps && it.upper >= targetFps }
            .minByOrNull { it.upper - it.lower }?.let { return it }

        // 4. En yakın üst FPS aralığı
        return ranges.minByOrNull { abs(it.upper - targetFps) } ?: Range(30, 30)
    }

    private fun releaseRecorderOnly() {
        try {
            mediaRecorder?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        finalizeCurrentMediaStoreFile()
    }

    private fun stopAllRecording(
        statusMessage: String = "Kayıt durduruldu. Videolar Movies/BloCam klasörüne kaydedildi."
    ) {
        mainHandler.removeCallbacks(autoStopRunnable)
        val shouldResumeMotion = resumeMotionAfter && RecorderPrefs.isMotionEnabled(this)
        resumeMotionAfter = false
        isStopping = true
        isRunning = false
        try {
            captureSession?.stopRepeating()
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        releaseRecorderOnly()
        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
        stopBackgroundThread()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        wakeLock = null
        sendStatusBroadcast(false, statusMessage)
        if (shouldResumeMotion) {
            val appCtx = applicationContext
            mainHandler.postDelayed({
                try {
                    val mIntent = Intent(appCtx, MotionDetectionService::class.java).apply {
                        action = MotionDetectionService.ACTION_START
                    }
                    ContextCompat.startForegroundService(appCtx, mIntent)
                } catch (_: Exception) {
                }
            }, 600L)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sendStatusBroadcast(recording: Boolean, message: String) {
        val intent = Intent(BROADCAST_STATUS).apply {
            putExtra(EXTRA_IS_RECORDING, recording)
            putExtra(EXTRA_STATUS_MESSAGE, message)
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }

    override fun onDestroy() {
        if (isRunning) stopAllRecording()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BloCamService"
        private const val CHANNEL_ID = "blocam_recorder_channel"
        private const val NOTIFICATION_ID = 2026

        const val ACTION_START = "com.s22recorder.pro.START"
        const val ACTION_STOP = "com.s22recorder.pro.STOP"
        const val BROADCAST_STATUS = "com.s22recorder.pro.STATUS"
        const val EXTRA_IS_RECORDING = "is_recording"
        const val EXTRA_STATUS_MESSAGE = "status_message"
        const val EXTRA_AUTO_STOP_MS = "auto_stop_ms"
        const val EXTRA_RESUME_MOTION_AFTER = "resume_motion_after"

        @Volatile
        var isRunning: Boolean = false
    }
}
