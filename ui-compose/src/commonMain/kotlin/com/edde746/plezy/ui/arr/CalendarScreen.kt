package com.edde746.plezy.ui.arr

import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.arr.CalendarEvent
import com.edde746.plezy.arr.CalendarEventKind
import com.edde746.plezy.presentation.arr.CalendarUiState
import com.edde746.plezy.presentation.arr.filterCalendarEvents
import com.edde746.plezy.presentation.arr.visibleCalendarRange
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.PlezyChip
import com.edde746.plezy.ui.components.PlezySurface
import com.edde746.plezy.ui.components.ScreenHeader
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.ui.adaptive.LocalWindowLayout
import com.edde746.plezy.ui.focus.RestoreFocus
import com.edde746.plezy.ui.focus.enterSelected
import com.edde746.plezy.ui.focus.rememberFocus
import com.edde746.plezy.ui.focus.rememberFocusMemory
import com.edde746.plezy.ui.navigation.statusBarOverlap
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** Fork: a D-pad-first, standalone Sonarr/Radarr month calendar, kept separate from Media Manager. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CalendarScreen(app: AppSession) {
    val store = remember(app) { app.calendar(Route.Calendar) } ?: return
    val state by store.state.collectAsState()
    val memory = rememberFocusMemory()
    // Fork: the day opened full screen (a day cell pressed), its events in large type.
    var opened by remember { mutableStateOf<LocalDate?>(null) }
    val dimens = LocalPlezyDimens.current
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val visible = filterCalendarEvents(state.events, state.kinds, state.missingOnly)
    val selected = visible.filter { it.date == state.selectedDay }
    val upcoming = visible.filter { it.date >= today && it.date < today.plus(14, DateTimeUnit.DAY) }
    Column(Modifier.fillMaxSize().padding(top = statusBarOverlap).layoutProbe("calendar", reportsFocus = false)) {
        ScreenHeader(T.arr.calendarTitle, onBack = app.navigator::back, contentTitle = true) {
            val pinned by app.sidebarShortcutIds.collectAsState()
            CalendarHeaderActions(memory, SidebarShortcut.CALENDAR.name in pinned, app::toggleSidebarShortcut, store::changeMonth, store::today)
        }
        CalendarFilters(state, memory, store::toggle, store::toggleMissingOnly, dimens.screenPadding)
        if (state.loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        when {
            !state.loading && !state.connected -> CalendarEmptyConnection(app, memory, dimens.screenPadding)
            !state.loading && visible.isEmpty() -> Text(T.arr.noCalendarEvents, color = PlezyColors.TextMuted, modifier = Modifier.padding(dimens.screenPadding))
            else -> BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = dimens.screenPadding, vertical = 12.dp)) {
                val grid: @Composable (Modifier) -> Unit = { modifier ->
                    CalendarGrid(state.month, state.selectedDay, today, visible, memory, store::selectDay, { opened = it }, modifier)
                }
                val list: @Composable (Modifier) -> Unit = { modifier ->
                    CalendarEventList(state.selectedDay, today, selected, upcoming, memory, modifier)
                }
                if (maxWidth >= 720.dp) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(dimens.gutter)) {
                        grid(Modifier.weight(0.55f).fillMaxHeight())
                        list(Modifier.weight(0.45f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)) {
                        grid(Modifier.fillMaxWidth())
                        list(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
    // Fork: a day cell is always present once connected, so return focus after overlay and navigation changes.
    RestoreFocus(memory, ready = !state.loading, fallback = if (state.connected) "calendar.day.${state.selectedDay}" else "calendar.manager")
    opened?.let { day ->
        CalendarDayOverlay(day, today, visible, onDay = { next -> opened = next; store.selectDay(next) }, onClose = { opened = null })
    }
}

/** Fork: month navigation remains in the screen header, before the day grid in D-pad order. */
@Composable
private fun RowScope.CalendarHeaderActions(memory: com.edde746.plezy.ui.focus.FocusMemory, calendarPinned: Boolean, toggleShortcut: (SidebarShortcut) -> Unit, changeMonth: (Int) -> Unit, today: () -> Unit) {
    PlezyChip(T.arr.previousMonth, false, { changeMonth(-1) }, Modifier.rememberFocus(memory, "calendar.previous").layoutProbe("calendar.previous"))
    PlezyChip(T.arr.today, false, today, Modifier.rememberFocus(memory, "calendar.today").layoutProbe("calendar.today"))
    PlezyChip(T.arr.nextMonth, false, { changeMonth(1) }, Modifier.rememberFocus(memory, "calendar.next").layoutProbe("calendar.next"))
    PlezyChip(T.arr.pinCalendarSidebar, calendarPinned, { toggleShortcut(SidebarShortcut.CALENDAR) }, Modifier.rememberFocus(memory, "calendar.pinSidebar").layoutProbe("calendar.pinSidebar"))
}

/** Fork: filters group events as the TV-facing labels describe, while the store keeps the underlying kinds typed. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CalendarFilters(state: CalendarUiState, memory: com.edde746.plezy.ui.focus.FocusMemory, toggle: (Set<CalendarEventKind>) -> Unit, missing: () -> Unit, padding: androidx.compose.ui.unit.Dp) {
    val tv = setOf(CalendarEventKind.EPISODE)
    val premieres = setOf(CalendarEventKind.SEASON_PREMIERE, CalendarEventKind.SEASON_FINALE, CalendarEventKind.SERIES_FINALE)
    FlowRow(Modifier.padding(horizontal = padding), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CalendarFilterChip(T.arr.tv, tv, state, memory, toggle, "tv")
        CalendarFilterChip(T.arr.premieresFinales, premieres, state, memory, toggle, "premieres")
        CalendarFilterChip(T.arr.cinema, setOf(CalendarEventKind.CINEMA), state, memory, toggle, "cinema")
        CalendarFilterChip(T.arr.digital, setOf(CalendarEventKind.DIGITAL), state, memory, toggle, "digital")
        CalendarFilterChip(T.arr.physical, setOf(CalendarEventKind.PHYSICAL), state, memory, toggle, "physical")
        PlezyChip(T.arr.missingOnly, state.missingOnly, missing, Modifier.rememberFocus(memory, "calendar.missing").layoutProbe("calendar.missing"))
    }
}

/** Fork: one group chip controls one or more calendar event kinds without encoding category strings. */
@Composable
private fun CalendarFilterChip(label: String, kinds: Set<CalendarEventKind>, state: CalendarUiState, memory: com.edde746.plezy.ui.focus.FocusMemory, toggle: (Set<CalendarEventKind>) -> Unit, probe: String) {
    PlezyChip(label, kinds.all { it in state.kinds }, { toggle(kinds) }, Modifier.rememberFocus(memory, "calendar.filter.$probe").layoutProbe("calendar.filter.$probe"))
}

/** Fork: a disconnected calendar directs viewers to the only screen that can connect Arr services. */
@Composable
private fun CalendarEmptyConnection(app: AppSession, memory: com.edde746.plezy.ui.focus.FocusMemory, padding: androidx.compose.ui.unit.Dp) {
    Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(T.arr.calendarNotConnected, color = PlezyColors.TextMuted)
        PlezyButton(T.arr.openMediaManager, { app.navigator.navigate(Route.Arr()) }, Modifier.rememberFocus(memory, "calendar.manager").layoutProbe("calendar.manager"))
    }
}

/** Fork: shows all forty-two visible days; day cells remain keyboard and remote focus targets outside the month too. */
@Composable
private fun CalendarGrid(month: LocalDate, selected: LocalDate, today: LocalDate, events: List<CalendarEvent>, memory: com.edde746.plezy.ui.focus.FocusMemory, onSelect: (LocalDate) -> Unit, onOpen: (LocalDate) -> Unit, modifier: Modifier) {
    val range = visibleCalendarRange(month)
    val byDay = events.groupBy { it.date }
    // Fork: Left from events returns to the day that opened them, not the row beside the event.
    Column(modifier.enterSelected(memory, { "calendar.day.$selected" }, enabled = LocalWindowLayout.current.formFactor == FormFactor.TV).layoutProbe("calendar.grid", reportsFocus = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(monthLabel(month), style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth()) { sundayFirstDays.forEach { day -> Text(dayLabel(day), style = MaterialTheme.typography.labelSmall, color = PlezyColors.TextMuted, modifier = Modifier.weight(1f), maxLines = 1) } }
        repeat(6) { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(7) { weekday ->
                    val day = range.start.plus(week * 7 + weekday, DateTimeUnit.DAY)
                    CalendarDay(day, month, selected, today, byDay[day].orEmpty(), memory, onSelect, onOpen, Modifier.weight(1f))
                }
            }
        }
        CalendarLegend()
    }
}

/** Fork: each day uses at most three kind-coloured dots, with a count for events beyond that compact summary. */
@Composable
private fun CalendarDay(day: LocalDate, month: LocalDate, selected: LocalDate, today: LocalDate, events: List<CalendarEvent>, memory: com.edde746.plezy.ui.focus.FocusMemory, onSelect: (LocalDate) -> Unit, onOpen: (LocalDate) -> Unit, modifier: Modifier) {
    val currentMonth = day.month == month.month && day.year == month.year
    val color = when {
        day == selected -> PlezyColors.AccentRest
        day == today -> PlezyColors.SurfaceHighest
        else -> PlezyColors.SurfaceHigh
    }
    PlezySurface({ onSelect(day); onOpen(day) }, modifier.onFocusChanged { if (it.isFocused) onSelect(day) }.heightIn(min = 44.dp).rememberFocus(memory, "calendar.day.$day").layoutProbe("calendar.day.$day"), color = color, grows = false) {
        // Fork: number and dots share one line so six weeks plus the legend fit a TV screen.
        Row(Modifier.padding(horizontal = 6.dp, vertical = 5.dp).then(if (currentMonth) Modifier else Modifier.alpha(0.5f)), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(day.day.toString(), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                events.map { it.kind }.distinct().take(3).forEach { kind -> Box(Modifier.size(6.dp).background(kindColor(kind), CircleShape)) }
                if (events.size > 3) Text("+${events.size - 3}", style = MaterialTheme.typography.labelSmall, color = PlezyColors.MutedContent)
            }
        }
    }
}

/** Fork: the legend makes calendar dots readable at TV distance without putting titles in every day cell. */
@Composable
private fun CalendarLegend() {
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CalendarEventKind.entries.forEach { kind ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(kindColor(kind), CircleShape))
                Text(kindLabel(kind), style = MaterialTheme.typography.labelSmall, color = PlezyColors.TextMuted)
            }
        }
    }
}

