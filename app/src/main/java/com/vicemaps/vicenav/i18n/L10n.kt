package com.vicemaps.vicenav.i18n

import androidx.compose.runtime.mutableStateOf
import kotlinx.serialization.Serializable
import java.util.Locale

/** App language chosen in the settings; [SYSTEM] follows the phone (English unless it is Italian). */
@Serializable
enum class AppLanguage { SYSTEM, ITALIAN, ENGLISH }

/**
 * Minimal runtime localization. The app is written in Italian: every user-visible text goes
 * through [t] (fixed text) or [f] (text with `{0}`, `{1}`... placeholders), which return the
 * English text from [EnglishTexts] when English is active and the Italian text otherwise.
 *
 * The active language is Compose state, so the whole UI recomposes when it changes. An Italian
 * text without an English entry falls back to Italian (a unit test checks there are none).
 */
object L10n {
    private val english = mutableStateOf(false)

    val isEnglish: Boolean get() = english.value

    /** Locale for numbers, dates and the voice. */
    val locale: Locale get() = if (isEnglish) Locale.UK else Locale.ITALIAN

    fun apply(language: AppLanguage, systemLocale: Locale = Locale.getDefault()) {
        english.value = resolveEnglish(language, systemLocale)
    }

    fun resolveEnglish(language: AppLanguage, systemLocale: Locale): Boolean = when (language) {
        AppLanguage.SYSTEM -> systemLocale.language != Locale.ITALIAN.language
        AppLanguage.ITALIAN -> false
        AppLanguage.ENGLISH -> true
    }

    /** [italian] in the active language. */
    fun t(italian: String): String = if (isEnglish) EnglishTexts.map[italian] ?: italian else italian

    /** [italian] with `{0}`, `{1}`... replaced by [args], in the active language. */
    fun f(italian: String, vararg args: Any?): String {
        var text = t(italian)
        args.forEachIndexed { index, value -> text = text.replace("{$index}", value.toString()) }
        return text
    }
}
