package com.example.ui

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.astronomy.AstronomyMath
import com.example.astronomy.FrameTransforms
import com.example.astronomy.Mat3
import com.example.astronomy.SessionEstimator
import com.example.astronomy.Vec3
import com.example.camera.CameraLensInfo
import com.example.camera.ExposureSettings
import com.example.camera.GravityLiveState
import com.example.camera.GravitySensorMonitor
import com.example.camera.NajmCameraController
import com.example.data.CalibrationEntity
import com.example.data.NajmDatabase
import com.example.data.NajmRepository
import com.example.data.NajmSettings
import com.example.data.NajmSettingsRepository
import com.example.data.ObservationHistoryEntity
import com.example.data.ThemeMode
import com.example.map.GeoJsonMapLoader
import com.example.map.NearestCityInfo
import com.example.map.OfflineWorldMapData
import com.example.solver.ImageStarProcessor
import com.example.solver.PlateSolveResult
import com.example.solver.PlateSolver
import com.example.solver.StarCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.math.acos
import kotlin.math.roundToInt

enum class NajmRoute(val route: String, val labelArabic: String) {
    OBSERVE("observe", "الرصد"),
    RESULT("result", "النتيجة"),
    MAP("map", "الخريطة"),
    CALIBRATION("calibration", "المعايرة"),
    HISTORY("history", "السجل"),
    SETTINGS("settings", "الإعدادات")
}

enum class CapturePhase {
    IDLE,
    COUNTDOWN,
    CAPTURING_BURST,
    SOLVING,
    ROTATE_180_PROMPT
}

data class SessionResultUi(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val errorRadiusKm: Double,
    val angularSpreadDeg: Double,
    val isCalibrated: Boolean,
    val calibrationResidualDeg: Double,
    val lensLabel: String,
    val acceptedShots: List<SessionEstimator.ShotEstimate>,
    val rejectedShotIds: List<Int>,
    val nearestCity: NearestCityInfo?,
    val timestampMillis: Long,
    val isTestMode: Boolean,
    val fieldCenterRaDeg: Double,
    val fieldCenterDecDeg: Double,
    val fovHorizontalDeg: Double,
    val hotPixelsRemoved: Int
)

data class CalibrationShotRecord(
    val shotNumber: Int,
    val zenithCamGrav: Vec3,
    val zenithCamTrue: Vec3,
    val focalLengthPx: Double,
    val k1: Double,
    val matchedStars: Int,
    val rmsArcsec: Double,
    val discrepancyDeg: Double
)

data class ObserveUiState(
    val lenses: List<CameraLensInfo> = emptyList(),
    val selectedLens: CameraLensInfo? = null,
    val exposureSettings: ExposureSettings = ExposureSettings(),
    val capturePhase: CapturePhase = CapturePhase.IDLE,
    val countdownSeconds: Int = 0,
    val burstProgress: Int = 0,
    val sessionShots: List<SessionEstimator.ShotEstimate> = emptyList(),
    val targetSessionShots: Int = 2,
    val errorMessage: String? = null,
    val statusInfo: String? = null,
    val cameraError: String? = null,
    val catalogReady: Boolean = false,
    val catalogStarCount: Int = 0,
    val catalogQuadCount: Int = 0
)

data class CalibrationUiState(
    val knownLatInput: String = "24.7136",
    val knownLonInput: String = "46.6753",
    val pickingOnMap: Boolean = false,
    val shots: List<CalibrationShotRecord> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isBusy: Boolean = false
)

class NajmViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = NajmRepository(NajmDatabase.getInstance(application))
    private val settingsRepo = NajmSettingsRepository(application)
    val cameraController = NajmCameraController(application)
    val gravityMonitor = GravitySensorMonitor(application)

    val settings: StateFlow<NajmSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NajmSettings())

    val calibrations: StateFlow<List<CalibrationEntity>> = repo.allCalibrations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val history: StateFlow<List<ObservationHistoryEntity>> = repo.allObservations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val gravityState: StateFlow<GravityLiveState> = gravityMonitor.liveState

    private val _observeState = MutableStateFlow(ObserveUiState())
    val observeState: StateFlow<ObserveUiState> = _observeState.asStateFlow()

    private val _calibrationState = MutableStateFlow(CalibrationUiState())
    val calibrationState: StateFlow<CalibrationUiState> = _calibrationState.asStateFlow()

    private val _latestResult = MutableStateFlow<SessionResultUi?>(null)
    val latestResult: StateFlow<SessionResultUi?> = _latestResult.asStateFlow()

    private val _mapData = MutableStateFlow<OfflineWorldMapData?>(null)
    val mapData: StateFlow<OfflineWorldMapData?> = _mapData.asStateFlow()

    private val _testModeBusy = MutableStateFlow(false)
    val testModeBusy: StateFlow<Boolean> = _testModeBusy.asStateFlow()

    private val _testModeMessage = MutableStateFlow<String?>(null)
    val testModeMessage: StateFlow<String?> = _testModeMessage.asStateFlow()

    @Volatile
    private var starCatalog: StarCatalog? = null

    @Volatile
    private var plateSolver: PlateSolver? = null

    private var activeCaptureJob: Job? = null
    private var lastSurfaceTexture: SurfaceTexture? = null
    private var lastFieldRaDeg = 0.0
    private var lastFieldDecDeg = 0.0
    private var lastFovDeg = 0.0
    private var lastHotRemoved = 0

    init {
        val lenses = cameraController.enumerateLenses()
        _observeState.update {
            it.copy(
                lenses = lenses,
                selectedLens = lenses.firstOrNull()
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val cat = StarCatalog.loadFromAssets(getApplication())
                starCatalog = cat
                plateSolver = PlateSolver(cat)
                _observeState.update {
                    it.copy(
                        catalogReady = true,
                        catalogStarCount = cat.stars.size,
                        catalogQuadCount = cat.quadCount
                    )
                }
            }.onFailure { err ->
                _observeState.update {
                    it.copy(errorMessage = "فشل تحميل فهرس النجوم المدمج: ${err.message}")
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val map = GeoJsonMapLoader.loadFromAssets(getApplication())
                _mapData.value = map
            }
        }
        viewModelScope.launch {
            settingsRepo.settings.collect { s ->
                if (s.selectedLensId.isNotBlank()) {
                    val match = _observeState.value.lenses.firstOrNull { it.cameraId == s.selectedLensId }
                    if (match != null && match.cameraId != _observeState.value.selectedLens?.cameraId) {
                        selectLens(match)
                    }
                }
            }
        }
    }

    fun startSensors() = gravityMonitor.start()
    fun stopSensors() = gravityMonitor.stop()

    fun attachCameraPreview(surfaceTexture: SurfaceTexture) {
        lastSurfaceTexture = surfaceTexture
        val lens = _observeState.value.selectedLens ?: return
        viewModelScope.launch {
            val res = cameraController.openCamera(
                lens = lens,
                surfaceTexture = surfaceTexture,
                exposureSettings = _observeState.value.exposureSettings
            )
            _observeState.update {
                it.copy(cameraError = res.exceptionOrNull()?.message)
            }
        }
    }

    fun detachCameraPreview() {
        cameraController.closeCamera()
        lastSurfaceTexture = null
    }

    fun selectLens(lens: CameraLensInfo) {
        _observeState.update { it.copy(selectedLens = lens, cameraError = null) }
        viewModelScope.launch { settingsRepo.setSelectedLensId(lens.cameraId) }
        val st = lastSurfaceTexture ?: return
        viewModelScope.launch {
            val res = cameraController.openCamera(
                lens = lens,
                surfaceTexture = st,
                exposureSettings = _observeState.value.exposureSettings
            )
            _observeState.update { it.copy(cameraError = res.exceptionOrNull()?.message) }
        }
    }

    fun updateExposure(exp: ExposureSettings) {
        _observeState.update { it.copy(exposureSettings = exp) }
        cameraController.updateExposure(exp)
    }

    fun setGuidedShotCount(count: Int) {
        _observeState.update { it.copy(targetSessionShots = count.coerceIn(1, 4)) }
    }

    fun cancelCapture() {
        activeCaptureJob?.cancel()
        gravityMonitor.stopYawTracking()
        _observeState.update {
            it.copy(
                capturePhase = CapturePhase.IDLE,
                countdownSeconds = 0,
                burstProgress = 0
            )
        }
    }

    fun resetSession() {
        cancelCapture()
        _observeState.update {
            it.copy(
                sessionShots = emptyList(),
                errorMessage = null,
                statusInfo = null
            )
        }
    }

    fun triggerObservationCapture(onSessionCompleted: () -> Unit) {
        if (activeCaptureJob?.isActive == true) return
        val lens = _observeState.value.selectedLens
        if (lens == null) {
            _observeState.update { it.copy(errorMessage = "لم يتم العثور على كاميرا متاحة على الجهاز.") }
            return
        }
        if (!gravityMonitor.liveState.value.hasGravitySensor) {
            _observeState.update {
                it.copy(errorMessage = "حساس الجاذبية (TYPE_GRAVITY) غير متوفر. استخدم وضع الاختبار لإدخال متجه الجاذبية يدوياً.")
            }
            return
        }
        val solver = plateSolver
        if (solver == null) {
            _observeState.update { it.copy(errorMessage = "جارٍ تجهيز فهرس النجوم، انتظر لحظة ثم أعد المحاولة.") }
            return
        }

        activeCaptureJob = viewModelScope.launch {
            _observeState.update { it.copy(errorMessage = null, statusInfo = null) }

            // 3-second delay to let hand vibration settle
            for (sec in 3 downTo 1) {
                _observeState.update {
                    it.copy(capturePhase = CapturePhase.COUNTDOWN, countdownSeconds = sec)
                }
                delay(1000)
            }

            // Capture 10-frame burst while recording TYPE_GRAVITY
            _observeState.update {
                it.copy(capturePhase = CapturePhase.CAPTURING_BURST, burstProgress = 0)
            }
            gravityMonitor.beginBurstRecording()
            val burstRes = cameraController.captureBurst(frameCount = 10) { captured ->
                _observeState.update { it.copy(burstProgress = captured) }
            }
            val gravRecording = gravityMonitor.finishBurstRecording()

            val burst = burstRes.getOrElse { err ->
                _observeState.update {
                    it.copy(
                        capturePhase = CapturePhase.IDLE,
                        errorMessage = err.message ?: "فشل التقاط الصور."
                    )
                }
                return@launch
            }
            if (gravRecording == null) {
                _observeState.update {
                    it.copy(
                        capturePhase = CapturePhase.IDLE,
                        errorMessage = "تعذر قراءة حساس الجاذبية أثناء الالتقاط."
                    )
                }
                return@launch
            }

            _observeState.update { it.copy(capturePhase = CapturePhase.SOLVING) }

            val offsetSec = settings.value.clockOffsetSeconds
            val obsInstant = Instant.now().plusSeconds(offsetSec)
            val savedCal = repo.getCalibration(lens.cameraId)

            val solveOutcome = withContext(Dispatchers.Default) {
                val detRes = ImageStarProcessor.processBurst(
                    frames = burst.frames,
                    width = burst.width,
                    height = burst.height,
                    gravityJitterDeg = gravRecording.jitterDeg
                )
                if (detRes.quality.failureMessageArabic != null) {
                    return@withContext Result.failure<Pair<SessionEstimator.ShotEstimate, Int>>(
                        IllegalStateException(detRes.quality.failureMessageArabic)
                    )
                }

                val calMatrix = savedCal?.toBoresightMatrix() ?: Mat3.IDENTITY
                val zenithCam = FrameTransforms.gravityToCameraZenith(
                    gravityDev = gravRecording.meanGravityDev,
                    sensorOrientationDeg = lens.sensorOrientationDeg,
                    isFrontFacing = lens.isFrontFacing,
                    boresightCalibration = calMatrix
                )
                val focalHint = savedCal?.focalLengthPx ?: lens.nominalFocalLengthPx(burst.width)
                val k1Hint = savedCal?.k1 ?: 0.0

                val plateRes = solver.solve(
                    detectedStars = detRes.stars,
                    imageWidth = burst.width,
                    imageHeight = burst.height,
                    focalLengthHintPx = focalHint,
                    k1Hint = k1Hint,
                    zenithCamHint = zenithCam,
                    observationInstant = obsInstant
                )
                when (plateRes) {
                    is PlateSolveResult.Failure -> {
                        Result.failure(IllegalStateException(plateRes.reasonArabic))
                    }
                    is PlateSolveResult.Success -> {
                        val zenithJ2000 = (plateRes.rCamFromJ2000.transpose() * zenithCam).normalized()
                        val geo = AstronomyMath.zenithJ2000ToGeo(zenithJ2000, obsInstant)
                        lastFieldRaDeg = plateRes.fieldCenterRaDeg
                        lastFieldDecDeg = plateRes.fieldCenterDecDeg
                        lastFovDeg = plateRes.fovHorizontalDeg
                        lastHotRemoved = detRes.quality.hotPixelsRemoved

                        val shotIdx = _observeState.value.sessionShots.size + 1
                        val est = SessionEstimator.ShotEstimate(
                            id = shotIdx,
                            latitudeDeg = geo.latitudeDeg,
                            longitudeDeg = geo.longitudeDeg,
                            zenithJ2000 = zenithJ2000,
                            matchRmsArcsec = plateRes.rmsArcsec,
                            matchedStars = plateRes.matchedStars,
                            rotationAzimuthDeg = gravityMonitor.liveState.value.yawDeltaDeg
                        )
                        Result.success(est to detRes.quality.hotPixelsRemoved)
                    }
                }
            }

            solveOutcome.onFailure { err ->
                _observeState.update {
                    it.copy(
                        capturePhase = CapturePhase.IDLE,
                        errorMessage = err.message ?: "فشل حل لوحة النجوم."
                    )
                }
                return@launch
            }

            val (shotEst, _) = solveOutcome.getOrThrow()
            val updatedShots = _observeState.value.sessionShots + shotEst
            val targetCount = _observeState.value.targetSessionShots

            if (updatedShots.size < targetCount) {
                gravityMonitor.resetYawTracking()
                _observeState.update {
                    it.copy(
                        sessionShots = updatedShots,
                        capturePhase = CapturePhase.ROTATE_180_PROMPT,
                        statusInfo = "نجحت اللقطة ${updatedShots.size} (${shotEst.matchedStars} نجوم). أدر الهاتف ١٨٠° حول المحور الرأسي ثم التقط اللقطة التالية."
                    )
                }
            } else {
                gravityMonitor.stopYawTracking()
                finalizeSession(
                    shots = updatedShots,
                    lens = lens,
                    savedCal = savedCal,
                    obsInstant = obsInstant,
                    isTestMode = false
                )
                _observeState.update {
                    it.copy(
                        sessionShots = emptyList(),
                        capturePhase = CapturePhase.IDLE,
                        statusInfo = null
                    )
                }
                onSessionCompleted()
            }
        }
    }

    fun finishSessionEarly(onSessionCompleted: () -> Unit) {
        val shots = _observeState.value.sessionShots
        val lens = _observeState.value.selectedLens ?: return
        if (shots.isEmpty()) return
        gravityMonitor.stopYawTracking()
        viewModelScope.launch {
            val savedCal = repo.getCalibration(lens.cameraId)
            finalizeSession(
                shots = shots,
                lens = lens,
                savedCal = savedCal,
                obsInstant = Instant.now().plusSeconds(settings.value.clockOffsetSeconds),
                isTestMode = false
            )
            _observeState.update {
                it.copy(
                    sessionShots = emptyList(),
                    capturePhase = CapturePhase.IDLE,
                    statusInfo = null
                )
            }
            onSessionCompleted()
        }
    }

    private suspend fun finalizeSession(
        shots: List<SessionEstimator.ShotEstimate>,
        lens: CameraLensInfo?,
        savedCal: CalibrationEntity?,
        obsInstant: Instant,
        isTestMode: Boolean
    ) {
        val isCal = savedCal != null
        val calResidual = savedCal?.residualDeg ?: 0.0
        val combined = SessionEstimator.combineShots(
            shots = shots,
            calibrationResidualDeg = calResidual,
            isCalibrated = isCal
        )
        val nearest = _mapData.value?.findNearestCity(combined.latitudeDeg, combined.longitudeDeg)
        val lensLabel = lens?.labelArabic ?: "صورة مستوردة (وضع الاختبار)"

        val ui = SessionResultUi(
            latitudeDeg = combined.latitudeDeg,
            longitudeDeg = combined.longitudeDeg,
            errorRadiusKm = combined.errorRadiusKm,
            angularSpreadDeg = combined.angularSpreadDeg,
            isCalibrated = isCal,
            calibrationResidualDeg = calResidual,
            lensLabel = lensLabel,
            acceptedShots = combined.acceptedShots,
            rejectedShotIds = combined.rejectedShotIds,
            nearestCity = nearest,
            timestampMillis = obsInstant.toEpochMilli(),
            isTestMode = isTestMode,
            fieldCenterRaDeg = lastFieldRaDeg,
            fieldCenterDecDeg = lastFieldDecDeg,
            fovHorizontalDeg = lastFovDeg,
            hotPixelsRemoved = lastHotRemoved
        )
        _latestResult.value = ui

        val meanRms = combined.acceptedShots.map { it.matchRmsArcsec }.average()
        val meanStars = combined.acceptedShots.map { it.matchedStars }.average().roundToInt()

        repo.saveObservation(
            ObservationHistoryEntity(
                timestampMillis = obsInstant.toEpochMilli(),
                latitudeDeg = combined.latitudeDeg,
                longitudeDeg = combined.longitudeDeg,
                errorRadiusKm = combined.errorRadiusKm,
                matchedStars = meanStars,
                rmsArcsec = meanRms,
                shotCount = combined.acceptedShots.size,
                isCalibrated = isCal,
                nearestCity = nearest?.city?.displayName ?: "غير متوفر",
                nearestCityDistKm = nearest?.distanceKm ?: 0.0,
                nearestCityDir = nearest?.directionArabic ?: "",
                lensId = lens?.cameraId ?: "test_import",
                isTestMode = isTestMode
            )
        )
    }

    /**
     * Test Mode: solve an imported sky photo with manually supplied UTC timestamp and gravity vector.
     */
    fun solveImportedTestImage(
        imageUri: Uri,
        utcIsoString: String,
        gx: Double,
        gy: Double,
        gz: Double,
        sensorOrientationDeg: Int,
        isFrontFacing: Boolean,
        onSolved: () -> Unit
    ) {
        val solver = plateSolver
        if (solver == null) {
            _testModeMessage.value = "فهرس النجوم لا يزال قيد التحميل."
            return
        }
        val parsedInstant = runCatching { Instant.parse(utcIsoString.trim()) }.getOrNull()
        if (parsedInstant == null) {
            _testModeMessage.value = "صيغة الوقت العالمي UTC غير صالحة. استخدم الصيغة: 2026-12-30T20:15:00Z"
            return
        }
        val gVec = Vec3(gx, gy, gz)
        if (gVec.normSq() < 0.01) {
            _testModeMessage.value = "متجه الجاذبية المدخل قريب من الصفر ولا يحدد اتجاهاً."
            return
        }

        _testModeBusy.value = true
        _testModeMessage.value = null

        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val bmp = getApplication<Application>().contentResolver.openInputStream(imageUri)?.use {
                    BitmapFactory.decodeStream(it)
                } ?: return@withContext Result.failure<SessionResultUi>(
                    IllegalStateException("تعذر فتح الصورة المستوردة.")
                )
                val (lum, w, h) = ImageStarProcessor.bitmapToLuminance(bmp, maxDim = 1600)
                val det = ImageStarProcessor.processBurst(listOf(lum), w, h, gravityJitterDeg = 0.0)
                if (det.quality.failureMessageArabic != null) {
                    return@withContext Result.failure(IllegalStateException(det.quality.failureMessageArabic))
                }
                val zenithCam = FrameTransforms.gravityToCameraZenith(
                    gravityDev = gVec,
                    sensorOrientationDeg = sensorOrientationDeg,
                    isFrontFacing = isFrontFacing,
                    boresightCalibration = Mat3.IDENTITY
                )
                val plate = solver.solve(
                    detectedStars = det.stars,
                    imageWidth = w,
                    imageHeight = h,
                    focalLengthHintPx = null,
                    k1Hint = 0.0,
                    zenithCamHint = zenithCam,
                    observationInstant = parsedInstant
                )
                when (plate) {
                    is PlateSolveResult.Failure -> Result.failure(IllegalStateException(plate.reasonArabic))
                    is PlateSolveResult.Success -> {
                        val zenithJ2000 = (plate.rCamFromJ2000.transpose() * zenithCam).normalized()
                        val geo = AstronomyMath.zenithJ2000ToGeo(zenithJ2000, parsedInstant)
                        lastFieldRaDeg = plate.fieldCenterRaDeg
                        lastFieldDecDeg = plate.fieldCenterDecDeg
                        lastFovDeg = plate.fovHorizontalDeg
                        lastHotRemoved = det.quality.hotPixelsRemoved
                        val shot = SessionEstimator.ShotEstimate(
                            id = 1,
                            latitudeDeg = geo.latitudeDeg,
                            longitudeDeg = geo.longitudeDeg,
                            zenithJ2000 = zenithJ2000,
                            matchRmsArcsec = plate.rmsArcsec,
                            matchedStars = plate.matchedStars
                        )
                        val combined = SessionEstimator.combineShots(listOf(shot), 0.0, isCalibrated = false)
                        val nearest = _mapData.value?.findNearestCity(combined.latitudeDeg, combined.longitudeDeg)
                        val ui = SessionResultUi(
                            latitudeDeg = combined.latitudeDeg,
                            longitudeDeg = combined.longitudeDeg,
                            errorRadiusKm = combined.errorRadiusKm,
                            angularSpreadDeg = combined.angularSpreadDeg,
                            isCalibrated = false,
                            calibrationResidualDeg = 0.0,
                            lensLabel = "وضع الاختبار — صورة مستوردة",
                            acceptedShots = combined.acceptedShots,
                            rejectedShotIds = emptyList(),
                            nearestCity = nearest,
                            timestampMillis = parsedInstant.toEpochMilli(),
                            isTestMode = true,
                            fieldCenterRaDeg = plate.fieldCenterRaDeg,
                            fieldCenterDecDeg = plate.fieldCenterDecDeg,
                            fovHorizontalDeg = plate.fovHorizontalDeg,
                            hotPixelsRemoved = det.quality.hotPixelsRemoved
                        )
                        Result.success(ui)
                    }
                }
            }
            _testModeBusy.value = false
            res.onSuccess { ui ->
                _latestResult.value = ui
                repo.saveObservation(
                    ObservationHistoryEntity(
                        timestampMillis = ui.timestampMillis,
                        latitudeDeg = ui.latitudeDeg,
                        longitudeDeg = ui.longitudeDeg,
                        errorRadiusKm = ui.errorRadiusKm,
                        matchedStars = ui.acceptedShots.firstOrNull()?.matchedStars ?: 0,
                        rmsArcsec = ui.acceptedShots.firstOrNull()?.matchRmsArcsec ?: 0.0,
                        shotCount = 1,
                        isCalibrated = false,
                        nearestCity = ui.nearestCity?.city?.displayName ?: "غير متوفر",
                        nearestCityDistKm = ui.nearestCity?.distanceKm ?: 0.0,
                        nearestCityDir = ui.nearestCity?.directionArabic ?: "",
                        lensId = "test_import",
                        isTestMode = true
                    )
                )
                onSolved()
            }.onFailure { err ->
                _testModeMessage.value = err.message ?: "تعذر حل الصورة المستوردة."
            }
        }
    }

    // --- Calibration actions ---

    fun updateCalibrationCoords(latStr: String, lonStr: String) {
        _calibrationState.update { it.copy(knownLatInput = latStr, knownLonInput = lonStr, errorMessage = null) }
    }

    fun setPickingCalibrationOnMap(picking: Boolean) {
        _calibrationState.update { it.copy(pickingOnMap = picking) }
    }

    fun onMapPickedForCalibration(latDeg: Double, lonDeg: Double) {
        _calibrationState.update {
            it.copy(
                knownLatInput = "%.4f".format(latDeg),
                knownLonInput = "%.4f".format(lonDeg),
                pickingOnMap = false,
                statusMessage = "تم تحديد موقع المعايرة من الخريطة."
            )
        }
    }

    fun captureCalibrationShot() {
        val lens = _observeState.value.selectedLens ?: run {
            _calibrationState.update { it.copy(errorMessage = "لا توجد عدسة محددة.") }
            return
        }
        val knownLat = _calibrationState.value.knownLatInput.toDoubleOrNull()
        val knownLon = _calibrationState.value.knownLonInput.toDoubleOrNull()
        if (knownLat == null || knownLon == null || knownLat !in -90.0..90.0 || knownLon !in -180.0..180.0) {
            _calibrationState.update { it.copy(errorMessage = "أدخل خط عرض (-90 إلى 90) وخط طول (-180 إلى 180) صحيحين.") }
            return
        }
        if (!gravityMonitor.liveState.value.hasGravitySensor) {
            _calibrationState.update { it.copy(errorMessage = "حساس الجاذبية غير متوفر لإجراء المعايرة الميدانية.") }
            return
        }
        val solver = plateSolver ?: run {
            _calibrationState.update { it.copy(errorMessage = "فهرس النجوم لم يكتمل تحميله بعد.") }
            return
        }

        viewModelScope.launch {
            _calibrationState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = "انتظار 3 ثوانٍ ثم التقاط 10 إطارات للمعايرة...") }
            delay(3000)
            gravityMonitor.beginBurstRecording()
            val burstRes = cameraController.captureBurst(frameCount = 10)
            val gravRec = gravityMonitor.finishBurstRecording()
            val burst = burstRes.getOrElse { err ->
                _calibrationState.update { it.copy(isBusy = false, errorMessage = err.message) }
                return@launch
            }
            if (gravRec == null) {
                _calibrationState.update { it.copy(isBusy = false, errorMessage = "تعذر قراءة الجاذبية.") }
                return@launch
            }
            val obsInstant = Instant.now().plusSeconds(settings.value.clockOffsetSeconds)

            val shotRes = withContext(Dispatchers.Default) {
                val det = ImageStarProcessor.processBurst(burst.frames, burst.width, burst.height, gravRec.jitterDeg)
                if (det.quality.failureMessageArabic != null) {
                    return@withContext Result.failure<CalibrationShotRecord>(IllegalStateException(det.quality.failureMessageArabic))
                }
                val zenithCamGrav = FrameTransforms.gravityToCameraZenith(
                    gravityDev = gravRec.meanGravityDev,
                    sensorOrientationDeg = lens.sensorOrientationDeg,
                    isFrontFacing = lens.isFrontFacing,
                    boresightCalibration = Mat3.IDENTITY
                )
                val plate = solver.solve(
                    detectedStars = det.stars,
                    imageWidth = burst.width,
                    imageHeight = burst.height,
                    focalLengthHintPx = lens.nominalFocalLengthPx(burst.width),
                    k1Hint = 0.0,
                    zenithCamHint = zenithCamGrav,
                    observationInstant = obsInstant
                )
                when (plate) {
                    is PlateSolveResult.Failure -> Result.failure(IllegalStateException(plate.reasonArabic))
                    is PlateSolveResult.Success -> {
                        val trueZenithJ2000 = AstronomyMath.geoToZenithJ2000(knownLat, knownLon, obsInstant)
                        val trueZenithCam = (plate.rCamFromJ2000 * trueZenithJ2000).normalized()
                        val discrepancyDeg = Math.toDegrees(zenithCamGrav.angleTo(trueZenithCam))
                        Result.success(
                            CalibrationShotRecord(
                                shotNumber = _calibrationState.value.shots.size + 1,
                                zenithCamGrav = zenithCamGrav,
                                zenithCamTrue = trueZenithCam,
                                focalLengthPx = plate.lensIntrinsics.focalLengthPx,
                                k1 = plate.lensIntrinsics.k1,
                                matchedStars = plate.matchedStars,
                                rmsArcsec = plate.rmsArcsec,
                                discrepancyDeg = discrepancyDeg
                            )
                        )
                    }
                }
            }

            shotRes.onSuccess { rec ->
                val list = _calibrationState.value.shots + rec
                _calibrationState.update {
                    it.copy(
                        isBusy = false,
                        shots = list,
                        statusMessage = "أضيفت لقطة المعايرة #${rec.shotNumber} (انحراف مبدئي ${"%.2f".format(rec.discrepancyDeg)}°). يُنصح بتدوير الهاتف وإضافة 2–4 لقطات قبل الحفظ."
                    )
                }
            }.onFailure { err ->
                _calibrationState.update { it.copy(isBusy = false, errorMessage = err.message) }
            }
        }
    }

    fun saveCalibrationForCurrentLens() {
        val lens = _observeState.value.selectedLens ?: return
        val shots = _calibrationState.value.shots
        if (shots.size < 2) {
            _calibrationState.update { it.copy(errorMessage = "يتطلب حفظ المعايرة لقطتين على الأقل بزوايا تدوير مختلفة.") }
            return
        }
        val knownLat = _calibrationState.value.knownLatInput.toDoubleOrNull() ?: return
        val knownLon = _calibrationState.value.knownLonInput.toDoubleOrNull() ?: return

        viewModelScope.launch {
            val src = shots.map { it.zenithCamGrav }
            val dst = shots.map { it.zenithCamTrue }
            val rCal = Mat3.wahbaRotation(src, dst)
            val residualsDeg = shots.map { Math.toDegrees((rCal * it.zenithCamGrav).angleTo(it.zenithCamTrue)) }
            val rmsResidualDeg = kotlin.math.sqrt(residualsDeg.sumOf { it * it } / residualsDeg.size)
            val meanF = shots.map { it.focalLengthPx }.average()
            val meanK1 = shots.map { it.k1 }.average()

            repo.saveCalibration(
                CalibrationEntity.fromMatrix(
                    lensId = lens.cameraId,
                    lensLabel = lens.labelArabic,
                    focalLengthPx = meanF,
                    k1 = meanK1,
                    matrix = rCal,
                    residualDeg = rmsResidualDeg,
                    shotsUsed = shots.size,
                    knownLat = knownLat,
                    knownLon = knownLon,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
            _calibrationState.update {
                it.copy(
                    shots = emptyList(),
                    statusMessage = "تم حفظ معايرة العدسة بنجاح (المتبقي ${"%.3f".format(rmsResidualDeg)}°)."
                )
            }
        }
    }

    fun clearCalibrationShots() {
        _calibrationState.update { it.copy(shots = emptyList(), statusMessage = null, errorMessage = null) }
    }

    fun deleteSavedCalibration(lensId: String) {
        viewModelScope.launch { repo.deleteCalibration(lensId) }
    }

    fun loadHistoryAsResult(item: ObservationHistoryEntity) {
        val nearest = _mapData.value?.findNearestCity(item.latitudeDeg, item.longitudeDeg)
        _latestResult.value = SessionResultUi(
            latitudeDeg = item.latitudeDeg,
            longitudeDeg = item.longitudeDeg,
            errorRadiusKm = item.errorRadiusKm,
            angularSpreadDeg = item.errorRadiusKm / 111.32,
            isCalibrated = item.isCalibrated,
            calibrationResidualDeg = 0.0,
            lensLabel = if (item.isTestMode) "وضع الاختبار — محفوظ" else "عدسة ${item.lensId}",
            acceptedShots = listOf(
                SessionEstimator.ShotEstimate(
                    id = 1,
                    latitudeDeg = item.latitudeDeg,
                    longitudeDeg = item.longitudeDeg,
                    zenithJ2000 = Vec3.UNIT_Z,
                    matchRmsArcsec = item.rmsArcsec,
                    matchedStars = item.matchedStars
                )
            ),
            rejectedShotIds = emptyList(),
            nearestCity = nearest,
            timestampMillis = item.timestampMillis,
            isTestMode = item.isTestMode,
            fieldCenterRaDeg = 0.0,
            fieldCenterDecDeg = 0.0,
            fovHorizontalDeg = 0.0,
            hotPixelsRemoved = 0
        )
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch { repo.deleteObservation(id) }
    }

    fun clearAllHistory() {
        viewModelScope.launch { repo.clearHistory() }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepo.setThemeMode(mode) }
    }

    fun setRedNightVision(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setRedNightVision(enabled) }
    }

    fun verifyClock(offsetSeconds: Long) {
        viewModelScope.launch { settingsRepo.markClockVerified(offsetSeconds) }
    }

    override fun onCleared() {
        super.onCleared()
        gravityMonitor.stop()
        cameraController.release()
    }
}