/** Fork: selected-day details and the next fortnight share one focusable, poster-free event row treatment. */
@Composable
private fun CalendarEventList(selectedDay: LocalDate, today: LocalDate, selected: List<CalendarEvent>, upcoming: List<CalendarEvent>, memory: com.edde746.plezy.ui.focus.FocusMemory, modifier: Modifier) {
    val list = rememberLazyListState()
    // Fork: a new day shows its own top, wherever the list had been scrolled.
    LaunchedEffect(selectedDay) { list.scrollToItem(0) }
    LazyColumn(modifier = modifier.layoutProbe("calendar.events", reportsFocus = false), state = list, contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("selected.title") { Text(selectedDateLabel(selectedDay, today), style = MaterialTheme.typography.titleLarge) }
        if (selected.isEmpty()) item("selected.empty") { Text(T.arr.noEvents, color = PlezyColors.TextMuted) }
        items(selected, key = { "selected.${eventKey(it)}" }) { CalendarEventRow(it, memory, "selected") }
        item("upcoming.title") { Text(T.arr.upcoming, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp)) }
        if (upcoming.isEmpty()) item("upcoming.empty") { Text(T.arr.noCalendarEvents, color = PlezyColors.TextMuted) }
        items(upcoming, key = { "upcoming.${eventKey(it)}" }) { CalendarEventRow(it, memory, "upcoming") }
    }
}

