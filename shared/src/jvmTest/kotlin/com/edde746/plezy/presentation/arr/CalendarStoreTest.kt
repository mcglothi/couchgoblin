package com.edde746.plezy.presentation.arr

import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.arr.CalendarEvent
import com.edde746.plezy.arr.CalendarEventKind
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: the month grid's pure sizing and post-merge filters stay stable without an Arr server. */
class CalendarStoreTest {
    @Test
    fun visibleMonthIsPaddedToAFullSundayFirstSixWeekGrid() {
        val range = visibleCalendarRange(LocalDate(2026, 1, 1))
        assertEquals(LocalDate(2025, 12, 28), range.start)
        assertEquals(LocalDate(2026, 2, 8), range.endExclusive)
    }

    @Test
    fun filtersApplyKindsAndMissingOnlyAfterMerge() {
        val date = LocalDate(2026, 1, 5)
        val events = listOf(
            CalendarEvent(1, ArrService.SONARR, CalendarEventKind.EPISODE, "Downloaded episode", null, date, null, true, 1),
            CalendarEvent(2, ArrService.SONARR, CalendarEventKind.SEASON_PREMIERE, "Missing premiere", null, date, null, false, 1),
            CalendarEvent(3, ArrService.RADARR, CalendarEventKind.CINEMA, "Missing film", null, date, null, false, 3),
        )
        assertEquals(listOf(2), filterCalendarEvents(events, setOf(CalendarEventKind.SEASON_PREMIERE), missingOnly = false).map { it.id })
        assertEquals(listOf(2, 3), filterCalendarEvents(events, CalendarEventKind.entries.toSet(), missingOnly = true).map { it.id })
    }
}
