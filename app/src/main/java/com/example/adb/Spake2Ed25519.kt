package com.example.adb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin implementation of BoringSSL's `SPAKE2` over Ed25519 (`crypto/curve25519/spake25519.cc`),
 * used by Android 11+ Wireless Debugging (`_adb-tls-pairing._tcp.`).
 */
class Spake2Ed25519(
    private val role: Role,
    private val myName: ByteArray,
    private val theirName: ByteArray,
    private val random: SecureRandom = SecureRandom(),
) {
    enum class Role { ALICE, BOB }

    private var privateScalar: BigInteger? = null
    private var passwordScalar: BigInteger? = null
    private var passwordHash: ByteArray? = null
    private var myMessage: ByteArray? = null

    fun generateMessage(password: ByteArray): ByteArray {
        val pwHash = MessageDigest.getInstance("SHA-512").digest(password)
        val pwScalar = fromLittleEndian(pwHash).mod(L)

        // Generate 32-byte clamped ephemeral scalar (multiple of cofactor 8)
        val privBytes = ByteArray(32)
        random.nextBytes(privBytes)
        privBytes[0] = (privBytes[0].toInt() and 248).toByte()
        privBytes[31] = ((privBytes[31].toInt() and 63) or 64).toByte()
        val priv = fromLittleEndian(privBytes)

        val generatorMask = if (role == Role.ALICE) POINT_M else POINT_N
        val publicPoint = POINT_B.scalarMult(priv).add(generatorMask.scalarMult(pwScalar))
        val encoded = publicPoint.toBytes()

        privateScalar = priv
        passwordScalar = pwScalar
        passwordHash = pwHash
        myMessage = encoded
        return encoded.copyOf()
    }

    fun processMessage(theirMessage: ByteArray): ByteArray {
        require(theirMessage.size == 32) { "Expected 32-byte SPAKE2 message, got ${theirMessage.size}" }
        val priv = checkNotNull(privateScalar) { "Call generateMessage() before processMessage()" }
        val pwScalar = checkNotNull(passwordScalar)
        val pwHash = checkNotNull(passwordHash)
        val myMsg = checkNotNull(myMessage)

        val theirPoint = Ed25519Point.fromBytes(theirMessage)
            ?: throw AdbIoException("Invalid Ed25519 point received during SPAKE2 pairing")

        val peerMaskPoint = if (role == Role.ALICE) POINT_N else POINT_M
        val unblinded = theirPoint.add(peerMaskPoint.scalarMult(pwScalar).negate())
        val sharedPoint = unblinded.scalarMult(priv)
        val dhShared = sharedPoint.toBytes()

        // BoringSSL SPAKE2 transcript hash: SHA-512 over 8-byte LE length-prefixed components
        val digest = MessageDigest.getInstance("SHA-512")
        if (role == Role.ALICE) {
            updateLengthPrefixed(digest, myName)
            updateLengthPrefixed(digest, theirName)
            updateLengthPrefixed(digest, myMsg)
            updateLengthPrefixed(digest, theirMessage)
        } else {
            updateLengthPrefixed(digest, theirName)
            updateLengthPrefixed(digest, myName)
            updateLengthPrefixed(digest, theirMessage)
            updateLengthPrefixed(digest, myMsg)
        }
        updateLengthPrefixed(digest, dhShared)
        updateLengthPrefixed(digest, pwHash)
        return digest.digest()
    }

    private fun updateLengthPrefixed(digest: MessageDigest, data: ByteArray) {
        val lenBuf = ByteBuffer.allocate(8)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(data.size.toLong())
            .array()
        digest.update(lenBuf)
        digest.update(data)
    }

    internal data class Ed25519Point(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger,
    ) {
        fun negate(): Ed25519Point = Ed25519Point(
            x = modP(P.subtract(x)),
            y = y,
            z = z,
            t = modP(P.subtract(t)),
        )

        /**
         * Complete unified extended twisted Edwards addition (works for doubling and identity).
         */
        fun add(other: Ed25519Point): Ed25519Point {
            val a = modP((y.subtract(x)).multiply(other.y.subtract(other.x)))
            val b = modP((y.add(x)).multiply(other.y.add(other.x)))
            val c = modP(TWO_D.multiply(t).multiply(other.t))
            val d = modP(TWO.multiply(z).multiply(other.z))
            val e = modP(b.subtract(a))
            val f = modP(d.subtract(c))
            val g = modP(d.add(c))
            val h = modP(b.add(a))

            val x3 = modP(e.multiply(f))
            val y3 = modP(g.multiply(h))
            val t3 = modP(e.multiply(h))
            val z3 = modP(f.multiply(g))
            return Ed25519Point(x3, y3, z3, t3)
        }

        fun scalarMult(scalar: BigInteger): Ed25519Point {
            var acc = IDENTITY
            var addend = this
            val bits = scalar.bitLength()
            for (i in 0 until bits) {
                if (scalar.testBit(i)) {
                    acc = acc.add(addend)
                }
                addend = addend.add(addend)
            }
            return acc
        }

        fun toBytes(): ByteArray {
            val zInv = z.modInverse(P)
            val ax = modP(x.multiply(zInv))
            val ay = modP(y.multiply(zInv))

            val out = toLittleEndian32(ay)
            if (ax.testBit(0)) {
                out[31] = (out[31].toInt() or 0x80).toByte()
            }
            return out
        }

        companion object {
            val IDENTITY = Ed25519Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

            fun fromAffine(x: BigInteger, y: BigInteger): Ed25519Point {
                val nx = modP(x)
                val ny = modP(y)
                return Ed25519Point(nx, ny, BigInteger.ONE, modP(nx.multiply(ny)))
            }

            fun fromBytes(encoded: ByteArray): Ed25519Point? {
                if (encoded.size != 32) return null
                val copy = encoded.copyOf()
                val signBit = (copy[31].toInt() ushr 7) and 1
                copy[31] = (copy[31].toInt() and 0x7F).toByte()

                val y = fromLittleEndian(copy)
                if (y >= P) return null

                val y2 = modP(y.multiply(y))
                val u = modP(y2.subtract(BigInteger.ONE))
                val v = modP(D.multiply(y2).add(BigInteger.ONE))

                // RFC 8032 square root: x = u * v^3 * (u * v^7)^((p - 5) / 8) mod p
                val v3 = modP(v.multiply(v).multiply(v))
                val v7 = modP(v3.multiply(v3).multiply(v))
                val uv7 = modP(u.multiply(v7))
                var x = modP(u.multiply(v3).multiply(uv7.modPow(P_MINUS_5_DIV_8, P)))

                val vx2 = modP(v.multiply(x).multiply(x))
                if (vx2 != u) {
                    if (vx2 == modP(P.subtract(u))) {
                        x = modP(x.multiply(SQRT_M1))
                    } else {
                        return null
                    }
                }

                if (x == BigInteger.ZERO && signBit == 1) return null
                if ((if (x.testBit(0)) 1 else 0) != signBit) {
                    x = modP(P.subtract(x))
                }
                return fromAffine(x, y)
            }
        }
    }

    companion object {
        private val TWO = BigInteger.valueOf(2)
        internal val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
        internal val L: BigInteger = BigInteger.ONE.shiftLeft(252)
            .add(BigInteger("27742317777372353535851937790883648493"))

        private val P_MINUS_5_DIV_8: BigInteger = P.subtract(BigInteger.valueOf(5)).shiftRight(3)
        private val SQRT_M1: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
        private val D: BigInteger = modP(
            BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)),
        )
        private val TWO_D: BigInteger = modP(TWO.multiply(D))

        // Standard Ed25519 basepoint B
        internal val POINT_B: Ed25519Point by lazy {
            val y = modP(BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)))
            val encodedB = toLittleEndian32(y)
            // Basepoint B has even x (signBit = 0)
            checkNotNull(Ed25519Point.fromBytes(encodedB))
        }

        // Exact RFC 9382 / BoringSSL SPAKE2 edwards25519 generator points M and N
        internal const val HEX_M = "d048032c6ea0b6d697ddc2e86bda85a33adac920f1bf18e1b0c6d166a5cecdaf"
        internal const val HEX_N = "d3bfb518f44f3430f29d0c92af503865a1ed3281dc69b35dd868ba85f886c4ab"

        internal val POINT_M: Ed25519Point by lazy {
            checkNotNull(Ed25519Point.fromBytes(hexToBytes(HEX_M)))
        }
        internal val POINT_N: Ed25519Point by lazy {
            checkNotNull(Ed25519Point.fromBytes(hexToBytes(HEX_N)))
        }

        private fun modP(v: BigInteger): BigInteger {
            val r = v.mod(P)
            return if (r.signum() < 0) r.add(P) else r
        }

        private fun fromLittleEndian(bytes: ByteArray): BigInteger {
            return BigInteger(1, bytes.reversedArray())
        }

        private fun toLittleEndian32(value: BigInteger): ByteArray {
            val out = ByteArray(32)
            val be = value.toByteArray()
            val start = if (be.size > 1 && be[0] == 0.toByte()) 1 else 0
            val len = (be.size - start).coerceAtMost(32)
            for (i in 0 until len) {
                out[i] = be[be.size - 1 - i]
            }
            return out
        }

        internal fun hexToBytes(hex: String): ByteArray {
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return out
        }
    }
}
