package com.nyoike.myday.business.data

import androidx.room.Entity
import androidx.room.ForeignKey
import com.nyoike.myday.business.model.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.LocalDate
import java.time.YearMonth

/**
 * One versioned report per ledger and month. Queryable lifecycle fields are kept
 * separate from the aggregate data so closing never needs to rewrite journal rows.
 * @property book Parent business, protected from accidental deletion.
 * @property period ISO year-month key, always in the saved business zone.
 * @property revision Version checked by the review and cleanup transactions.
 * @property closed True after an explicit review.
 * @property snapshot Versioned binary aggregate with optional cleanup receipt and no line items.
 */
@Entity(
    tableName = "business_months", primaryKeys = ["book", "period"],
    foreignKeys = [ForeignKey(entity = BusinessRow::class, parentColumns = ["id"], childColumns = ["book"])],
)
internal class MonthRow(
    val book: String, val period: String, val revision: Long, val closed: Boolean, val snapshot: ByteArray,
) {
    /** Cross-checks the payload identity against the SQL key and status when opening the database. */
    fun record(): MonthRecord = MonthCodec.decode(snapshot).also {
        ensure(it.period.toString() == period && it.revision == revision && it.closed == closed,
            "Unable to verify a stored report.")
    }
}

/** Uses the same canonical representation in the encrypted portable file and in the Room row. */
internal fun MonthRecord.row(book: String) = MonthRow(book, period.toString(), revision, closed, MonthCodec.encode(this))

/** Compact, bounded, explicitly versioned format. Only fixed primitives and short strings are accepted. */
internal object MonthCodec {
    /** Bound a single SQLite cell well below a typical cursor window, independently of total backup size. */
    const val LIMIT = 512 * 1024

    /** Write all four point-in-time balances in the same order on either side of a month. */
    private fun DataOutputStream.holdings(value: Holdings) {
        writeLong(value.receivable)
        writeLong(value.payable)
        writeLong(value.stock)
        writeLong(value.owner)
    }

    /** Restore exact integer balances, including a potentially negative owner contribution. */
    private fun DataInputStream.holdings() = Holdings(readLong(), readLong(), readLong(), readLong())

    /** A missing extreme represents a period with no recorded activity, never a synthetic zero day. */
    private fun DataOutputStream.extreme(value: ResultDay?) {
        writeBoolean(value != null)
        if (value != null) {
            writeLong(value.date.toEpochDay())
            writeLong(value.profit)
        }
    }

    /** Reconstructs an optional dated extreme without introducing a time-zone conversion. */
    private fun DataInputStream.extreme() =
        if (readBoolean()) ResultDay(LocalDate.ofEpochDay(readLong()), readLong()) else null

    /** Persists only completed periods. Derived results and margins can be recomputed from exact components. */
    fun encode(value: MonthRecord): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(1)
            out.writeLong(value.revision)
            out.writeBoolean(value.closed)
            with(value.report) {
                out.writeUTF(period.toString())
                listOf(income, expenses, goods, cashIn, cashOut).forEach(out::writeLong)
                out.writeInt(categories.size)
                for ((key, amount) in categories.toSortedMap()) {
                    out.writeUTF(key)
                    out.writeLong(amount)
                }
                out.holdings(opening)
                out.holdings(closing)
                out.writeLong(overdueIn)
                out.writeLong(overdueOut)
                out.writeInt(active)
                out.writeInt(wins)
                out.writeInt(losses)
                out.extreme(best)
                out.extreme(worst)
            }
            out.writeBoolean(value.receipt != null)
            value.receipt?.let {
                out.writeLong(it.date.toEpochDay())
                out.writeInt(it.keep)
                out.writeInt(it.count)
                out.writeUTF(it.fingerprint)
            }
        }
        ensure(bytes.size() <= LIMIT, "Too many categories to save this report. Entries are unchanged.")
        return bytes.toByteArray()
    }

    /** Rejects malformed lengths, duplicate categories, inconsistent totals and unknown format revisions. */
    fun decode(bytes: ByteArray): MonthRecord {
        require(bytes.size in 1..LIMIT)
        val input = DataInputStream(ByteArrayInputStream(bytes))
        return with(input) {
            require(readInt() == 1)
            val revision = readLong()
            val closed = readBoolean()
            val period = YearMonth.parse(readUTF())
            val income = readLong()
            val expenses = readLong()
            val goods = readLong()
            val cashIn = readLong()
            val cashOut = readLong()
            val count = readInt()
            require(count in 0..(bytes.size / 10))
            val categories = sortedMapOf<String, Long>()
            repeat(count) {
                val key = readUTF()
                require(key.isNotBlank() && key.length <= 60 && categories.put(key, readLong()) == null)
            }
            val report = MonthReport(period, period.lengthOfMonth(), income, expenses, goods, cashIn, cashOut,
                categories, holdings(), holdings(), readLong(), readLong(), readInt(), readInt(), readInt(),
                extreme(), extreme())
            report.checkTotals()
            val receipt = if (readBoolean()) CleanupReceipt(LocalDate.ofEpochDay(readLong()), readInt(),
                readInt(), readUTF()) else null
            require(read() == -1)
            MonthRecord(report, revision, closed, receipt)
        }
    }
}
