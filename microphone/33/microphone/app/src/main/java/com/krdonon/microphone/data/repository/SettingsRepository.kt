package com.krdonon.microphone.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.krdonon.microphone.data.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {

    private object PreferencesKeys {
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val STEREO_RECORDING = booleanPreferencesKey("stereo_recording")
        val BLOCK_CALLS = booleanPreferencesKey("block_calls")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val STORAGE_LOCATION = stringPreferencesKey("storage_location")
        val MICROPHONE_POSITION = stringPreferencesKey("microphone_position")
        val MIC_INPUT_SELECTION = stringPreferencesKey("mic_input_selection")
        val AUDIO_FORMAT = stringPreferencesKey("audio_format")
        val WAV_SAMPLE_RATE = stringPreferencesKey("wav_sample_rate")
        val WAV_BIT_DEPTH = stringPreferencesKey("wav_bit_depth")
        val USE_BLUETOOTH_MIC = booleanPreferencesKey("use_bluetooth_mic")
        val AUTO_CLEAN_CACHE_ON_IDLE = booleanPreferencesKey("auto_clean_cache_on_idle")
        val AUTO_SAVE_ON_LOW_BATTERY = booleanPreferencesKey("auto_save_on_low_battery")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { preferences ->
        val formatName = preferences[PreferencesKeys.AUDIO_FORMAT] ?: AudioFormat.M4A.name
        val resolvedFormat = AudioFormat.entries.firstOrNull { it.name == formatName } ?: AudioFormat.M4A
        val qualityName = preferences[PreferencesKeys.AUDIO_QUALITY] ?: AudioQuality.MEDIUM.name
        val resolvedQuality = AudioQuality.entries.firstOrNull { it.name == qualityName } ?: AudioQuality.MEDIUM
        val storageName = preferences[PreferencesKeys.STORAGE_LOCATION] ?: StorageLocation.INTERNAL.name
        val resolvedStorage = StorageLocation.entries.firstOrNull { it.name == storageName } ?: StorageLocation.INTERNAL
        val micPosName = preferences[PreferencesKeys.MICROPHONE_POSITION] ?: MicrophonePosition.BOTTOM.name
        val resolvedMicPos = MicrophonePosition.entries.firstOrNull { it.name == micPosName } ?: MicrophonePosition.BOTTOM
        val useBt = preferences[PreferencesKeys.USE_BLUETOOTH_MIC] ?: false

        val explicitSelectionName = preferences[PreferencesKeys.MIC_INPUT_SELECTION]
        val resolvedInputSelection = if (explicitSelectionName != null) {
            MicInputSelection.entries.firstOrNull { it.name == explicitSelectionName } ?: MicInputSelection.AUTO
        } else {
            if (useBt) MicInputSelection.BLUETOOTH else MicInputSelection.AUTO
        }

        val wavRateName = preferences[PreferencesKeys.WAV_SAMPLE_RATE] ?: WavSampleRate.HZ_48000.name
        val resolvedWavRate = WavSampleRate.entries.firstOrNull { it.name == wavRateName } ?: WavSampleRate.HZ_48000
        val wavBitDepthName = preferences[PreferencesKeys.WAV_BIT_DEPTH] ?: WavBitDepth.PCM_16.name
        val resolvedWavBitDepth = WavBitDepth.entries.firstOrNull { it.name == wavBitDepthName } ?: WavBitDepth.PCM_16

        AppSettings(
            audioQuality = resolvedQuality,
            stereoRecording = preferences[PreferencesKeys.STEREO_RECORDING] ?: false,
            blockCallsWhileRecording = preferences[PreferencesKeys.BLOCK_CALLS] ?: false,
            autoPlayNext = preferences[PreferencesKeys.AUTO_PLAY_NEXT] ?: false,
            storageLocation = resolvedStorage,
            microphonePosition = resolvedMicPos,
            micInputSelection = resolvedInputSelection,
            audioFormat = resolvedFormat,
            wavSampleRate = resolvedWavRate,
            wavBitDepth = resolvedWavBitDepth,
            useBluetoothMic = useBt,
            autoCleanCacheOnIdle = preferences[PreferencesKeys.AUTO_CLEAN_CACHE_ON_IDLE] ?: true,
            autoSaveOnLowBattery = preferences[PreferencesKeys.AUTO_SAVE_ON_LOW_BATTERY] ?: true
        )
    }

    suspend fun updateAudioQuality(quality: AudioQuality) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUDIO_QUALITY] = quality.name
        }
    }

    suspend fun updateStereoRecording(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.STEREO_RECORDING] = enabled
        }
    }

    suspend fun updateBlockCalls(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.BLOCK_CALLS] = enabled
        }
    }

    suspend fun updateAutoPlayNext(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_PLAY_NEXT] = enabled
        }
    }

    suspend fun updateStorageLocation(location: StorageLocation) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.STORAGE_LOCATION] = location.name
        }
    }

    suspend fun updateMicrophonePosition(position: MicrophonePosition) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MICROPHONE_POSITION] = position.name
            val currentSelection = preferences[PreferencesKeys.MIC_INPUT_SELECTION]
            if (currentSelection == MicInputSelection.TOP.name || currentSelection == MicInputSelection.BOTTOM.name) {
                preferences[PreferencesKeys.MIC_INPUT_SELECTION] =
                    if (position == MicrophonePosition.TOP) MicInputSelection.TOP.name else MicInputSelection.BOTTOM.name
            }
        }
    }

    suspend fun updateMicInputSelection(selection: MicInputSelection) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MIC_INPUT_SELECTION] = selection.name
            when (selection) {
                MicInputSelection.TOP -> {
                    preferences[PreferencesKeys.MICROPHONE_POSITION] = MicrophonePosition.TOP.name
                    preferences[PreferencesKeys.USE_BLUETOOTH_MIC] = false
                }
                MicInputSelection.BOTTOM -> {
                    preferences[PreferencesKeys.MICROPHONE_POSITION] = MicrophonePosition.BOTTOM.name
                    preferences[PreferencesKeys.USE_BLUETOOTH_MIC] = false
                }
                MicInputSelection.USB -> {
                    preferences[PreferencesKeys.USE_BLUETOOTH_MIC] = false
                }
                MicInputSelection.BLUETOOTH -> {
                    preferences[PreferencesKeys.USE_BLUETOOTH_MIC] = true
                }
                MicInputSelection.AUTO -> Unit
            }
        }
    }

    suspend fun updateAudioFormat(format: AudioFormat) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUDIO_FORMAT] = format.name
        }
    }

    suspend fun updateWavSampleRate(sampleRate: WavSampleRate) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.WAV_SAMPLE_RATE] = sampleRate.name
        }
    }

    suspend fun updateWavBitDepth(bitDepth: WavBitDepth) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.WAV_BIT_DEPTH] = bitDepth.name
        }
    }

    suspend fun updateUseBluetoothMic(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.USE_BLUETOOTH_MIC] = enabled
            val currentSelection = preferences[PreferencesKeys.MIC_INPUT_SELECTION]
            if (enabled) {
                if (currentSelection != MicInputSelection.AUTO.name) {
                    preferences[PreferencesKeys.MIC_INPUT_SELECTION] = MicInputSelection.BLUETOOTH.name
                }
            } else if (currentSelection == MicInputSelection.BLUETOOTH.name) {
                preferences[PreferencesKeys.MIC_INPUT_SELECTION] = MicInputSelection.AUTO.name
            }
        }
    }

    suspend fun updateAutoCleanCacheOnIdle(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_CLEAN_CACHE_ON_IDLE] = enabled
        }
    }

    suspend fun updateAutoSaveOnLowBattery(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_SAVE_ON_LOW_BATTERY] = enabled
        }
    }
}
