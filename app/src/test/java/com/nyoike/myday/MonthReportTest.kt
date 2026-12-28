package com.nyoike.myday

import com.nyoike.myday.business.data.*
import com.nyoike.myday.business.model.*
import com.nyoike.myday.business.model.EntryType.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

/** Worked examples across calendar boundaries, archived detail and the two portable backup versions. */
class MonthReportTest {
    /** Stable Kenyan test profile. Money is in cents throughout these fixtures. */
    private val business = SetupDraft(id = "test").profile()

    /** A leap month lets tests distinguish date division from a fixed thirty-day convention. */
    private val feb = YearMonth.of(2028, 2)

    /** The first date on which the entire leap month is eligible for review. */
    private val today = feb.plusMonths(1).atDay(1)

    /** Checks complete reconciliation including December credit collected in January and a late refund. */
    @Test
    fun closingBalancesAndLateRefundsAreRecognizedOnce() {
        val dec = YearMonth.of(2027, 12)
        val jan = dec.plusMonths(1)
        val service = Entry("sale", dec.atEndOfMonth(), Income, 500_000, "Work", cash = 300_000,
            party = "Customer", due = dec.atEndOfMonth())
        val cost = Entry("cost", service.date, Expense, 120_000, "Trip", "Transport")
        val book = Ledger(business, listOf(service, cost))
        val closed = book.pendingMonths(today).single().copy(closed = true)
        assertEquals(380_000L, closed.report.profit)
        assertEquals("76.0%", closed.report.margin)
        assertEquals(180_000L, closed.report.netCash)
        assertEquals(200_000L, closed.report.closing.receivable)
        val later = listOf(Entry("part", jan.atDay(1), Settlement, 70_000, "Collection", source = "sale"),
            Entry("loan", jan.atDay(2), Borrow, 80_000, "Tools", party = "Bank", due = jan.atDay(3)),
            Entry("credit", jan.atDay(4), Refund, 30_000, "Credit", cash = 0, source = "sale"))
        val linked = book.copy(entries = book.entries + later, months = listOf(closed))
        linked.validateHistory()
        val result = linked.computeMonth(jan)
        linked.verifyMonth(result)
        assertEquals(closed.report.closing, result.opening)
        assertEquals(-30_000L, result.profit)
        assertEquals(150_000L, result.netCash)
        assertEquals(100_000L, result.overdueIn)
        assertEquals(80_000L, result.overdueOut)
        assertNull(result.margin)
        assertEquals(3, result.active)
        assertEquals(1, result.losses)
        assertEquals(0, result.wins)
        assertEquals(jan.atDay(1), result.best!!.date)
        assertEquals(jan.atDay(4), result.worst!!.date)
        assertEquals(closed.report, linked.monthView(dec, today).report)
    }

    /** Daily slices across leap day must match both category totals and the cash date in the next month. */
    @Test
    fun sharedCostsAndStockCarryAcrossLeapDay() {
        val bill = Entry("bill", today, Expense, 10_000, "Office", "Rent", coversFrom = feb.atDay(28), coversTo = today)
        val stock = Entry("stock", feb.atDay(1), Stock, 40_000, "Parts")
        val sale = Entry("sale", today, Product, 50_000, "Installation", cost = 20_000)
        val book = Ledger(business.copy(stock = true), listOf(bill, stock, sale))
        val before = book.computeMonth(feb)
        val after = book.computeMonth(feb.plusMonths(1))
        book.verifyMonth(before)
        book.verifyMonth(after)
        assertEquals(mapOf("Rent" to 6_667L), before.categories)
        assertEquals(3_333L, after.expenses)
        assertEquals(26_667L, after.profit)
        assertEquals(-40_000L, before.netCash)
        assertEquals(40_000L, after.netCash)
        assertEquals(40_000L, after.opening.stock)
        assertEquals(20_000L, after.closing.stock)
        assertTrue(book.removable(feb).isEmpty())
        assertTrue(book.removable(feb.plusMonths(1)).isEmpty())
    }

