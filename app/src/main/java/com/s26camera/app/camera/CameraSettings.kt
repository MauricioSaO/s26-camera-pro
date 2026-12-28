package com.s26camera.app.camera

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
    RES_12M("12M", 12_000_000)
}

enum class VideoResolutionOption(val label: String) {
    UHD_4K("4K UHD"),
    FHD_1080P("1080p FHD")
}

data class ProManualSettings(
    val isAutoIso: Boolean = true,
    val iso: Int = 200,
    val isAutoShutter: Boolean = true,
    val shutterNs: Long = 10_000_000L, // 1/100s
    val isAutoFocus: Boolean = true,
    val focusDistance: Float = 0f
)

data class CameraSettings(
    val aspectRatio: CameraAspectRatio = CameraAspectRatio.RATIO_3_4,
    val capturePriority: CapturePriority = CapturePriority.MAX_QUALITY,
    val photoResolution: PhotoResolutionOption = PhotoResolutionOption.RES_24M,
    val enableHdrExtension: Boolean = true,
    val enableUltraHdr: Boolean = true,
    val jpegQuality: Int = 98,
    val timerSeconds: Int = 0,
    val showGrid: Boolean = true,
    val showLevel: Boolean = true,
    val mirrorFrontCamera: Boolean = true,
    val videoResolution: VideoResolutionOption = VideoResolutionOption.UHD_4K,
    val videoFps: Int = 30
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

data class LensPreset(
    val id: String,
    val displayZoom: Float,
    val label: String,
    val selectedLabel: String = "${label}×",
    val cameraId: String? = null,
    val cameraZoomRatio: Float = displayZoom,
    val isExpandedOnly: Boolean = false
)
