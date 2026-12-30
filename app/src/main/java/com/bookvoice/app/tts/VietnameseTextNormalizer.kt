package com.bookvoice.app.tts

import java.text.Normalizer

object VietnameseTextNormalizer {

    private val ones = arrayOf(
        "không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"
    )

    private val abbreviations = mapOf(
        Regex("\\bTP\\.HCM\\b", RegexOption.IGNORE_CASE) to "thành phố Hồ Chí Minh",
        Regex("\\bTP\\.", RegexOption.IGNORE_CASE) to "thành phố ",
        Regex("\\bPGS\\.TS\\.", RegexOption.IGNORE_CASE) to "phó giáo sư tiến sĩ ",
        Regex("\\bGS\\.TS\\.", RegexOption.IGNORE_CASE) to "giáo sư tiến sĩ ",
        Regex("\\bThS\\.", RegexOption.IGNORE_CASE) to "thạc sĩ ",
        Regex("\\bTS\\.", RegexOption.IGNORE_CASE) to "tiến sĩ ",
        Regex("\\bPGS\\.", RegexOption.IGNORE_CASE) to "phó giáo sư ",
        Regex("\\bGS\\.", RegexOption.IGNORE_CASE) to "giáo sư ",
        Regex("\\bBS\\.", RegexOption.IGNORE_CASE) to "bác sĩ ",
        Regex("\\bVNĐ\\b", RegexOption.IGNORE_CASE) to "việt nam đồng",
        Regex("\\bVND\\b", RegexOption.IGNORE_CASE) to "việt nam đồng",
        Regex("\\bUSD\\b", RegexOption.IGNORE_CASE) to "đô la Mỹ",
        Regex("\\bv\\.v\\.", RegexOption.IGNORE_CASE) to "vân vân",
        Regex("\\bVD:", RegexOption.IGNORE_CASE) to "ví dụ:",
        Regex("\\bSĐT\\b", RegexOption.IGNORE_CASE) to "số điện thoại"
    )

    fun normalizeForTts(raw: String): String {
        var text = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .replace('\u00A0', ' ')
            .replace("…", "...")
            .replace("–", ", ")
            .replace("—", ", ")
            .replace(Regex("[“”\"«»]"), "")
            .replace(Regex("[\\r\\t]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        for ((pattern, replacement) in abbreviations) {
            text = pattern.replace(text, replacement)
        }

        // Percentages like 50% or 12.5%
        text = Regex("(\\d+(?:[.,]\\d+)?)\\s*%").replace(text) { m ->
            val numStr = m.groupValues[1].replace(',', '.')
            "${readDecimalOrInt(numStr)} phần trăm"
        }

        // Currency like 100.000đ or 50000 đ
        text = Regex("(\\d{1,3}(?:\\.\\d{3})+|\\d+)\\s*(?:đ|₫)\\b", RegexOption.IGNORE_CASE).replace(text) { m ->
            val clean = m.groupValues[1].replace(".", "")
            "${readIntegerString(clean)} đồng"
        }

        // Time like 14:30 or 08:05
        text = Regex("\\b(\\d{1,2}):(\\d{2})\\b").replace(text) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            if (min == 0) "${readNumber(h.toLong())} giờ"
            else "${readNumber(h.toLong())} giờ ${readNumber(min.toLong())} phút"
        }

        // Dates like 30/12/2026 or 30-12-2026
        text = Regex("\\b(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})\\b").replace(text) { m ->
            val d = m.groupValues[1].toLongOrNull() ?: 1L
            val mo = m.groupValues[2].toLongOrNull() ?: 1L
            val y = m.groupValues[3].toLongOrNull() ?: 2000L
            "ngày ${readNumber(d)} tháng ${readNumber(mo)} năm ${readNumber(y)}"
        }

        // Numbers with thousand dots (e.g. 1.500.000)
        text = Regex("\\b\\d{1,3}(?:\\.\\d{3})+\\b").replace(text) { m ->
            readIntegerString(m.groupValues[0].replace(".", ""))
        }

        // Remaining plain numbers or decimals
        text = Regex("\\b\\d+(?:[.,]\\d+)?\\b").replace(text) { m ->
            val token = m.groupValues[0]
            if (token.contains('.') || token.contains(',')) {
                readDecimalOrInt(token.replace(',', '.'))
            } else {
                readIntegerString(token)
            }
        }

        return text.replace(Regex("\\s+"), " ").trim()
    }

