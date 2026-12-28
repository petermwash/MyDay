package com.nyoike.myday

import androidx.lifecycle.SavedStateHandle
import com.nyoike.myday.day.DaySurface
import com.nyoike.myday.day.DayViewModel
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Protects date and period choices against rollover, screen changes and host recreation. */
class DayViewModelTest {
    /** Controls the main-thread scopes used by both injected ViewModels. */
    @get:org.junit.Rule
    val dispatcher = MainDispatcherRule()

    /** Fresh independent records and failure controls for each scenario. */
    private val store = PlannerFixture()

    /** A manually selected date remains pinned through midnight until the user requests Today. */
    @Test
    fun nowFollowsMidnightAndPinnedSelectionsStayPut() {
        val day = DayViewModel(SavedStateHandle(), store)
        val evening = LocalDateTime.of(2028, 2, 28, 23, 59)
        val morning = evening.plusMinutes(1)
        assertFalse(day.uiState.value.showsMorning(evening))
        day.selectDate(evening.toLocalDate())
        day.setMorning(false)
        assertEquals(evening.toLocalDate(), day.uiState.value.displayedDate(morning))
        assertFalse(day.uiState.value.showsMorning(morning))
        day.followNow()
        assertEquals(morning.toLocalDate(), day.uiState.value.displayedDate(morning))
        assertTrue(day.uiState.value.showsMorning(morning))
    }

    /** Only Android-compatible primitives cross the saved-state boundary, including leap days. */
    @Test
    fun recreationRestoresTheActiveSurfaceAndChoices() {
        val saved = SavedStateHandle()
        val day = DayViewModel(saved, store)
        day.selectDate(java.time.LocalDate.of(2028, 2, 29))
        day.setDark(true)
        day.setMorning(true)
        day.show(DaySurface.Calendar)
        val restored = DayViewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }), store)
        assertEquals(day.uiState.value, restored.uiState.value)
    }

    /**
     * A date picked in the carousel belongs to Day, so closing the calendar and opening
     * details must preserve that date. Returning to today clears both time overrides
     * without changing the chosen appearance, including after another recreation.
     */
    @Test
    fun calendarAndDetailsUseTheSameDate() {
        val saved = SavedStateHandle()
        val day = DayViewModel(saved, store)
        val noon = LocalDateTime.of(2027, 1, 1, 12, 0)
        val selected = noon.toLocalDate().plusDays(90)
        day.setDark(false)
        day.show(DaySurface.Calendar)
        day.selectDate(selected)
        day.show(DaySurface.Clock)
        day.show(DaySurface.Details)
        assertEquals(selected, day.uiState.value.displayedDate(noon))
        assertTrue(day.uiState.value.showsMorning(noon.minusSeconds(1)))
        assertFalse(day.uiState.value.showsMorning(noon))
        day.setMorning(true)
        day.followNow()
        val restored = DayViewModel(saved, store).uiState.value
        assertEquals(DaySurface.Clock, restored.surface)
        assertEquals(noon.toLocalDate(), restored.displayedDate(noon))
        assertFalse(restored.showsMorning(noon))
        assertEquals(false, restored.dark)
    }
}
