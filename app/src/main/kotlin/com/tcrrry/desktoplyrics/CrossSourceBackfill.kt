package com.tcrrry.desktoplyrics

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Safely backfills missing translation and pronunciation tracks across providers
 * without altering the primary lyrics text or word-level timing body.
 */
internal object CrossSourceBackfill {
    private data class TimedRow(val startMs: Long, val key: String)

    private val wordLineHeader = Regex("^\\[(\\d+),(\\d+)\\](.*)$")
    private val wordToken = Regex("\\((\\d+),(\\d+)(?:,\\d+)?\\)")
    private val lrcTimestamp = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")
    private val lrcTag = Regex("\\[[^\\]]+\\]")
    private val creditLine = Regex(
        "^(作词|作詞|作曲|编曲|編曲|制作人|混音|母带|录音|和声|监制|出品|发行|词|曲|composer|lyricist|arranger)\\s*[：:]",
        RegexOption.IGNORE_CASE
    )

    fun enrich(candidates: List<DirectLyricsRepository.Result>): List<DirectLyricsRepository.Result> {
        if (candidates.size < 2) return candidates
        val parsedRows = candidates.map(::parsePrimaryRows)
        val parsedTranslations = candidates.map { parseAuxLrc(it.translatedLyrics) }
        val parsedRomanizations = candidates.map { parseAuxLrc(it.romanizedLyrics) }
        val donors = candidates.indices.sortedByDescending { candidates[it].score }

        return candidates.mapIndexed { targetIdx, original ->
            var current = original
            if (current.translatedLyrics.isNotBlank() && current.romanizedLyrics.isNotBlank()) {
                return@mapIndexed current
            }
            val targetRows = parsedRows[targetIdx]
            if (targetRows.isEmpty()) return@mapIndexed current

            for (donorIdx in donors) {
                if (donorIdx == targetIdx) continue
                val donor = candidates[donorIdx]
                if (donor.source == current.source || donor.score < 55) continue
                val needTrans = current.translatedLyrics.isBlank() && parsedTranslations[donorIdx].isNotEmpty()
                val needRoma = current.romanizedLyrics.isBlank() && parsedRomanizations[donorIdx].isNotEmpty()
                if (!needTrans && !needRoma) continue

                val donorRows = parsedRows[donorIdx]
                if (donorRows.isEmpty()) continue
                val matched = matchOrderedRows(targetRows, donorRows)
                val minRequired = minOf(2, targetRows.size).coerceAtLeast(1)
                if (matched.size < minRequired) continue

                val newTrans = if (needTrans) {
                    buildBackfilledLrc(matched, targetRows, donorRows, parsedTranslations[donorIdx], minRequired)
                } else current.translatedLyrics
                val newRoma = if (needRoma) {
                    buildBackfilledLrc(matched, targetRows, donorRows, parsedRomanizations[donorIdx], minRequired)
                } else current.romanizedLyrics

                if (newTrans != current.translatedLyrics || newRoma != current.romanizedLyrics) {
                    current = current.copy(
                        translatedLyrics = newTrans,
                        romanizedLyrics = newRoma
                    )
                }
                if (current.translatedLyrics.isNotBlank() && current.romanizedLyrics.isNotBlank()) break
            }
            current
        }
    }

    private fun parsePrimaryRows(result: DirectLyricsRepository.Result): List<TimedRow> {
        val wordRows = parseWordRows(result.wordLyrics)
        if (wordRows.isNotEmpty()) return wordRows
        return parseLrcRows(result.lyrics)
    }

    private fun parseWordRows(raw: String): List<TimedRow> {
        if (raw.isBlank()) return emptyList()
        val rows = ArrayList<TimedRow>()
        for (line in raw.replace("\r", "").split('\n')) {
            val header = wordLineHeader.matchEntire(line.trim()) ?: continue
            val startMs = header.groupValues[1].toLongOrNull() ?: continue
            val body = header.groupValues[3]
            val matches = wordToken.findAll(body).toList()
            if (matches.isEmpty()) continue
            val sb = StringBuilder()
            for (i in matches.indices) {
                val from = matches[i].range.last + 1
                val to = if (i + 1 < matches.size) matches[i + 1].range.first else body.length
                if (from < to) sb.append(body, from, to)
            }
            val text = sb.toString().trim()
            if (text.isEmpty() || creditLine.containsMatchIn(text)) continue
            val key = normalizeText(text)
            if (key.isNotEmpty()) rows += TimedRow(startMs, key)
        }
        return rows.sortedBy { it.startMs }
    }

