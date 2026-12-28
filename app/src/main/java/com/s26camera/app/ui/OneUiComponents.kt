package com.s26camera.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.RawOn
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.s26camera.app.camera.CaptureMode
import com.s26camera.app.camera.ProManualSettings
import com.s26camera.app.camera.WhiteBalancePreset
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

@Composable
fun OneUiZoomRuler(
    currentZoom: Float,
    minZoom: Float,
    maxZoom: Float,
    onZoomChange: (Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = String.format(Locale.US, "%.1f x", currentZoom),
            color = Color(0xFFFFD60A),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF1E1E22).copy(alpha = 0.78f))
                .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val safeMin = minZoom.coerceAtLeast(0.1f)
            val safeMax = maxZoom.coerceAtLeast(safeMin + 0.1f)
            val logMin = ln(safeMin)
            val logMax = ln(safeMax)
            val norm = ((ln(currentZoom.coerceIn(safeMin, safeMax)) - logMin) / (logMax - logMin))
                .coerceIn(0f, 1f)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .pointerInput(safeMin, safeMax, currentZoom) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            val currentNorm = ((ln(currentZoom.coerceIn(safeMin, safeMax)) - logMin) / (logMax - logMin))
                                .coerceIn(0f, 1f)
                            val deltaNorm = -dragAmount / (size.width * 0.9f)
                            val nextNorm = (currentNorm + deltaNorm).coerceIn(0f, 1f)
                            val nextZoom = exp(logMin + nextNorm * (logMax - logMin))
                            onZoomChange(nextZoom)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val centerX = size.width / 2f
                    val totalTicks = 36
                    val tickSpacing = size.width / 26f
                    val offsetTicks = norm * totalTicks

                    for (i in 0..totalTicks) {
                        val x = centerX + (i - offsetTicks) * tickSpacing
                        if (x in 6f..(size.width - 6f)) {
                            val isMajor = i % 5 == 0
                            val h = if (isMajor) size.height * 0.52f else size.height * 0.30f
                            val top = (size.height - h) / 2f
                            drawLine(
                                color = Color.White.copy(alpha = if (isMajor) 0.85f else 0.42f),
                                start = Offset(x, top),
                                end = Offset(x, top + h),
                                strokeWidth = if (isMajor) 2.dp.toPx() else 1.2.dp.toPx()
                            )
                        }
                    }

                    drawLine(
                        color = Color(0xFFFFD60A),
                        start = Offset(centerX, 4.dp.toPx()),
                        end = Offset(centerX, size.height - 4.dp.toPx()),
                        strokeWidth = 2.5.dp.toPx()
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Fechar régua de zoom",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun MoreModesPanel(
    activeMode: CaptureMode,
    onSelectMode: (CaptureMode) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(CaptureMode.RAW, "RAW", Icons.Default.RawOn),
        Triple(CaptureMode.PRO, "PRO", Icons.Default.Camera),
        Triple(CaptureMode.PRO_VIDEO, "VÍDEO PRO", Icons.Default.Videocam),
        Triple(CaptureMode.NIGHT, "NOITE", Icons.Default.NightsStay)
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFF1A1A1F).copy(alpha = 0.88f))
            .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
            .padding(horizontal = 18.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Mais Modos",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Fechar",
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(20.dp)
                    .clickable(onClick = onClose)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            items.forEach { (mode, label, icon) ->
                val selected = activeMode == mode
                MoreModeTile(
                    label = label,
                    icon = icon,
                    selected = selected,
                    onClick = {
                        onSelectMode(mode)
                        onClose()
                    }
                )
            }
        }
    }
}

@Composable
private fun MoreModeTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(
                    if (selected) Color(0xFFFFD60A).copy(alpha = 0.25f)
                    else Color.White.copy(alpha = 0.1f)
                )
                .border(
                    1.2.dp,
                    if (selected) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.45f),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color(0xFFFFD60A) else Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            color = if (selected) Color(0xFFFFD60A) else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private enum class ProParam { ISO, SHUTTER, FOCUS, WB }

