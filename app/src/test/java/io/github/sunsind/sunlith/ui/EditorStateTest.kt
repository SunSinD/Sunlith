package io.github.sunsind.sunlith.ui

import io.github.sunsind.sunlith.R
import io.github.sunsind.sunlith.data.DeviceCalendar
import io.github.sunsind.sunlith.data.EventDraft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorStateTest {
    @Test
    fun textOnlyEditPreservesSecondsAndSecondOccurrenceOfRepeatedDstHour() {
        val zone = ZoneId.of("America/Toronto")
        val draft = EventDraft(calendarId = 1, title = "Original",
            startMillis = Instant.parse("2026-11-01T06:30:45.123Z").toEpochMilli(),
            endMillis = Instant.parse("2026-11-01T07:30:45.123Z").toEpochMilli(),
            timeZone = zone.id)
        val saved = EditorState.from(draft, zone).copy(title = "Changed").toDraft(zone)
        assertEquals(draft.startMillis, saved.startMillis)
        assertEquals(draft.endMillis, saved.endMillis)
    }

    @Test
    fun changingStartDateRetainsExactEventLength() {
        val zone = ZoneId.of("America/Toronto")
        val draft = EventDraft(calendarId = 1, title = "Original",
            startMillis = Instant.parse("2026-11-04T14:30:45Z").toEpochMilli(),
            endMillis = Instant.parse("2026-11-04T16:00:45Z").toEpochMilli(),
            timeZone = zone.id)
        val state = EditorState.from(draft, zone)
        val saved = state.withStartDate(state.startDate.plusDays(1)).toDraft(zone)
        assertEquals(draft.startMillis + 86_400_000L, saved.startMillis)
        assertEquals(draft.endMillis - draft.startMillis, saved.endMillis - saved.startMillis)
    }

    @Test
    fun textTheCalendarWouldRejectIsReportedWithATranslatedProblem() {
        val zone = ZoneId.of("America/Toronto")
        val state = EditorState.from(EventDraft(calendarId = 1, title = "Original",
            startMillis = Instant.parse("2026-11-04T14:30:00Z").toEpochMilli(),
            endMillis = Instant.parse("2026-11-04T16:00:00Z").toEpochMilli(),
            timeZone = zone.id), zone)
        val writable = listOf(DeviceCalendar(1, "Calendar", "Account", 0, writable = true, visible = true, local = false))
        assertNull(state.copy(title = "x".repeat(1000) + " ").problem(writable))
        assertEquals(R.string.editor_too_long, state.copy(title = "x".repeat(1001)).problem(writable))
        assertEquals(R.string.editor_too_long, state.copy(notes = "x".repeat(100_001)).problem(writable))
        assertEquals(R.string.editor_too_long, state.copy(location = "x".repeat(10_001)).problem(writable))
    }

    @Test
    fun repeatEndIsTheLocalDateOfAUtcUntilAndTheWrittenDateOtherwise() {
        val zone = ZoneId.of("America/Toronto")
        assertEquals(LocalDate.of(2026, 3, 12), repeatUntilDate("  20260313t035959z  ", allDay = false, zone))
        assertEquals(LocalDate.of(2026, 3, 13), repeatUntilDate(" 20260313 ", allDay = true, zone))
        assertEquals(LocalDate.of(2026, 3, 12), repeatUntilDate("20260313T035959Z", allDay = false, zone))
        assertEquals(LocalDate.of(2026, 3, 13), repeatUntilDate("20260313T040000Z", allDay = false, zone))
        assertEquals(LocalDate.of(2026, 3, 13), repeatUntilDate("20260313T000000Z", allDay = true, zone))
        assertEquals(LocalDate.of(2026, 3, 13), repeatUntilDate("20260313T000000", allDay = false, zone))
        assertEquals(LocalDate.of(2026, 3, 13), repeatUntilDate("20260313", allDay = false, zone))
        assertNull(repeatUntilDate("soon", allDay = false, zone))
    }

    @Test
    fun validationChecksTheOriginalDescriptionThatWillBeSaved() {
        val zone = ZoneId.of("America/Toronto")
        val writable = listOf(DeviceCalendar(1, "Calendar", "Account", 0, writable = true, visible = true, local = false))
        listOf("x".repeat(99_985) + "\r\n\r\n[sunlith:todo]", "x".repeat(99_973) + "\n\n[sunlith:todo]\n\n[sunlith:todo]").forEach { description ->
            val draft = EventDraft(calendarId = 1, title = "Original", description = description,
                startMillis = 0, endMillis = 3_600_000, timeZone = zone.id)
            val state = EditorState.from(draft, zone).copy(title = "Changed")
            assertEquals(description, state.toDraft(zone).description)
            assertEquals(R.string.editor_too_long, state.problem(writable))
            val shortened = state.copy(notes = "Short notes")
            assertNull(shortened.problem(writable))
            assertEquals("Short notes\n\n[sunlith:todo]", shortened.toDraft(zone).description)
        }
    }
}
