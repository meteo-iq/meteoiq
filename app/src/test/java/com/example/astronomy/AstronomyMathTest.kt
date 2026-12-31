package com.example.astronomy

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import kotlin.math.*

class AstronomyMathTest {

    @Test
    fun `julian date at J2000 epoch is exact`() {
        val j2000 = Instant.parse("2000-01-01T12:00:00Z")
        val jd = AstronomyMath.julianDateUtc(j2000)
        assertEquals(2451545.0, jd, 1e-9)
    }

    @Test
    fun `GAST at J2000 epoch matches astronomical almanac`() {
        // At J2000.0 (2000-01-01T12:00:00Z), GMST ~ 18h 41m 50.54841s = 280.46061837 deg
        val j2000 = Instant.parse("2000-01-01T12:00:00Z")
        val jdUtc = AstronomyMath.julianDateUtc(j2000)
        val tTt = AstronomyMath.julianCenturiesFromJ2000(AstronomyMath.julianDateTt(jdUtc))
        val gmstDeg = Math.toDegrees(AstronomyMath.greenwichMeanSiderealTimeRad(jdUtc, tTt))
        assertEquals(280.4606, gmstDeg, 0.005)
    }

    @Test
    fun `round trip geoToZenithJ2000 and zenithJ2000ToGeo across hemispheres`() {
        val testPoints = listOf(
            24.7136 to 46.6753,   // Riyadh
            30.0444 to 31.2357,   // Cairo
            35.6762 to 139.6503,  // Tokyo
            -33.8688 to 151.2093, // Sydney
            40.7128 to -74.0060,  // New York
            0.0 to 179.9,         // Antimeridian East
            0.0 to -179.9,        // Antimeridian West
            51.4769 to 0.0        // Greenwich
        )
        val instant = Instant.parse("2026-06-21T22:15:30Z")

        for ((lat, lon) in testPoints) {
            val zJ2000 = AstronomyMath.geoToZenithJ2000(lat, lon, instant)
            val result = AstronomyMath.zenithJ2000ToGeo(zJ2000, instant)
            assertEquals("Latitude mismatch for ($lat, $lon)", lat, result.latitudeDeg, 1e-6)
            val dLon = AstronomyMath.normalizeDegreesPlusMinus180(lon - result.longitudeDeg)
            assertEquals("Longitude mismatch for ($lat, $lon)", 0.0, dLon, 1e-6)
        }
    }

    @Test
    fun `refraction moves true star toward zenith and removeRefraction restores it`() {
        val zenith = Vec3.UNIT_Z
        val altTrueDeg = 20.0
        val trueDir = Vec3(cos(Math.toRadians(altTrueDeg)), 0.0, sin(Math.toRadians(altTrueDeg))).normalized()
        val refracted = AstronomyMath.applyRefraction(trueDir, zenith)
        val appAltDeg = Math.toDegrees(asin(refracted.dot(zenith)))
        // At 20 deg altitude, refraction is ~2.6 arcmin (~0.043 deg) higher
        assertTrue(appAltDeg > altTrueDeg + 0.03)
        assertTrue(appAltDeg < altTrueDeg + 0.06)

        val restored = AstronomyMath.removeRefraction(refracted, zenith)
        assertEquals(0.0, Math.toDegrees(restored.angleTo(trueDir)), 0.002)
    }

    @Test
    fun `lens radial distortion round trip pixelToUnitRay and unitRayToPixel`() {
        val lens = LensIntrinsics(
            widthPx = 4000,
            heightPx = 3000,
            focalLengthPx = 3100.0,
            k1 = -0.08,
            k2 = 0.015
        )
        val ray = lens.pixelToUnitRay(3200.0, 2400.0)
        val proj = lens.unitRayToPixel(ray)
        assertNotNull(proj)
        assertEquals(3200.0, proj!!.first, 1e-3)
        assertEquals(2400.0, proj.second, 1e-3)
    }

