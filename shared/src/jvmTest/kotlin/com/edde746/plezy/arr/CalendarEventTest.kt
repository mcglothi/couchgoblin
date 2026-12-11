package com.edde746.plezy.arr

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fork: calendar JSON stays typed and handles movie calendar dates differently from episode instants. */
class CalendarEventTest {
    private val newYork = TimeZone.of("America/New_York")

    @Test
    fun radarrReleaseDatesKeepTheirCalendarDayAtUtcMidnight() {
        val events = parseCalendarItem(
            Json.parseToJsonElement("""{"id":8,"title":"Film","hasFile":true,"inCinemas":"2026-03-08T00:00:00Z","digitalRelease":"2026-03-09T00:00:00Z","physicalRelease":"2026-03-10T00:00:00Z"}""").jsonObject,
            ArrService.RADARR,
            newYork,
        )
        assertEquals(listOf(CalendarEventKind.CINEMA, CalendarEventKind.DIGITAL, CalendarEventKind.PHYSICAL), events.map { it.kind })
        assertEquals(listOf(LocalDate(2026, 3, 8), LocalDate(2026, 3, 9), LocalDate(2026, 3, 10)), events.map { it.date })
        assertTrue(events.all { it.hasFile })
        assertTrue(events.all { it.instant == null })
        assertEquals(listOf(8, 8, 8), events.map { it.seriesOrMovieId })
    }

    @Test
    fun sonarrAirDateUtcUsesTheDeviceCalendarDateInNewYork() {
        val events = parseCalendarItem(
            Json.parseToJsonElement("""{"id":3,"series":{"id":9,"title":"Show"},"title":"Pilot","seasonNumber":1,"episodeNumber":1,"airDateUtc":"2026-01-02T01:30:00Z","airDate":"2026-01-02","hasFile":false}""").jsonObject,
            ArrService.SONARR,
            newYork,
        )
        val event = events.single()
        assertEquals(LocalDate(2026, 1, 1), event.date)
        assertEquals(CalendarEventKind.SEASON_PREMIERE, event.kind)
        assertEquals("S1 E1 · Pilot", event.subtitle)
        assertFalse(event.hasFile)
        assertEquals(9, event.seriesOrMovieId)
    }

    @Test
    fun sonarrFallsBackToAirDateAndClassifiesFinales() {
        fun event(finale: String) = parseCalendarItem(
            Json.parseToJsonElement("""{"id":4,"series":{"id":10,"title":"Show"},"title":"End","seasonNumber":2,"episodeNumber":10,"airDate":"2026-05-03","finaleType":"$finale"}""").jsonObject,
            ArrService.SONARR,
            newYork,
        ).single()

        assertEquals(LocalDate(2026, 5, 3), event("season").date)
        assertNull(event("season").instant)
        assertEquals(CalendarEventKind.SEASON_FINALE, event("season").kind)
        assertEquals(CalendarEventKind.SERIES_FINALE, event("series").kind)
    }
}
