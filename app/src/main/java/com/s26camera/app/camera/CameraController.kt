package com.s26camera.app.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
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

data class CameraUiState(
    val isFrontCamera: Boolean = true,
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val settings: CameraSettings = CameraSettings(),
    val proSettings: ProManualSettings = ProManualSettings(),
    val isoMin: Int = 50,
    val isoMax: Int = 3200,
    val shutterMinNs: Long = 125_000L,      // 1/8000s
    val shutterMaxNs: Long = 500_000_000L,  // 0.5s
    val minFocusDistance: Float = 0f,
    val targetZoom: Float = 1.0f,
    val minZoom: Float = 1.0f,
    val maxZoom: Float = 6.0f,
    val hardwareMaxZoom: Float = 1.0f,
    val softwareZoomScale: Float = 1.0f,
    val lensPresets: List<LensPreset> = emptyList(),
    val activeExtensionLabel: String = "NATIVO",
    val isZslActive: Boolean = false,
    val isUltraHdrActive: Boolean = false,
    val isRawActive: Boolean = false,
    val flashMode: Int = ImageCapture.FLASH_MODE_OFF,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0.1f,
    val countdownRemaining: Int = 0,
    val isRecording: Boolean = false,
    val recordingSeconds: Long = 0L,
    val lastCapturedUri: Uri? = null,
    val lastCapturedThumbnail: Bitmap? = null,
    val lastCaptureLatencyMs: Long? = null,
    val activeResolutionLabel: String = "",
    val errorMessage: String? = null
)