    /** Align elapsed day counts, exclude March 30 when February has 29 days, and preserve missing gaps. */
    @Test
    fun comparisonsUseEqualWindowsAndTreatMissingActivityAsUnknown() {
        val book = Ledger(business, listOf(
            Entry("before", feb.atDay(2), Income, 10_000, "Early"),
            Entry("late", feb.atDay(29), Income, 40_000, "Late"),
            Entry("now", today, Income, 25_000, "Now"),
            Entry("outside", today.plusDays(29), Income, 100_000, "Outside"),
        ))
        val march = feb.plusMonths(1)
        val early = book.monthView(march, today.plusDays(3))
        assertEquals(10_000L, early.earlier!!.income)
        assertEquals(4, early.comparedDays)
        assertEquals(listOf(ResultDay(today, 25_000L)), early.trend)
        val end = book.monthView(march, march.atEndOfMonth())
        assertEquals(29, end.comparedDays)
        assertEquals(25_000L, end.comparable.income)
        assertEquals(125_000L, end.report.income)
        assertEquals(50_000L, end.earlier!!.income)
        assertTrue(end.readable(business).contains("Result · KES -250.00"))
        assertEquals(125_000L, book.monthView(march, march.plusMonths(1).atDay(1)).comparable.income)
        val gap = book.monthView(feb.minusMonths(1), today)
        assertNull(gap.earlier)
        assertEquals(ResultKind.Empty, gap.report.result)
        assertNull(gap.report.margin)
    }

    /** A device still on December 31 must recognize Nairobi's January 1 and skip empty intervening months. */
    @Test
    fun catchUpIsChronologicalRetryableAndRevisioned() {
        val instant = Instant.parse("2028-12-31T21:00:00Z")
        val clock = Clock.fixed(instant, ZoneOffset.ofHours(-8))
        val first = Entry("sale", feb.atDay(1), Income, 1_200, "Old")
        val last = Entry("cost", LocalDate.of(2028, 12, 31), Expense, 300, "Latest")
        val initial = Ledger(business, listOf(last, first))
        val boundary = initial.today(clock)
        assertEquals(LocalDate.of(2029, 1, 1), boundary)
        val generated = initial.pendingMonths(boundary)
        assertEquals(listOf(feb, YearMonth.of(2028, 12)), generated.map { it.period })
        val saved = initial.copy(months = generated)
        assertTrue(saved.pendingMonths(boundary).isEmpty())
        val changed = saved.copy(entries = saved.entries + first.copy(id = "another"))
        assertEquals(2L, changed.pendingMonths(boundary).single().revision)
        assertThrows(LedgerIssue::class.java) { changed.reviewChange(feb, true, boundary) }
        assertThrows(LedgerIssue::class.java) { saved.reviewChange(feb, true, feb.atEndOfMonth()) }
    }

    /** Both file formats are readable. Summary-only backups retain the result but cannot invent a partial comparison. */
    @Test
    fun encryptedHistoryRestoresOnlyReceiptMatchedDetails() {
        val sale = Entry("a", feb.atDay(5), Income, 70_000, "Consultation")
        val base = Ledger(business, listOf(sale))
        val pass = "example fixture phrase".toCharArray()
        val v1 = LedgerBackup.encode(base, pass)
        assertEquals(1, v1[3].toInt())
        assertEquals(base, LedgerBackup.decode(v1.inputStream(), pass))
        val source = base.copy(months = base.pendingMonths(today).map { it.copy(closed = true) })
        assertThrows(LedgerIssue::class.java) { source.cleanupChange(feb, 3, today) }
        val record = source.cleanupChange(feb, 0, today)
        val current = Entry("b", today, Expense, 450, "Parking")
        val cleaned = Ledger(business, listOf(current), listOf(record))
        val v2 = LedgerBackup.encode(cleaned, pass)
        assertEquals(2, v2[3].toInt())
        val restored = LedgerBackup.decode(v2.inputStream(), pass)
        assertEquals(cleaned, restored)
        assertEquals(70_000L, restored.monthView(feb, today).report.profit)
        assertTrue(restored.monthView(feb, today).trend.isEmpty())
        assertNull(restored.monthView(YearMonth.from(today), today).earlier)
        assertNull(restored.monthView(YearMonth.from(today), today.plusDays(29)).earlier)
        val changes = restored.restoreChange(source)
        assertEquals(listOf(sale), changes.additions)
        assertNull(changes.records.single().receipt)
        val altered = source.copy(entries = listOf(sale.copy(note = "Another job")))
        assertThrows(LedgerIssue::class.java) { restored.restoreChange(altered) }
        assertThrows(LedgerIssue::class.java) { restored.reviewChange(feb, false, today) }
    }
}