/** Fork: calendar entries stay poster-less and compact while still giving a remote a full focus target. */
@Composable
private fun CalendarEventRow(event: CalendarEvent, memory: com.edde746.plezy.ui.focus.FocusMemory, section: String) {
    PlezySurface({}, Modifier.fillMaxWidth().rememberFocus(memory, "calendar.$section.${eventKey(event)}").layoutProbe("calendar.$section.${eventKey(event)}"), grows = false, color = PlezyColors.SurfaceHigh) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(kindColor(event.kind), CircleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(event.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(event.subtitle, if (event.service == ArrService.SONARR) event.instant?.toLocalDateTime(TimeZone.currentSystemDefault())?.time?.let(::timeLabel) else kindLabel(event.kind)).joinToString(" · "), color = PlezyColors.MutedContent, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(if (event.hasFile) T.arr.downloaded else T.arr.missing, style = MaterialTheme.typography.labelSmall, color = if (event.hasFile) PlezyColors.Success else PlezyColors.Warning)
        }
    }
}

/** Fork: high-contrast, colorblind-friendly calendar colours shared by the grid, legend and list rows. */
private object CalendarColors {
    val Episode = Color(0xFF5B9BF0)
    val SeasonPremiere = Color(0xFF4CC38A)
    val SeasonFinale = Color(0xFFF0B429)
    val SeriesFinale = Color(0xFFF0605B)
    val Cinema = Color(0xFFB07CF0)
    val Digital = Color(0xFF3CC8C8)
    val Physical = Color(0xFFE879B9)
}

