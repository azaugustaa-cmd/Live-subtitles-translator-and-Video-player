package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.example.core.TranslationEngine
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "ApiKeyStore"
private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "subglass_api_keys"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val IV_BYTES = 12

/**
 * Keeps the user's own API keys, encrypted with a key that can't leave this phone's keystore.
 * The file is also excluded from backups.
 */
class ApiKeyStore(
    context: Context,
    private val encryptionKey: () -> SecretKey = ::keystoreKey,
) {
    // Keep this file name in step with backup_rules.xml and data_extraction_rules.xml.
    private val prefs = context.getSharedPreferences("api_keys", Context.MODE_PRIVATE)
    private val decrypted = ConcurrentHashMap<TranslationEngine, String>()

    private val _saved = MutableStateFlow(
        TranslationEngine.entries.filter { prefs.contains(it.id) }.toSet()
    )

    /** Engines that have a key. */
    val saved: StateFlow<Set<TranslationEngine>> = _saved.asStateFlow()

    fun get(engine: TranslationEngine): String? {
        decrypted[engine]?.let { return it }
        val stored = prefs.getString(engine.id, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
                .also { decrypted[engine] = it }
        } catch (e: Exception) {
            Log.w(TAG, "Stored ${engine.id} key can't be read any more; it has to be entered again", e)
            remove(engine)
            null
        }
    }

    fun save(engine: TranslationEngine, key: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val bytes = cipher.iv + cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(engine.id, Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
        decrypted[engine] = key
        _saved.update { it + engine }
    }

    fun remove(engine: TranslationEngine) {
        prefs.edit().remove(engine.id).apply()
        decrypted.remove(engine)
        _saved.update { it - engine }
    }

    companion object {
        @Volatile
        private var instance: ApiKeyStore? = null

        /** Shared, so the overlay sees key changes made in the app. */
        fun shared(context: Context): ApiKeyStore = instance ?: synchronized(this) {
            instance ?: ApiKeyStore(context.applicationContext).also { instance = it }
        }
    }
}

private fun keystoreKey(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
    )
    return generator.generateKey()
}
