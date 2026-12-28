package com.nyoike.myday

import com.nyoike.myday.business.data.LedgerBackup
import com.nyoike.myday.business.model.*
import com.nyoike.myday.business.model.EntryType.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

/** Worked examples for accrual, exact money, credit, inventory, dated corrections and backup. */
class LedgerTest {
    /** Kenyan service business. All values below the parsing boundary are integer cents. */
    private val business = SetupDraft(id = "studio").profile()

    /** The next day starts a new business year, exercising carry-over without month-specific resets. */
    private val day = LocalDate.of(2026, 12, 31)

    /** First day of the following calendar year. */
    private val next = day.plusDays(1)

    /** A 5,000 job, 3,000 cash in and 2,000 receivable. */
    private val sale = Entry("job", day, Income, 500_000, "Repair", cash = 300_000, party = "Taylor", due = next)

    /** Cash cost of delivering the original service. */
    private val cost = Entry("cost", day, Expense, 120_000, "Travel")

    /** Creates a complete history in append order, preserving repeated titles and source keys. */
    private fun ledger(vararg rows: Entry) = Ledger(business, rows.toList())

    /** Ensures invalid money and inconsistent events fail with an actionable domain rejection. */
    private fun invalid(action: () -> Unit) {
        assertThrows(LedgerIssue::class.java) { action() }
    }

    /** Reconciles the plan's worked example before and after settlement and borrowing. */
    @Test
    fun partialServiceAndCrossMonthCollectionSeparateEarningsFromCash() {
        val collection = Entry("paid", next, Settlement, 200_000, "Collection", source = sale.id)
        val loan = Entry("loan", next, Borrow, 1_000_000, "Equipment", party = "Bank")
        val book = ledger(sale, cost, collection, loan)
        val first = book.report(day)
        assertEquals(380_000L, first.profit)
        assertEquals(180_000L, first.cashChange)
        assertEquals(200_000L, first.receivable)
        assertEquals(ResultKind.Profit, first.result)
        val second = book.report(next)
        assertEquals(0L, second.income)
        assertEquals(0L, second.profit)
        assertEquals(1_200_000L, second.cashIn)
        assertEquals(0L, second.receivable)
        assertEquals(1_000_000L, second.payable)
        assertEquals(ResultKind.Even, second.result)
        assertEquals(ResultKind.Empty, book.report(next.plusDays(1)).result)
        assertEquals(1_000_000L, book.report(next.plusDays(1)).payable)
        assertEquals(ResultKind.Loss, ledger(cost).report(day).result)
    }

    /** A credit purchase recognizes its cost once. Partial payments do not repeat the expense. */
    @Test
    fun supplierCreditPaymentsAndInterestReconcile() {
        val bill = cost.copy(cash = 0, party = "Driver", due = day)
        val paid = Entry("partial", next, Settlement, 70_000, "Paid driver", source = bill.id)
        val charge = Entry("fee", next, Expense, 1_000, "Fee")
        val result = ledger(bill, paid, charge).report(next)
        assertEquals(-1_000L, result.profit)
        assertEquals(71_000L, result.cashOut)
        assertEquals(50_000L, result.payable)
        assertTrue(result.debts.single().overdue(next))
        invalid { ledger(bill, paid, paid.copy(id = "another")).validate() }
        invalid { ledger(bill, paid.copy(date = day.minusDays(1))).validate() }
        invalid { ledger(bill, paid.copy(source = "unknown")).validate() }
    }

    /** A 100.00 expense has a one-cent remainder across February 28, leap day and March 1. */
    @Test
    fun sharedExpenseSpreadsExactlyAcrossLeapDayAndKeepsPaymentDate() {
        val first = LocalDate.of(2028, 2, 28)
        val last = first.plusDays(2)
        val bill = cost.copy(date = first.plusDays(1), amount = 10_000, coversFrom = first, coversTo = last)
        val book = ledger(bill)
        assertEquals(listOf(3334L, 3333L, 3333L), (0L..2).map { book.report(first.plusDays(it)).expenses })
        assertEquals(listOf(0L, 10_000L, 0L), (0L..2).map { book.report(first.plusDays(it)).cashOut })
        assertEquals(ResultKind.Empty, book.report(last.plusDays(1)).result)
        val month = BusinessDraft("id", first, Expense, "29000", "Rent").spread(true).event(business, first)
        assertEquals(LocalDate.of(2028, 2, 29), month.coversTo)
        assertEquals(100_000L, month.allocation(first))
        assertEquals(month.amount, (1..29).sumOf { month.allocation(first.withDayOfMonth(it)) })
        invalid { ledger(bill.copy(coversTo = first.minusDays(1))).validate() }
        invalid { ledger(sale.copy(coversFrom = day, coversTo = next)).validate() }
    }

