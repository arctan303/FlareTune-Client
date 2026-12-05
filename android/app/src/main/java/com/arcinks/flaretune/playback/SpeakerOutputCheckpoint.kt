package com.arcinks.flaretune.playback

import android.content.Context

internal interface SpeakerOutputCheckpoint {
    fun readPending(): Boolean
    fun savePending(pending: Boolean): Boolean
}

/** Stores only whether this app may have left a speaker playing. Call on the I/O dispatcher. */
internal class PrivateSpeakerOutputCheckpoint(private val context: Context) : SpeakerOutputCheckpoint {
    private val preferences get() = context.getSharedPreferences("speaker_output_v1", Context.MODE_PRIVATE)

    override fun readPending(): Boolean = preferences.getBoolean("pending", false)

    override fun savePending(pending: Boolean): Boolean = preferences.edit().apply {
        if (pending) putBoolean("pending", true) else remove("pending")
    }.commit()
}
