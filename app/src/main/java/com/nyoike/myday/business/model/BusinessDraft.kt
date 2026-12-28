package com.nyoike.myday.business.model

import java.io.Serializable
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * First-run setup fields. These defaults match a Kenyan service business. Explicit
 * confirmation creates the profile, so merely opening Business writes no ledger data.
 * @property id Stable identity for a retry of the same setup.
 * @property name Display name for this separate ledger.
 * @property currency Editable ISO code.
 * @property zone Editable business zone used for local day rollover.
 * @property stock Optional switch for goods. Disabled for a services-only operation.
 */
data class SetupDraft(
    val id: String = UUID.randomUUID().toString(), val currency: String = "KES",
    val zone: String = "Africa/Nairobi", val stock: Boolean = false, val name: String = "My business",
) : Serializable {
    /** Normalizes case and whitespace, then checks currency precision and time-zone validity. */
    fun profile() = Business(id, currency.trim().uppercase(Locale.ROOT), zone.trim(), stock, name.trim())
}

/**
 * Partially typed fields for one stable command. Raw strings preserve unfinished
 * decimal input and the distinction between a cash sale and an explicit zero receipt.
 * @property id The unique replay key retained across process recreation.
 * @property date Transaction date, distinct from a bill's coverage period.
 * @property type Selected operation. Linked operations stay fixed to the original row.
 * @property amount Positive value as entered, parsed only at the model boundary.
 * @property note Description or mandatory reason for a correction.
 * @property category Free classification, defaulting to the operation name.
 * @property cash Null for full payment. Otherwise the actual amount received or paid.
 * @property party Person or business responsible for a debt.
 * @property due Optional deadline on an open balance.
 * @property cost Inventory cost on a product sale or return.
 * @property original A bounded snapshot of the referenced row, never a full ledger.
 * @property from Optional first day an allocated expense covers.
 * @property through Optional final day an allocated expense covers.
 */
data class BusinessDraft(
    val id: String, val date: LocalDate, val type: EntryType = EntryType.Income,
    val amount: String = "", val note: String = "", val category: String = type.label,
    val cash: String? = null, val party: String = "", val due: LocalDate? = null,
    val cost: String = "", val original: Entry? = null,
    val from: LocalDate? = null, val through: LocalDate? = null,
) : Serializable {
    /** Only principal or a partially paid new charge can create a dated debt. */
    val canOwe: Boolean get() = type.principal || (type.split && !type.linked && cash != null)

    /** Prevents an incompatible type switch from carrying a hidden payment, stock cost or date. */
    fun choose(kind: EntryType): BusinessDraft {
        if (original != null || kind.linked || kind == type) return this
        return BusinessDraft(id, date, kind, amount, note, party = party)
    }

    /** Starts a whole-month allocation or returns this expense to its transaction date. */
    fun spread(enabled: Boolean): BusinessDraft = if (enabled)
        copy(from = date.withDayOfMonth(1), through = date.withDayOfMonth(date.lengthOfMonth()))
    else copy(from = null, through = null)

    /** Field bounds keep unfinished forms small enough to restore in the Activity registry. */
    fun bounded(): Boolean = amount.length <= 24 && note.length <= 240 && category.length <= 60 &&
        (cash?.length ?: 0) <= 24 && party.length <= 100 && cost.length <= 24

    /**
     * Builds a fully validated event using the immutable [business] precision. Cash
     * postings cannot be future dated. Coverage and payment deadlines may extend ahead.
     */
    fun event(business: Business, today: LocalDate): Entry {
        ensure(date <= today, "Choose today or an earlier transaction date.")
        ensure(amount.isNotBlank(), "Enter the amount.")
        val value = business.money(amount)
        val paid = cash?.let { business.money(it) }
        val stockCost = if (cost.isBlank()) 0L else business.money(cost)
        val row = Entry(id, date, type, value, note.trim(), category.trim().ifBlank { type.label },
            paid, party.trim(), due, stockCost, original?.id, from, through)
        row.checkFields(business)
        return row
    }
}
