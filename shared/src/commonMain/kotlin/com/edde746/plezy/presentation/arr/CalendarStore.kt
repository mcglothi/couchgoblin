package com.edde746.plezy.presentation.arr

import com.edde746.plezy.arr.ArrClient
import com.edde746.plezy.arr.ArrConnections
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.arr.CalendarEvent
import com.edde746.plezy.arr.CalendarEventKind
import com.edde746.plezy.servers.childScope
import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** Fork: the inclusive start and exclusive end of the six-week calendar grid currently on screen. */
data class CalendarRange(val start: LocalDate, val endExclusive: LocalDate)

/** Fork: pads a month to a Sunday-first 7 × 6 grid so the request exactly covers visible cells. */
fun visibleCalendarRange(month: LocalDate): CalendarRange {
    val first = LocalDate(month.year, month.month, 1)
    // DayOfWeek is Monday-first; shift it once so Sunday has offset zero for this grid.
    val start = first.plus(-((first.dayOfWeek.ordinal + 1) % 7), DateTimeUnit.DAY)
    return CalendarRange(start, start.plus(42, DateTimeUnit.DAY))
}

/** Fork: filters after Sonarr and Radarr merge, preserving their order for both the grid and list. */
fun filterCalendarEvents(events: List<CalendarEvent>, kinds: Set<CalendarEventKind>, missingOnly: Boolean): List<CalendarEvent> =
    events.filter { it.kind in kinds && (!missingOnly || !it.hasFile) }

/** Fork: state owned by the Calendar route, separate from Media Manager's connections and queue overview. */
data class CalendarUiState(
    val month: LocalDate,
    val range: CalendarRange,
    val selectedDay: LocalDate,
    val events: List<CalendarEvent> = emptyList(),
    val connected: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val kinds: Set<CalendarEventKind> = CalendarEventKind.entries.toSet(),
    val missingOnly: Boolean = false,
)

/** Fork: fetches only the displayed calendar grid and replaces it whenever the displayed month changes. */
class CalendarStore(
    private val connections: ArrConnections,
    private val http: HttpClient,
    parent: CoroutineScope,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: Clock = Clock.System,
    private val timeZone: TimeZone = TimeZone.currentSystemDefault(),
) {
    private val scope = parent.childScope()
    private val today: LocalDate get() = clock.now().toLocalDateTime(timeZone).date
    private val initialMonth = today.let { LocalDate(it.year, it.month, 1) }
    private val mutable = MutableStateFlow(CalendarUiState(initialMonth, visibleCalendarRange(initialMonth), today))
    val state = mutable.asStateFlow()
    private var job: Job? = null

    init { refresh() }

    /** Fork: month movement resets selection to a visible day and makes exactly one fresh, padded request. */
    fun changeMonth(by: Int) {
        if (by == 0) return
        val month = state.value.month.plus(by, DateTimeUnit.MONTH)
        val range = visibleCalendarRange(month)
        val selected = today.takeIf { it >= range.start && it < range.endExclusive } ?: LocalDate(month.year, month.month, 1)
        mutable.value = state.value.copy(month = month, range = range, selectedDay = selected)
        refresh()
    }

    /** Fork: Today returns to the device's month even if the remote first opened another month. */
    fun today() {
        val now = today
        val month = LocalDate(now.year, now.month, 1)
        val range = visibleCalendarRange(month)
        mutable.value = state.value.copy(month = month, range = range, selectedDay = now)
        refresh()
    }

    /** Fork: both pointer and D-pad day-cell activation use one selected calendar day. */
    fun selectDay(day: LocalDate) { mutable.value = mutable.value.copy(selectedDay = day) }

    /** Fork: all type filters begin enabled; a missing-only toggle is applied after the kind filter. */
    fun toggle(kind: CalendarEventKind) {
        val current = state.value.kinds
        mutable.value = mutable.value.copy(kinds = if (kind in current) current - kind else current + kind)
    }

    /** Fork: the remote-friendly filter chips switch related event kinds together. */
    fun toggle(kinds: Set<CalendarEventKind>) {
        val current = state.value.kinds
        mutable.value = mutable.value.copy(kinds = if (kinds.all { it in current }) current - kinds else current + kinds)
    }

    /** Fork: leaves loaded events in place while a deliberate refresh is in flight. */
    fun toggleMissingOnly() { mutable.value = mutable.value.copy(missingOnly = !mutable.value.missingOnly) }

    fun refresh() {
        job?.cancel()
        val range = state.value.range
        mutable.value = mutable.value.copy(loading = true, error = null)
        job = scope.launch {
            val results = coroutineScope { ArrService.entries.map { service -> async { load(service, range) } }.map { it.await() } }
            val events = results.flatMap { it.events }.sortedWith(compareBy<CalendarEvent> { it.date }.thenBy { it.instant?.toString().orEmpty() }.thenBy { it.title })
            mutable.value = mutable.value.copy(
                events = events,
                connected = results.any { it.connected },
                loading = false,
                error = results.mapNotNull { it.error }.distinct().joinToString("\n").ifBlank { null },
            )
        }
    }

    private suspend fun load(service: ArrService, range: CalendarRange): CalendarLoad {
        val connection = try { connections.get(service) } catch (e: CancellationException) { throw e } catch (_: Exception) {
            return CalendarLoad(error = T.arr.storageFailed)
        } ?: return CalendarLoad()
        return try {
            CalendarLoad(connected = true, events = ArrClient(http, connection, service, parseDispatcher).calendar(range.start, range.endExclusive, timeZone))
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { CalendarLoad(connected = true, error = T.arr.calendarFailed) }
    }

    /** Fork: route retention owns this child scope, so leaving Calendar cancels its month request. */
    fun close() = scope.cancel()
}

/** Fork: keeps a failed Arr service from hiding calendar events loaded from the other service. */
private data class CalendarLoad(val connected: Boolean = false, val events: List<CalendarEvent> = emptyList(), val error: String? = null)
