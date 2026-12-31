package com.example.astronomy

import kotlin.math.*

/**
 * Camera pinhole + Brown-Conrady radial distortion model, sensor-to-camera frame mapping,
 * and boresight calibration / multi-shot statistical combination.
 */
data class LensIntrinsics(
    val widthPx: Int,
    val heightPx: Int,
    val focalLengthPx: Double,
    val cx: Double = widthPx * 0.5,
    val cy: Double = heightPx * 0.5,
    val k1: Double = 0.0,
    val k2: Double = 0.0
) {
    /**
     * Convert image pixel (x, y) to unit ray in camera coordinate frame
     * (+x right, +y down, +z forward along optical axis), undistorting radial distortion.
     */
    fun pixelToUnitRay(px: Double, py: Double): Vec3 {
        val xd = (px - cx) / focalLengthPx
        val yd = (py - cy) / focalLengthPx
        // Newton-Raphson undistortion: x_d = x_u * (1 + k1*r^2 + k2*r^4)
        var xu = xd
        var yu = yd
        if (abs(k1) > 1e-9 || abs(k2) > 1e-9) {
            for (iter in 0 until 6) {
                val r2 = xu * xu + yu * yu
                val radial = 1.0 + k1 * r2 + k2 * r2 * r2
                if (abs(radial) < 1e-6) break
                xu = xd / radial
                yu = yd / radial
            }
        }
        return Vec3(xu, yu, 1.0).normalized()
    }

    /**
     * Project a camera-frame unit vector to image pixel (x, y) applying radial distortion.
     * Returns null if behind camera or outside a generous margin.
     */
    fun unitRayToPixel(rayCam: Vec3): Pair<Double, Double>? {
        if (rayCam.z <= 0.05) return null
        val xu = rayCam.x / rayCam.z
        val yu = rayCam.y / rayCam.z
        val r2 = xu * xu + yu * yu
        val radial = 1.0 + k1 * r2 + k2 * r2 * r2
        val px = cx + focalLengthPx * xu * radial
        val py = cy + focalLengthPx * yu * radial
        return px to py
    }
}

object FrameTransforms {

    /**
     * Rotation matrix mapping Android device sensor coordinates (TYPE_GRAVITY:
     * +X right, +Y top, +Z out of screen) into raw Camera2 image coordinates
     * (+x image right, +y image down, +z optical axis forward).
     *
     * @param sensorOrientationDeg CameraCharacteristics.SENSOR_ORIENTATION (0, 90, 180, 270)
     * @param isFrontFacing true if LENS_FACING_FRONT, false if LENS_FACING_BACK
     */
    fun deviceToCameraMatrix(sensorOrientationDeg: Int, isFrontFacing: Boolean): Mat3 {
        // Upright screen basis expressed in device coordinates:
        // Rear camera looks along -Z_dev; front camera looks along +Z_dev.
        val rightUpright: Vec3
        val downUpright: Vec3
        val forward: Vec3

        if (!isFrontFacing) {
            rightUpright = Vec3(1.0, 0.0, 0.0)
            downUpright = Vec3(0.0, -1.0, 0.0)
            forward = Vec3(0.0, 0.0, -1.0)
        } else {
            rightUpright = Vec3(-1.0, 0.0, 0.0)
            downUpright = Vec3(0.0, -1.0, 0.0)
            forward = Vec3(0.0, 0.0, 1.0)
        }

        // Raw sensor axes expressed in device coordinates so that rotating raw image clockwise
        // by sensorOrientationDeg yields (rightUpright, downUpright):
        val normAngle = ((sensorOrientationDeg % 360) + 360) % 360
        val (xCamInDev, yCamInDev) = when (normAngle) {
            0 -> rightUpright to downUpright
            90 -> downUpright to (-rightUpright)
            180 -> (-rightUpright) to (-downUpright)
            270 -> (-downUpright) to rightUpright
            else -> rightUpright to downUpright
        }

        // Rows of M_cam_from_dev are xCamInDev, yCamInDev, forward
        return Mat3(
            doubleArrayOf(
                xCamInDev.x, xCamInDev.y, xCamInDev.z,
                yCamInDev.x, yCamInDev.y, yCamInDev.z,
                forward.x, forward.y, forward.z
            )
        )
    }

    /**
     * Converts raw TYPE_GRAVITY vector (pointing UP toward zenith in device coordinates)
     * into calibrated camera-frame zenith vector.
     */
    fun gravityToCameraZenith(
        gravityDev: Vec3,
        sensorOrientationDeg: Int,
        isFrontFacing: Boolean,
        boresightCalibration: Mat3 = Mat3.IDENTITY
    ): Vec3 {
        val upDev = gravityDev.normalized()
        val mDevToCam = deviceToCameraMatrix(sensorOrientationDeg, isFrontFacing)
        val upCamNominal = (mDevToCam * upDev).normalized()
        return (boresightCalibration * upCamNominal).normalized()
    }

    /**
     * Converts a zenith unit vector in camera frame back to device-frame gravity unit vector
     * (useful for synthetic test generation & verification).
     */
    fun cameraZenithToDeviceGravity(
        zenithCam: Vec3,
        sensorOrientationDeg: Int,
        isFrontFacing: Boolean,
        boresightCalibration: Mat3 = Mat3.IDENTITY
    ): Vec3 {
        val mDevToCam = deviceToCameraMatrix(sensorOrientationDeg, isFrontFacing)
        val uncal = boresightCalibration.transpose() * zenithCam.normalized()
        return (mDevToCam.transpose() * uncal).normalized()
    }
}

