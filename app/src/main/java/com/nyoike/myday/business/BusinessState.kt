package com.nyoike.myday.business

import com.nyoike.myday.business.model.*
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth

/**
 * Business navigation, retained independently of the planner's selected date.
 * @property label Human-readable name on the tab selector.
 */
enum class BusinessPage(val label: String) {
    /** Selected day's performance, cash and individual contributions. */
    Daily("Daily"),
    /** Calendar-month results, comparisons, review and protected retention controls. */
    Month("Month"),
    /** Open obligations as of the selected day, including earlier months. */
    Debts("Debts"),
    /** All retained events, including voids, searchable across dates. */
    History("History"),
    /** Monthly rent, declining-balance loans and their scheduled payments. */
    Costs("Rent & loans"),
}

/**
 * Tapping an amount narrows its breakdown without hiding any of the day's totals.
 * @property label Caption shared by the dashboard button and the filtered list.
 */
enum class Breakdown(val label: String) {
    /** All entries with activity on the selected date. */
    All("All entries"),
    /** Components earning or reducing operating profit. */
    Result("Profit or loss"),
    /** Sales and refunds recorded on the selected day. */
    Revenue("Income"),
    /** Costs including allocated expenses and any matched inventory. */
    Costs("Costs"),
    /** Every actual receipt, including collections against prior debt. */
    In("Cash in"),
    /** Every payment, including principal repayments and stock purchases. */
    Out("Cash out"),
    /** All signed cash movements. */
    Cash("Cash movement"),
    /** Only balances due to the business. */
    Customers("Owed to me"),
    /** Only balances owed by the business. */
    Suppliers("I owe");

    /** Applies the contribution for the selected day, independent of the original face value. */
    fun includes(effect: Effect): Boolean = when (this) {
        Result -> effect.income != 0L || effect.expense != 0L || effect.goods != 0L
        Revenue -> effect.income != 0L
        Costs -> effect.expense != 0L || effect.goods != 0L
        In -> effect.cash > 0L
        Out -> effect.cash < 0L
        Cash -> effect.cash != 0L
        else -> true
    }
}

/**
 * Bounded editor state. Persist the initial form for dirty checking and the original
 * transaction identity for corrections. A saving lock never survives process recreation.
 * @property initial Opening values for this specific operation.
 * @property draft Most recent user input.
 * @property discard True while the user decides whether to lose changed fields.
 * @property error Actionable message displayed next to the submit control.
 */
data class BusinessEditorState(
    val initial: BusinessDraft, val draft: BusinessDraft = initial,
    val discard: Boolean = false, val error: String? = null,
) : Serializable

/**
 * A saved, business-scoped recurring instruction form. Confirmation uses the same
 * parsed terms shown during review. A failed command preserves every field.
 * @property initial Opening draft for the discard comparison.
 * @property draft Current input, including incomplete decimal strings.
 * @property preview Terms awaiting explicit confirmation, absent while editing.
 * @property discard Whether the user is deciding to discard the edited fields.
 * @property error Validation or storage failure announced within the sheet.
 */
data class CostEditor(
    val initial: CostDraft, val draft: CostDraft = initial, val preview: CostPlan? = null,
    val discard: Boolean = false, val error: String? = null,
) : Serializable

/**
 * Temporary document session. Neither credentials nor decrypted history are put in saved state.
 * @property uri Document selected by Android's system picker.
 * @property restore True for an existing encrypted document, false for a new backup.
 * @property review Validated snapshot awaiting explicit import, null before decryption.
 * @property error A recoverable read, write or reconciliation error.
 * @property cleanup Explicit one-month selection. Only the separate cleanup picker can supply it.
 */
data class Transfer(
    val uri: String, val restore: Boolean, val review: Ledger? = null,
    val error: String? = null, val cleanup: CleanupRequest? = null,
)

/**
 * Disposable confirmation tied to a single monthly revision. Never saved across process death.
 * @property period Closed month selected for cleanup.
 * @property revision Version seen when the user selected a file.
 * @property keep Prior completed months protected alongside the current month.
 * @property count Exact number shown before requesting irreversible removal.
 */
data class CleanupRequest(val period: YearMonth, val revision: Long, val keep: Int, val count: Int)

/**
 * Business UI snapshot. No financial figures are exposed by Day or its navigation button.
 * @property open Whether the Business destination is active.
 * @property today Real current date in the configured zone.
 * @property pinned Null follows business midnight, otherwise holds a chosen civil day.
 * @property setup Unconfirmed settings for a first or additional business.
 * @property profiles Lightweight switcher list without other businesses’ transactions.
 * @property adding Show setup over the selected ledger without discarding its data.
 * @property cost Current rent or debt editor, scoped to the active business.
 * @property targets Installments for the selected month, computed off the UI thread.
 * @property ledger Consistent repository emission, null before setup.
 * @property report Daily components and closing balances matching the current date.
 * @property month Selected monthly report and comparison, absent while projecting or outside Month.
 * @property monthFailed Independent consolidation failure that never blocks new postings.
 * @property page Selected destination within Business.
 * @property filter Breakdown requested by a dashboard tap.
 * @property query Text matched against retained entries on the history page.
 * @property editor Current entry form, null between commands.
 * @property transfer Pending user-initiated file operation.
 * @property loading Initial observation or retry is pending.
 * @property failed Storage could not be read. Suppresses the first-run form.
 * @property busy Blocks duplicate writes during a transaction or file operation.
 * @property message Accessible feedback independent of modal field errors.
 */
data class BusinessState(
    val open: Boolean = false, val today: LocalDate, val pinned: LocalDate? = null,
    val profiles: List<Business> = emptyList(), val adding: Boolean = false,
    val cost: CostEditor? = null, val targets: List<Installment> = emptyList(),
    val setup: SetupDraft = SetupDraft(), val ledger: Ledger? = null, val report: DailyReport? = null,
    val month: MonthView? = null, val monthFailed: Boolean = false,
    val page: BusinessPage = BusinessPage.Daily, val filter: Breakdown = Breakdown.All,
    val query: String = "", val editor: BusinessEditorState? = null, val transfer: Transfer? = null,
    val loading: Boolean = false, val failed: Boolean = false, val busy: Boolean = false, val message: String? = null,
) {
    /** The date of financial activity is never inherited from Day or Habits. */
    val date: LocalDate get() = pinned ?: today

    /** Month navigation never projects future sales or includes an unelapsed day. */
    val period: YearMonth get() = YearMonth.from(minOf(date, today))

    /** Locks all days whose changes could invalidate any closed balance. */
    val locked: Boolean get() = ledger?.lockedThrough?.let { date <= it } == true

    /** Selects just the open obligations requested on the dashboard, preserving due-date order. */
    fun debts(): List<Balance> = report?.debts.orEmpty().filter {
        when (filter) {
            Breakdown.Customers -> it.entry.type.incomingDebt
            Breakdown.Suppliers -> !it.entry.type.incomingDebt
            else -> true
        }
    }

    /** Searches the retained journal by title, party, category, date, type and exact decimal text. */
    fun history(): List<Entry> {
        val book = ledger ?: return emptyList()
        val term = query.trim()
        return book.entries.asReversed().filter { row ->
            term.isEmpty() || listOf(row.note, row.party, row.category, row.date.toString(), row.type.label,
                book.business.input(row.amount)).any { it.contains(term, ignoreCase = true) }
        }.sortedByDescending { it.date }
    }
}
