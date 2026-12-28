package com.nyoike.myday.business

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.nyoike.myday.business.model.*
import com.nyoike.myday.ui.theme.MyDayTheme
import java.time.LocalDate

/**
 * Debug-only example of a service business carrying an open client balance and a
 * daily slice of rent. [page] selects the daily result or collection workflow.
 * [dark] chooses one of the original clock palettes without writing preferences.
 */
@Composable
private fun StudioPreview(page: BusinessPage, dark: Boolean) {
    val date = LocalDate.of(2028, 2, 29)
    val ledger = Ledger(SetupDraft(id = "studio").profile(), listOf(
        Entry("rent", date.withDayOfMonth(1), EntryType.Expense, 2_900_000, "Office rent",
            coversFrom = date.withDayOfMonth(1), coversTo = date),
        Entry("job", date, EntryType.Income, 500_000, "Website maintenance", cash = 300_000,
            party = "Kipepeo Studio", due = date.plusDays(5)),
    ))
    val state = BusinessState(open = true, today = date, page = page, ledger = ledger, report = ledger.report(date))
    MyDayTheme(dark) { BusinessScreen(state, dark, BusinessActions()) {} }
}

/** Renders earned revenue and a slice of previously paid rent against the warm paper palette. */
@Preview(widthDp = 390, heightDp = 840)
@Composable
private fun DailyBusinessPreview() = StudioPreview(BusinessPage.Daily, false)

/** Checks the collection action and overdue status area on a narrow dark surface. */
@Preview(widthDp = 360, heightDp = 800)
@Composable
private fun DebtPreview() = StudioPreview(BusinessPage.Debts, true)
