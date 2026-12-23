package com.example

import com.example.data.cloud.CloudReminder
import com.example.data.cloud.settledByServer
import com.example.data.model.OccurrenceIdentity
import com.example.data.model.OccurrenceTransfer
import org.junit.Assert.*
import org.junit.Test

class OccurrenceSettlementTest {
    private val id = OccurrenceIdentity.of("series", 100L)
    private val entry = OccurrenceTransfer(id, "owner", "series", 100, 200, true, "DAILY", "", 0, "", true)
    private val parent = CloudReminder(id="series", userId="owner", dateTimeMillis=200, recurrenceType="DAILY")
    private val deleted = mapOf("series" to parent)

    @Test fun desktopDeletedAfterAdvancing() {
        assertTrue(entry.settledByServer(deleted))
        assertTrue(entry.copy(published=true).settledByServer(deleted))
    }

    @Test fun desktopCompletedFirst() {
        val done = CloudReminder(id=id, userId="owner", dateTimeMillis=100, completed=true)
        assertTrue(entry.settledByServer(deleted + (id to done)))
    }

    @Test fun preservePendingChangesAndUnrelatedSeries() {
        assertFalse(entry.copy(completionOverride=false).settledByServer(deleted))
        assertFalse(entry.copy(ownerId="other").settledByServer(deleted))
        assertFalse(entry.copy(recurrenceTimes="08:00").settledByServer(deleted))
        assertFalse(entry.copy(nextMillis=300).settledByServer(deleted))
        assertFalse(entry.settledByServer(emptyMap()))
    }
}
