package com.watermelon.data.settings

import android.content.Context
import com.watermelon.domain.model.ContentLanguage
import com.watermelon.domain.model.LyricsScript
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Lyrics script and the Radio/Home language. Both default to English. */
@Singleton
class LanguageSettings @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)

    private val _lyrics = MutableStateFlow(LyricsScript.fromKey(prefs.getString(KEY_LYRICS, null)))
    val lyricsScript: StateFlow<LyricsScript> = _lyrics.asStateFlow()

    private val _content = MutableStateFlow(ContentLanguage.fromKey(prefs.getString(KEY_CONTENT, null)))
    val contentLanguage: StateFlow<ContentLanguage> = _content.asStateFlow()

    fun setLyricsScript(value: LyricsScript) {
        prefs.edit().putString(KEY_LYRICS, value.name).apply()
        _lyrics.value = value
    }

    fun setContentLanguage(value: ContentLanguage) {
        prefs.edit().putString(KEY_CONTENT, value.name).apply()
        _content.value = value
    }

    private companion object {
        const val KEY_LYRICS = "lyrics_script"
        const val KEY_CONTENT = "content_language"
    }
}