    private fun parseLrcRows(raw: String): List<TimedRow> {
        if (raw.isBlank()) return emptyList()
        val rows = ArrayList<TimedRow>()
        for (line in raw.replace("\r", "").split('\n')) {
            val stamps = lrcTimestamp.findAll(line).toList()
            if (stamps.isEmpty()) continue
            val text = lrcTag.replace(line, "").trim()
            if (text.isEmpty() || creditLine.containsMatchIn(text)) continue
            val key = normalizeText(text)
            if (key.isEmpty()) continue
            for (stamp in stamps) {
                rows += TimedRow(parseTimestampMs(stamp), key)
            }
        }
        return rows.sortedBy { it.startMs }
    }

    private fun parseAuxLrc(raw: String): List<Pair<Long, String>> {
        if (raw.isBlank()) return emptyList()
        val entries = ArrayList<Pair<Long, String>>()
        for (line in raw.replace("\r", "").split('\n')) {
            val stamps = lrcTimestamp.findAll(line).toList()
            if (stamps.isEmpty()) continue
            val text = lrcTag.replace(line, "").trim()
            if (text.isEmpty() || creditLine.containsMatchIn(text)) continue
            for (stamp in stamps) {
                entries += parseTimestampMs(stamp) to text
            }
        }
        return entries.sortedBy { it.first }
    }

    private fun parseTimestampMs(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLongOrNull() ?: 0L
        val seconds = match.groupValues[2].toLongOrNull() ?: 0L
        val fracStr = match.groupValues[3]
        val millis = if (fracStr.isEmpty()) 0L else {
            (("0.$fracStr").toDoubleOrNull()?.times(1000.0))?.toLong() ?: 0L
        }
        return (minutes * 60L + seconds) * 1000L + millis
    }

    private fun normalizeText(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }

    private fun matchOrderedRows(target: List<TimedRow>, donor: List<TimedRow>): List<Pair<Int, Int>> {
        fun nearby(left: TimedRow, right: TimedRow): Boolean =
            left.key.isNotEmpty() && left.key == right.key && abs(left.startMs - right.startMs) <= 1200L

        val pairs = target.mapIndexedNotNull { targetIndex, row ->
            val donorIndex = donor.indices.singleOrNull { nearby(row, donor[it]) } ?: return@mapIndexedNotNull null
            if (target.count { nearby(it, donor[donorIndex]) } != 1) return@mapIndexedNotNull null
            targetIndex to donorIndex
        }
        return pairs.filter { (a, b) ->
            pairs.none { (c, d) -> (c < a && d > b) || (c > a && d < b) }
        }
    }

    private fun nearestAux(aux: List<Pair<Long, String>>, targetMs: Long): String? {
        var bestText: String? = null
        var bestDiff = 1201L
        for ((timeMs, text) in aux) {
            val diff = abs(timeMs - targetMs)
            if (diff < bestDiff) {
                bestDiff = diff
                bestText = text
            }
        }
        return bestText
    }

    private fun buildBackfilledLrc(
        matched: List<Pair<Int, Int>>,
        targetRows: List<TimedRow>,
        donorRows: List<TimedRow>,
        donorAux: List<Pair<Long, String>>,
        minRequired: Int
    ): String {
        val lines = ArrayList<String>(matched.size)
        for ((targetIdx, donorIdx) in matched) {
            val text = nearestAux(donorAux, donorRows[donorIdx].startMs) ?: continue
            lines += formatStamp(targetRows[targetIdx].startMs) + text
        }
        return if (lines.size >= minRequired) lines.joinToString("\n") else ""
    }

    private fun formatStamp(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val minutes = clamped / 60000L
        val seconds = (clamped / 1000L) % 60L
        val millis = clamped % 1000L
        return String.format(Locale.US, "[%02d:%02d.%03d]", minutes, seconds, millis)
    }
}
