package com.krdonon.wweather

import java.text.Normalizer
import java.util.Locale

/**
 * Text normalization and CSV line parsing utilities for multi-country region search.
 *
 * - Japanese: converts full-width ASCII/spaces and half-width katakana to standard forms via NFKC,
 *   then folds all katakana (ァ-ヶ, ヴ) into hiragana (ぁ-ゖ, ゔ) so kanji, hiragana, katakana,
 *   full-width, and half-width queries match seamlessly.
 * - English/US: folds case using Locale.US.
 */
object RegionSearchNormalizer {

    private val MULTI_SPACE_REGEX = Regex("\\s+")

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
            .lowercase(Locale.US)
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
        return norm.split(' ').filter { it.isNotEmpty() }
    }

    /**
     * Parses a single RFC 4180 CSV line, supporting quoted fields with embedded commas and doubled quotes.
     */
    fun parseCsvLine(line: String): List<String> {
        if (line.indexOf('"') < 0) {
            return line.split(',')
        }
        val fields = ArrayList<String>(10)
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
