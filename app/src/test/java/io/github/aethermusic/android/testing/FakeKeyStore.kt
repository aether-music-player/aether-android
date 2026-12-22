package io.github.aethermusic.android.testing

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Stands in for the Android Keystore, which only exists on a device. The encryption itself is real. */
object FakeKeyStore {
    private const val NAME = "AndroidKeyStore"
    private var key: SecretKey? = null

    fun install() {
        forgetKeys()
        if (Security.getProvider(NAME) == null) Security.addProvider(FakeProvider())
    }

    /** What a restored backup or a reset keystore looks like to the app. */
    fun forgetKeys() {
        key = null
    }

    private class FakeProvider : Provider(NAME, 1.0, "test") {
        init {
            putService(service("KeyStore", NAME) { Store() })
            putService(service("KeyGenerator", "AES") { Generator() })
        }

        private fun service(type: String, algorithm: String, create: () -> Any) =
            object : Service(this, type, algorithm, "fake", null, null) {
                override fun newInstance(constructorParameter: Any?): Any = create()
            }
    }

    private class Generator : KeyGeneratorSpi() {
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
        override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
        override fun engineGenerateKey(): SecretKey =
            SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also { key = it }
    }

    private class Store : KeyStoreSpi() {
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = key
        override fun engineContainsAlias(alias: String?) = key != null
        override fun engineIsKeyEntry(alias: String?) = key != null
        override fun engineSize() = if (key == null) 0 else 1
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineDeleteEntry(alias: String?) = forgetKeys()
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
    }
}
