package com.example.data.repository

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.CustomLlmProvider
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.customProvidersDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "prometheus_custom_providers"
)

/**
 * Local-only encrypted repository for user-configured private LLM endpoints.
 * API keys are encrypted at rest with a device-bound Android Keystore AES-256-GCM key
 * and are never synced to cloud Firestore or written to logs.
 */
class CustomProviderStore(private val context: Context) {

    private object Keys {
        val PROVIDERS_JSON = stringPreferencesKey("providers_json_v1")
    }

    val providersFlow: Flow<List<CustomLlmProvider>> =
        context.applicationContext.customProvidersDataStore.data.map { prefs ->
            decodeProviders(prefs[Keys.PROVIDERS_JSON])
        }

    suspend fun upsertProvider(provider: CustomLlmProvider) {
        context.applicationContext.customProvidersDataStore.edit { prefs ->
            val current = decodeProviders(prefs[Keys.PROVIDERS_JSON]).toMutableList()
            val index = current.indexOfFirst { it.id == provider.id }
            if (index >= 0) {
                current[index] = provider
            } else {
                current.add(provider)
            }
            prefs[Keys.PROVIDERS_JSON] = encodeProviders(current)
        }
    }

    suspend fun deleteProvider(providerId: String) {
        context.applicationContext.customProvidersDataStore.edit { prefs ->
            val updated = decodeProviders(prefs[Keys.PROVIDERS_JSON])
                .filterNot { it.id == providerId }
            prefs[Keys.PROVIDERS_JSON] = encodeProviders(updated)
        }
    }

    private fun encodeProviders(list: List<CustomLlmProvider>): String {
        val array = JSONArray()
        for (item in list) {
            val obj = JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("baseUrl", item.baseUrl)
                put("modelId", item.modelId)
                put("supportsVision", item.supportsVision)
                if (item.apiKey.isNotBlank()) {
                    put("encApiKey", encryptSecret(item.apiKey))
                } else {
                    put("encApiKey", "")
                }
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeProviders(raw: String?): List<CustomLlmProvider> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
                    val baseUrl = obj.optString("baseUrl").takeIf { it.isNotBlank() } ?: continue
                    val modelId = obj.optString("modelId").takeIf { it.isNotBlank() } ?: continue
                    val encKey = obj.optString("encApiKey", "")
                    val decryptedKey = if (encKey.isNotBlank()) decryptSecret(encKey) else ""
                    add(
                        CustomLlmProvider(
                            id = id,
                            name = name,
                            baseUrl = baseUrl,
                            modelId = modelId,
                            apiKey = decryptedKey,
                            supportsVision = obj.optBoolean("supportsVision", true)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse custom providers list", e)
            emptyList()
        }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptSecret(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptSecret(encoded: String): String {
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 14) return ""
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen < 12 || combined.size <= 1 + ivLen) return ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to decrypt stored API key; user may need to re-enter it.")
            ""
        }
    }

    companion object {
        private const val TAG = "CustomProviderStore"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "prometheus_custom_llm_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
