package com.s26camera.app.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.atan

data class CameraUiState(
    val isFrontCamera: Boolean = false,
    val activeCameraId: String? = null,
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val settings: CameraSettings = CameraSettings(),
    val proSettings: ProManualSettings = ProManualSettings(),
    val isoMin: Int = 50,
    val isoMax: Int = 3200,
    val shutterMinNs: Long = 125_000L,
    val shutterMaxNs: Long = 500_000_000L,
    val minFocusDistance: Float = 0f,
    val targetZoom: Float = 1.0f,
    val minZoom: Float = 0.6f,
    val maxZoom: Float = 30.0f,
    val hardwareMaxZoom: Float = 1.0f,
    val softwareZoomScale: Float = 1.0f,
    val lensPresets: List<LensPreset> = emptyList(),
    val activeExtensionLabel: String = "NATIVO",
    val isZslActive: Boolean = false,
    val isUltraHdrActive: Boolean = false,
    val isRawActive: Boolean = false,
    val flashMode: Int = ImageCapture.FLASH_MODE_OFF,
    val isFrontFlashEnabled: Boolean = false,
    val isScreenFlashIlluminating: Boolean = false,
    val isTorchOn: Boolean = false,
    val isAeAfLocked: Boolean = false,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0.1f,
    val countdownRemaining: Int = 0,
    val isRecording: Boolean = false,
    val isRecordingPaused: Boolean = false,
    val recordingSeconds: Long = 0L,
    val lastCapturedUri: Uri? = null,
    val lastCapturedThumbnail: Bitmap? = null,
    val lastCaptureLatencyMs: Long? = null,
    val activeResolutionLabel: String = "",
    val hardwareSensors: List<HardwareSensorSummary> = emptyList(),
    val errorMessage: String? = null
)

private data class DiscoveredCamera(
    val cameraId: String,
    val lensFacing: Int,
    val fovScore: Float,
    val minZoomRatio: Float,
    val maxZoomRatio: Float
)

