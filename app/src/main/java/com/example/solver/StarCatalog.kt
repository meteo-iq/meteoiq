package com.example.solver

import android.content.Context
import com.example.astronomy.AstronomyMath
import com.example.astronomy.Vec3
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlin.math.*

data class CatalogStar(
    val index: Int,
    val id: Int,
    val hip: Int,
    val raRad: Double,
    val decRad: Double,
    val mag: Float,
    val pmRaRadPerYr: Float,
    val pmDecRadPerYr: Float,
    val properName: String,
    val unitJ2000: Vec3
)

class StarCatalog private constructor(
    val stars: Array<CatalogStar>,
    private val bucketOffsets: IntArray,
    private val qxC: ByteArray,
    private val qyC: ByteArray,
    private val qxD: ByteArray,
    private val qyD: ByteArray,
    private val scaleArcmin: ShortArray,
    private val starA: ShortArray,
    private val starB: ShortArray,
    private val starC: ShortArray,
    private val starD: ShortArray,
    private val skyGrid: Array<IntArray>
) {
    val quadCount: Int get() = qxC.size

    /**
     * Fast spatial query returning indices of catalog stars within [radiusRad] of [centerUnitJ2000].
     */
    fun queryCone(centerUnitJ2000: Vec3, radiusRad: Double, maxMag: Float = 6.0f): List<CatalogStar> {
        val cNorm = centerUnitJ2000.normalized()
        val cosMin = cos(radiusRad.coerceAtMost(Math.PI))
        val decCenter = asin(cNorm.z.coerceIn(-1.0, 1.0))
        val decMin = (decCenter - radiusRad).coerceAtLeast(-Math.PI / 2.0)
        val decMax = (decCenter + radiusRad).coerceAtMost(Math.PI / 2.0)

        val bandMin = (((sin(decMin) + 1.0) * 0.5) * DEC_BANDS).toInt().coerceIn(0, DEC_BANDS - 1)
        val bandMax = (((sin(decMax) + 1.0) * 0.5) * DEC_BANDS).toInt().coerceIn(0, DEC_BANDS - 1)

        val result = ArrayList<CatalogStar>(128)
        for (b in bandMin..bandMax) {
            val cellStars = skyGrid[b]
            for (idx in cellStars) {
                val s = stars[idx]
                if (s.mag > maxMag) continue
                if (s.unitJ2000.dot(cNorm) >= cosMin) {
                    result.add(s)
                }
            }
        }
        return result
    }

    /**
     * Look up candidate quads in a given 16-bit bucket code, invoking [visitor] for each match.
     */
    fun forEachQuadInBucket(
        code: Int,
        visitor: (
            nuC: Double,
            nvC: Double,
            nuD: Double,
            nvD: Double,
            scaleRad: Double,
            sa: Int,
            sb: Int,
            sc: Int,
            sd: Int
        ) -> Unit
    ) {
        val start = bucketOffsets[code]
        val end = bucketOffsets[code + 1]
        for (i in start until end) {
            val uC = (qxC[i].toInt() and 0xFF) / 255.0
            val vC = (qyC[i].toInt() and 0xFF) / 255.0
            val uD = (qxD[i].toInt() and 0xFF) / 255.0
            val vD = (qyD[i].toInt() and 0xFF) / 255.0
            val sArcmin = (scaleArcmin[i].toInt() and 0xFFFF)
            val sRad = Math.toRadians(sArcmin / 60.0)
            visitor(
                uC,
                vC,
                uD,
                vD,
                sRad,
                starA[i].toInt() and 0xFFFF,
                starB[i].toInt() and 0xFFFF,
                starC[i].toInt() and 0xFFFF,
                starD[i].toInt() and 0xFFFF
            )
        }
    }

    fun getStarUnitAtEpoch(star: CatalogStar, instant: Instant?): Vec3 {
        if (instant == null || (star.pmRaRadPerYr == 0f && star.pmDecRadPerYr == 0f)) {
            return star.unitJ2000
        }
        return AstronomyMath.propagateProperMotion(
            star.raRad,
            star.decRad,
            star.pmRaRadPerYr.toDouble(),
            star.pmDecRadPerYr.toDouble(),
            instant
        )
    }

    companion object {
        private const val DEC_BANDS = 36

        @Volatile
        private var cached: StarCatalog? = null

        fun loadFromAssets(context: Context): StarCatalog {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val loaded = context.assets.open("stars.bin").use { starsStream ->
                    context.assets.open("star_index.bin").use { indexStream ->
                        load(starsStream, indexStream)
                    }
                }
                cached = loaded
                return loaded
            }
        }

        fun load(starsStream: InputStream, indexStream: InputStream): StarCatalog {
            val stars = DataInputStream(BufferedInputStream(starsStream, 32_768)).use { dis ->
                val magic = dis.readInt()
                require(magic == 0x4E4A5354) { "Invalid stars.bin magic: $magic" }
                val version = dis.readInt()
                require(version == 1) { "Unsupported stars.bin version: $version" }
                val count = dis.readInt()
                Array(count) { idx ->
                    val id = dis.readInt()
                    val hip = dis.readInt()
                    val raRad = dis.readDouble()
                    val decRad = dis.readDouble()
                    val mag = dis.readFloat()
                    val pmRa = dis.readFloat()
                    val pmDec = dis.readFloat()
                    val nameLen = dis.readUnsignedByte()
                    val name = if (nameLen > 0) {
                        val bytes = ByteArray(nameLen)
                        dis.readFully(bytes)
                        String(bytes, StandardCharsets.UTF_8)
                    } else {
                        ""
                    }
                    val unit = Vec3.fromRaDec(raRad, decRad)
                    CatalogStar(idx, id, hip, raRad, decRad, mag, pmRa, pmDec, name, unit)
                }
            }

            // Build declination-band spatial index
            val bands = Array(DEC_BANDS) { ArrayList<Int>(256) }
            for (i in stars.indices) {
                val z = stars[i].unitJ2000.z
                val b = (((z + 1.0) * 0.5) * DEC_BANDS).toInt().coerceIn(0, DEC_BANDS - 1)
                bands[b].add(i)
            }
            val skyGrid = Array(DEC_BANDS) { b -> bands[b].toIntArray() }

            return DataInputStream(BufferedInputStream(indexStream, 65_536)).use { dis ->
                val magic = dis.readInt()
                require(magic == 0x4E4A4958) { "Invalid star_index.bin magic: $magic" }
                val version = dis.readInt()
                require(version == 1) { "Unsupported star_index.bin version: $version" }
                val quadCount = dis.readInt()
                val offsets = IntArray(65537) { dis.readInt() }

                val qxC = ByteArray(quadCount)
                val qyC = ByteArray(quadCount)
                val qxD = ByteArray(quadCount)
                val qyD = ByteArray(quadCount)
                val scaleArcmin = ShortArray(quadCount)
                val starA = ShortArray(quadCount)
                val starB = ShortArray(quadCount)
                val starC = ShortArray(quadCount)
                val starD = ShortArray(quadCount)

                for (i in 0 until quadCount) {
                    qxC[i] = dis.readByte()
                    qyC[i] = dis.readByte()
                    qxD[i] = dis.readByte()
                    qyD[i] = dis.readByte()
                    scaleArcmin[i] = dis.readShort()
                    starA[i] = dis.readShort()
                    starB[i] = dis.readShort()
                    starC[i] = dis.readShort()
                    starD[i] = dis.readShort()
                }

                StarCatalog(
                    stars = stars,
                    bucketOffsets = offsets,
                    qxC = qxC,
                    qyC = qyC,
                    qxD = qxD,
                    qyD = qyD,
                    scaleArcmin = scaleArcmin,
                    starA = starA,
                    starB = starB,
                    starC = starC,
                    starD = starD,
                    skyGrid = skyGrid
                )
            }
        }
    }
}
