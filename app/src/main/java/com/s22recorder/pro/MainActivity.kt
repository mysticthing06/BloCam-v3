package com.s22recorder.pro

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.s22recorder.pro.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var delayTimer: CountDownTimer? = null
    private var delayInMinutes = false
    private var pendingStartAfterPerm = false

    private var availableCameras: List<CameraOption> = emptyList()
    private var availableResolutions: List<ResolutionOption> = emptyList()
    private var isReloadingResolutions = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val isRec = intent.getBooleanExtra(RecordingService.EXTRA_IS_RECORDING, false)
            val msg = intent.getStringExtra(RecordingService.EXTRA_STATUS_MESSAGE) ?: ""
            updateRecordingUi(isRec, msg)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val cameraGranted = results[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (cameraGranted) {
            if (pendingStartAfterPerm) {
                pendingStartAfterPerm = false
                startRecordingNow()
            } else {
                loadCamerasAndResolutions()
            }
        } else {
            pendingStartAfterPerm = false
            Toast.makeText(this, "Kamera izni olmadan kayıt başlatılamaz.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val isDark = RecorderPrefs.isDarkMode(this)
        AppCompatDelegate.setDefaultNightMode(
            if (isDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupThemeSwitch(isDark)
        setupCollapsibleSections()
        loadCamerasAndResolutions()
        setupSegmentedControls()
        setupAudioSwitch()
        setupDelayControls()
        setupScheduleControls()
        setupMotionControls()
        setupIconSpinner()
        setupRecordButton()
        setupAccessibilityButton()
        setupBatteryOptimizationButton()
        setupExactAlarmButton()
        applyUiOrientation(RecorderPrefs.getOrientation(this))
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(RecordingService.BROADCAST_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, filter)
        }
        updateExactAlarmUi()
        val modeText = if (RecorderPrefs.isDarkMode(this)) "Gece" else "Gündüz"
        updateRecordingUi(
            RecordingService.isRunning,
            if (RecordingService.isRunning) "Kayıt devam ediyor..." else "Hazır ($modeText Modu)"
        )
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
        }
    }

    private fun setupThemeSwitch(isDark: Boolean) {
        binding.tvThemeLabel.text = if (isDark) "Gece" else "Gündüz"
        binding.switchTheme.isChecked = isDark
        binding.switchTheme.setOnCheckedChangeListener { _, checked ->
            if (checked != RecorderPrefs.isDarkMode(this)) {
                RecorderPrefs.setDarkMode(this, checked)
                binding.tvThemeLabel.text = if (checked) "Gece" else "Gündüz"
                AppCompatDelegate.setDefaultNightMode(
                    if (checked) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
                )
            }
        }
    }

    private fun setupCollapsibleSections() {
        bindAccordion(binding.headerCameraSection, binding.contentCameraSection, binding.iconChevronCamera)
        bindAccordion(binding.headerScheduleSection, binding.contentScheduleSection, binding.iconChevronSchedule)
        bindAccordion(binding.headerSystemSection, binding.contentSystemSection, binding.iconChevronSystem)

        binding.btnResetCamera.setOnClickListener {
            RecorderPrefs.resetCameraDefaults(this)
            loadCamerasAndResolutions()
            refreshAllSegments()
            binding.switchAudio.isChecked = true
            applyUiOrientation(OrientationMode.AUTO)
            Toast.makeText(this, "Kamera ayarları varsayılana sıfırlandı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun bindAccordion(header: View, content: View, chevron: ImageView) {
        header.setOnClickListener {
            val isVisible = content.visibility == View.VISIBLE
            content.visibility = if (isVisible) View.GONE else View.VISIBLE
            chevron.setImageResource(
                if (isVisible) R.drawable.ic_chevron_down else R.drawable.ic_chevron_up
            )
        }
    }

    private fun loadCamerasAndResolutions() {
        availableCameras = CameraHelper.getAvailableCameras(this)
        val savedCamId = RecorderPrefs.getCameraId(this)
        val initialCamIndex = availableCameras.indexOfFirst { it.id == savedCamId }.takeIf { it >= 0 } ?: 0

        binding.spinnerCamera.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            availableCameras.map { it.label }
        )
        binding.spinnerCamera.setSelection(initialCamIndex)
        binding.spinnerCamera.onItemSelectedListener = simpleListener { pos ->
            val cam = availableCameras[pos]
            RecorderPrefs.setCameraId(this, cam.id)
            reloadResolutionsForCamera(cam.id)
        }
        reloadResolutionsForCamera(availableCameras[initialCamIndex].id)
    }

    private fun reloadResolutionsForCamera(cameraId: String) {
        isReloadingResolutions = true
        availableResolutions = CameraHelper.getSupportedResolutions(this, cameraId)
        val savedW = RecorderPrefs.getResWidth(this)
        val savedH = RecorderPrefs.getResHeight(this)
        val selectedIndex = CameraHelper.pickDefaultResolutionIndex(availableResolutions, savedW, savedH)

        binding.spinnerResolution.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            availableResolutions.map { it.label }
        )
        binding.spinnerResolution.setSelection(selectedIndex)
        val initialRes = availableResolutions[selectedIndex]
        RecorderPrefs.setResolutionSize(this, initialRes.width, initialRes.height)

        binding.spinnerResolution.onItemSelectedListener = simpleListener { pos ->
            if (isReloadingResolutions) return@simpleListener
            val res = availableResolutions.getOrNull(pos) ?: return@simpleListener
            RecorderPrefs.setResolutionSize(this, res.width, res.height)
        }
        isReloadingResolutions = false
    }

    private fun setupSegmentedControls() {
        // FPS (15 / 25 / 30 / 50 / 60)
        val fpsViews = listOf(
            binding.segFps15 to VideoFps.FPS_15,
            binding.segFps25 to VideoFps.FPS_25,
            binding.segFps30 to VideoFps.FPS_30,
            binding.segFps50 to VideoFps.FPS_50,
            binding.segFps60 to VideoFps.FPS_60
        )
        fpsViews.forEach { (view, fps) ->
            view.setOnClickListener {
                RecorderPrefs.setFps(this, fps)
                highlightSegment(fpsViews.map { it.first }, view)
            }
        }

        // Codec
        val codecViews = listOf(
            binding.segCodecH264 to VideoCodec.H264,
            binding.segCodecH265 to VideoCodec.H265
        )
        codecViews.forEach { (view, codec) ->
            view.setOnClickListener {
                RecorderPrefs.setCodec(this, codec)
                highlightSegment(codecViews.map { it.first }, view)
            }
        }

        // Segment Duration
        val segViews = listOf(
            binding.segSeg1 to SegmentDuration.MIN_1,
            binding.segSeg3 to SegmentDuration.MIN_3,
            binding.segSeg5 to SegmentDuration.MIN_5,
            binding.segSegCont to SegmentDuration.CONTINUOUS
        )
        segViews.forEach { (view, seg) ->
            view.setOnClickListener {
                RecorderPrefs.setSegment(this, seg)
                highlightSegment(segViews.map { it.first }, view)
            }
        }

        // Orientation
        val orientViews = listOf(
            binding.segOrientAuto to OrientationMode.AUTO,
            binding.segOrientPortrait to OrientationMode.PORTRAIT,
            binding.segOrientLandscape to OrientationMode.LANDSCAPE
        )
        orientViews.forEach { (view, mode) ->
            view.setOnClickListener {
                RecorderPrefs.setOrientation(this, mode)
                applyUiOrientation(mode)
                highlightSegment(orientViews.map { it.first }, view)
            }
        }

        // Delay Unit
        val delayUnitViews = listOf(binding.segDelaySec, binding.segDelayMin)
        binding.segDelaySec.setOnClickListener {
            delayInMinutes = false
            highlightSegment(delayUnitViews, binding.segDelaySec)
        }
        binding.segDelayMin.setOnClickListener {
            delayInMinutes = true
            highlightSegment(delayUnitViews, binding.segDelayMin)
        }
        highlightSegment(delayUnitViews, binding.segDelaySec)

        // Volume Trigger (Menüde Aşağıda)
        val volViews = listOf(
            binding.segVolOff to VolumeTriggerMode.OFF,
            binding.segVolDouble to VolumeTriggerMode.DOUBLE_PRESS,
            binding.segVolTriple to VolumeTriggerMode.TRIPLE_PRESS
        )
        volViews.forEach { (view, mode) ->
            view.setOnClickListener {
                RecorderPrefs.setVolumeTrigger(this, mode)
                highlightSegment(volViews.map { it.first }, view)
            }
        }

        refreshAllSegments()
    }

    private fun refreshAllSegments() {
        val currentFps = RecorderPrefs.getFps(this)
        val fpsPairs = listOf(
            binding.segFps15 to VideoFps.FPS_15,
            binding.segFps25 to VideoFps.FPS_25,
            binding.segFps30 to VideoFps.FPS_30,
            binding.segFps50 to VideoFps.FPS_50,
            binding.segFps60 to VideoFps.FPS_60
        )
        highlightSegment(fpsPairs.map { it.first }, fpsPairs.first { it.second == currentFps }.first)

        val currentCodec = RecorderPrefs.getCodec(this)
        val codecPairs = listOf(
            binding.segCodecH264 to VideoCodec.H264,
            binding.segCodecH265 to VideoCodec.H265
        )
        highlightSegment(codecPairs.map { it.first }, codecPairs.first { it.second == currentCodec }.first)

        val currentSeg = RecorderPrefs.getSegment(this)
        val segPairs = listOf(
            binding.segSeg1 to SegmentDuration.MIN_1,
            binding.segSeg3 to SegmentDuration.MIN_3,
            binding.segSeg5 to SegmentDuration.MIN_5,
            binding.segSegCont to SegmentDuration.CONTINUOUS
        )
        highlightSegment(segPairs.map { it.first }, segPairs.first { it.second == currentSeg }.first)

        val currentOrient = RecorderPrefs.getOrientation(this)
        val orientPairs = listOf(
            binding.segOrientAuto to OrientationMode.AUTO,
            binding.segOrientPortrait to OrientationMode.PORTRAIT,
            binding.segOrientLandscape to OrientationMode.LANDSCAPE
        )
        highlightSegment(orientPairs.map { it.first }, orientPairs.first { it.second == currentOrient }.first)

        val currentVol = RecorderPrefs.getVolumeTrigger(this)
        val volPairs = listOf(
            binding.segVolOff to VolumeTriggerMode.OFF,
            binding.segVolDouble to VolumeTriggerMode.DOUBLE_PRESS,
            binding.segVolTriple to VolumeTriggerMode.TRIPLE_PRESS
        )
        highlightSegment(volPairs.map { it.first }, volPairs.first { it.second == currentVol }.first)
    }

    private fun highlightSegment(group: List<TextView>, selected: TextView) {
        val activeText = ContextCompat.getColor(this, R.color.on_accent)
        val idleText = ContextCompat.getColor(this, R.color.text_secondary)
        group.forEach { tv ->
            val isSelected = tv === selected
            tv.setBackgroundResource(
                if (isSelected) R.drawable.bg_segment_selected else R.drawable.bg_segment_unselected
            )
            tv.setTextColor(if (isSelected) activeText else idleText)
        }
    }

    private fun setupAudioSwitch() {
        binding.switchAudio.isChecked = RecorderPrefs.isAudioEnabled(this)
        binding.switchAudio.setOnCheckedChangeListener { _, isChecked ->
            RecorderPrefs.setAudioEnabled(this, isChecked)
        }
    }

    private fun setupIconSpinner() {
        binding.spinnerIcon.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            AppIconOption.entries.map { it.label }
        )
        binding.spinnerIcon.setSelection(RecorderPrefs.getAppIcon(this).ordinal)
        var initialIconCall = true
        binding.spinnerIcon.onItemSelectedListener = simpleListener { pos ->
            if (initialIconCall) {
                initialIconCall = false
                return@simpleListener
            }
            val chosen = AppIconOption.entries[pos]
            IconSwitcher.applyIcon(this, chosen)
            Toast.makeText(this, "Uygulama ikonu '${chosen.label}' olarak güncellendi.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupScheduleControls() {
        var startH = RecorderPrefs.getStartHour(this)
        var startM = RecorderPrefs.getStartMinute(this)
        var stopH = RecorderPrefs.getStopHour(this)
        var stopM = RecorderPrefs.getStopMinute(this)

        fun refreshTimeButtons() {
            binding.btnStartTime.text = String.format("Başlangıç: %02d:%02d", startH, startM)
            binding.btnStopTime.text = String.format("Bitiş: %02d:%02d", stopH, stopM)
        }

        fun persistAndMaybeReschedule(enabled: Boolean) {
            RecorderPrefs.saveSchedule(this, enabled, startH, startM, stopH, stopM)
            if (enabled) {
                ScheduleReceiver.scheduleDailyOrNext(this, startH, startM, stopH, stopM)
                binding.tvScheduleInfo.text = String.format(
                    "Aktif: Her gün %02d:%02d başlar, %02d:%02d durur (AlarmClock API).",
                    startH, startM, stopH, stopM
                )
            } else {
                ScheduleReceiver.cancelSchedule(this)
                binding.tvScheduleInfo.text = "Zamanlı kayıt kapalı."
            }
        }

        refreshTimeButtons()
        binding.switchSchedule.isChecked = RecorderPrefs.isScheduleEnabled(this)
        if (binding.switchSchedule.isChecked) {
            binding.tvScheduleInfo.text = String.format(
                "Aktif: Her gün %02d:%02d başlar, %02d:%02d durur (AlarmClock API).",
                startH, startM, stopH, stopM
            )
        }

        binding.btnStartTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                startH = h
                startM = m
                refreshTimeButtons()
                // Saat değiştiğinde açık olan zamanlı kaydı anında güncelle!
                persistAndMaybeReschedule(binding.switchSchedule.isChecked)
                if (binding.switchSchedule.isChecked) {
                    Toast.makeText(
                        this,
                        String.format("Başlangıç saati güncellendi: %02d:%02d", startH, startM),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }, startH, startM, true).show()
        }

        binding.btnStopTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                stopH = h
                stopM = m
                refreshTimeButtons()
                persistAndMaybeReschedule(binding.switchSchedule.isChecked)
                if (binding.switchSchedule.isChecked) {
                    Toast.makeText(
                        this,
                        String.format("Bitiş saati güncellendi: %02d:%02d", stopH, stopM),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }, stopH, stopM, true).show()
        }

        binding.switchSchedule.setOnCheckedChangeListener { _, enabled ->
            if (enabled) {
                ensureBasePermissionsForSchedule()
                updateExactAlarmUi()
            }
            persistAndMaybeReschedule(enabled)
            Toast.makeText(
                this,
                if (enabled) {
                    String.format("Zamanlı kayıt kuruldu: %02d:%02d – %02d:%02d", startH, startM, stopH, stopM)
                } else {
                    "Zamanlı kayıt iptal edildi."
                },
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun ensureBasePermissionsForSchedule() {
        val needed = mutableListOf(Manifest.permission.CAMERA)
        if (RecorderPrefs.isAudioEnabled(this)) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            pendingStartAfterPerm = false
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun setupExactAlarmButton() {
        binding.btnExactAlarmPerm.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(this, "Ayarlar > Uygulamalar > BloCam > Alarmlar yolundan izin verin.", Toast.LENGTH_LONG).show()
                }
            }
        }
        updateExactAlarmUi()
    }

    private fun updateExactAlarmUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            binding.btnExactAlarmPerm.visibility = if (am.canScheduleExactAlarms()) View.GONE else View.VISIBLE
        } else {
            binding.btnExactAlarmPerm.visibility = View.GONE
        }
    }

    private fun setupDelayControls() {
        binding.btnStartDelayed.setOnClickListener {
            if (RecordingService.isRunning) {
                Toast.makeText(this, "Kayıt zaten devam ediyor.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val raw = binding.etDelayValue.text.toString().toLongOrNull() ?: 0L
            if (raw <= 0L) {
                Toast.makeText(this, "Geçerli bir gecikme süresi girin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val delayMs = if (delayInMinutes) raw * 60_000L else raw * 1_000L

            delayTimer?.cancel()
            delayTimer = object : CountDownTimer(delayMs, 1000L) {
                override fun onTick(millisUntilFinished: Long) {
                    val sec = (millisUntilFinished / 1000L) + 1
                    binding.tvStatus.text = "Gecikmeli başlatma: $sec sn kaldı..."
                }

                override fun onFinish() {
                    checkPermissionsAndStart()
                }
            }.start()
        }
    }

    private fun setupRecordButton() {
        binding.btnRecordToggle.setOnClickListener {
            delayTimer?.cancel()
            if (RecordingService.isRunning) {
                val stopIntent = Intent(this, RecordingService::class.java).apply {
                    action = RecordingService.ACTION_STOP
                }
                startService(stopIntent)
            } else {
                checkPermissionsAndStart()
            }
        }
    }

    private fun setupAccessibilityButton() {
        binding.btnAccessibilitySettings.setOnClickListener {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
            Toast.makeText(
                this,
                "Yüklü Uygulamalar > 'BloCam Ses Tuşu Tetikleyici' servisini açın.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun setupBatteryOptimizationButton() {
        binding.btnBatteryOpt.setOnClickListener {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            } else {
                Toast.makeText(this, "Pil optimizasyonu zaten devre dışı.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun checkPermissionsAndStart() {
        val needed = mutableListOf(Manifest.permission.CAMERA)
        if (RecorderPrefs.isAudioEnabled(this)) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startRecordingNow()
        } else {
            pendingStartAfterPerm = true
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startRecordingNow() {
        if (MotionDetectionService.isRunning) {
            stopMotionDetection()
        }
        val intent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun updateRecordingUi(isRecording: Boolean, statusText: String) {
        binding.tvStatus.text = statusText
        binding.btnRecordToggle.text = if (isRecording) "Kaydı Durdur" else "Hemen Kayda Başla"
        binding.btnRecordToggle.backgroundTintList = ContextCompat.getColorStateList(
            this,
            if (isRecording) R.color.btn_stop else R.color.accent_navy_bright
        )
    }

    private fun applyUiOrientation(mode: OrientationMode) {
        requestedOrientation = when (mode) {
            OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun setupMotionControls() {
        val motionViews = listOf(
            binding.segMotionLow to MotionSensitivity.LOW,
            binding.segMotionMed to MotionSensitivity.MEDIUM,
            binding.segMotionHigh to MotionSensitivity.HIGH
        )
        val currentSens = RecorderPrefs.getMotionSensitivity(this)
        highlightSegment(motionViews.map { it.first }, motionViews.first { it.second == currentSens }.first)
        motionViews.forEach { (view, sens) ->
            view.setOnClickListener {
                RecorderPrefs.setMotionSensitivity(this, sens)
                highlightSegment(motionViews.map { it.first }, view)
            }
        }

        binding.switchMotion.isChecked = MotionDetectionService.isRunning || RecorderPrefs.isMotionEnabled(this)
        binding.switchMotion.setOnCheckedChangeListener { _, enabled ->
            RecorderPrefs.setMotionEnabled(this, enabled)
            if (enabled) {
                val hasCam = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasCam) {
                    binding.switchMotion.isChecked = false
                    RecorderPrefs.setMotionEnabled(this, false)
                    pendingStartAfterPerm = false
                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                    Toast.makeText(this, "Hareket algılama için önce kamera izni verin.", Toast.LENGTH_LONG).show()
                    return@setOnCheckedChangeListener
                }
                if (RecordingService.isRunning) {
                    Toast.makeText(this, "Kayıt durdurulunca hareket algılama başlayacak.", Toast.LENGTH_SHORT).show()
                    return@setOnCheckedChangeListener
                }
                val mIntent = Intent(this, MotionDetectionService::class.java).apply {
                    action = MotionDetectionService.ACTION_START
                }
                ContextCompat.startForegroundService(this, mIntent)
            } else {
                stopMotionDetection()
            }
        }
    }

    private fun stopMotionDetection() {
        if (MotionDetectionService.isRunning) {
            startService(Intent(this, MotionDetectionService::class.java).apply {
                action = MotionDetectionService.ACTION_STOP
            })
        }
    }

    private fun simpleListener(onSelect: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) =
            onSelect(position)
        override fun onNothingSelected(parent: AdapterView<*>?) {}
    }

    override fun onDestroy() {
        delayTimer?.cancel()
        super.onDestroy()
    }
}
