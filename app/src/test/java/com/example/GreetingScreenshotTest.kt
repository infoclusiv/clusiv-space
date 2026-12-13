package com.example

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.example.data.model.Reminder
import com.example.ui.ReminderCard
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class GreetingScreenshotTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun greeting_screenshot() {
    val sampleReminder = Reminder(
      id = 1,
      title = "Reunión de Sincronización",
      description = "Discutir los entregables del sprint y los recordatorios push",
      dateTimeMillis = 0L, // Static timestamp for stability in screenshots
      category = "Trabajo"
    )

    composeTestRule.setContent {
      MyApplicationTheme {
        ReminderCard(
          reminder = sampleReminder,
          onToggleCompletion = {},
          onDelete = {},
          onEdit = {}
        )
      }
    }

    composeTestRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/greeting.png")
  }
}
