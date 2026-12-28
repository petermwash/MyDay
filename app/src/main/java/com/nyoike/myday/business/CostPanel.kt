package com.nyoike.myday.business

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.*
import com.nyoike.myday.day.AnimatedEditor
import com.nyoike.myday.day.stage
import java.math.BigDecimal
import java.time.YearMonth

/**
 * Daily cash planning stays distinct from the operating result. The daily figure
 * is a scheduled share, so paying early never rewrites earlier targets.
 */
@Composable
internal fun BudgetCard(state: BusinessState, business: Business, actions: BusinessActions) {
    ReportSection("Daily debt set-aside") {
        state.targets.forEach { ReportValue(it.plan.label, business.format(it.daily(state.date))) }
        Text("Includes principal and interest. Only interest reduces profit.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { actions.page(BusinessPage.Costs, Breakdown.All) }) { Text("View current payments") }
    }
}

/** Explain the automatic rent and confirmed payment rules before offering either schedule. */
@Composable
internal fun CostHeader(book: Ledger, state: BusinessState, actions: BusinessActions) {
    ReportSection("Monthly commitments") {
        Text("Rent is paid on the first. Loan payments need your confirmation. Both use ${book.business.currency}.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { actions.schedule(false) }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add rent") }
            OutlinedButton(onClick = { actions.schedule(true) }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add loan") }
        }
        if (state.monthFailed) TextButton(onClick = actions.refresh) { Text("Retry monthly charges") }
        if (book.plans.isEmpty()) Text("Add a monthly cost to see its daily share here.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Show the original terms, current target and exact split of the remaining payment.
 * The confirmation captures a specific installment. Changing the business, date or
 * posted balance invalidates that confirmation before any new cash can be recorded.
 */
@Composable
internal fun PlanCard(plan: CostPlan, business: Business, state: BusinessState, actions: BusinessActions) {
    val month = YearMonth.from(state.today)
    val target = state.targets.find { it.plan == plan && it.month == month }
    val money = business::format
    var paying by remember(plan, target) { mutableStateOf(false) }
    var stopping by remember(plan, month) { mutableStateOf(false) }
    val kind = if (plan.loan) "Loan" else "Rent"
    ReportSection("$kind · ${plan.label}") {
        Text("From ${plan.first}" + (plan.stop?.let { " · stops before $it" }
            ?: plan.last?.let { " · through $it" }.orEmpty()), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!plan.loan) {
            ReportValue("Monthly rent", money(plan.amount))
            if (plan.covers(month)) ReportValue("Today’s cost", money(share(plan.amount,
                month.lengthOfMonth().toLong(), state.today.dayOfMonth - 1L)))
        } else {
            Text("${money(plan.amount)} at ${BigDecimal.valueOf(plan.rate.toLong(), 2)}% per year · ${plan.term} months")
            ReportValue("Regular payment", money(plan.payment))
            if (target != null) {
                ReportValue("Opening principal", money(target.opening))
                ReportValue("Interest this month", money(target.interest))
                ReportValue("Payment target", money(target.target))
                ReportValue("Daily set-aside", money(target.daily(state.today)))
                ReportValue("Still to pay", money(target.remaining))
                if (target.remaining > 0) {
                    Button(enabled = !state.busy, onClick = { paying = true },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Pay installment for ${plan.label}" }) {
                        Text("Record payment")
                    }
                } else Text("This month’s target is met.", color = MaterialTheme.colorScheme.primary)
            }
            Text("For partial payments or overdue bills, use Debts.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (plan.stop == null && (plan.last?.let { it > month } != false)) {
            TextButton(enabled = !state.busy, onClick = { stopping = true },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Stop schedule for ${plan.label}" }) {
                Text("Stop future charges")
            }
        }
    }
    if (paying && target != null) AlertDialog(onDismissRequest = { paying = false },
        title = { Text("Record ${money(target.remaining)}?") },
        text = { Text("${plan.label} · ${state.today}\nPrincipal · ${money(target.principalDue)}\n" +
            "Interest · ${money(target.interestDue)}\nConfirm only after paying this amount.") },
        dismissButton = { TextButton(onClick = { paying = false }) { Text("Cancel") } },
        confirmButton = { Button(onClick = { paying = false; actions.pay(target) }) { Text("Confirm payment") } })
    if (stopping) AlertDialog(onDismissRequest = { stopping = false },
        title = { Text("Stop ${plan.label}?") },
        text = { Text("No new charges from ${month.plusMonths(1)}. Existing bills and any outstanding principal remain.") },
        dismissButton = { TextButton(onClick = { stopping = false }) { Text("Cancel") } },
        confirmButton = { Button(onClick = { stopping = false; actions.stop(plan) }) { Text("Confirm stop") } })
}

/**
 * Reuse the four-stage editor entrance, reverse dismissal and dirty-form guard.
 * Terms must be previewed before the button can create either a bill or a loan.
 * Tall text and short landscape windows scroll without hiding the last action.
 */
@Composable
internal fun CostSheet(state: BusinessState, model: BusinessViewModel) {
    val business = state.ledger?.business ?: return
    AnimatedEditor(state.cost, model::closeCost, { it.discard }, model::discardCost) { form, stages, modifier ->
        val draft = form.draft
        val preview = form.preview
        val month = YearMonth.from(state.today)
        val unit = business.currency
        Surface(modifier, shape = MaterialTheme.shapes.extraLarge) {
            key(preview != null) {
                Column(Modifier.verticalScroll(rememberScrollState()).animateContentSize().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (preview != null) "Review schedule" else if (draft.loan) "Existing loan" else "Monthly rent",
                        Modifier.stage(stages[0]).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black)
                    Text("${business.name} · $unit", color = MaterialTheme.colorScheme.primary)
                    if (preview != null) {
                        CostPreview(preview, business)
                    } else {
                        Column(Modifier.stage(stages[1]), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (draft.loan) "Add an existing principal once. This creates a balance in Debts without a cash receipt."
                                else "Each month, the full payment posts on the first. Its cost is shared across all calendar days.")
                            Text("First month", fontWeight = FontWeight.Bold)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(month, month.plusMonths(1)).forEach { start ->
                                    FilterChip(draft.first == start, { model.changeCost(draft.copy(first = start)) },
                                        label = { Text(start.toString()) })
                                }
                            }
                            OutlinedTextField(draft.label, { model.changeCost(draft.copy(label = it)) },
                                label = { Text(if (draft.loan) "Lender or loan name" else "Property name") },
                                singleLine = true, modifier = Modifier.fillMaxWidth().testTag("cost-name"))
                            CostField(if (draft.loan) "Principal ($unit)" else "Monthly rent ($unit)", "amount", draft.amount) {
                                model.changeCost(draft.copy(amount = it))
                            }
                        }
                        if (draft.loan) Column(Modifier.stage(stages[2]), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CostField("Annual interest (%)", "rate", draft.rate) { model.changeCost(draft.copy(rate = it)) }
                            CostField("Repayment period (months)", "months", draft.months) { model.changeCost(draft.copy(months = it)) }
                            CostField("Monthly payment ($unit)", "payment", draft.payment) { model.changeCost(draft.copy(payment = it)) }
                        }
                    }
                    form.error?.let {
                        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error)
                    }
                    FlowRow(Modifier.stage(stages[3]), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(enabled = !state.busy, onClick = {
                            if (preview == null) model.closeCost() else model.changeCost(draft)
                        }) { Text(if (preview == null) "Cancel" else "Edit terms") }
                        Button(enabled = !state.busy, onClick = model::saveCost, modifier = Modifier.heightIn(min = 48.dp).testTag("cost-confirm")) {
                            Text(if (preview == null) "Review" else "Save schedule")
                        }
                    }
                }
            }
        }
    }
}

