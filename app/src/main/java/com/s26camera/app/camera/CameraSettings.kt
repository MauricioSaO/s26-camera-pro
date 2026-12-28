package com.s26camera.app.camera

import android.content.Context
import android.hardware.camera2.CaptureRequest
import androidx.camera.extensions.ExtensionMode

enum class CaptureMode(val label: String, val isInMoreMenu: Boolean = false) {
    PORTRAIT("RETRATO"),
    PHOTO("FOTO"),
    VIDEO("VÍDEO"),
    RAW("RAW", isInMoreMenu = true),
    PRO("PRO", isInMoreMenu = true),
    PRO_VIDEO("VÍDEO PRO", isInMoreMenu = true),
    NIGHT("NOITE", isInMoreMenu = true);

    val isVideoMode: Boolean
        get() = this == VIDEO || this == PRO_VIDEO
}

enum class CameraAspectRatio(val label: String) {
    RATIO_3_4("3:4"),
    RATIO_9_16("9:16"),
    RATIO_1_1("1:1"),
    RATIO_FULL("Full")
}

enum class CapturePriority(val label: String, val subtitle: String) {
    MAX_QUALITY("Qualidade Máxima", "HDR / Multi-frame / Alta nitidez"),
    SPEED("Velocidade (ZSL)", "Disparo instantâneo com menor atraso")
}

enum class PhotoResolutionOption(val label: String, val targetPixels: Int) {
    RES_50M("50M", 50_000_000),
    RES_24M("24M", 24_000_000),
    RES_12M("12M", 12_000_000);

    companion object {
        // Só o que o aparelho entrega de verdade aos apps. 24M e 50M voltam
        // quando houver captura real (ver Diagnóstico de Sensores).
        val available = listOf(RES_12M)
    }
}

enum class VideoResolutionOption(val label: String) {
    UHD_4K("4K UHD"),
    FHD_1080P("1080p FHD")
}

enum class VolumeKeyAction(val label: String) {
    SHUTTER("Disparar Foto / Vídeo"),
    ZOOM("Controlar Zoom")
}

