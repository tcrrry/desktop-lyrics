package com.tcrrry.desktoplyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JapaneseFuriganaTest {
    @Test fun matchesTheProviderReadingWhenTheDictionaryPrefersAnotherReading() {
        val line = "他の誰にも 見つけられない"
        val dictionaryRomanizations = mapOf(
            "ホカ" to "hoka", "タ" to "ta", "ノ" to "no", "ダレ" to "dare",
            "ニ" to "ni", "モ" to "mo", "ミ" to "mi", "ツ" to "tsu",
            "ケ" to "ke", "ラ" to "ra", "レ" to "re", "ナ" to "na", "イ" to "i"
        )
        val reading = JapaneseFurigana.alignRomaji(line, "ho ka no da re ni mo mi tsu ke ra re na i") {
            dictionaryRomanizations[it].orEmpty()
        }
        assertEquals(listOf("他", "の", "誰", "に", "も", "見", "つ", "け", "ら", "れ", "な", "い"),
            reading.map { line.substring(it.start, it.end) })
        assertEquals("ho ka", reading.first().text)
        assertEquals("ほか", JapaneseFurigana.annotate(line, reading).first().text)
        assertTrue(JapaneseFurigana.alignRomaji(line, "unrelated") {
            dictionaryRomanizations[it].orEmpty()
        }.isEmpty())
    }
    @Test fun annotatesKanjiButKeepsItsKanaEndingInTheOriginal() {
        val line = "未来へ届ける"
        val readings = JapaneseFurigana.annotate(line)
        assertEquals(
            listOf(JapaneseFurigana.Reading(0, 2, "みらい"), JapaneseFurigana.Reading(3, 4, "とど")),
            readings
        )
    }

    @Test fun gatesDictionaryLookupOnKanaEvidence() {
        assertFalse(JapaneseFurigana.isJapanese(listOf("後來", "遠方")))
        assertTrue(JapaneseFurigana.isJapanese(listOf("未来", "へ届ける")))
        assertTrue(JapaneseFurigana.annotate("かなとカナ").isEmpty())
    }

    @Test fun annotatesOdorijiAsPartOfKanjiRun() {
        val readings = JapaneseFurigana.annotate("日々")
        assertEquals(listOf(JapaneseFurigana.Reading(0, 2, "ひび")), readings)
    }

    @Test fun annotatesMultipleKanjiRunsSeparatedByUniqueKana() {
        val readings = JapaneseFurigana.annotate("思い出す")
        assertEquals(
            listOf(
                JapaneseFurigana.Reading(0, 1, "おも"),
                JapaneseFurigana.Reading(2, 3, "だ")
            ),
            readings
        )
    }

    @Test fun alignsLabialNRomanizationFromIcuToProviderRomaji() {
        val line = "心配"
        val reading = JapaneseFurigana.alignRomaji(line, "shin pai") { katakana ->
            if (katakana == "シンパイ") "shimpai" else ""
        }
        assertEquals(listOf(JapaneseFurigana.Reading(0, 2, "shin pai", "シンパイ")), reading)
    }
}
