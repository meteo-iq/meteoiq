package com.example.astronomy

import java.time.Instant
import kotlin.math.*

/**
 * Astronomical time scales, IAU 2006 Earth Rotation Angle / GMST, Nutation,
 * Precession, Proper Motion, and Atmospheric Refraction.
 */
object AstronomyMath {

    private const val ARCSEC_TO_RAD = Math.PI / (180.0 * 3600.0)
    private const val TWO_PI = 2.0 * Math.PI
    // TAI - UTC = 37 s (since 2017-01-01 through 2026); TT - TAI = 32.184 s
    private const val TT_MINUS_UTC_SECONDS = 69.184

    data class NutationAngles(
        val deltaPsiRad: Double,
        val deltaEpsRad: Double,
        val meanObliquityRad: Double,
        val trueObliquityRad: Double
    )

    fun normalizeRadians0To2Pi(rad: Double): Double {
        var r = rad % TWO_PI
        if (r < 0.0) r += TWO_PI
        return r
    }

    fun normalizeDegreesPlusMinus180(deg: Double): Double {
        var d = (deg + 180.0) % 360.0
        if (d < 0.0) d += 360.0
        d -= 180.0
        return if (d == -180.0) 180.0 else d
    }

    /**
     * Julian Date (UTC/UT1) from Instant.
     */
    fun julianDateUtc(instant: Instant): Double {
        val millis = instant.epochSecond * 1000.0 + instant.nano / 1_000_000.0
        return 2440587.5 + millis / 86_400_000.0
    }

    /**
     * Julian Date in Terrestrial Time (TT).
     */
    fun julianDateTt(jdUtc: Double): Double = jdUtc + TT_MINUS_UTC_SECONDS / 86_400.0

    /**
     * Julian centuries from J2000.0.
     */
    fun julianCenturiesFromJ2000(jd: Double): Double = (jd - 2451545.0) / 36525.0