    /** Principal, opening balances and owner capital never generate operating income or expense. */
    @Test
    fun ownersLoansAndOpeningDebtsAreSeparate() {
        val rows = listOf(
            Entry("d", day, Deposit, 20_000, "Capital"),
            Entry("w", day, Withdrawal, 3_000, "Drawings"),
            Entry("l", day, Lend, 5_000, "Advance", party = "Alex"),
            Entry("r", day, Receivable, 800, "Prior client", party = "R"),
            Entry("p", day, Payable, 400, "Prior bill", party = "P"),
            Entry("s", next, Settlement, 1_000, "Collect", source = "l"),
        )
        val first = Ledger(business, rows).report(day)
        assertEquals(17_000L, first.owner)
        assertEquals(12_000L, first.cashChange)
        assertEquals(5_800L, first.receivable)
        assertEquals(400L, first.payable)
        val second = Ledger(business, rows).report(next)
        assertEquals(4_800L, second.receivable)
        assertEquals(1_000L, second.cashChange)
        assertEquals(0L, second.profit)
    }

    /** Refunds return cash and cancel credit separately. Neither side can exceed what existed. */
    @Test
    fun partialRefundsAndCorrectionsKeepAnAuditTrail() {
        val refund = Entry("return", next, Refund, 150_000, "Dispute", cash = 50_000, source = sale.id)
        val book = ledger(sale, refund)
        assertEquals(500_000L, book.report(day).profit)
        assertEquals(-150_000L, book.report(next).profit)
        assertEquals(50_000L, book.report(next).cashOut)
        assertEquals(100_000L, book.report(next).receivable)
        invalid { ledger(sale, refund.copy(amount = 350_000, cash = null)).validate() }
        invalid { ledger(sale, refund.copy(amount = 210_000, cash = 0)).validate() }
        val voidSale = Entry("v", day, EntryType.Void, sale.amount, "Duplicate", source = sale.id)
        invalid { ledger(sale, refund, voidSale).validate() }
        val reverse = Entry("rv", next, EntryType.Void, refund.amount, "Correction", source = refund.id)
        assertEquals(200_000L, ledger(sale, refund, reverse).report(next).receivable)
        val cancelled = ledger(sale, refund, reverse, voidSale)
        assertEquals(4, cancelled.entries.size)
        assertEquals(ResultKind.Empty, cancelled.report(day).result)
        invalid { ledger(sale, voidSale, voidSale.copy(id = "twice")).validate() }
    }

    /** Optional goods mode carries unsold value forward and matches returned cost only once. */
    @Test
    fun inventoryIsSeparateFromServiceExpenses() {
        val stock = Entry("s", day, Stock, 80_000, "Supplies for resale")
        val product = Entry("p", next, Product, 50_000, "Sale", cost = 30_000)
        val refund = Entry("r", next.plusDays(1), Refund, 50_000, "Return", source = "p", cost = 30_000)
        val book = Ledger(business.copy(stock = true), listOf(stock, product, refund))
        assertEquals(0L, book.report(day).profit)
        assertEquals(80_000L, book.report(day).cashOut)
        assertEquals(20_000L, book.report(next).profit)
        assertEquals(50_000L, book.report(next).stock)
        assertEquals(80_000L, book.report(refund.date).stock)
        assertEquals(-20_000L, book.report(refund.date).profit)
        invalid { book.copy(entries = listOf(product)).validate() }
        invalid { ledger(stock).validate() }
    }

    /** Rejects rounding, signs, exponent notation and amounts exceeding exact storage limits. */
    @Test
    fun decimalPrecisionAndOverflowAreChecked() {
        assertEquals(1234L, business.money("12.34"))
        assertEquals(1234L, business.money("12,34"))
        assertEquals("KES 5,000.00", business.format(sale.amount))
        assertEquals(9L, business.copy(currency = "JPY").money("9"))
        assertEquals(1234L, business.copy(currency = "KWD").money("1.234"))
        invalid { business.copy(currency = "JPY").money("1.0") }
        listOf("0.001", "1e2", "-1", "2,000.00", "999999999999999999999").forEach { text ->
            invalid { business.money(text) }
        }
        invalid { ledger(cost.copy(amount = Long.MAX_VALUE), sale).validate() }
        invalid { ledger(sale, sale).validate() }
        invalid { ledger(sale.copy(party = "")).validate() }
        invalid { ledger(sale.copy(cash = sale.amount + 1)).validate() }
        invalid { BusinessDraft("id", next, Income, "20", "Future").event(business, day) }
    }

    /** Confirms exact round-trip of IDs, dates, credits and allocations. Corrupt or unrelated files fail closed. */
    @Test
    fun encryptedBackupPreservesLinksAndRejectsInvalidInput() {
        val book = ledger(sale, cost.copy(coversFrom = day, coversTo = next),
            Entry("payment", next, Settlement, 15_000, "Partial", source = sale.id))
        val key = "test only phrase".toCharArray()
        val bytes = LedgerBackup.encode(book, key)
        val restored = LedgerBackup.decode(bytes.inputStream(), key)
        assertEquals(book, restored)
        assertEquals(book.report(next), restored.report(next))
        assertThrows(Exception::class.java) { LedgerBackup.decode(bytes.inputStream(), "incorrect".toCharArray()) }
        assertThrows(Exception::class.java) { LedgerBackup.decode(bytes.copyOf(bytes.size - 1).inputStream(), key) }
        invalid { LedgerBackup.encode(book, "short".toCharArray()) }
    }
}
