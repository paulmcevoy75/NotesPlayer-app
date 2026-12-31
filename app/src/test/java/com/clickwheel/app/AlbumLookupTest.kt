package com.clickwheel.app

import com.clickwheel.app.meta.AlbumLookup
import com.clickwheel.app.meta.AlbumLookup.FileIn
import com.clickwheel.app.meta.AlbumLookup.RelTrack
import com.clickwheel.app.meta.AlbumLookup.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Find Albums Online: reading folder names and choosing the right release (folders from Paul's phone). */
class AlbumLookupTest {
    private fun rel(id: String, title: String, artist: String, vararg songs: Pair<String, Int>) =
        Release(id, title, artist, "2000", songs.mapIndexed { i, (s, sec) -> RelTrack(1, i + 1, s, sec * 1000L) })

    private fun files(vararg songs: Pair<String, Int>) = songs.mapIndexed { i, (s, sec) -> FileIn(i + 1L, s, sec * 1000L) }

    @Test fun folderNameIsSearchedWithoutEmojiOrEditionWords() {
        assertEquals("wynton marsalis black codes from the underground", AlbumLookup.searchText("🎧 Wynton Marsalis Black Codes (From the Underground)"))
        assertEquals("now he sings now he sobs", AlbumLookup.searchText("Now He Sings, Now He Sobs (Expanded Edition)"))
        assertEquals("milestones", AlbumLookup.searchText("Milestones (Mono)"))
    }

    @Test fun artistAndAlbumRunTogetherInTheFolderName() {
        val good = AlbumLookup.nameScore("Kurt Rosenwinkel Trio Angels Around", "Angels Around", "Kurt Rosenwinkel Trio")
        val bad = AlbumLookup.nameScore("Kurt Rosenwinkel Trio Angels Around", "Around the World", "Someone Else")
        assertTrue("$good", good >= 0.9)
        assertTrue("$good vs $bad", good > bad + 0.3)
        assertTrue(AlbumLookup.nameScore("John Patitucci Brooklyn Adam Rogers", "Brooklyn", "John Patitucci") >= 0.8)
        assertTrue(AlbumLookup.nameScore("🎧 Wynton Marsalis Black Codes (From the Underground)", "Black Codes (From the Underground)", "Wynton Marsalis") >= 0.95)
    }

    @Test fun songNamesPickTheRightAlbumAmongSameTitles() {
        val fs = files("01 Sight" to 300, "02 Kind Folk" to 280, "03 Ever After" to 400)
        val right = rel("a", "Sight", "Some Trio", "Sight" to 301, "Kind Folk" to 279, "Ever After" to 402)
        val wrong = rel("b", "Sight", "A Rock Band", "Intro" to 60, "Eyes" to 200, "Outro" to 90)
        val picks = AlbumLookup.rank("Sight", fs.map { it.copy(name = Library.tidyTitle(it.name + ".mp3", null)) }, listOf(wrong, right))
        assertEquals("a", picks.first().release.id)
        assertFalse(picks.any { it.release.id == "b" })
    }

    @Test fun eachFileGetsItsTrackByName() {
        val fs = files("Black Codes" to 380, "For Wee Folks" to 300, "Delfeayo's Dilemma" to 350)
        val r = rel("w", "Black Codes (From the Underground)", "Wynton Marsalis",
            "Black Codes" to 381, "For Wee Folks" to 301, "Delfeayo's Dilemma" to 351)
        val p = AlbumLookup.rank("🎧 Wynton Marsalis Black Codes (From the Underground)", fs.reversed(), listOf(r)).single()
        assertEquals(mapOf(1L to 1, 2L to 2, 3L to 3), p.map.mapValues { it.value.no })
    }

    @Test fun trackNumberedFilesMatchInOrderOnlyWhenTheLengthsAgree() {
        val fs = files("Track 01" to 200, "Track 02" to 300, "Track 03" to 250)
        val same = rel("s", "Open House", "Someone", "A" to 201, "B" to 299, "C" to 252)
        val other = rel("o", "Open House", "Someone Else", "A" to 500, "B" to 90, "C" to 700)
        val picks = AlbumLookup.rank("Open House", fs, listOf(other, same))
        assertEquals(listOf("s"), picks.map { it.release.id })
        assertEquals(3, picks.single().map.size)
    }

    @Test fun expandedEditionPrefersTheReleaseWithAllTheSongs() {
        val songs = listOf("Steps" to 380, "Matrix" to 400, "Now He Sings, Now He Sobs" to 420, "Now He Beats the Drum" to 300, "The Law of Falling and Catching Up" to 150, "Windows" to 380)
        val fs = files(*songs.toTypedArray())
        val lp = rel("lp", "Now He Sings, Now He Sobs", "Chick Corea", *songs.take(5).toTypedArray())
        val cd = rel("cd", "Now He Sings, Now He Sobs", "Chick Corea", *songs.toTypedArray())
        assertEquals("cd", AlbumLookup.rank("Now He Sings, Now He Sobs (Expanded Edition)", fs, listOf(lp, cd)).first().release.id)
    }

    @Test fun nothingFitsNothingSuggested() {
        val fs = files("Kind Folk" to 280, "Ever After" to 400)
        val r = rel("x", "Greatest Hits", "Pop Star", "Hit One" to 200, "Hit Two" to 210)
        assertTrue(AlbumLookup.rank("Random Music", fs, listOf(r)).isEmpty())
    }

    @Test fun searchesUseTheSongNamesToo() {
        val q = AlbumLookup.queries("Sight", files("Kind Folk" to 1, "Track 02" to 1, "Ever After" to 1))
        assertEquals(listOf("recording", "recording", "release", "release"), q.map { it.first })
        assertTrue(q.toString(), q.any { it.second.contains("recording:(kind AND folk)") })
    }

    @Test fun everyWordOfTheNameHasToBeThere() {
        val q = AlbumLookup.queries("Miles Davis Milestones", files("Two Bass Hit" to 1)).first()
        assertEquals("release" to "(release:miles OR artist:miles) AND (release:davis OR artist:davis) AND (release:milestones OR artist:milestones)", q)
    }

    private val milestones = listOf("Dr. Jackle" to 347, "Sid's Ahead" to 777, "Two Bass Hit" to 311, "Milestones" to 343, "Billy Boy" to 432, "Straight, No Chaser" to 638)

    @Test fun aClearMatchStopsTheSearch() = kotlinx.coroutines.runBlocking {
        val right = rel("m", "Milestones", "Miles Davis", *milestones.toTypedArray())
        var searches = 0; var fetches = 0
        val picks = AlbumLookup.find("Miles Davis Milestones", files(*milestones.toTypedArray()),
            search = { _, _ -> searches++; listOf(right.copy(tracks = emptyList(), trackCount = 6), rel("x", "Milestones", "Miles Davis", "Other" to 1)) },
            fetch = { r -> fetches++; if (r.id == "m") right else r })
        assertEquals("m", picks.first().release.id)
        assertEquals(1 to 1, searches to fetches)
    }

    @Test(expected = java.io.IOException::class) fun noAnswerIsNotTheSameAsNotFound() {
        kotlinx.coroutines.runBlocking { AlbumLookup.find("Milestones", files("Two Bass Hit" to 1), search = { _, _ -> throw java.io.IOException("busy") }, fetch = { it }) }
    }

    @Test fun orderComesOnlyFromASureMatch() {
        val fs = files(*milestones.sortedBy { it.first }.toTypedArray())
        val r = rel("m", "Milestones", "Miles Davis", *milestones.toTypedArray())
        val order = AlbumLookup.orderFrom(fs, AlbumLookup.rank("Miles Davis Milestones", fs, listOf(r)))!!
        assertEquals(milestones.map { it.first }, fs.sortedBy { order[it.id]!!.second }.map { it.name })
        // half the songs aren't on it
        val half = rel("h", "Milestones", "Miles Davis", *milestones.take(3).toTypedArray())
        assertEquals(null, AlbumLookup.orderFrom(fs, AlbumLookup.rank("Miles Davis Milestones", fs, listOf(half))))
    }

    // ---------------------------------------------------------------- loose songs and videos

    private fun song(t: String, a: String, sec: Int = 0) = AlbumLookup.SongCand(t, a, sec * 1000L)

    @Test fun looseSongNeedsBothArtistAndTitleInItsName() {
        val name = AlbumLookup.songName("Wynton Marsalis Black Codes [dQw4w9WgXcQ].mp3")
        assertEquals("Wynton Marsalis Black Codes", name)
        val c = AlbumLookup.bestSong(name, 381_000, false, listOf(song("Black Codes", "Wynton Marsalis", 381), song("Black Codes", "Someone Else", 381)))
        assertEquals("Wynton Marsalis", c?.artist)
        // the title alone never decides who it's by
        assertEquals(null, AlbumLookup.bestSong("Autumn Leaves", 300_000, false, listOf(song("Autumn Leaves", "Bill Evans", 300))))
    }

    @Test fun songLengthMustAgreeButNotForLiveVideos() {
        val c = listOf(song("So What", "Miles Davis", 562))
        assertEquals(null, AlbumLookup.bestSong("Miles Davis So What", 120_000, false, c))
        assertEquals("Miles Davis", AlbumLookup.bestSong("Miles Davis So What live in Stockholm 1960", 900_000, true, c)?.artist)
    }

    @Test fun liveVideoGoesUnderTheArtistAndKeepsItsName() {
        val name = AlbumLookup.songName("Kurt Rosenwinkel Trio - Live at Jazzbaltica 2009 (HD).mp4")
        val a = AlbumLookup.artistAtStart(name, listOf("Kurt Rosenwinkel", "Kurt Rosenwinkel Trio", "Live"))
        assertEquals("Kurt Rosenwinkel Trio", a)
        assertEquals("Live at Jazzbaltica 2009", AlbumLookup.withoutArtist(name, a!!))
        // one-word names are too risky to go by
        assertEquals(null, AlbumLookup.artistAtStart("Shakti Live 1976", listOf("Shakti")))
    }

    // ---- names as they are on Paul's phone

    private val monoFiles = files("Billy Boy (Mono Version)" to 432, "Dr. Jekyll (Mono Version)" to 345, "Miles (Milestones)" to 345,
        "Sid's Ahead (Mono Version)" to 779, "Straight, No Chaser (Mono Version)" to 638, "Two Bass Hit (Mono Version)" to 312)

    @Test fun editionWordsInSongNamesAreNotSearchedFor() {
        val q = AlbumLookup.queries("Milestones (Mono)", monoFiles)
        assertTrue(q.toString(), q.none { "mono" in it.second || "version" in it.second })
        assertTrue(q.toString(), q.any { it.first == "recording" && "bass AND hit" in it.second })
    }

    @Test fun whatYouTypedLeadsTheSearch() {
        val q = AlbumLookup.queries("Miles Davis Milestones", monoFiles, by = "Miles Davis")
        assertEquals("release" to "release:milestones AND artist:miles AND artist:davis", q.first())
        assertTrue(q[1].toString(), q[1].first == "recording" && q[1].second.endsWith("artist:miles AND artist:davis"))
        assertTrue(q.size > AlbumLookup.queries("Miles Davis Milestones", monoFiles).size)
    }

    @Test fun theArtistMostSongsNameIsOnlyAHintWhenEnoughOfThemDo() {
        assertEquals("Miles Davis", AlbumLookup.likelyArtist(listOf("Miles Davis", "Dr. Jekyll", "Miles Davis", "Unknown Artist", "Straight No Chaser", "Unknown Artist")))
        assertEquals(null, AlbumLookup.likelyArtist(listOf("A", "B", "C", "Unknown Artist", "Unknown Artist")))
        assertEquals(null, AlbumLookup.likelyArtist(List(20) { "Artist $it" } + listOf("Miles Davis", "Miles Davis")))
    }

    @Test fun aGuestInTheFileNameDoesntHideTheSong() {
        val r = rel("a", "Ace", "Madison Cunningham", "Shore" to 331, "Wake" to 257, "Mummy" to 246)
        val (_, map) = AlbumLookup.match(files("Mummy" to 246, "Shore" to 331, "Wake ft. Fleet Foxes" to 257), r)
        assertEquals(listOf(3, 1, 2), listOf(1L, 2L, 3L).map { map[it]?.no })
    }

    @Test fun bareNamesKeepWhatMatters() {
        assertEquals("Wake", AlbumLookup.bare("Wake ft. Fleet Foxes"))
        assertEquals("Two Bass Hit", AlbumLookup.bare("Two Bass Hit (Mono Version)"))
        assertEquals("Loving Cup (Alternate Take)", AlbumLookup.bare("Loving Cup (Alternate Take)"))
        assertEquals("(Mono Version)", AlbumLookup.bare("(Mono Version)"))
    }

    // ---- iTunes first, MusicBrainz as the backup

    @Test fun itunesIsAskedInPlainWords() {
        assertEquals("album" to "miles davis milestones", AlbumLookup.itunesQueries("Miles Davis Milestones (Mono)", monoFiles, by = "Miles Davis").first())
        // a very short name is looked for with one of its songs first
        assertEquals("song", AlbumLookup.itunesQueries("Milestones (Mono)", monoFiles).first().first)
        assertTrue(AlbumLookup.itunesQueries("🎧", monoFiles).isEmpty())
    }

    @Test fun storeNamesLoseTheirEditionWords() {
        assertEquals("Let It Bleed", AlbumLookup.withoutEdition("Let It Bleed (Remastered 2019)"))
        assertEquals("Some Girls", AlbumLookup.withoutEdition("Some Girls (Deluxe Edition with Bonus Video) [2011 Remaster]"))
        assertEquals("Milestones", AlbumLookup.withoutEdition("Milestones - EP"))
        assertEquals("In Europe (Live)", AlbumLookup.withoutEdition("In Europe (Live)"))
        assertEquals("Wake" to "Madison Cunningham feat. Fleet Foxes", AlbumLookup.splitGuest("Wake (feat. Fleet Foxes)", "Madison Cunningham"))
        assertEquals("Two Bass Hit" to "Miles Davis",
            AlbumLookup.splitGuest("Two Bass Hit (feat. John Coltrane, Red Garland & Philly Joe Jones) [Mono Version]", "Miles Davis"))
    }

    @Test fun anEndingEverySongSharesIsLeftOut() {
        val live = " (Live In Cook County Jail/1970)"
        val r = rel("b", "Live in Cook County Jail", "B.B. King", "Worry, Worry$live" to 1, "Sweet Sixteen$live" to 1, "The Thrill Is Gone$live" to 1)
        assertEquals(listOf("Worry, Worry", "Sweet Sixteen", "The Thrill Is Gone"), AlbumLookup.withoutSharedEnding(r.tracks).map { it.title })
        val one = rel("o", "X", "Y", "A (Live)" to 1, "B" to 1, "C" to 1)
        assertEquals(one.tracks, AlbumLookup.withoutSharedEnding(one.tracks))
    }

    @Test fun anAlbumMayBeKnownByItsSubtitle() {
        assertTrue(AlbumLookup.nameScore("Joe Henderson Musings for Miles", "So Near, So Far (Musings for Miles)", "Joe Henderson") >= 0.8)
        assertTrue(AlbumLookup.nameScore("Kurt Rosenwinkel Trio Angels Around", "Something Else (Another Name)", "Kurt Rosenwinkel Trio") < 0.5)
    }

    // ---- YouTube downloads: the songs' names and lengths say which album it is

    private val richter = files("Prokofiev 4 Pieces, Op. 32 1. Danza" to 162, "Prokofiev Visions Fugitives, Op. 22 8. Commodo" to 89,
        "Prokofiev Visions Fugitives, Op. 22 3. Allegretto" to 73, "Prokofiev Piano Sonata No. 6, Op. 82 2. Allegretto" to 228, "Scriabin Vers la flamme, Op. 72" to 410)
    private val master = rel("master", "Richter - The Master, Vol. 3", "Sviatoslav Richter",
        "Vers la flamme, Op. 72" to 410, "2. Allegretto" to 228, "3. Allegretto" to 73, "8. Comodo" to 89, "1. Danza" to 162)
    private fun bySongs(vararg on: AlbumLookup.Release) = kotlinx.coroutines.runBlocking {
        AlbumLookup.findBySongs("Prokofiev Scriabin Piano Works", richter,
            { q -> on.flatMap { r -> r.tracks.filter { t -> AlbumLookup.words(t.title).any { it.length > 3 && it in q.split(' ') } }.map { AlbumLookup.Hit(r, it.title, it.ms) } } }, { it })
    }

    @Test fun anAlbumIsFoundByItsSongsWhateverTheFolderIsCalled() {
        val other = rel("other", "Scriabin: Piano Works", "Someone Else", "Vers la flamme, Op. 72" to 350, "3. Allegretto" to 80, "2. Allegretto" to 250, "1. Danza" to 140, "8. Comodo" to 70)
        val p = bySongs(other, master)
        assertEquals("master", p.first().release.id)
        assertTrue(AlbumLookup.sure(p.first(), richter.size))
        assertEquals(listOf(5, 4, 3, 2, 1), richter.map { p.first().map.getValue(it.id).no })
        assertTrue("the same pieces by someone else aren't it", bySongs(other).isEmpty())
    }

    @Test fun aMovementKeepsTheNameOfItsWork() {
        assertEquals("Prokofiev: 4 Pieces, Op. 32: 1. Danza", AlbumLookup.keepWork("Prokofiev: 4 Pieces, Op. 32: 1. Danza", "1. Danza"))
        assertEquals("Borderline", AlbumLookup.keepWork("Tame Impala Borderline Official Audio 2020", "Borderline"))
    }

    @Test fun aSongNameAloneNeedsTheExactLengthAndNoRival() {
        val hh = song("Actual Proof", "Herbie Hancock", 580)
        assertEquals("Herbie Hancock", AlbumLookup.songByLength("Actual Proof", 580_400, listOf(hh, song("Actual Proof", "Someone", 300)))?.artist)
        assertEquals(null, AlbumLookup.songByLength("Actual Proof", 580_400, listOf(hh, song("Actual Proof", "Someone", 581))))
        assertEquals(null, AlbumLookup.songByLength("Actual Proof live in Paris", 580_400, listOf(hh)))
    }

    private val mFiles = files(*milestones.toTypedArray())
    private val mPick = AlbumLookup.rank("Miles Davis Milestones", mFiles, listOf(rel("m", "Milestones", "Miles Davis", *milestones.toTypedArray())))
    private fun busy(): List<AlbumLookup.Pick> = throw java.io.IOException("busy")
    private fun both(sureOnly: Boolean = false, a: suspend () -> List<AlbumLookup.Pick>, b: suspend () -> List<AlbumLookup.Pick>) =
        kotlinx.coroutines.runBlocking { AlbumLookup.firstThenBackup("Miles Davis Milestones", mFiles, false, sureOnly, a, b) }

    @Test fun theBackupIsOnlyAskedWhenNeeded() {
        assertEquals("m", both(a = { mPick }, b = { error("not needed") }).first().release.id)
        assertEquals("m", both(a = { emptyList() }, b = { mPick }).first().release.id)
        assertEquals("m", both(a = { busy() }, b = { mPick }).first().release.id)
    }

    @Test fun aBusySourceIsNeverNotFound() {
        val half = AlbumLookup.rank("Miles Davis Milestones", mFiles, listOf(rel("h", "Milestones", "Miles Davis", *milestones.take(4).toTypedArray())))
        assertEquals("h", both(a = { half }, b = { busy() }).first().release.id)
        assertTrue(runCatching { both(sureOnly = true, a = { half }, b = { busy() }) }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { both(a = { busy() }, b = { emptyList() }) }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { both(a = { busy() }, b = { busy() }) }.exceptionOrNull() is java.io.IOException)
    }
}
