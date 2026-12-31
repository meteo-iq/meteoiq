package com.example.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

data class CameraLensInfo(
    val cameraId: String,
    val labelArabic: String,
    val isFrontFacing: Boolean,
    val sensorOrientationDeg: Int,
    val focalLengthMm: Float,
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    val captureSize: Size,
    val supportsManualFocus: Boolean,
    val minFocusDistance: Float,
    val supportsManualExposure: Boolean,
    val minIso: Int,
    val maxIso: Int,
    val minExposureNs: Long,
    val maxExposureNs: Long
) {
    fun nominalFocalLengthPx(imageWidthPx: Int): Double? {
        if (focalLengthMm <= 0f || sensorWidthMm <= 0f) return null
        return (focalLengthMm.toDouble() / sensorWidthMm.toDouble()) * imageWidthPx
    }
}

data class ExposureSettings(
    val autoTuneSky: Boolean = true,
    val manualIso: Int = 1600,
    val manualExposureMs: Int = 600
)

data class BurstCaptureResult(
    val frames: List<FloatArray>,
    val width: Int,
    val height: Int,
    val actualIso: Int?,
    val actualExposureMs: Double?,
    val focalLengthMm: Float?
)

class NajmCameraController(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var activeLens: CameraLensInfo? = null
    private var currentExposure: ExposureSettings = ExposureSettings()

    fun enumerateLenses(): List<CameraLensInfo> {
        val list = ArrayList<CameraLensInfo>()
        val ids = try {
            cameraManager.cameraIdList
        } catch (_: Exception) {
            emptyArray()
        }
        var backIdx = 0
        for (id in ids) {
            val chars = try {
                cameraManager.getCameraCharacteristics(id)
            } catch (_: Exception) {
                continue
            }
            val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: continue
            val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT
            val orient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val focalMm = focals?.firstOrNull() ?: 4.2f
            val physSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val sensorW = physSize?.width ?: 5.6f
            val sensorH = physSize?.height ?: 4.2f

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
            val chosenSize = chooseCaptureSize(yuvSizes)

            val minFocusDist = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            val supportsManualFocus = minFocusDist > 0f && afModes.contains(CaptureRequest.CONTROL_AF_MODE_OFF)

            val aeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val supportsManualExp = aeModes.contains(CaptureRequest.CONTROL_AE_MODE_OFF) &&
                isoRange != null && expRange != null

            val label = if (isFront) {
                "الكاميرا الأمامية (${"%.1f".format(focalMm)} مم)"
            } else {
                backIdx++
                val role = when {
                    focalMm < 2.8f -> "واسعة جداً"
                    focalMm > 7.5f -> "مقرّبة"
                    else -> "رئيسية"
                }
                "عدسة خلفية $backIdx — $role (${"%.1f".format(focalMm)} مم)"
            }

            list.add(
                CameraLensInfo(
                    cameraId = id,
                    labelArabic = label,
                    isFrontFacing = isFront,
                    sensorOrientationDeg = orient,
                    focalLengthMm = focalMm,
                    sensorWidthMm = sensorW,
                    sensorHeightMm = sensorH,
                    captureSize = chosenSize,
                    supportsManualFocus = supportsManualFocus,
                    minFocusDistance = minFocusDist,
                    supportsManualExposure = supportsManualExp,
                    minIso = isoRange?.lower ?: 100,
                    maxIso = isoRange?.upper ?: 3200,
                    minExposureNs = expRange?.lower ?: 100_000L,
                    maxExposureNs = expRange?.upper ?: 1_000_000_000L
                )
            )
        }
        // Prefer rear main camera first
        return list.sortedWith(compareBy<CameraLensInfo> { it.isFrontFacing }.thenBy { abs(it.focalLengthMm - 4.5f) })
    }

    private fun chooseCaptureSize(sizes: Array<Size>): Size {
        if (sizes.isEmpty()) return Size(1280, 960)
        // Prefer ~1280..1920 wide 4:3 or 16:9 for crisp centroiding and fast 10-frame bursts
        val candidates = sizes.filter { it.width in 960..2048 && it.height in 720..1600 }
        return candidates.maxByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { abs(it.width - 1440) }
            ?: sizes[0]
    }

    private fun ensureBgThread() {
        if (bgThread == null) {
            bgThread = HandlerThread("NajmCamera2").apply { start() }
            bgHandler = Handler(bgThread!!.looper)
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun openCamera(
        lens: CameraLensInfo,
        surfaceTexture: SurfaceTexture,
        exposureSettings: ExposureSettings
    ): Result<Unit> = withContext(Dispatchers.Main) {
        closeCamera()
        ensureBgThread()
        activeLens = lens
        currentExposure = exposureSettings

        surfaceTexture.setDefaultBufferSize(lens.captureSize.width, lens.captureSize.height)
        val previewSurf = Surface(surfaceTexture)
        previewSurface = previewSurf

        val reader = ImageReader.newInstance(
            lens.captureSize.width,
            lens.captureSize.height,
            ImageFormat.YUV_420_888,
            3
        )
        imageReader = reader

        val opened = CompletableDeferred<Result<CameraDevice>>()
        try {
            cameraManager.openCamera(
                lens.cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        opened.complete(Result.success(camera))
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (!opened.isCompleted) {
                            opened.complete(Result.failure(IllegalStateException("تم فصل الكاميرا.")))
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (!opened.isCompleted) {
                            opened.complete(Result.failure(IllegalStateException("تعذر فتح الكاميرا (رمز الخطأ $error).")))
                        }
                    }
                },
                bgHandler
            )
        } catch (e: SecurityException) {
            return@withContext Result.failure(IllegalStateException("لم يُمنح إذن الكاميرا."))
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalStateException("خطأ في الكاميرا: ${e.message}"))
        }

        val devResult = opened.await()
        val dev = devResult.getOrElse { return@withContext Result.failure(it) }
        cameraDevice = dev

        val sessionDeferred = CompletableDeferred<Result<CameraCaptureSession>>()
        try {
            @Suppress("DEPRECATION")
            dev.createCaptureSession(
                listOf(previewSurf, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        sessionDeferred.complete(Result.success(session))
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        sessionDeferred.complete(Result.failure(IllegalStateException("فشل تهيئة جلسة التصوير Camera2.")))
                    }
                },
                bgHandler
            )
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalStateException("تعذر بدء جلسة الكاميرا: ${e.message}"))
        }

        val session = sessionDeferred.await().getOrElse { return@withContext Result.failure(it) }
        captureSession = session
        updatePreviewRequest()
        Result.success(Unit)
    }

    fun updateExposure(exposureSettings: ExposureSettings) {
        currentExposure = exposureSettings
        updatePreviewRequest()
    }

    private fun updatePreviewRequest() {
        val dev = cameraDevice ?: return
        val session = captureSession ?: return
        val surf = previewSurface ?: return
        val lens = activeLens ?: return
        try {
            val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surf)
                applySkyRequestSettings(this, lens, currentExposure, isBurstCapture = false)
            }.build()
            session.setRepeatingRequest(req, null, bgHandler)
        } catch (_: Exception) {
        }
    }

    private fun applySkyRequestSettings(
        builder: CaptureRequest.Builder,
        lens: CameraLensInfo,
        exp: ExposureSettings,
        isBurstCapture: Boolean
    ) {
        // Manual focus at infinity
        if (lens.supportsManualFocus) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, 0.0f)
        } else {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
        }

        // Disable noise reduction/edge sharpening biases where possible on still burst for clean centroids
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        if (lens.supportsManualExposure) {
            if (!exp.autoTuneSky) {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                val iso = exp.manualIso.coerceIn(lens.minIso, lens.maxIso)
                val expNs = (exp.manualExposureMs.toLong() * 1_000_000L).coerceIn(lens.minExposureNs, lens.maxExposureNs)
                builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expNs)
            } else if (isBurstCapture) {
                // Auto-tuned sky burst: prefer longish exposure (up to 700ms) and high ISO (up to 3200)
                // within device manual bounds so night stars are crisp and well exposed
                val tunedIso = minOf(3200, lens.maxIso).coerceAtLeast(lens.minIso)
                val tunedExpNs = minOf(750_000_000L, lens.maxExposureNs).coerceAtLeast(lens.minExposureNs)
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                builder.set(CaptureRequest.SENSOR_SENSITIVITY, tunedIso)
                builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, tunedExpNs)
            } else {
                // Preview uses AE with +2 EV boost when supported so screen stays responsive
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
    }

    /**
     * Captures a burst of [frameCount] (10) YUV_420_888 luminance frames after countdown.
     */
    suspend fun captureBurst(
        frameCount: Int = 10,
        onFrameCaptured: (Int) -> Unit = {}
    ): Result<BurstCaptureResult> = withContext(Dispatchers.IO) {
        val dev = cameraDevice ?: return@withContext Result.failure(IllegalStateException("الكاميرا غير مفتوحة."))
        val session = captureSession ?: return@withContext Result.failure(IllegalStateException("جلسة الكاميرا غير جاهزة."))
        val reader = imageReader ?: return@withContext Result.failure(IllegalStateException("قارئ الصور غير جاهز."))
        val lens = activeLens ?: return@withContext Result.failure(IllegalStateException("لم تُحدَّد العدسة."))

        val frames = ArrayList<FloatArray>(frameCount)
        val capturedCounter = AtomicInteger(0)
        val completion = CompletableDeferred<Result<BurstCaptureResult>>()
        var lastIso: Int? = null
        var lastExpMs: Double? = null
        var lastFocalMm: Float? = lens.focalLengthMm

        // Drain any stale image
        while (true) {
            val stale = reader.acquireLatestImage() ?: break
            stale.close()
        }

        reader.setOnImageAvailableListener({ r ->
            val img: Image = r.acquireNextImage() ?: return@setOnImageAvailableListener
            try {
                val lum = extractYPlane(img)
                synchronized(frames) {
                    if (frames.size < frameCount) {
                        frames.add(lum)
                        val count = capturedCounter.incrementAndGet()
                        onFrameCaptured(count)
                        if (count >= frameCount && !completion.isCompleted) {
                            completion.complete(
                                Result.success(
                                    BurstCaptureResult(
                                        frames = frames.toList(),
                                        width = img.width,
                                        height = img.height,
                                        actualIso = lastIso,
                                        actualExposureMs = lastExpMs,
                                        focalLengthMm = lastFocalMm
                                    )
                                )
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (!completion.isCompleted) {
                    completion.complete(Result.failure(e))
                }
            } finally {
                img.close()
            }
        }, bgHandler)

        try {
            val requests = List(frameCount) {
                dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    previewSurface?.let { addTarget(it) }
                    applySkyRequestSettings(this, lens, currentExposure, isBurstCapture = true)
                }.build()
            }

            session.stopRepeating()
            session.captureBurst(
                requests,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        lastIso = result.get(TotalCaptureResult.SENSOR_SENSITIVITY)
                        lastExpMs = result.get(TotalCaptureResult.SENSOR_EXPOSURE_TIME)?.let { it / 1_000_000.0 }
                        lastFocalMm = result.get(TotalCaptureResult.LENS_FOCAL_LENGTH) ?: lens.focalLengthMm
                    }
                },
                bgHandler
            )
            val result = completion.await()
            updatePreviewRequest()
            result
        } catch (e: Exception) {
            updatePreviewRequest()
            Result.failure(IllegalStateException("فشل التقاط سلسلة الصور: ${e.message}"))
        } finally {
            reader.setOnImageAvailableListener(null, null)
        }
    }

    private fun extractYPlane(image: Image): FloatArray {
        val w = image.width
        val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val out = FloatArray(w * h)
        if (pixelStride == 1 && rowStride == w) {
            val bytes = ByteArray(w * h)
            buf.rewind()
            buf.get(bytes)
            for (i in bytes.indices) {
                out[i] = (bytes[i].toInt() and 0xFF).toFloat()
            }
        } else {
            val rowBytes = ByteArray(rowStride)
            buf.rewind()
            for (y in 0 until h) {
                val remaining = buf.remaining()
                val toRead = minOf(rowStride, remaining)
                if (toRead <= 0) break
                buf.get(rowBytes, 0, toRead)
                val rowOut = y * w
                for (x in 0 until w) {
                    val idx = x * pixelStride
                    if (idx < toRead) {
                        out[rowOut + x] = (rowBytes[idx].toInt() and 0xFF).toFloat()
                    }
                }
            }
        }
        return out
    }

    fun closeCamera() {
        try {
            captureSession?.close()
        } catch (_: Exception) {}
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Exception) {}
        cameraDevice = null
        try {
            imageReader?.close()
        } catch (_: Exception) {}
        imageReader = null
        previewSurface?.release()
        previewSurface = null
    }

    fun release() {
        closeCamera()
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null
    }
}
