package com.tcrrry.desktoplyrics

import com.atilika.kuromoji.ipadic.Tokenizer
import com.atilika.kuromoji.dict.TokenInfoDictionary
import com.atilika.kuromoji.trie.DoubleArrayTrie
import com.atilika.kuromoji.util.SimpleResourceResolver
import com.atilika.kuromoji.viterbi.ViterbiNode
import java.text.Normalizer
import java.util.Locale

internal object JapaneseFurigana {
    data class Reading(val start: Int, val end: Int, val text: String, val kana: String = "")

    private class ReadingTokenizer : Tokenizer() {
        private val trie by lazy { DoubleArrayTrie.newInstance(SimpleResourceResolver(Tokenizer::class.java)) }

        fun readings(surface: String): List<String> {
            val id = trie.lookup(surface)
            if (id <= 0) return emptyList()
            val dictionary = dictionaryMap[ViterbiNode.Type.KNOWN] as TokenInfoDictionary
            return dictionary.lookupWordIds(id).flatMap { word ->
                dictionary.getAllFeaturesArray(word).drop(7).take(2)
            }.filter { it.isNotBlank() && it != "*" }.distinct()
        }
    }

    private data class Candidate(val end: Int, val kana: String, val romaji: String)
    private val tokenizer by lazy { ReadingTokenizer() }
    private val kana = Regex("[ぁ-ゖァ-ヶ]")
    private val kanji = Regex("[\\p{IsHan}々]+")
    private val kanaOnly = Regex("[ぁ-ゖァ-ヶー]+")
    private val japaneseCharacter = Regex("[ぁ-ゖァ-ヶー々\\p{IsHan}]")

    fun isJapanese(lines: List<String>): Boolean = lines.any(kana::containsMatchIn)

    @Synchronized
    fun annotate(line: String, aligned: List<Reading> = emptyList()): List<Reading> {
        if (!kanji.containsMatchIn(line)) return emptyList()
        val verified = aligned.flatMap { match ->
            kanjiReadings(line.substring(match.start, match.end), match.start, match.kana)
        }
        val fallback = tokenizer.tokenize(line).flatMap { token ->
            if (!token.isKnown) emptyList()
            else kanjiReadings(token.surface, token.position, token.reading)
        }
        return (verified + fallback.filter { note ->
            verified.none { it.start < note.end && note.start < it.end }
        }).sortedBy { it.start }
    }

    private fun kanjiReadings(surface: String, offset: Int, value: String): List<Reading> {
        val runs = kanji.findAll(surface).toList()
        if (runs.isEmpty()) return emptyList()
        val reading = hiragana(value)
        val prefix = hiragana(surface.substring(0, runs.first().range.first))
        val suffix = hiragana(surface.substring(runs.last().range.last + 1))
        if (!reading.startsWith(prefix) || !reading.endsWith(suffix) ||
            reading.length <= prefix.length + suffix.length
        ) return emptyList()
        val middle = reading.substring(prefix.length, reading.length - suffix.length)
        if (!kanaOnly.matches(middle)) return emptyList()
        if (runs.size == 1) {
            val run = runs[0]
            return listOf(Reading(offset + run.range.first, offset + run.range.last + 1, middle))
        }
        val separators = (0 until runs.size - 1).map { index ->
            hiragana(surface.substring(runs[index].range.last + 1, runs[index + 1].range.first))
        }
        if (separators.any { it.isEmpty() }) return emptyList()
        val solutions = ArrayList<List<Reading>>(2)
        val current = ArrayList<Reading>(runs.size)
        fun splitAt(runIndex: Int, pos: Int) {
            if (solutions.size > 1) return
            if (runIndex == runs.size - 1) {
                if (pos < middle.length) {
                    val run = runs[runIndex]
                    current += Reading(
                        offset + run.range.first,
                        offset + run.range.last + 1,
                        middle.substring(pos)
                    )
                    solutions += current.toList()
                    current.removeAt(current.lastIndex)
                }
                return
            }
            val sep = separators[runIndex]
            var searchFrom = pos + 1
            while (searchFrom <= middle.length - sep.length) {
                val match = middle.indexOf(sep, searchFrom)
                if (match < 0) break
                val run = runs[runIndex]
                current += Reading(
                    offset + run.range.first,
                    offset + run.range.last + 1,
                    middle.substring(pos, match)
                )
                splitAt(runIndex + 1, match + sep.length)
                current.removeAt(current.lastIndex)
                if (solutions.size > 1) return
                searchFrom = match + 1
            }
        }
        splitAt(0, 0)
        return if (solutions.size == 1) solutions[0] else emptyList()
    }

