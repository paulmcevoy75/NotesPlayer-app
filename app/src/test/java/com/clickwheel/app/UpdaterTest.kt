package com.clickwheel.app

import com.clickwheel.app.data.Updater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun versionsAreComparedByNumber() {
        assertTrue(Updater.newer("7.10", "7.9"))
        assertTrue(Updater.newer("7.1.1", "7.1"))
        assertTrue(Updater.newer("8.0", "7.12.3"))
        assertFalse(Updater.newer("7.1", "7.1"))
        assertFalse(Updater.newer("7.1", "7.1.0"))
        assertFalse(Updater.newer("6.9.1", "7.0"))
    }
}
