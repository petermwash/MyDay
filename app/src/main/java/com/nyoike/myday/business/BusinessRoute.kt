package com.nyoike.myday.business

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.*
import com.nyoike.myday.day.AnimatedEditor
import com.nyoike.myday.day.stage
import java.time.YearMonth
import java.time.LocalDate

/**
 * View callbacks keep previews independent of Room, Android pickers and Activity owners.
 * @property exit Closes Business without moving the planner date.
 * @property date Chooses a business date. Null restores live following.
 * @property page Opens a tab and its requested breakdown.
 * @property begin Opens an ordinary transaction or an action on an original row.
 * @property search Updates the all-date query.
 * @property configure Updates the latest setup draft.
 * @property start Creates a separately named ledger and activates it.
 * @property adding Enter or cancel additional business setup.
 * @property select Persist an explicit switch by profile identity.
 * @property rename Update only the current display name.
 * @property schedule Open a loan when true or paid rent otherwise.
 * @property stop Confirm stopping the selected instruction after this month.
 * @property pay Confirm an actual installment against the displayed journal.
 * @property document Opens the system picker for import when true, export otherwise.
 * @property retry Resubscribes after a failed read.
 * @property dismiss Clears a transient acknowledgement.
 * @property refresh Rebuilds any missed or changed provisional periods.
 * @property review Requests a close or reopen of the specific reviewed journal.
 * @property cleanup Starts a separate picker for an existing backup to verify before removal.
 * @property export Opens the system destination picker for a readable summary.
 */
internal class BusinessActions(
    val exit: () -> Unit = {}, val date: (LocalDate?) -> Unit = {},
    val page: (BusinessPage, Breakdown) -> Unit = { _, _ -> },
    val begin: (EntryType, Entry?) -> Unit = { _, _ -> }, val search: (String) -> Unit = {},
    val configure: ((SetupDraft) -> SetupDraft) -> Unit = {}, val start: () -> Unit = {},
    val document: (Boolean) -> Unit = {}, val retry: () -> Unit = {}, val dismiss: () -> Unit = {},
    val refresh: () -> Unit = {}, val review: (Ledger, YearMonth, Boolean) -> Unit = { _, _, _ -> },
    val cleanup: (CleanupRequest) -> Unit = {}, val export: (MonthView) -> Unit = {},
    val adding: (Boolean) -> Unit = {}, val select: (String) -> Unit = {}, val rename: (String) -> Unit = {},
    val schedule: (Boolean) -> Unit = {}, val stop: (CostPlan) -> Unit = {}, val pay: (Installment) -> Unit = {},
)

/**
 * Ties system document selection to explicit taps. The picker supplies only the
 * chosen URI. Passwords are requested afterwards and never stored in navigation.
 * Back closes the current tab first, while modal sheets own their own Back handling.
 */
@Composable
internal fun BusinessRoute(state: BusinessState, model: BusinessViewModel, dark: Boolean, setDark: (Boolean) -> Unit) {
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) model.document(it.toString(), false)
    }
    val read = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.document(it.toString(), true)
    }
    // Keep neither a cleanup authorization nor a financial report in the Activity registry.
    // If the Activity is destroyed before selection, a new explicit request is necessary.
    var requested by remember { mutableStateOf<CleanupRequest?>(null) }
    var exporting by remember { mutableStateOf<MonthView?>(null) }
    val verify = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val request = requested
        requested = null
        if (uri != null && request != null) model.document(uri.toString(), true, request)
    }
    val report = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val selected = exporting
        exporting = null
        if (uri != null && selected != null) model.saveReport(uri.toString(), selected)
    }
    val actions = BusinessActions({ model.navigate(false) }, model::choose, model::page, model::begin, model::search,
        model::configure, model::start, { restore ->
            if (restore) read.launch(arrayOf("*/*")) else create.launch("MyDay-ledger-${state.today}.myday")
        }, model::reload, model::dismiss, model::refreshMonths, model::review, { request ->
            requested = request
            verify.launch(arrayOf("*/*"))
        }, { view ->
            exporting = view
            report.launch("MyDay-${view.report.period}.txt")
        }, model::addBusiness, model::switchBusiness, model::renameBusiness,
        model::beginCost, model::stopCost, model::payCost)
    BackHandler(state.open && state.editor == null && state.cost == null && state.transfer == null) {
        when {
            state.adding -> model.addBusiness(false)
            state.page != BusinessPage.Daily || state.filter != Breakdown.All -> model.page(BusinessPage.Daily)
            else -> model.navigate(false)
        }
    }
    // Retain the outgoing report only for the duration of the non-interactive slide.
    var visible by remember { mutableStateOf(state) }
    SideEffect { if (state.open) visible = state }
    BusinessScreen(if (state.open) state else visible, dark, actions, setDark)
    BusinessEditor(state, model)
    CostSheet(state, model)
    TransferSheet(state, model)
}

/**
 * Uses the same modal entrance as the journal editor. The passphrase lives only in
 * composition, is cleared on submission and must be repeated for a new backup.
 * Decrypting an existing file leads to a review step before any database change.
 */
