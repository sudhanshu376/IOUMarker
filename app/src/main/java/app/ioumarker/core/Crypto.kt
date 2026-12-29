package app.ioumarker.core

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Holds a private key. On a phone the key stays inside Android Keystore. */
interface Signer {
    val publicKey: Bytes
    fun sign(data: ByteArray): ByteArray
}

class SoftwareSigner(private val pair: KeyPair = Crypto.newKeyPair()) : Signer {
    override val publicKey = Crypto.compress(pair.public as ECPublicKey)
    override fun sign(data: ByteArray) = Crypto.sign(pair.private, data)
}

/** ECDSA and ECDH on P-256, using only what the platform ships with. */
object Crypto {
    const val KEY_SIZE = 33
    private val random = SecureRandom()

    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

    fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }

    fun privateKey(encoded: ByteArray): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(encoded))

    fun sign(key: PrivateKey, data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run { initSign(key); update(data); sign() }

    fun verify(key: Bytes, data: ByteArray, signature: ByteArray): Boolean = try {
        Signature.getInstance("SHA256withECDSA").run { initVerify(decompress(key)); update(data); verify(signature) }
    } catch (e: GeneralSecurityException) {
        false
    } catch (e: BadData) {
        false
    }

    /** 33 bytes instead of 65, which keeps the QR codes small. */
    fun compress(key: ECPublicKey): Bytes {
        val x = key.w.affineX.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        val out = ByteArray(KEY_SIZE)
        out[0] = if (key.w.affineY.testBit(0)) 3 else 2
        x.copyInto(out, KEY_SIZE - x.size)
        return Bytes(out)
    }

    private fun decompress(key: Bytes): ECPublicKey {
        val p = (curve.curve.field as ECFieldFp).p
        val x = BigInteger(1, key.raw.copyOfRange(1, key.raw.size))
        if (key.raw.size != KEY_SIZE || key.raw[0] !in 2..3 || x >= p) throw BadData("This code has an invalid key.")
        val ySquared = x.pow(3).add(curve.curve.a.multiply(x)).add(curve.curve.b).mod(p)
        var y = ySquared.modPow(p.add(BigInteger.ONE).shiftRight(2), p)
        if (y.multiply(y).mod(p) != ySquared) throw BadData("This code has an invalid key.")
        if (y.testBit(0) != (key.raw[0].toInt() == 3)) y = p.subtract(y)
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve)) as ECPublicKey
    }

    fun sharedSecret(mine: PrivateKey, theirs: Bytes): ByteArray =
        KeyAgreement.getInstance("ECDH").run { init(mine); doPhase(decompress(theirs), true); generateSecret() }

    fun encrypt(key: ByteArray, plain: ByteArray, context: ByteArray): ByteArray {
        val iv = randomBytes(12)
        return iv + aes(Cipher.ENCRYPT_MODE, key, iv, context).doFinal(plain)
    }

    fun decrypt(key: ByteArray, data: ByteArray, context: ByteArray): ByteArray = try {
        aes(Cipher.DECRYPT_MODE, key, data.copyOf(12), context).doFinal(data, 12, data.size - 12)
    } catch (e: Exception) {
        throw BadData("This ledger is damaged or from an earlier try. Let your old phone scan this phone's code again, then send it again.")
    }

    private fun aes(mode: Int, key: ByteArray, iv: ByteArray, context: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(context)
        }
}
