package com.krdonon.wweather

import java.text.Normalizer
import java.util.Locale

/**
 * Text normalization and CSV line parsing utilities for multi-country region search.
 *
 * - Japanese: converts full-width ASCII/spaces and half-width katakana to standard forms via NFKC,
 *   then folds all katakana (ァ-ヶ, ヴ) into hiragana (ぁ-ゖ, ゔ) so kanji, hiragana, katakana,
 *   full-width, and half-width queries match seamlessly.
 * - English/US: folds case using Locale.ROOT.
 */
object RegionSearchNormalizer {

    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val TOKEN_SPLIT_REGEX = Regex("[\\s,]+")
    private val JAPAN_POSTAL_7_DIGITS_REGEX = Regex("^\\d{7}$")
    private val JAPAN_POSTAL_HYPHEN_REGEX = Regex("^(\\d{3})[-‐‑‒–—―−ー](\\d{4})$")
    private val US_POSTAL_5_DIGITS_REGEX = Regex("^\\d{5}$")

    fun normalizeForSearch(raw: String): String {
        if (raw.isEmpty()) return ""
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val sb = StringBuilder(nfkc.length)
        for (i in nfkc.indices) {
            val ch = nfkc[i]
            val folded = when (ch) {
                in '\u30A1'..'\u30F6' -> (ch.code - 0x60).toChar()
                '\u30FD' -> '\u309D'
                '\u30FE' -> '\u309E'
                '\u3000' -> ' '
                else -> ch
            }
            sb.append(folded)
        }
        return sb.toString()
            .lowercase(Locale.ROOT)
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun compact(normalized: String): String {
        if (normalized.isEmpty()) return ""
        return normalized.replace(" ", "")
    }

    fun tokenizeQuery(rawQuery: String): List<String> {
        val norm = normalizeForSearch(rawQuery)
        if (norm.isEmpty()) return emptyList()
        return norm.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
    }

    /**
     * Recognizes a Japanese postal code query (exact 7 digits or 3-4 digits with allowed hyphen)
     * after NFKC normalization of full-width digits/hyphens and trimming outer whitespace.
     * Preserves leading zeros as a 7-digit String, or returns null for non-postal queries.
     */
    fun parseJapanPostalCodeQuery(rawQuery: String): String? {
        if (rawQuery.isBlank()) return null
        val trimmed = Normalizer.normalize(rawQuery, Normalizer.Form.NFKC).trim()
        if (JAPAN_POSTAL_7_DIGITS_REGEX.matches(trimmed)) {
            return trimmed
        }
        val match = JAPAN_POSTAL_HYPHEN_REGEX.matchEntire(trimmed) ?: return null
        return match.groupValues[1] + match.groupValues[2]
    }

    /**
     * Recognizes a US 5-digit ZIP code query after NFKC normalization of full-width digits
     * and trimming outer whitespace. Preserves leading zeros as a 5-digit String.
     */
    fun parseUsPostalCodeQuery(rawQuery: String): String? {
        if (rawQuery.isBlank()) return null
        val trimmed = Normalizer.normalize(rawQuery, Normalizer.Form.NFKC).trim()
        return if (US_POSTAL_5_DIGITS_REGEX.matches(trimmed)) trimmed else null
    }

    /**
     * Parses a single RFC 4180 CSV line, supporting quoted fields with embedded commas and doubled quotes.
     */
    fun parseCsvLine(line: String): List<String> {
        if (line.indexOf('"') < 0) {
            return line.split(',')
        }
        val fields = ArrayList<String>(14)
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = line.length
        while (i < len) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < len && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    current.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        fields.add(current.toString())
                        current.setLength(0)
                    }
                    else -> current.append(c)
                }
            }
            i++
        }
        fields.add(current.toString())
        return fields
    }
}