class CameraController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _uiState = MutableStateFlow(CameraUiState())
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

    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        lifecycleOwnerRef = lifecycleOwner
        previewViewRef = previewView

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = providerFuture.get()
            cameraProvider = provider

            val extFuture = ExtensionsManager.getInstanceAsync(context, provider)
            extFuture.addListener({
                extensionsManager = runCatching { extFuture.get() }.getOrNull()
                rebindUseCases()
            }, ContextCompat.getMainExecutor(context))
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(ExperimentalZeroShutterLag::class)
    private fun rebindUseCases() {
        val provider = cameraProvider ?: return
        val lifecycleOwner = lifecycleOwnerRef ?: return
        val previewView = previewViewRef ?: return

        val state = _uiState.value
        val settings = state.settings

        val baseSelector = if (state.isFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        val desiredExt = settings.resolveExtensionMode(state.captureMode)
        val extMgr = extensionsManager
        val useExtension = desiredExt != ExtensionMode.NONE &&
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
            PhotoResolutionOption.STANDARD_12M -> ResolutionStrategy(
                Size(4000, 3000),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
            )
            PhotoResolutionOption.MAX_SENSOR -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
        }

        val captureResSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(resStrategy)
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

            val captureBuilder = ImageCapture.Builder()
                .setCaptureMode(captureModeFlag)
                .setFlashMode(state.flashMode)
                .setJpegQuality(settings.jpegQuality.coerceIn(80, 100))
                .setResolutionSelector(captureResSelector)

            if (wantRaw) {
                captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW)
            } else if (useUltraHdr) {
                captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
            }

            val capture = captureBuilder.build()
            imageCapture = capture
            videoCapture = null

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                finalSelector,
                preview,
                capture
            )

            val resLabel = capture.resolutionInfo?.resolution?.let { size ->
                val mp = (size.width * size.height) / 1_000_000f
                String.format(Locale.US, "%.0fMP", mp)
            } ?: ""

            val rawNotice = if (state.captureMode == CaptureMode.RAW && !wantRaw) {
                "RAW DNG indisponível nesta lente (usando JPEG)"
            } else {
                null
            }

            _uiState.update {
                it.copy(
                    isZslActive = useZsl,
                    isUltraHdrActive = useUltraHdr,
                    isRawActive = wantRaw,
                    activeExtensionLabel = if (wantRaw) "RAW DNG" else extLabel,
                    activeResolutionLabel = resLabel,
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
            if (settings.videoFps == 60) {
                videoBuilder.setTargetFrameRate(Range(60, 60))
            } else {
                videoBuilder.setTargetFrameRate(Range(30, 30))
            }
            val video = videoBuilder.build()

            videoCapture = video
            imageCapture = null

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                baseSelector,
                preview,
                video
            )

            val prefix = if (state.captureMode == CaptureMode.PRO_VIDEO) "PRO • " else ""
            _uiState.update {
                it.copy(
                    isZslActive = false,
                    isUltraHdrActive = false,
                    isRawActive = false,
                    activeExtensionLabel = "$prefix${settings.videoResolution.label} • ${settings.videoFps}fps",
                    activeResolutionLabel = "",
                    errorMessage = null
                )
            }
        }

        configureHardwareCapabilities()
        if (state.captureMode == CaptureMode.PRO || state.captureMode == CaptureMode.PRO_VIDEO) {
            applyProManualSettings(state.proSettings)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun configureHardwareCapabilities() {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val hwMin = zoomState?.minZoomRatio ?: 1.0f
        val hwMax = zoomState?.maxZoomRatio ?: 1.0f

        val isFront = _uiState.value.isFrontCamera
        val effectiveMax = if (isFront) {
            maxOf(hwMax, 6.0f)
        } else {
            maxOf(hwMax, 30.0f)
        }

        val presets = buildList {
            if (isFront) {
                if (hwMin < 0.9f) add(LensPreset(hwMin, String.format(Locale.US, "%.1f", hwMin)))
                add(LensPreset(1.0f, "1"))
                add(LensPreset(1.5f, "1.5"))
                add(LensPreset(2.0f, "2"))
                add(LensPreset(3.0f, "3"))
                add(LensPreset(4.0f, "4"))
            } else {
                if (hwMin <= 0.7f) add(LensPreset(hwMin, ".6"))
                add(LensPreset(1.0f, "1"))
                add(LensPreset(2.0f, "2"))
                if (effectiveMax >= 3.0f) add(LensPreset(3.0f, "3"))
                if (effectiveMax >= 10.0f) add(LensPreset(10.0f, "10"))
                if (effectiveMax >= 20.0f) add(LensPreset(20.0f, "20"))
                if (effectiveMax >= 30.0f) add(LensPreset(30.0f, "30"))
            }
        }

        val expState = cam.cameraInfo.exposureState
        val evRange = expState.exposureCompensationRange
        val evStep = expState.exposureCompensationStep.toFloat()

        // Query Camera2 manual ISO / Shutter / Focus limits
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

        _uiState.update {
            it.copy(
                minZoom = hwMin,
                maxZoom = effectiveMax,
                hardwareMaxZoom = hwMax,
                targetZoom = 1.0f.coerceIn(hwMin, effectiveMax),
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
        applyZoom(1.0f)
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

        c2Control.setCaptureRequestOptions(builder.build())
    }

    fun applyZoom(requestedZoom: Float) {
        val cam = camera ?: return
        val state = _uiState.value
        val clamped = requestedZoom.coerceIn(state.minZoom, state.maxZoom)

        val hwZoom = clamped.coerceAtMost(state.hardwareMaxZoom)
        cam.cameraControl.setZoomRatio(hwZoom)

        val swScale = if (clamped > state.hardwareMaxZoom && state.hardwareMaxZoom > 0f) {
            clamped / state.hardwareMaxZoom
        } else {
            1.0f
        }

        _uiState.update {
            it.copy(
                targetZoom = clamped,
                softwareZoomScale = swScale
            )
        }
    }

    fun setExposureCompensation(index: Int) {
        val cam = camera ?: return
        val clamped = index.coerceIn(_uiState.value.evMin, _uiState.value.evMax)
        cam.cameraControl.setExposureCompensationIndex(clamped)
        _uiState.update { it.copy(evIndex = clamped) }
    }

    fun toggleCamera() {
        if (_uiState.value.isRecording) return
        _uiState.update { it.copy(isFrontCamera = !it.isFrontCamera) }
        rebindUseCases()
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (_uiState.value.isRecording || _uiState.value.captureMode == mode) return
        _uiState.update { it.copy(captureMode = mode) }
        rebindUseCases()
    }

    fun cyclePhotoResolution() {
        val next = when (_uiState.value.settings.photoResolution) {
            PhotoResolutionOption.STANDARD_12M -> PhotoResolutionOption.MAX_SENSOR
            PhotoResolutionOption.MAX_SENSOR -> PhotoResolutionOption.STANDARD_12M
        }
        updateSettings({ it.copy(photoResolution = next) }, needsRebind = true)
    }

    fun updateSettings(transform: (CameraSettings) -> CameraSettings, needsRebind: Boolean = true) {
        if (_uiState.value.isRecording) return
        _uiState.update { it.copy(settings = transform(it.settings)) }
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

    fun cycleFlashMode() {
        val next = when (_uiState.value.flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_OFF
        }
        imageCapture?.flashMode = next
        _uiState.update { it.copy(flashMode = next) }
    }

    fun tapToFocus(x: Float, y: Float) {
        val cam = camera ?: return
        val previewView = previewViewRef ?: return
        val factory = previewView.meteringPointFactory
        val point = factory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
            .setAutoCancelDuration(4, TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    fun triggerPhotoCapture(onCapturedFlash: () -> Unit) {
        val timerSecs = _uiState.value.settings.timerSeconds
        if (timerSecs <= 0) {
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
                            jpegQuality = quality
                        )
                        _uiState.update {
                            it.copy(
                                lastCapturedUri = result.uri ?: it.lastCapturedUri,
                                lastCapturedThumbnail = result.thumbnail ?: it.lastCapturedThumbnail,
                                lastCaptureLatencyMs = captureElapsed,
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

    @SuppressLint("MissingPermission")
    fun toggleVideoRecording() {
        val video = videoCapture ?: return
        val current = activeRecording
        if (current != null) {
            current.stop()
            activeRecording = null
            _uiState.update { it.copy(isRecording = false, recordingSeconds = 0L) }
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
                        _uiState.update { it.copy(isRecording = true, recordingSeconds = 0L) }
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
                                    recordingSeconds = 0L,
                                    lastCapturedUri = event.outputResults.outputUri
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isRecording = false,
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
