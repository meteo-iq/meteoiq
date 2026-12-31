package com.example.solver

import com.example.astronomy.AstronomyMath
import com.example.astronomy.LensIntrinsics
import com.example.astronomy.Mat3
import com.example.astronomy.Vec3
import java.time.Instant
import kotlin.math.*

sealed class PlateSolveResult {
    data class Success(
        val rCamFromJ2000: Mat3,
        val lensIntrinsics: LensIntrinsics,
        val matchedStars: Int,
        val totalDetectedUsed: Int,
        val rmsArcsec: Double,
        val log10Pfa: Double,
        val fieldCenterRaDeg: Double,
        val fieldCenterDecDeg: Double,
        val fovHorizontalDeg: Double,
        val matchedPairs: List<MatchedStarPair>
    ) : PlateSolveResult()

    data class Failure(
        val reasonArabic: String,
        val detectedCount: Int,
        val bestCandidateMatches: Int
    ) : PlateSolveResult()
}

data class MatchedStarPair(
    val detected: DetectedStar,
    val catalog: CatalogStar,
    val residualArcsec: Double
)

class PlateSolver(private val catalog: StarCatalog) {

    private data class CandidateHypothesis(
        val rCamFromJ2000: Mat3,
        val focalLengthPx: Double,
        val k1: Double,
        val matchedCount: Int,
        val rmsRad: Double,
        val log10Pfa: Double,
        val matchedPairs: List<MatchedStarPair>
    )

