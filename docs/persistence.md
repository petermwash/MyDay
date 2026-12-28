# Local planner storage

The first install opens an empty planner. After a successful save, reopen My Day offline, choose the date again and the clock and both agendas read the saved entry. Closing the editor without saving leaves the database unchanged. Phase 1 had no on-disk records to import.

**Keep the installed app and its data.** Plans, habits and ledger entries are recorded in the app’s private `planner.db` on this device. Clearing app storage or uninstalling removes them. Automatic backup and device transfer are excluded. [Encrypted backup and restore](business.md#backup-and-restore) cover only Business. The private Room file has no additional app-level database encryption.

## Ownership

| Component | Responsibility |
| --- | --- |
| [MyDayApplication](../app/src/main/java/com/nyoike/myday/MyDayApplication.kt) | Creates one lazy Room database with separate planner, habit and business repositories per process. It retains the application context only. |
| [MainActivity](../app/src/main/java/com/nyoike/myday/MainActivity.kt) | Injects repositories and separate saved-state handles into the Activity-scoped ViewModels. Lifecycle-aware collection feeds the existing Compose surfaces. |
| [DayViewModel](../app/src/main/java/com/nyoike/myday/day/DayViewModel.kt) | Observes one date. A changed date cancels the previous observation. A read error offers retry and stays distinct from an empty day. A pending change disables the affected row’s edit, action and completion controls. |
| [PlannerEditorViewModel](../app/src/main/java/com/nyoike/myday/day/PlannerEditorViewModel.kt) | Owns the recoverable draft, overlap window and write. It rejects duplicate submissions, keeps failed drafts editable and closes after acknowledgement. |
| [PlannerRepository](../app/src/main/java/com/nyoike/myday/day/model/PlannerRepository.kt) and [Room adapter](../app/src/main/java/com/nyoike/myday/day/data/RoomPlannerRepository.kt) | Expose immutable domain records and suspending commands. Map stable track codes, epoch days and minute offsets without converting through UTC. |
| [PlannerDatabase and PlanDao](../app/src/main/java/com/nyoike/myday/day/data/PlannerDatabase.kt) | Own SQL, migration and write transactions. Room invalidates active queries after commits. |
| [BusinessDao and RoomBusinessRepository](../app/src/main/java/com/nyoike/myday/business/data/BusinessDao.kt) | Validate linked payments, refunds and corrections against the current journal in a single transaction. Restore can extend a matching history and cannot remove local entries. |

The saved-state registry contains navigation fields, the unfinished form, a pending confirmation and at most one inverse change. It never holds the schedule. Closing a process mid-write can interrupt acknowledgement. A restored form is unlocked and retries with the same ID. An activity rotation retains the running ViewModel. Fresh launches open the current day. [AppearanceStore](../app/src/main/java/com/nyoike/myday/day/data/AppearanceStore.kt) restores the explicit light or dark preference from DataStore. Until the first manual toggle, the system appearance applies.

### Commit durability

The [Room builder](../app/src/main/java/com/nyoike/myday/day/data/PlannerDatabase.kt) requests `PRAGMA synchronous = FULL` on the writer for each open. This asks SQLite to flush the transaction before the app acknowledges a save. The cost is extra storage work, so Room performs writes off the UI thread and commits related rows together. The [database tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) read the mode in a writer transaction on both first open and reopen. See [Android's guidance on write-ahead logging and synchronization](https://developer.android.com/topic/performance/sqlite-performance-best-practices) for the difference between app termination and sudden device power loss. Continue to back up each business.

## Records and queries

Each plan has a UUID, start date, title, notes and completion flag. A task may have a due minute. Activities have inclusive start and exclusive end minutes, a next-day flag and a track. Timed records keep the original time-zone ID. The displayed local date and times stay as entered across device zone changes. The editor rejects skipped minutes and records an explicit offset for each repeated minute. See [local time handling](day.md#local-time-and-travel).

The compound index on `day, startMinute` supports tasks and timed activity ranges. The query reads from the day before the requested window through its last day. Only overnight rows ending after midnight carry into the first date. Durations are bounded to 24 hours, so nothing earlier can overlap. The editor watches three days on either side of the draft day. This covers overnight intervals and comparisons with distant time zones without scanning the whole planner. Typing a title, flipping AM/PM or moving the seconds hand does not open a new query.

For example, a 23:30–00:30 activity appears twice with one ID. Changing completion on either side updates the same column. Every [PlanChange](../app/src/main/java/com/nyoike/myday/day/model/PlannerRepository.kt) carries the expected and desired rows. Room compares the entire current row to the expected value before deleting or upserting within one transaction. If the desired row already exists the replay is harmless. A stale edit offers to save a separate copy. An outdated undo cannot replace a later change. Two identical names or intervals remain distinct if the IDs differ. A same-ID retry cannot insert another record.

## Schema history and privacy

| Version | Purpose |
| --- | --- |
| [1](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/1.json) | Initial Room schema created during Phase 2 as the baseline for a populated upgrade test. Phase 1 shipped no database. |
| [2](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/2.json) | Phase 2 added the date and start-minute index plus nullable `zoneId`. The migration preserves local minutes, identifiers and notes. An unknown original zone stays null during upgrade. |
| [3](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/3.json) | Phase 3 adds nullable `startOffset` and `endOffset` in seconds east of UTC. A task deadline uses the start field. Existing rows retain all original fields and have no invented occurrence. |
| [4](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/4.json) | Phase 4 adds habit identities, dated rules and daily observations. The [Habits guide](habits.md#architecture-and-storage) describes the transaction checks. |
| [5](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/5.json) | Phase 5 adds one business profile and an append-only journal. Dated events, settlement links, correction history and coverage boundaries share the same local database. |
| [6](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/6.json) | Phase 6 adds versioned monthly reports and cleanup receipts. [Optional cleanup](months.md#optional-cleanup) can remove only independent, fully paid cash entries in a reviewed period. |
| [7](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/7.json) | Named business profiles retain the active selection and per-business [rent and loan instructions](release.md). The original profile is selected on upgrade. |

Keep all schema exports in Git. For the next change, increment the Room version, register a preserving migration on the production builder, export the new schema and exercise the path with populated older files. There is no destructive fallback. The [Room migration guide](https://developer.android.com/training/data-storage/room/migrating-db-versions) describes the schema export and validation workflow.

The [manifest](../app/src/main/AndroidManifest.xml) disables backup. The [legacy rules](../app/src/main/res/xml/backup_rules.xml) and [cloud and device-transfer rules](../app/src/main/res/xml/data_extraction_rules.xml) explicitly exclude the database directory, including journals. Error messages avoid exposing titles, notes and raw database errors.

## Verification

- [File-backed storage tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) reopen real SQLite files, exercise a populated migration, validate the packaged backup rules and compare plans across dates and zones.
- [Restart interaction](../app/src/androidTest/java/com/nyoike/myday/PlannerRestartTest.kt) launches the editor, creates both kinds of plan for tomorrow, checks completion, closes the Activity and database, edits after relaunch and verifies the result after a second reopen.
- [ViewModel tests](../app/src/test/java/com/nyoike/myday/PlannerPersistenceTest.kt) control write timing, interrupted acknowledgement, failure and retry. They also count subscriptions during date changes.
- [Test application](../app/src/androidTest/java/com/nyoike/myday/PlannerTestApplication.kt) supplies a new, randomly named file for each interaction test. All fixtures stay outside production code.

Run the [build and test commands](../README.md#build-on-a-development-machine) to regenerate the local verification reports.

See the [Phase 3 results](day.md#phase-3-results), [Phase 4 results](habits.md#verification) and [Phase 5 results](business.md#verification) for subsequent checks.

### Phase 2 results

All 37 host tests passed with no skips. The suite includes ten shared Compose interactions, four file and privacy tests, six rendering checks, model and ViewModel tests and a declaration-level KDoc check. The native Robolectric API 36 renders of both clocks, the phone and tablet agendas and the calendar match the Phase 1 captures byte for byte. See the [current editor and retry state](day.md#verification) at normal and doubled text sizes.

The debug app and instrumentation APKs built and passed signature verification. Lint reported zero errors and twelve target, toolchain or dependency upgrade advisories. Dokka generated 226 pages with no missing local file links. The existing warning about the inherited AndroidX `MenuHost.addMenuProvider` parameter `Lifecycle.State` remains.

The restart test destroys the launcher, closes the database, replaces its repository and opens the same file twice on the host. A physical force-stop, device reboot and the installed instrumentation suite remain device checks. No user device or personal planner data was used.
