package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.camera.CameraLensInfo
import com.example.camera.GravityLiveState
import com.example.data.CalibrationEntity

@Composable
fun CalibrationScreen(
    calibrationState: CalibrationUiState,
    selectedLens: CameraLensInfo?,
    savedCalibrations: List<CalibrationEntity>,
    gravityState: GravityLiveState,
    onAttachPreview: (SurfaceTexture) -> Unit,
    onDetachPreview: () -> Unit,
    onUpdateCoords: (String, String) -> Unit,
    onPickOnMap: () -> Unit,
    onCaptureShot: () -> Unit,
    onSaveCalibration: () -> Unit,
    onClearShots: () -> Unit,
    onDeleteCalibration: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val hasCamera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("معايرة العدسة والحساس", style = MaterialTheme.typography.headlineMedium)

        RamsPanel {
            Text(
                text = "تعالج المعايرة الانحراف الهندسي بين محور الكاميرا وحساس الجاذبية (Boresight) لكل عدسة على حدة. أدخل موقعاً معروفاً ثم التقط لقطتين إلى أربع لقطات مع تدوير الهاتف بين اللقطات.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            MetricRow(
                label = "العدسة النشطة",
                value = selectedLens?.labelArabic ?: "غير متوفرة",
                highlight = true
            )
        }

        // Known Location Entry + Pick on Map
        RamsPanel {
            Text("١. الموقع المرجعي المعروف", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = calibrationState.knownLatInput,
                    onValueChange = { onUpdateCoords(it, calibrationState.knownLonInput) },
                    label = { Text("خط العرض") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = calibrationState.knownLonInput,
                    onValueChange = { onUpdateCoords(calibrationState.knownLatInput, it) },
                    label = { Text("خط الطول") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onPickOnMap,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("تحديد الموقع بالنقر على الخريطة")
            }
        }

        // Compact Viewfinder & Multi-shot Capture
        RamsPanel {
            Text("٢. التقاط لقطات المعايرة", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            if (hasCamera && selectedLens != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                            onAttachPreview(st)
                                        }
                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                            onDetachPreview()
                                            return true
                                        }
                                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                                    }
                                }
                            }
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                        ) {
                            ThinCircularLevelIndicator(
                                levelX = gravityState.levelOffsetX,
                                levelY = gravityState.levelOffsetY,
                                tiltDeg = gravityState.tiltFromZenithDeg,
                                size = 56.dp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (calibrationState.statusMessage != null) {
                Text(
                    text = calibrationState.statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(6.dp))
            }
            if (calibrationState.errorMessage != null) {
                Text(
                    text = calibrationState.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(6.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onCaptureShot,
                    enabled = hasCamera && !calibrationState.isBusy && selectedLens != null,
                    modifier = Modifier.weight(1f)
                ) {
                    if (calibrationState.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("جارٍ الالتقاط والحل...")
                    } else {
                        Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("التقاط لقطة (${calibrationState.shots.size})")
                    }
                }

                if (calibrationState.shots.isNotEmpty()) {
                    TextButton(onClick = onClearShots, enabled = !calibrationState.isBusy) {
                        Text("مسح")
                    }
                }
            }

            if (calibrationState.shots.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(8.dp))
                calibrationState.shots.forEach { shot ->
                    MetricRow(
                        label = "لقطة #${shot.shotNumber} (${shot.matchedStars} نجوم)",
                        value = "انحراف ${"%.2f".format(shot.discrepancyDeg)}°"
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onSaveCalibration,
                    enabled = calibrationState.shots.size >= 2 && !calibrationState.isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("حفظ المعايرة لهذه العدسة")
                }
            }
        }

        // Saved Calibrations List
        RamsPanel {
            Text("المعايرات المحفوظة (${savedCalibrations.size})", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (savedCalibrations.isEmpty()) {
                Text(
                    text = "لا توجد عدسات معايرة حتى الآن.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                savedCalibrations.forEachIndexed { idx, cal ->
                    if (idx > 0) HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cal.lensLabel, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "المتبقي ±${"%.3f".format(cal.residualDeg)}° • ${cal.shotsUsed} لقطات • البعد البؤري ${"%.0f".format(cal.focalLengthPx)} px",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onDeleteCalibration(cal.lensId) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "حذف معايرة العدسة")
                        }
                    }
                }
            }
        }
    }
}
