package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.camera.ExposureSettings
import com.example.camera.GravityLiveState
import com.example.data.CalibrationEntity
import com.example.data.NajmSettings
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ObserveScreen(
    observeState: ObserveUiState,
    gravityState: GravityLiveState,
    settings: NajmSettings,
    activeCalibration: CalibrationEntity?,
    testModeBusy: Boolean,
    testModeMessage: String?,
    onAttachPreview: (SurfaceTexture) -> Unit,
    onDetachPreview: () -> Unit,
    onStartSensors: () -> Unit,
    onStopSensors: () -> Unit,
    onSelectLens: (com.example.camera.CameraLensInfo) -> Unit,
    onUpdateExposure: (ExposureSettings) -> Unit,
    onSetGuidedShots: (Int) -> Unit,
    onShutterClick: () -> Unit,
    onCancelCapture: () -> Unit,
    onFinishEarly: () -> Unit,
    onResetSession: () -> Unit,
    onVerifyClock: (Long) -> Unit,
    onSolveTestImage: (Uri, String, Double, Double, Double, Int, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    var showClockDialog by remember { mutableStateOf(false) }
    var showTestModeDialog by remember { mutableStateOf(false) }
    var showManualExposurePanel by remember { mutableStateOf(false) }

    var utcNow by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            utcNow = Instant.now()
            delay(1000)
        }
    }
    val utcFmt = remember { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> onStartSensors()
                Lifecycle.Event.ON_PAUSE -> onStopSensors()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onStopSensors()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Top Instrument Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "الرصد الفلكي",
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = if (activeCalibration != null) {
                        "معايرة العدسة نشطة (±${"%.2f".format(activeCalibration.residualDeg)}°)"
                    } else {
                        "تنبيه: العدسة غير معايرة بعد"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (activeCalibration != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = { showClockDialog = true },
                modifier = Modifier.testTag("verify_clock_button")
            ) {
                Icon(Icons.Outlined.AccessTime, contentDescription = "الساعة العالمية", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(utcFmt.format(utcNow.plusSeconds(settings.clockOffsetSeconds)) + " UTC")
            }
        }

        // Camera2 Viewfinder + Thin Circular Level Overlay
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(270.dp),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (hasCameraPermission && observeState.cameraError == null && observeState.selectedLens != null) {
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
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Outlined.CameraAlt,
                            contentDescription = "الكاميرا",
                            modifier = Modifier.size(36.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = observeState.cameraError
                                ?: if (!hasCameraPermission) {
                                    "يتطلب الرصد المباشر إذن الكاميرا (دون إذن موقع أو إنترنت)."
                                } else {
                                    "لا تتوفر عدسة كاميرا نشطة. يمكنك استخدام وضع الاختبار لاستيراد صورة."
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!hasCameraPermission) {
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                                Text("منح إذن الكاميرا")
                            }
                        }
                    }
                }

                // Thin circular level indicator overlaid neatly in corner
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ThinCircularLevelIndicator(
                            levelX = gravityState.levelOffsetX,
                            levelY = gravityState.levelOffsetY,
                            tiltDeg = gravityState.tiltFromZenithDeg,
                            size = 72.dp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "ميل ${"%.1f".format(gravityState.tiltFromZenithDeg)}°",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                // Focus & Catalog badge
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        text = if (observeState.selectedLens?.supportsManualFocus == true) {
                            "تركيز يدوي: ∞"
                        } else {
                            "تركيز ثابت: ∞"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Guided 180-deg rotation prompt or status banner
        if (observeState.capturePhase == CapturePhase.ROTATE_180_PROMPT) {
            RamsPanel(backgroundColor = MaterialTheme.colorScheme.surfaceVariant) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("جلسة موجّهة: تدوير ١٨٠°", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = observeState.statusInfo ?: "أدر الهاتف ١٨٠° حول المحور الرأسي ثم اضغط زر الالتقاط.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                val yawAbs = abs(gravityState.yawDeltaDeg)
                val targetReached = yawAbs in 155.0..205.0
                MetricRow(
                    label = "زاوية التدوير المقاسة (الجيروسكوب)",
                    value = if (gravityState.hasGyroscope) "${"%.0f".format(yawAbs)}° / 180°" else "غير متاح (تأكيد يدوي)",
                    highlight = targetReached
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onFinishEarly) {
                        Text("إنهاء وحساب النتيجة الآن")
                    }
                    TextButton(onClick = onResetSession) {
                        Text("إلغاء الجلسة")
                    }
                }
            }
        }

        // Error banner (clear Arabic explanation)
        val errText = observeState.errorMessage ?: gravityState.statusMessageArabic
        if (errText != null) {
            RamsPanel(backgroundColor = MaterialTheme.colorScheme.surfaceVariant) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = "تنبيه", tint = MaterialTheme.colorScheme.error)
                    Text(
                        text = errText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Primary Shutter + Guided Session Bar
        RamsPanel {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (observeState.capturePhase) {
                            CapturePhase.IDLE -> "جاهز للرصد (تأخير ٣ ثوانٍ + ١٠ إطارات)"
                            CapturePhase.COUNTDOWN -> "انتظار استقرار الهاتف: ${observeState.countdownSeconds}..."
                            CapturePhase.CAPTURING_BURST -> "التقاط الإطار ${observeState.burstProgress} من 10..."
                            CapturePhase.SOLVING -> "تكديس الإطارات ومطابقة النجوم..."
                            CapturePhase.ROTATE_180_PROMPT -> "التقاط اللقطة ${observeState.sessionShots.size + 1} من ${observeState.targetSessionShots}"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "اللقطات المنجزة: ${observeState.sessionShots.size} / ${observeState.targetSessionShots}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val isBusy = observeState.capturePhase == CapturePhase.COUNTDOWN ||
                    observeState.capturePhase == CapturePhase.CAPTURING_BURST ||
                    observeState.capturePhase == CapturePhase.SOLVING

                RoundShutterButton(
                    onClick = { if (isBusy) onCancelCapture() else onShutterClick() },
                    enabled = hasCameraPermission && observeState.catalogReady && observeState.selectedLens != null,
                    isBusy = isBusy,
                    labelCenter = when (observeState.capturePhase) {
                        CapturePhase.COUNTDOWN -> "${observeState.countdownSeconds}"
                        CapturePhase.CAPTURING_BURST -> "${observeState.burstProgress}"
                        CapturePhase.SOLVING -> "..."
                        else -> null
                    }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))

            // Guided session shot count selector
            Text("عدد لقطات الجلسة الموجّهة", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "لقطة واحدة", 2 to "لقطتان (١٨٠°)", 4 to "٤ لقطات").forEach { (count, label) ->
                    FilterChip(
                        selected = observeState.targetSessionShots == count,
                        onClick = { onSetGuidedShots(count) },
                        label = { Text(label) }
                    )
                }
            }
        }

        // Lens & Exposure Controls + Test Mode Entry
        RamsPanel {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("العدسة والتعريض", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showManualExposurePanel = !showManualExposurePanel }) {
                        Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("التعريض")
                    }
                    OutlinedButton(
                        onClick = { showTestModeDialog = true },
                        modifier = Modifier.testTag("test_mode_button")
                    ) {
                        Icon(Icons.Outlined.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("وضع الاختبار")
                    }
                }
            }

            if (observeState.lenses.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    observeState.lenses.forEach { lens ->
                        FilterChip(
                            selected = lens.cameraId == observeState.selectedLens?.cameraId,
                            onClick = { onSelectLens(lens) },
                            label = { Text(lens.labelArabic) }
                        )
                    }
                }
            }

            if (showManualExposurePanel) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(12.dp))

                val exp = observeState.exposureSettings
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ضبط تلقائي للسماء الليلية", style = MaterialTheme.typography.bodyLarge)
                    Switch(
                        checked = exp.autoTuneSky,
                        onCheckedChange = { onUpdateExposure(exp.copy(autoTuneSky = it)) }
                    )
                }

                if (!exp.autoTuneSky) {
                    val lens = observeState.selectedLens
                    val minIso = (lens?.minIso ?: 100).toFloat()
                    val maxIso = (lens?.maxIso ?: 3200).toFloat().coerceAtLeast(minIso + 100f)
                    val maxExpMs = ((lens?.maxExposureNs ?: 1_000_000_000L) / 1_000_000L)
                        .toInt().coerceIn(200, 2500).toFloat()

                    Spacer(Modifier.height(8.dp))
                    Text("حساسية ISO: ${exp.manualIso}", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = exp.manualIso.toFloat().coerceIn(minIso, maxIso),
                        onValueChange = { onUpdateExposure(exp.copy(manualIso = it.roundToInt())) },
                        valueRange = minIso..maxIso
                    )

                    Text("مدة التعريض: ${exp.manualExposureMs} مللي ثانية", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = exp.manualExposureMs.toFloat().coerceIn(50f, maxExpMs),
                        onValueChange = { onUpdateExposure(exp.copy(manualExposureMs = it.roundToInt())) },
                        valueRange = 50f..maxExpMs
                    )
                }
            }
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

    if (showTestModeDialog) {
        TestModeDialog(
            isBusy = testModeBusy,
            message = testModeMessage,
            onDismiss = { showTestModeDialog = false },
            onRunSolve = onSolveTestImage
        )
    }
}

