package com.example.core.entitlement

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Pure-Kotlin RFC 8032 Ed25519 signature verifier.
 *
 * Runs completely offline with zero external dependencies and full compatibility across
 * Android API 24+ (including devices below API 33 where JCA lacks Ed25519) as well as JVM tests.
 * Only verifies signatures against a 32-byte Ed25519 public key; contains zero private key material.
 */
object Ed25519Verifier {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19L))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val P_MINUS_2: BigInteger = P.subtract(BigInteger.valueOf(2L))
    private val P_PLUS_3_DIV_8: BigInteger = P.add(BigInteger.valueOf(3L)).shiftRight(3)
    private val TWO: BigInteger = BigInteger.valueOf(2L)

    // d = -121665 * inverse(121666) mod p
    private val D: BigInteger = BigInteger.valueOf(-121665L)
        .multiply(BigInteger.valueOf(121666L).modInverse(P))
        .mod(P)
    private val TWO_D: BigInteger = D.multiply(TWO).mod(P)

    // I = sqrt(-1) = 2^((p - 1) / 4) mod p
    private val I: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    // Standard RFC 8032 base point B (y = 4/5 mod p, positive x)
    private val B: ExtPoint by lazy {
        val yB = BigInteger.valueOf(4L).multiply(BigInteger.valueOf(5L).modInverse(P)).mod(P)
        val encodedY = toLittleEndian32(yB)
        // Compute x_B with even parity (x_0 = 0)
        val ySq = yB.multiply(yB).mod(P)
        val u = ySq.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(ySq).add(BigInteger.ONE).mod(P)
        val uv = u.multiply(v.modInverse(P)).mod(P)
        var xB = uv.modPow(P_PLUS_3_DIV_8, P)
        if (xB.multiply(xB).mod(P) != uv) {
            xB = xB.multiply(I).mod(P)
        }
        if (xB.testBit(0)) {
            xB = P.subtract(xB)
        }
        check(encodedY.size == 32)
        ExtPoint(
            x = xB,
            y = yB,
            z = BigInteger.ONE,
            t = xB.multiply(yB).mod(P),
        )
    }

    private val NEUTRAL = ExtPoint(
        x = BigInteger.ZERO,
        y = BigInteger.ONE,
        z = BigInteger.ONE,
        t = BigInteger.ZERO,
    )

    private data class ExtPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger,
    )

    fun verify(
        message: ByteArray,
        signature: ByteArray,
        publicKey: ByteArray,
    ): Boolean {
        if (signature.size != 64 || publicKey.size != 32) return false

        val aPoint = decodePoint(publicKey) ?: return false
        val rBytes = signature.copyOfRange(0, 32)
        val sBytes = signature.copyOfRange(32, 64)

        val rPoint = decodePoint(rBytes) ?: return false
        val sScalar = fromLittleEndianUnsigned(sBytes)
        // RFC 8032 Section 5.1.7 requires 0 <= S < L to reject malleable signatures
        if (sScalar >= L) return false

        val digest = MessageDigest.getInstance("SHA-512").apply {
            update(rBytes)
            update(publicKey)
            update(message)
        }.digest()
        val kScalar = fromLittleEndianUnsigned(digest).mod(L)

        // Check [8][S]B == [8](R + [k]A)
        val lhs = mulBy8(scalarMult(B, sScalar))
        val rhs = mulBy8(pointAdd(rPoint, scalarMult(aPoint, kScalar)))
        return pointsEqual(lhs, rhs)
    }

    private fun mulBy8(point: ExtPoint): ExtPoint {
        val p2 = pointDouble(point)
        val p4 = pointDouble(p2)
        return pointDouble(p4)
    }

    private fun decodePoint(encoded: ByteArray): ExtPoint? {
        if (encoded.size != 32) return null
        val x0 = (encoded[31].toInt() ushr 7) and 1
        val copy = encoded.copyOf()
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = fromLittleEndianUnsigned(copy)
        if (y >= P) return null

        val ySq = y.multiply(y).mod(P)
        val u = ySq.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(ySq).add(BigInteger.ONE).mod(P)
        val vInv = if (v == BigInteger.ZERO) return null else v.modPow(P_MINUS_2, P)
        val xSq = u.multiply(vInv).mod(P)

        var x = xSq.modPow(P_PLUS_3_DIV_8, P)
        if (x.multiply(x).mod(P) != xSq) {
            x = x.multiply(I).mod(P)
            if (x.multiply(x).mod(P) != xSq) return null
        }
        if (x == BigInteger.ZERO && x0 == 1) return null
        val parity = if (x.testBit(0)) 1 else 0
        if (parity != x0) {
            x = P.subtract(x)
        }
        return ExtPoint(
            x = x,
            y = y,
            z = BigInteger.ONE,
            t = x.multiply(y).mod(P),
        )
    }

    private fun pointAdd(p: ExtPoint, q: ExtPoint): ExtPoint {
        val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P)
        val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P)
        val c = TWO_D.multiply(p.t).multiply(q.t).mod(P)
        val d = TWO.multiply(p.z).multiply(q.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }

    private fun pointDouble(p: ExtPoint): ExtPoint = pointAdd(p, p)

    private fun scalarMult(point: ExtPoint, scalar: BigInteger): ExtPoint {
        var r = NEUTRAL
        var addend = point
        val bitLen = scalar.bitLength()
        for (i in 0 until bitLen) {
            if (scalar.testBit(i)) {
                r = pointAdd(r, addend)
            }
            addend = pointDouble(addend)
        }
        return r
    }

    private fun pointsEqual(p: ExtPoint, q: ExtPoint): Boolean {
        val lhsX = p.x.multiply(q.z).mod(P)
        val rhsX = q.x.multiply(p.z).mod(P)
        if (lhsX != rhsX) return false
        val lhsY = p.y.multiply(q.z).mod(P)
        val rhsY = q.y.multiply(p.z).mod(P)
        return lhsY == rhsY
    }

    private fun fromLittleEndianUnsigned(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size)
        for (i in bytes.indices) {
            reversed[i] = bytes[bytes.size - 1 - i]
        }
        return BigInteger(1, reversed)
    }

    private fun toLittleEndian32(value: BigInteger): ByteArray {
        val be = value.toByteArray()
        val out = ByteArray(32)
        var outIdx = 0
        for (i in be.indices.reversed()) {
            if (outIdx < 32) {
                out[outIdx++] = be[i]
            }
        }
        return out
    }
}
