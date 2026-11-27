package com.nexa.tube

import com.nexa.tube.data.Community
import com.nexa.tube.data.parseChapters
import com.nexa.tube.ui.screens.groupNumber
import com.nexa.tube.util.formatDuration
import com.nexa.tube.util.parseDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline checks of the pure helpers (no network). */
class OfflineTest {
    @Test fun durations() {
        assertEquals(0, parseDuration(null))
        assertEquals(65, parseDuration("1:05"))
        assertEquals(3723, parseDuration("1:02:03"))
        assertEquals("1:05", formatDuration(65))
        assertEquals("1:02:03", formatDuration(3723))
    }

    @Test fun donateNumberGrouping() {
        assertEquals("01920-363264", groupNumber("01920363264"))
        assertEquals("0161-9268-5013", groupNumber("016192685013"))
    }

    @Test fun chapters() {
        val c = parseChapters("Intro\n0:00 Start\n1:30 Middle part\n10:05 End\n")
        assertEquals(3, c.size)
        assertEquals(0, c[0].startSec); assertEquals(90, c[1].startSec); assertEquals(605, c[2].startSec)
        assertEquals("Middle part", c[1].title)
        assertTrue(parseChapters("no chapters here 1:00 only one").isEmpty())
    }

    @Test fun lrc() {
        val l = Community.parseLrc("[00:01.50] first\n[00:10.00]second\n[01:00.25] third")
        assertEquals(3, l.size)
        assertEquals(1500L, l[0].timeMs)
        assertEquals("second", l[1].text.trim())
        assertEquals(60250L, l[2].timeMs)
    }
}
