package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Dieter Rams flat bordered container (no gradients, no drop shadows).
 */
@Composable
fun RamsPanel(
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = backgroundColor,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content
        )
    }
}

/**
 * Signature Dieter Rams thin circular spirit-level indicator.
 */
@Composable
fun ThinCircularLevelIndicator(
    levelX: Float,
    levelY: Float,
    tiltDeg: Double,
    size: Dp = 84.dp,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val isLevel = tiltDeg <= 3.0
    val bubbleColor = if (isLevel) cs.primary else cs.onSurface

    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                contentDescription = "مؤشر الاستواء الدائري، الميل ${"%.1f".format(tiltDeg)} درجة"
            }
    ) {
        val r = this.size.minDimension * 0.5f - 2f
        val c = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
        // Outer precision ring
        drawCircle(
            color = cs.outline,
            radius = r,
            center = c,
            style = Stroke(width = 1.5f)
        )
        // Inner target ring (3-deg tolerance zone)
        drawCircle(
            color = cs.primary.copy(alpha = 0.55f),
            radius = r * 0.22f,
            center = c,
            style = Stroke(width = 1.5f)
        )
        // Thin crosshair ticks
        drawLine(cs.outline, Offset(c.x - r, c.y), Offset(c.x - r * 0.78f, c.y), strokeWidth = 1.2f)
        drawLine(cs.outline, Offset(c.x + r * 0.78f, c.y), Offset(c.x + r, c.y), strokeWidth = 1.2f)
        drawLine(cs.outline, Offset(c.x, c.y - r), Offset(c.x, c.y - r * 0.78f), strokeWidth = 1.2f)
        drawLine(cs.outline, Offset(c.x, c.y + r * 0.78f), Offset(c.x, c.y + r), strokeWidth = 1.2f)

        // Bubble dot offset
        val maxTravel = r * 0.78f
        val bx = (c.x + levelX.coerceIn(-1f, 1f) * maxTravel)
        val by = (c.y - levelY.coerceIn(-1f, 1f) * maxTravel)
        drawCircle(
            color = bubbleColor,
            radius = 5.5f,
            center = Offset(bx, by)
        )
    }
}

/**
 * Signature Dieter Rams round tactile shutter button (min 72dp).
 */
@Composable
fun RoundShutterButton(
    onClick: () -> Unit,
    enabled: Boolean,
    isBusy: Boolean,
    labelCenter: String?,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val ringColor = if (enabled) cs.onSurface else cs.outline
    val coreColor = if (isBusy) cs.error else cs.primary

    Box(
        modifier = modifier
            .size(76.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled || isBusy,
                role = Role.Button,
                onClickLabel = "التقاط صورة السماء",
                onClick = onClick
            )
            .testTag("shutter_button"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(76.dp)) {
            val r = size.minDimension * 0.5f - 3f
            drawCircle(
                color = ringColor,
                radius = r,
                style = Stroke(width = 3.dp.toPx())
            )
            drawCircle(
                color = if (enabled || isBusy) coreColor else cs.surfaceVariant,
                radius = r - 7.dp.toPx()
            )
        }
        if (labelCenter != null) {
            Text(
                text = labelCenter,
                style = MaterialTheme.typography.titleLarge,
                color = cs.onPrimary
            )
        }
    }
}

@Composable
fun MetricRow(
    label: String,
    value: String,
    highlight: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (highlight) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun UtcClockVerificationDialog(
    currentOffsetSeconds: Long,
    onDismiss: () -> Unit,
    onConfirmOffset: (Long) -> Unit
) {
    var now by remember { mutableStateOf(Instant.now()) }
    var offsetInput by remember { mutableStateOf(currentOffsetSeconds.toString()) }

    LaunchedEffect(Unit) {
        while (true) {
            now = Instant.now()
            delay(500)
        }
    }

    val parsedOffset = offsetInput.toLongOrNull() ?: currentOffsetSeconds
    val adjusted = now.plusSeconds(parsedOffset)
    val fmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm:ss").withZone(ZoneOffset.UTC) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("التحقق من الساعة العالمية (UTC)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "دقة خط الطول تعتمد مباشرة على دقة الساعة (كل 4 ثوانٍ خطأ ≈ 1 دقيقة قوسية ≈ 1.8 كم). قارن التوقيت أدناه بساعة مرجعية:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = fmt.format(adjusted) + " UTC",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                OutlinedTextField(
                    value = offsetInput,
                    onValueChange = { offsetInput = it },
                    label = { Text("تصحيح الساعة بالثواني (اختياري)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "مثال: إذا كانت ساعة جهازك متأخرة 3 ثوانٍ عن الساعة الذرية، أدخل 3.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmOffset(parsedOffset) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("تأكيد الساعة")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}

fun formatDegreesDms(deg: Double, isLat: Boolean): String {
    val absDeg = kotlin.math.abs(deg)
    val d = absDeg.toInt()
    val mFull = (absDeg - d) * 60.0
    val m = mFull.toInt()
    val s = (mFull - m) * 60.0
    val hemi = if (isLat) {
        if (deg >= 0) "شمالاً" else "جنوباً"
    } else {
        if (deg >= 0) "شرقاً" else "غرباً"
    }
    return "%02d° %02d′ %04.1f″ %s".format(d, m, s, hemi)
}