/**
 * Multi-shot combination with MAD-based outlier rejection and spherical uncertainty estimation.
 */
object SessionEstimator {

    data class ShotEstimate(
        val id: Int,
        val latitudeDeg: Double,
        val longitudeDeg: Double,
        val zenithJ2000: Vec3,
        val matchRmsArcsec: Double,
        val matchedStars: Int,
        val rotationAzimuthDeg: Double = 0.0
    )

    data class CombinedLocation(
        val latitudeDeg: Double,
        val longitudeDeg: Double,
        val errorRadiusKm: Double,
        val angularSpreadDeg: Double,
        val acceptedShots: List<ShotEstimate>,
        val rejectedShotIds: List<Int>
    )

    /**
     * Combine multiple shots (e.g. guided 0-deg and 180-deg rotated shots), reject outliers
     * whose angular distance from the spatial median exceeds 3 * MAD (or min 1.5 deg),
     * and compute actual error radius (1-sigma / 68% + calibration residual in km).
     */
    fun combineShots(
        shots: List<ShotEstimate>,
        calibrationResidualDeg: Double = 0.0,
        isCalibrated: Boolean = false
    ): CombinedLocation {
        require(shots.isNotEmpty()) { "At least one shot is required" }
        if (shots.size == 1) {
            val s = shots[0]
            val baseUncDeg = if (isCalibrated) max(calibrationResidualDeg, 0.08) else 0.75
            val errKm = baseUncDeg * 111.32
            return CombinedLocation(
                latitudeDeg = s.latitudeDeg,
                longitudeDeg = s.longitudeDeg,
                errorRadiusKm = errKm,
                angularSpreadDeg = baseUncDeg,
                acceptedShots = shots,
                rejectedShotIds = emptyList()
            )
        }

        // Convert each shot's geographic location into Earth-centered unit vector (ECEF)
        // so that meridian wrap-around (+/-180) and polar coordinates are handled seamlessly.
        val ecefList = shots.map { s ->
            val lat = Math.toRadians(s.latitudeDeg)
            val lon = Math.toRadians(s.longitudeDeg)
            Vec3(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
        }

        // Geometric Weiszfeld / spatial median on unit sphere
        var median = ecefList.reduce { acc, v -> acc + v }.let {
            if (it.norm() > 1e-9) it.normalized() else ecefList[0]
        }
        for (iter in 0 until 15) {
            var num = Vec3.ZERO
            var den = 0.0
            for (v in ecefList) {
                val dist = (v - median).norm().coerceAtLeast(1e-7)
                val w = 1.0 / dist
                num += v * w
                den += w
            }
            if (num.norm() > 1e-9 && den > 0.0) {
                median = num.normalized()
            }
        }

        val distsDeg = ecefList.map { Math.toDegrees(it.angleTo(median)) }
        val sortedDists = distsDeg.sorted()
        val madDeg = sortedDists[sortedDists.size / 2]
        val thresholdDeg = max(1.5, 3.0 * 1.4826 * madDeg)

        val accepted = ArrayList<ShotEstimate>(shots.size)
        val acceptedVecs = ArrayList<Vec3>(shots.size)
        val rejectedIds = ArrayList<Int>()

        for (i in shots.indices) {
            if (distsDeg[i] <= thresholdDeg || shots.size <= 2) {
                accepted.add(shots[i])
                acceptedVecs.add(ecefList[i])
            } else {
                rejectedIds.add(shots[i].id)
            }
        }

        // Fallback if all rejected (shouldn't happen due to median)
        if (accepted.isEmpty()) {
            accepted.addAll(shots)
            acceptedVecs.addAll(ecefList)
            rejectedIds.clear()
        }

        // Weighted mean on sphere (weight by matchedStars / (rms + 5))
        var sum = Vec3.ZERO
        for (i in accepted.indices) {
            val w = accepted[i].matchedStars.toDouble() / (accepted[i].matchRmsArcsec + 10.0)
            sum += acceptedVecs[i] * w
        }
        val meanEcef = if (sum.norm() > 1e-9) sum.normalized() else acceptedVecs[0]

        val latDeg = Math.toDegrees(asin(meanEcef.z.coerceIn(-1.0, 1.0)))
        val lonDeg = AstronomyMath.normalizeDegreesPlusMinus180(Math.toDegrees(atan2(meanEcef.y, meanEcef.x)))

        // Sample RMS spread around mean
        val sqSum = acceptedVecs.sumOf {
            val a = Math.toDegrees(it.angleTo(meanEcef))
            a * a
        }
        val spreadDeg = if (accepted.size > 1) sqrt(sqSum / (accepted.size - 1)) else 0.0
        val semDeg = if (accepted.size > 1) spreadDeg / sqrt(accepted.size.toDouble()) else spreadDeg

        val uncalibratedFloorDeg = if (isCalibrated) 0.04 else 0.5
        val combinedAngularErrorDeg = sqrt(
            semDeg * semDeg +
                calibrationResidualDeg * calibrationResidualDeg +
                uncalibratedFloorDeg * uncalibratedFloorDeg
        )
        val errorRadiusKm = combinedAngularErrorDeg * 111.32

        return CombinedLocation(
            latitudeDeg = latDeg,
            longitudeDeg = lonDeg,
            errorRadiusKm = errorRadiusKm,
            angularSpreadDeg = spreadDeg,
            acceptedShots = accepted,
            rejectedShotIds = rejectedIds
        )
    }
}