    /**
     * IAU 2000B / Meeus Ch. 22 truncated nutation series (accurate to ~0.5 arcsec).
     */
    fun computeNutation(tTt: Double): NutationAngles {
        val t2 = tTt * tTt
        val t3 = t2 * tTt

        // Mean elongation of Moon from Sun (deg)
        val d = Math.toRadians(
            297.85036 + 445267.111480 * tTt - 0.0019142 * t2 + t3 / 189474.0
        )
        // Mean anomaly of Sun (deg)
        val m = Math.toRadians(
            357.52772 + 35999.050340 * tTt - 0.0001603 * t2 - t3 / 300000.0
        )
        // Mean anomaly of Moon (deg)
        val mp = Math.toRadians(
            134.96298 + 477198.867398 * tTt + 0.0086972 * t2 + t3 / 56250.0
        )
        // Moon's argument of latitude (deg)
        val f = Math.toRadians(
            93.27191 + 483202.017538 * tTt - 0.0036825 * t2 + t3 / 327270.0
        )
        // Longitude of ascending node of Moon's mean orbit (deg)
        val omega = Math.toRadians(
            125.04452 - 1934.136261 * tTt + 0.0020708 * t2 + t3 / 450000.0
        )

        // Sum principal periodic terms (unit: 0.0001 arcsec)
        var dPsi = 0.0
        var dEps = 0.0

        fun addTerm(
            cD: Int, cM: Int, cMp: Int, cF: Int, cOm: Int,
            psi0: Double, psi1: Double, eps0: Double, eps1: Double
        ) {
            val arg = cD * d + cM * m + cMp * mp + cF * f + cOm * omega
            dPsi += (psi0 + psi1 * tTt) * sin(arg)
            dEps += (eps0 + eps1 * tTt) * cos(arg)
        }

        addTerm(0, 0, 0, 0, 1, -171996.0, -174.2, 92025.0, 8.9)
        addTerm(-2, 0, 0, 2, 2, -13187.0, -1.6, 5736.0, -3.1)
        addTerm(0, 0, 0, 2, 2, -2274.0, -0.2, 977.0, -0.5)
        addTerm(0, 0, 0, 0, 2, 2062.0, 0.2, -895.0, 0.5)
        addTerm(0, 1, 0, 0, 0, 1426.0, -3.4, 54.0, -0.1)
        addTerm(0, 0, 1, 0, 0, 712.0, 0.1, -7.0, 0.0)
        addTerm(-2, 1, 0, 2, 2, -517.0, 1.2, 224.0, -0.6)
        addTerm(0, 0, 0, 2, 1, -386.0, -0.4, 200.0, 0.0)
        addTerm(0, 0, 1, 2, 2, -301.0, 0.0, 129.0, -0.1)
        addTerm(-2, -1, 0, 2, 2, 217.0, -0.5, -95.0, 0.3)
        addTerm(-2, 0, 1, 0, 0, -158.0, 0.0, 0.0, 0.0)
        addTerm(-2, 0, 0, 2, 1, 129.0, 0.1, -70.0, 0.0)
        addTerm(0, 0, -1, 2, 2, 123.0, 0.0, -53.0, 0.0)
        addTerm(2, 0, 0, 0, 0, 63.0, 0.0, 0.0, 0.0)
        addTerm(0, 0, 1, 0, 1, 63.0, 0.1, -33.0, 0.0)
        addTerm(2, 0, -1, 2, 2, -59.0, 0.0, 26.0, 0.0)
        addTerm(0, 0, -1, 0, 1, -58.0, -0.1, 32.0, 0.0)
        addTerm(0, 0, 1, 2, 1, -51.0, 0.0, 27.0, 0.0)
        addTerm(-2, 0, 2, 0, 0, 48.0, 0.0, 0.0, 0.0)
        addTerm(0, 0, -2, 2, 1, 46.0, 0.0, -24.0, 0.0)
        addTerm(2, 0, 0, 2, 2, -38.0, 0.0, 16.0, 0.0)
        addTerm(0, 0, 2, 2, 2, -31.0, 0.0, 13.0, 0.0)
        addTerm(0, 0, 2, 0, 0, 29.0, 0.0, 0.0, 0.0)
        addTerm(-2, 0, 1, 2, 2, 29.0, 0.0, -12.0, 0.0)
        addTerm(0, 0, 0, 2, 0, 26.0, 0.0, 0.0, 0.0)

        val deltaPsiRad = dPsi * 0.0001 * ARCSEC_TO_RAD
        val deltaEpsRad = dEps * 0.0001 * ARCSEC_TO_RAD

        // Mean obliquity of ecliptic (IAU 2006, Hilton et al. 2006)
        val eps0Arcsec = 84381.406 -
            46.836769 * tTt -
            0.0001831 * t2 +
            0.00200340 * t3 -
            0.000000576 * t3 * tTt
        val meanEpsRad = eps0Arcsec * ARCSEC_TO_RAD

        return NutationAngles(
            deltaPsiRad = deltaPsiRad,
            deltaEpsRad = deltaEpsRad,
            meanObliquityRad = meanEpsRad,
            trueObliquityRad = meanEpsRad + deltaEpsRad
        )
    }

    /**
     * Greenwich Mean Sidereal Time (GMST) in radians [0, 2*PI) using IAU 2006
     * (Capitaine, Wallace, Chapront 2003).
     */
    fun greenwichMeanSiderealTimeRad(jdUtc: Double, tTt: Double): Double {
        val dU = jdUtc - 2451545.0
        // Earth Rotation Angle (ERA)
        val era = TWO_PI * ((0.7790572732640 + 1.00273781191135448 * dU) % 1.0)
        val t2 = tTt * tTt
        val t3 = t2 * tTt
        val t4 = t3 * tTt
        val t5 = t4 * tTt
        val precessionPolyArcsec = 0.014506 +
            4612.156534 * tTt +
            1.3915817 * t2 -
            0.00000044 * t3 -
            0.000029956 * t4 -
            0.0000000368 * t5
        return normalizeRadians0To2Pi(era + precessionPolyArcsec * ARCSEC_TO_RAD)
    }