class CameraController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _uiState = MutableStateFlow(
        CameraUiState(settings = CameraPreferencesStore.load(context))
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var previewViewRef: PreviewView? = null
    private var lifecycleOwnerRef: LifecycleOwner? = null
    private var timerJob: Job? = null

    private var discoveredBackCameras: List<DiscoveredCamera> = emptyList()
    private var discoveredFrontCameras: List<DiscoveredCamera> = emptyList()
    private var primaryBackCameraId: String? = null
    private var ultraWideBackCameraId: String? = null
    private var telephotoBackCameraId: String? = null

    private val screenFlashHandler = object : ImageCapture.ScreenFlash {
        override fun apply(
            expirationTimeMillis: Long,
            screenFlashListener: ImageCapture.ScreenFlashListener
        ) {
            _uiState.update { it.copy(isScreenFlashIlluminating = true) }
            screenFlashListener.onCompleted()
        }

        override fun clear() {
            _uiState.update { it.copy(isScreenFlashIlluminating = false) }
        }
    }

    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        lifecycleOwnerRef = lifecycleOwner
        previewViewRef = previewView

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = providerFuture.get()
            cameraProvider = provider
            discoverPhysicalAndLogicalCameras(provider)
            inspectDeviceCameraHardware()

            val extFuture = ExtensionsManager.getInstanceAsync(context, provider)
            extFuture.addListener({
                extensionsManager = runCatching { extFuture.get() }.getOrNull()
                rebindUseCases()
            }, ContextCompat.getMainExecutor(context))
        }, ContextCompat.getMainExecutor(context))
    }

    private fun inspectDeviceCameraHardware() {
        val summaries = mutableListOf<HardwareSensorSummary>()
        runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            for (id in cm.cameraIdList) {
                runCatching {
                    val chars = cm.getCameraCharacteristics(id)
                    val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                        CameraCharacteristics.LENS_FACING_BACK -> "Traseira"
                        CameraCharacteristics.LENS_FACING_FRONT -> "Frontal"
                        else -> "Externa"
                    }
                    val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    val normalSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
                    val highSizes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        map?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
                    } else {
                        emptyList()
                    }
                    val maxSize = (normalSizes + highSizes)
                        .maxByOrNull { it.width.toLong() * it.height.toLong() }
                    val maxResStr = if (maxSize != null) {
                        val mp = (maxSize.width.toLong() * maxSize.height.toLong()) / 1_000_000f
                        String.format(Locale.US, "%.1fMP (%dx%d)", mp, maxSize.width, maxSize.height)
                    } else {
                        "N/D"
                    }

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
                    val supportsRaw = caps?.contains(
                        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW
                    ) == true
                    val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                    val hasOis = oisModes?.contains(
                        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                    ) == true

                    summaries.add(
                        HardwareSensorSummary(
                            cameraId = id,
                            facingLabel = facing,
                            maxJpegResolution = maxResStr,
                            focalLengthsMm = focals,
                            apertures = apertures,
                            zoomRange = zoomRange,
                            physicalSubIds = physIds,
                            supportsRaw = supportsRaw,
                            hasOis = hasOis
                        )
                    )
                }
            }
        }
        _uiState.update { it.copy(hardwareSensors = summaries) }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun discoverPhysicalAndLogicalCameras(provider: ProcessCameraProvider) {
        val backList = mutableListOf<DiscoveredCamera>()
        val frontList = mutableListOf<DiscoveredCamera>()

        for (info in provider.availableCameraInfos) {
            runCatching {
                val c2 = Camera2CameraInfo.from(info)
                val id = c2.cameraId
                val facing = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
                    ?: return@runCatching
                val focalLengths = c2.getCameraCharacteristic(
                    CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
                )
                val sensorSize = c2.getCameraCharacteristic(
                    CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
                )
                val focal = focalLengths?.firstOrNull() ?: 4.0f
                val sensorW = sensorSize?.width ?: 5.6f
                val fov = 2f * atan((sensorW / (2f * focal)).toDouble()).toFloat()

                val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                } else {
                    null
                }
                val minZ = zoomRange?.lower ?: (info.zoomState.value?.minZoomRatio ?: 1.0f)
                val maxZ = zoomRange?.upper ?: (info.zoomState.value?.maxZoomRatio ?: 8.0f)

                val entry = DiscoveredCamera(
                    cameraId = id,
                    lensFacing = facing,
                    fovScore = fov,
                    minZoomRatio = minZ,
                    maxZoomRatio = maxZ
                )
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    backList.add(entry)
                } else if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
                    frontList.add(entry)
                }
            }
        }

        discoveredBackCameras = backList
        discoveredFrontCameras = frontList

        val mainBack = backList.firstOrNull { it.cameraId == "0" } ?: backList.firstOrNull()
        primaryBackCameraId = mainBack?.cameraId

        if (mainBack != null) {
            ultraWideBackCameraId = backList
                .filter { it.cameraId != mainBack.cameraId && it.fovScore > mainBack.fovScore * 1.12f }
                .maxByOrNull { it.fovScore }
                ?.cameraId

            telephotoBackCameraId = backList
                .filter { it.cameraId != mainBack.cameraId && it.fovScore < mainBack.fovScore * 0.72f }
                .minByOrNull { it.fovScore }
                ?.cameraId
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun buildSelectorForCameraId(targetId: String?, isFront: Boolean): CameraSelector {
        val fallback = if (isFront) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        if (targetId == null) return fallback

        return CameraSelector.Builder()
            .requireLensFacing(
                if (isFront) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
            )
            .addCameraFilter { infos ->
                val matched = infos.filter { info ->
                    runCatching { Camera2CameraInfo.from(info).cameraId == targetId }.getOrDefault(false)
                }
                matched.ifEmpty { infos }
            }
            .build()
    }

    @OptIn(ExperimentalZeroShutterLag::class, ExperimentalCamera2Interop::class)
    private fun rebindUseCases(
        requestedDisplayZoom: Float? = null,
        requestedCameraZoomRatio: Float? = null
    ) {
        val provider = cameraProvider ?: return
        val lifecycleOwner = lifecycleOwnerRef ?: return
        val previewView = previewViewRef ?: return

        val state = _uiState.value
        val settings = state.settings

        val chosenCameraId = if (state.isFrontCamera) {
            state.activeCameraId ?: discoveredFrontCameras.firstOrNull()?.cameraId
        } else {
            state.activeCameraId ?: primaryBackCameraId
        }

        val baseSelector = buildSelectorForCameraId(chosenCameraId, state.isFrontCamera)

        val desiredExt = settings.resolveExtensionMode(state.captureMode)
        val extMgr = extensionsManager
        val allowExtensionForRes = settings.photoResolution != PhotoResolutionOption.RES_50M
        val useExtension = allowExtensionForRes &&
            desiredExt != ExtensionMode.NONE &&
            extMgr != null &&
            runCatching { extMgr.isExtensionAvailable(baseSelector, desiredExt) }.getOrDefault(false)

        val finalSelector = if (useExtension && extMgr != null) {
            extMgr.getExtensionEnabledCameraSelector(baseSelector, desiredExt)
        } else {
            baseSelector
        }

        val extLabel = when {
            state.captureMode == CaptureMode.PRO -> "PRO"
            state.captureMode == CaptureMode.RAW -> "RAW"
            useExtension && desiredExt == ExtensionMode.HDR -> "HDR"
            useExtension && desiredExt == ExtensionMode.NIGHT -> "NOITE"
            useExtension && desiredExt == ExtensionMode.BOKEH -> "RETRATO"
            else -> "NATIVO"
        }

        val aspectStrategy = when (settings.aspectRatio) {
            CameraAspectRatio.RATIO_3_4, CameraAspectRatio.RATIO_1_1 ->
                AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            CameraAspectRatio.RATIO_9_16, CameraAspectRatio.RATIO_FULL ->
                AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        }

        val resStrategy = when (settings.photoResolution) {
            PhotoResolutionOption.RES_12M -> ResolutionStrategy(
                Size(4000, 3000),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
            )
            PhotoResolutionOption.RES_24M -> ResolutionStrategy(
                Size(5712, 4284),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
            )
            PhotoResolutionOption.RES_50M -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
        }

        val captureResSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(resStrategy)
            .setAllowedResolutionMode(
                ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
            )
            .build()

        val previewResSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(previewResSelector)
            .build()
            .also {
                it.surfaceProvider = previewView.surfaceProvider
            }

        provider.unbindAll()

        if (!state.captureMode.isVideoMode) {
            val baseInfo = runCatching { provider.getCameraInfo(finalSelector) }.getOrNull()
            val zslSupported = !useExtension && (baseInfo?.isZslSupported == true)
            val useZsl = !useExtension &&
                !state.isFrontFlashEnabled &&
                state.captureMode != CaptureMode.RAW &&
                state.captureMode != CaptureMode.PRO &&
                settings.capturePriority == CapturePriority.SPEED &&
                zslSupported

            val captureModeFlag = when {
                useZsl -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                settings.capturePriority == CapturePriority.MAX_QUALITY ||
                    useExtension ||
                    state.captureMode == CaptureMode.RAW ||
                    state.captureMode == CaptureMode.PRO ->
                    ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                else -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            }

            val supportedFormats = if (baseInfo != null) {
                runCatching {
                    ImageCapture.getImageCaptureCapabilities(baseInfo).supportedOutputFormats
                }.getOrDefault(emptySet())
            } else {
                emptySet()
            }

            val wantRaw = state.captureMode == CaptureMode.RAW &&
                supportedFormats.contains(ImageCapture.OUTPUT_FORMAT_RAW)

            val useUltraHdr = !wantRaw &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                settings.enableUltraHdr &&
                supportedFormats.contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)

            val effectiveFlashMode = if (state.isFrontCamera) {
                if (state.isFrontFlashEnabled) ImageCapture.FLASH_MODE_SCREEN else ImageCapture.FLASH_MODE_OFF
            } else {
                state.flashMode
            }

            val captureBuilder = ImageCapture.Builder()
                .setCaptureMode(captureModeFlag)
                .setJpegQuality(settings.jpegQuality.coerceIn(80, 100))
                .setResolutionSelector(captureResSelector)

            if (wantRaw) {
                captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW)
            } else if (useUltraHdr) {
                captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
            }

            val capture = captureBuilder.build()
            if (state.isFrontCamera) {
                capture.screenFlash = screenFlashHandler
            }
            capture.flashMode = effectiveFlashMode

            imageCapture = capture
            videoCapture = null

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                finalSelector,
                preview,
                capture
            )

            val rawNotice = if (state.captureMode == CaptureMode.RAW && !wantRaw) {
                "RAW DNG indisponível nesta lente (usando JPEG)"
            } else {
                null
            }

            _uiState.update {
                it.copy(
                    activeCameraId = chosenCameraId,
                    isZslActive = useZsl,
                    isUltraHdrActive = useUltraHdr,
                    isRawActive = wantRaw,
                    isTorchOn = false,
                    isAeAfLocked = false,
                    activeExtensionLabel = if (wantRaw) "RAW DNG" else extLabel,
                    activeResolutionLabel = settings.photoResolution.label,
                    errorMessage = rawNotice
                )
            }
        } else {
            val preferredQuality = when (settings.videoResolution) {
                VideoResolutionOption.UHD_4K -> listOf(Quality.UHD, Quality.FHD, Quality.HD)
                VideoResolutionOption.FHD_1080P -> listOf(Quality.FHD, Quality.HD)
            }
            val qualitySelector = QualitySelector.fromOrderedList(
                preferredQuality,
                FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)
            )
            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()

            val videoBuilder = VideoCapture.Builder(recorder)
                .setVideoStabilizationEnabled(settings.enableVideoStabilization)

            if (settings.videoFps == 60) {
                videoBuilder.setTargetFrameRate(Range(60, 60))
            } else {
                videoBuilder.setTargetFrameRate(Range(30, 30))
            }
            val video = videoBuilder.build()

            // Also bind a lightweight ImageCapture in Video mode when supported so user can snap stills during video!
            val stillSnapshot = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setJpegQuality(95)
                .build()

            videoCapture = video

            val boundCam = runCatching {
                imageCapture = stillSnapshot
                provider.bindToLifecycle(
                    lifecycleOwner,
                    baseSelector,
                    preview,
                    video,
                    stillSnapshot
                )
            }.getOrElse {
                imageCapture = null
                provider.bindToLifecycle(
                    lifecycleOwner,
                    baseSelector,
                    preview,
                    video
                )
            }
            camera = boundCam

            val prefix = if (state.captureMode == CaptureMode.PRO_VIDEO) "PRO • " else ""
            val stabSuffix = if (settings.enableVideoStabilization) " • OIS/EIS" else ""
            _uiState.update {
                it.copy(
                    activeCameraId = chosenCameraId,
                    isZslActive = false,
                    isUltraHdrActive = false,
                    isRawActive = false,
                    isTorchOn = false,
                    isAeAfLocked = false,
                    activeExtensionLabel = "$prefix${settings.videoResolution.label} • ${settings.videoFps}fps$stabSuffix",
                    activeResolutionLabel = "",
                    errorMessage = null
                )
            }
        }

        configureHardwareCapabilities(
            initialDisplayZoom = requestedDisplayZoom,
            initialCameraZoomRatio = requestedCameraZoomRatio
        )
        if (state.captureMode == CaptureMode.PRO || state.captureMode == CaptureMode.PRO_VIDEO) {
            applyProManualSettings(state.proSettings)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun configureHardwareCapabilities(
        initialDisplayZoom: Float? = null,
        initialCameraZoomRatio: Float? = null
    ) {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val hwMin = zoomState?.minZoomRatio ?: 1.0f
        val hwMax = zoomState?.maxZoomRatio ?: 1.0f

        val isFront = _uiState.value.isFrontCamera
        val mainBack = discoveredBackCameras.firstOrNull { it.cameraId == primaryBackCameraId }
        val mainMinZoom = mainBack?.minZoomRatio ?: hwMin
        val hasLogicalUltraWide = !isFront && mainMinZoom < 0.85f
        val hasSeparateUltraWide = !isFront && !hasLogicalUltraWide && ultraWideBackCameraId != null
        val hasSeparateTele = !isFront && telephotoBackCameraId != null && (mainBack?.maxZoomRatio ?: hwMax) < 3.0f

        val uiMinZoom = when {
            isFront -> minOf(hwMin, 1.0f)
            hasLogicalUltraWide -> mainMinZoom
            hasSeparateUltraWide -> 0.6f
            else -> minOf(hwMin, 0.6f)
        }

        val uiMaxZoom = if (isFront) {
            maxOf(hwMax, 6.0f)
        } else {
            maxOf(hwMax, 30.0f)
        }

        val presets = if (isFront) {
            buildList {
                if (hwMin < 0.9f) {
                    val lbl = String.format(Locale.US, "%.1f", hwMin)
                    add(LensPreset("front_wide", hwMin, lbl, "${lbl}×", cameraZoomRatio = hwMin))
                }
                add(LensPreset("front_1x", 1.0f, "1", "1×", cameraZoomRatio = 1.0f))
                add(LensPreset("front_1_5x", 1.5f, "1.5", "1.5×", cameraZoomRatio = 1.5f))
                add(LensPreset("front_2x", 2.0f, "2", "2×", cameraZoomRatio = 2.0f))
                add(LensPreset("front_3x", 3.0f, "3", "3×", cameraZoomRatio = 3.0f))
                add(LensPreset("front_4x", 4.0f, "4", "4×", cameraZoomRatio = 4.0f, isExpandedOnly = true))
                add(LensPreset("front_6x", 6.0f, "6", "6×", cameraZoomRatio = 6.0f, isExpandedOnly = true))
            }
        } else {
            val uwZoomRatio = if (hasLogicalUltraWide) mainMinZoom else 1.0f
            val uwCamId = if (hasSeparateUltraWide) ultraWideBackCameraId else primaryBackCameraId
            val teleCamId = if (hasSeparateTele) telephotoBackCameraId else primaryBackCameraId
            val teleZoomRatio = if (hasSeparateTele) 1.0f else 3.0f

            listOf(
                LensPreset("rear_0_6x", 0.6f, ".6", "0.6×", cameraId = uwCamId, cameraZoomRatio = uwZoomRatio),
                LensPreset("rear_1x", 1.0f, "1", "1×", cameraId = primaryBackCameraId, cameraZoomRatio = 1.0f),
                LensPreset("rear_2x", 2.0f, "2", "2×", cameraId = primaryBackCameraId, cameraZoomRatio = 2.0f),
                LensPreset("rear_3x", 3.0f, "3", "3×", cameraId = teleCamId, cameraZoomRatio = teleZoomRatio),
                LensPreset("rear_10x", 10.0f, "10", "10×", cameraId = teleCamId, cameraZoomRatio = if (hasSeparateTele) 3.33f else 10.0f, isExpandedOnly = true),
                LensPreset("rear_20x", 20.0f, "20", "20×", cameraId = teleCamId, cameraZoomRatio = if (hasSeparateTele) 6.66f else 20.0f, isExpandedOnly = true),
                LensPreset("rear_30x", 30.0f, "30", "30×", cameraId = teleCamId, cameraZoomRatio = if (hasSeparateTele) 10.0f else 30.0f, isExpandedOnly = true)
            )
        }

        val expState = cam.cameraInfo.exposureState
        val evRange = expState.exposureCompensationRange
        val evStep = expState.exposureCompensationStep.toFloat()

        var isoMin = 50
        var isoMax = 3200
        var shutterMinNs = 125_000L
        var shutterMaxNs = 500_000_000L
        var minFocusDist = 0f

        runCatching {
            val c2Info = Camera2CameraInfo.from(cam.cameraInfo)
            c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { r ->
                isoMin = r.lower
                isoMax = r.upper
            }
            c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { r ->
                shutterMinNs = r.lower.coerceAtLeast(100_000L)
                shutterMaxNs = r.upper.coerceAtMost(2_000_000_000L)
            }
            c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?.let { d ->
                minFocusDist = d
            }
        }

        val targetDispZoom = initialDisplayZoom ?: 1.0f
        val targetCamRatio = initialCameraZoomRatio ?: targetDispZoom.coerceIn(hwMin, hwMax)

        _uiState.update {
            it.copy(
                minZoom = uiMinZoom,
                maxZoom = uiMaxZoom,
                hardwareMaxZoom = hwMax,
                targetZoom = targetDispZoom,
                softwareZoomScale = 1.0f,
                lensPresets = presets,
                evIndex = 0,
                evMin = evRange.lower,
                evMax = evRange.upper,
                evStep = evStep,
                isoMin = isoMin,
                isoMax = isoMax,
                shutterMinNs = shutterMinNs,
                shutterMaxNs = shutterMaxNs,
                minFocusDistance = minFocusDist
            )
        }
        applyCameraZoomInternal(displayZoom = targetDispZoom, cameraZoomRequest = targetCamRatio)
    }

    fun selectLensPreset(preset: LensPreset) {
        val state = _uiState.value
        val targetCamId = preset.cameraId
        if (!state.isFrontCamera && !state.isRecording && targetCamId != null && targetCamId != state.activeCameraId) {
            _uiState.update { it.copy(activeCameraId = targetCamId, targetZoom = preset.displayZoom) }
            rebindUseCases(
                requestedDisplayZoom = preset.displayZoom,
                requestedCameraZoomRatio = preset.cameraZoomRatio
            )
            return
        }
        applyCameraZoomInternal(
            displayZoom = preset.displayZoom,
            cameraZoomRequest = preset.cameraZoomRatio
        )
    }

    fun applyZoom(requestedDisplayZoom: Float) {
        val state = _uiState.value
        val clampedDisplay = requestedDisplayZoom.coerceIn(state.minZoom, state.maxZoom)

        if (!state.isFrontCamera && !state.isRecording) {
            val uwPreset = state.lensPresets.firstOrNull { it.displayZoom < 0.8f }
            val mainCamId = primaryBackCameraId
            if (uwPreset?.cameraId != null && mainCamId != null && uwPreset.cameraId != mainCamId) {
                if (clampedDisplay < 0.92f && state.activeCameraId != uwPreset.cameraId) {
                    _uiState.update { it.copy(activeCameraId = uwPreset.cameraId, targetZoom = clampedDisplay) }
                    rebindUseCases(
                        requestedDisplayZoom = clampedDisplay,
                        requestedCameraZoomRatio = (clampedDisplay / 0.6f).coerceAtLeast(1.0f)
                    )
                    return
                } else if (clampedDisplay >= 0.98f && state.activeCameraId == uwPreset.cameraId) {
                    _uiState.update { it.copy(activeCameraId = mainCamId, targetZoom = clampedDisplay) }
                    rebindUseCases(
                        requestedDisplayZoom = clampedDisplay,
                        requestedCameraZoomRatio = clampedDisplay
                    )
                    return
                }
            }

            if (uwPreset?.cameraId != null &&
                uwPreset.cameraId != mainCamId &&
                state.activeCameraId == uwPreset.cameraId
            ) {
                val mappedRatio = (clampedDisplay / 0.6f).coerceAtLeast(1.0f)
                applyCameraZoomInternal(displayZoom = clampedDisplay, cameraZoomRequest = mappedRatio)
                return
            }
        }

        applyCameraZoomInternal(displayZoom = clampedDisplay, cameraZoomRequest = clampedDisplay)
    }

    fun stepZoomByVolumeKey(zoomIn: Boolean) {
        val cur = _uiState.value.targetZoom
        val factor = if (zoomIn) 1.15f else (1f / 1.15f)
        applyZoom(cur * factor)
    }

    private fun applyCameraZoomInternal(displayZoom: Float, cameraZoomRequest: Float) {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val hwMin = zoomState?.minZoomRatio ?: 1.0f
        val hwMax = zoomState?.maxZoomRatio ?: _uiState.value.hardwareMaxZoom

        val hwZoom = cameraZoomRequest.coerceIn(hwMin, hwMax)
        cam.cameraControl.setZoomRatio(hwZoom)

        val swScale = if (cameraZoomRequest > hwMax && hwMax > 0f) {
            cameraZoomRequest / hwMax
        } else {
            1.0f
        }

        _uiState.update {
            it.copy(
                targetZoom = displayZoom,
                hardwareMaxZoom = hwMax,
                softwareZoomScale = swScale
            )
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun updateProSettings(transform: (ProManualSettings) -> ProManualSettings) {
        val next = transform(_uiState.value.proSettings)
        _uiState.update { it.copy(proSettings = next) }
        applyProManualSettings(next)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyProManualSettings(pro: ProManualSettings) {
        val cam = camera ?: return
        val state = _uiState.value
        val c2Control = Camera2CameraControl.from(cam.cameraControl)

        val builder = CaptureRequestOptions.Builder()

        if (!pro.isAutoIso || !pro.isAutoShutter) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_OFF
            )
            builder.setCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                pro.iso.coerceIn(state.isoMin, state.isoMax)
            )
            builder.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                pro.shutterNs.coerceIn(state.shutterMinNs, state.shutterMaxNs)
            )
        } else {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_ON
            )
        }

        if (!pro.isAutoFocus && state.minFocusDistance > 0f) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_OFF
            )
            builder.setCaptureRequestOption(
                CaptureRequest.LENS_FOCUS_DISTANCE,
                pro.focusDistance.coerceIn(0f, state.minFocusDistance)
            )
        } else {
            val afMode = if (state.captureMode.isVideoMode) {
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            } else {
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            }
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, afMode)
        }

        builder.setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_MODE,
            pro.whiteBalance.awbMode
        )

        c2Control.setCaptureRequestOptions(builder.build())
    }

    fun setExposureCompensation(index: Int) {
        val cam = camera ?: return
        val clamped = index.coerceIn(_uiState.value.evMin, _uiState.value.evMax)
        cam.cameraControl.setExposureCompensationIndex(clamped)
        _uiState.update { it.copy(evIndex = clamped) }
    }

    fun toggleCamera() {
        if (_uiState.value.isRecording) return
        _uiState.update {
            val nextFront = !it.isFrontCamera
            it.copy(
                isFrontCamera = nextFront,
                activeCameraId = if (nextFront) discoveredFrontCameras.firstOrNull()?.cameraId else primaryBackCameraId
            )
        }
        rebindUseCases()
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (_uiState.value.isRecording || _uiState.value.captureMode == mode) return
        _uiState.update { it.copy(captureMode = mode) }
        rebindUseCases()
    }

    fun setPhotoResolution(option: PhotoResolutionOption) {
        if (_uiState.value.settings.photoResolution == option) return
        updateSettings({ it.copy(photoResolution = option) }, needsRebind = true)
    }

    fun updateSettings(transform: (CameraSettings) -> CameraSettings, needsRebind: Boolean = true) {
        if (_uiState.value.isRecording) return
        val updated = transform(_uiState.value.settings)
        _uiState.update { it.copy(settings = updated) }
        CameraPreferencesStore.save(context, updated)
        if (needsRebind) {
            rebindUseCases()
        }
    }

    fun cycleAspectRatio() {
        val order = CameraAspectRatio.entries
        val current = _uiState.value.settings.aspectRatio
        val next = order[(order.indexOf(current) + 1) % order.size]
        updateSettings({ it.copy(aspectRatio = next) }, needsRebind = true)
    }

    fun cycleTimer() {
        val next = when (_uiState.value.settings.timerSeconds) {
            0 -> 3
            3 -> 5
            5 -> 10
            else -> 0
        }
        updateSettings({ it.copy(timerSeconds = next) }, needsRebind = false)
    }

    fun cycleFlashOrTorch() {
        val state = _uiState.value
        if (state.captureMode.isVideoMode) {
            if (!state.isFrontCamera) {
                val nextTorch = !state.isTorchOn
                camera?.cameraControl?.enableTorch(nextTorch)
                _uiState.update { it.copy(isTorchOn = nextTorch) }
            }
            return
        }

        if (state.isFrontCamera) {
            val nextFrontFlash = !state.isFrontFlashEnabled
            _uiState.update { it.copy(isFrontFlashEnabled = nextFrontFlash) }
            imageCapture?.let { cap ->
                cap.screenFlash = screenFlashHandler
                cap.flashMode = if (nextFrontFlash) ImageCapture.FLASH_MODE_SCREEN else ImageCapture.FLASH_MODE_OFF
            }
            return
        }

        val next = when (state.flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_OFF
        }
        imageCapture?.flashMode = next
        _uiState.update { it.copy(flashMode = next) }
    }

    fun tapToFocus(x: Float, y: Float, lockAeAf: Boolean = false) {
        val cam = camera ?: return
        val previewView = previewViewRef ?: return
        val factory = previewView.meteringPointFactory
        val point = factory.createPoint(x, y)
        val builder = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
        if (lockAeAf) {
            builder.disableAutoCancel()
        } else {
            builder.setAutoCancelDuration(4, TimeUnit.SECONDS)
        }
        cam.cameraControl.startFocusAndMetering(builder.build())
        _uiState.update { it.copy(isAeAfLocked = lockAeAf) }
    }

    fun unlockAeAf() {
        camera?.cameraControl?.cancelFocusAndMetering()
        _uiState.update { it.copy(isAeAfLocked = false) }
    }

    fun handleHardwareShutterAction(onCapturedFlash: () -> Unit) {
        if (!_uiState.value.captureMode.isVideoMode) {
            triggerPhotoCapture(onCapturedFlash)
        } else {
            toggleVideoRecording()
        }
    }

    fun triggerPhotoCapture(onCapturedFlash: () -> Unit) {
        val timerSecs = _uiState.value.settings.timerSeconds
        if (timerSecs <= 0 || _uiState.value.isRecording) {
            takePhotoNow(onCapturedFlash)
            return
        }
        if (timerJob?.isActive == true) {
            timerJob?.cancel()
            _uiState.update { it.copy(countdownRemaining = 0) }
            return
        }
        timerJob = scope.launch {
            for (sec in timerSecs downTo 1) {
                _uiState.update { it.copy(countdownRemaining = sec) }
                delay(1000L)
            }
            _uiState.update { it.copy(countdownRemaining = 0) }
            takePhotoNow(onCapturedFlash)
        }
    }

    private fun takePhotoNow(onCapturedFlash: () -> Unit) {
        val capture = imageCapture ?: return
        val startMs = System.currentTimeMillis()
        val state = _uiState.value

        onCapturedFlash()

        if (state.isRawActive) {
            val outputOptions = ImageSaver.createRawOutputOptions(context)
            capture.takePicture(
                outputOptions,
                cameraExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        val elapsed = System.currentTimeMillis() - startMs
                        _uiState.update {
                            it.copy(
                                lastCapturedUri = outputFileResults.savedUri ?: it.lastCapturedUri,
                                lastCaptureLatencyMs = elapsed,
                                errorMessage = null
                            )
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        _uiState.update {
                            it.copy(errorMessage = "Erro ao salvar RAW: ${exception.message}")
                        }
                    }
                }
            )
            return
        }

        val swScale = state.softwareZoomScale
        val shouldMirror = state.isFrontCamera && state.settings.mirrorFrontCamera
        val ratio = state.settings.aspectRatio
        val resOption = state.settings.photoResolution
        val quality = state.settings.jpegQuality

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val captureElapsed = System.currentTimeMillis() - startMs
                    scope.launch(Dispatchers.IO) {
                        val result = ImageSaver.saveCapturedImage(
                            context = context,
                            imageProxy = image,
                            softwareZoomScale = swScale,
                            mirrorHorizontally = shouldMirror,
                            aspectRatio = ratio,
                            photoResolution = resOption,
                            jpegQuality = quality
                        )
                        _uiState.update {
                            it.copy(
                                lastCapturedUri = result.uri ?: it.lastCapturedUri,
                                lastCapturedThumbnail = result.thumbnail ?: it.lastCapturedThumbnail,
                                lastCaptureLatencyMs = captureElapsed,
                                activeResolutionLabel = if (it.captureMode.isVideoMode) ""
                                else (result.finalMegapixelsLabel ?: it.activeResolutionLabel),
                                errorMessage = null
                            )
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    _uiState.update {
                        it.copy(errorMessage = "Erro ao capturar: ${exception.message}")
                    }
                }
            }
        )
    }

    fun togglePauseVideoRecording() {
        val current = activeRecording ?: return
        if (_uiState.value.isRecordingPaused) {
            current.resume()
            _uiState.update { it.copy(isRecordingPaused = false) }
        } else {
            current.pause()
            _uiState.update { it.copy(isRecordingPaused = true) }
        }
    }

    @SuppressLint("MissingPermission")
    fun toggleVideoRecording() {
        val video = videoCapture ?: return
        val current = activeRecording
        if (current != null) {
            current.stop()
            activeRecording = null
            _uiState.update {
                it.copy(isRecording = false, isRecordingPaused = false, recordingSeconds = 0L)
            }
            return
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "S26_VID_$timestamp.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/S26Camera"
                )
            }
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
            .setContentValues(contentValues)
            .build()

        activeRecording = video.output
            .prepareRecording(context, outputOptions)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        _uiState.update {
                            it.copy(isRecording = true, isRecordingPaused = false, recordingSeconds = 0L)
                        }
                    }
                    is VideoRecordEvent.Pause -> {
                        _uiState.update { it.copy(isRecordingPaused = true) }
                    }
                    is VideoRecordEvent.Resume -> {
                        _uiState.update { it.copy(isRecordingPaused = false) }
                    }
                    is VideoRecordEvent.Status -> {
                        val secs = TimeUnit.NANOSECONDS.toSeconds(
                            event.recordingStats.recordedDurationNanos
                        )
                        _uiState.update { it.copy(recordingSeconds = secs) }
                    }
                    is VideoRecordEvent.Finalize -> {
                        activeRecording = null
                        if (!event.hasError()) {
                            _uiState.update {
                                it.copy(
                                    isRecording = false,
                                    isRecordingPaused = false,
                                    recordingSeconds = 0L,
                                    lastCapturedUri = event.outputResults.outputUri
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isRecording = false,
                                    isRecordingPaused = false,
                                    recordingSeconds = 0L,
                                    errorMessage = "Erro na gravação: ${event.error}"
                                )
                            }
                        }
                    }
                }
            }
    }

    fun shutdown() {
        timerJob?.cancel()
        activeRecording?.stop()
        cameraExecutor.shutdown()
    }
}
