package com.nyoike.myday

import com.nyoike.myday.business.data.LedgerBackup
import com.nyoike.myday.business.data.cleanupChange
import com.nyoike.myday.business.data.pendingMonths
import com.nyoike.myday.business.data.restoreChange
import com.nyoike.myday.business.model.*
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

/** Exact money examples for recurring costs, payment confirmation and separate business recovery. */
class CostPlanTest {
    /** A named service business exercises the portable version-three profile. */
    private val business = SetupDraft(name = "Studio").profile()

    /** Leap February catches fixed thirty-day and fixed 365-day division. */
    private val month = YearMonth.of(2028, 2)

    /** KES 10,000 principal with 1% monthly interest and a regular KES 3,000 installment. */
    private val loan = CostDraft(true, month, label = "Tools", amount = "10000", rate = "12",
        months = "4", payment = "3000").plan(business)

    /** KES 10,000 does not divide evenly over 29 days. */
    private val rent = CostDraft(false, month, label = "Office", amount = "10000").plan(business)

    /** Run the same due-charge generator as both the worker and foreground catch-up. */
    private fun Ledger.through(period: YearMonth) = copy(entries = entries + missingBills(period.atEndOfMonth())).also {
        it.validate()
    }

    /** Debit cash once per month. Recognize every cent once despite a missed leap month and retries. */
    @Test
    fun rentCatchesUpWithoutDuplicateChargesOrCleanup() {
        val april = month.plusMonths(2)
        val book = Ledger(business, plans = listOf(rent.copy(stop = april))).through(april)
        assertEquals(2, book.entries.size)
        assertEquals(book, book.through(april))
        assertEquals(1_000_000L, book.report(month.atDay(1)).cashOut)
        assertEquals(0L, book.report(month.atDay(2)).cashOut)
        assertEquals(1_000_000L, (1..29).sumOf { book.report(month.atDay(it)).expenses })
        assertEquals(2, book.pendingMonths(april.atDay(1)).size)
        assertTrue(book.removable(month).isEmpty())
        val closed = book.pendingMonths(april.atDay(1)).map { it.copy(closed = true) }
        assertThrows(LedgerIssue::class.java) { book.copy(months = closed).cleanupChange(month, 0, april.atDay(1)) }
    }

    /** One confirmed installment pays interest and principal exactly once. March uses the reduced opening. */
    @Test
    fun interestDeclinesOnlyAfterActualPrincipalPayments() {
        val start = Ledger(business, plans = listOf(loan)).through(month)
        val first = start.installments(month).single()
        assertEquals(10_000L, first.interest)
        assertEquals(300_000L, (1..29).sumOf { first.daily(month.atDay(it)) })
        assertEquals(0L, start.computeMonth(month).cashOut)
        assertEquals(1_010_000L, start.computeMonth(month).closing.payable)
        val paid = start.copy(entries = start.entries + first.settlements(month.atDay(20)))
        assertEquals(0L, paid.installments(month).single().remaining)
        val result = paid.computeMonth(month)
        paid.verifyMonth(result)
        assertEquals(-10_000L, result.profit)
        assertEquals(300_000L, result.cashOut)
        assertEquals(710_000L, result.closing.payable)
        val next = month.plusMonths(1)
        val later = paid.through(next)
        assertEquals(7_100L, later.computeMonth(next).expenses)
        assertEquals(10_000L, start.through(next).computeMonth(next).expenses)
        val correction = Entry("void", month.atDay(20), EntryType.Void, 290_000L, "Wrong payment",
            source = paid.entries.last().id)
        assertThrows(LedgerIssue::class.java) { later.copy(entries = later.entries + correction).validate() }
    }

    /** Partial manual debt payments lower only their respective leg. An early payoff ends the monthly target. */
    @Test
    fun partialPaymentAndZeroInterestPayoff() {
        val free = loan.copy(rate = 0)
        val start = Ledger(business, plans = listOf(free)).through(month)
        val part = Entry("part", month.atDay(2), EntryType.Settlement, 123_000, "Payment", source = free.principalId)
        val book = start.copy(entries = start.entries + part)
        val remaining = book.installments(month).single()
        assertEquals(177_000L, remaining.remaining)
        assertEquals(1, remaining.settlements(month.atDay(3)).size)
        val paid = book.copy(entries = book.entries + part.copy(id = "finish", amount = 877_000))
        assertTrue(paid.through(month.plusMonths(1)).installments(month.plusMonths(1)).isEmpty())
        assertEquals(0L, paid.computeMonth(month).profit)
        assertEquals(100_000L, free.forecast().second)
        assertEquals(700_000L, free.copy(term = 2).forecast().second)
        assertEquals(1L, loan.interest(50))
        assertThrows(LedgerIssue::class.java) { loan.copy(payment = 10_000) }
        assertThrows(LedgerIssue::class.java) { loan.copy(term = 601) }
    }

    /** An encrypted file identifies its business and plans. A matching display name alone never authorizes restore. */
    @Test
    fun versionThreeIncludesSchedulesAndRejectsAnotherIdentity() {
        val book = Ledger(business, plans = listOf(loan, rent).sortedBy { it.id }).through(month)
        val password = "local fixture passphrase".toCharArray()
        val file = LedgerBackup.encode(book, password)
        assertEquals(3, file[3].toInt())
        val restored = LedgerBackup.decode(file.inputStream(), password)
        assertEquals(book, restored)
        assertTrue(restored.missingBills(month.atEndOfMonth()).isEmpty())
        assertThrows(LedgerIssue::class.java) { Ledger(business.copy(id = "other")).restoreChange(restored) }
    }

    /** Stress the shared ordering and reference indexes across 60 months of service income. */
    @Test
    fun fiveYearsOfDailyActivityRemainReproducible() {
        val start = month.atDay(1)
        val entries = List(5_400) { Entry("service$it", start.plusDays(it / 3L), EntryType.Income, 25_000, "Work") }
        val ledger = Ledger(business, entries)
        val before = System.nanoTime()
        val reports = ledger.pendingMonths(start.plusYears(5))
        val elapsed = (System.nanoTime() - before) / 1_000_000L
        println("5,400 events · ${reports.size} periods · ${elapsed} ms")
        assertEquals(135_000_000L, reports.sumOf { it.report.profit })
        assertEquals(1_800, reports.sumOf { it.report.active })
        assertTrue(ledger.copy(months = reports).pendingMonths(start.plusYears(5)).isEmpty())
        assertSame(ledger.timeline, ledger.timeline)
        assertSame(ledger.voids, ledger.voids)
    }
}