private fun kindColor(kind: CalendarEventKind): Color = when (kind) {
    CalendarEventKind.EPISODE -> CalendarColors.Episode
    CalendarEventKind.SEASON_PREMIERE -> CalendarColors.SeasonPremiere
    CalendarEventKind.SEASON_FINALE -> CalendarColors.SeasonFinale
    CalendarEventKind.SERIES_FINALE -> CalendarColors.SeriesFinale
    CalendarEventKind.CINEMA -> CalendarColors.Cinema
    CalendarEventKind.DIGITAL -> CalendarColors.Digital
    CalendarEventKind.PHYSICAL -> CalendarColors.Physical
}

/** Fork: labels originate in T rather than leaking Arr's raw event values into the UI. */
private fun kindLabel(kind: CalendarEventKind): String = when (kind) {
    CalendarEventKind.EPISODE -> T.arr.episode
    CalendarEventKind.SEASON_PREMIERE -> T.arr.seasonPremiere
    CalendarEventKind.SEASON_FINALE -> T.arr.seasonFinale
    CalendarEventKind.SERIES_FINALE -> T.arr.seriesFinale
    CalendarEventKind.CINEMA -> T.arr.cinema
    CalendarEventKind.DIGITAL -> T.arr.digital
    CalendarEventKind.PHYSICAL -> T.arr.physical
}

/** Fork: weekday headers have localized resources and a Sunday-first grid matching the padded store range. */
private fun dayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.SUNDAY -> T.arr.sunday
    DayOfWeek.MONDAY -> T.arr.monday
    DayOfWeek.TUESDAY -> T.arr.tuesday
    DayOfWeek.WEDNESDAY -> T.arr.wednesday
    DayOfWeek.THURSDAY -> T.arr.thursday
    DayOfWeek.FRIDAY -> T.arr.friday
    DayOfWeek.SATURDAY -> T.arr.saturday
}

/** Fork: the header order matches visibleCalendarRange's Sunday-first padded rows. */
private val sundayFirstDays = listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)

