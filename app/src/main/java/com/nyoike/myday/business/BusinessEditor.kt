package com.nyoike.myday.business

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.*
import com.nyoike.myday.day.AnimatedEditor
import com.nyoike.myday.day.PickDate
import com.nyoike.myday.day.blockWhen
import com.nyoike.myday.day.stage
import java.time.LocalDate

/**
 * Reuses the planner's four staggered springs, backdrop dismissal and reverse exit.
 * Keep the form out of the list's composition so scrolling or filtering cannot lose a draft.
 * @param state Contains the business precision, form values and transaction lock.
 * @param model Owns validation, discard decisions and acknowledged saves.
 */
@Composable
internal fun BusinessEditor(state: BusinessState, model: BusinessViewModel) {
    val business = state.ledger?.business ?: return
    AnimatedEditor(state.editor, model::closeEditor, { it.discard }, model::discard) { form, groups, modifier ->
        EntrySheet(business, form, groups, state.busy, model::change, model::closeEditor, model::save, modifier)
    }
}

/**
 * Shows the transaction's true effect, including the original row for a linked action.
 * The keyboard can scroll all editable fields while the submit control remains anchored.
 * @param business Confirmed currency and stock capabilities.
 * @param form Retained draft, including the reference and any validation error.
 * @param groups Independent stages for type, value, settlement details and submission.
 * @param busy Blocks input while a transaction is in progress.
 * @param change Applies a transformation to the newest draft.
 * @param close Requests the shared dirty-form dismissal path.
 * @param save Submits once after clearing keyboard focus.
 * @param modifier Translation and exit input guard supplied by the shared dialog.
 */
