package com.nyoike.myday.business

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.nyoike.myday.business.model.MonthView
import java.time.LocalDate

/**
 * Keeps the system file pickers registered while the private composition is removed
 * on pause. Neither a returned URI nor a pending cleanup may trigger work until the
 * user authenticates again. The review and continuation are memory-only and are
 * deliberately abandoned if Android destroys this Activity during file selection.
 *
 * @param host Activity whose result registry outlives the locked composition.
 */
internal class BusinessDocuments(host: ComponentActivity) {
    /** One pending file purpose, captured only after an explicit user action. */
    private var selected: ((BusinessViewModel, String) -> Unit)? = null

    /** A picker result can arrive before onResume. Keep it inert until [consume] runs. */
    private var ready: ((BusinessViewModel) -> Unit)? = null

    /** Android decides the provider, location and permissions for a password-protected export. */
    private val backup = host.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"), ::receive)

    /** Both import and cleanup verification read an existing encrypted file. */
    private val read = host.registerForActivityResult(ActivityResultContracts.OpenDocument(), ::receive)

    /** Plain reports require their own Android MIME type and a deliberate save. */
    private val report = host.registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain"), ::receive)

    /** Bind the selected URI to its original action once. Cancellation drops the whole request. */
    private fun receive(uri: Uri?) {
        val action = selected
        selected = null
        if (action != null && uri != null) ready = { model -> action(model, uri.toString()) }
    }

    /** Resume the original file operation only after authentication, at most once per selection. */
    fun consume(model: BusinessViewModel) {
        val action = ready
        ready = null
        action?.invoke(model)
    }

    /** Capture the chosen backup direction and optional cleanup review without retaining a password. */
    fun document(restore: Boolean, today: LocalDate, cleanup: CleanupRequest? = null) {
        selected = { model, uri -> model.document(uri, restore, cleanup) }
        if (restore) read.launch(arrayOf("*/*")) else backup.launch("MyDay-ledger-$today.myday")
    }

    /** Bind a readable export to the exact month the user requested before Android opened its picker. */
    fun export(view: MonthView) {
        selected = { model, uri -> model.saveReport(uri, view) }
        report.launch("MyDay-${view.report.period}.txt")
    }
}
