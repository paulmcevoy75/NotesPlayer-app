package com.clickwheel.app

import com.clickwheel.app.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whole folders, as Android hands them over, run through the real Library.build (tags + folders, nothing online).
 * The Slow Rush, Weezer, Dijon and Django cases are real folders from a phone.
 */
class LibraryFolderTest {
    // On a computer there's no real android.net.Uri to put in a Track, so tracks are made field by field (through
    // the JVM's Unsafe, reached by reflection since Android's test classpath doesn't show it).
    private val unsafeClass = Class.forName("sun.misc.Unsafe")
    private val unsafe = unsafeClass.getDeclaredField("theUnsafe").let { it.isAccessible = true; it.get(null) }
    private fun u(name: String, vararg types: Class<*>) = unsafeClass.getMethod(name, *types)
    private val allocate = u("allocateInstance", Class::class.java)
    private val offset = u("objectFieldOffset", java.lang.reflect.Field::class.java)
    private val putLong = u("putLong", Any::class.java, Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!)
    private val putInt = u("putInt", Any::class.java, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    private val putBoolean = u("putBoolean", Any::class.java, Long::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
    private val putObject = u("putObject", Any::class.java, Long::class.javaPrimitiveType!!, Any::class.java)
    private var nextId = 1L

    /** A file as Android describes it. Untagged files get the folder's name as album and the file name as title, like on a phone. */
    private fun t(
        folder: String, fileName: String, title: String = fileName.substringBeforeLast('.'), artist: String = "",
        album: String = folder.trimEnd('/').substringAfterLast('/'), albumArtist: String = "", trackNo: Int = 0, discNo: Int = 0,
        compilation: Boolean = false, mime: String = "audio/mp4",
    ): Track {
        val tr = allocate.invoke(unsafe, Track::class.java) as Track
        val values = mapOf(
            "id" to nextId++, "fileName" to fileName, "folder" to folder, "title" to title, "artist" to artist,
            "album" to album, "albumArtist" to albumArtist, "trackNo" to trackNo, "discNo" to discNo, "year" to 0,
            "durationMs" to 240_000L, "mime" to mime, "addedAt" to 0L, "compilation" to compilation,
        )
        for ((k, v) in values) {
            val off = offset.invoke(unsafe, Track::class.java.getDeclaredField(k)) as Long
            when (v) {
                is Long -> putLong.invoke(unsafe, tr, off, v)
                is Int -> putInt.invoke(unsafe, tr, off, v)
                is Boolean -> putBoolean.invoke(unsafe, tr, off, v)
                else -> putObject.invoke(unsafe, tr, off, v)
            }
        }
        return tr
    }

    private fun lib(ts: List<Track>, untrusted: Set<Long> = emptySet()) = Library.build(ts, emptySet(), { it.id in untrusted })
    private fun artists(ts: List<Track>) = lib(ts).artists
    private fun albums(ts: List<Track>) = lib(ts).albums.map { "${it.title} / ${it.artist}" }
    private fun titles(ts: List<Track>) = lib(ts).albums.single().tracks.map { it.title }

    // ---------------------------------------------------------------- The Slow Rush (YouTube downloads)

    private val songs = listOf("One More Year", "Instant Destiny", "Borderline", "Posthumous Forgiveness", "Breathe Deeper")
    private val slowRush = "Music/THE SLOW RUSH/"
    private val bSides = "Music/THE SLOW RUSH B-SIDES & REMIXES/"

    @Test fun fileNamesSayTheArtist() =
        assertEquals(listOf("THE SLOW RUSH / Tame Impala"), albums(songs.map { t(slowRush, "Tame Impala - $it.m4a") }))

    @Test fun artistTagThatIsTheAlbumsNameGivesWayToTheFileNames() =
        assertEquals(listOf("Tame Impala"), artists(songs.map { t(slowRush, "Tame Impala - $it.m4a", artist = "THE SLOW RUSH") }))

    @Test fun bSidesFolderIsNotAnArtistCalledTheSlowRush() =
        assertEquals(listOf("Tame Impala"), artists(songs.map { t(bSides, "Tame Impala - $it.m4a") }))

    @Test fun bSidesWithTheAlbumAsArtistTag() =
        assertEquals(listOf("Tame Impala"), artists(songs.map { t(bSides, "Tame Impala - $it.m4a", artist = "THE SLOW RUSH B-SIDES & REMIXES") }))

    @Test fun aSongYouNameAnArtistForGoesUnderThatArtist() {
        val ts = listOf("Actual Proof.mp4", "Movie Scene.mp4", "Some Tune.mp4", "Another.mp4").map { t("Music/Random Music/", it) }
        fun with(vararg who: Pair<Int, String>) = Library.build(ts, emptySet(), edits = who.associate { (i, a) -> ts[i].id to (null to a) })
        val one = with(0 to "Herbie Hancock")
        assertEquals(listOf("Herbie Hancock", "Unknown Artist"), one.artists)
        assertEquals(listOf("Actual Proof"), one.songsOf("Herbie Hancock").map { it.title })
        assertEquals(3, one.albumsOf("Unknown Artist").single().tracks.size)
        assertEquals("nothing is lost", 4, with(0 to "A Person", 1 to "B Person", 2 to "C Person", 3 to "D Person").songs.size)
        // on an album somebody is named for, a guest's name doesn't take the song away
        val album = listOf("Tame Impala - A.m4a", "Tame Impala - B.m4a", "Tame Impala - C.m4a").map { t("Music/Currents/", it) }
        assertEquals(1, Library.build(album, emptySet(), edits = mapOf(album[0].id to (null to "Someone"))).albums.size)
    }

    @Test fun aYouTubeUploaderIsNotTheArtist() {
        fun one(name: String, tag: String) = artists(listOf(t("Music/", name, artist = tag, mime = "video/mp4")))
        assertEquals(listOf("Sonny Rollins"), one("Sonny Rollins Quartet with John Coltrane - Tenor Madness.mp4", "60otaku4").map { Library.artistShelf(it) })
        assertEquals("the tag is in the name", listOf("Adam Rogers"), one("Inner Urge - Adam Rogers.mp4", "Adam Rogers"))
        assertEquals("nothing better than the tag", listOf("60otaku4"), one("Tenor Madness.mp4", "60otaku4"))
    }

    @Test fun nothingSaysWhoItsBy() =
        assertEquals(listOf("Unknown Artist"), artists(songs.map { t(slowRush, "$it.m4a") }))

    @Test fun officialAudioDownloadsGoUnderTheArtistWithCleanTitles() {
        val ts = songs.map { t(slowRush, "Tame Impala - $it (Official Audio).m4a") }
        assertEquals(listOf("Tame Impala"), artists(ts))
        assertEquals(songs.sorted(), titles(ts).sorted())
    }

    // ---------------------------------------------------------------- good tags win

    @Test fun selfTitledAlbumKeepsItsArtist() {
        val w = "Music/Weezer/"
        assertEquals(listOf("Weezer"), artists(listOf("My Name Is Jonas", "Buddy Holly", "Undone").map { t(w, "$it.mp3", it, artist = "Weezer", album = "Weezer", albumArtist = "Weezer") }))
        assertEquals(listOf("Weezer"), artists(listOf("My Name Is Jonas", "Buddy Holly", "Undone").map { t(w, "Weezer - $it.mp3", it, artist = "Weezer", album = "Weezer") }))
    }

    @Test fun taggedAlbumFiledByTagsWhateverTheFolderIsCalled() =
        assertEquals(listOf("Absolutely / Dijon"), albums(listOf("Flying", "Big Mike's", "Rodeo Clown").map { t("Music/Absolutely/", "$it.m4a", it, artist = "Dijon", album = "Absolutely", albumArtist = "Dijon") }))

    @Test fun properlyTaggedAlbum() =
        assertEquals(listOf("Currents / Tame Impala"), albums(listOf("Let It Happen", "Eventually", "The Less I Know").map { t("Music/Tame Impala/Currents/", "$it.mp3", it, artist = "Tame Impala", album = "Currents") }))

    @Test fun tagsBeatTheFolderAbove() =
        assertEquals(listOf("Kind of Blue / Miles Davis"), albums(listOf("So What", "Freddie Freeloader").map { t("Music/Jazz/Kind of Blue/", "$it.mp3", it, artist = "Miles Davis", album = "Kind of Blue") }))

    @Test fun compilationIsVariousArtists() =
        assertEquals(listOf("Jazz Hits / Various Artists"), albums(listOf("A" to "Miles Davis", "B" to "Bill Evans", "C" to "Chet Baker").map { (s, a) ->
            t("Music/Jazz Hits/", "$s.mp3", s, artist = a, album = "Jazz Hits", albumArtist = "Various Artists")
        }))

    @Test fun compilationFlagOnOneArtistsAlbumIsIgnored() =
        assertEquals(listOf("Miles in the Sky / Miles Davis"), albums(listOf("Stuff", "Paraphernalia", "Black Comedy", "Country Son").map {
            t("Music/Miles Davis/Miles in the Sky/", "$it.mp3", it, artist = "Miles Davis", album = "Miles in the Sky", compilation = true)
        }))

    @Test fun variousAlbumArtistOnOneArtistsAlbumIsIgnored() =
        assertEquals(listOf("Blow by Blow / Jeff Beck"), albums(listOf("You Know What I Mean", "She's a Woman", "Freeway Jam").map {
            t("Music/Jeff Beck/Blow by Blow/", "$it.mp3", it, artist = "Jeff Beck", album = "Blow by Blow", albumArtist = "Various Artists", compilation = true)
        }))

    @Test fun differentArtistTagsWithoutACompilationMarkAreUnknownNotVarious() =
        assertEquals(listOf("Miles Smiles / Unknown Artist"), albums(listOf("Orbits" to "Wayne Shorter", "Circle" to "Miles Davis",
            "Freedom Jazz Dance" to "Eddie Harris", "Gingerbread Boy" to "Jimmy Heath").map { (s, a) -> t("Music/Miles Smiles/", "$s.mp3", s, artist = a) }))

    @Test fun compilationFlagWithDifferentArtistsStaysACompilation() =
        assertEquals(listOf("Jazz Hits / Various Artists"), albums(listOf("A" to "Miles Davis", "B" to "Bill Evans", "C" to "Chet Baker").map { (s, a) ->
            t("Music/Jazz Hits/", "$s.mp3", s, artist = a, album = "Jazz Hits", compilation = true)
        }))

    // ---------------------------------------------------------------- track order is never invented (Dijon)

    @Test fun trackTagsGiveTheOrder() {
        val ts = listOf(3 to "Rodeo Clown", 1 to "Flying", 2 to "Big Mike's").map { (n, s) ->
            t("Music/Dijon/Absolutely/", "$s.m4a", s, artist = "Dijon", album = "Absolutely", trackNo = n)
        }
        assertEquals(listOf("Flying", "Big Mike's", "Rodeo Clown"), titles(ts))
    }

    @Test fun numberedFileNamesGiveTheOrderAndAreTidied() {
        val ts = listOf("10 Ten.mp3", "2 Two.mp3", "01 One.mp3").map { t("Music/Somebody/Numbers/", it) }
        assertEquals(listOf("One", "Two", "Ten"), titles(ts))
    }

    @Test fun aLoneNumberInATitleIsNotATrackNumber() {
        val ts = listOf("7 Steps to Heaven.mp3", "Autumn Leaves.mp3", "So What.mp3").map { t("Music/Miles Davis/Mix/", it) }
        assertTrue("7 Steps to Heaven" in titles(ts))
    }

    // ---------------------------------------------------------------- folders: Artist / Album / songs

    @Test fun untaggedAlbumUnderItsArtistsFolder() {
        val ts = listOf("01 Be Above It.mp3", "02 Endors Toi.mp3").map { t("Music/Tame Impala/Lonerism/", it) }
        assertEquals(listOf("Lonerism / Tame Impala"), albums(ts))
        assertEquals(listOf("Be Above It", "Endors Toi"), titles(ts))
    }

    @Test fun discFoldersAreOneAlbum() {
        val ts = listOf(t("Music/Miles Davis/Bitches Brew/CD 2/", "01 Spanish Key.mp3"), t("Music/Miles Davis/Bitches Brew/CD 1/", "01 Pharaoh's Dance.mp3"))
        assertEquals(listOf("Bitches Brew / Miles Davis"), albums(ts))
        assertEquals(listOf("Pharaoh's Dance", "Spanish Key"), titles(ts))
    }

    @Test fun folderNamedArtistDashAlbum() =
        assertEquals(listOf("Absolutely / Dijon"), albums(listOf("Flying.m4a", "Rodeo Clown.m4a").map { t("Music/Dijon - Absolutely/", it) }))

    @Test fun catchAllFolderFilesGoUnderTheirOwnArtists() {
        val l = lib(listOf(t("Download/", "Tame Impala - Borderline.m4a"), t("Download/", "Dijon - Rodeo Clown.m4a")))
        assertEquals(listOf("Dijon", "Tame Impala"), l.artists)
        assertTrue(l.albums.all { it.title == "Singles" })
    }

    @Test fun ownRecordings() =
        assertEquals(listOf("My Recordings"), artists(listOf(t("Music/NotesPlayer Recordings/2026-11-19/", "Take 1.m4a"))))

    // ---------------------------------------------------------------- tags the old engine wrote are ignored

    @Test fun tagsTheOldEngineWroteAreIgnored() {
        val ts = listOf("01 Be Above It.mp3", "02 Endors Toi.mp3").map { t("Music/Tame Impala/Lonerism/", it, "Wrong Title", artist = "Wrong Artist", album = "Wrong Album") }
        val l = lib(ts, untrusted = ts.map { it.id }.toSet())
        assertEquals(listOf("Lonerism / Tame Impala"), l.albums.map { "${it.title} / ${it.artist}" })
        assertEquals(listOf("Be Above It", "Endors Toi"), l.albums.single().tracks.map { it.title })
    }

    // ---------------------------------------------------------------- Django: guests don't split an album

    private val django = listOf("Django Reinhardt", "Django Reinhardt & Stéphane Grappelli", "Quintette du Hot Club de France",
        "Django Reinhardt, Stéphane Grappelli", "Django Reinhardt avec Stéphane Grappelli", "Django Reinhardt")

    @Test fun djangoBoxSetDiscWithMixedCreditsIsOneAlbum() = assertEquals(listOf("The Genius of Django CD 5 / Django Reinhardt"),
        albums(django.mapIndexed { i, a -> t("Music/The Genius of Django/CD 05/", "${i + 1} Song $i.mp3", "Song $i", a, "The Genius of Django CD 5") }))

    @Test fun djangoFolderWithoutAlbumTagIsOneAlbum() = assertEquals(listOf("Djangology / Django Reinhardt"),
        albums(django.mapIndexed { i, a -> t("Music/Django Reinhardt/Djangology/", "${i + 1} - $a - Song $i.mp3", "Song $i", a) }))

    @Test fun boxSetDiscsStayUnderOneArtistWhateverEachDiscsTagSays() {
        // Paul's phone: Music/Genius of Django/The Genius of Django - 18 - Nuages 1…/ – most discs tagged Django
        // Reinhardt, 14–16 "Django Reinhardt, Stephane Grappelli", 12 "Genius of Django"
        val aa = mapOf(10 to "Django Reinhardt", 11 to "Django Reinhardt", 12 to "Genius of Django", 13 to "Django Reinhardt",
            14 to "Django Reinhardt, Stephane Grappelli", 15 to "Django Reinhardt, Stephane Grappelli", 18 to "Django Reinhardt")
        val ts = aa.flatMap { (n, a) ->
            (1..3).map { i -> t("Music/Genius of Django/The Genius of Django - $n - Song $n/", "$i Song.mp3", "Song $n.$i", a, "The Genius of Django $n", albumArtist = a, trackNo = i) }
        }
        val l = lib(ts)
        assertEquals(listOf("Django Reinhardt"), l.artists)
        assertEquals(7, l.albums.size)
        val disc12 = l.albums.single { it.title == "The Genius of Django 12 – Django’s Dream (1947)" }
        assertTrue(disc12.why.contains("like the rest of"))
    }

    private fun disc(n: Int, name: String) = "Music/Genius of Django/The Genius of Django - $n - $name/"

    private fun twoDiscs(second: List<Track>) =
        (1..3).map { i -> t(disc(1, "Les Débuts"), "$i a.mp3", "A$i", "Django Reinhardt", "The Genius of Django 1", trackNo = i) } + second

    private fun LibraryIndex.disc18() = albums.single { it.folder == disc(18, "Nuages 1946") }

    @Test fun setDiscShowsItsOwnTitle() {
        val l = lib(twoDiscs((1..3).map { i -> t(disc(18, "Nuages 1946"), "$i b.mp3", "B$i", "Django Reinhardt", "The Genius of Django 18", trackNo = i) }))
        assertEquals(listOf("The Genius of Django 1 – The Early Years (1934–1935)", "The Genius of Django 18 – Nuages (1951–1953)"), l.albums.map { it.title })
        assertEquals("The Genius of Django 18 – Nuages (1951–1953)", l.disc18().tracks.first().album)
    }

    // ---------------------------------------------------------------- order from the online track list

    private val ace = listOf("Shatter Into Form I", "Shore", "Skeletree", "Mummy", "Take Two", "Wake")

    @Test fun onlineOrderPutsAnUnnumberedAlbumRight() {
        val ts = ace.shuffled(java.util.Random(1)).map { t("Music/Ace/", "$it.m4a", it, "Madison Cunningham", "Ace") }
        assertTrue(Library.orderUnknown(lib(ts).albums.single()))
        val order = ts.associate { it.id to (1 to ace.indexOf(it.title) + 1) }
        val al = Library.build(ts, emptySet(), order = order).albums.single()
        assertEquals(ace, al.tracks.map { it.title })
        assertEquals(false, Library.orderUnknown(al))
    }

    @Test fun onlineOrderKeepsDiscsApartAndPutsExtraSongsLast() {
        val ts = listOf("D2 One" to (2 to 1), "Extra" to null, "D1 Two" to (1 to 2), "D1 One" to (1 to 1)).map { (n, p) -> t("Music/Box/", "$n.mp3", n, "X", "Box Album") to p }
        val order = ts.mapNotNull { (t, p) -> p?.let { t.id to it } }.toMap()
        assertEquals(listOf("D1 One", "D1 Two", "D2 One", "Extra"), Library.build(ts.map { it.first }, emptySet(), order = order).albums.single().tracks.map { it.title })
    }

    @Test fun numberedAlbumsAreNotRechecked() {
        val ts = ace.mapIndexed { i, n -> t("Music/Ace/", "$n.m4a", n, "Madison Cunningham", "Ace", trackNo = i + 1) }
        assertEquals(false, Library.orderUnknown(lib(ts).albums.single()))
        val named = ace.mapIndexed { i, n -> t("Music/Ace2/", "0${i + 1} $n.m4a", artist = "Madison Cunningham", album = "Ace") }
        assertEquals(false, Library.orderUnknown(lib(named).albums.single()))
    }

    @Test fun anotherSetTakesTheDiscTitlesFromItsFolders() {
        val l = lib(listOf(1 to "Early Days", 2 to "On Tour").flatMap { (n, name) -> (1..3).map { i -> t("Music/Box/Great Box - $n - $name/", "$i.mp3", "S$n$i", "Bill Evans", "Great Box $n", trackNo = i) } })
        assertEquals(listOf("Great Box 1 – Early Days", "Great Box 2 – On Tour"), l.albums.map { it.title })
    }

    @Test fun untaggedSetDiscGetsTheSameKindOfTitle() {
        val l = lib(twoDiscs((1..3).map { i -> t(disc(18, "Nuages 1946"), "$i b.mp3") }))
        assertEquals("The Genius of Django 18 – Nuages (1951–1953)", l.disc18().title)
        assertEquals(listOf("Django Reinhardt"), l.artists)
    }

    @Test fun aSongWithAnotherAlbumTagStaysOnItsDisc() {
        val l = lib(twoDiscs((1..4).map { i -> t(disc(18, "Nuages 1946"), "$i b.mp3", "B$i", "Django Reinhardt", if (i == 3) "Djangology" else "The Genius of Django 18", trackNo = i) }))
        assertEquals(listOf("B1", "B2", "B3", "B4"), l.disc18().tracks.map { it.title })
        assertEquals(2, l.albums.size)
    }

    @Test fun discNumberOnOnlySomeSongsDoesntShuffleTheAlbum() {
        val l = lib((1..5).map { i -> t("Music/Django Reinhardt/Nuages/", "x$i.mp3", "S$i", "Django Reinhardt", "Nuages LP", trackNo = i, discNo = if (i % 2 == 0) 18 else 0) })
        assertEquals((1..5).map { "S$it" }, l.albums.single().tracks.map { it.title })
    }

    @Test fun missingTrackTagsUseTheNumbersInsideTheFileNames() {
        val ts = (1..5).map { i -> t(disc(18, "Nuages 1946"), "The Genius of Django - 18 - 0$i ${"edcba"[i - 1]}.mp3", "S$i", "Django Reinhardt", "The Genius of Django 18", trackNo = if (i == 2) 0 else i) }
        assertEquals((1..5).map { "S$it" }, lib(ts).albums.single().tracks.map { it.title })
    }

    @Test fun realTwoDiscAlbumKeepsItsDiscs() {
        val ts = (1..2).flatMap { d -> (1..3).map { i -> t("Music/Miles Davis/Live/", "$d$i.mp3", "D$d-$i", "Miles Davis", "Live LP", trackNo = i, discNo = d) } }.reversed()
        assertEquals(listOf("D1-1", "D1-2", "D1-3", "D2-1", "D2-2", "D2-3"), lib(ts).albums.single().tracks.map { it.title })
    }

    // ---- the real set, as Paul's phone lists it (383 songs; its tags are complete and in order)
    private fun realSet() = javaClass.getResource("/django_set.tsv")!!.readText(Charsets.UTF_8).lines().filter { it.isNotBlank() }.map { l ->
        val f = l.split('\t')
        t(f[0], f[1], f[2], f[3], f[4], albumArtist = f[5], trackNo = f[6].toInt(), discNo = f[7].toInt())
    }

    private fun checkRealSet(untrusted: (Int) -> Boolean) {
        val ts = realSet()
        val l = lib(ts, ts.filterIndexed { i, _ -> untrusted(i) }.map { it.id }.toSet())
        assertEquals(listOf("Django Reinhardt"), l.artists)
        assertEquals(21, l.albumsOf("Django Reinhardt").size)
        assertEquals(383, l.songsOf("Django Reinhardt").size)
        for (al in l.albums) assertEquals(al.title, al.tracks.map { it.t.fileName }.sorted(), al.tracks.map { it.t.fileName })
        assertEquals("The Genius of Django 1 – The Early Years (1934–1935)", l.albums.first().title)
        assertEquals("The Genius of Django 21 – Strings and Winds (1928–1947)", l.albums.last().title)
    }

    @Test fun realSetWithItsTags() = checkRealSet { false }
    @Test fun realSetWithSomeTagsIgnored() = checkRealSet { it % 3 == 0 }
    @Test fun realSetWithEarlyDiscsIgnored() = checkRealSet { it < 200 && it % 5 != 0 }

    @Test fun earlyDiscsByTheQuintetStayWithDjango() {
        val by = listOf("Quintette du Hot Club de France", "Quintette du Hot Club de France", "Quintette du Hot Club de France", "Django Reinhardt", "Django Reinhardt", "Various Artists")
        val ts = by.flatMapIndexed { k, a -> (1..3).map { i -> t(disc(k + 1, "Part $k"), "$i.mp3", "S$k$i", a, "The Genius of Django ${k + 1}", albumArtist = a, trackNo = i) } }
        assertEquals(listOf("Django Reinhardt"), lib(ts).artists)
    }

    // ---------------------------------------------------------------- Why Here?

    @Test fun everySongSaysWhy() {
        val ts = listOf("01 Be Above It.mp3", "02 Endors Toi.mp3").map { t("Music/Tame Impala/Lonerism/", it) }
        val why = lib(ts).why(ts.first().id).joinToString("\n")
        assertTrue(why, why.contains("Album name: the folder's name"))
        assertTrue(why, why.contains("Artist: the folder above"))
        assertTrue(why, why.contains("Position: track 1 (number at the start of the file name)"))
    }
}
