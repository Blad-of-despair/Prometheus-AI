package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AiModelOption
import com.example.data.model.CaptureQuality
import com.example.data.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.prometheusDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "prometheus_preferences"
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val CAPTURE_QUALITY = stringPreferencesKey("capture_quality")
        val AUTO_NARRATE = booleanPreferencesKey("auto_narrate")
        val NARRATE_INTERVAL = intPreferencesKey("narrate_interval_seconds")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val SPEAK_CHAT_REPLIES = booleanPreferencesKey("speak_chat_replies")
        val SELECTED_MODEL = stringPreferencesKey("selected_model")
        val ACTIVE_CUSTOM_PROVIDER_ID = stringPreferencesKey("active_custom_provider_id")
    }

    val preferencesFlow: Flow<UserPreferences> = context.applicationContext.prometheusDataStore.data.map { prefs ->
        UserPreferences(
            captureQuality = CaptureQuality.fromRaw(prefs[Keys.CAPTURE_QUALITY]),
            autoNarrateEnabled = prefs[Keys.AUTO_NARRATE] ?: true,
            narrateIntervalSeconds = (prefs[Keys.NARRATE_INTERVAL] ?: 8).coerceIn(5, 20),
            ttsSpeechRate = (prefs[Keys.TTS_SPEECH_RATE] ?: 1.05f).coerceIn(0.75f, 1.5f),
            speakRepliesInChat = prefs[Keys.SPEAK_CHAT_REPLIES] ?: false,
            selectedModel = AiModelOption.fromRaw(prefs[Keys.SELECTED_MODEL]),
            activeCustomProviderId = prefs[Keys.ACTIVE_CUSTOM_PROVIDER_ID]?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun setCaptureQuality(quality: CaptureQuality) {
        context.applicationContext.prometheusDataStore.edit { it[Keys.CAPTURE_QUALITY] = quality.name }
    }

    suspend fun setAutoNarrateEnabled(enabled: Boolean) {
        context.applicationContext.prometheusDataStore.edit { it[Keys.AUTO_NARRATE] = enabled }
    }

    suspend fun setNarrateIntervalSeconds(seconds: Int) {
        context.applicationContext.prometheusDataStore.edit {
            it[Keys.NARRATE_INTERVAL] = seconds.coerceIn(5, 20)
        }
    }

    suspend fun setTtsSpeechRate(rate: Float) {
        context.applicationContext.prometheusDataStore.edit {
            it[Keys.TTS_SPEECH_RATE] = rate.coerceIn(0.75f, 1.5f)
        }
    }

    suspend fun setSpeakRepliesInChat(enabled: Boolean) {
        context.applicationContext.prometheusDataStore.edit { it[Keys.SPEAK_CHAT_REPLIES] = enabled }
    }

    suspend fun setSelectedModel(model: AiModelOption) {
        context.applicationContext.prometheusDataStore.edit {
            it[Keys.SELECTED_MODEL] = model.name
            it.remove(Keys.ACTIVE_CUSTOM_PROVIDER_ID)
        }
    }

    suspend fun setActiveCustomProviderId(providerId: String?) {
        context.applicationContext.prometheusDataStore.edit {
            if (providerId.isNullOrBlank()) {
                it.remove(Keys.ACTIVE_CUSTOM_PROVIDER_ID)
            } else {
                it[Keys.ACTIVE_CUSTOM_PROVIDER_ID] = providerId
            }
        }
    }
}