    fun splitSentences(text: String, maxLen: Int = 220): List<String> {
        val cleaned = text
            .replace("\r\n", "\n")
            .replace(Regex("(?<=\\S)-\\n(?=\\S)"), "") // rejoin hyphenated PDF linebreaks
            .replace(Regex("\\n{2,}"), "\n")
            .trim()

        if (cleaned.isEmpty()) return emptyList()

        val result = mutableListOf<String>()
        val paragraphs = cleaned.split('\n')

        for (para in paragraphs) {
            val p = para.trim()
            if (p.isEmpty()) continue

            // Split on sentence-ending punctuation followed by whitespace
            val rawSentences = p.split(Regex("(?<=[.!?…])\\s+"))
            for (s in rawSentences) {
                val trimmed = s.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.length <= maxLen) {
                    result.add(trimmed)
                } else {
                    result.addAll(splitLongSentence(trimmed, maxLen))
                }
            }
        }
        return result
    }

    private fun splitLongSentence(sentence: String, maxLen: Int): List<String> {
        val chunks = mutableListOf<String>()
        val clauses = sentence.split(Regex("(?<=[,;:])\\s+"))
        val current = StringBuilder()

        for (clause in clauses) {
            if (current.isNotEmpty() && current.length + clause.length + 1 > maxLen) {
                chunks.add(current.toString().trim())
                current.clear()
            }
            if (clause.length > maxLen) {
                if (current.isNotEmpty()) {
                    chunks.add(current.toString().trim())
                    current.clear()
                }
                val words = clause.split(Regex("\\s+"))
                val wordBuf = StringBuilder()
                for (w in words) {
                    if (wordBuf.isNotEmpty() && wordBuf.length + w.length + 1 > maxLen) {
                        chunks.add(wordBuf.toString().trim())
                        wordBuf.clear()
                    }
                    if (wordBuf.isNotEmpty()) wordBuf.append(' ')
                    wordBuf.append(w)
                }
                if (wordBuf.isNotEmpty()) chunks.add(wordBuf.toString().trim())
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(clause)
            }
        }
        if (current.isNotEmpty()) {
            chunks.add(current.toString().trim())
        }
        return chunks
    }

    private fun readDecimalOrInt(numStr: String): String {
        val parts = numStr.split('.')
        return if (parts.size == 2) {
            val intPart = readIntegerString(parts[0])
            val decPart = parts[1].map { ch ->
                ones.getOrElse(ch.digitToIntOrNull() ?: 0) { "" }
            }.joinToString(" ")
            "$intPart phẩy $decPart"
        } else {
            readIntegerString(numStr)
        }
    }

    private fun readIntegerString(digits: String): String {
        val value = digits.toLongOrNull() ?: return digits
        return readNumber(value)
    }

    fun readNumber(n: Long): String {
        if (n == 0L) return "không"
        if (n < 0L) return "âm ${readNumber(-n)}"
        if (n > 999_999_999_999L) return n.toString()

        val units = arrayOf("", "nghìn", "triệu", "tỷ")
        val groups = mutableListOf<Int>()
        var temp = n
        while (temp > 0) {
            groups.add((temp % 1000).toInt())
            temp /= 1000
        }

        val sb = StringBuilder()
        for (i in groups.indices.reversed()) {
            val g = groups[i]
            if (g == 0) continue
            val isHighestGroup = (i == groups.size - 1)
            val groupText = readThreeDigits(g, showZeroHundred = !isHighestGroup)
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(groupText)
            if (units[i].isNotEmpty()) {
                sb.append(' ').append(units[i])
            }
        }
        return sb.toString().trim()
    }

    private fun readThreeDigits(n: Int, showZeroHundred: Boolean): String {
        val hundred = n / 100
        val ten = (n % 100) / 10
        val unit = n % 10

        val sb = StringBuilder()
        if (hundred > 0 || showZeroHundred) {
            sb.append(ones[hundred]).append(" trăm")
        }

        if (ten > 1) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(ones[ten]).append(" mươi")
            when (unit) {
                1 -> sb.append(" mốt")
                4 -> sb.append(" tư")
                5 -> sb.append(" lăm")
                in 2..9 -> sb.append(' ').append(ones[unit])
            }
        } else if (ten == 1) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append("mười")
            when (unit) {
                5 -> sb.append(" lăm")
                in 1..9 -> sb.append(' ').append(ones[unit])
            }
        } else if (unit > 0) {
            if (sb.isNotEmpty()) sb.append(" linh ")
            sb.append(ones[unit])
        }

        return sb.toString()
    }
}
