package com.s26camera.app.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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

enum class CaptureMode {
    PHOTO,
    VIDEO
}

data class CameraUiState(
    val isFrontCamera: Boolean = true,
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val targetZoom: Float = 1.0f,
    val minZoom: Float = 1.0f,
    val maxZoom: Float = 6.0f,
    val hardwareMaxZoom: Float = 1.0f,
    val softwareZoomScale: Float = 1.0f,
    val isZslActive: Boolean = false,
    val flashMode: Int = ImageCapture.FLASH_MODE_OFF,
    val mirrorFrontCamera: Boolean = true,
    val isRecording: Boolean = false,
    val recordingSeconds: Long = 0L,
    val lastCapturedUri: Uri? = null,
    val lastCaptureLatencyMs: Long? = null,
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
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var previewViewRef: PreviewView? = null
    private var lifecycleOwnerRef: LifecycleOwner? = null

    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        lifecycleOwnerRef = lifecycleOwner
        previewViewRef = previewView

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            rebindUseCases()
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(ExperimentalZeroShutterLag::class)
    private fun rebindUseCases() {
        val provider = cameraProvider ?: return
        val lifecycleOwner = lifecycleOwnerRef ?: return
        val previewView = previewViewRef ?: return

        val state = _uiState.value
        val selector = if (state.isFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .build()
            .also {
                it.surfaceProvider = previewView.surfaceProvider
            }

        provider.unbindAll()

        val useCases = mutableListOf<androidx.camera.core.UseCase>(preview)

        if (state.captureMode == CaptureMode.PHOTO) {
            // Check ZSL support on a quick bind or prefer ZSL on modern S26+ hardware
            val zslSupported = try {
                val cameraInfo = provider.getCameraInfo(selector)
                cameraInfo.isZslSupported
            } catch (_: Exception) {
                false
            }

            val captureModeFlag = if (zslSupported) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
            } else {
                ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            }

            val capture = ImageCapture.Builder()
                .setCaptureMode(captureModeFlag)
                .setFlashMode(state.flashMode)
                .setResolutionSelector(resolutionSelector)
                .build()

            imageCapture = capture
            videoCapture = null
            useCases.add(capture)

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                selector,
                *useCases.toTypedArray()
            )

            _uiState.update { it.copy(isZslActive = zslSupported) }
        } else {
            val qualitySelector = QualitySelector.fromOrderedList(
                listOf(Quality.UHD, Quality.FHD, Quality.HD),
                FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)
            )
            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()
            val video = VideoCapture.withOutput(recorder)

            videoCapture = video
            imageCapture = null
            useCases.add(video)

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                selector,
                *useCases.toTypedArray()
            )
            _uiState.update { it.copy(isZslActive = false) }
        }

        configureZoomBounds()
    }

    private fun configureZoomBounds() {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val hwMin = zoomState?.minZoomRatio ?: 1.0f
        val hwMax = zoomState?.maxZoomRatio ?: 1.0f

        // On Samsung front cameras, HAL often caps hwMax at 1.0f.
        // We guarantee at least 6.0x zoom via seamless hybrid HW + SW crop.
        val effectiveMax = if (_uiState.value.isFrontCamera) {
            maxOf(hwMax, 6.0f)
        } else {
            maxOf(hwMax, 10.0f)
        }

        _uiState.update {
            it.copy(
                minZoom = hwMin,
                maxZoom = effectiveMax,
                hardwareMaxZoom = hwMax,
                targetZoom = 1.0f.coerceIn(hwMin, effectiveMax),
                softwareZoomScale = 1.0f
            )
        }
        applyZoom(1.0f)
    }

    fun applyZoom(requestedZoom: Float) {
        val cam = camera ?: return
        val state = _uiState.value
        val clamped = requestedZoom.coerceIn(state.minZoom, state.maxZoom)

        val hwZoom = clamped.coerceAtMost(state.hardwareMaxZoom)
        cam.cameraControl.setZoomRatio(hwZoom)

        // If requested zoom exceeds what the Samsung HAL provides (e.g. front camera > 1.0x),
        // apply smooth software magnification on preview + center-crop on capture.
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

    fun cycleFlashMode() {
        val next = when (_uiState.value.flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_OFF
        }
        imageCapture?.flashMode = next
        _uiState.update { it.copy(flashMode = next) }
    }

    fun toggleMirrorFront() {
        _uiState.update { it.copy(mirrorFrontCamera = !it.mirrorFrontCamera) }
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
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    fun takePhoto(onCapturedFlash: () -> Unit) {
        val capture = imageCapture ?: return
        val startMs = System.currentTimeMillis()
        val swScale = _uiState.value.softwareZoomScale
        val shouldMirror = _uiState.value.isFrontCamera && _uiState.value.mirrorFrontCamera

        onCapturedFlash()

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val captureElapsed = System.currentTimeMillis() - startMs
                    scope.launch(Dispatchers.IO) {
                        val savedUri = ImageSaver.saveCapturedImage(
                            context = context,
                            imageProxy = image,
                            softwareZoomScale = swScale,
                            mirrorHorizontally = shouldMirror
                        )
                        _uiState.update {
                            it.copy(
                                lastCapturedUri = savedUri ?: it.lastCapturedUri,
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
        activeRecording?.stop()
        cameraExecutor.shutdown()
    }
}