/** Fork: this numeric fallback stays compact on TV while month navigation is otherwise labeled accessibly. */
private fun monthLabel(month: LocalDate): String = "${month.month.name.lowercase().replaceFirstChar { it.titlecase() }} ${month.year}"
private fun selectedDateLabel(date: LocalDate, today: LocalDate): String {
    val dateLabel = "${longDayLabel(date.dayOfWeek)}, ${date.month.name.lowercase().replaceFirstChar { it.titlecase() }} ${date.day}"
    return if (date == today) "${T.arr.today} · $dateLabel" else dateLabel
}
private fun longDayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.SUNDAY -> T.arr.sundayLong
    DayOfWeek.MONDAY -> T.arr.mondayLong
    DayOfWeek.TUESDAY -> T.arr.tuesdayLong
    DayOfWeek.WEDNESDAY -> T.arr.wednesdayLong
    DayOfWeek.THURSDAY -> T.arr.thursdayLong
    DayOfWeek.FRIDAY -> T.arr.fridayLong
    DayOfWeek.SATURDAY -> T.arr.saturdayLong
}
private fun timeLabel(time: kotlinx.datetime.LocalTime): String = "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
private fun eventKey(event: CalendarEvent): String = "${event.service.id}.${event.id}.${event.kind}.${event.date}"

/**
 * Fork: a pressed day full screen: every event with its synopsis in large type, readable from the couch. Down walks the
 * events, Left and Right go to the previous and next day, Back closes.
 */
@Composable
private fun CalendarDayOverlay(day: LocalDate, today: LocalDate, events: List<CalendarEvent>, onDay: (LocalDate) -> Unit, onClose: () -> Unit) {
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    val dayEvents = events.filter { it.date == day }
    val scroll = androidx.compose.foundation.rememberScrollState()
    LaunchedEffect(day) { scroll.scrollTo(0); withFrameNanos { }; first.requestFocus() }
    com.edde746.plezy.ui.components.TopOverlay(focus = first, onBack = onClose) {
        Box(
            Modifier.fillMaxSize().background(PlezyColors.Background).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { onDay(day.plus(-1, DateTimeUnit.DAY)); true }
                    Key.DirectionRight -> { onDay(day.plus(1, DateTimeUnit.DAY)); true }
                    else -> false
                }
            }.layoutProbe("calendar.dayOverlay"),
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 64.dp, vertical = 40.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(selectedDateLabel(day, today), style = MaterialTheme.typography.displaySmall, modifier = Modifier.weight(1f))
                    Text("◀ ▶", style = MaterialTheme.typography.titleMedium, color = PlezyColors.TextMuted)
                }
                if (dayEvents.isEmpty()) {
                    PlezySurface({}, Modifier.fillMaxWidth().focusRequester(first), grows = false, color = PlezyColors.SurfaceHigh) {
                        Text(T.arr.noEvents, style = MaterialTheme.typography.headlineSmall, color = PlezyColors.TextMuted, modifier = Modifier.padding(24.dp))
                    }
                }
                dayEvents.forEachIndexed { index, event ->
                    PlezySurface({}, Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier).layoutProbe("calendar.dayOverlay.${eventKey(event)}"), grows = false, color = PlezyColors.SurfaceHigh) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.size(14.dp).background(kindColor(event.kind), CircleShape))
                                Text(event.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                                Text(if (event.hasFile) T.arr.downloaded else T.arr.missing, style = MaterialTheme.typography.titleMedium, color = if (event.hasFile) PlezyColors.Success else PlezyColors.Warning)
                            }
                            val time = if (event.service == ArrService.SONARR) event.instant?.toLocalDateTime(TimeZone.currentSystemDefault())?.time?.let(::timeLabel) else null
                            Text(listOfNotNull(kindLabel(event.kind), event.subtitle, time).joinToString(" · "), style = MaterialTheme.typography.titleLarge, color = PlezyColors.TextMuted)
                            event.overview?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
                        }
                    }
                }
            }
        }
    }
}