    fun solve(
        detectedStars: List<DetectedStar>,
        imageWidth: Int,
        imageHeight: Int,
        focalLengthHintPx: Double? = null,
        k1Hint: Double = 0.0,
        zenithCamHint: Vec3? = null,
        observationInstant: Instant? = null
    ): PlateSolveResult {
        if (detectedStars.size < 6) {
            return PlateSolveResult.Failure(
                reasonArabic = "عدد النجوم غير كافٍ لمطابقة القبة السماوية (${detectedStars.size} نجوم؛ المطلوب 6 على الأقل).",
                detectedCount = detectedStars.size,
                bestCandidateMatches = 0
            )
        }

        val cx = imageWidth * 0.5
        val cy = imageHeight * 0.5
        val diagPx = hypot(imageWidth.toDouble(), imageHeight.toDouble())
        val topStars = detectedStars.sortedByDescending { it.flux }.take(28)

        // Allowed focal length range based on hint or [8 deg .. 95 deg] FOV
        val minF = if (focalLengthHintPx != null) focalLengthHintPx * 0.65 else (imageWidth * 0.5) / tan(Math.toRadians(95.0 * 0.5))
        val maxF = if (focalLengthHintPx != null) focalLengthHintPx * 1.45 else (imageWidth * 0.5) / tan(Math.toRadians(8.0 * 0.5))

        val minPairDistPx = maxOf(20.0, diagPx * 0.04)
        val maxPairDistPx = diagPx * 0.85

        val bestHypotheses = ArrayList<CandidateHypothesis>(8)
        var bestSeenMatches = 0
        var quadsEvaluated = 0

        // Iterate bright backbone pairs (A, B)
        outer@ for (ia in 0 until topStars.size) {
            val a = topStars[ia]
            for (ib in (ia + 1) until topStars.size) {
                val b = topStars[ib]
                val dxAB = b.x - a.x
                val dyAB = b.y - a.y
                val distSqAB = dxAB * dxAB + dyAB * dyAB
                val distAB = sqrt(distSqAB)
                if (distAB < minPairDistPx || distAB > maxPairDistPx) continue

                val mx = (a.x + b.x) * 0.5
                val my = (a.y + b.y) * 0.5
                val rSq = distSqAB * 0.25

                // Collect detected stars inside circle of diameter AB
                val inside = ArrayList<Pair<Int, Pair<Double, Double>>>(8)
                val uxAxis = dxAB / distAB
                val uyAxis = dyAB / distAB
                // Orthonormal basis in image plane: +u along A->B, +v 90 deg CCW or CW
                // Wait: in camera image (+x right, +y down), looking outward at sky,
                // tangent plane (ex, ey) on sky: ex x ey = +z_cam. In image coords, (+x right) x (+y down) = +z_cam!
                // So +v is +90 deg in image coords: (-uyAxis, uxAxis).
                val vxAxis = -uyAxis
                val vyAxis = uxAxis

                for (ic in topStars.indices) {
                    if (ic == ia || ic == ib) continue
                    val c = topStars[ic]
                    val dmx = c.x - mx
                    val dmy = c.y - my
                    if (dmx * dmx + dmy * dmy <= rSq) {
                        val rx = c.x - a.x
                        val ry = c.y - a.y
                        val u = (rx * uxAxis + ry * uyAxis) / distAB
                        val v = (rx * vxAxis + ry * vyAxis) / distAB
                        inside.add(ic to (u to v))
                    }
                }
                if (inside.size < 2) continue

                val innerTop = inside.take(5)
                for (p1 in 0 until innerTop.size) {
                    for (p2 in (p1 + 1) until innerTop.size) {
                        quadsEvaluated++
                        if (quadsEvaluated > 4_000) break@outer

                        var iaQ = ia
                        var ibQ = ib
                        var icQ = innerTop[p1].first
                        var idQ = innerTop[p2].first

                        var uC = innerTop[p1].second.first
                        var vC = innerTop[p1].second.second
                        var uD = innerTop[p2].second.first
                        var vD = innerTop[p2].second.second

                        // Note: since celestial sphere looks from inside out vs camera looking out,
                        // check both v signs OR ensure consistent orientation:
                        // In PrepareNajmDataTask: ex = A->B, ey = M x ex (right-handed on unit sphere: ex x ey = M = +z_cam).
                        // In image coords: +x (right) x +y (down) = +z_cam. Thus (+u, +v) with vx = -uy, vy = ux has ux x vx = +z_cam!
                        // Same handedness!
                        if (uC + uD > 1.0) {
                            val tmp = iaQ; iaQ = ibQ; ibQ = tmp
                            uC = 1.0 - uC; vC = -vC
                            uD = 1.0 - uD; vD = -vD
                        }
                        if (uC > uD || (uC == uD && vC > vD)) {
                            val tmp = icQ; icQ = idQ; idQ = tmp
                            val tu = uC; uC = uD; uD = tu
                            val tv = vC; vC = vD; vD = tv
                        }

                        val nuC = uC.coerceIn(0.0, 0.9999)
                        val nvC = (vC + 0.5).coerceIn(0.0, 0.9999)
                        val nuD = uD.coerceIn(0.0, 0.9999)
                        val nvD = (vD + 0.5).coerceIn(0.0, 0.9999)

                        val bucketsToCheck = collectNearbyBuckets(nuC, nvC, nuD, nvD, tol = 0.045)
                        val detA = topStars[iaQ]
                        val detB = topStars[ibQ]
                        val detC = topStars[icQ]
                        val detD = topStars[idQ]

                        for (bucket in bucketsToCheck) {
                            var foundStrong = false
                            catalog.forEachQuadInBucket(bucket) { cuC, cvC, cuD, cvD, scaleRad, sA, sB, sC, sD ->
                                if (foundStrong) return@forEachQuadInBucket
                                val d2 = (cuC - nuC) * (cuC - nuC) +
                                    (cvC - nvC) * (cvC - nvC) +
                                    (cuD - nuD) * (cuD - nuD) +
                                    (cvD - nvD) * (cvD - nvD)
                                if (d2 > 0.055 * 0.055) return@forEachQuadInBucket

                                // Estimate focal length from pixel distance AB and catalog angular scale
                                val fEst = (distAB * 0.5) / tan(scaleRad * 0.5)
                                if (fEst < minF || fEst > maxF) return@forEachQuadInBucket

                                val tempLens = LensIntrinsics(imageWidth, imageHeight, fEst, cx, cy, k1Hint, 0.0)
                                val rayA = tempLens.pixelToUnitRay(detA.x, detA.y)
                                val rayB = tempLens.pixelToUnitRay(detB.x, detB.y)
                                val rayC = tempLens.pixelToUnitRay(detC.x, detC.y)
                                val rayD = tempLens.pixelToUnitRay(detD.x, detD.y)

                                val catA = catalog.stars[sA].unitJ2000
                                val catB = catalog.stars[sB].unitJ2000
                                val catC = catalog.stars[sC].unitJ2000
                                val catD = catalog.stars[sD].unitJ2000

                                val rInit = Mat3.wahbaRotation(
                                    listOf(catA, catB, catC, catD),
                                    listOf(rayA, rayB, rayC, rayD)
                                )

                                // Quick check on the 4 quad stars (< 0.45 deg error)
                                val maxQuadErrRad = maxOf(
                                    (rInit * catA).angleTo(rayA),
                                    (rInit * catB).angleTo(rayB),
                                    (rInit * catC).angleTo(rayC),
                                    (rInit * catD).angleTo(rayD)
                                )
                                if (maxQuadErrRad > Math.toRadians(0.45)) return@forEachQuadInBucket

                                val verified = verifyAndRefine(
                                    rInit = rInit,
                                    fInit = fEst,
                                    k1Init = k1Hint,
                                    detectedStars = detectedStars,
                                    imageWidth = imageWidth,
                                    imageHeight = imageHeight,
                                    zenithCamHint = zenithCamHint,
                                    observationInstant = observationInstant
                                )
                                if (verified.matchedCount > bestSeenMatches) {
                                    bestSeenMatches = verified.matchedCount
                                }
                                if (verified.matchedCount >= 6 && verified.log10Pfa <= -7.0) {
                                    // Record distinct sky hypothesis
                                    val opticalJ2000 = verified.rCamFromJ2000.transpose() * Vec3.UNIT_Z
                                    val duplicate = bestHypotheses.indexOfFirst { h ->
                                        val hOpt = h.rCamFromJ2000.transpose() * Vec3.UNIT_Z
                                        opticalJ2000.angleTo(hOpt) < Math.toRadians(1.5)
                                    }
                                    if (duplicate >= 0) {
                                        if (verified.log10Pfa < bestHypotheses[duplicate].log10Pfa) {
                                            bestHypotheses[duplicate] = verified
                                        }
                                    } else {
                                        bestHypotheses.add(verified)
                                    }
                                    if (verified.matchedCount >= 14 && verified.log10Pfa < -18.0) {
                                        foundStrong = true
                                    }
                                }
                            }
                            if (foundStrong) break@outer
                        }
                    }
                }
            }
        }

        if (bestHypotheses.isEmpty()) {
            return PlateSolveResult.Failure(
                reasonArabic = "تعذر مطابقة نمط النجوم مع الفهرس (أفضل تطابق جزئي: $bestSeenMatches نجوم). جرّب توجيه الكاميرا نحو منطقة أغنى بالنجوم.",
                detectedCount = detectedStars.size,
                bestCandidateMatches = bestSeenMatches
            )
        }

        bestHypotheses.sortBy { it.log10Pfa }
        val best = bestHypotheses[0]

        // Reject ambiguous solutions if a distinct second hypothesis is nearly as likely
        if (bestHypotheses.size >= 2) {
            val runnerUp = bestHypotheses[1]
            val pfaDiff = runnerUp.log10Pfa - best.log10Pfa
            if (pfaDiff < 2.0 && best.matchedCount - runnerUp.matchedCount < 2) {
                return PlateSolveResult.Failure(
                    reasonArabic = "النتيجة غامضة: يوجد أكثر من تطابق سماوي متقارب (${best.matchedCount} مقابل ${runnerUp.matchedCount} نجوم). أعد الالتقاط بزاوية مختلفة.",
                    detectedCount = detectedStars.size,
                    bestCandidateMatches = best.matchedCount
                )
            }
        }

        val opticalJ2000 = (best.rCamFromJ2000.transpose() * Vec3.UNIT_Z).normalized()
        val decDeg = Math.toDegrees(asin(opticalJ2000.z.coerceIn(-1.0, 1.0)))
        val raDeg = Math.toDegrees(AstronomyMath.normalizeRadians0To2Pi(atan2(opticalJ2000.y, opticalJ2000.x)))
        val fovHDeg = Math.toDegrees(2.0 * atan((imageWidth * 0.5) / best.focalLengthPx))
        val rmsArcsec = Math.toDegrees(best.rmsRad) * 3600.0

        if (rmsArcsec > 180.0) {
            return PlateSolveResult.Failure(
                reasonArabic = "التطابق ضعيف الدقة (خطأ متوسط ${"%.0f".format(rmsArcsec)} ثانية قوسية). تأكد من ثبات الكاميرا وصحة التركيز.",
                detectedCount = detectedStars.size,
                bestCandidateMatches = best.matchedCount
            )
        }

        val finalLens = LensIntrinsics(
            widthPx = imageWidth,
            heightPx = imageHeight,
            focalLengthPx = best.focalLengthPx,
            cx = imageWidth * 0.5,
            cy = imageHeight * 0.5,
            k1 = best.k1,
            k2 = 0.0
        )

        return PlateSolveResult.Success(
            rCamFromJ2000 = best.rCamFromJ2000,
            lensIntrinsics = finalLens,
            matchedStars = best.matchedCount,
            totalDetectedUsed = minOf(detectedStars.size, 60),
            rmsArcsec = rmsArcsec,
            log10Pfa = best.log10Pfa,
            fieldCenterRaDeg = raDeg,
            fieldCenterDecDeg = decDeg,
            fovHorizontalDeg = fovHDeg,
            matchedPairs = best.matchedPairs
        )
    }

