package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.NajmSettings
import com.example.data.ThemeMode

@Composable
fun SettingsScreen(
    settings: NajmSettings,
    starCount: Int,
    quadCount: Int,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetRedNightVision: (Boolean) -> Unit,
    onVerifyClock: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var showClockDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("الإعدادات وحول التطبيق", style = MaterialTheme.typography.headlineMedium)

        // Theme & Red Night Vision
        RamsPanel {
            Text("المظهر والرؤية الليلية", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Text("السمة العامة", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.themeMode == ThemeMode.SYSTEM,
                    onClick = { onSetThemeMode(ThemeMode.SYSTEM) },
                    label = { Text("حسب النظام") }
                )
                FilterChip(
                    selected = settings.themeMode == ThemeMode.LIGHT,
                    onClick = { onSetThemeMode(ThemeMode.LIGHT) },
                    label = { Text("فاتح") }
                )
                FilterChip(
                    selected = settings.themeMode == ThemeMode.DARK,
                    onClick = { onSetThemeMode(ThemeMode.DARK) },
                    label = { Text("داكن") }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("وضع الرؤية الليلية الحمراء", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "يطبق لوناً أحمر داكناً على كامل الواجهة والخريطة للحفاظ على تكيف العين مع الظلام.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.redNightVision,
                    onCheckedChange = onSetRedNightVision,
                    modifier = Modifier.testTag("red_night_vision_switch")
                )
            }
        }

        // UTC Clock Verification
        RamsPanel {
            Text("الساعة والتوقيت العالمي (UTC)", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            MetricRow("إزاحة الساعة اليدوية", "${settings.clockOffsetSeconds} ثانية")
            MetricRow(
                label = "حالة التحقق",
                value = if (settings.clockVerifiedEpochMs > 0L) "تم التحقق يدوياً" else "لم يُتحقق بعد"
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showClockDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("فحص وتصحيح الساعة العالمية")
            }
        }

        // Offline Architecture & Data Credits (About Screen)
        RamsPanel {
            Text("حول تطبيق نجم والمصادر المدمجة", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "يعمل تطبيق «نجم» دون اتصال بالإنترنت بشكل كامل ودون أذونات موقع أو GPS أو خدمات سحابية. يتم حساب خط العرض من ميل السمت السماوي (Declination) وخط الطول من الفارق بين المطلع المستقيم للسمت وزمن غرينتش النجمي الظاهري (GAST) مع تصحيحات المبادرة والتمايل والانكسار الجوي وتشوه العدسة.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))

            MetricRow("النجوم المفهرسة (قدر ≤ 6.0)", "$starCount نجم")
            MetricRow("الرباعيات الهندسية المسبقة", "$quadCount نمط")

            Spacer(Modifier.height(10.dp))
            Text("فهرس النجوم (HYG v44)", style = MaterialTheme.typography.labelLarge)
            Text(
                text = "يعتمد التطبيق على قاعدة بيانات النجوم HYG v44 من إعداد David Nash، المرخصة بموجب رخصة المشاع الإبداعي CC BY-SA 4.0.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(8.dp))
            Text("بيانات الخريطة (Natural Earth 50m)", style = MaterialTheme.typography.labelLarge)
            Text(
                text = "حدود الدول والمدن المدمجة مأخوذة من مشروع Natural Earth (الملكية العامة Public Domain).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showClockDialog) {
        UtcClockVerificationDialog(
            currentOffsetSeconds = settings.clockOffsetSeconds,
            onDismiss = { showClockDialog = false },
            onConfirmOffset = { offset ->
                onVerifyClock(offset)
                showClockDialog = false
            }
        )
    }
}
