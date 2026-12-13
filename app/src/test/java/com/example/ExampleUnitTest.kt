package com.example

import com.example.data.model.Reminder
import com.example.ui.matchesReminderQuery
import com.example.ui.normalizeTextForSearch
import org.junit.Assert.*
import org.junit.Test

class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun testNormalizeText() {
    assertEquals("audifonos", normalizeTextForSearch("audífonos"))
    assertEquals("cancion", normalizeTextForSearch("CANCIÓN"))
    assertEquals("recordatorio facil", normalizeTextForSearch("Recordatorio Fácil"))
  }

  @Test
  fun testSearchMatchesTitleAndDescription() {
    val reminder1 = Reminder(
      id = 1,
      title = "Empacar los audífonos",
      description = "",
      dateTimeMillis = System.currentTimeMillis() + 10000,
      category = "General"
    )

    val reminder2 = Reminder(
      id = 2,
      title = "Revisar app Transmi",
      description = "En pepe sierra se juntan",
      dateTimeMillis = System.currentTimeMillis() + 20000,
      category = "Trabajo"
    )

    // Single word title match without accent
    assertTrue(matchesReminderQuery(reminder1, "audifonos"))
    assertTrue(matchesReminderQuery(reminder1, "empacar"))

    // Multi-word title match
    assertTrue(matchesReminderQuery(reminder1, "empacar audifonos"))

    // Description match
    assertTrue(matchesReminderQuery(reminder2, "pepe"))
    assertTrue(matchesReminderQuery(reminder2, "sierra"))

    // Multi-word crossing title and description
    assertTrue(matchesReminderQuery(reminder2, "app transmi sierra"))
    assertTrue(matchesReminderQuery(reminder2, "revisar pepe"))

    // Non matching
    assertFalse(matchesReminderQuery(reminder1, "transmi"))
    assertFalse(matchesReminderQuery(reminder2, "audifonos"))
    assertFalse(matchesReminderQuery(reminder2, "transmi desconocido"))
  }
}