    private fun verifyAndRefine(
        rInit: Mat3,
        fInit: Double,
        k1Init: Double,
        detectedStars: List<DetectedStar>,
        imageWidth: Int,
        imageHeight: Int,
        zenithCamHint: Vec3?,
        observationInstant: Instant?
    ): CandidateHypothesis {
        var rCurr = rInit
        var fCurr = fInit
        var k1Curr = k1Init
        val cx = imageWidth * 0.5
        val cy = imageHeight * 0.5
        val detPool = detectedStars.take(65)
        val diagPx = hypot(imageWidth.toDouble(), imageHeight.toDouble())

        var finalPairs = emptyList<MatchedStarPair>()

        for (iter in 0 until 3) {
            val lens = LensIntrinsics(imageWidth, imageHeight, fCurr, cx, cy, k1Curr, 0.0)
            val opticalJ2000 = (rCurr.transpose() * Vec3.UNIT_Z).normalized()
            val fovRadiusRad = atan((diagPx * 0.55) / fCurr) + Math.toRadians(1.5)
            val candidates = catalog.queryCone(opticalJ2000, fovRadiusRad, maxMag = 6.0f)

            val matchTolPx = when (iter) {
                0 -> maxOf(14.0, imageWidth * 0.015)
                1 -> maxOf(7.0, imageWidth * 0.006)
                else -> maxOf(4.0, imageWidth * 0.0032)
            }

            // Prepare zenith in J2000 if refraction hint is active
            val zenithJ2000 = zenithCamHint?.let { (rCurr.transpose() * it.normalized()).normalized() }

            val matchedCat = ArrayList<CatalogStar>(48)
            val matchedDet = ArrayList<DetectedStar>(48)
            val usedDet = BooleanArray(detPool.size)

            for (cat in candidates) {
                var starJ2000 = catalog.getStarUnitAtEpoch(cat, observationInstant)
                if (zenithJ2000 != null) {
                    starJ2000 = AstronomyMath.applyRefraction(starJ2000, zenithJ2000)
                }
                val camRay = rCurr * starJ2000
                val proj = lens.unitRayToPixel(camRay) ?: continue
                if (proj.first < -10.0 || proj.first > imageWidth + 10.0 ||
                    proj.second < -10.0 || proj.second > imageHeight + 10.0
                ) continue

                var bestIdx = -1
                var bestDistSq = matchTolPx * matchTolPx
                for (di in detPool.indices) {
                    if (usedDet[di]) continue
                    val d = detPool[di]
                    val dx = d.x - proj.first
                    val dy = d.y - proj.second
                    val dSq = dx * dx + dy * dy
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq
                        bestIdx = di
                    }
                }
                if (bestIdx >= 0) {
                    usedDet[bestIdx] = true
                    matchedCat.add(cat)
                    matchedDet.add(detPool[bestIdx])
                }
            }

            if (matchedCat.size < 4) {
                return CandidateHypothesis(rCurr, fCurr, k1Curr, matchedCat.size, 1.0, 0.0, emptyList())
            }

            // Refine focal length fCurr & radial distortion k1Curr via coordinate search on angular residuals
            if (matchedCat.size >= 6) {
                val refinedParams = refineFocalAndDistortion(
                    rCurr = rCurr,
                    fStart = fCurr,
                    k1Start = k1Curr,
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                    matchedCat = matchedCat,
                    matchedDet = matchedDet,
                    zenithJ2000 = zenithJ2000,
                    observationInstant = observationInstant
                )
                fCurr = refinedParams.first
                k1Curr = refinedParams.second
            }

            // Re-solve exact Wahba rotation with refined lens (and un-refracted J2000 vectors!)
            val refinedLens = LensIntrinsics(imageWidth, imageHeight, fCurr, cx, cy, k1Curr, 0.0)
            val srcJ2000 = ArrayList<Vec3>(matchedCat.size)
            val dstCam = ArrayList<Vec3>(matchedCat.size)
            for (i in matchedCat.indices) {
                val rawRay = refinedLens.pixelToUnitRay(matchedDet[i].x, matchedDet[i].y)
                val unrefractedRay = if (zenithCamHint != null) {
                    AstronomyMath.removeRefraction(rawRay, zenithCamHint.normalized())
                } else {
                    rawRay
                }
                srcJ2000.add(catalog.getStarUnitAtEpoch(matchedCat[i], observationInstant))
                dstCam.add(unrefractedRay)
            }
            rCurr = Mat3.wahbaRotation(srcJ2000, dstCam)

            if (iter == 2) {
                val rawPairs = ArrayList<MatchedStarPair>(matchedCat.size)
                for (i in matchedCat.indices) {
                    val angRad = (rCurr * srcJ2000[i]).angleTo(dstCam[i])
                    rawPairs.add(
                        MatchedStarPair(
                            detected = matchedDet[i],
                            catalog = matchedCat[i],
                            residualArcsec = Math.toDegrees(angRad) * 3600.0
                        )
                    )
                }
                val sortedErrs = rawPairs.map { it.residualArcsec }.sorted()
                val medErr = sortedErrs[sortedErrs.size / 2]
                val cutoff = max(medErr * 3.2, 90.0)
                val cleanPairs = rawPairs.filter { it.residualArcsec <= cutoff }
                if (cleanPairs.size >= 6) {
                    val cleanSrc = cleanPairs.map { catalog.getStarUnitAtEpoch(it.catalog, observationInstant) }
                    val cleanDst = cleanPairs.map { pair ->
                        val rawRay = refinedLens.pixelToUnitRay(pair.detected.x, pair.detected.y)
                        if (zenithCamHint != null) AstronomyMath.removeRefraction(rawRay, zenithCamHint.normalized()) else rawRay
                    }
                    rCurr = Mat3.wahbaRotation(cleanSrc, cleanDst)
                    finalPairs = cleanPairs.indices.map { i ->
                        val angRad = (rCurr * cleanSrc[i]).angleTo(cleanDst[i])
                        cleanPairs[i].copy(residualArcsec = Math.toDegrees(angRad) * 3600.0)
                    }
                } else {
                    finalPairs = rawPairs
                }
            }
        }