@Composable
internal fun EntrySheet(
    business: Business, form: BusinessEditorState, groups: List<Animatable<Float, AnimationVector1D>>,
    busy: Boolean, change: ((BusinessDraft) -> BusinessDraft) -> Unit, close: () -> Unit,
    save: () -> Unit, modifier: Modifier = Modifier,
) {
    val draft = form.draft
    val kind = draft.type
    val original = draft.original
    val void = kind == EntryType.Void
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val glow by animateColorAsState(
        if (kind == EntryType.Expense || void) colors.error else colors.primary, tween(400), label = "Ledger glow",
    )
    val title = when (kind) {
        EntryType.Settlement -> if (original?.type?.incomingDebt == true) "Collect payment" else "Make payment"
        EntryType.Refund -> "Record refund"
        EntryType.Void -> "Void entry"
        else -> "New entry"
    }
    Surface(modifier, shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp), color = colors.surface) {
        Column(Modifier.background(Brush.verticalGradient(listOf(glow.copy(alpha = 0.13f), Color.Transparent)))
            .padding(horizontal = 20.dp, vertical = 14.dp)) {
            Column(Modifier.weight(1f, fill = false).blockWhen(busy).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.stage(groups[0])) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Black)
                        TextButton(onClick = close, enabled = !busy) { Text("Cancel") }
                    }
                    if (original == null) {
                        EntryChoices(kind, business.stock) { chosen -> change { it.choose(chosen) } }
                    } else {
                        Text(original.note, fontWeight = FontWeight.Bold)
                        Text("${original.date} · ${business.format(original.amount)}", color = colors.onSurfaceVariant)
                        if (void) Text("Cancels this entry on its original date. Both records stay in History.",
                            color = colors.error)
                    }
                }
                Column(Modifier.stage(groups[1]), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!void) {
                        MoneyField("Amount", business, draft.amount, "entry-amount") { value ->
                            change { it.copy(amount = value) }
                        }
                    }
                    OutlinedTextField(draft.note, { value -> change { it.copy(note = value) } },
                        Modifier.fillMaxWidth().testTag("entry-note"), singleLine = true,
                        label = { Text(if (kind == EntryType.Refund || void) "Reason" else "Description") })
                    if (original == null) {
                        OutlinedTextField(draft.category, { value -> change { it.copy(category = value) } },
                            Modifier.fillMaxWidth().testTag("entry-category"), singleLine = true,
                            label = { Text("Category") })
                    }
                    if (!void) DateChoice("Entry date", draft.date) { date -> change { it.copy(date = date) } }
                }
                Column(Modifier.stage(groups[2]), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (kind == EntryType.Expense) Coverage(draft, business, change)
                    if (kind == EntryType.Product || (kind == EntryType.Refund && original?.type == EntryType.Product)) {
                        MoneyField(if (kind == EntryType.Product) "Cost of goods sold" else "Cost returned to stock",
                            business, draft.cost, "entry-cost") { value -> change { it.copy(cost = value) } }
                    }
                    if (kind.split) PaymentFields(draft, business, change)
                    if (original == null && (kind.split || kind.principal)) {
                        OutlinedTextField(draft.party, { value -> change { it.copy(party = value) } },
                            Modifier.fillMaxWidth().testTag("entry-party"), singleLine = true,
                            label = { Text(when {
                                kind.principal -> "Person or business"
                                draft.canOwe -> "Customer or supplier"
                                else -> "Party (optional)"
                            }) })
                    }
                    if (draft.canOwe) {
                        DateChoice(if (draft.due == null) "Set due date" else "Due", draft.due ?: draft.date,
                            showDate = draft.due != null) { date -> change { it.copy(due = date) } }
                        if (draft.due != null) TextButton(onClick = { change { it.copy(due = null) } }) {
                            Text("Clear due date")
                        }
                    }
                    if (kind.principal || kind == EntryType.Settlement) {
                        val reminder = when {
                            kind.principal -> "Principal only. Use Rent & loans to set up a new repayment schedule."
                            original?.type == EntryType.Expense -> "Paying this bill changes cash and the amount owed. Its cost was recorded separately."
                            original?.type?.principal == true -> "This payment reduces principal. Pay any scheduled interest bill separately."
                            else -> "This payment changes cash and the outstanding balance. The original transaction remains recorded."
                        }
                        Text(reminder, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
            }
            Column(Modifier.stage(groups[3]).padding(top = 8.dp)) {
                form.error?.let {
                    Text(it, color = colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Button(onClick = { focus.clearFocus(); save() }, enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = if (void) colors.error else colors.primary,
                        contentColor = if (void) colors.onError else colors.onPrimary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("post-entry")) {
                    Text(when {
                        busy -> "Saving…"
                        void -> "Confirm void"
                        else -> "Save entry"
                    }, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Keeps the common service-income and expense paths one tap away. Extra operations
 * expand in place. A service-only ledger never presents inventory choices.
 */
@Composable
private fun EntryChoices(selected: EntryType, stock: Boolean, choose: (EntryType) -> Unit) {
    val common = listOf(EntryType.Income, EntryType.Expense)
    var expanded by remember { mutableStateOf(selected !in common) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        common.forEach { kind ->
            FilterChip(selected == kind, onClick = { choose(kind) }, label = { Text(kind.label) })
        }
        if (selected in common) {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Less" else "More types") }
        }
    }
    AnimatedVisibility(expanded || selected !in common) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EntryType.entries.filter { !it.linked && it !in common && (stock || !it.inventory) }.forEach { kind ->
                FilterChip(selected == kind, onClick = { choose(kind) }, label = { Text(kind.label) })
            }
        }
    }
}

/** Decimal field with visible ISO units. The ViewModel retains raw input until exact parsing on submit. */
@Composable
private fun MoneyField(label: String, business: Business, text: String, tag: String, change: (String) -> Unit) {
    OutlinedTextField(text, change, Modifier.fillMaxWidth().testTag(tag), singleLine = true,
        label = { Text("$label (${business.currency})") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

/** Reuses the UTC-safe civil-date picker. A hidden initial date supports optional due dates. */
@Composable
private fun DateChoice(label: String, date: LocalDate, showDate: Boolean = true, choose: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking) PickDate(date, { picking = false }, choose)
    OutlinedButton(onClick = { picking = true }) { Text(if (showDate) "$label · $date" else label) }
}

/**
 * Offers one-tap whole-month coverage for rent and independent inclusive endpoints.
 * Preview the first slice using exactly the same remainder rule as the daily report.
 */
@Composable
private fun Coverage(draft: BusinessDraft, business: Business, change: ((BusinessDraft) -> BusinessDraft) -> Unit) {
    val first = draft.from
    val last = draft.through
    FilterChip(selected = first != null, onClick = { change { it.spread(it.from == null) } },
        label = { Text("Spread across days") })
    AnimatedVisibility(first != null && last != null) {
        if (first != null && last != null) Column {
            Text("Split this cost across the dates below. Cash stays on the payment date.",
                style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DateChoice("From", first) { date -> change { it.copy(from = date) } }
                DateChoice("Through", last) { date -> change { it.copy(through = date) } }
            }
            if (last >= first) {
                val count = last.toEpochDay() - first.toEpochDay() + 1
                val minor = runCatching { business.money(draft.amount) }.getOrNull()
                if (minor != null) {
                    val floor = minor / count
                    val remainder = minor % count
                    val extra = if (remainder == 0L) "" else " · first $remainder days add ${business.format(1)} each"
                    Text("$count days · ${business.format(floor)} per day$extra",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/**
 * Switches between full cash and partial or zero cash. The unpaid amount becomes a
 * balance, or reduces an existing balance on a refund. Clearing the split clears its due date.
 */
@Composable
private fun PaymentFields(draft: BusinessDraft, business: Business, change: ((BusinessDraft) -> BusinessDraft) -> Unit) {
    val refund = draft.type == EntryType.Refund
    val incoming = draft.type.incomingDebt
    val label = when {
        refund -> "Refund partly or fully on credit"
        incoming -> "Partly received or unpaid"
        else -> "Partly paid or unpaid"
    }
    FilterChip(selected = draft.cash != null,
        onClick = { change { it.copy(cash = if (it.cash == null) "0" else null, due = null) } },
        label = { Text(label) })
    if (draft.cash != null) {
        MoneyField(when {
            refund -> "Cash refunded"
            incoming -> "Received now"
            else -> "Paid now"
        }, business, draft.cash, "entry-cash") { value -> change { it.copy(cash = value) } }
        val balance = runCatching { business.money(draft.amount) - business.money(draft.cash) }.getOrNull()
        if (balance != null && balance >= 0) {
            Text((if (refund) "Credit" else "Unpaid") + " · " + business.format(balance),
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    } else Text(if (refund) "Full cash refund" else if (incoming) "Received in full" else "Paid in full",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
