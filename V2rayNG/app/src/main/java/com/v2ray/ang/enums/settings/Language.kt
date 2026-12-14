package com.v2ray.ang.enums.settings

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

    val locale: Locale? = languageTag.takeIf { it.isNotEmpty() }?.let(Locale::forLanguageTag)

    companion object {
        fun fromCode(code: String?): Language = entries.firstOrNull { it.code == code } ?: AUTO

        fun fromLanguageTag(languageTag: String?): Language {
            if (languageTag.isNullOrBlank()) return AUTO
            val locale = Locale.forLanguageTag(languageTag)
            if (locale.language == "zh") {
                return if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) {
                    TRADITIONAL_CHINESE
                } else {
                    CHINA
                }
            }
            return entries.firstOrNull { it.locale?.language == locale.language } ?: AUTO
        }
    }
}
