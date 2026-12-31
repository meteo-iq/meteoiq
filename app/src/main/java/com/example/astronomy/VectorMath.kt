package com.example.astronomy

import kotlin.math.*

/**
 * Immutable 3D vector and 3x3 matrix algebra for spherical astronomy and attitude estimation.
 */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)

    fun dot(o: Vec3): Double = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )

    fun normSq(): Double = x * x + y * y + z * z
    fun norm(): Double = sqrt(normSq())

    fun normalized(): Vec3 {
        val n = norm()
        require(n > 1e-12) { "Cannot normalize zero-length vector" }
        return Vec3(x / n, y / n, z / n)
    }

    fun angleTo(o: Vec3): Double {
        val d = (dot(o) / (norm() * o.norm())).coerceIn(-1.0, 1.0)
        return acos(d)
    }

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
        val UNIT_X = Vec3(1.0, 0.0, 0.0)
        val UNIT_Y = Vec3(0.0, 1.0, 0.0)
        val UNIT_Z = Vec3(0.0, 0.0, 1.0)

        fun fromRaDec(raRad: Double, decRad: Double): Vec3 {
            val cosDec = cos(decRad)
            return Vec3(
                x = cosDec * cos(raRad),
                y = cosDec * sin(raRad),
                z = sin(decRad)
            )
        }
    }
}

/**
 * Row-major 3x3 matrix.
 */
class Mat3(val m: DoubleArray) {
    init {
        require(m.size == 9) { "Mat3 requires 9 elements" }
    }

    operator fun times(v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z
    )

    operator fun times(o: Mat3): Mat3 {
        val out = DoubleArray(9)
        for (r in 0..2) {
            val r3 = r * 3
            for (c in 0..2) {
                out[r3 + c] =
                    m[r3] * o.m[c] +
                    m[r3 + 1] * o.m[3 + c] +
                    m[r3 + 2] * o.m[6 + c]
            }
        }
        return Mat3(out)
    }

    fun transpose(): Mat3 = Mat3(
        doubleArrayOf(
            m[0], m[3], m[6],
            m[1], m[4], m[7],
            m[2], m[5], m[8]
        )
    )