@Composable
private fun TestModeDialog(
    isBusy: Boolean,
    message: String?,
    onDismiss: () -> Unit,
    onRunSolve: (Uri, String, Double, Double, Double, Int, Boolean) -> Unit
) {
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var utcInput by remember { mutableStateOf("2026-11-20T21:30:00Z") }
    var gxInput by remember { mutableStateOf("0.0") }
    var gyInput by remember { mutableStateOf("0.0") }
    var gzInput by remember { mutableStateOf("-9.81") }
    var orientDeg by remember { mutableIntStateOf(90) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) selectedUri = uri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("وضع الاختبار — استيراد صورة") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "استورد صورة للسماء الليلية وأدخل التوقيت العالمي ومتجه الجاذبية يدوياً لاختبار المحرك دون كاميرا.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (selectedUri == null) "اختيار صورة من الجهاز" else "تم اختيار الصورة (تغيير)")
                }

                OutlinedTextField(
                    value = utcInput,
                    onValueChange = { utcInput = it },
                    label = { Text("الوقت العالمي UTC (ISO-8601)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = gxInput,
                        onValueChange = { gxInput = it },
                        label = { Text("Gx") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = gyInput,
                        onValueChange = { gyInput = it },
                        label = { Text("Gy") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = gzInput,
                        onValueChange = { gzInput = it },
                        label = { Text("Gz") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text("زاوية توجيه المستشعر (°):", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 90, 180, 270).forEach { deg ->
                        FilterChip(
                            selected = orientDeg == deg,
                            onClick = { orientDeg = deg },
                            label = { Text("$deg°") }
                        )
                    }
                }

                if (isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("جارٍ تحليل النجوم ومطابقة اللوحة...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (message != null) {
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedUri != null && !isBusy,
                onClick = {
                    val uri = selectedUri ?: return@Button
                    val gx = gxInput.toDoubleOrNull() ?: 0.0
                    val gy = gyInput.toDoubleOrNull() ?: 0.0
                    val gz = gzInput.toDoubleOrNull() ?: -9.81
                    onRunSolve(uri, utcInput, gx, gy, gz, orientDeg, false)
                }
            ) {
                Text("حساب الموقع")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إغلاق") }
        }
    )
}
