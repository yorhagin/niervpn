package moe.matsuri.nb4a.proxy.host

import android.util.Base64
import java.math.BigInteger
import java.security.SecureRandom

/**
 * Pure-Kotlin RFC 7748 X25519 key generation and public-key derivation for WireGuard.
 */
object Curve25519 {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val P_MINUS_2: BigInteger = P.subtract(BigInteger.valueOf(2))
    private val A24: BigInteger = BigInteger.valueOf(121665)
    private val BASEPOINT_U: BigInteger = BigInteger.valueOf(9)

    fun generatePrivateKey(): String {
        val key = ByteArray(32)
        SecureRandom().nextBytes(key)
        clampScalar(key)
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    fun publicKeyFromPrivateKey(privateKeyBase64: String): String? {
        val decoded = runCatching {
            Base64.decode(privateKeyBase64.trim(), Base64.DEFAULT)
        }.getOrNull() ?: return null
        if (decoded.size != 32) return null

        val clamped = decoded.copyOf()
        clampScalar(clamped)
        val scalar = decodeLittleEndian(clamped)
        val publicU = scalarMult(scalar, BASEPOINT_U)
        val encoded = encodeLittleEndian(publicU)
        return Base64.encodeToString(encoded, Base64.NO_WRAP)
    }

    fun generateKeyPair(): Pair<String, String> {
        val priv = generatePrivateKey()
        val pub = publicKeyFromPrivateKey(priv) ?: ""
        return priv to pub
    }

    private fun clampScalar(k: ByteArray) {
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = ((k[31].toInt() and 127) or 64).toByte()
    }

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size)
        for (i in bytes.indices) {
            reversed[i] = bytes[bytes.size - 1 - i]
        }
        return BigInteger(1, reversed)
    }

    private fun encodeLittleEndian(value: BigInteger): ByteArray {
        val normalized = value.mod(P)
        val bigEndian = normalized.toByteArray()
        val out = ByteArray(32)
        for (i in 0 until 32) {
            val srcIdx = bigEndian.size - 1 - i
            out[i] = if (srcIdx >= 0) bigEndian[srcIdx] else 0
        }
        return out
    }

    private fun scalarMult(k: BigInteger, u: BigInteger): BigInteger {
        val x1 = u.mod(P)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kT = if (k.testBit(t)) 1 else 0
            swap = swap xor kT
            if (swap != 0) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kT

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)

            val sum = da.add(cb).mod(P)
            val diff = da.subtract(cb).mod(P)
            x3 = sum.multiply(sum).mod(P)
            z3 = x1.multiply(diff.multiply(diff).mod(P)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e).mod(P)).mod(P)).mod(P)
        }

        if (swap != 0) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }

        return x2.multiply(z2.modPow(P_MINUS_2, P)).mod(P)
    }
}
