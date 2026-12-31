package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.map.MapMarker
import com.example.map.OfflineWorldMapCanvas
import com.example.map.OfflineWorldMapData

@Composable
fun MapScreen(
    mapData: OfflineWorldMapData?,
    latestResult: SessionResultUi?,
    calibrationState: CalibrationUiState,
    onMapPickedForCalibration: (latDeg: Double, lonDeg: Double) -> Unit,
    onCancelCalibrationPick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val resultMarker = latestResult?.let {
        MapMarker(
            latitudeDeg = it.latitudeDeg,
            longitudeDeg = it.longitudeDeg,
            errorRadiusKm = it.errorRadiusKm,
            label = "موقعك المقدّر"
        )
    }

    val calLat = calibrationState.knownLatInput.toDoubleOrNull()
    val calLon = calibrationState.knownLonInput.toDoubleOrNull()
    val calMarker = if (calLat != null && calLon != null) {
        MapMarker(calLat, calLon, label = "نقطة المعايرة")
    } else null

    Box(modifier = modifier.fillMaxSize()) {
        OfflineWorldMapCanvas(
            mapData = mapData,
            resultMarker = resultMarker,
            calibrationMarker = calMarker,
            initialCenterLat = if (calibrationState.pickingOnMap && calLat != null) calLat else latestResult?.latitudeDeg ?: 24.7,
            initialCenterLon = if (calibrationState.pickingOnMap && calLon != null) calLon else latestResult?.longitudeDeg ?: 45.0,
            initialZoom = if (latestResult != null) 7.0f else 2.6f,
            onMapTapped = if (calibrationState.pickingOnMap) onMapPickedForCalibration else null,
            modifier = Modifier.fillMaxSize()
        )

        // Top HUD card
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (calibrationState.pickingOnMap) {
                RamsPanel(backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("انقر على الخريطة لتحديد موقع المعايرة", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text("اسحب للتحريك وقرّب بإصبعين للتكبير", style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(onClick = onCancelCalibrationPick) {
                            Text("إلغاء")
                        }
                    }
                }
            } else if (latestResult != null) {
                RamsPanel(backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "%+.4f° ، %+.4f°".format(latestResult.latitudeDeg, latestResult.longitudeDeg),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val nc = latestResult.nearestCity
                            if (nc != null) {
                                Text(
                                    text = "أقرب مدينة: ${nc.city.displayName} (${"%.0f".format(nc.distanceKm)} كم ${nc.directionArabic})",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        Text(
                            text = "±${"%.1f".format(latestResult.errorRadiusKm)} كم",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            } else {
                RamsPanel(backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                    Text(
                        text = if (mapData == null) "جارٍ تحميل خريطة العالم المدمجة..." else "خريطة العالم دون اتصال (${mapData.countries.size} دولة، ${mapData.cities.size} مدينة)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}
