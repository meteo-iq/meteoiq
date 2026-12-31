package com.example.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
fun ResultScreen(
    result: SessionResultUi?,
    onOpenMap: () -> Unit,
    onGoToObserve: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC) }

    if (result == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Outlined.Explore,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Text("لا توجد نتيجة رصد بعد", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "انتقل إلى شاشة الرصد لالتقاط سلسلة صور للسماء الليلية أو استخدم وضع الاختبار.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onGoToObserve) {
                Text("الانتقال إلى الرصد")
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("نتيجة التموضع السماوي", style = MaterialTheme.typography.headlineMedium)

        // Calibration warning / badge
        RamsPanel(
            backgroundColor = if (result.isCalibrated) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (result.isCalibrated) Icons.Outlined.Verified else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (result.isCalibrated) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Text(
                    text = if (result.isCalibrated) {
                        "العدسة معايرة — متبقي المعايرة ${"%.2f".format(result.calibrationResidualDeg)}°"
                    } else {
                        "غير معاير — قد يحتوي التقدير على انحراف هندسي بين الحساس والعدسة"
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        // Primary Large Tabular Coordinates
        RamsPanel {
            Text("خط العرض (Latitude)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = "%+.5f°".format(result.latitudeDeg),
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("result_latitude")
            )
            Text(
                text = formatDegreesDms(result.latitudeDeg, isLat = true),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))

            Text("خط الطول (Longitude)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = "%+.5f°".format(result.longitudeDeg),
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("result_longitude")
            )
            Text(
                text = formatDegreesDms(result.longitudeDeg, isLat = false),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))

            MetricRow(
                label = "نصف قطر الخطأ المقدّر",
                value = "±${"%.1f".format(result.errorRadiusKm)} كم",
                highlight = true
            )
            MetricRow(
                label = "تشتت اللقطات الزاوي",
                value = "${"%.3f".format(result.angularSpreadDeg)}°"
            )
        }

        // Nearest City Card
        RamsPanel {
            Text("أقرب مدينة مأهولة", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (result.nearestCity != null) {
                val nc = result.nearestCity
                MetricRow("المدينة", "${nc.city.displayName} (${nc.city.countryName})", highlight = true)
                MetricRow("المسافة", "${"%.1f".format(nc.distanceKm)} كم")
                MetricRow("الاتجاه من المدينة", "${nc.directionArabic} (${"%.0f".format(nc.bearingDeg)}°)")
            } else {
                Text(
                    text = "جارٍ تحميل بيانات المدن من الخريطة المدمجة...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onOpenMap,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("open_result_map_button")
            ) {
                Icon(Icons.Outlined.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("عرض الموقع ودائرة الخطأ على الخريطة")
            }
        }

        // Technical Astrometric Diagnostics
        RamsPanel {
            Text("تفاصيل القياس الفلكي", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            MetricRow("الوقت العالمي", fmt.format(Instant.ofEpochMilli(result.timestampMillis)))
            MetricRow("المصدر / العدسة", result.lensLabel)
            MetricRow("اللقطات المقبولة", "${result.acceptedShots.size}")
            if (result.rejectedShotIds.isNotEmpty()) {
                MetricRow("لقطات شاذة مستبعدة", result.rejectedShotIds.joinToString(", "))
            }
            val meanStars = result.acceptedShots.map { it.matchedStars }.average()
            val meanRms = result.acceptedShots.map { it.matchRmsArcsec }.average()
            MetricRow("متوسط النجوم المطابقة", "${"%.0f".format(meanStars)} نجم")
            MetricRow("دقة مطابقة اللوحة (RMS)", "${"%.1f".format(meanRms)} ثانية قوسية")
            if (result.fovHorizontalDeg > 0.0) {
                MetricRow("مجال الرؤية الأفقي", "${"%.1f".format(result.fovHorizontalDeg)}°")
                MetricRow(
                    "مركز الحقل السماوي (J2000)",
                    "RA ${"%.2f".format(result.fieldCenterRaDeg)}° | Dec ${"%+.2f".format(result.fieldCenterDecDeg)}°"
                )
            }
        }
    }
}
