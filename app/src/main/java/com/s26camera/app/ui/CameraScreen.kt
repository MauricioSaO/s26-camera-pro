package com.s26camera.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.ViewGroup
import android.view.WindowManager
import androidx.camera.core.ImageCapture
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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
import com.s26camera.app.camera.PhotoResolutionOption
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
    var showZoomRuler by remember { mutableStateOf(false) }
    var showResolutionPopup by remember { mutableStateOf(false) }
    var showMorePanel by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var tiltDegrees by remember { mutableFloatStateOf(0f) }

    val animatedSwScale by animateFloatAsState(
        targetValue = uiState.softwareZoomScale,
        label = "swZoomScale"
    )

    // Maximize screen brightness during Front Camera Screen Flash illumination
    DisposableEffect(uiState.isScreenFlashIlluminating) {
        val window = (context as? Activity)?.window
        val oldBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (uiState.isScreenFlashIlluminating && window != null) {
            val lp = window.attributes
            lp.screenBrightness = 1.0f
            window.attributes = lp
        }
        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = oldBrightness
                window.attributes = lp
            }
        }
    }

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
                    tiltDegrees = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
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

    LaunchedEffect(focusPoint, uiState.isAeAfLocked) {
        if (focusPoint != null && !uiState.isAeAfLocked) {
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
                            showZoomRuler = true
                            controller.applyZoom(uiState.targetZoom * zoomChange)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            controller.toggleCamera()
                        },
                        onLongPress = { offset ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            focusPoint = offset
                            showEvSlider = uiState.evMax > uiState.evMin
                            controller.tapToFocus(offset.x, offset.y, lockAeAf = true)
                        },
                        onTap = { offset ->
                            if (showMorePanel || showResolutionPopup) {
                                showMorePanel = false
                                showResolutionPopup = false
                                return@detectTapGestures
                            }
                            if (uiState.isAeAfLocked) {
                                controller.unlockAeAf()
                            }
                            focusPoint = offset
                            showEvSlider = uiState.evMax > uiState.evMin &&
                                uiState.captureMode != CaptureMode.PRO &&
                                uiState.captureMode != CaptureMode.PRO_VIDEO
                            controller.tapToFocus(offset.x, offset.y, lockAeAf = false)
                        }
                    )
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
                        .border(2.dp, Color(0xFFFFD60A), CircleShape),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (uiState.isAeAfLocked) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "AE/AF Travado",
                            tint = Color(0xFFFFD60A),
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(14.dp)
                        )
                    }
                }
            }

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

        // Top Bar + Floating One UI "50M | 24M | 12M" Resolution Pill + AE/AF Lock Badge
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = badge,
                        color = Color(0xFFFFD60A),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Flash (Rear & Front Screen Flash) or Video Torch
                    val showFlashControl = !(uiState.isFrontCamera && uiState.captureMode.isVideoMode)
                    if (showFlashControl) {
                        IconButton(
                            onClick = { controller.cycleFlashOrTorch() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            val icon = when {
                                uiState.captureMode.isVideoMode ->
                                    if (uiState.isTorchOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff
                                uiState.isFrontCamera ->
                                    if (uiState.isFrontFlashEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff
                                uiState.flashMode == ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                                uiState.flashMode == ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                                else -> Icons.Default.FlashOff
                            }
                            val isActive = when {
                                uiState.captureMode.isVideoMode -> uiState.isTorchOn
                                uiState.isFrontCamera -> uiState.isFrontFlashEnabled
                                else -> uiState.flashMode != ImageCapture.FLASH_MODE_OFF
                            }
                            Icon(
                                imageVector = icon,
                                contentDescription = "Flash / Lanterna",
                                tint = if (isActive) Color(0xFFFFD60A) else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (!uiState.captureMode.isVideoMode) {
                        Text(
                            text = settings.photoResolution.label,
                            color = if (showResolutionPopup) Color(0xFFFFD60A) else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showResolutionPopup = !showResolutionPopup }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    Text(
                        text = settings.aspectRatio.label,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { controller.cycleAspectRatio() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )

                    if (!uiState.captureMode.isVideoMode) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { controller.cycleTimer() }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Timer,
                                contentDescription = "Timer",
                                tint = if (settings.timerSeconds > 0) Color(0xFFFFD60A) else Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                            if (settings.timerSeconds > 0) {
                                Text(
                                    text = "${settings.timerSeconds}s",
                                    color = Color(0xFFFFD60A),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configurações",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            if (uiState.isAeAfLocked) {
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFFFD60A))
                        .clickable { controller.unlockAeAf() }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "BLOQUEIO AE/AF (Toque para soltar)",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            AnimatedVisibility(
                visible = showResolutionPopup && !uiState.captureMode.isVideoMode,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF232329).copy(alpha = 0.88f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhotoResolutionOption.available.forEach { option ->
                        val selected = settings.photoResolution == option
                        Text(
                            text = option.label,
                            color = if (selected) Color(0xFFFFD60A) else Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    controller.setPhotoResolution(option)
                                    showResolutionPopup = false
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        // Recording Timer Pill
        if (uiState.isRecording) {
            val mins = uiState.recordingSeconds / 60
            val secs = uiState.recordingSeconds % 60
            val prefix = if (uiState.isRecordingPaused) "PAUSADO" else "REC"
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp)
                    .background(
                        if (uiState.isRecordingPaused) Color(0xFFF59E0B) else Color(0xFFD32F2F),
                        RoundedCornerShape(16.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = String.format(Locale.US, "%s %02d:%02d", prefix, mins, secs),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Bottom One UI Controls Stack
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedVisibility(
                visible = showMorePanel,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 }
            ) {
                MoreModesPanel(
                    activeMode = uiState.captureMode,
                    onSelectMode = { mode -> controller.setCaptureMode(mode) },
                    onClose = { showMorePanel = false },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            AnimatedVisibility(visible = showEvSlider && uiState.evMax > uiState.evMin) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 4.dp),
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

            AnimatedVisibility(
                visible = uiState.captureMode == CaptureMode.PRO ||
                    uiState.captureMode == CaptureMode.PRO_VIDEO
            ) {
                ProControlsBar(
                    pro = uiState.proSettings,
                    isoMin = uiState.isoMin,
                    isoMax = uiState.isoMax,
                    shutterMinNs = uiState.shutterMinNs,
                    shutterMaxNs = uiState.shutterMaxNs,
                    minFocusDistance = uiState.minFocusDistance,
                    onUpdatePro = { controller.updateProSettings(it) },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            AnimatedVisibility(visible = showZoomRuler) {
                OneUiZoomRuler(
                    currentZoom = uiState.targetZoom,
                    minZoom = uiState.minZoom,
                    maxZoom = uiState.maxZoom,
                    onZoomChange = { controller.applyZoom(it) },
                    onClose = { showZoomRuler = false },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            val visiblePresets = remember(uiState.lensPresets, showZoomRuler) {
                if (showZoomRuler) {
                    uiState.lensPresets
                } else {
                    uiState.lensPresets.filter { !it.isExpandedOnly }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF1F1F24).copy(alpha = 0.72f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    visiblePresets.forEach { preset ->
                        val isSelected = abs(uiState.targetZoom - preset.displayZoom) < 0.12f
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) Color.Black.copy(alpha = 0.55f)
                                    else Color.Transparent
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (isSelected) {
                                        showZoomRuler = !showZoomRuler
                                    } else {
                                        controller.selectLensPreset(preset)
                                    }
                                }
                                .padding(
                                    horizontal = if (isSelected) 10.dp else 9.dp,
                                    vertical = 6.dp
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isSelected && !showZoomRuler) preset.selectedLabel else preset.label,
                                color = if (isSelected && showZoomRuler) Color(0xFFFFD60A) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (!uiState.captureMode.isVideoMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF1F1F24).copy(alpha = 0.72f))
                            .clickable { showResolutionPopup = !showResolutionPopup },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = "Controles rápidos",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Shutter Row: During video recording, swaps to [Pause/Resume | Stop | Photo Snapshot] like One UI!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (uiState.isRecording) {
                    // Pause / Resume Video
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                controller.togglePauseVideoRecording()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (uiState.isRecordingPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = "Pausar / Retomar",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                } else {
                    // Gallery Thumbnail
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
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
                        val thumb = uiState.lastCapturedThumbnail
                        if (thumb != null) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = "Última foto",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = "Galeria",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                // Main Shutter / Stop Button
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (!uiState.captureMode.isVideoMode) {
                                controller.triggerPhotoCapture { showShutterFlash = true }
                            } else {
                                controller.toggleVideoRecording()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val innerColor = when {
                        uiState.captureMode.isVideoMode && uiState.isRecording -> Color.Red
                        uiState.captureMode.isVideoMode -> Color(0xFFE53935)
                        else -> Color.White
                    }
                    val innerSize = if (uiState.isRecording) 28.dp else 64.dp
                    val innerShape = if (uiState.isRecording) RoundedCornerShape(8.dp) else CircleShape
                    Box(
                        modifier = Modifier
                            .size(innerSize)
                            .clip(innerShape)
                            .background(innerColor)
                    )
                }

                if (uiState.isRecording) {
                    // Snap Still Photo while recording video (One UI feature)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                controller.triggerPhotoCapture { showShutterFlash = true }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = "Capturar foto durante vídeo",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                } else {
                    // Switch Front / Rear Camera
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
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom Mode Strip (hidden while recording)
            if (!uiState.isRecording) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(CaptureMode.PORTRAIT, CaptureMode.PHOTO, CaptureMode.VIDEO).forEach { mode ->
                        ModeStripItem(
                            label = mode.label,
                            selected = !showMorePanel && uiState.captureMode == mode,
                            onClick = {
                                showMorePanel = false
                                controller.setCaptureMode(mode)
                            }
                        )
                    }
                    val isMoreActive = showMorePanel || uiState.captureMode.isInMoreMenu
                    val moreLabel = if (uiState.captureMode.isInMoreMenu && !showMorePanel) {
                        uiState.captureMode.label
                    } else {
                        "MAIS"
                    }
                    ModeStripItem(
                        label = moreLabel,
                        selected = isMoreActive,
                        onClick = { showMorePanel = !showMorePanel }
                    )
                }
            }

            uiState.errorMessage?.let { msg ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = msg,
                    color = Color(0xFFFF6B6B),
                    fontSize = 11.sp
                )
            }
        }

        // Full-Screen White Overlay for Selfie Screen Flash
        AnimatedVisibility(
            visible = uiState.isScreenFlashIlluminating,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFFFBEB))
            )
        }
    }

    if (showSettingsSheet) {
        SettingsSheet(
            settings = settings,
            hardwareSensors = uiState.hardwareSensors,
            probeReport = uiState.probeReport,
            isProbeRunning = uiState.isProbeRunning,
            onRunProbe = { step -> controller.runHighResProbe(step) },
            onUpdateSettings = { transform, needsRebind ->
                controller.updateSettings(transform, needsRebind)
            },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
private fun ModeStripItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}
