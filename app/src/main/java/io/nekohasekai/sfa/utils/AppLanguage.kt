package io.nekohasekai.sfa.utils

import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.text.DisplayContext
import android.icu.text.LocaleDisplayNames
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.ConfigurationCompat
import androidx.core.os.LocaleListCompat
import io.nekohasekai.libbox.setLocale
import org.xmlpull.v1.XmlPullParser
import java.util.Locale
import android.icu.text.Collator as IcuCollator
import java.text.Collator as JavaCollator

object AppLanguage {
    private const val TAG = "AppLanguage"

    private val TRADITIONAL_CHINESE_REGIONS = setOf("TW", "HK", "MO")
    private val LATIN_AMERICA_REGIONS = setOf(
        "419", "AR", "BO", "BR", "BZ", "CL", "CO", "CR", "CU", "DO", "EC",
        "GT", "HN", "HT", "MX", "NI", "PA", "PE", "PR", "PY", "SV", "US", "UY", "VE",
    )

    private data class LocaleKey(
        val tag: String,
        val language: String,
        val script: String,
        val country: String,
        val rawCountry: String,
    )

    fun available(context: Context): List<String> {
        val rawTags = loadSupportedLocaleTags(context)
        val normalized = normalizeAvailableLocales(rawTags)
        val displayNames = normalized.associateWith { name(it) }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val collator = IcuCollator.getInstance()
            normalized.sortedWith { left, right ->
                collator.compare(displayNames[left], displayNames[right])
            }
        } else {
            val collator = JavaCollator.getInstance()
            normalized.sortedWith { left, right ->
                collator.compare(displayNames[left], displayNames[right])
            }
        }
    }

    fun selected(context: Context): String? {
        val current = applicationLocales(context).firstOrNull() ?: return null
        return matchAvailableLocale(current, available(context))
    }

    fun select(context: Context, code: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            localeManager?.applicationLocales = if (code == null) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(code)
            }
        } else {
            val localeList = if (code == null) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(code)
            }
            AppCompatDelegate.setApplicationLocales(localeList)
        }
        applyCoreLocale(context)
    }

    fun name(code: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val locale = ULocale.forLanguageTag(code)
            return LocaleDisplayNames.getInstance(
                locale,
                DisplayContext.CAPITALIZATION_FOR_UI_LIST_OR_MENU,
            ).localeDisplayName(locale)
        }
        val locale = Locale.forLanguageTag(code)
        return locale.getDisplayName(locale).replaceFirstChar { it.uppercase(locale) }
    }

    fun primaryLocale(context: Context, configuration: Configuration? = null): Locale = effectiveLocales(context, configuration).firstOrNull() ?: Locale.getDefault()

    fun primaryLocaleTag(context: Context, configuration: Configuration? = null): String = formatCoreLocaleTag(primaryLocale(context, configuration)) ?: "en"

    fun documentationLanguage(context: Context): String {
        val languages = normalizeAvailableLocales(loadSupportedLocaleTags(context))
        val selected = effectiveLocales(context).firstNotNullOfOrNull { matchAvailableLocale(it, languages) }
        return when (selected) {
            "zh-CN" -> "zh-Hans"
            "zh-TW" -> "zh-Hant"
            "ru-RU" -> "ru"
            null -> "en"
            else -> selected
        }
    }

    fun coreLocaleTags(context: Context, configuration: Configuration? = null): String {
        val tags = effectiveLocales(context, configuration)
            .mapNotNull { formatCoreLocaleTag(it) }
            .distinct()
        if (tags.isNotEmpty()) {
            return tags.joinToString(",")
        }
        return formatCoreLocaleTag(Locale.getDefault()) ?: "en"
    }

    fun applyCoreLocale(context: Context, configuration: Configuration? = null) {
        val tags = coreLocaleTags(context, configuration)
        runCatching {
            setLocale(tags)
        }.onFailure {
            Log.d(TAG, "set locale $tags: ${it.message}")
        }
    }

    fun effectiveLocales(context: Context, configuration: Configuration? = null): List<Locale> {
        val appLocales = applicationLocales(context)
        if (appLocales.isNotEmpty()) {
            return appLocales
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val systemLocales = context.getSystemService(LocaleManager::class.java)?.systemLocales
            if (systemLocales != null && !systemLocales.isEmpty) {
                return (0 until systemLocales.size()).map { systemLocales[it] }
            }
        }
        val configLocales = if (configuration != null) {
            ConfigurationCompat.getLocales(configuration)
        } else {
            ConfigurationCompat.getLocales(Resources.getSystem().configuration)
        }
        if (!configLocales.isEmpty) {
            return (0 until configLocales.size()).mapNotNull { configLocales[it] }
        }
        val fallback = ConfigurationCompat.getLocales(context.resources.configuration)
        if (!fallback.isEmpty) {
            return (0 until fallback.size()).mapNotNull { fallback[it] }
        }
        return listOf(Locale.getDefault())
    }

    private fun applicationLocales(context: Context): List<Locale> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            val locales = localeManager?.applicationLocales
            if (locales != null && !locales.isEmpty) {
                return (0 until locales.size()).map { locales[it] }
            }
            return emptyList()
        }
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return emptyList()
        return (0 until locales.size()).mapNotNull { locales[it] }
    }

    private fun loadSupportedLocaleTags(context: Context): List<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val config = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                LocaleConfig.fromContextIgnoringOverride(context)
            } else {
                LocaleConfig(context)
            }
            val locales = config.supportedLocales
            if (locales != null && !locales.isEmpty) {
                return (0 until locales.size()).map { locales[it].toLanguageTag() }
            }
        }
        return parseLocalesConfig(context)
    }

    private fun parseLocalesConfig(context: Context): List<String> {
        val locales = mutableListOf<String>()
        try {
            val resId = context.resources.getIdentifier(
                "_generated_res_locale_config",
                "xml",
                context.packageName,
            )
            if (resId == 0) return emptyList()
            val parser = context.resources.getXml(resId)
            try {
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType == XmlPullParser.START_TAG && parser.name == "locale") {
                        val name = parser.getAttributeValue(
                            "http://schemas.android.com/apk/res/android",
                            "name",
                        )
                        if (!name.isNullOrBlank()) {
                            locales.add(name)
                        }
                    }
                }
            } finally {
                parser.close()
            }
        } catch (_: Exception) {
        }
        return locales
    }

    internal fun normalizeAvailableLocales(rawTags: List<String>): List<String> {
        val normalized = rawTags
            .mapNotNull { canonicalTag(Locale.forLanguageTag(it)) }
            .distinct()
        val present = normalized.toSet()
        return normalized.filterNot { tag ->
            when (tag) {
                "ru-RU" -> "ru" in present
                "zh-CN" -> "zh-Hans" in present
                "zh-TW" -> "zh-Hant" in present
                else -> false
            }
        }
    }

    internal fun matchAvailableLocale(current: Locale, available: List<String>): String? {
        if (available.isEmpty()) return null
        canonicalTag(current)?.let { tag ->
            if (tag in available) return tag
        }
        current.toLanguageTag().let { tag ->
            if (tag in available) return tag
        }
        val wanted = when (current.language) {
            "yue" -> maximize(Locale.forLanguageTag(if (current.script == "Hans") "zh-CN" else "zh-HK"))
            else -> maximize(current)
        }
        val candidates = available.map { maximize(Locale.forLanguageTag(it), it) }
        val sameScript = candidates.filter {
            it.language == wanted.language && it.script == wanted.script
        }
        if (sameScript.isNotEmpty()) {
            sameScript.firstOrNull { it.country == wanted.country }?.let { return it.tag }
            val region = when (wanted.language) {
                "es" if wanted.country in LATIN_AMERICA_REGIONS -> "419"
                "pt" -> "PT"
                "zh" if wanted.country == "MO" -> "HK"
                else -> null
            }
            sameScript.firstOrNull { it.rawCountry == region }?.let { return it.tag }
            sameScript.firstOrNull { it.rawCountry.isEmpty() }?.let { return it.tag }
            return sameScript.first().tag
        }
        val sameLanguage = candidates.filter { it.language == wanted.language }
        return (sameLanguage.firstOrNull { it.rawCountry.isEmpty() } ?: sameLanguage.firstOrNull())?.tag
    }

    internal fun canonicalTag(locale: Locale): String? {
        val language = normalizeLanguage(locale.language)
        if (language.isEmpty() || language == "und") return null
        val script = locale.script
        val country = locale.country
        return buildString {
            append(language)
            if (script.isNotEmpty()) {
                append('-')
                append(script)
            }
            if (country.isNotEmpty()) {
                append('-')
                append(country)
            }
        }
    }

    internal fun formatCoreLocaleTag(locale: Locale): String? {
        val language = normalizeLanguage(locale.language)
        if (language.isEmpty() || language == "und") return null
        val country = locale.country
        var script = locale.script
        if (script.isEmpty() && language == "zh") {
            script = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                ULocale.addLikelySubtags(ULocale.forLocale(locale)).script
            } else {
                if (country in TRADITIONAL_CHINESE_REGIONS) "Hant" else "Hans"
            }
        }
        return buildString {
            append(language)
            if (script.isNotEmpty()) {
                append('-')
                append(script)
            }
            if (country.isNotEmpty()) {
                append('-')
                append(country)
            }
        }
    }

    private fun maximize(locale: Locale, tag: String = ""): LocaleKey {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val maximized = ULocale.addLikelySubtags(ULocale.forLocale(locale))
            return LocaleKey(
                tag = tag,
                language = normalizeLanguageForMatch(maximized.language),
                script = maximized.script,
                country = maximized.country,
                rawCountry = locale.country,
            )
        }
        val language = normalizeLanguageForMatch(locale.language)
        val rawCountry = locale.country
        val script = when {
            locale.script.isNotEmpty() -> locale.script
            language == "zh" -> if (rawCountry in TRADITIONAL_CHINESE_REGIONS) "Hant" else "Hans"
            else -> ""
        }
        val country = when {
            rawCountry.isNotEmpty() -> rawCountry
            language == "zh" -> if (script == "Hant") "TW" else "CN"
            language == "ru" -> "RU"
            language == "pt" -> "BR"
            language == "es" -> "ES"
            language == "fr" -> "FR"
            else -> ""
        }
        return LocaleKey(
            tag = tag,
            language = language,
            script = script,
            country = country,
            rawCountry = rawCountry,
        )
    }

    private fun normalizeLanguage(language: String): String = when (language.lowercase(Locale.ROOT)) {
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        else -> language.lowercase(Locale.ROOT)
    }

    private fun normalizeLanguageForMatch(language: String): String = when (val normalized = normalizeLanguage(language)) {
        "no", "nn" -> "nb"
        else -> normalized
    }
}
