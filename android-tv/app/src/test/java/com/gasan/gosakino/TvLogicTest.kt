package com.gasan.gosakino

import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Season
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.ui.TvLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvLogicTest {

    private fun series(id: String, title: String, genres: List<String>, rating: Double = 8.0) =
        Series(
            id = id, title = title, year = 2026, genres = genres, rating = rating,
            description = "",
            seasons = listOf(
                Season(
                    1,
                    listOf(
                        Episode("$id-e1", 1, 1, "Серия 1", 40, "https://example.com/1.m3u8"),
                        Episode("$id-e2", 1, 2, "Серия 2", 40, "https://example.com/2.m3u8"),
                    )
                )
            ),
        )

    private val catalog = listOf(
        series("a", "Ёлка в городе", listOf("Комедия"), 7.5),
        series("b", "Неоновый город", listOf("Драма", "Триллер"), 8.7),
    )

    @Test fun searchIgnoresCaseAndYo() {
        assertEquals(listOf("a"), TvLogic.search(catalog, "елка").map { it.id })
        assertEquals(listOf("b"), TvLogic.search(catalog, "ТРИЛЛЕР").map { it.id })
        assertEquals(2, TvLogic.search(catalog, "  ").size)
    }

    @Test fun seekClampsToBounds() {
        assertEquals(0L, TvLogic.clampSeek(5_000, -10_000, 100_000))
        assertEquals(99_000L, TvLogic.clampSeek(95_000, 10_000, 100_000))
        assertEquals(20_000L, TvLogic.clampSeek(10_000, 10_000, 0))
    }

    @Test fun nextEpisodeStopsAtEnd() {
        val s = catalog[0]
        assertEquals("a-e2", TvLogic.nextEpisode(s, s.allEpisodes[0])?.id)
        assertNull(TvLogic.nextEpisode(s, s.allEpisodes[1]))
    }

    @Test fun seekStepGrowsWithHold() {
        assertEquals(10_000L, TvLogic.seekStepMs(0))
        assertEquals(30_000L, TvLogic.seekStepMs(10))
        assertEquals(60_000L, TvLogic.seekStepMs(30))
    }
}
