package com.vicemaps.vicenav.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vicemaps.vicenav.navigation.EnglishManeuverPhrases
import com.vicemaps.vicenav.navigation.FrenchManeuverPhrases
import com.vicemaps.vicenav.navigation.GermanManeuverPhrases
import com.vicemaps.vicenav.navigation.PhraseManeuverFormatter
import com.vicemaps.vicenav.navigation.PortugueseManeuverPhrases
import com.vicemaps.vicenav.navigation.SpanishManeuverPhrases
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * App language chosen in the settings; [SYSTEM] follows the phone.
 *
 * @property code ISO 639-1 code, also used for the place names and the Wikipedia articles asked online
 * @property nativeName name shown in the settings, always in its own language
 */
@Serializable
enum class AppLanguage(val code: String, val nativeName: String, internal val locale: Locale) {
    SYSTEM("", "", Locale.ROOT),
    ITALIAN("it", "Italiano", Locale.ITALY),
    ENGLISH("en", "English", Locale.UK),
    SPANISH("es", "Español", Locale("es", "ES")),
    FRENCH("fr", "Français", Locale.FRANCE),
    GERMAN("de", "Deutsch", Locale.GERMANY),
    PORTUGUESE("pt", "Português", Locale("pt", "BR")),
}

/**
 * Lightweight in-app translations: the Italian text is the key, so existing call sites read
 * naturally and a missing translation never shows an empty label (it falls back to English, then
 * to Italian). Compose recomposes when the language changes because the language is Compose state.
 */
object L10n {
    /** Language in use, never [AppLanguage.SYSTEM]. */
    var current: AppLanguage by mutableStateOf(AppLanguage.ITALIAN)
        private set

    val isEnglish: Boolean get() = current == AppLanguage.ENGLISH
    val isItalian: Boolean get() = current == AppLanguage.ITALIAN

    /** Locale for dates, numbers and the voice. */
    val locale: Locale get() = current.locale

    private val formatters by lazy {
        mapOf(
            AppLanguage.ENGLISH to EnglishManeuverPhrases,
            AppLanguage.SPANISH to SpanishManeuverPhrases,
            AppLanguage.FRENCH to FrenchManeuverPhrases,
            AppLanguage.GERMAN to GermanManeuverPhrases,
            AppLanguage.PORTUGUESE to PortugueseManeuverPhrases,
        ).mapValues { PhraseManeuverFormatter(it.value) }
    }

    /** Maneuver sentences of the current language; `null` in Italian, the built-in one. */
    internal val maneuvers: PhraseManeuverFormatter? get() = formatters[current]

    fun apply(language: AppLanguage, systemLocale: Locale = Locale.getDefault()) {
        current = resolve(language, systemLocale)
    }

    /** The phone language when the app has it, otherwise English. */
    fun resolve(language: AppLanguage, systemLocale: Locale): AppLanguage =
        if (language != AppLanguage.SYSTEM) {
            language
        } else {
            AppLanguage.entries.firstOrNull { it.code == systemLocale.language } ?: AppLanguage.ENGLISH
        }

    fun resolveEnglish(language: AppLanguage, systemLocale: Locale): Boolean =
        resolve(language, systemLocale) == AppLanguage.ENGLISH

    /** Translations of [language], keyed by the Italian text; empty for Italian. */
    internal fun texts(language: AppLanguage = current): Map<String, String> = when (language) {
        AppLanguage.SYSTEM, AppLanguage.ITALIAN -> emptyMap()
        AppLanguage.ENGLISH -> EnglishTexts.map
        AppLanguage.SPANISH -> SpanishTexts.map
        AppLanguage.FRENCH -> FrenchTexts.map
        AppLanguage.GERMAN -> GermanTexts.map
        AppLanguage.PORTUGUESE -> PortugueseTexts.map
    }

    /** Words people type for a place category, keyed by an Italian search keyword. */
    internal fun searchKeywords(language: AppLanguage = current): Map<String, List<String>> = when (language) {
        AppLanguage.SPANISH -> SpanishTexts.searchKeywords
        AppLanguage.FRENCH -> FrenchTexts.searchKeywords
        AppLanguage.GERMAN -> GermanTexts.searchKeywords
        AppLanguage.PORTUGUESE -> PortugueseTexts.searchKeywords
        else -> emptyMap()
    }

    /** Text for the current language. */
    fun t(italian: String): String =
        if (isItalian) italian else texts()[italian] ?: EnglishTexts.map[italian] ?: italian

    /** Same as [t] with `{0}`, `{1}`... replaced by [args]. */
    fun f(italian: String, vararg args: Any?): String = fillPlaceholders(t(italian), args)
}

private val placeholder = Regex("""\{(\d)\}""")

/** Replaces `{0}`, `{1}`... in one pass, so a road or place name containing them is left alone. */
internal fun fillPlaceholders(template: String, args: Array<out Any?>): String =
    placeholder.replace(template) { match ->
        val index = match.groupValues[1].toInt()
        if (index < args.size) args[index].toString() else match.value
    }
