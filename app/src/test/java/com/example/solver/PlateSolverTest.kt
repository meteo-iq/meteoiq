package com.example.solver

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.astronomy.AstronomyMath
import com.example.astronomy.FrameTransforms
import com.example.astronomy.LensIntrinsics
import com.example.astronomy.Mat3
import com.example.astronomy.Vec3
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.math.*
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlateSolverTest {

    private fun loadCatalog(): StarCatalog {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return StarCatalog.loadFromAssets(context)
    }

    @Test
    fun `bundled HYG catalog and precomputed star index load cleanly`() {
        val catalog = loadCatalog()
        assertTrue("Expected > 4000 stars mag<=6, got ${catalog.stars.size}", catalog.stars.size > 4000)
        assertTrue("Expected > 20000 quads, got ${catalog.quadCount}", catalog.quadCount > 20_000)
        // Verify Sun is excluded
        assertFalse(catalog.stars.any { it.properName.equals("Sol", ignoreCase = true) || it.id == 0 })
    }

    @Test
    fun `plate solver solves synthetic sky images across multiple world locations and FOVs`() {
        val catalog = loadCatalog()
        val solver = PlateSolver(catalog)
        val instant = Instant.parse("2026-11-20T21:30:00Z")

        data class Scenario(val name: String, val lat: Double, val lon: Double, val fovDeg: Double, val k1: Double, val tiltDeg: Double)
        val scenarios = listOf(
            Scenario("Riyadh wide 60deg", 24.7136, 46.6753, 60.0, -0.06, 12.0),
            Scenario("Cairo medium 45deg", 30.0444, 31.2357, 45.0, 0.0, 8.0),
            Scenario("Sydney southern sky 55deg", -33.8688, 151.2093, 55.0, -0.04, 15.0),
            Scenario("Tokyo northern sky 35deg", 35.6762, 139.6503, 35.0, 0.0, 5.0)
        )

        val w = 1600
        val h = 1200
        val rng = Random(42)

        for (sc in scenarios) {
            val zenithJ2000 = AstronomyMath.geoToZenithJ2000(sc.lat, sc.lon, instant)
            val tiltRad = Math.toRadians(sc.tiltDeg)
            val arbitrarySide = if (abs(zenithJ2000.z) < 0.9) Vec3.UNIT_Z else Vec3.UNIT_X
            val eastLike = arbitrarySide.cross(zenithJ2000).normalized()
            val opticalJ2000 = (zenithJ2000 * cos(tiltRad) + eastLike * sin(tiltRad)).normalized()

            val camZ = opticalJ2000
            val camX = zenithJ2000.cross(camZ).normalized()
            val camY = camZ.cross(camX).normalized()
            val rJ2000FromCam = Mat3.fromColumns(camX, camY, camZ)
            val rCamFromJ2000 = rJ2000FromCam.transpose()

            val fPx = (w * 0.5) / tan(Math.toRadians(sc.fovDeg * 0.5))
            val trueLens = LensIntrinsics(w, h, fPx, w * 0.5, h * 0.5, sc.k1, 0.0)
            val zenithCam = (rCamFromJ2000 * zenithJ2000).normalized()
            val gravityDev = FrameTransforms.cameraZenithToDeviceGravity(zenithCam, sensorOrientationDeg = 90, isFrontFacing = false)

            // Render synthetic pixel buffer with Gaussian PSFs + noise + hot pixels
            val frame = FloatArray(w * h) { 14f + rng.nextFloat() * 3f }
            val fieldStars = catalog.queryCone(opticalJ2000, Math.toRadians(sc.fovDeg * 0.8), maxMag = 5.8f)

            for (star in fieldStars) {
                val pJ2000 = catalog.getStarUnitAtEpoch(star, instant)
                val refractedJ2000 = AstronomyMath.applyRefraction(pJ2000, zenithJ2000)
                val camRay = rCamFromJ2000 * refractedJ2000
                val px = trueLens.unitRayToPixel(camRay) ?: continue
                if (px.first < 10.0 || px.first > w - 10.0 || px.second < 10.0 || px.second > h - 10.0) continue

                val peak = (180.0 * 10.0.pow(-0.4 * (star.mag - 1.5))).coerceIn(25.0, 235.0)
                val sigma = 1.4
                val ix0 = px.first.roundToInt()
                val iy0 = px.second.roundToInt()
                for (dy in -4..4) {
                    for (dx in -4..4) {
                        val xx = ix0 + dx
                        val yy = iy0 + dy
                        if (xx in 0 until w && yy in 0 until h) {
                            val r2 = (xx - px.first).pow(2) + (yy - px.second).pow(2)
                            frame[yy * w + xx] = (frame[yy * w + xx] + (peak * exp(-r2 / (2.0 * sigma * sigma))).toFloat())
                                .coerceAtMost(255f)
                        }
                    }
                }
            }

            // Inject 25 synthetic hot pixels
            repeat(25) {
                val hx = rng.nextInt(5, w - 5)
                val hy = rng.nextInt(5, h - 5)
                frame[hy * w + hx] = 250f
            }

            val detResult = ImageStarProcessor.processBurst(listOf(frame), w, h, gravityJitterDeg = 0.05)
            assertNull("Unexpected quality failure in ${sc.name}: ${detResult.quality.failureMessageArabic}", detResult.quality.failureMessageArabic)
            assertTrue("Hot pixels should be removed in ${sc.name}", detResult.quality.hotPixelsRemoved >= 20)

            // Blind plate solve (no focal length hint!)
            val solveResult = solver.solve(
                detectedStars = detResult.stars,
                imageWidth = w,
                imageHeight = h,
                focalLengthHintPx = null,
                k1Hint = 0.0,
                zenithCamHint = zenithCam,
                observationInstant = instant
            )

            assertTrue("Expected solve success for ${sc.name}, got $solveResult", solveResult is PlateSolveResult.Success)
            val success = solveResult as PlateSolveResult.Success
            assertTrue("Expected >= 8 matched stars in ${sc.name}, got ${success.matchedStars}", success.matchedStars >= 8)

            val solvedZenithCam = FrameTransforms.gravityToCameraZenith(gravityDev, sensorOrientationDeg = 90, isFrontFacing = false)
            val solvedZenithJ2000 = (success.rCamFromJ2000.transpose() * solvedZenithCam).normalized()
            val geo = AstronomyMath.zenithJ2000ToGeo(solvedZenithJ2000, instant)

            val distKm = AstronomyMath.haversineKm(sc.lat, sc.lon, geo.latitudeDeg, geo.longitudeDeg)
            assertTrue("${sc.name}: expected location within 15 km, got ${"%.2f".format(distKm)} km (lat=${geo.latitudeDeg}, lon=${geo.longitudeDeg})", distKm < 15.0)
        }
    }

    @Test
    fun `plate solver rejects random unmatchable star field cleanly`() {
        val catalog = loadCatalog()
        val solver = PlateSolver(catalog)
        val rng = Random(999)
        val fakeStars = List(22) { i ->
            DetectedStar(
                x = rng.nextDouble(50.0, 1550.0),
                y = rng.nextDouble(50.0, 1150.0),
                flux = 1000.0 - i * 30.0,
                peakSnr = 20.0,
                fwhmPx = 2.8
            )
        }
        val result = solver.solve(fakeStars, 1600, 1200)
        assertTrue("Random star field must be rejected, got $result", result is PlateSolveResult.Failure)
    }
}
