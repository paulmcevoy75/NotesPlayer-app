package com.clickwheel.app

import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How names are read: which shelf an album goes on, what a folder name says, compilations.
 * Each case here is a real one that went wrong once (Melissa Aldana, Cécile McLorin Salvant, the 🎧 YouTube album…).
 * Run on GitHub with every build (Actions › Build), or in Android Studio: right-click this file › Run.
 */
class LibraryNamesTest {

    // ---------------------------------------------------------------- which artist's shelf

    @Test fun guestGoesUnderTheLeader() {
        assertEquals("Melissa Aldana", Library.artistShelf("Melissa Aldana with Cécile McLorin Salvant"))
        assertEquals("Pablo Held", Library.artistShelf("Pablo Held feat. Nelson Veras"))
    }

    @Test fun leaderAndHerNamedGroupGoUnderTheLeader() {
        assertEquals("Melissa Aldana", Library.artistShelf("Melissa Aldana & Crash Trio"))
    }

    @Test fun leadersGroupGoesUnderTheLeader() {
        assertEquals("Adam Rogers", Library.artistShelf("Adam Rogers Quintet"))
        assertEquals("Kurt Rosenwinkel", Library.artistShelf("Kurt Rosenwinkel Trio"))
    }

    @Test fun groupsThatArentAPersonStayAsTheyAre() {
        assertEquals("Modern Jazz Quartet", Library.artistShelf("Modern Jazz Quartet"))
        assertEquals("Miles Davis", Library.artistShelf("Miles Davis"))
    }

    @Test fun duosKeepTheirOwnShelf() {
        assertEquals("Milt Jackson & John Coltrane", Library.artistShelf("Milt Jackson & John Coltrane"))
    }

    // ---------------------------------------------------------------- file names

    @Test fun dashedFileNames() {
        assertEquals("Tame Impala" to "Borderline", Library.dashedName("Tame Impala - Borderline"))
        assertEquals("Django Reinhardt" to "Minor Swing", Library.dashedName("03 - Django Reinhardt - Minor Swing"))
        assertNull(Library.dashedName("Minor Swing"))
    }

    @Test fun tidyTitles() {
        assertEquals("Minor Swing", Library.tidyTitle("03 Minor Swing.mp3", null))
        assertEquals("Minor Swing", Library.tidyTitle("1-03 Minor Swing.flac", null))
        assertEquals("Borderline", Library.tidyTitle("Tame Impala - Borderline.m4a", "Tame Impala"))
        assertEquals("7 Steps to Heaven", Library.tidyTitle("7 Steps to Heaven.mp3", null, numbered = false))
    }

    @Test fun youTubeClutterIsTakenOut() {
        assertEquals(
            "Wynton Marsalis - Black Codes (From the Underground)",
            NameParser.tidyName("🎧 Wynton Marsalis - Black Codes (From the Underground) - Full Album"),
        )
        assertEquals("Song Title", NameParser.tidyName("Song Title | Official Audio"))
    }

    // ---------------------------------------------------------------- credits and groups

    @Test fun creditsSplitIntoPeople() {
        assertEquals(listOf("Django Reinhardt", "Stéphane Grappelli"), Library.splitCredit("Django Reinhardt avec Stéphane Grappelli"))
        assertEquals(listOf("Django Reinhardt", "Stéphane Grappelli"), Library.splitCredit("Django Reinhardt & Stéphane Grappelli"))
        assertTrue(Library.creditIncludes("Django Reinhardt & Stéphane Grappelli", "Stéphane Grappelli"))
        assertFalse(Library.creditIncludes("Django Reinhardt", "Django Reinhardt"))
    }

    @Test fun theSameGroupHoweverItsSpelled() {
        assertEquals(
            Library.groupKey("The Quintet of the Hot Club of France"),
            Library.groupKey("le Quintette du Hot Club de France"),
        )
    }

    // ---------------------------------------------------------------- compilations

    @Test fun variousArtistsInAnySpelling() {
        listOf("Various Artists", "VA", "V.A.", "Various", "Varios Artistas", "Verschiedene Interpreten", "Artistes Divers")
            .forEach { assertTrue(it, Library.isVarious(it)) }
        listOf("Melissa Aldana", "", null).forEach { assertFalse("$it", Library.isVarious(it)) }
    }

    // ---------------------------------------------------------------- comparing names

    @Test fun accentsAndAmpersandsCompareEqual() {
        assertEquals("cecile mclorin salvant", Text.norm("Cécile McLorin Salvant"))
        assertEquals(Text.norm("Simon and Garfunkel"), Text.norm("Simon & Garfunkel"))
    }
}
