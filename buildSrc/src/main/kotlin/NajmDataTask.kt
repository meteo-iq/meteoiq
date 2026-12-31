import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import kotlin.math.*

abstract class PrepareNajmDataTask : DefaultTask() {

    @get:OutputDirectory
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputAssetsDir: DirectoryProperty

    private data class StarRecord(
        val id: Int,
        val hip: Int,
        val raRad: Double,
        val decRad: Double,
        val mag: Float,
        val pmRaRadPerYr: Float,
        val pmDecRadPerYr: Float,
        val proper: String,
        val ux: Double,
        val uy: Double,
        val uz: Double
    )

    private data class QuadEntry(
        val code: Int,
        val qxC: Int,
        val qyC: Int,
        val qxD: Int,
        val qyD: Int,
        val scaleArcmin: Int,
        val starA: Int,
        val starB: Int,
        val starC: Int,
        val starD: Int
    )

    @TaskAction
    fun prepareData() {
        val cache = cacheDir.get().asFile
        val outDir = outputAssetsDir.get().asFile
        cache.mkdirs()
        outDir.mkdirs()

        val hygUrl = "https://codeberg.org/astronexus/hyg/media/branch/main/data/hyg/CURRENT/hyg_v44.csv.gz"
        val countriesUrl = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_admin_0_countries.geojson"
        val placesUrl = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_populated_places_simple.geojson"

        val hygFile = File(cache, "hyg_v44.csv.gz")
        val countriesCache = File(cache, "ne_50m_admin_0_countries.geojson")
        val placesCache = File(cache, "ne_50m_populated_places_simple.geojson")

        downloadIfMissing(hygUrl, hygFile, "HYG v44 star catalog")
        downloadIfMissing(countriesUrl, countriesCache, "Natural Earth 50m countries GeoJSON")
        downloadIfMissing(placesUrl, placesCache, "Natural Earth 50m populated places GeoJSON")

        verifyFileNonEmpty(hygFile, "HYG v44 star catalog")
        verifyGeoJson(countriesCache, "Natural Earth 50m countries GeoJSON")
        verifyGeoJson(placesCache, "Natural Earth 50m populated places GeoJSON")

        val starsBin = File(outDir, "stars.bin")
        val starIndexBin = File(outDir, "star_index.bin")
        val countriesOut = File(outDir, "ne_50m_admin_0_countries.geojson")
        val placesOut = File(outDir, "ne_50m_populated_places_simple.geojson")

        if (!starsBin.exists() || starsBin.length() == 0L || !starIndexBin.exists() || starIndexBin.length() == 0L) {
            val stars = parseHygCatalog(hygFile)
            if (stars.size < 1000) {
                throw GradleException("Parsed HYG catalog has too few stars (${stars.size}); expected ~5000 with mag <= 6.0")
            }
            writeStarsBin(stars, starsBin)
            buildAndWriteStarIndex(stars, starIndexBin)
            logger.lifecycle("Najm: Built stars.bin (${stars.size} stars) and star_index.bin (${starIndexBin.length() / 1024} KB)")
        } else {
            logger.lifecycle("Najm: Using cached precomputed stars.bin and star_index.bin")
        }

        if (!countriesOut.exists() || countriesOut.length() != countriesCache.length()) {
            countriesCache.copyTo(countriesOut, overwrite = true)
        }
        if (!placesOut.exists() || placesOut.length() != placesCache.length()) {
            placesCache.copyTo(placesOut, overwrite = true)
        }

        // Final strict verification of all bundled output assets
        listOf(starsBin, starIndexBin, countriesOut, placesOut).forEach { f ->
            if (!f.exists() || f.length() == 0L) {
                throw GradleException("Najm build failed: required asset '${f.name}' is missing or empty.")
            }
        }
    }

