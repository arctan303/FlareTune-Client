package com.arcinks.flaretune.playback

import android.content.Context
import androidx.core.content.edit
import com.arcinks.flaretune.model.OnlineAudioQuality

enum class AudioEffectPreset { ORIGINAL, VOCAL, BASS, WIDE }

data class AudioPlaybackSettings(
    val normalizeVolume: Boolean = true,
    val crossfadeEnabled: Boolean = false,
    val crossfadeSeconds: Int = 5,
    val effectPreset: AudioEffectPreset = AudioEffectPreset.ORIGINAL,
    val effectStrength: Float = 0.5f,
    val onlineQuality: OnlineAudioQuality = OnlineAudioQuality.DEFAULT,
) {
    internal fun valid() = copy(
        crossfadeSeconds = crossfadeSeconds.coerceIn(1, 12),
        effectStrength = effectStrength.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0.5f,
    )
}

internal class AudioPlaybackPreferences(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val storage by lazy { appContext.getSharedPreferences("playback_audio_v1", Context.MODE_PRIVATE) }

    fun read(): AudioPlaybackSettings {
        val preset = AudioEffectPreset.entries.firstOrNull { it.name == storage.getString("preset", null) }
        return AudioPlaybackSettings(
            normalizeVolume = storage.getBoolean("normalize", true),
            crossfadeEnabled = storage.getBoolean("crossfade", false),
            crossfadeSeconds = storage.getInt("crossfade_seconds", 5),
            effectPreset = preset ?: AudioEffectPreset.ORIGINAL,
            effectStrength = storage.getFloat("strength", 0.5f),
            onlineQuality = OnlineAudioQuality.fromWire(storage.getString("online_quality", null)),
        ).valid()
    }

    fun save(settings: AudioPlaybackSettings) {
        storage.edit {
            putBoolean("normalize", settings.normalizeVolume)
            putBoolean("crossfade", settings.crossfadeEnabled)
            putInt("crossfade_seconds", settings.crossfadeSeconds)
            putString("preset", settings.effectPreset.name)
            putFloat("strength", settings.effectStrength)
            putString("online_quality", settings.onlineQuality.wire)
        }
    }
}
