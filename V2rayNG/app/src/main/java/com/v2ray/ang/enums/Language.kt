package com.v2ray.ang.enums

import androidx.core.os.LocaleListCompat
import java.util.Locale

enum class Language(val code: String, val languageTag: String, val displayName: String) {
    AUTO("auto", "", "auto"),
    ENGLISH("en", "en", "English"),
    CHINA("zh-rCN", "zh-CN", "中文简体"),
    TRADITIONAL_CHINESE("zh-rTW", "zh-TW", "中文繁體"),
    VIETNAMESE("vi", "vi", "Tiếng Việt"),
    RUSSIAN("ru", "ru", "Русский"),
    PERSIAN("fa", "fa", "فارسی"),
    ARABIC("ar", "ar", "عربي"),
    BANGLA("bn", "bn", "বাংলা"),
    BAKHTIARI("bqi-rIR", "bqi-IR", "لۊری بختیاری");

    val locale: Locale?
        get() = languageTag.takeIf { it.isNotEmpty() }?.let(Locale::forLanguageTag)

    fun toLocaleList(): LocaleListCompat =
        if (languageTag.isEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(languageTag)
        }

    companion object {
        fun fromCode(code: String): Language {
            return entries.find { it.code == code } ?: AUTO
        }

        fun fromLanguageTag(languageTag: String?): Language {
            if (languageTag.isNullOrBlank()) return AUTO

            val locale = Locale.forLanguageTag(languageTag)
            return when (locale.language) {
                "en" -> ENGLISH
                "zh" -> if (
                    locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")
                ) {
                    TRADITIONAL_CHINESE
                } else {
                    CHINA
                }

                "vi" -> VIETNAMESE
                "ru" -> RUSSIAN
                "fa" -> PERSIAN
                "ar" -> ARABIC
                "bn" -> BANGLA
                "bqi" -> BAKHTIARI
                else -> AUTO
            }
        }
    }
}
