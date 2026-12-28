# Day screen

The [activity](../app/src/main/java/com/nyoike/myday/MainActivity.kt) hosts lifecycle-aware collections for the editor and [DayViewModel](../app/src/main/java/com/nyoike/myday/day/DayViewModel.kt). It owns the system bars and resolves a missing appearance preference against Android's theme. No activity or drawing reference is held by the ViewModel.

## Selection and time

A missing date follows local midnight and a missing half-day follows local noon and midnight. Tapping a date pins it, including today. The Today action clears both choices. Back dismisses the active panel and leaves the selected date intact. Dates cross the saved-state boundary as epoch days, with no zone conversion. This state supports Android recreation and is separate from durable preferences and user records.

[DayScreen](../app/src/main/java/com/nyoike/myday/day/DayScreen.kt) samples the device clock once per second while the hands are visible and once per minute under a modal, calendar or opposite half-day. The hands and central cap disappear as the opposite face crosses into view and return when the displayed half matches device time. The separate Now label keeps its real time. A resumed screen immediately resamples the date and time zone. Minute changes update the time label and date. The moving hands read the full timestamp during drawing. The [angle calculation](../app/src/main/java/com/nyoike/myday/day/model/ClockAngles.kt) maps time to clockwise degrees from twelve, regardless of the selected day or schedule period. The [dial](../app/src/main/java/com/nyoike/myday/day/ClockFace.kt) uses a shorter hour blade, a minute baton and a counterweighted seconds needle. Time text sits below the face to keep the hands clear of a moving label.

## Gestures and motion

The Day surface is a single choice of clock, details or calendar. The screen animates toward that choice. Reversing the AM/PM flip changes the destination immediately. The visible rotation never supplies the schedule selection. The [palette](../app/src/main/java/com/nyoike/myday/ui/theme/Color.kt) blends its gradient stops in step with the reveal around the measured theme button.

The [week dock and calendar](../app/src/main/java/com/nyoike/myday/day/CalendarPanel.kt) share the selected date. Settling a carousel page commits its epoch day. The agenda transition receives its own date for each outgoing and incoming page. A single Room observation supplies all Day surfaces. The outgoing agenda retains its previous snapshot during the slide. Updating records on the same day leaves the transition key unchanged.

## Creating and changing plans

[PlannerEditorViewModel](../app/src/main/java/com/nyoike/myday/day/PlannerEditorViewModel.kt) owns a bounded form, the original values and any discard prompt. Opening a new form assigns one ID. An edit starts from the original date and retains the ID, including when the user moves the item. The editor validates the title and boundaries, then awaits a Room transaction. A failed save keeps the draft available for retry. After a successful commit, Day selects the date and ID and the dialog closes. The Room observation supplies updated records. The [editor](../app/src/main/java/com/nyoike/myday/day/PlannerEditor.kt) retains a visual copy during the reverse stagger. Disabling animations skips the delays. Cancelling an edited draft requires confirmation.

[TimeControls](../app/src/main/java/com/nyoike/myday/day/TimeControls.kt) offers direct input alongside the vertical ribbon. Moving the ribbon snaps the start to a quarter hour and retains a valid duration. Select **Next day** to specify an overnight interval manually. Durations range from one minute to 24 hours. The editor warns about overlapping intervals and allows them. Entering task mode removes durations and optionally keeps a due time.

[Planner.kt](../app/src/main/java/com/nyoike/myday/day/model/Planner.kt) contains the local-time calculations. The half-open interval from 11:45 to 12:15 becomes two 7.5-degree arcs. An activity from 23:30 to 00:30 appears in two daily agendas but remains one record with one completion flag. Untimed tasks sort after the timed entries. [ScheduleTracks](../app/src/main/java/com/nyoike/myday/day/ScheduleTracks.kt) packs concurrent activities by track and uses the same radius for drawing and hit testing. The [agenda](../app/src/main/java/com/nyoike/myday/day/AgendaPanel.kt) makes every item accessible even if its arc is too small for a title.

## Card actions and recovery

Use the [card menu](../app/src/main/java/com/nyoike/myday/day/PlanActions.kt) in details or the calendar. The selected row’s ID identifies the item even if two entries have the same title and time.

| Action | Behavior |
| --- | --- |
| Reschedule | Opens the animated timing form with the original date and title visible. Today and Tomorrow follow the local calendar. +7 days counts from the original date. The full date picker and independent time inputs remain available. The original ID, notes, category and completion survive the move. |
| Duplicate | Starts an editable, unchecked draft with a new ID. Time, category and notes are copied. The original remains unchanged, and cancelling writes nothing. |
| Delete | Shows the title, original date and time before deletion. The confirmation explains when two dates share the same activity. Back and Cancel leave the record intact. |
| Undo | Reverses the latest deletion, move, edit or completion. Undoing a move reveals the original start day and period. A failed undo can be retried. |

