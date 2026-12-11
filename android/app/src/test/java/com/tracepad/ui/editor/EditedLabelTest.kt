package com.tracepad.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** The "Edited" line at the top of the editor's More sheet. */
class EditedLabelTest {
    private val zone = ZoneId.of("Africa/Nairobi")
    private val now = Instant.parse("2025-11-20T15:00:00Z") // 18:00 in Nairobi

    private fun label(at: String, is24Hour: Boolean = false) =
        editedLabel(Instant.parse(at), now, zone, is24Hour, Locale.US)

    @Test
    fun todayShowsTheTimeInTheTwelveHourSetting() {
        assertEquals("Edited 10:24 AM", label("2025-11-20T07:24:00Z"))
        assertEquals("Edited 2:05 PM", label("2025-11-20T11:05:00Z"))
    }

    @Test
    fun todayShowsTheTimeInTheTwentyFourHourSetting() {
        assertEquals("Edited 10:24", label("2025-11-20T07:24:00Z", is24Hour = true))
        assertEquals("Edited 14:05", label("2025-11-20T11:05:00Z", is24Hour = true))
    }

    @Test
    fun todayIsTheLocalDayNotTheUtcDay() {
        // 22:30 UTC on Nov 19 is 01:30 on Nov 20 in Nairobi.
        assertEquals("Edited 1:30 AM", label("2025-11-19T22:30:00Z"))
        // 20:59 UTC on Nov 19 is 23:59 on Nov 19 in Nairobi: yesterday.
        assertEquals("Edited Nov 19", label("2025-11-19T20:59:00Z"))
    }

    @Test
    fun earlierThisYearShowsMonthAndDay() {
        assertEquals("Edited Nov 3", label("2025-11-03T09:00:00Z"))
        assertEquals("Edited Jan 1", label("2025-01-01T08:00:00Z"))
    }

    @Test
    fun anOlderYearAddsTheYear() {
        assertEquals("Edited Apr 29, 2024", label("2024-04-29T09:00:00Z"))
        assertEquals("Edited Dec 31, 2024", label("2024-12-31T12:00:00Z"))
    }
}
