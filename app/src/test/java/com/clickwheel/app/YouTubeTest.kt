package com.clickwheel.app

import com.clickwheel.app.meta.AlbumLookup.FileIn
import com.clickwheel.app.meta.YouTube
import com.clickwheel.app.meta.YouTubeNames
import com.clickwheel.app.meta.YouTubeNames.Item
import com.clickwheel.app.meta.YouTubeNames.Vid
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTest {
    private fun v(title: String, channel: String, sec: Int = 0, id: String = title.hashCode().toString()) = Vid(id, title, channel, sec * 1000L)
    private fun items(vararg l: Vid) = l.mapIndexed { i, x -> Item(i + 1, x) }

    @Test fun whoAVideoIsBy() {
        assertEquals("Miles Davis" to "Two Bass Hit", YouTubeNames.credit(v("Two Bass Hit", "Miles Davis - Topic")))
        assertEquals("Tame Impala" to "Borderline", YouTubeNames.credit(v("Tame Impala - Borderline (Official Audio)", "somebody42")))
        assertEquals("Miles Davis" to "Milestones", YouTubeNames.credit(v("Milestones - Miles Davis", "MilesDavisVEVO")))
        // an uploader is never the artist
        assertNull(YouTubeNames.credit(v("Tenor Madness", "60otaku4")).first)
    }

    @Test fun aPlaylistBecomesAnAlbum() {
        val r = YouTubeNames.album("x", "Miles Davis - Milestones [Full Album] (1958)", items(
            v("Dr. Jackle - Miles Davis", "jazzfan", 348), v("Sid's Ahead - Miles Davis", "jazzfan", 781), v("Two Bass Hit - Miles Davis", "jazzfan", 311)), "Milestones")!!
        assertEquals("Miles Davis", r.artist); assertEquals("Milestones", r.title); assertEquals("1958", r.year)
        assertEquals(listOf("Dr. Jackle", "Sid's Ahead", "Two Bass Hit"), r.tracks.map { it.title })
        // nobody named anywhere
        assertNull(YouTubeNames.album("x", "nice music", items(v("One", "a"), v("Two", "b"), v("Three", "c")), "Nice"))
    }

    @Test fun somebodysOwnListLendsOnlyItsSongs() {
        val r = YouTubeNames.album("x", "music for cooking", items(v("Scriabin Sonata", "Sviatoslav Richter - Topic", 700), v("Prokofiev Sonata", "Sviatoslav Richter - Topic", 900)), "Richter Recital")!!
        assertEquals("Sviatoslav Richter", r.artist); assertEquals("Richter Recital", r.title)
    }

    @Test fun onlyTheSameRecordingsCount() {
        val files = listOf(FileIn(1, "Two Bass Hit", 311_400), FileIn(2, "Dr Jackle", 348_200), FileIn(3, "Sids Ahead", 780_600))
        fun list(vararg sec: Int) = YouTubeNames.album("x", "Miles Davis - Milestones", items(
            v("Dr. Jackle", "Miles Davis - Topic", sec[0]), v("Sid's Ahead", "Miles Davis - Topic", sec[1]), v("Two Bass Hit", "Miles Davis - Topic", sec[2])), "Milestones")!!
        val p = YouTubeNames.fitting("Milestones", files, listOf(list(348, 781, 311))).single()
        assertEquals(mapOf(1L to 3, 2L to 1, 3L to 2), p.map.mapValues { it.value.no })
        // the same names, played somewhere else
        assertTrue(YouTubeNames.fitting("Milestones", files, listOf(list(402, 655, 290))).isEmpty())
    }

    @Test fun aLooseSongNeedsItsExactLengthAndOneArtist() {
        val topic = v("Tenor Madness", "Sonny Rollins - Topic", 736)
        assertEquals("Sonny Rollins" to "Tenor Madness", YouTubeNames.songOf("Tenor Madness", 735_600, listOf(topic, v("Some Kid - Tenor Madness", "kid", 736))))
        assertNull(YouTubeNames.songOf("Tenor Madness", 700_000, listOf(topic)))
        assertNull(YouTubeNames.songOf("Tenor Madness", 735_600, listOf(v("A Band - Tenor Madness", "x", 736), v("Other People - Tenor Madness", "y", 735))))
    }

    @Test fun whereAFileCameFrom() {
        assertEquals("UL3E5aCQlG0", YouTubeNames.idIn("Richter plays Scriabin [UL3E5aCQlG0].mp3"))
        assertEquals("UL3E5aCQlG0", YouTubeNames.idIn("Richter plays Scriabin-UL3E5aCQlG0.m4a"))
        assertNull(YouTubeNames.idIn("Blade Runner-Soundtracks.mp3"))
        assertNull(YouTubeNames.idIn("Two Bass Hit.mp3"))
        val wide = "WXXX https://www.youtube.com/watch?v=UL3E5aCQlG0".toByteArray(Charsets.UTF_16LE)
        assertEquals(listOf("UL3E5aCQlG0"), YouTubeNames.idsIn(wide + ByteArray(4) + "TPE1".toByteArray()))
        assertTrue(YouTubeNames.isOf("03 Two Bass Hit.mp3", v("Miles Davis - Two Bass Hit (Official Audio)", "x")))
        assertFalse(YouTubeNames.isOf("03 Two Bass Hit.mp3", v("Subscribe to my cooking show", "x")))
    }

    /** Answers in the shape YouTube's documentation gives. */
    private val web = HashMap<String, Pair<Int, String>>()
    private val asked = ArrayList<String>()
    private var until = 0L
    private fun tube(key: String = "k") = YouTube({ u -> asked += u; web.entries.firstOrNull { u.contains(it.key) }?.value ?: (404 to "{}") }, { key }, { until }, { until = it })

    @Test fun searchesPlaylistsAndReadsTheirSongs() = runBlocking {
        web["/search?"] = 200 to """{"items":[{"id":{"kind":"youtube#playlist","playlistId":"PL1"},"snippet":{"title":"Miles Davis - Milestones &amp; more","channelTitle":"fan"}}]}"""
        web["/playlistItems?"] = 200 to """{"items":[
            {"snippet":{"title":"Dr. Jackle","position":0,"videoOwnerChannelTitle":"Miles Davis - Topic","resourceId":{"videoId":"aaaaaaaaaaa"}}},
            {"snippet":{"title":"Deleted video","position":1,"resourceId":{"videoId":"bbbbbbbbbbb"}}},
            {"snippet":{"title":"Two Bass Hit","position":2,"videoOwnerChannelTitle":"Miles Davis - Topic","resourceId":{"videoId":"ccccccccccc"}}}]}"""
        web["/videos?"] = 200 to """{"items":[{"id":"aaaaaaaaaaa","contentDetails":{"duration":"PT5M48S"}},{"id":"ccccccccccc","contentDetails":{"duration":"PT5M11S"}}]}"""
        val r = tube().albums("Milestones").single()
        assertEquals("Miles Davis", r.artist)
        assertEquals(listOf(1 to 348_000L, 3 to 311_000L), r.tracks.map { it.no to it.ms })
        assertEquals(1, asked.count { "/search?" in it })
    }

    @Test fun stopsForTheDayWhenTheSearchesAreUsedUp() = runBlocking {
        web["/search?"] = 403 to """{"error":{"code":403,"errors":[{"reason":"quotaExceeded"}]}}"""
        val t = tube()
        assertTrue(t.albums("Milestones").isEmpty()); assertTrue(t.paused)
        val n = asked.size; t.songs("Tenor Madness"); assertEquals(n, asked.size)
        assertTrue(until > System.currentTimeMillis() && until <= System.currentTimeMillis() + 25 * 3_600_000L)
    }

    @Test fun withoutAKeyNothingIsSearched() = runBlocking {
        val t = tube("")
        assertTrue(t.albums("Milestones").isEmpty()); assertTrue(t.songs("Tenor Madness").isEmpty()); assertTrue(asked.isEmpty())
    }
}