enum class WhiteBalancePreset(val label: String, val awbMode: Int) {
    AUTO("WB AUTO", CaptureRequest.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("SOL", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("NUBLADO", CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    INCANDESCENT("TUNGST.", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("FLUOR.", CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT)
}

data class ProManualSettings(
    val isAutoIso: Boolean = true,
    val iso: Int = 200,
    val isAutoShutter: Boolean = true,
    val shutterNs: Long = 10_000_000L, // 1/100s
    val isAutoFocus: Boolean = true,
    val focusDistance: Float = 0f,
    val whiteBalance: WhiteBalancePreset = WhiteBalancePreset.AUTO
)

data class CameraSettings(
    val aspectRatio: CameraAspectRatio = CameraAspectRatio.RATIO_3_4,
    val capturePriority: CapturePriority = CapturePriority.MAX_QUALITY,
    val photoResolution: PhotoResolutionOption = PhotoResolutionOption.RES_12M,
    val enableHdrExtension: Boolean = true,
    val enableUltraHdr: Boolean = true,
    val jpegQuality: Int = 98,
    val timerSeconds: Int = 0,
    val showGrid: Boolean = true,
    val showLevel: Boolean = true,
    val mirrorFrontCamera: Boolean = true,
    val videoResolution: VideoResolutionOption = VideoResolutionOption.UHD_4K,
    val videoFps: Int = 30,
    val enableVideoStabilization: Boolean = true,
    val volumeKeyAction: VolumeKeyAction = VolumeKeyAction.SHUTTER
) {
    fun resolveExtensionMode(captureMode: CaptureMode): Int {
        return when (captureMode) {
            CaptureMode.PORTRAIT -> ExtensionMode.BOKEH
            CaptureMode.NIGHT -> ExtensionMode.NIGHT
            CaptureMode.PHOTO -> if (enableHdrExtension && capturePriority == CapturePriority.MAX_QUALITY) {
                ExtensionMode.HDR
            } else {
                ExtensionMode.NONE
            }
            CaptureMode.RAW, CaptureMode.PRO, CaptureMode.VIDEO, CaptureMode.PRO_VIDEO ->
                ExtensionMode.NONE
        }
    }
}

object CameraPreferencesStore {
    private const val PREFS_NAME = "s26_camera_prefs_v4"

    fun load(context: Context): CameraSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaults = CameraSettings()
        return CameraSettings(
            aspectRatio = runCatching {
                CameraAspectRatio.valueOf(prefs.getString("aspectRatio", defaults.aspectRatio.name)!!)
            }.getOrDefault(defaults.aspectRatio),
            capturePriority = runCatching {
                CapturePriority.valueOf(prefs.getString("capturePriority", defaults.capturePriority.name)!!)
            }.getOrDefault(defaults.capturePriority),
            // Ignora um 24M/50M salvo por versões anteriores (era só ampliação).
            photoResolution = runCatching {
                PhotoResolutionOption.valueOf(prefs.getString("photoResolution", defaults.photoResolution.name)!!)
            }.getOrNull()?.takeIf { it in PhotoResolutionOption.available } ?: defaults.photoResolution,
            enableHdrExtension = prefs.getBoolean("enableHdrExtension", defaults.enableHdrExtension),
            enableUltraHdr = prefs.getBoolean("enableUltraHdr", defaults.enableUltraHdr),
            jpegQuality = prefs.getInt("jpegQuality", defaults.jpegQuality),
            timerSeconds = prefs.getInt("timerSeconds", defaults.timerSeconds),
            showGrid = prefs.getBoolean("showGrid", defaults.showGrid),
            showLevel = prefs.getBoolean("showLevel", defaults.showLevel),
            mirrorFrontCamera = prefs.getBoolean("mirrorFrontCamera", defaults.mirrorFrontCamera),
            videoResolution = runCatching {
                VideoResolutionOption.valueOf(prefs.getString("videoResolution", defaults.videoResolution.name)!!)
            }.getOrDefault(defaults.videoResolution),
            videoFps = prefs.getInt("videoFps", defaults.videoFps),
            enableVideoStabilization = prefs.getBoolean("enableVideoStabilization", defaults.enableVideoStabilization),
            volumeKeyAction = runCatching {
                VolumeKeyAction.valueOf(prefs.getString("volumeKeyAction", defaults.volumeKeyAction.name)!!)
            }.getOrDefault(defaults.volumeKeyAction)
        )
    }

    fun save(context: Context, settings: CameraSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("aspectRatio", settings.aspectRatio.name)
            .putString("capturePriority", settings.capturePriority.name)
            .putString("photoResolution", settings.photoResolution.name)
            .putBoolean("enableHdrExtension", settings.enableHdrExtension)
            .putBoolean("enableUltraHdr", settings.enableUltraHdr)
            .putInt("jpegQuality", settings.jpegQuality)
            .putInt("timerSeconds", settings.timerSeconds)
            .putBoolean("showGrid", settings.showGrid)
            .putBoolean("showLevel", settings.showLevel)
            .putBoolean("mirrorFrontCamera", settings.mirrorFrontCamera)
            .putString("videoResolution", settings.videoResolution.name)
            .putInt("videoFps", settings.videoFps)
            .putBoolean("enableVideoStabilization", settings.enableVideoStabilization)
            .putString("volumeKeyAction", settings.volumeKeyAction.name)
            .apply()
    }
}

data class LensPreset(
    val id: String,
    val displayZoom: Float,
    val label: String,
    val selectedLabel: String = "${label}×",
    val cameraId: String? = null,
    val cameraZoomRatio: Float = displayZoom,
    val isExpandedOnly: Boolean = false
)

data class HardwareSensorSummary(
    val cameraId: String,
    val facingLabel: String,
    val maxJpegResolution: String,
    val focalLengthsMm: String,
    val apertures: String,
    val zoomRange: String,
    val physicalSubIds: String,
    val supportsRaw: Boolean,
    val hasOis: Boolean,
    val isPhysicalOnly: Boolean = false,
    val detailLines: List<String> = emptyList()
)
