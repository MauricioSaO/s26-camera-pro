package com.s26camera.app.camera

import androidx.camera.extensions.ExtensionMode

enum class CaptureMode(val label: String) {
    PHOTO("FOTO"),
    PORTRAIT("RETRATO"),
    NIGHT("NOITE"),
    VIDEO("VÍDEO")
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

enum class VideoResolutionOption(val label: String) {
    UHD_4K("4K UHD"),
    FHD_1080P("1080p FHD")
}

data class CameraSettings(
    val aspectRatio: CameraAspectRatio = CameraAspectRatio.RATIO_3_4,
    val capturePriority: CapturePriority = CapturePriority.MAX_QUALITY,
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
            CaptureMode.VIDEO -> ExtensionMode.NONE
        }
    }
}

data class LensPreset(
    val zoomRatio: Float,
    val label: String
)
