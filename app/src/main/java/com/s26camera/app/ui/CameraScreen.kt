package com.s26camera.app.ui

import android.content.Intent
import android.view.ViewGroup
import androidx.camera.core.ImageCapture
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.s26camera.app.camera.CameraController
import com.s26camera.app.camera.CaptureMode
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(controller: CameraController) {
    val uiState by controller.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    var showShutterFlash by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var showZoomSlider by remember { mutableStateOf(false) }

    val animatedSwScale by animateFloatAsState(
        targetValue = uiState.softwareZoomScale,
        label = "swZoomScale"
    )

    LaunchedEffect(showShutterFlash) {
        if (showShutterFlash) {
            delay(90)
            showShutterFlash = false
        }
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1200)
            focusPoint = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Camera Preview with Pinch-to-Zoom & Tap-to-Focus
        Box(
            modifier = Modifier
                .fillMaxSize()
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
                        // COMPATIBLE (TextureView) allows smooth software zoom scaling on S26+ front camera
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        controller.bindCamera(lifecycleOwner, this)
                    }
                }
            )

            // Focus ring indicator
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

            // Shutter visual flash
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
        }

        // Top Bar: Flash / Mirror + Performance HUD
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!uiState.isFrontCamera) {
                    IconButton(
                        onClick = { controller.cycleFlashMode() },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        val icon = when (uiState.flashMode) {
                            ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                            ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                            else -> Icons.Default.FlashOff
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = "Flash",
                            tint = if (uiState.flashMode == ImageCapture.FLASH_MODE_OFF) {
                                Color.White
                            } else {
                                Color(0xFFFFD60A)
                            }
                        )
                    }
                } else {
                    IconButton(
                        onClick = { controller.toggleMirrorFront() },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Flip,
                            contentDescription = "Espelhar Selfie",
                            tint = if (uiState.mirrorFrontCamera) Color(0xFFFFD60A) else Color.White
                        )
                    }
                }
            }

            // Performance & Zoom Telemetry Pill
            val modeBadge = buildString {
                append(if (uiState.isFrontCamera) "FRONTAL" else "TRASEIRA")
                append(" • ")
                append(if (uiState.isZslActive) "ZSL" else "FAST")
                uiState.lastCaptureLatencyMs?.let { append(" • ${it}ms") }
            }
            Box(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = modeBadge,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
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
                    .padding(top = 56.dp)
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
                .background(Color.Black.copy(alpha = 0.55f))
                .navigationBarsPadding()
                .padding(top = 12.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Optional Fine Zoom Slider
            AnimatedVisibility(visible = showZoomSlider) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 4.dp),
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

            // Zoom Preset Pills
            val presets = remember(uiState.minZoom, uiState.maxZoom, uiState.isFrontCamera) {
                val list = mutableListOf<Float>()
                if (uiState.minZoom < 0.9f) {
                    list.add(uiState.minZoom)
                }
                listOf(1.0f, 1.5f, 2.0f, 3.0f, 4.0f).forEach { z ->
                    if (z <= uiState.maxZoom + 0.05f) list.add(z)
                }
                list
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                presets.forEach { preset ->
                    val isSelected = abs(uiState.targetZoom - preset) < 0.12f
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isSelected) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.16f)
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                controller.applyZoom(preset)
                                showZoomSlider = !showZoomSlider
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (preset == preset.toInt().toFloat()) {
                                "${preset.toInt()}x"
                            } else {
                                String.format(Locale.US, "%.1fx", preset)
                            },
                            color = if (isSelected) Color.Black else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Mode Switcher (PHOTO / VIDEO)
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CaptureModeChip(
                    label = "FOTO",
                    selected = uiState.captureMode == CaptureMode.PHOTO,
                    onClick = { controller.setCaptureMode(CaptureMode.PHOTO) }
                )
                CaptureModeChip(
                    label = "VÍDEO",
                    selected = uiState.captureMode == CaptureMode.VIDEO,
                    onClick = { controller.setCaptureMode(CaptureMode.VIDEO) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Shutter Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Gallery Shortcut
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
                            if (uiState.captureMode == CaptureMode.PHOTO) {
                                controller.takePhoto { showShutterFlash = true }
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
                        tint = Color.White
                    )
                }
            }

            uiState.errorMessage?.let { msg ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = msg,
                    color = Color(0xFFFF6B6B),
                    fontSize = 12.sp
                )
            }
        }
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