The [Room transaction](persistence.md#records-and-queries) checks the current row in both directions. One inverse is retained while the message is visible. The ten-second timer respects longer Android accessibility timeouts and restarts after a pause or modal. Rotation retains the action. Dismissal, timeout or the next successful change ends the offer. A fresh launch does not provide a recycle bin. Deleting a plan commits immediately.

## Local time and travel

Schedule labels and arcs keep the original local date and time. When the device changes zones, the agenda adds the original zone to the caption. The [time rules](../app/src/main/java/com/nyoike/myday/day/model/PlanTime.kt) compare actual instants for overlap checks, elapsed duration and the live marker. The clock hands always show device time.

A local minute that does not exist requires a new time. For a repeated minute, choose the first or second occurrence using its UTC offset. Starts, ends and task deadlines are validated independently. An activity must have a positive local span of at most 24 hours and its end must follow the start in actual time. A spring transition can make the elapsed duration shorter than the span drawn on the clock. Earlier database versions have no explicit occurrence recorded, so the editor asks for it on the next applicable edit.

## Verification

The [debug previews](../app/src/debug/java/com/nyoike/myday/day/DayPreviews.kt) use a fixed leap-day clock. Only previews and tests supply sample entries. A new installation starts empty. Subsequent launches read the local planner.

| Layout | Native Android test render |
| --- | --- |
| Clock and three activity tracks | [Paper](screenshots/phase-1/clock-light.png) and [charcoal](screenshots/phase-1/clock-dark.png) |
| Editor | [Activity](screenshots/phase-2/editor-light.png) and [task with 200% text](screenshots/phase-2/task-large-text.png) |
| Save recovery | [Retry on a narrow phone with 200% text](screenshots/phase-2/retry-large-text.png) |
| Card actions | [Rescheduling an activity](screenshots/phase-3/reschedule-light.png) and [undo at 200% text](screenshots/phase-3/undo-large-text.png) |
| Local time | [Choosing a repeated deadline](screenshots/phase-3/repeated-time-dark.png) |
| Details | [Stacked phone](screenshots/phase-3/details-dark.png) and [split tablet](screenshots/phase-3/wide-details.png) |
| Selected date | [Carousel and calendar agenda](screenshots/phase-3/calendar-dark.png) |

- [Projection and editor tests](../app/src/test/java/com/nyoike/myday/PlannerTest.kt) cover the ribbon, overlap lanes, date boundaries, validation, discard, redelivery and linked completion.
- [Launcher](../app/src/androidTest/java/com/nyoike/myday/LauncherTest.kt) and [planner interaction tests](../app/src/androidTest/java/com/nyoike/myday/PlannerInteractionTest.kt) run on the host via AndroidJUnit4 and Robolectric, and are compiled into the Android instrumentation APK.
- [Native rendering tests](../app/src/test/java/com/nyoike/myday/DayRenderingTest.kt) exercise fixed visual states and write PNGs under `app/build/reports/day`.
- [KDoc coverage](../app/src/test/java/com/nyoike/myday/KDocCoverageTest.kt) includes all handwritten Kotlin, including debug and both test roots.

```sh
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest :app:dokkaGenerate
```

At the [Phase 1 checkpoint](../MYDAY_PLAN.md#6-implementation-sequence-and-release-checks), 28 host checks passed, including the nine shared Compose interactions on Robolectric API 36 and five rendering tests. The latter exercise pointer hit testing, both themes, an interrupted flip, enlarged text and tablet bounds. The earlier emulator run was blocked by repeated Android System UI stalls. The instrumentation APK still needs a physical-device or responsive emulator run. Real keyboard behavior, TalkBack and frame timing remain device checks.

Phase 1 lint reported zero errors and ten toolchain, target or dependency version advisories. Dokka generated 168 HTML pages, including private functions. All local file links in those pages resolved. Dokka warned about the inherited AndroidX `MenuHost.addMenuProvider` parameter `Lifecycle.State`.

See the [storage guide](persistence.md#verification) for file and migration tests.

## Phase 3 results

- [Action interactions](../app/src/androidTest/java/com/nyoike/myday/PlanActionsTest.kt) cover cancelling deletion, confirming it, rotating before undo, changing completion in both directions, duplicating from Calendar and moving tomorrow’s task back with Undo.
- [Domain and ViewModel checks](../app/src/test/java/com/nyoike/myday/DayActionsTest.kt) cover stale commands, failure recovery, year-end moves, reinstating saved drafts, picker limits, missing and repeated times, and the original ID after undo.
- [DataStore verification](../app/src/test/java/com/nyoike/myday/AppearanceStoreTest.kt) closes each preferences owner before reading the same file from a new one.
- [File-backed tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) validate the populated schema upgrades, restoring a deleted row after closing the database, repeated offsets, privacy and conflicting changes.


The offline run passed all 55 host checks with zero skips. The suite includes 13 launcher and Compose interactions, six database and privacy checks and nine native rendering checks. The two fixed-time clock renders match the Phase 1 references byte for byte. The ordinary editor and retry captures match Phase 2. The new action, calendar and large-text renders appear [above](#verification).

These Android interactions use Robolectric API 36 with isolated files. No test device was connected for this run. Physical TalkBack, keyboard, force-stop, reboot, reduced-motion settings and frame timing remain release checks.

The debug app and instrumentation APKs built offline and both signatures verified. Lint reported zero errors and twelve toolchain, target or dependency version advisories. The handwritten KDoc check passed. All local file links in the 293 generated Dokka pages resolve. The existing AndroidX warning about the inherited `MenuHost.addMenuProvider` parameter `Lifecycle.State` remains.

## Habits on Day

Use the **Habits** ring beside the clock or on Calendar to open the tracker at the displayed date. Its sweep represents the proportion of non-excused goals met. Tap the dial or open Calendar for the **Daily habits** cards after the plans. A future goal is visible and read-only. The habit name opens its [full history](habits.md) and a correction here changes the same underlying observation. The rings and check-ins have their own completion counts, independent of task completion and scheduled time arcs.
