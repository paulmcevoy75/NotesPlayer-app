package com.clickwheel.app

import com.clickwheel.app.Duplicates.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicatesTest {
    private fun f(id: Long, title: String, album: String, size: Long, ms: Long = 200_000, songs: Int = 10, name: String = "$title.mp3", artist: String = "Miles Davis") =
        Item(id, name, "Music/$album/", title, artist, album, album, ms, size, songs)

    @Test fun identicalFilesKeepTheOneOnTheFullAlbum() {
        val items = listOf(f(1, "So What", "Download", 500, songs = 1), f(2, "So What", "Kind of Blue", 500), f(3, "Blue in Green", "Kind of Blue", 500))
        val g = Duplicates.find(items, mapOf(1L to "a", 2L to "a", 3L to "b")).single()
        assertTrue(g.exact)
        assertEquals(listOf(2L, 1L), g.items.map { it.id })
    }

    @Test fun sameSizeAloneIsNotACopy() =
        assertEquals(0, Duplicates.find(listOf(f(1, "A", "X", 500), f(2, "B", "Y", 500)), emptyMap()).size)

    @Test fun sameSongInAnotherFileIsOnlyASuggestion() {
        val g = Duplicates.find(listOf(f(1, "So What", "Kind of Blue", 900), f(2, "So what", "Best Of", 500, ms = 201_000), f(3, "So What", "Live", 700, ms = 540_000)), emptyMap()).single()
        assertEquals(false, g.exact)
        assertEquals(setOf(1L, 2L), g.items.map { it.id }.toSet())
    }

    @Test fun twoTakesOnOneAlbumAreNotCopies() {
        assertEquals(0, Duplicates.find(listOf(f(1, "Confessin'", "Django 1", 500, name = "02 Confessin.mp3"), f(2, "Confessin'", "Django 1", 510, name = "09 Confessin.mp3")), emptyMap()).size)
        val copy = Duplicates.find(listOf(f(1, "Dinah", "Django 1", 500, name = "Dinah (1).mp3"), f(2, "Dinah", "Django 1", 510, name = "Dinah.mp3")), emptyMap()).single()
        assertEquals(2L, copy.keep.id)
    }

    @Test fun oneCopyAlwaysStaysAndTakesOver() {
        val g = Duplicates.find(listOf(f(1, "A", "X", 500, songs = 9), f(2, "A", "Y", 500), f(3, "A", "Z", 500, songs = 1)), mapOf(1L to "a", 2L to "a", 3L to "a"))
        assertEquals(setOf(1L, 3L), Duplicates.safe(g, setOf(1L, 2L, 3L)))
        assertEquals(mapOf(1L to 2L, 3L to 2L), Duplicates.heirs(g, setOf(1L, 3L)))
        assertEquals(0, Duplicates.without(g, setOf(1L, 3L)).size)
    }

    @Test fun aKeptExactCopyCanStillBeTheSameSongAsAnother() {
        val items = listOf(f(1, "A", "X", 500, songs = 1), f(2, "A", "Y", 500, songs = 5), f(3, "A", "Z", 800, songs = 9))
        val g = Duplicates.find(items, mapOf(1L to "a", 2L to "a"))
        assertEquals(listOf(true, false), g.map { it.exact })
        assertEquals(mapOf(1L to 3L, 2L to 3L), Duplicates.heirs(g, setOf(1L, 2L)))
        // ticking every copy anywhere still leaves one
        assertTrue(listOf(1L, 2L, 3L).any { it !in Duplicates.safe(g, setOf(1L, 2L, 3L)) })
    }
}
