package com.clickwheel.app

import com.clickwheel.app.data.Listening
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class ListeningTest {
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) = Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis
    private fun e(kind: Char, t: Long, album: String) = Listening.Entry(kind, t, 0, album, "Someone", album, "key-$album")

    @Test fun fullAlbumsAreCountedMonthByMonth() {
        val months = Listening.byMonth(listOf(
            e('A', at(2026, 12, 1, 0, 0), "Ace"), e('A', at(2026, 12, 31, 23, 59), "Ace"), e('A', at(2026, 12, 20), "Milestones"),
            e('T', at(2026, 12, 21), "Nighthawks"), e('A', at(2027, 1, 1, 0, 0), "Milestones"), e('A', at(2025, 12, 5), "Ace"),
        ))
        assertEquals(listOf(at(2027, 1, 1, 0), at(2026, 12, 1, 0), at(2025, 12, 1, 0)), months.map { it.start })
        assertEquals(listOf("Ace" to 2, "Milestones" to 1), months[1].albums.map { it.last.album to it.times })
        assertEquals(listOf(1, 3, 1), months.map { it.listens })
        assertEquals(listOf(0, 1, 0), months.map { it.songs.size })
    }

    private fun song(t: Long, id: Long, album: String) = Listening.Entry('T', t, id, "Song $id", "Someone", album, "key-$album")

    @Test fun songsOfAFullAlbumAreNotSingleTracks() {
        // song 1 is logged half-way, before the album's start is noted; the album ends at 12:30
        val full = Listening.Entry('A', at(2027, 1, 5, 12, 30), 0, "Ace", "Someone", "Ace", "key-Ace", since = at(2027, 1, 5, 12, 4))
        val es = listOf(song(at(2027, 1, 3), 1, "Ace"), song(at(2027, 1, 5, 12, 2), 1, "Ace"), song(at(2027, 1, 5, 12, 10), 2, "Ace"),
            song(at(2027, 1, 5, 12, 20), 9, "Milestones"), full, song(at(2027, 1, 6), 2, "Ace"), song(at(2027, 1, 7), 2, "Ace"), song(at(2026, 12, 7), 2, "Ace"))
        val (jan, dec) = Listening.byMonth(es)
        assertEquals(listOf(2L to 2, 9L to 1, 1L to 1), jan.songs.map { it.last.trackId to it.times })
        assertEquals(1, jan.listens)
        assertEquals(listOf(2L to 1), dec.songs.map { it.last.trackId to it.times })
        assertEquals("January 2027\n  Full albums\n    1×  Ace – Someone\n  Single tracks\n    2×  Song 2 – Someone\n    1×  Song 9 – Someone\n    1×  Song 1 – Someone\n",
            Listening.monthText(jan))
    }

    @Test fun nothingHeardMeansNoMonths() = assertEquals(0, Listening.byMonth(emptyList()).size)
}