    private fun downloadIfMissing(url: String, target: File, label: String) {
        if (target.exists() && target.length() > 1024L) {
            return
        }
        logger.lifecycle("Najm: Downloading $label from $url ...")
        val tmp = File(target.parentFile, "${target.name}.part")
        try {
            var currentUrl = url
            var conn: HttpURLConnection
            var redirects = 0
            while (true) {
                conn = (URI(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "NajmAndroidGradleBuild/1.0")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw GradleException("Redirect with no Location while downloading $label from $currentUrl")
                    conn.disconnect()
                    currentUrl = URI(currentUrl).resolve(loc).toString()
                    redirects++
                    if (redirects > 5) throw GradleException("Too many redirects downloading $label")
                } else if (code in 200..299) {
                    break
                } else {
                    conn.disconnect()
                    throw GradleException("Failed to download $label ($url): HTTP $code")
                }
            }
            conn.inputStream.use { input ->
                BufferedOutputStream(FileOutputStream(tmp)).use { output ->
                    input.copyTo(output, bufferSize = 32_768)
                }
            }
            conn.disconnect()
            if (!tmp.exists() || tmp.length() < 1024L) {
                throw GradleException("Downloaded $label is empty or truncated (${tmp.length()} bytes)")
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            if (e is GradleException) throw e
            throw GradleException("Failed to download $label from $url: ${e.message}", e)
        }
    }

    private fun verifyFileNonEmpty(file: File, label: String) {
        if (!file.exists() || file.length() < 1024L) {
            throw GradleException("Missing or empty $label at ${file.absolutePath}")
        }
    }

    private fun verifyGeoJson(file: File, label: String) {
        verifyFileNonEmpty(file, label)
        val head = file.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            val buf = CharArray(512)
            val n = reader.read(buf)
            if (n <= 0) "" else String(buf, 0, n)
        }
        if (!head.contains("FeatureCollection") || !head.contains("features")) {
            throw GradleException("$label at ${file.absolutePath} is not a valid GeoJSON FeatureCollection")
        }
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = ArrayList<String>(38)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    sb.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        result.add(sb.toString())
                        sb.setLength(0)
                    }
                    else -> sb.append(c)
                }
            }
            i++
        }
        result.add(sb.toString())
        return result
    }

    private fun parseHygCatalog(gzFile: File): List<StarRecord> {
        val stars = ArrayList<StarRecord>(6000)
        GZIPInputStream(BufferedInputStream(FileInputStream(gzFile))).use { gzis ->
            BufferedReader(InputStreamReader(gzis, StandardCharsets.UTF_8)).use { reader ->
                val headerLine = reader.readLine()
                    ?: throw GradleException("HYG CSV is empty")
                val headers = parseCsvLine(headerLine).mapIndexed { idx, name -> name.trim().lowercase() to idx }.toMap()

                val idxId = headers["id"] ?: throw GradleException("HYG CSV missing 'id' column")
                val idxHip = headers["hip"] ?: -1
                val idxProper = headers["proper"] ?: -1
                val idxRa = headers["ra"] ?: throw GradleException("HYG CSV missing 'ra' column")
                val idxDec = headers["dec"] ?: throw GradleException("HYG CSV missing 'dec' column")
                val idxMag = headers["mag"] ?: throw GradleException("HYG CSV missing 'mag' column")
                val idxPmRa = headers["pmra"] ?: -1
                val idxPmDec = headers["pmdec"] ?: -1

                val masToRad = Math.PI / (180.0 * 3600.0 * 1000.0)

                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val rowStr = line ?: continue
                    if (rowStr.isBlank()) continue
                    val cols = parseCsvLine(rowStr)
                    if (cols.size <= maxOf(idxId, idxRa, idxDec, idxMag)) continue

                    val mag = cols[idxMag].trim().toFloatOrNull() ?: continue
                    if (mag > 6.0f) continue

                    val id = cols[idxId].trim().toIntOrNull() ?: continue
                    val proper = if (idxProper in cols.indices) cols[idxProper].trim() else ""
                    // Exclude the Sun
                    if (id == 0 || proper.equals("Sol", ignoreCase = true) || mag < -20f) continue

                    val raHours = cols[idxRa].trim().toDoubleOrNull() ?: continue
                    val decDeg = cols[idxDec].trim().toDoubleOrNull() ?: continue
                    val hip = if (idxHip in cols.indices) cols[idxHip].trim().toIntOrNull() ?: 0 else 0

                    // RA in HYG is in HOURS (0..24)
                    val raRad = raHours * (Math.PI / 12.0)
                    val decRad = Math.toRadians(decDeg)

                    val pmRaMas = if (idxPmRa in cols.indices) cols[idxPmRa].trim().toDoubleOrNull() ?: 0.0 else 0.0
                    val pmDecMas = if (idxPmDec in cols.indices) cols[idxPmDec].trim().toDoubleOrNull() ?: 0.0 else 0.0

                    val cosDec = cos(decRad)
                    val ux = cosDec * cos(raRad)
                    val uy = cosDec * sin(raRad)
                    val uz = sin(decRad)

                    stars.add(
                        StarRecord(
                            id = id,
                            hip = hip,
                            raRad = raRad,
                            decRad = decRad,
                            mag = mag,
                            pmRaRadPerYr = (pmRaMas * masToRad).toFloat(),
                            pmDecRadPerYr = (pmDecMas * masToRad).toFloat(),
                            proper = proper,
                            ux = ux,
                            uy = uy,
                            uz = uz
                        )
                    )
                }
            }
        }
        stars.sortBy { it.mag }
        return stars
    }

    private fun writeStarsBin(stars: List<StarRecord>, outFile: File) {
        DataOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { out ->
            out.writeInt(0x4E4A5354) // "NJST"
            out.writeInt(1) // version
            out.writeInt(stars.size)
            for (s in stars) {
                out.writeInt(s.id)
                out.writeInt(s.hip)
                out.writeDouble(s.raRad)
                out.writeDouble(s.decRad)
                out.writeFloat(s.mag)
                out.writeFloat(s.pmRaRadPerYr)
                out.writeFloat(s.pmDecRadPerYr)
                val nameBytes = s.proper.toByteArray(StandardCharsets.UTF_8)
                val len = minOf(nameBytes.size, 255)
                out.writeByte(len)
                if (len > 0) out.write(nameBytes, 0, len)
            }
        }
    }

    private fun buildAndWriteStarIndex(stars: List<StarRecord>, outFile: File) {
        // Select up to 5 brightest stars per Fibonacci sphere bin (360 bins => ~1750 well-distributed stars)
        val numBins = 360
        val maxPerBin = 5
        val binCounts = IntArray(numBins)
        val selectedIndices = ArrayList<Int>(1900)
        val goldenAngle = Math.PI * (3.0 - sqrt(5.0))

        // Build fibonacci bin centers for fast nearest-bin lookup, or simply quantize z & phi
        val zBands = 12
        val azBands = 30
        val gridCounts = IntArray(zBands * azBands)
        for (i in stars.indices) {
            val s = stars[i]
            val zBin = (((s.uz + 1.0) * 0.5) * zBands).toInt().coerceIn(0, zBands - 1)
            val phi = ((atan2(s.uy, s.ux) + 2.0 * Math.PI) % (2.0 * Math.PI))
            val azBin = ((phi / (2.0 * Math.PI)) * azBands).toInt().coerceIn(0, azBands - 1)
            val cell = zBin * azBands + azBin
            if (gridCounts[cell] < maxPerBin || s.mag < 2.5f) {
                gridCounts[cell]++
                selectedIndices.add(i)
            }
        }

        // Build scale-banded geometric quad hashes across [2°, 35°]
        // Scales (deg): [2.0, 5.5], [5.0, 12.0], [11.0, 22.0], [20.0, 35.0]
        val scaleBands = arrayOf(
            2.0 to 5.5,
            5.0 to 12.0,
            11.0 to 22.0,
            20.0 to 35.0
        )

        val entries = ArrayList<QuadEntry>(180_000)
        val seenQuads = HashSet<Long>(200_000)

        for ((minDeg, maxDeg) in scaleBands) {
            val minCos = cos(Math.toRadians(maxDeg))
            val maxCos = cos(Math.toRadians(minDeg))
            // Use stars up to index limit per band for manageable index size
            val pool = if (maxDeg <= 6.0) selectedIndices else selectedIndices.take(1400)

            for (iaPos in pool.indices) {
                val ia = pool[iaPos]
                val a = stars[ia]
                // Gather neighbors of A within maxDeg (and bright neighbors)
                val neighbors = ArrayList<Int>(48)
                for (ibPos in (iaPos + 1) until pool.size) {
                    val ib = pool[ibPos]
                    val b = stars[ib]
                    val dot = a.ux * b.ux + a.uy * b.uy + a.uz * b.uz
                    if (dot >= minCos) {
                        neighbors.add(ib)
                    }
                }
                if (neighbors.size < 3) continue

                var quadsFromA = 0
                for (ib in neighbors) {
                    if (quadsFromA >= 45) break
                    val b = stars[ib]
                    val dotAB = a.ux * b.ux + a.uy * b.uy + a.uz * b.uz
                    if (dotAB > maxCos || dotAB < minCos) continue

                    val angAB = acos(dotAB.coerceIn(-1.0, 1.0))
                    // Midpoint of A and B on unit sphere
                    val mx0 = a.ux + b.ux
                    val my0 = a.uy + b.uy
                    val mz0 = a.uz + b.uz
                    val mLen = sqrt(mx0 * mx0 + my0 * my0 + mz0 * mz0)
                    if (mLen < 1e-9) continue
                    val mx = mx0 / mLen
                    val my = my0 / mLen
                    val mz = mz0 / mLen
                    val halfCos = cos(angAB * 0.52)

                    // Collect candidates inside the AB circle
                    val inside = ArrayList<Int>(16)
                    for (ic in neighbors) {
                        if (ic == ib) continue
                        val c = stars[ic]
                        val dotMC = mx * c.ux + my * c.uy + mz * c.uz
                        if (dotMC >= halfCos) {
                            inside.add(ic)
                        }
                    }
                    // Also check stars from pool that might be closer to B than A (within AB circle)
                    if (inside.size < 2) continue

                    // Tangent-plane frame centered at midpoint M, X along A->B
                    // Build local orthonormal basis (ex, ey) at M
                    val dxAB = b.ux - a.ux
                    val dyAB = b.uy - a.uy
                    val dzAB = b.uz - a.uz
                    // Project dxAB orthogonal to M
                    val proj = dxAB * mx + dyAB * my + dzAB * mz
                    var exX = dxAB - proj * mx
                    var exY = dyAB - proj * my
                    var exZ = dzAB - proj * mz
                    val exLen = sqrt(exX * exX + exY * exY + exZ * exZ)
                    if (exLen < 1e-9) continue
                    exX /= exLen; exY /= exLen; exZ /= exLen

                    // ey = M x ex (right-handed on celestial sphere looking outward)
                    val eyX = my * exZ - mz * exY
                    val eyY = mz * exX - mx * exZ
                    val eyZ = mx * exY - my * exX

                    // Gnomonic coordinates of A and B relative to M, scaled so B - A is along +X of length 1
                    val dotMA = mx * a.ux + my * a.uy + mz * a.uz
                    val dotMB = mx * b.ux + my * b.uy + mz * b.uz
                    if (dotMA <= 0.1 || dotMB <= 0.1) continue

                    val axT = (a.ux * exX + a.uy * exY + a.uz * exZ) / dotMA
                    val bxT = (b.ux * exX + b.uy * exY + b.uz * exZ) / dotMB
                    val span = bxT - axT
                    if (span <= 1e-6) continue

                    // Project inside stars into Astrometry.net quad coordinates where A=(0,0), B=(1,1)
                    // Wait: simpler & equivalent! Let A=(0,0) and B=(1,0) in (u, v) centered at A with AB = +u of length 1!
                    // In (u, v): u = (x - ax)/span, v = y/span. Circle around (0.5, 0) has radius 0.5.
                    data class ProjStar(val idx: Int, val u: Double, val v: Double)
                    val projStars = ArrayList<ProjStar>(inside.size)
                    for (ic in inside) {
                        val c = stars[ic]
                        val dotMC = mx * c.ux + my * c.uy + mz * c.uz
                        if (dotMC <= 0.1) continue
                        val cxT = (c.ux * exX + c.uy * exY + c.uz * exZ) / dotMC
                        val cyT = (c.ux * eyX + c.uy * eyY + c.uz * eyZ) / dotMC
                        val u = (cxT - axT) / span
                        val v = cyT / span
                        val du = u - 0.5
                        if (du * du + v * v <= 0.25) {
                            projStars.add(ProjStar(ic, u, v))
                        }
                    }
                    if (projStars.size < 2) continue

                    // Take up to 4 brightest inside stars -> at most 6 quads per AB pair
                    val topInside = projStars.sortedBy { stars[it.idx].mag }.take(4)
                    for (p1 in 0 until topInside.size) {
                        for (p2 in (p1 + 1) until topInside.size) {
                            var sa = ia
                            var sb = ib
                            var sc = topInside[p1].idx
                            var sd = topInside[p2].idx
                            var uC = topInside[p1].u
                            var vC = topInside[p1].v
                            var uD = topInside[p2].u
                            var vD = topInside[p2].v

                            // Canonicalize A <-> B (180-deg rotation in tangent plane: u' = 1 - u, v' = -v)
                            if (uC + uD > 1.0) {
                                val tmp = sa; sa = sb; sb = tmp
                                uC = 1.0 - uC; vC = -vC
                                uD = 1.0 - uD; vD = -vD
                            }
                            // Canonicalize C <-> D
                            if (uC > uD || (uC == uD && vC > vD)) {
                                val tmp = sc; sc = sd; sd = tmp
                                val tu = uC; uC = uD; uD = tu
                                val tv = vC; vC = vD; vD = tv
                            }

                            // Deduplicate identical 4-star sets
                            val sorted4 = intArrayOf(sa, sb, sc, sd).apply { sort() }
                            val key4 = (sorted4[0].toLong() shl 45) or
                                (sorted4[1].toLong() shl 30) or
                                (sorted4[2].toLong() shl 15) or
                                sorted4[3].toLong()
                            if (!seenQuads.add(key4)) continue

                            // Map u in [0, 1] and v in [-0.5, 0.5] -> [0, 1]
                            val nuC = uC.coerceIn(0.0, 0.9999)
                            val nvC = (vC + 0.5).coerceIn(0.0, 0.9999)
                            val nuD = uD.coerceIn(0.0, 0.9999)
                            val nvD = (vD + 0.5).coerceIn(0.0, 0.9999)

                            val bUC = (nuC * 16.0).toInt().coerceIn(0, 15)
                            val bVC = (nvC * 16.0).toInt().coerceIn(0, 15)
                            val bUD = (nuD * 16.0).toInt().coerceIn(0, 15)
                            val bVD = (nvD * 16.0).toInt().coerceIn(0, 15)
                            val code16 = (bUC shl 12) or (bVC shl 8) or (bUD shl 4) or bVD

                            val qxC = (nuC * 255.0).roundToInt().coerceIn(0, 255)
                            val qyC = (nvC * 255.0).roundToInt().coerceIn(0, 255)
                            val qxD = (nuD * 255.0).roundToInt().coerceIn(0, 255)
                            val qyD = (nvD * 255.0).roundToInt().coerceIn(0, 255)
                            val scaleArcmin = (Math.toDegrees(angAB) * 60.0).roundToInt().coerceIn(1, 65535)

                            entries.add(
                                QuadEntry(
                                    code = code16,
                                    qxC = qxC,
                                    qyC = qyC,
                                    qxD = qxD,
                                    qyD = qyD,
                                    scaleArcmin = scaleArcmin,
                                    starA = sa,
                                    starB = sb,
                                    starC = sc,
                                    starD = sd
                                )
                            )
                            quadsFromA++
                        }
                    }
                }
            }
        }

        // Sort by 16-bit bucket code, then by scaleArcmin
        entries.sortWith(compareBy<QuadEntry> { it.code }.thenBy { it.scaleArcmin })

        // Build 65536-entry offset table (IntArray of size 65537) + flat records
        val bucketOffsets = IntArray(65537)
        var cursor = 0
        for (code in 0 until 65536) {
            bucketOffsets[code] = cursor
            while (cursor < entries.size && entries[cursor].code == code) {
                cursor++
            }
        }
        bucketOffsets[65536] = entries.size

        DataOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { out ->
            out.writeInt(0x4E4A4958) // "NJIX"
            out.writeInt(1) // version
            out.writeInt(entries.size)
            for (offset in bucketOffsets) {
                out.writeInt(offset)
            }
            for (q in entries) {
                out.writeByte(q.qxC)
                out.writeByte(q.qyC)
                out.writeByte(q.qxD)
                out.writeByte(q.qyD)
                out.writeShort(q.scaleArcmin)
                out.writeShort(q.starA)
                out.writeShort(q.starB)
                out.writeShort(q.starC)
                out.writeShort(q.starD)
            }
        }
    }
}