    @Synchronized
    fun alignRomaji(line: String, pronunciation: String, transliterate: (String) -> String): List<Reading> {
        val displayed = pronunciation.indices.filter { normalize(pronunciation[it].toString()).length == 1 }
        val provider = normalize(pronunciation)
        if (provider.isEmpty() || provider.length != displayed.size) return emptyList()
        val tokens = tokenizer.tokenize(line).filter { it.isKnown }.associateBy { it.position }
        val dictionary = mutableMapOf<String, List<String>>()
        val romanizations = mutableMapOf<String, List<String>>()
        val candidatesByStart = mutableMapOf<Int, List<Candidate>>()
        val failed = mutableSetOf<Pair<Int, Int>>()
        val notes = mutableListOf<Reading>()

        fun romanize(reading: String): List<String> = romanizations.getOrPut(reading) {
            val text = reading.map { if (it in 'ぁ'..'ゖ') it + 0x60 else it }.joinToString("")
            val romaji = transliterate(text).lowercase(Locale.ROOT)
            val base = listOf(
                romaji,
                romaji.replace("ō", "ou").replace("ū", "uu").replace("ā", "aa")
                    .replace("ē", "ei").replace("ī", "ii"),
                romaji.replace("ō", "oo")
            )
            (base + base.map { it.replace("mp", "np").replace("mb", "nb").replace("mm", "nm") })
                .map(::normalize)
                .filter(String::isNotEmpty)
                .distinct()
        }

        fun candidates(start: Int): List<Candidate> = candidatesByStart.getOrPut(start) {
            val next = ArrayList<Candidate>()
            val token = tokens[start]
            for (end in start + 1..minOf(line.length, start + 10)) {
                if (!japaneseCharacter.matches(line[end - 1].toString())) break
                val surface = line.substring(start, end)
                val readings = linkedSetOf<String>()
                if (token?.surface == surface) {
                    readings += token.reading
                    readings += token.pronunciation
                }
                if (kanaOnly.matches(surface) && surface.last() !in "っッ") readings += surface
                if (surface.any { kanji.matches(it.toString()) }) {
                    readings += dictionary.getOrPut(surface) { tokenizer.readings(surface) }
                }
                for (reading in readings.filter(kanaOnly::matches)) {
                    romanize(reading).forEach { next += Candidate(end, reading, it) }
                    if (surface == "は" && reading == "ハ") next += Candidate(end, reading, "wa")
                    if (surface == "へ" && reading == "ヘ") next += Candidate(end, reading, "e")
                    if (surface == "を" && reading == "ヲ") next += Candidate(end, reading, "o")
                }
            }
            next.distinctBy { it.end to it.romaji }
        }

        fun solve(start: Int, offset: Int): Boolean {
            if (start == line.length) return offset == provider.length
            if (!failed.add(start to offset)) return false
            if (japaneseCharacter.matches(line[start].toString())) {
                for (candidate in candidates(start)) {
                    if (!provider.startsWith(candidate.romaji, offset)) continue
                    val end = offset + candidate.romaji.length
                    notes += Reading(start, candidate.end,
                        pronunciation.substring(displayed[offset], displayed[end - 1] + 1), candidate.kana)
                    if (solve(candidate.end, end)) return true
                    notes.removeAt(notes.lastIndex)
                }
                return false
            }
            if (line[start] in 'a'..'z' || line[start] in 'A'..'Z') {
                val end = (start + 1 until line.length).firstOrNull {
                    line[it] !in 'a'..'z' && line[it] !in 'A'..'Z'
                } ?: line.length
                val literal = normalize(line.substring(start, end))
                if (provider.startsWith(literal, offset)) {
                    val next = offset + literal.length
                    notes += Reading(start, end, pronunciation.substring(displayed[offset], displayed[next - 1] + 1))
                    if (solve(end, next)) return true
                    notes.removeAt(notes.lastIndex)
                }
                return solve(end, offset)
            }
            return solve(start + 1, offset)
        }

        return if (solve(0, 0) && (notes.size > 1 || (notes.size == 1 && kanji.containsMatchIn(line)))) {
            notes
        } else emptyList()
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).lowercase(Locale.ROOT).filter { it in 'a'..'z' }

    private fun hiragana(text: String): String = text.map { character ->
        if (character in 'ァ'..'ヶ') character - 0x60 else character
    }.joinToString("")
}