    /**
     * Greenwich Apparent Sidereal Time (GAST) in radians [0, 2*PI).
     */
    fun greenwichApparentSiderealTimeRad(instant: Instant): Double {
        val jdUtc = julianDateUtc(instant)
        val jdTt = julianDateTt(jdUtc)
        val tTt = julianCenturiesFromJ2000(jdTt)
        val gmst = greenwichMeanSiderealTimeRad(jdUtc, tTt)
        val nut = computeNutation(tTt)
        // Equation of the equinoxes
        val eqEquinox = nut.deltaPsiRad * cos(nut.trueObliquityRad)
        return normalizeRadians0To2Pi(gmst + eqEquinox)
    }

    /**
     * Precession matrix from J2000.0 (ICRS) to Mean Equator and Equinox of Date
     * (Lieske / IAU 1976-2006 equatorial precession angles).
     */
    fun precessionMatrixJ2000ToDate(tTt: Double): Mat3 {
        val t2 = tTt * tTt
        val t3 = t2 * tTt
        val zeta = (2306.2181 * tTt + 0.30188 * t2 + 0.017998 * t3) * ARCSEC_TO_RAD
        val z = (2306.2181 * tTt + 1.09468 * t2 + 0.018203 * t3) * ARCSEC_TO_RAD
        val theta = (2004.3109 * tTt - 0.42665 * t2 - 0.041833 * t3) * ARCSEC_TO_RAD

        // R = Rz(-z) * Ry(theta) * Rz(-zeta)
        // Note: Mat3.rotZ(a) rotates coordinate axes by +a (or vector by -a),
        // so transforming a vector from J2000 to Date uses vector rotation:
        // Rz(-z - pi/2) etc., or explicitly:
        // Meeus Ch. 21:
        val cz = cos(z); val sz = sin(z)
        val czeta = cos(zeta); val szeta = sin(zeta)
        val ct = cos(theta); val st = sin(theta)

        return Mat3(
            doubleArrayOf(
                cz * ct * czeta - sz * szeta, -cz * ct * szeta - sz * czeta, -cz * st,
                sz * ct * czeta + cz * szeta, -sz * ct * szeta + cz * czeta, -sz * st,
                st * czeta, -st * szeta, ct
            )
        )
    }

    /**
     * Nutation matrix from Mean Equator/Equinox of Date to True Equator/Equinox of Date.
     */
    fun nutationMatrixMeanToTrue(nut: NutationAngles): Mat3 {
        // R = Rx(-eps_true) * Rz(-deltaPsi) * Rx(eps_mean) using coordinate rotation convention
        // Wait: Mat3.rotX(a) is coordinate-frame rotation by +a, so Rx(-a) rotates vector by -a?
        // Let's write explicitly for a vector:
        // x' = x - dPsi*cos(eps)*y - dPsi*sin(eps)*z (first order), exact orthogonal product:
        // Rx(-epsTrue) * Rz(-dPsi) * Rx(+eps0) in vector rotation:
        return Mat3.rotX(nut.trueObliquityRad) *
            Mat3.rotZ(nut.deltaPsiRad) *
            Mat3.rotX(-nut.meanObliquityRad)
    }

    /**
     * Combined J2000.0 ICRS -> True Equator and Equinox of Date matrix.
     */
    fun j2000ToTrueOfDateMatrix(instant: Instant): Mat3 {
        val jdUtc = julianDateUtc(instant)
        val tTt = julianCenturiesFromJ2000(julianDateTt(jdUtc))
        val prec = precessionMatrixJ2000ToDate(tTt)
        val nut = computeNutation(tTt)
        val nutMat = nutationMatrixMeanToTrue(nut)
        return nutMat * prec
    }

