package com.s26camera.app.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Size
import java.util.Locale

/** Lê o que o firmware declara para apps de terceiros, inclusive nos sensores físicos. */
object HardwareDiagnostics {

    fun inspect(context: Context): List<HardwareSensorSummary> {
        val result = mutableListOf<HardwareSensorSummary>()
        runCatching {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val listed = manager.cameraIdList.toList()
            val physical = linkedSetOf<String>()
            for (id in listed) {
                runCatching {
                    val chars = manager.getCameraCharacteristics(id)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        physical.addAll(chars.physicalCameraIds)
                    }
                    result.add(summarize(id, chars, isPhysicalOnly = false))
                }
            }
            for (id in physical - listed.toSet()) {
                runCatching {
                    result.add(summarize(id, manager.getCameraCharacteristics(id), isPhysicalOnly = true))
                }
            }
        }
        return result
    }

    private fun summarize(
        id: String,
        chars: CameraCharacteristics,
        isPhysicalOnly: Boolean
    ): HardwareSensorSummary {
        val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_BACK -> "Traseira"
            CameraCharacteristics.LENS_FACING_FRONT -> "Frontal"
            else -> "Externa"
        }
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

        val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.joinToString(", ") { String.format(Locale.US, "%.2fmm", it) } ?: "N/D"
        val apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.joinToString(", ") { String.format(Locale.US, "f/%.1f", it) } ?: "N/D"
        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { r ->
                String.format(Locale.US, "%.2fx .. %.1fx", r.lower, r.upper)
            } ?: "1.0x"
        } else {
            "1.0x"
        }
        val physIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chars.physicalCameraIds.joinToString(", ").ifEmpty { "Sensor único" }
        } else {
            "Sensor único"
        }
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        val hasOis = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true

        return HardwareSensorSummary(
            cameraId = id,
            facingLabel = facing,
            maxJpegResolution = largest(map, ImageFormat.JPEG),
            focalLengthsMm = focals,
            apertures = apertures,
            zoomRange = zoomRange,
            physicalSubIds = physIds,
            supportsRaw = caps?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true,
            hasOis = hasOis,
            isPhysicalOnly = isPhysicalOnly,
            detailLines = resolutionDetails(chars, map, caps) + vendorDetails(chars)
        )
    }

    private fun resolutionDetails(
        chars: CameraCharacteristics,
        map: StreamConfigurationMap?,
        caps: IntArray?
    ): List<String> {
        val lines = mutableListOf(
            "Matriz do sensor: ${describe(chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE))}",
            "Máx RAW: ${largest(map, ImageFormat.RAW_SENSOR)} • Máx YUV: ${largest(map, ImageFormat.YUV_420_888)}"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ultraHigh = caps?.contains(
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR
            ) == true
            val maxMap = chars.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION
            )
            lines.add("Sensor de altíssima resolução: ${if (ultraHigh) "Sim" else "Não"}")
            if (maxMap == null) {
                lines.add("Modo resolução máxima: não declarado")
            } else {
                val matrix = chars.get(
                    CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION
                )
                lines.add("Modo resolução máxima, matriz: ${describe(matrix)}")
                lines.add("Modo resolução máxima, JPEG: ${largest(maxMap, ImageFormat.JPEG)}")
                lines.add("Modo resolução máxima, RAW: ${largest(maxMap, ImageFormat.RAW_SENSOR)}")
                lines.add("Modo resolução máxima, YUV: ${largest(maxMap, ImageFormat.YUV_420_888)}")
            }
        }
        return lines
    }

    /** Chaves próprias da Samsung ligadas a tamanho de imagem, se o firmware as expuser. */
    @Suppress("UNCHECKED_CAST")
    private fun vendorDetails(chars: CameraCharacteristics): List<String> {
        val words = listOf("resolution", "streamconfig", "picturesize", "pixel", "remosaic")
        return chars.keys
            .filter { key ->
                key.name.startsWith("samsung.") && words.any { key.name.contains(it, ignoreCase = true) }
            }
            .map { key ->
                val value = runCatching {
                    format(chars.get(key as CameraCharacteristics.Key<Any>))
                }.getOrDefault("ilegível")
                "${key.name} = ${value.take(240)}"
            }
    }

    private fun format(value: Any?): String = when (value) {
        null -> "vazio"
        is IntArray -> value.joinToString(",")
        is LongArray -> value.joinToString(",")
        is FloatArray -> value.joinToString(",")
        is ByteArray -> value.joinToString(",")
        is BooleanArray -> value.joinToString(",")
        is Array<*> -> value.joinToString(",")
        else -> value.toString()
    }

    private fun largest(map: StreamConfigurationMap?, format: Int): String {
        if (map == null) return "N/D"
        val sizes = map.getOutputSizes(format)?.toList().orEmpty() +
            map.getHighResolutionOutputSizes(format)?.toList().orEmpty()
        return describe(sizes.maxByOrNull { it.width.toLong() * it.height })
    }

    private fun describe(size: Size?): String {
        if (size == null) return "N/D"
        val mp = size.width.toLong() * size.height / 1_000_000f
        return String.format(Locale.US, "%.1fMP (%dx%d)", mp, size.width, size.height)
    }
}
