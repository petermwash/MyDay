# Local planner storage

The first install opens an empty planner. After a successful save, reopen My Day offline, choose the date again and the clock and both agendas read the saved entry. Closing the editor without saving leaves the database unchanged. Phase 1 had no on-disk records to import.

**Keep the installed app and its data.** Plans live only in the app’s private `planner.db` on this device. Clearing app storage or uninstalling removes them. Automatic backup and device transfer are excluded. There is no export, remote copy or additional database encryption in this phase.

## Ownership

| Component | Responsibility |
| --- | --- |
| [MyDayApplication](../app/src/main/java/com/nyoike/myday/MyDayApplication.kt) | Creates one lazy Room repository per process. It retains the application context only. |
| [MainActivity](../app/src/main/java/com/nyoike/myday/MainActivity.kt) | Injects that repository and separate saved-state handles into the two Activity-scoped ViewModels. Lifecycle-aware collection feeds the existing Compose surfaces. |
| [DayViewModel](../app/src/main/java/com/nyoike/myday/day/DayViewModel.kt) | Observes one date. A changed date cancels the previous observation. A read error offers retry and stays distinct from an empty day. Completion changes disable only the pending checkbox. |
| [PlannerEditorViewModel](../app/src/main/java/com/nyoike/myday/day/PlannerEditorViewModel.kt) | Owns the recoverable draft, overlap window and write. It rejects duplicate submissions, keeps failed drafts editable and closes after acknowledgement. |
| [PlannerRepository](../app/src/main/java/com/nyoike/myday/day/model/PlannerRepository.kt) and [Room adapter](../app/src/main/java/com/nyoike/myday/day/data/RoomPlannerRepository.kt) | Expose immutable domain records and suspending commands. Map stable track codes, epoch days and minute offsets without converting through UTC. |
| [PlannerDatabase and PlanDao](../app/src/main/java/com/nyoike/myday/day/data/PlannerDatabase.kt) | Own SQL, migration and write transactions. Room invalidates active queries after commits. |

The saved-state registry contains small navigation fields and an unfinished form. It never holds the schedule. Closing a process mid-write can interrupt acknowledgement. A restored form is unlocked and retries with the same ID. An activity rotation retains the running ViewModel. Fresh launches default to the current date and system appearance.

## Records and queries

Each plan has a UUID, start date, title, notes and completion flag. A task may have a due minute. Activities have inclusive start and exclusive end minutes, a next-day flag and a track. Timed records keep the original time-zone ID. The displayed local date and times stay as entered across device zone changes. Resolving skipped or repeated local times is a separate Day requirement.

The compound index on `day, startMinute` supports tasks and timed activity ranges. The query reads from the day before the requested window through its last day. Only overnight rows ending after midnight carry into the first date. Durations are bounded to 24 hours, so nothing earlier can overlap. The editor also watches the following day for overnight conflicts. Typing a title, flipping AM/PM or moving the seconds hand does not open a new query.

For example, a 23:30–00:30 activity appears twice with one ID. Changing completion on either side updates the same column. The editor reads the current row and upserts in one transaction, preserving a check mark changed after editing began. Two identical names or intervals remain distinct if the IDs differ. A same-ID retry cannot insert another record.

## Schema history and privacy

| Version | Purpose |
| --- | --- |
| [1](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/1.json) | Initial Room schema created during Phase 2 as the baseline for a populated upgrade test. Phase 1 shipped no database. |
| [2](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/2.json) | Current schema adds the date and start-minute index plus nullable `zoneId`. The migration preserves local minutes, identifiers and notes. An unknown original zone stays null during upgrade. |

Keep both JSON exports in Git. For the next change, increment the Room version, register a preserving migration on the production builder, export the new schema and exercise the path with populated older files. There is no destructive fallback. The [Room migration guide](https://developer.android.com/training/data-storage/room/migrating-db-versions) describes the schema export and validation workflow.

The [manifest](../app/src/main/AndroidManifest.xml) disables backup. The [legacy rules](../app/src/main/res/xml/backup_rules.xml) and [cloud and device-transfer rules](../app/src/main/res/xml/data_extraction_rules.xml) explicitly exclude the database directory, including journals. Error messages avoid exposing titles, notes and raw database errors.

## Verification

- [File-backed storage tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) reopen real SQLite files, exercise a populated migration, validate the packaged backup rules and compare plans across dates and zones.
- [Restart interaction](../app/src/androidTest/java/com/nyoike/myday/PlannerRestartTest.kt) launches the editor, creates both kinds of plan for tomorrow, checks completion, closes the Activity and database, edits after relaunch and verifies the result after a second reopen.
- [ViewModel tests](../app/src/test/java/com/nyoike/myday/PlannerPersistenceTest.kt) control write timing, interrupted acknowledgement, failure and retry. They also count subscriptions during date changes.
- [Test application](../app/src/androidTest/java/com/nyoike/myday/PlannerTestApplication.kt) supplies a new, randomly named file for each interaction test. All fixtures stay outside production code.

Run the [build and test commands](../README.md#build-on-a-development-machine) to regenerate the local verification reports.

### Phase 2 results

All 37 host tests passed with no skips. The suite includes ten shared Compose interactions, four file and privacy tests, six rendering checks, model and ViewModel tests and a declaration-level KDoc check. The native Robolectric API 36 renders of both clocks, the phone and tablet agendas and the calendar match the Phase 1 captures byte for byte. See the [current editor and retry state](day.md#verification) at normal and doubled text sizes.

The debug app and instrumentation APKs built and passed signature verification. Lint reported zero errors and twelve target, toolchain or dependency upgrade advisories. Dokka generated 226 pages with no missing local file links. The existing warning about the inherited AndroidX `MenuHost.addMenuProvider` parameter `Lifecycle.State` remains.

The restart test destroys the launcher, closes the database, replaces its repository and opens the same file twice on the host. A physical force-stop, device reboot and the installed instrumentation suite remain device checks. No user device or personal planner data was used.