    fun determinant(): Double {
        return m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])
    }

    companion object {
        val IDENTITY = Mat3(
            doubleArrayOf(
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0
            )
        )

        fun rotX(angleRad: Double): Mat3 {
            val c = cos(angleRad)
            val s = sin(angleRad)
            return Mat3(
                doubleArrayOf(
                    1.0, 0.0, 0.0,
                    0.0, c, s,
                    0.0, -s, c
                )
            )
        }

        fun rotY(angleRad: Double): Mat3 {
            val c = cos(angleRad)
            val s = sin(angleRad)
            return Mat3(
                doubleArrayOf(
                    c, 0.0, -s,
                    0.0, 1.0, 0.0,
                    s, 0.0, c
                )
            )
        }

        fun rotZ(angleRad: Double): Mat3 {
            val c = cos(angleRad)
            val s = sin(angleRad)
            return Mat3(
                doubleArrayOf(
                    c, s, 0.0,
                    -s, c, 0.0,
                    0.0, 0.0, 1.0
                )
            )
        }

        fun fromColumns(c0: Vec3, c1: Vec3, c2: Vec3): Mat3 = Mat3(
            doubleArrayOf(
                c0.x, c1.x, c2.x,
                c0.y, c1.y, c2.y,
                c0.z, c1.z, c2.z
            )
        )

        /**
         * Solves Wahba's problem: finds proper rotation R in SO(3) minimizing sum w_i || b_i - R * a_i ||^2
         * using Horn's quaternion method (exact closed-form 4x4 symmetric eigensolver via Jacobi).
         */
        fun wahbaRotation(
            sourceA: List<Vec3>,
            targetB: List<Vec3>,
            weights: DoubleArray? = null
        ): Mat3 {
            require(sourceA.size == targetB.size && sourceA.size >= 2) {
                "Wahba requires at least 2 paired vectors"
            }
            // Cross-covariance matrix B = sum w_i * b_i * a_i^T
            var sxx = 0.0; var sxy = 0.0; var sxz = 0.0
            var syx = 0.0; var syy = 0.0; var syz = 0.0
            var szx = 0.0; var szy = 0.0; var szz = 0.0
            for (i in sourceA.indices) {
                val w = weights?.get(i) ?: 1.0
                val a = sourceA[i]
                val b = targetB[i]
                sxx += w * a.x * b.x; sxy += w * a.x * b.y; sxz += w * a.x * b.z
                syx += w * a.y * b.x; syy += w * a.y * b.y; syz += w * a.y * b.z
                szx += w * a.z * b.x; szy += w * a.z * b.y; szz += w * a.z * b.z
            }

            // Davenport K-matrix / Horn N-matrix (4x4 symmetric)
            val k = Array(4) { DoubleArray(4) }
            k[0][0] = sxx + syy + szz
            k[0][1] = syz - szy
            k[0][2] = szx - sxz
            k[0][3] = sxy - syx

            k[1][0] = k[0][1]
            k[1][1] = sxx - syy - szz
            k[1][2] = sxy + syx
            k[1][3] = szx + sxz

            k[2][0] = k[0][2]
            k[2][1] = k[1][2]
            k[2][2] = -sxx + syy - szz
            k[2][3] = syz + szy

            k[3][0] = k[0][3]
            k[3][1] = k[1][3]
            k[3][2] = k[2][3]
            k[3][3] = -sxx - syy + szz

            val q = maxEigenVector4x4Jacobi(k)
            val qw = q[0]; val qx = q[1]; val qy = q[2]; val qz = q[3]

            return Mat3(
                doubleArrayOf(
                    qw * qw + qx * qx - qy * qy - qz * qz,
                    2.0 * (qx * qy - qw * qz),
                    2.0 * (qx * qz + qw * qy),
                    2.0 * (qy * qx + qw * qz),
                    qw * qw - qx * qx + qy * qy - qz * qz,
                    2.0 * (qy * qz - qw * qx),
                    2.0 * (qz * qx - qw * qy),
                    2.0 * (qz * qy + qw * qx),
                    qw * qw - qx * qx - qy * qy + qz * qz
                )
            )
        }

        private fun maxEigenVector4x4Jacobi(aIn: Array<DoubleArray>): DoubleArray {
            val a = Array(4) { r -> aIn[r].clone() }
            val v = Array(4) { r -> DoubleArray(4) { c -> if (r == c) 1.0 else 0.0 } }
            for (iter in 0 until 40) {
                var p = 0
                var q = 1
                var maxOff = 0.0
                for (i in 0 until 4) {
                    for (j in i + 1 until 4) {
                        val absVal = abs(a[i][j])
                        if (absVal > maxOff) {
                            maxOff = absVal
                            p = i
                            q = j
                        }
                    }
                }
                if (maxOff < 1e-14) break
                val app = a[p][p]
                val aqq = a[q][q]
                val apq = a[p][q]
                val tau = (aqq - app) / (2.0 * apq)
                val t = if (tau >= 0.0) {
                    1.0 / (tau + sqrt(1.0 + tau * tau))
                } else {
                    -1.0 / (-tau + sqrt(1.0 + tau * tau))
                }
                val c = 1.0 / sqrt(1.0 + t * t)
                val s = t * c

                a[p][p] = app - t * apq
                a[q][q] = aqq + t * apq
                a[p][q] = 0.0
                a[q][p] = 0.0
                for (r in 0 until 4) {
                    if (r != p && r != q) {
                        val arp = a[r][p]
                        val arq = a[r][q]
                        a[r][p] = c * arp - s * arq
                        a[p][r] = a[r][p]
                        a[r][q] = s * arp + c * arq
                        a[q][r] = a[r][q]
                    }
                }
                for (r in 0 until 4) {
                    val vrp = v[r][p]
                    val vrq = v[r][q]
                    v[r][p] = c * vrp - s * vrq
                    v[r][q] = s * vrp + c * vrq
                }
            }
            var bestCol = 0
            var bestVal = a[0][0]
            for (c in 1 until 4) {
                if (a[c][c] > bestVal) {
                    bestVal = a[c][c]
                    bestCol = c
                }
            }
            val qOut = doubleArrayOf(v[0][bestCol], v[1][bestCol], v[2][bestCol], v[3][bestCol])
            val norm = sqrt(qOut[0] * qOut[0] + qOut[1] * qOut[1] + qOut[2] * qOut[2] + qOut[3] * qOut[3])
            for (i in 0..3) qOut[i] /= norm
            return qOut
        }
    }
}
