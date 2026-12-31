package com.example.solver

import android.graphics.Bitmap
import kotlin.math.*

data class DetectedStar(
    val x: Double,
    val y: Double,
    val flux: Double,
    val peakSnr: Double,
    val fwhmPx: Double
)

data class ImageQualityReport(
    val starCount: Int,
    val hotPixelsRemoved: Int,
    val medianFwhmPx: Double,
    val isBlurry: Boolean,
    val frameAlignmentShiftsPx: List<Double>,
    val isStable: Boolean,
    val failureMessageArabic: String?
)

data class StarDetectionResult(
    val stars: List<DetectedStar>,
    val quality: ImageQualityReport,
    val stackedWidth: Int,
    val stackedHeight: Int
)

object ImageStarProcessor {

    /**
     * Converts an Android ARGB Bitmap into a downscaled (if larger than maxDim) FloatArray luminance frame [0..255].
     */
    fun bitmapToLuminance(bitmap: Bitmap, maxDim: Int = 1600): Triple<FloatArray, Int, Int> {
        val w0 = bitmap.width
        val h0 = bitmap.height
        val scale = if (maxOf(w0, h0) > maxDim) maxDim.toDouble() / maxOf(w0, h0) else 1.0
        val w = (w0 * scale).roundToInt().coerceAtLeast(1)
        val h = (h0 * scale).roundToInt().coerceAtLeast(1)
        val scaled = if (w != w0 || h != h0) Bitmap.createScaledBitmap(bitmap, w, h, true) else bitmap
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        val lum = FloatArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            lum[i] = 0.2126f * r + 0.7152f * g + 0.0722f * b
        }
        return Triple(lum, w, h)
    }

    /**
     * Full burst pipeline:
     * 1. Remove isolated hot pixels in each frame.
     * 2. Detect stars per frame to estimate inter-frame shift (alignment & stability check).
     * 3. Align & sigma-clipped average stack across frames.
     * 4. Local-tile background subtraction + sub-pixel centroiding + blur/FWHM & star-count validation.
     */
    fun processBurst(
        frames: List<FloatArray>,
        width: Int,
        height: Int,
        gravityJitterDeg: Double = 0.0
    ): StarDetectionResult {
        require(frames.isNotEmpty()) { "At least one frame required" }
        val n = frames.size

        // Step 1: Hot pixel suppression on each frame
        var totalHotRemoved = 0
        val cleanedFrames = Array(n) { idx ->
            val (cleaned, removed) = removeHotPixels(frames[idx], width, height)
            totalHotRemoved += removed
            cleaned
        }

        // Step 2: Align & stack if multiple frames
        val shiftsPx = ArrayList<Double>(n)
        val stacked: FloatArray
        if (n == 1) {
            stacked = cleanedFrames[0]
            shiftsPx.add(0.0)
        } else {
            val refStars = detectStarsSingleFrame(cleanedFrames[0], width, height, maxStars = 25).first
            val transforms = Array(n) { DoubleArray(3) } // (dx, dy, valid=1/0)
            transforms[0] = doubleArrayOf(0.0, 0.0, 1.0)
            shiftsPx.add(0.0)

            for (f in 1 until n) {
                val curStars = detectStarsSingleFrame(cleanedFrames[f], width, height, maxStars = 25).first
                val shift = estimateTranslationShift(refStars, curStars)
                if (shift != null) {
                    transforms[f] = doubleArrayOf(shift.first, shift.second, 1.0)
                    shiftsPx.add(hypot(shift.first, shift.second))
                } else {
                    // Assume zero shift if few stars, but record 0
                    transforms[f] = doubleArrayOf(0.0, 0.0, 1.0)
                    shiftsPx.add(0.0)
                }
            }
            stacked = stackAlignedFrames(cleanedFrames, transforms, width, height)
        }

        // Step 3: Final star detection & sub-pixel centroiding on stacked frame
        val (stars, _) = detectStarsSingleFrame(stacked, width, height, maxStars = 120)

        val maxShift = shiftsPx.maxOrNull() ?: 0.0
        val fwhms = stars.take(25).map { it.fwhmPx }.sorted()
        val medianFwhm = if (fwhms.isNotEmpty()) fwhms[fwhms.size / 2] else 0.0

        val maxAllowedShiftPx = maxOf(width, height) * 0.035
        val isStable = gravityJitterDeg <= 0.65 && maxShift <= maxAllowedShiftPx
        val isBlurry = stars.isNotEmpty() && medianFwhm > maxOf(7.5, minOf(width, height) * 0.012)

        val failureArabic = when {
            !isStable ->
                "الهاتف غير ثابت أثناء الالتقاط (اهتزاز بمقدار ${"%.1f".format(gravityJitterDeg)}°). ثبّت الهاتف على حامل أو سطح مستوٍ وأعد المحاولة."
            stars.size < 6 ->
                "عدد النجوم المكتشفة قليل جداً (${stars.size} نجوم؛ يلزم 6 على الأقل). تأكد من خلو السماء من السحب ووجّه الكاميرا نحو منطقة فيها نجوم واضحة أو زد التعريض."
            isBlurry ->
                "النجوم ضبابية وغير حادة (اتساع النجم ${"%.1f".format(medianFwhm)} بكسل). تأكد من ضبط التركيز اليدوي على اللانهاية وتجنّب الاهتزاز."
            else -> null
        }

        val quality = ImageQualityReport(
            starCount = stars.size,
            hotPixelsRemoved = totalHotRemoved,
            medianFwhmPx = medianFwhm,
            isBlurry = isBlurry,
            frameAlignmentShiftsPx = shiftsPx,
            isStable = isStable,
            failureMessageArabic = failureArabic
        )
        return StarDetectionResult(stars, quality, width, height)
    }

    /**
     * Suppress isolated single-pixel hot-pixel spikes (where center pixel exceeds local 3x3
     * second-brightest neighbor by > 3.5x local spread).
     */
    fun removeHotPixels(frame: FloatArray, width: Int, height: Int): Pair<FloatArray, Int> {
        val out = frame.copyOf()
        var removed = 0
        val neighbors = FloatArray(8)
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val c = frame[idx]
                if (c < 25f) continue
                neighbors[0] = frame[idx - width - 1]
                neighbors[1] = frame[idx - width]
                neighbors[2] = frame[idx - width + 1]
                neighbors[3] = frame[idx - 1]
                neighbors[4] = frame[idx + 1]
                neighbors[5] = frame[idx + width - 1]
                neighbors[6] = frame[idx + width]
                neighbors[7] = frame[idx + width + 1]
                neighbors.sort()
                val median = (neighbors[3] + neighbors[4]) * 0.5f
                val maxN = neighbors[7]
                val secondMax = neighbors[6]
                // Real optical stars spread light into multiple adjacent pixels; a hot pixel is isolated
                if (c - median > 25f && (c - median) > 3.8f * (maxN - median).coerceAtLeast(3f) && (secondMax - median) < 8f) {
                    out[idx] = median
                    removed++
                }
            }
        }
        return out to removed
    }

    private fun estimateTranslationShift(
        ref: List<DetectedStar>,
        cur: List<DetectedStar>
    ): Pair<Double, Double>? {
        if (ref.size < 3 || cur.size < 3) return null
        val dxCandidates = ArrayList<Double>()
        val dyCandidates = ArrayList<Double>()
        val rTop = ref.take(15)
        val cTop = cur.take(15)
        for (r in rTop) {
            for (c in cTop) {
                val dx = r.x - c.x
                val dy = r.y - c.y
                if (abs(dx) < 80.0 && abs(dy) < 80.0) {
                    dxCandidates.add(dx)
                    dyCandidates.add(dy)
                }
            }
        }
        if (dxCandidates.isEmpty()) return null

        // Simple 2D mode search: find candidate pair with most supporters within 2.5 px
        var bestCount = 0
        var bestDx = 0.0
        var bestDy = 0.0
        for (i in dxCandidates.indices) {
            val dx0 = dxCandidates[i]
            val dy0 = dyCandidates[i]
            var cnt = 0
            var sumX = 0.0
            var sumY = 0.0
            for (j in dxCandidates.indices) {
                val ddx = dxCandidates[j] - dx0
                val ddy = dyCandidates[j] - dy0
                if (ddx * ddx + ddy * ddy <= 6.25) {
                    cnt++
                    sumX += dxCandidates[j]
                    sumY += dyCandidates[j]
                }
            }
            if (cnt > bestCount) {
                bestCount = cnt
                bestDx = sumX / cnt
                bestDy = sumY / cnt
            }
        }
        return if (bestCount >= 3) bestDx to bestDy else null
    }

    private fun stackAlignedFrames(
        frames: Array<FloatArray>,
        transforms: Array<DoubleArray>,
        width: Int,
        height: Int
    ): FloatArray {
        val n = frames.size
        val out = FloatArray(width * height)
        val samples = FloatArray(n)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var validCount = 0
                for (f in 0 until n) {
                    val sx = (x - transforms[f][0]).roundToInt()
                    val sy = (y - transforms[f][1]).roundToInt()
                    if (sx in 0 until width && sy in 0 until height) {
                        samples[validCount++] = frames[f][sy * width + sx]
                    }
                }
                if (validCount == 0) continue
                if (validCount <= 2) {
                    var sum = 0f
                    for (k in 0 until validCount) sum += samples[k]
                    out[y * width + x] = sum / validCount
                } else {
                    // Trimmed mean (rejects cosmic rays, hot pixels, satellite streaks)
                    samples.sort(0, validCount)
                    val trim = if (validCount >= 6) 1 else 0
                    var sum = 0f
                    val used = validCount - 2 * trim
                    for (k in trim until validCount - trim) {
                        sum += samples[k]
                    }
                    out[y * width + x] = sum / used
                }
            }
        }
        return out
    }

    /**
     * Local-tile background + MAD noise estimation, local maxima detection, and
     * intensity-weighted sub-pixel centroiding.
     */
    fun detectStarsSingleFrame(
        lum: FloatArray,
        width: Int,
        height: Int,
        maxStars: Int = 100
    ): Pair<List<DetectedStar>, Double> {
        val gridCols = 8
        val gridRows = 8
        val tileW = (width + gridCols - 1) / gridCols
        val tileH = (height + gridRows - 1) / gridRows

        val bgGrid = DoubleArray(gridCols * gridRows)
        val sigmaGrid = DoubleArray(gridCols * gridRows)
        val scratch = FloatArray(256)

        for (gr in 0 until gridRows) {
            for (gc in 0 until gridCols) {
                val x0 = gc * tileW
                val y0 = gr * tileH
                val x1 = minOf(width, x0 + tileW)
                val y1 = minOf(height, y0 + tileH)
                val stepX = maxOf(1, (x1 - x0) / 14)
                val stepY = maxOf(1, (y1 - y0) / 14)
                var cnt = 0
                var y = y0
                while (y < y1 && cnt < scratch.size) {
                    var x = x0
                    while (x < x1 && cnt < scratch.size) {
                        scratch[cnt++] = lum[y * width + x]
                        x += stepX
                    }
                    y += stepY
                }
                if (cnt == 0) continue
                scratch.sort(0, cnt)
                val med = scratch[cnt / 2].toDouble()
                val devs = FloatArray(cnt) { abs(scratch[it] - med.toFloat()) }
                devs.sort()
                val mad = devs[cnt / 2].toDouble()
                val sigma = max(1.4826 * mad, 1.2)
                bgGrid[gr * gridCols + gc] = med
                sigmaGrid[gr * gridCols + gc] = sigma
            }
        }

        val detections = ArrayList<DetectedStar>(128)
        val border = 5
        val visited = BooleanArray(width * height)

        for (y in border until height - border) {
            val gr = (y / tileH).coerceIn(0, gridRows - 1)
            for (x in border until width - border) {
                val idx = y * width + x
                if (visited[idx]) continue
                val gc = (x / tileW).coerceIn(0, gridCols - 1)
                val bg = bgGrid[gr * gridCols + gc]
                val sigma = sigmaGrid[gr * gridCols + gc]
                val thresh = bg + max(5.0 * sigma, 10.0)
                val valC = lum[idx].toDouble()
                if (valC < thresh) continue

                // Check 5x5 local maximum
                var isPeak = true
                for (dy in -2..2) {
                    val row = (y + dy) * width
                    for (dx in -2..2) {
                        if (dx == 0 && dy == 0) continue
                        if (lum[row + x + dx] > valC) {
                            isPeak = false
                            break
                        }
                    }
                    if (!isPeak) break
                }
                if (!isPeak) continue

                // Compute intensity-weighted sub-pixel centroid & second moments in 9x9 window
                var sumW = 0.0
                var sumX = 0.0
                var sumY = 0.0
                var sumR2 = 0.0
                val halfWin = 4
                for (dy in -halfWin..halfWin) {
                    val py = y + dy
                    val row = py * width
                    for (dx in -halfWin..halfWin) {
                        val px = x + dx
                        val v = lum[row + px] - bg
                        if (v > 2.0 * sigma) {
                            sumW += v
                            sumX += v * px
                            sumY += v * py
                            sumR2 += v * (dx * dx + dy * dy)
                        }
                        if (abs(dx) <= 2 && abs(dy) <= 2) {
                            visited[row + px] = true
                        }
                    }
                }
                if (sumW <= 0.0) continue

                val cx = sumX / sumW
                val cy = sumY / sumW
                val r2Mean = (sumR2 / sumW).coerceAtLeast(0.25)
                // For a Gaussian PSF, FWHM = 2.3548 * sqrt(r2Mean / 2)
                val fwhm = 2.3548 * sqrt(r2Mean * 0.5)
                val snr = (valC - bg) / sigma
                detections.add(DetectedStar(cx, cy, sumW, snr, fwhm))
            }
        }

        // Deduplicate close peaks within 5 pixels (keep brighter)
        detections.sortByDescending { it.flux }
        val filtered = ArrayList<DetectedStar>(minOf(maxStars, detections.size))
        for (d in detections) {
            var tooClose = false
            for (kept in filtered) {
                val dx = d.x - kept.x
                val dy = d.y - kept.y
                if (dx * dx + dy * dy < 25.0) {
                    tooClose = true
                    break
                }
            }
            if (!tooClose) {
                filtered.add(d)
                if (filtered.size >= maxStars) break
            }
        }

        val meanBg = bgGrid.average()
        return filtered to meanBg
    }
}