    /**
     * Propagate a catalog J2000 star vector by proper motion to observation instant.
     */
    fun propagateProperMotion(
        raJ2000Rad: Double,
        decJ2000Rad: Double,
        pmRaCosDecRadPerYr: Double,
        pmDecRadPerYr: Double,
        instant: Instant
    ): Vec3 {
        if (pmRaCosDecRadPerYr == 0.0 && pmDecRadPerYr == 0.0) {
            return Vec3.fromRaDec(raJ2000Rad, decJ2000Rad)
        }
        val jdTt = julianDateTt(julianDateUtc(instant))
        val dtYears = (jdTt - 2451545.0) / 365.25
        val dec = (decJ2000Rad + pmDecRadPerYr * dtYears).coerceIn(-Math.PI / 2.0 + 1e-9, Math.PI / 2.0 - 1e-9)
        val cosDec = cos(decJ2000Rad).coerceAtLeast(1e-6)
        val ra = raJ2000Rad + (pmRaCosDecRadPerYr / cosDec) * dtYears
        return Vec3.fromRaDec(ra, dec)
    }

    /**
     * Saemundsson refraction formula (true altitude -> apparent refraction offset R >= 0 in radians).
     * Apparent altitude = trueAltitude + R.
     */
    fun refractionFromTrueAltitudeRad(
        trueAltRad: Double,
        pressureHpa: Double = 1010.0,
        tempCelsius: Double = 10.0
    ): Double {
        val hDeg = Math.toDegrees(trueAltRad)
        if (hDeg < -2.0) return 0.0
        val hClamped = max(hDeg, -1.0)
        val rArcmin = 1.02 / tan(Math.toRadians(hClamped + 10.3 / (hClamped + 5.11)))
        val scale = (pressureHpa / 1010.0) * (283.0 / (273.0 + tempCelsius))
        return max(0.0, rArcmin * scale) * (Math.PI / (180.0 * 60.0))
    }

    /**
     * Bennett refraction formula (apparent altitude -> refraction offset R >= 0 in radians).
     * True altitude = apparentAltitude - R.
     */
    fun refractionFromApparentAltitudeRad(
        apparentAltRad: Double,
        pressureHpa: Double = 1010.0,
        tempCelsius: Double = 10.0
    ): Double {
        val hDeg = Math.toDegrees(apparentAltRad)
        if (hDeg < -1.0 || hDeg >= 89.95) return 0.0
        val rArcmin = 1.0 / tan(Math.toRadians(hDeg + 7.31 / (hDeg + 4.4)))
        val scale = (pressureHpa / 1010.0) * (283.0 / (273.0 + tempCelsius))
        return max(0.0, rArcmin * scale) * (Math.PI / (180.0 * 60.0))
    }

    /**
     * Apply atmospheric refraction to a true vacuum unit direction given local zenith unit vector.
     * Bends the light ray TOWARD the zenith (apparent altitude increases).
     */
    fun applyRefraction(trueDir: Vec3, zenithUnit: Vec3): Vec3 {
        val sinAlt = trueDir.dot(zenithUnit).coerceIn(-1.0, 1.0)
        val altTrue = asin(sinAlt)
        val r = refractionFromTrueAltitudeRad(altTrue)
        if (r < 1e-9 || abs(sinAlt) > 0.999999) return trueDir
        // Rotate trueDir toward zenithUnit by angle r in the plane spanned by (trueDir, zenithUnit)
        val horiz = (trueDir - zenithUnit * sinAlt).normalized()
        val altApp = altTrue + r
        return (horiz * cos(altApp) + zenithUnit * sin(altApp)).normalized()
    }

    /**
     * Remove atmospheric refraction from an apparent (observed) unit direction given local zenith.
     * Moves the ray AWAY from the zenith (true altitude is lower than apparent altitude).
     */
    fun removeRefraction(apparentDir: Vec3, zenithUnit: Vec3): Vec3 {
        val sinAlt = apparentDir.dot(zenithUnit).coerceIn(-1.0, 1.0)
        val altApp = asin(sinAlt)
        val r = refractionFromApparentAltitudeRad(altApp)
        if (r < 1e-9 || abs(sinAlt) > 0.999999) return apparentDir
        val horiz = (apparentDir - zenithUnit * sinAlt).normalized()
        val altTrue = altApp - r
        return (horiz * cos(altTrue) + zenithUnit * sin(altTrue)).normalized()
    }