/** Label each input independently for spoken navigation and select the correct numeric keyboard. */
@Composable
private fun CostField(label: String, tag: String, text: String, change: (String) -> Unit) {
    OutlinedTextField(text, change, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (tag == "months") KeyboardType.Number else KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().testTag("cost-$tag"))
}

/** Display rounded amounts for the first day and month, and flag a residual before committing a loan. */
@Composable
private fun CostPreview(plan: CostPlan, business: Business) {
    val money = business::format
    val total = if (plan.loan) plan.target(plan.first, plan.amount) else plan.amount
    Text("${plan.label} · starts ${plan.first.atDay(1)}", fontWeight = FontWeight.Bold)
    ReportValue(if (plan.loan) "Opening principal" else "Monthly rent", money(plan.amount))
    if (plan.loan) {
        val (end, final) = remember(plan) { plan.forecast() }
        ReportValue("Annual rate", "${BigDecimal.valueOf(plan.rate.toLong(), 2)}%")
        ReportValue("Term", "${plan.term} months")
        ReportValue("First interest bill", money(plan.interest(plan.amount)))
        ReportValue("Regular payment", money(plan.payment))
        ReportValue("Expected final payment · $end", money(final))
        if (final > plan.payment) Text("The last payment is higher to clear the remaining balance.",
            color = MaterialTheme.colorScheme.error)
        Text("Forecast assumes on-time payments. Monthly interest uses the actual opening balance. Confirm each payment after paying.")
    } else Text("The first payment posts on the first of the selected month. Check that you haven’t already entered it.")
    ReportValue(if (plan.loan) "First daily set-aside" else "First daily cost",
        money(share(total, plan.first.lengthOfMonth().toLong(), 0)))
}