    @Test
    fun `sensor to camera and gravity round trip recovers exact geographic coordinates`() {
        val instant = Instant.parse("2026-10-15T20:45:00Z")
        val trueLat = 21.4225 // Makkah
        val trueLon = 39.8262
        val zenithJ2000 = AstronomyMath.geoToZenithJ2000(trueLat, trueLon, instant)

        // Arbitrary sky attitude where camera optical axis is tilted 25 deg off zenith
        val tiltedAxisJ2000 = (zenithJ2000 + Vec3(0.2, -0.35, 0.1)).normalized()
        val camZ = tiltedAxisJ2000
        val camX = Vec3.UNIT_Z.cross(camZ).normalized()
        val camY = camZ.cross(camX).normalized()
        // R_J2000_from_cam has columns camX, camY, camZ
        val rJ2000FromCam = Mat3.fromColumns(camX, camY, camZ)

        val zenithCam = (rJ2000FromCam.transpose() * zenithJ2000).normalized()
        for (orient in listOf(0, 90, 180, 270)) {
            val gDev = FrameTransforms.cameraZenithToDeviceGravity(zenithCam, orient, isFrontFacing = false)
            val recoveredZenithCam = FrameTransforms.gravityToCameraZenith(gDev, orient, isFrontFacing = false)
            val recoveredZenithJ2000 = (rJ2000FromCam * recoveredZenithCam).normalized()
            val geo = AstronomyMath.zenithJ2000ToGeo(recoveredZenithJ2000, instant)
            assertEquals("Orient $orient lat", trueLat, geo.latitudeDeg, 1e-5)
            assertEquals("Orient $orient lon", trueLon, geo.longitudeDeg, 1e-5)
        }
    }

    @Test
    fun `wahba rotation recovers exact 3D rotation from noisy paired vectors`() {
        val trueRot = Mat3.rotZ(0.42) * Mat3.rotX(-0.31) * Mat3.rotY(0.19)
        val src = listOf(
            Vec3(0.1, 0.2, 0.97).normalized(),
            Vec3(-0.3, 0.15, 0.94).normalized(),
            Vec3(0.25, -0.28, 0.92).normalized(),
            Vec3(-0.12, -0.22, 0.96).normalized()
        )
        val dst = src.map { trueRot * it }
        val estRot = Mat3.wahbaRotation(src, dst)
        for (i in src.indices) {
            val errDeg = Math.toDegrees((estRot * src[i]).angleTo(dst[i]))
            assertEquals(0.0, errDeg, 1e-9)
        }
        assertEquals(1.0, estRot.determinant(), 1e-9)
    }

    @Test
    fun `session estimator rejects outlier shot and combines remaining shots`() {
        val instant = Instant.parse("2026-08-10T21:00:00Z")
        val shots = listOf(
            SessionEstimator.ShotEstimate(1, 24.71, 46.67, AstronomyMath.geoToZenithJ2000(24.71, 46.67, instant), 15.0, 24, 0.0),
            SessionEstimator.ShotEstimate(2, 24.73, 46.69, AstronomyMath.geoToZenithJ2000(24.73, 46.69, instant), 18.0, 22, 180.0),
            SessionEstimator.ShotEstimate(3, 24.70, 46.68, AstronomyMath.geoToZenithJ2000(24.70, 46.68, instant), 14.0, 26, 0.0),
            // Gross outlier 10 degrees away
            SessionEstimator.ShotEstimate(4, 34.71, 56.67, AstronomyMath.geoToZenithJ2000(34.71, 56.67, instant), 45.0, 7, 180.0)
        )
        val combined = SessionEstimator.combineShots(shots, calibrationResidualDeg = 0.05, isCalibrated = true)
        assertEquals(listOf(4), combined.rejectedShotIds)
        assertEquals(3, combined.acceptedShots.size)
        assertEquals(24.713, combined.latitudeDeg, 0.05)
        assertEquals(46.680, combined.longitudeDeg, 0.05)
    }
}