    /**
     * Geographic coordinates from True-of-Date zenith unit vector and UTC instant.
     */
    data class GeoLocationResult(
        val latitudeDeg: Double,
        val longitudeDeg: Double,
        val zenithRaRad: Double,
        val zenithDecRad: Double,
        val gastRad: Double
    )

    fun zenithJ2000ToGeo(zenithJ2000: Vec3, instant: Instant): GeoLocationResult {
        val zNorm = zenithJ2000.normalized()
        val mPN = j2000ToTrueOfDateMatrix(instant)
        val zToD = (mPN * zNorm).normalized()

        val decRad = asin(zToD.z.coerceIn(-1.0, 1.0))
        val raRad = normalizeRadians0To2Pi(atan2(zToD.y, zToD.x))
        val gastRad = greenwichApparentSiderealTimeRad(instant)

        val latDeg = Math.toDegrees(decRad)
        val lonDeg = normalizeDegreesPlusMinus180(Math.toDegrees(raRad - gastRad))

        return GeoLocationResult(
            latitudeDeg = latDeg,
            longitudeDeg = lonDeg,
            zenithRaRad = raRad,
            zenithDecRad = decRad,
            gastRad = gastRad
        )
    }

    /**
     * Forward model (for synthetic test generation & calibration):
     * Given geographic lat/lon (deg) and UTC instant, returns the exact True zenith unit vector in J2000 ICRS.
     */
    fun geoToZenithJ2000(latitudeDeg: Double, longitudeDeg: Double, instant: Instant): Vec3 {
        val gastRad = greenwichApparentSiderealTimeRad(instant)
        val raToD = normalizeRadians0To2Pi(gastRad + Math.toRadians(longitudeDeg))
        val decToD = Math.toRadians(latitudeDeg)
        val zToD = Vec3.fromRaDec(raToD, decToD)
        val mPN = j2000ToTrueOfDateMatrix(instant)
        return (mPN.transpose() * zToD).normalized()
    }

    /**
     * Haversine great-circle distance on WGS-84 mean sphere (radius 6371.0088 km) in kilometers.
     */
    fun haversineKm(lat1Deg: Double, lon1Deg: Double, lat2Deg: Double, lon2Deg: Double): Double {
        val rEarthKm = 6371.0088
        val lat1 = Math.toRadians(lat1Deg)
        val lat2 = Math.toRadians(lat2Deg)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(lon2Deg - lon1Deg)
        val a = sin(dLat / 2.0).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2.0).pow(2)
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return rEarthKm * c
    }

    /**
     * Initial forward bearing (0 = North, 90 = East, 180 = South, 270 = West) from point 1 to point 2.
     */
    fun initialBearingDeg(lat1Deg: Double, lon1Deg: Double, lat2Deg: Double, lon2Deg: Double): Double {
        val lat1 = Math.toRadians(lat1Deg)
        val lat2 = Math.toRadians(lat2Deg)
        val dLon = Math.toRadians(lon2Deg - lon1Deg)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /**
     * Arabic 8-point compass direction label for a bearing in degrees [0, 360).
     */
    fun bearingToArabicCompass(bearingDeg: Double): String {
        val dirs = arrayOf(
            "الشمال",
            "الشمال الشرقي",
            "الشرق",
            "الجنوب الشرقي",
            "الجنوب",
            "الجنوب الغربي",
            "الغرب",
            "الشمال الغربي"
        )
        val idx = (((bearingDeg % 360.0) + 360.0) % 360.0 / 45.0).roundToInt() % 8
        return dirs[idx]
    }
}
