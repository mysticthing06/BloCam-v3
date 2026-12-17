package com.s22recorder.pro

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import kotlin.math.abs
import kotlin.math.roundToInt

data class CameraOption(
    val id: String,
    val label: String,
    val facing: Int,
    val focalLengthMm: Float
)

data class ResolutionOption(
    val width: Int,
    val height: Int,
    val label: String,
    val aspectRatioLabel: String,
    val isStandard16by9: Boolean,
    val recommendedBitrate: Int
) {
    fun toSize(): Size = Size(width, height)
}

object CameraHelper {

    fun getAvailableCameras(context: Context): List<CameraOption> {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val result = mutableListOf<CameraOption>()
        val seenIds = mutableSetOf<String>()

        try {
            val logicalIds = cm.cameraIdList
            // Tüm kameraların odak uzaklıklarını topla ki ana/geniş/telefoto ayrımı yapılabilsin
            val backInfos = mutableListOf<Triple<String, Float, Int>>()
            val frontInfos = mutableListOf<Triple<String, Float, Int>>()
            val otherInfos = mutableListOf<Triple<String, Float, Int>>()

            fun collectId(id: String) {
                if (!seenIds.add(id)) return
                val chars = try {
                    cm.getCameraCharacteristics(id)
                } catch (_: Exception) {
                    return
                }
                // Yalnızca MediaRecorder video çıktısı verebilen kameraları dahil et
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
                val sizes = map.getOutputSizes(MediaRecorder::class.java)
                if (sizes.isNullOrEmpty()) return

                val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK
                val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val focal = focals?.firstOrNull() ?: 4.0f

                when (facing) {
                    CameraCharacteristics.LENS_FACING_BACK -> backInfos.add(Triple(id, focal, facing))
                    CameraCharacteristics.LENS_FACING_FRONT -> frontInfos.add(Triple(id, focal, facing))
                    else -> otherInfos.add(Triple(id, focal, facing))
                }
            }

            for (id in logicalIds) {
                collectId(id)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    try {
                        val chars = cm.getCameraCharacteristics(id)
                        chars.physicalCameraIds.forEach { physId ->
                            collectId(physId)
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            // Arka kameraları odak uzaklığına göre etiketle
            val sortedBack = backInfos.sortedBy { it.second }
            if (sortedBack.size == 1) {
                val (id, focal, facing) = sortedBack[0]
                result.add(CameraOption(id, "Arka Ana Kamera (ID: $id)", facing, focal))
            } else if (sortedBack.isNotEmpty()) {
                // Genellikle en küçük odak ultra geniş, orta ana, büyük telefoto olur
                val medianFocal = sortedBack.firstOrNull { it.first == "0" }?.second ?: sortedBack[sortedBack.size / 2].second
                sortedBack.forEach { (id, focal, facing) ->
                    val role = when {
                        id == "0" -> "Arka Ana Kamera"
                        focal < medianFocal * 0.75f -> "Arka Ultra Geniş"
                        focal > medianFocal * 1.4f -> "Arka Telefoto (Uzak)"
                        else -> "Arka Kamera"
                    }
                    result.add(CameraOption(id, "$role (${formatFocal(focal)} • ID: $id)", facing, focal))
                }
            }

            // Ön kameralar
            frontInfos.forEachIndexed { idx, (id, focal, facing) ->
                val suffix = if (frontInfos.size > 1) " ${idx + 1}" else ""
                result.add(CameraOption(id, "Ön Kamera$suffix (ID: $id)", facing, focal))
            }

            // Harici/diğer kameralar
            otherInfos.forEach { (id, focal, facing) ->
                result.add(CameraOption(id, "Ek Kamera (ID: $id)", facing, focal))
            }
        } catch (_: Exception) {
        }

        if (result.isEmpty()) {
            result.add(CameraOption("0", "Varsayılan Kamera (ID: 0)", CameraCharacteristics.LENS_FACING_BACK, 4.0f))
        }
        return result
    }

    fun getSupportedResolutions(context: Context, cameraId: String): List<ResolutionOption> {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val list = mutableListOf<ResolutionOption>()
        try {
            val chars = cm.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fallbackResolutions()
            val sizes = map.getOutputSizes(MediaRecorder::class.java) ?: return fallbackResolutions()

            val uniqueSizes = sizes
                .filter { it.width >= 320 && it.height >= 240 }
                .distinctBy { "${it.width}x${it.height}" }
                .sortedWith(compareByDescending<Size> { it.width * it.height }.thenByDescending { it.width })

            for (size in uniqueSizes) {
                val w = size.width
                val h = size.height
                val ratio = w.toFloat() / h.toFloat()
                val is16by9 = abs(ratio - (16f / 9f)) < 0.06f
                val ratioLabel = classifyAspectRatio(ratio)
                val mp = (w.toDouble() * h.toDouble()) / 1_000_000.0
                val mpStr = if (mp >= 10.0) "${mp.roundToInt()} MP" else String.format("%.1f MP", mp)
                val tag = standardTag(w, h)
                val display = if (tag != null) {
                    "$tag • ${w}×${h} ($ratioLabel • $mpStr)"
                } else {
                    "${w}×${h} ($ratioLabel • $mpStr)"
                }
                list.add(
                    ResolutionOption(
                        width = w,
                        height = h,
                        label = display,
                        aspectRatioLabel = ratioLabel,
                        isStandard16by9 = is16by9,
                        recommendedBitrate = estimateBitrate(w, h)
                    )
                )
            }
        } catch (_: Exception) {
            return fallbackResolutions()
        }
        return if (list.isEmpty()) fallbackResolutions() else list
    }

    fun pickDefaultResolutionIndex(options: List<ResolutionOption>, savedW: Int, savedH: Int): Int {
        if (options.isEmpty()) return 0
        if (savedW > 0 && savedH > 0) {
            val exact = options.indexOfFirst { it.width == savedW && it.height == savedH }
            if (exact >= 0) return exact
        }
        // Varsayılan olarak 16:9 Full HD (1920x1080) tercih et (Xiaomi'de yayık görüntü oluşmaz)
        val fhd169 = options.indexOfFirst { it.width == 1920 && it.height == 1080 }
        if (fhd169 >= 0) return fhd169
        val hd169 = options.indexOfFirst { it.width == 1280 && it.height == 720 }
        if (hd169 >= 0) return hd169
        val any169 = options.indexOfFirst { it.isStandard16by9 }
        if (any169 >= 0) return any169
        return 0
    }

    fun selectSafeSize(supported: Array<Size>, targetW: Int, targetH: Int): Size {
        val exact = supported.firstOrNull { it.width == targetW && it.height == targetH }
        if (exact != null) return exact

        val targetRatio = if (targetH > 0) targetW.toFloat() / targetH.toFloat() else (16f / 9f)
        // Önce aynı en-boy oranındaki (örn 16:9) en yakın çözünürlüğü seç ki görüntü yayık/basık çıkmasın!
        val sameRatio = supported.filter {
            val r = it.width.toFloat() / it.height.toFloat()
            abs(r - targetRatio) < 0.08f
        }
        val pool = if (sameRatio.isNotEmpty()) sameRatio else supported.toList()
        return pool.minByOrNull { abs(it.width * it.height - targetW * targetH) } ?: Size(1920, 1080)
    }

    fun estimateBitrate(width: Int, height: Int): Int {
        val pixels = width * height
        return when {
            pixels >= 3840 * 2160 -> 45_000_000
            pixels >= 2560 * 1440 -> 24_000_000
            pixels >= 1920 * 1080 -> 14_000_000
            pixels >= 1280 * 720 -> 8_000_000
            else -> 4_000_000
        }
    }

    private fun classifyAspectRatio(ratio: Float): String = when {
        abs(ratio - 16f / 9f) < 0.06f -> "16:9"
        abs(ratio - 4f / 3f) < 0.06f -> "4:3"
        abs(ratio - 1f) < 0.06f -> "1:1"
        abs(ratio - 18f / 9f) < 0.08f -> "2:1"
        abs(ratio - 19.5f / 9f) < 0.10f -> "19.5:9"
        abs(ratio - 20f / 9f) < 0.10f -> "20:9"
        abs(ratio - 21f / 9f) < 0.10f -> "21:9"
        else -> String.format("%.2f:1", ratio)
    }

    private fun standardTag(w: Int, h: Int): String? = when {
        w == 7680 && h == 4320 -> "8K"
        w == 3840 && h == 2160 -> "4K UHD"
        w == 2560 && h == 1440 -> "2K QHD"
        w == 1920 && h == 1080 -> "Full HD"
        w == 1280 && h == 720 -> "HD"
        w == 720 && h == 480 -> "SD"
        w == 640 && h == 480 -> "VGA"
        else -> null
    }

    private fun formatFocal(focalMm: Float): String = String.format("%.1fmm", focalMm)

    private fun fallbackResolutions(): List<ResolutionOption> = listOf(
        ResolutionOption(3840, 2160, "4K UHD • 3840×2160 (16:9 • 8.3 MP)", "16:9", true, 45_000_000),
        ResolutionOption(1920, 1080, "Full HD • 1920×1080 (16:9 • 2.1 MP)", "16:9", true, 14_000_000),
        ResolutionOption(1280, 720, "HD • 1280×720 (16:9 • 0.9 MP)", "16:9", true, 8_000_000),
        ResolutionOption(720, 480, "SD • 720×480 (3:2 • 0.3 MP)", "3:2", false, 4_000_000)
    )
}
