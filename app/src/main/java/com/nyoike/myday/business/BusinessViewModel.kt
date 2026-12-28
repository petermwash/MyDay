package com.nyoike.myday.business

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nyoike.myday.business.data.LedgerFiles
import com.nyoike.myday.business.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * Activity-scoped controller for the independent business calendar, draft, report and
 * backup review. Navigation and small fields survive recreation. Committed numbers
 * come exclusively from Room. A hidden Business screen never starts its own clock.
 *
 * @property saved Registry for the current date, page, setup and recoverable posting.
 * @property repository Transaction boundary shared with the restore flow.
 * @property files Document access through a user-selected Android URI.
 * @param initialTime Injectable first instant before the host supplies minute boundaries.
 * @property worker Dispatcher for computing reports from immutable snapshots.
 */
class BusinessViewModel(
    private val saved: SavedStateHandle,
    private val repository: BusinessRepository,
    private val files: LedgerFiles,
    initialTime: Instant = Instant.now(),
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    /** The host refreshes this instant on resume and once per minute, never on a hand tick. */
    private var instant = initialTime

    /** Main-dispatcher ownership serializes decisions about duplicate submissions and dismissal. */
    private val state = MutableStateFlow(BusinessState(
        open = saved["open"] ?: false, today = initialTime.atZone(ZoneId.of("Africa/Nairobi")).toLocalDate(),
        pinned = saved.get<Long>("date")?.let(LocalDate::ofEpochDay),
        page = saved.get<String>("page")?.let(BusinessPage::valueOf) ?: BusinessPage.Daily,
        setup = saved["setup"] ?: SetupDraft(), editor = saved["editor"],
    ))

    /** Lifecycle-aware read-only stream consumed by the Compose route. */
    val uiState = state.asStateFlow()

    /** Only subscribe when Business has been opened. Retrying replaces the previous subscription. */
    private var observer: Job? = null

    /** Cancel a previous date projection so a slow calculation cannot replace a more recent date. */
    private var projection: Job? = null

    /** A foreground fallback is independent of Android's periodic schedule and cannot block editing. */
    private var catchUp: Job? = null

    init {
        if (state.value.open) reload() else refreshMonths()
    }

    /** Retryable first-open, observation and business-midnight consolidation. A conflict leaves all entries intact. */
    fun refreshMonths() {
        catchUp?.cancel()
        catchUp = viewModelScope.launch {
            try {
                repository.consolidate()
                state.value = state.value.copy(monthFailed = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.value = state.value.copy(monthFailed = true)
            }
        }
    }

    /** Uses the confirmed business zone after setup, independent of device travel. */
    private fun currentDay(ledger: Ledger?): LocalDate =
        instant.atZone(ZoneId.of(ledger?.business?.zone ?: "Africa/Nairobi")).toLocalDate()

    /** A pinned date remains fixed across midnight. Following today triggers just a new projection. */
    fun tick(time: Instant) {
        instant = time
        val now = currentDay(state.value.ledger)
        if (now == state.value.today) return
        state.value = state.value.copy(today = now)
        if (state.value.open) {
            refreshMonths()
            if (state.value.pinned == null || state.value.page == BusinessPage.Month) project()
        }
    }

    /** Opens on business today. Closing clears financial content and cancels the observer after navigation. */
    fun navigate(open: Boolean) {
        val old = state.value
        if (old.busy || old.editor != null || old.transfer != null) return
        saved["open"] = open
        saved["date"] = null
        saved["page"] = BusinessPage.Daily.name
        state.value = old.copy(open = open, page = BusinessPage.Daily, pinned = null, query = "",
            filter = Breakdown.All, message = null, loading = open, ledger = null, report = null, month = null)
        if (open) reload() else {
            observer?.cancel()
            projection?.cancel()
        }
    }

    /** Starts a consistent read and distinguishes unavailable storage from a genuinely new installation. */
    fun reload() {
        observer?.cancel()
        projection?.cancel()
        state.value = state.value.copy(loading = true, failed = false)
        observer = viewModelScope.launch {
            flow { emitAll(repository.observe()) }.catch { failure ->
                if (failure !is Exception || failure is CancellationException) throw failure
                projection?.cancel()
                state.value = state.value.copy(loading = false, failed = true, ledger = null, report = null, month = null)
            }.collect { ledger ->
                val previous = state.value.ledger
                val today = currentDay(ledger)
                state.value = state.value.copy(ledger = ledger, loading = false, today = today, month = null)
                project()
                if (ledger != null && needsCatchUp(previous, ledger, today)) refreshMonths()
            }
        }
    }

    /**
     * A normal current-month posting cannot change a completed report. Skip a full
     * history scan in that common case. Backdated coverage, a void of an older bill,
     * a multi-row import or an interrupted publication requires another pass.
     */
    private fun needsCatchUp(previous: Ledger?, next: Ledger, today: LocalDate): Boolean {
        if (previous == null || state.value.monthFailed) return true
        if (previous.entries == next.entries) return false
        if (catchUp?.isActive == true || next.entries.size != previous.entries.size + 1 ||
            next.entries.subList(0, previous.entries.size) != previous.entries) return true
        val row = next.entries.last()
        val start = today.withDayOfMonth(1)
        return row.type == EntryType.Void || row.date < start || (row.coversFrom ?: row.date) < start
    }

    /** Recomputes only from the immutable journal. SQL is independent of date browsing and clock ticks. */
    private fun project() {
        projection?.cancel()
        val snapshot = state.value
        val book = snapshot.ledger ?: return
        if (snapshot.report?.date != snapshot.date) state.value = snapshot.copy(report = null)
        projection = viewModelScope.launch {
            val report = withContext(worker) { book.report(snapshot.date) }
            state.value = state.value.copy(report = report)
            if (snapshot.page == BusinessPage.Month) {
                val month = withContext(worker) { book.monthView(snapshot.period, snapshot.today) }
                state.value = state.value.copy(month = month)
            }
        }
    }

    /** Pins [day] or resumes following the business clock with null. Never borrow the planner date. */
    fun choose(day: LocalDate?) {
        if (day != null && day.year !in 1..9999) return
        saved["date"] = day?.toEpochDay()
        state.value = state.value.copy(pinned = day, filter = Breakdown.All, month = null)
        project()
    }

    /** Changes the displayed breakdown without rewriting or requerying financial facts. */
    fun page(page: BusinessPage, filter: Breakdown = Breakdown.All) {
        saved["page"] = page.name
        val changed = state.value.page != page
        state.value = state.value.copy(page = page, filter = filter)
        if (changed && page == BusinessPage.Month) {
            if (state.value.date > state.value.today) choose(null) else project()
        }
    }

    /** Keeps transient search terms out of disk-backed saved state. */
    fun search(query: String) {
        state.value = state.value.copy(query = query.take(100))
    }

    /** Removes the last non-modal acknowledgement or setup error. */
    fun dismiss() {
        state.value = state.value.copy(message = null)
    }

    /** Accepts bounded setup edits before the first transaction only. */
    fun configure(change: (SetupDraft) -> SetupDraft) {
        val current = state.value
        if (current.busy || current.ledger != null) return
        val next = change(current.setup)
        if (next.currency.length > 3 || next.zone.length > 80) return
        saved["setup"] = next
        state.value = current.copy(setup = next, message = null)
    }

    /** Confirms the ISO code and zone once. Failed setup retains every field for retry. */
    fun start() {
        val setup = state.value.setup
        if (state.value.ledger != null || state.value.loading || state.value.failed) return
        command("Couldn’t save setup. Try again.") { repository.create(setup.profile()) }
    }

    /** Stores only the current editor values. Saving locks and repository snapshots are never serialized. */
    private fun editor(value: BusinessEditorState?) {
        saved["editor"] = value
        state.value = state.value.copy(editor = value)
    }

    /**
     * Opens a new entry or a linked action. Settlement defaults to the open balance
     * for that date. Voids are locked to the original face value and recognition day.
     * Future coverage days are read-only, including for bills posted earlier. History
     * can still correct a real past entry regardless of the date pinned in Daily.
     * Backdated cash changes still have to pass the full timeline check at commit.
     */
    fun begin(type: EntryType, original: Entry? = null) {
        val current = state.value
        val book = current.ledger ?: return
        if (current.busy || current.editor != null || current.transfer != null || type.linked != (original != null)) return
        if (current.date > current.today && current.page != BusinessPage.History) return
        val boundary = book.lockedThrough
        if (type == EntryType.Void && boundary != null && original != null &&
            minOf(original.date, original.coversFrom ?: original.date) <= boundary) {
            state.value = current.copy(message = "Reopen the month before voiding this entry.")
            return
        }
        if (current.locked && original == null) return
        val date = when {
            type == EntryType.Void -> requireNotNull(original).date
            current.locked || current.page == BusinessPage.History -> current.today
            else -> maxOf(current.date, original?.date ?: current.date)
        }
        val balance = current.report?.balances?.get(original?.id)
        val amount = when (type) {
            EntryType.Void -> book.business.input(requireNotNull(original).amount)
            EntryType.Settlement -> balance?.remaining?.let(book.business::input) ?: return
            else -> ""
        }
        val note = if (type == EntryType.Settlement) "Payment · ${original?.note}".take(240) else ""
        val draft = BusinessDraft(UUID.randomUUID().toString(), date, type, amount, note,
            category = original?.category ?: type.label, party = original?.party.orEmpty(), original = original)
        editor(BusinessEditorState(draft))
    }

    /** Transforms the latest form without permitting identity or link substitution. */
    fun change(update: (BusinessDraft) -> BusinessDraft) {
        val form = state.value.editor ?: return
        if (state.value.busy || form.discard) return
        val next = update(form.draft)
        if (next.id != form.initial.id || next.original != form.initial.original || !next.bounded()) return
        editor(form.copy(draft = next, error = null))
    }

    /** Requests a decision only for genuine unsaved changes, including a modified settlement. */
    fun closeEditor() {
        val form = state.value.editor ?: return
        if (!state.value.busy) editor(if (form.draft == form.initial) null else form.copy(discard = true))
    }

    /** Resolves discard. Neither the negative nor positive path writes a database row. */
    fun discard(confirmed: Boolean) {
        val form = state.value.editor ?: return
        if (form.discard) editor(if (confirmed) null else form.copy(discard = false))
    }

    /** Submits one stable event and closes only after the transaction acknowledges it. */
    fun save() {
        val current = state.value
        val form = current.editor ?: return
        val book = current.ledger ?: return
        if (form.discard || current.failed || current.loading) return
        command("Couldn’t save the entry. Try again.") {
            val event = form.draft.event(book.business, current.today)
            repository.append(book.business, event)
            editor(null)
            if (event.date != state.value.date) choose(event.date)
            page(BusinessPage.Daily)
            state.value = state.value.copy(message = if (event.type == EntryType.Void) "Entry voided" else "Entry saved")
        }
    }

    /** Submits the exact reviewed snapshot. A concurrent edit forces another review before any state change. */
    fun review(expected: Ledger, period: YearMonth, close: Boolean) {
        command("Couldn’t update this month. Retry from the report.") {
            repository.review(expected, period, close)
            state.value = state.value.copy(message = if (close) "Month closed" else "Month reopened")
        }
    }

    /** Writes only the selected human-readable summary to an explicitly chosen document. */
    fun saveReport(uri: String, view: MonthView) {
        val business = state.value.ledger?.business ?: return
        command("Couldn’t save the report. Choose a new file and retry.") {
            files.writeReport(uri, view.readable(business))
            state.value = state.value.copy(message = "Report saved")
        }
    }

    /** Opens a password prompt only after the system picker has returned a concrete document. */
    fun document(uri: String, restore: Boolean, cleanup: CleanupRequest? = null) {
        if (!state.value.busy) state.value = state.value.copy(transfer = Transfer(uri, restore, cleanup = cleanup), message = null)
    }

    /** Drops the decrypted review from memory without ever committing it. */
    fun closeDocument() {
        if (!state.value.busy) state.value = state.value.copy(transfer = null)
    }

    /**
     * Consumes a transient passphrase supplied by the dialog. A read prepares an
     * in-memory preview only. A write acknowledges success after the provider closes.
     * Cleanup additionally requires [confirmRemoval] from a fresh recordkeeping
     * acknowledgement and exact agreement between the decrypted file and Room.
     * Always wipe the supplied character buffer, including on cancellation.
     */
    fun transfer(password: CharArray, confirmRemoval: Boolean = false) {
        val file = state.value.transfer
        if (file == null || state.value.busy || file.cleanup != null && !confirmRemoval) {
            password.fill(' ')
            return
        }
        val failure = when {
            file.cleanup != null -> "Cleanup failed. Check the file and passphrase. All entries are retained."
            file.restore -> "Check the passphrase and backup file."
            else -> "Backup failed. Choose a new file and retry."
        }
        command(failure) {
            try {
                if (file.cleanup != null) {
                    val request = file.cleanup
                    val verified = files.read(file.uri, password)
                    val matches = withContext(worker) {
                        verified == state.value.ledger &&
                            verified.record(request.period)?.revision == request.revision &&
                            verified.removable(request.period).size == request.count
                    }
                    ensure(matches, "The backup doesn’t match. Export a new encrypted backup first.")
                    repository.clean(verified, request.period, request.keep)
                    state.value = state.value.copy(transfer = null, message = "Cleanup complete · monthly report retained")
                } else if (file.restore) {
                    val incoming = files.read(file.uri, password)
                    state.value = state.value.copy(transfer = file.copy(review = incoming, error = null))
                } else {
                    files.export(file.uri, requireNotNull(state.value.ledger), password)
                    state.value = state.value.copy(transfer = null, message = "Encrypted backup saved")
                }
            } finally {
                password.fill(' ')
            }
        }
    }

    /** Restores only the exact reviewed snapshot. Room rejects a divergent or older local history. */
    fun restore() {
        val incoming = state.value.transfer?.review ?: return
        command("Restore failed. Your current entries are unchanged.") {
            repository.restore(incoming)
            state.value = state.value.copy(transfer = null, message = "Ledger restored")
            choose(null)
            page(BusinessPage.Daily)
        }
    }

    /**
     * Shares a single in-flight lock across setup, posting and file operations. Only
     * safe model messages reach the UI. I/O failures retain the draft, and cancellation
     * propagates to the ViewModel scope without reporting a misleading error.
     */
    private fun command(fallback: String, action: suspend () -> Unit) {
        if (state.value.busy) return
        state.value = state.value.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                action()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                val message = (failure as? LedgerIssue)?.message ?: fallback
                val current = state.value
                when {
                    current.editor != null -> editor(current.editor.copy(error = message))
                    current.transfer != null -> state.value = current.copy(transfer = current.transfer.copy(error = message))
                    else -> state.value = current.copy(message = message)
                }
            } finally {
                state.value = state.value.copy(busy = false)
            }
        }
    }
}
