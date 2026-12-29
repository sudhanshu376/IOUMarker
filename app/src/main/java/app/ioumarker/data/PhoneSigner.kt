package app.ioumarker.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.ioumarker.core.Crypto
import app.ioumarker.core.Signer
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/**
 * This phone's identity key, created inside Android Keystore. It can sign but can't be read out.
 *
 * The key is not tied to the screen lock, because Android would destroy it if the owner ever
 * turned the lock off. The app asks for the fingerprint or PIN itself instead.
 */
class PhoneSigner : Signer {
    private val store = KeyStore.getInstance(PROVIDER).apply { load(null) }

    init {
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build(),
                )
                generateKeyPair()
            }
        }
    }

    override val publicKey = Crypto.compress(store.getCertificate(ALIAS).publicKey as ECPublicKey)
    override fun sign(data: ByteArray) = Crypto.sign(store.getKey(ALIAS, null) as PrivateKey, data)

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "identity"
    }
}
