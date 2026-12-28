package com.nyoike.myday.business.data

import com.nyoike.myday.business.model.*
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Applies the saved business zone even when a worker runs on a travelling device. */
internal fun Ledger.today(clock: Clock): LocalDate = clock.instant().atZone(ZoneId.of(business.zone)).toLocalDate()

/**
 * Compares independently replayable history with archived snapshots on import.
 * Cleaned months no longer have all their cash rows. Those rows never affect the
 * opening or closing balances, so the surviving balances must still reconcile.
 */
internal fun Ledger.validateHistory() {
    validate()
    for (record in months.filter { it.closed }) {
        val actual = computeMonth(record.period)
        if (record.receipt == null) {
            ensure(record.report == actual, "The closed report differs from the journal.")
        } else {
            ensure(actual.opening == record.report.opening && actual.closing == record.report.closing &&
                removable(record.period).isEmpty(), "Restored balances do not match the cleanup receipt.")
        }
    }
}

/**
 * Visits event months, coverage months and previously generated periods in ascending
 * order. Entirely unobserved gaps stay unknown. A revision changes only if totals
 * change. A missed or duplicate run cannot accidentally close a month.
 */
internal fun Ledger.pendingMonths(today: LocalDate): List<MonthRecord> {
    val limit = YearMonth.from(today)
    val known = months.associateBy { it.period }
    val periods = sortedSetOf<YearMonth>()
    for (event in entries) {
        periods.add(YearMonth.from(event.date))
        var month = event.coversFrom?.let(YearMonth::from) ?: continue
        val through = YearMonth.from(requireNotNull(event.coversTo))
        while (month <= through && month < limit) {
            periods.add(month)
            month = month.plusMonths(1)
        }
    }
    periods.addAll(known.keys)
    return periods.filter { it < limit && known[it]?.closed != true }.mapNotNull { month ->
        val previous = known[month]
        val report = computeMonth(month)
        if (report == previous?.report || previous == null && report.active == 0) null
        else MonthRecord(report, Math.incrementExact(previous?.revision ?: 0L))
    }
}

/**
 * Prepares a review transition before the write lock. Only the latest reviewed
 * period may reopen so earlier edits cannot invalidate a later frozen balance.
 */
internal fun Ledger.reviewChange(period: YearMonth, close: Boolean, today: LocalDate): MonthRecord {
    val saved = record(period) ?: throw LedgerIssue("Refresh the report and try again.")
    ensure(period < YearMonth.from(today) && close != saved.closed && saved.receipt == null,
        "Restore any removed details first and check the review status.")
    if (close) {
        ensure(missingBills(period.atEndOfMonth()).isEmpty(),
            "Scheduled charges are pending. Refresh reports before closing.")
        ensure(saved.report.active > 0, "There are no recorded days to review.")
        verifyMonth(saved.report)
    } else {
        ensure(lockedThrough == period.atEndOfMonth(), "Reopen the most recent closed month first.")
    }
    return saved.copy(revision = Math.incrementExact(saved.revision), closed = close)
}

/**
 * Builds a cleanup receipt for one explicitly selected, previously closed month.
 * Zero protects the entire current month. Other choices protect that many additional
 * completed months. The transaction repeats the eligibility test using its own clock.
 */
internal fun Ledger.cleanupChange(period: YearMonth, keep: Int, today: LocalDate): MonthRecord {
    val saved = record(period) ?: throw LedgerIssue("Review this month before cleanup.")
    ensure(saved.closed && saved.receipt == null && keep in listOf(0, 3, 6, 12) &&
        period < YearMonth.from(today).minusMonths(keep.toLong()), "This month is protected by retention.")
    val remove = removable(period)
    ensure(remove.isNotEmpty(), "No independent entries are eligible for cleanup.")
    verifyMonth(saved.report)
    return saved.copy(revision = Math.incrementExact(saved.revision),
        receipt = CleanupReceipt(today, keep, remove.size, LedgerBackup.fingerprint(remove)))
}

/**
 * A restore never deletes existing data. For normal files append only an exact
 * extension. When detail was removed, recover only original cash rows proven by
 * a matching receipt, retaining later postings and every other month's review state.
 * @property additions Independent missing rows or the new suffix of an identical journal.
 * @property records Reports to insert or update atomically alongside the events.
 */
internal data class ImportChange(val additions: List<Entry>, val records: List<MonthRecord>)

/** Computes all restore changes before the first insert. Divergent or older histories fail closed. */
internal fun Ledger?.restoreChange(incoming: Ledger): ImportChange {
    incoming.validateHistory()
    if (this == null) return ImportChange(incoming.entries, incoming.months)
    ensure(business.copy(name = incoming.business.name) == incoming.business, "This backup belongs to another business.")
    val additions = mutableListOf<Entry>()
    val recovered = mutableListOf<MonthRecord>()
    for (saved in months) {
        val receipt = saved.receipt ?: continue
        val original = incoming.record(saved.period) ?: continue
        if (original.report != saved.report || original.receipt != null || !original.closed) continue
        val rows = incoming.removable(saved.period)
        ensure(rows.size == receipt.count && LedgerBackup.fingerprint(rows) == receipt.fingerprint,
            "This file does not contain the removed entries.")
        additions += rows
        recovered += saved.copy(revision = Math.incrementExact(saved.revision), receipt = null)
    }
    if (recovered.isNotEmpty()) {
        val updated = copy(entries = entries + additions)
        updated.validate()
        recovered.forEach { updated.verifyMonth(it.report) }
        return ImportChange(additions, recovered)
    }
    ensure(plans.all { old -> incoming.plans.any { it == old || old.stop == null && it.copy(stop = null) == old } },
        "This backup conflicts with the current rent or loan settings.")
    ensure(entries == incoming.entries.take(entries.size), "This backup differs from local history. Nothing was replaced.")
    val suffix = incoming.entries.drop(entries.size)
    suffix.forEach(::checkUnlocked)
    val newReports = incoming.months.filter { record(it.period) == null }
    ensure(incoming.months.none { it.receipt != null && record(it.period)?.let { old -> old != it } == true },
        "This backup would replace local detail. Nothing was changed.")
    val candidate = copy(entries = incoming.entries, plans = incoming.plans, months = (months + newReports).sortedBy { it.period })
    candidate.validateHistory()
    return ImportChange(suffix, newReports)
}
