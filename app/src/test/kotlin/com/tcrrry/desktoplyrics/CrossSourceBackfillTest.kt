package com.tcrrry.desktoplyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossSourceBackfillTest {
    @Test fun backfillsMissingTranslationAndRomanizationAtPrimaryWordTimestamps() {
        val netEase = DirectLyricsRepository.Result(
            source = "网易云音乐",
            score = 96,
            lyrics = "[00:01.00]君と歩いた\n[00:05.00]未来へ続く",
            wordLyrics = "[1000,2000](1000,1000,0)君と(2000,1000,0)歩いた\n" +
                "[5000,2000](5000,1000,0)未来へ(6000,1000,0)続く"
        )
        val qq = DirectLyricsRepository.Result(
            source = "QQ音乐",
            score = 92,
            lyrics = "[00:01.40]君と 歩いた\n[00:05.35]未来へ 続く",
            translatedLyrics = "[00:01.40]与你同行\n[00:05.35]延续向未来",
            romanizedLyrics = "[00:01.40]kimi to aruita\n[00:05.35]mirai e tsuzuku"
        )

        val enriched = CrossSourceBackfill.enrich(listOf(netEase, qq))
        assertEquals(netEase.wordLyrics, enriched[0].wordLyrics)
        assertEquals("[00:01.000]与你同行\n[00:05.000]延续向未来", enriched[0].translatedLyrics)
        assertEquals("[00:01.000]kimi to aruita\n[00:05.000]mirai e tsuzuku", enriched[0].romanizedLyrics)
    }

    @Test fun rejectsMismatchedTextOrCrossingTimestamps() {
        val primary = DirectLyricsRepository.Result(
            source = "网易云音乐",
            score = 95,
            lyrics = "[00:01.00]Line A\n[00:01.50]Line B"
        )
        val mismatch = DirectLyricsRepository.Result(
            source = "QQ音乐",
            score = 90,
            lyrics = "[00:01.10]Other A\n[00:01.60]Other B",
            translatedLyrics = "[00:01.10]译A\n[00:01.60]译B"
        )
        val crossing = DirectLyricsRepository.Result(
            source = "LRCLIB",
            score = 88,
            lyrics = "[00:01.00]Line B\n[00:01.50]Line A",
            translatedLyrics = "[00:01.00]译B\n[00:01.50]译A"
        )

        val enriched = CrossSourceBackfill.enrich(listOf(primary, mismatch, crossing))
        assertTrue(enriched[0].translatedLyrics.isEmpty())
    }

    @Test fun preservesExistingAuxiliaryTracksWithoutOverwriting() {
        val primary = DirectLyricsRepository.Result(
            source = "网易云音乐",
            score = 96,
            lyrics = "[00:01.00]君のとなり\n[00:05.00]未来へ向かう",
            translatedLyrics = "[00:01.00]在你身旁\n[00:05.00]走向未来"
        )
        val qq = DirectLyricsRepository.Result(
            source = "QQ音乐",
            score = 92,
            lyrics = "[00:01.10]君のとなり\n[00:05.10]未来へ向かう",
            translatedLyrics = "[00:01.10]不应该覆盖\n[00:05.10]也不覆盖",
            romanizedLyrics = "[00:01.10]kimi no tonari\n[00:05.10]mirai e mukau"
        )

        val enriched = CrossSourceBackfill.enrich(listOf(primary, qq))
        assertEquals(primary.translatedLyrics, enriched[0].translatedLyrics)
        assertEquals("[00:01.000]kimi no tonari\n[00:05.000]mirai e mukau", enriched[0].romanizedLyrics)
    }
}