@Composable
private fun TransferSheet(state: BusinessState, model: BusinessViewModel) {
    AnimatedEditor(state.transfer, model::closeDocument, { false }, {}) { transfer, stages, modifier ->
        val incoming = transfer.review
        val removal = transfer.cleanup
        var confirmed by remember(transfer.uri) { mutableStateOf(false) }
        var password by remember(transfer.uri) { mutableStateOf("") }
        var confirmation by remember(transfer.uri) { mutableStateOf("") }
        val valid = if (transfer.restore) password.isNotEmpty() else password.length >= 12 && password == confirmation
        Surface(modifier, shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (removal != null) "Confirm cleanup" else if (transfer.restore) "Restore ledger" else "Encrypted backup", Modifier.stage(stages[0]),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                if (incoming == null) {
                    if (removal != null) {
                        Text("Remove ${removal.count} independent entries from ${removal.period} only. " +
                            "Only the original backup can recover their details. Keep it and its passphrase safe.",
                            color = MaterialTheme.colorScheme.error)
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, enabled = !state.busy)
                            Text("I have met my recordkeeping needs and want to remove these entries.")
                        }
                    }
                    Text(if (removal != null) "Enter the backup passphrase to verify the file before removal."
                        else if (transfer.restore) "Enter the file’s passphrase to review this backup."
                        else "Includes this business only. Use at least 12 characters and keep the passphrase safe. It cannot be recovered.",
                        Modifier.stage(stages[1]))
                    Column(Modifier.stage(stages[2])) {
                        SecretField("Passphrase", password, !state.busy) { password = it }
                        if (!transfer.restore) SecretField("Repeat passphrase", confirmation, !state.busy) { confirmation = it }
                    }
                } else {
                    Text("${incoming.business.name} · ${incoming.plans.size} schedules · ${incoming.business.currency} · ${incoming.business.zone} · ${incoming.entries.size} entries · ${incoming.months.size} reports",
                        Modifier.stage(stages[1]), fontWeight = FontWeight.Bold)
                    Text("Restore into an empty ledger, extend matching history or recover receipt-matched details. Conflicting records will be rejected. Plans and habits stay unchanged.",
                        Modifier.stage(stages[2]))
                }
                transfer.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                FlowRow(Modifier.stage(stages[3]), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = model::closeDocument, enabled = !state.busy) { Text("Cancel") }
                    Button(enabled = !state.busy && (valid || incoming != null) && (removal == null || confirmed),
                        colors = if (removal == null) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                        onClick = {
                        if (incoming != null) model.restore() else {
                            val chars = password.toCharArray()
                            password = ""
                            confirmation = ""
                            model.transfer(chars, confirmRemoval = confirmed)
                        }
                    }) {
                        Text(when {
                            state.busy -> "Working…"
                            removal != null -> "Verify and remove"
                            incoming != null -> "Confirm restore"
                            transfer.restore -> "Review backup"
                            else -> "Save backup"
                        })
                    }
                }
            }
        }
    }
}

/** Masks passphrase input, suppresses text suggestions and avoids saving it across recreation. */
@Composable
private fun SecretField(label: String, value: String, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(value, change, enabled = enabled, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
        modifier = Modifier.fillMaxWidth())
}

/**
 * Confirms currency and time zone before any posting. Opening this surface or dismissing
 * it never creates data. Restore is available here before setup assigns a different ID.
 */
@Composable
internal fun SetupBusiness(state: BusinessState, actions: BusinessActions) {
    val setup = state.setup
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (state.adding) "Add business" else "Set up your business", style = MaterialTheme.typography.headlineSmall,
            color = colors.onBackground, fontWeight = FontWeight.Black)
        Text("Your currency and business time zone apply to every entry. These settings are fixed once you start.",
            color = colors.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(setup.name, { text -> actions.configure { it.copy(name = text) } },
                    Modifier.fillMaxWidth().testTag("business-name"), label = { Text("Business name") },
                    singleLine = true, enabled = !state.busy)
                OutlinedTextField(setup.currency, { text -> actions.configure { it.copy(currency = text) } },
                    Modifier.fillMaxWidth().testTag("business-currency"), label = { Text("Currency code") },
                    singleLine = true, enabled = !state.busy)
                OutlinedTextField(setup.zone, { text -> actions.configure { it.copy(zone = text) } },
                    Modifier.fillMaxWidth().testTag("business-zone"), label = { Text("Business time zone") },
                    singleLine = true, enabled = !state.busy)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!setup.stock, onClick = { actions.configure { it.copy(stock = false) } },
                        label = { Text("Services only") })
                    FilterChip(setup.stock, onClick = { actions.configure { it.copy(stock = true) } },
                        label = { Text("Include stock") })
                }
                Text("Stored on this device. Save a backup before changing phones or removing My Day.",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Button(onClick = actions.start, enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Start ledger") }
        TextButton(onClick = { actions.document(true) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Restore backup")
        }
        Spacer(Modifier.height(18.dp))
    }
}
