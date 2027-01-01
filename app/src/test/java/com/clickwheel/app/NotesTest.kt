package com.clickwheel.app

import com.clickwheel.app.meta.NotesFinder.Companion.sameArtist
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Liner notes are only shown when the artist agrees. */
class NotesTest {
    @Test fun sameArtistUnderAnotherCredit() {
        assertTrue(sameArtist("Adam Rogers Quintet", "Adam Rogers"))
        assertTrue(sameArtist("Prokofiev, Scriabin; Sviatoslav Richter", "Sviatoslav Richter"))
        assertTrue(sameArtist("The Band", "Band"))
        assertTrue(sameArtist("U2", "U2"))
        assertTrue(sameArtist("Stéphane Grappelli & Django Reinhardt", "Django Reinhardt feat. Someone"))
    }
    @Test fun someoneElse() {
        assertFalse(sameArtist("Matthew Good Band", "Adam Rogers"))
        assertFalse(sameArtist("Milestone", "Miles Davis"))
        assertFalse(sameArtist("", "Miles Davis"))
        assertFalse(sameArtist("Princess", "Prince"))
    }
}
