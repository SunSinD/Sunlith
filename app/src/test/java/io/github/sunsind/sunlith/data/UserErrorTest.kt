package io.github.sunsind.sunlith.data

import io.github.sunsind.sunlith.R
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UserErrorTest {
    @Test
    fun argumentFormattingKeepsEnglishMessagesForConnectors() {
        val failure = UserError(R.string.error_reminder_count, "This calendar allows at most %d reminders per event.", 5)
        assertEquals("This calendar allows at most 5 reminders per event.", failure.message)
        assertEquals(R.string.error_reminder_count, failure.resource)
        assertEquals(listOf(5), failure.arguments.toList())
        assertEquals("100% invalid", UserError(R.string.error_event_edit, "100% invalid").message)
    }

    @Test
    fun invalidAndOversizedImportsCarryResourcesAndLimits() {
        fun failure(text: String) = assertThrows(UserError::class.java) {
            IcsCodec.parse(ByteArrayInputStream(text.toByteArray()))
        }
        assertEquals(R.string.error_ics_invalid, failure("invalid").resource)
        assertEquals(R.string.error_ics_incomplete, failure("BEGIN:VCALENDAR\r\n").resource)
        val invalidEncoding = assertThrows(UserError::class.java) {
            IcsCodec.parse(ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28)))
        }
        assertEquals(R.string.error_ics_invalid, invalidEncoding.resource)
        val large = failure("x".repeat(IcsCodec.MAX_BYTES + 1))
        assertEquals(R.string.error_ics_size, large.resource)
        assertEquals("This calendar file is too large. The limit is 5 MB.", large.message)
        val many = failure("BEGIN:VCALENDAR\r\n" + "BEGIN:VEVENT\r\n".repeat(IcsCodec.MAX_EVENTS + 1) + "END:VCALENDAR\r\n")
        assertEquals(R.string.error_import_count, many.resource)
        assertEquals("Import at most 2000 events at a time.", many.message)
    }

    @Test
    fun detailsTooLongKeepsItsEnglishMessageAndLocalizedResource() {
        val failure = assertThrows(UserError::class.java) {
            CalendarDates.validate(EventDraft(calendarId = 1, title = "Event", description = "x".repeat(100_001),
                startMillis = 0, endMillis = 3_600_000, timeZone = "UTC"))
        }
        assertEquals(R.string.editor_too_long, failure.resource)
        assertEquals("The event details are too long.", failure.message)
    }
}
