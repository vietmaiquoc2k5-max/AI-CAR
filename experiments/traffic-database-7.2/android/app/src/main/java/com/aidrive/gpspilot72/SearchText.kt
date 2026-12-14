package com.aidrive.gpspilot72

import java.text.Normalizer
import java.util.Locale

object SearchText {
    fun fold(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace('đ', 'd').replace('Đ', 'D').lowercase(Locale.ROOT)

    /** User input is tokenized into quoted literal prefixes; no FTS operators pass through. */
    fun matchQuery(value: String): String = Regex("[\\p{L}\\p{N}]+")
        .findAll(fold(value.take(120))).take(8).joinToString(" ") { "\"${it.value}\"*" }
}