        val k = finalPairs.size
        if (k < 6) {
            return CandidateHypothesis(rCurr, fCurr, k1Curr, k, 1.0, 0.0, finalPairs)
        }
        val rmsRad = sqrt(finalPairs.sumOf { val r = Math.toRadians(it.residualArcsec / 3600.0); r * r } / k)

        // Binomial false-alarm probability:
        val tolRadiusPx = maxOf(4.0, imageWidth * 0.0032)
        val pSingle = ((Math.PI * tolRadiusPx * tolRadiusPx) / (imageWidth.toDouble() * imageHeight.toDouble()))
            .coerceIn(1e-7, 0.25)
        val nTrials = detPool.size
        val log10Pfa = log10BinomialTail(nTrials, k, pSingle)

        return CandidateHypothesis(rCurr, fCurr, k1Curr, k, rmsRad, log10Pfa, finalPairs)
    }

    private fun refineFocalAndDistortion(
        rCurr: Mat3,
        fStart: Double,
        k1Start: Double,
        imageWidth: Int,
        imageHeight: Int,
        matchedCat: List<CatalogStar>,
        matchedDet: List<DetectedStar>,
        zenithJ2000: Vec3?,
        observationInstant: Instant?
    ): Pair<Double, Double> {
        val cx = imageWidth * 0.5
        val cy = imageHeight * 0.5
        val catDirs = matchedCat.map {
            val v = catalog.getStarUnitAtEpoch(it, observationInstant)
            if (zenithJ2000 != null) AstronomyMath.applyRefraction(v, zenithJ2000) else v
        }

        fun loss(f: Double, k1: Double): Double {
            val lens = LensIntrinsics(imageWidth, imageHeight, f, cx, cy, k1, 0.0)
            val rays = matchedDet.map { lens.pixelToUnitRay(it.x, it.y) }
            val r = Mat3.wahbaRotation(catDirs, rays)
            var sumSq = 0.0
            for (i in catDirs.indices) {
                val err = (r * catDirs[i]).angleTo(rays[i])
                sumSq += err * err
            }
            return sumSq
        }

        var bestF = fStart
        var bestK1 = k1Start
        var bestL = loss(bestF, bestK1)

        var stepF = fStart * 0.05
        var stepK1 = 0.06
        for (round in 0 until 6) {
            for (df in doubleArrayOf(-stepF, 0.0, stepF)) {
                val fTry = (bestF + df).coerceAtLeast(100.0)
                for (dk in doubleArrayOf(-stepK1, 0.0, stepK1)) {
                    val kTry = (bestK1 + dk).coerceIn(-0.45, 0.45)
                    val l = loss(fTry, kTry)
                    if (l < bestL) {
                        bestL = l
                        bestF = fTry
                        bestK1 = kTry
                    }
                }
            }
            stepF *= 0.45
            stepK1 *= 0.45
        }
        return bestF to bestK1
    }

    private fun log10BinomialTail(n: Int, k: Int, p: Double): Double {
        if (k <= 0) return 0.0
        if (k > n) return -100.0
        // Upper bound via log10(C(n, k) * p^k * (1-p)^(n-k)) for small p
        var log10Comb = 0.0
        for (i in 0 until k) {
            log10Comb += log10((n - i).toDouble()) - log10((i + 1).toDouble())
        }
        return log10Comb + k * log10(p) + (n - k) * log10(1.0 - p)
    }

    private fun collectNearbyBuckets(
        nuC: Double,
        nvC: Double,
        nuD: Double,
        nvD: Double,
        tol: Double
    ): IntArray {
        fun binsFor(v: Double): IntArray {
            val b = (v * 16.0).toInt().coerceIn(0, 15)
            val bLow = ((v - tol) * 16.0).toInt().coerceIn(0, 15)
            val bHigh = ((v + tol) * 16.0).toInt().coerceIn(0, 15)
            return when {
                bLow < b && bHigh > b -> intArrayOf(b, bLow, bHigh)
                bLow < b -> intArrayOf(b, bLow)
                bHigh > b -> intArrayOf(b, bHigh)
                else -> intArrayOf(b)
            }
        }
        val b1 = binsFor(nuC)
        val b2 = binsFor(nvC)
        val b3 = binsFor(nuD)
        val b4 = binsFor(nvD)
        val out = IntArray(b1.size * b2.size * b3.size * b4.size)
        var idx = 0
        for (i1 in b1) {
            for (i2 in b2) {
                for (i3 in b3) {
                    for (i4 in b4) {
                        out[idx++] = (i1 shl 12) or (i2 shl 8) or (i3 shl 4) or i4
                    }
                }
            }
        }
        return out
    }
}
