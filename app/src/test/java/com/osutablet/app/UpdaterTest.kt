package com.osutablet.app

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdaterTest {
    @Test fun parsesVersionJson() {
        val i = Updater.parse("""{"versionCode": 4, "versionName": "4.0", "notes": "새 기능"}""")
        assertEquals(4, i.code); assertEquals("4.0", i.name); assertEquals("새 기능", i.notes)
    }

    @Test fun missingNotesAreEmpty() = assertEquals("", Updater.parse("""{"versionCode": 5}""").notes)
}