@Composable
fun ProControlsBar(
    pro: ProManualSettings,
    isoMin: Int,
    isoMax: Int,
    shutterMinNs: Long,
    shutterMaxNs: Long,
    minFocusDistance: Float,
    onUpdatePro: ((ProManualSettings) -> ProManualSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeParam by remember { mutableStateOf<ProParam?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(visible = activeParam != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1A1A1F).copy(alpha = 0.85f))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                when (activeParam) {
                    ProParam.ISO -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (pro.isAutoIso) "AUTO" else "ISO ${pro.iso}",
                                color = Color(0xFFFFD60A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        onUpdatePro { it.copy(isAutoIso = !it.isAutoIso) }
                                    }
                                    .padding(end = 10.dp)
                            )
                            Slider(
                                value = pro.iso.toFloat(),
                                onValueChange = { v ->
                                    onUpdatePro { it.copy(isAutoIso = false, iso = v.toInt()) }
                                },
                                valueRange = isoMin.toFloat()..isoMax.toFloat().coerceAtLeast(isoMin + 100f),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFFFD60A),
                                    activeTrackColor = Color(0xFFFFD60A)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    ProParam.SHUTTER -> {
                        val logMin = ln(shutterMinNs.toDouble().coerceAtLeast(1.0)).toFloat()
                        val logMax = ln(shutterMaxNs.toDouble().coerceAtLeast(shutterMinNs + 100.0)).toFloat()
                        val curNorm = ((ln(pro.shutterNs.toDouble().coerceAtLeast(1.0)).toFloat() - logMin) / (logMax - logMin))
                            .coerceIn(0f, 1f)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (pro.isAutoShutter) "AUTO" else formatShutter(pro.shutterNs),
                                color = Color(0xFFFFD60A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        onUpdatePro { it.copy(isAutoShutter = !it.isAutoShutter) }
                                    }
                                    .padding(end = 10.dp)
                            )
                            Slider(
                                value = curNorm,
                                onValueChange = { n ->
                                    val ns = exp((logMin + n * (logMax - logMin)).toDouble()).toLong()
                                    onUpdatePro { it.copy(isAutoShutter = false, shutterNs = ns) }
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFFFD60A),
                                    activeTrackColor = Color(0xFFFFD60A)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    ProParam.FOCUS -> {
                        val maxDist = minFocusDistance.coerceAtLeast(1f)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (pro.isAutoFocus) "AF" else "MF",
                                color = Color(0xFFFFD60A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable {
                                        onUpdatePro { it.copy(isAutoFocus = !it.isAutoFocus) }
                                    }
                                    .padding(end = 10.dp)
                            )
                            Slider(
                                value = pro.focusDistance.coerceIn(0f, maxDist),
                                onValueChange = { d ->
                                    onUpdatePro { it.copy(isAutoFocus = false, focusDistance = d) }
                                },
                                valueRange = 0f..maxDist,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFFFD60A),
                                    activeTrackColor = Color(0xFFFFD60A)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    ProParam.WB -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            WhiteBalancePreset.entries.forEach { wb ->
                                val isSel = pro.whiteBalance == wb
                                Text(
                                    text = wb.label,
                                    color = if (isSel) Color.Black else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isSel) Color(0xFFFFD60A)
                                            else Color.White.copy(alpha = 0.1f)
                                        )
                                        .clickable {
                                            onUpdatePro { it.copy(whiteBalance = wb) }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    null -> Unit
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProChip(
                label = if (pro.isAutoIso) "ISO AUTO" else "ISO ${pro.iso}",
                selected = activeParam == ProParam.ISO,
                onClick = { activeParam = if (activeParam == ProParam.ISO) null else ProParam.ISO }
            )
            ProChip(
                label = if (pro.isAutoShutter) "SPEED AUTO" else formatShutter(pro.shutterNs),
                selected = activeParam == ProParam.SHUTTER,
                onClick = { activeParam = if (activeParam == ProParam.SHUTTER) null else ProParam.SHUTTER }
            )
            ProChip(
                label = pro.whiteBalance.label,
                selected = activeParam == ProParam.WB,
                onClick = { activeParam = if (activeParam == ProParam.WB) null else ProParam.WB }
            )
            if (minFocusDistance > 0f) {
                ProChip(
                    label = if (pro.isAutoFocus) "AF" else "MF",
                    selected = activeParam == ProParam.FOCUS,
                    onClick = { activeParam = if (activeParam == ProParam.FOCUS) null else ProParam.FOCUS }
                )
            }
        }
    }
}

@Composable
private fun ProChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) Color(0xFFFFD60A) else Color.Black.copy(alpha = 0.55f)
            )
            .border(
                0.8.dp,
                if (selected) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.25f),
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Tune,
            contentDescription = null,
            tint = if (selected) Color.Black else Color(0xFFFFD60A),
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = label,
            color = if (selected) Color.Black else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun formatShutter(ns: Long): String {
    val sec = ns / 1_000_000_000.0
    return if (sec >= 0.4) {
        String.format(Locale.US, "%.1fs", sec)
    } else {
        val denom = (1.0 / sec).toInt().coerceAtLeast(1)
        "1/${denom}s"
    }
}
