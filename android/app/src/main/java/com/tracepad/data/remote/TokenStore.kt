package com.tracepad.data.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What this device keeps of the login. Never logged. */
@Serializable
data class StoredTokens(
    val refreshToken: String? = null,
    val accessToken: String? = null,
    /** Epoch milliseconds when [accessToken] lapses. */
    val accessExpiresAtMs: Long = 0,
    /** Shown in the account sheet. */
    val email: String? = null,
)

/** Encrypts and decrypts the stored tokens. */
interface TokenCipher {
    fun encrypt(plain: ByteArray): ByteArray

    fun decrypt(data: ByteArray): ByteArray
}

/**
 * AES-GCM with a key that lives in the Android Keystore and never leaves it. The 12-byte IV is written
 * before the ciphertext.
 */
class KeystoreTokenCipher(private val alias: String = "tracepad_tokens") : TokenCipher {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_BYTES))
        return cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/**
 * The login, in DataStore, encrypted with [cipher]. A value that can't be decrypted (the key is gone after a
 * reinstall or a restore) reads as no login, so the user is asked to log in again.
 */
class TokenStore(private val dataStore: DataStore<Preferences>, private val cipher: TokenCipher) {
    private val key = stringPreferencesKey("tokens")

    suspend fun read(): StoredTokens? {
        val stored = dataStore.data.first()[key] ?: return null
        return runCatching {
            val plain = cipher.decrypt(Base64.decode(stored, Base64.NO_WRAP))
            Json.decodeFromString(StoredTokens.serializer(), plain.decodeToString())
        }.getOrNull()
    }

    suspend fun write(tokens: StoredTokens) {
        val plain = Json.encodeToString(StoredTokens.serializer(), tokens).encodeToByteArray()
        val sealed = Base64.encodeToString(cipher.encrypt(plain), Base64.NO_WRAP)
        dataStore.edit { it[key] = sealed }
    }

    suspend fun clear() {
        dataStore.edit { it.remove(key) }
    }
}
