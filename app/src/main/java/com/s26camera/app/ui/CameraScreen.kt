package com.s26camera.app.ui

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.ViewGroup
import androidx.camera.core.ImageCapture
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.s26camera.app.camera.CameraAspectRatio
import com.s26camera.app.camera.CameraController
import com.s26camera.app.camera.CaptureMode
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

@Composable
fun CameraScreen(controller: CameraController) {
    val uiState by controller.uiState.collectAsState()
    val settings = uiState.settings
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    var showShutterFlash by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var showEvSlider by remember { mutableStateOf(false) }
    var showZoomSlider by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var tiltDegrees by remember { mutableFloatStateOf(0f) }

    val animatedSwScale by animateFloatAsState(
        targetValue = uiState.softwareZoomScale,
        label = "swZoomScale"
    )

    // Horizon level sensor
    DisposableEffect(settings.showLevel) {
        if (!settings.showLevel) {
            onDispose { }
        } else {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val x = event.values[0]
                    val y = event.values[1]
                    val angle = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
                    tiltDegrees = angle
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            if (accel != null) {
                sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
            }
            onDispose {
                sensorManager.unregisterListener(listener)
            }
        }
    }

    LaunchedEffect(showShutterFlash) {
        if (showShutterFlash) {
            delay(90)
            showShutterFlash = false
        }
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(3500)
            focusPoint = null
            showEvSlider = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Aspect-ratio matched Viewfinder Container
        val previewModifier = when (settings.aspectRatio) {
            CameraAspectRatio.RATIO_3_4 -> Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .align(Alignment.Center)
            CameraAspectRatio.RATIO_1_1 -> Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .align(Alignment.Center)
            CameraAspectRatio.RATIO_9_16 -> Modifier
                .fillMaxWidth()
                .aspectRatio(9f / 16f)
                .align(Alignment.Center)
            CameraAspectRatio.RATIO_FULL -> Modifier.fillMaxSize()
        }

        Box(
            modifier = previewModifier
                .clipToBounds()
                .pointerInput(uiState.minZoom, uiState.maxZoom) {
                    detectTransformGestures { _, _, zoomChange, _ ->
                        if (abs(zoomChange - 1f) > 0.005f) {
                            controller.applyZoom(uiState.targetZoom * zoomChange)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        focusPoint = offset
                        showEvSlider = uiState.evMax > uiState.evMin
                        controller.tapToFocus(offset.x, offset.y)
                    }
                }
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = animatedSwScale
                        scaleY = animatedSwScale
                    },
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        controller.bindCamera(lifecycleOwner, this)
                    }
                }
            )

            // 3x3 Rule-of-Thirds Grid Overlay
            if (settings.showGrid) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val lineColor = Color.White.copy(alpha = 0.28f)
                    val stroke = 1.dp.toPx()
                    val thirdW = size.width / 3f
                    val thirdH = size.height / 3f
                    drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), stroke)
                    drawLine(lineColor, Offset(thirdW * 2, 0f), Offset(thirdW * 2, size.height), stroke)
                    drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), stroke)
                    drawLine(lineColor, Offset(0f, thirdH * 2), Offset(size.width, thirdH * 2), stroke)
                }
            }

            // Horizon Level Indicator
            if (settings.showLevel) {
                val isLevel = abs(tiltDegrees) < 1.5f
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .width(88.dp)
                        .height(2.dp)
                        .graphicsLayer { rotationZ = -tiltDegrees }
                        .background(if (isLevel) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.55f))
                )
            }

            // Focus Ring
            focusPoint?.let { point ->
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (point.x - 36.dp.toPx()).roundToInt(),
                                (point.y - 36.dp.toPx()).roundToInt()
                            )
                        }
                        .size(72.dp)
                        .border(2.dp, Color(0xFFFFD60A), CircleShape)
                )
            }

            // Shutter Visual Flash
            AnimatedVisibility(
                visible = showShutterFlash,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = 0.35f))
                )
            }

            // Countdown Overlay
            if (uiState.countdownRemaining > 0) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${uiState.countdownRemaining}",
                        color = Color(0xFFFFD60A),
                        fontSize = 72.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // Top Quick Controls Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Settings
                IconButton(
                    onClick = { showSettingsSheet = true },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Configurações",
                        tint = Color.White
                    )
                }

                // Flash (Rear)
                if (!uiState.isFrontCamera && uiState.captureMode != CaptureMode.VIDEO) {
                    IconButton(
                        onClick = { controller.cycleFlashMode() },
                        modifier = Modifier.size(38.dp)
                    ) {
                        val icon = when (uiState.flashMode) {
                            ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                            ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                            else -> Icons.Default.FlashOff
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = "Flash",
                            tint = if (uiState.flashMode == ImageCapture.FLASH_MODE_OFF) Color.White
                            else Color(0xFFFFD60A)
                        )
                    }
                }

                // Timer
                if (uiState.captureMode != CaptureMode.VIDEO) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { controller.cycleTimer() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = "Timer",
                            tint = if (settings.timerSeconds > 0) Color(0xFFFFD60A) else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        if (settings.timerSeconds > 0) {
                            Text(
                                text = "${settings.timerSeconds}s",
                                color = Color(0xFFFFD60A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Aspect Ratio Pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { controller.cycleAspectRatio() }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = settings.aspectRatio.label,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Quality / Telemetry Pill
                val badge = buildString {
                    if (uiState.activeResolutionLabel.isNotEmpty()) {
                        append(uiState.activeResolutionLabel)
                        append(" • ")
                    }
                    append(if (uiState.isZslActive) "ZSL" else uiState.activeExtensionLabel)
                    if (uiState.isUltraHdrActive) append(" • U-HDR")
                    uiState.lastCaptureLatencyMs?.let { append(" • ${it}ms") }
                }
                Box(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = badge,
                        color = Color(0xFFFFD60A),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Recording Timer
        if (uiState.isRecording) {
            val mins = uiState.recordingSeconds / 60
            val secs = uiState.recordingSeconds % 60
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 58.dp)
                    .background(Color(0xFFD32F2F), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = String.format(Locale.US, "REC %02d:%02d", mins, secs),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Bottom Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.62f))
                .navigationBarsPadding()
                .padding(top = 10.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Exposure Compensation (EV) Slider after tap-to-focus
            AnimatedVisibility(visible = showEvSlider && uiState.evMax > uiState.evMin) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val evValue = uiState.evIndex * uiState.evStep
                    Text(
                        text = String.format(Locale.US, "EV %+.1f", evValue),
                        color = Color(0xFFFFD60A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(56.dp)
                    )
                    Slider(
                        value = uiState.evIndex.toFloat(),
                        onValueChange = { controller.setExposureCompensation(it.roundToInt()) },
                        valueRange = uiState.evMin.toFloat()..uiState.evMax.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFFD60A),
                            activeTrackColor = Color(0xFFFFD60A),
                            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Fine Zoom Slider
            AnimatedVisibility(visible = showZoomSlider) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1fx", uiState.targetZoom),
                        color = Color(0xFFFFD60A),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(44.dp)
                    )
                    Slider(
                        value = uiState.targetZoom,
                        onValueChange = { controller.applyZoom(it) },
                        valueRange = uiState.minZoom..uiState.maxZoom,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFFD60A),
                            activeTrackColor = Color(0xFFFFD60A),
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Lens / Zoom Preset Pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                uiState.lensPresets.forEach { preset ->
                    val isSelected = abs(uiState.targetZoom - preset.zoomRatio) < 0.14f
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isSelected) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.16f)
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                controller.applyZoom(preset.zoomRatio)
                                showZoomSlider = isSelected && !showZoomSlider
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = preset.label,
                            color = if (isSelected) Color.Black else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Mode Carousel
            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CaptureMode.entries.forEach { mode ->
                    CaptureModeChip(
                        label = mode.label,
                        selected = uiState.captureMode == mode,
                        onClick = { controller.setCaptureMode(mode) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Shutter Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Gallery
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                val uri = uiState.lastCapturedUri
                                if (uri != null) {
                                    setDataAndType(uri, "image/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                } else {
                                    type = "image/*"
                                }
                            }
                            runCatching { context.startActivity(intent) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = "Galeria",
                        tint = Color.White
                    )
                }

                // Shutter / Record Button
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .border(4.dp, Color.White, CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (uiState.captureMode != CaptureMode.VIDEO) {
                                controller.triggerPhotoCapture { showShutterFlash = true }
                            } else {
                                controller.toggleVideoRecording()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val innerColor = when {
                        uiState.captureMode == CaptureMode.VIDEO && uiState.isRecording -> Color.Red
                        uiState.captureMode == CaptureMode.VIDEO -> Color(0xFFE53935)
                        else -> Color.White
                    }
                    val innerSize = if (uiState.isRecording) 30.dp else 62.dp
                    val innerShape = if (uiState.isRecording) RoundedCornerShape(8.dp) else CircleShape
                    Box(
                        modifier = Modifier
                            .size(innerSize)
                            .clip(innerShape)
                            .background(innerColor)
                    )
                }

                // Switch Front / Rear
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { controller.toggleCamera() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "Trocar Câmera",
                        tint = Color.White
                    )
                }
            }

            uiState.errorMessage?.let { msg ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = msg,
                    color = Color(0xFFFF6B6B),
                    fontSize = 12.sp
                )
            }
        }
    }

    if (showSettingsSheet) {
        SettingsSheet(
            settings = settings,
            onUpdateSettings = { transform, needsRebind ->
                controller.updateSettings(transform, needsRebind)
            },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
private fun CaptureModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = if (selected) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.65f),
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}
