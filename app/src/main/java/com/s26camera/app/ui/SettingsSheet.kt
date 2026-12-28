package com.s26camera.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.s26camera.app.camera.CameraSettings
import com.s26camera.app.camera.CapturePriority
import com.s26camera.app.camera.PhotoResolutionOption
import com.s26camera.app.camera.VideoResolutionOption

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: CameraSettings,
    onUpdateSettings: ((CameraSettings) -> CameraSettings, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF18181B),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Configurações da Câmera",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            SectionTitle("Prioridade de Captura")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CapturePriority.entries.forEach { priority ->
                    val selected = settings.capturePriority == priority
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) Color(0xFFFFD60A).copy(alpha = 0.2f)
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .clickable {
                                onUpdateSettings({ it.copy(capturePriority = priority) }, true)
                            }
                            .padding(12.dp)
                    ) {
                        Text(
                            text = priority.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) Color(0xFFFFD60A) else Color.White
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = priority.subtitle,
                            fontSize = 11.sp,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                }
            }

            SectionTitle("Resolução de Foto")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PhotoResolutionOption.entries.forEach { res ->
                    PillOption(
                        label = if (res == PhotoResolutionOption.STANDARD_12M) "12M (Rápido)" else "MAX (Sensor)",
                        selected = settings.photoResolution == res,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdateSettings({ it.copy(photoResolution = res) }, true)
                        }
                    )
                }
            }

            ToggleRow(
                title = "HDR Nativo Samsung (Extensions)",
                subtitle = "Usa pipeline HDR multi-frame no modo Foto",
                checked = settings.enableHdrExtension,
                onCheckedChange = { checked ->
                    onUpdateSettings({ it.copy(enableHdrExtension = checked) }, true)
                }
            )

            ToggleRow(
                title = "Ultra HDR (10-bit)",
                subtitle = "Preserva mapa de ganho HDR em telas compatíveis",
                checked = settings.enableUltraHdr,
                onCheckedChange = { checked ->
                    onUpdateSettings({ it.copy(enableUltraHdr = checked) }, true)
                }
            )

            SectionTitle("Qualidade JPEG")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(92, 96, 100).forEach { q ->
                    PillOption(
                        label = "$q%",
                        selected = settings.jpegQuality == q,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdateSettings({ it.copy(jpegQuality = q) }, true)
                        }
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

            SectionTitle("Vídeo")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VideoResolutionOption.entries.forEach { res ->
                    PillOption(
                        label = res.label,
                        selected = settings.videoResolution == res,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdateSettings({ it.copy(videoResolution = res) }, true)
                        }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(30, 60).forEach { fps ->
                    PillOption(
                        label = "$fps fps",
                        selected = settings.videoFps == fps,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onUpdateSettings({ it.copy(videoFps = fps) }, true)
                        }
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

            SectionTitle("Auxiliares e Composição")
            ToggleRow(
                title = "Linhas de Grade (3x3)",
                subtitle = "Ajuda no enquadramento e regra dos terços",
                checked = settings.showGrid,
                onCheckedChange = { checked ->
                    onUpdateSettings({ it.copy(showGrid = checked) }, false)
                }
            )
            ToggleRow(
                title = "Indicador de Nível (Horizonte)",
                subtitle = "Mostra inclinação do aparelho em tempo real",
                checked = settings.showLevel,
                onCheckedChange = { checked ->
                    onUpdateSettings({ it.copy(showLevel = checked) }, false)
                }
            )
            ToggleRow(
                title = "Espelhar Selfie",
                subtitle = "Salva fotos da câmera frontal espelhadas",
                checked = settings.mirrorFrontCamera,
                onCheckedChange = { checked ->
                    onUpdateSettings({ it.copy(mirrorFrontCamera = checked) }, false)
                }
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFFFFD60A)
    )
}

@Composable
private fun PillOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) Color(0xFFFFD60A) else Color.White.copy(alpha = 0.1f)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.Black else Color.White
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Text(text = subtitle, fontSize = 11.sp, color = Color.White.copy(alpha = 0.65f))
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Color(0xFFFFD60A)
            )
        )
    }
}
