# Day screen

The [activity](../app/src/main/java/com/nyoike/myday/MainActivity.kt) hosts lifecycle-aware collections for the editor and [DayViewModel](../app/src/main/java/com/nyoike/myday/day/DayViewModel.kt). It owns the system bars and resolves a missing appearance preference against Android's theme. No activity or drawing reference is held by the ViewModel.

## Selection and time

A missing date follows local midnight and a missing half-day follows local noon and midnight. Tapping a date pins it, including today. The Today action clears both choices. Back dismisses the active panel and leaves the selected date intact. Dates cross the saved-state boundary as epoch days, with no zone conversion. This state supports Android recreation and is separate from durable preferences and user records.

[DayScreen](../app/src/main/java/com/nyoike/myday/day/DayScreen.kt) samples the local clock while visible. Minute changes update the time label and date. The moving hands read the full timestamp during drawing. The [angle calculation](../app/src/main/java/com/nyoike/myday/day/model/ClockAngles.kt) maps time to clockwise degrees from twelve, regardless of the selected day or schedule period. The [dial](../app/src/main/java/com/nyoike/myday/day/ClockFace.kt) uses a shorter hour blade, a minute baton and a counterweighted seconds needle. Time text sits below the face to keep the hands clear of a moving label.

## Gestures and motion

The Day surface is a single choice of clock, details or calendar. The screen animates toward that choice. Reversing the AM/PM flip changes the destination immediately. The visible rotation never supplies the schedule selection. The [palette](../app/src/main/java/com/nyoike/myday/ui/theme/Color.kt) blends its gradient stops in step with the reveal around the measured theme button.

The [week dock and calendar](../app/src/main/java/com/nyoike/myday/day/CalendarPanel.kt) share the selected date. Settling a carousel page commits its epoch day. The agenda transition receives its own date for each outgoing and incoming page. Future storage should supply a single schedule stream for all Day surfaces. Keep item creation, database writes and second-by-second ticks out of that transition.

## Creating and changing plans

[PlannerEditorViewModel](../app/src/main/java/com/nyoike/myday/day/PlannerEditorViewModel.kt) owns a bounded form, the original values and any discard prompt. Opening a new form assigns one ID. Editing keeps the existing ID and original start date. The editor validates the title and boundaries, then calls the Day owner synchronously. Day replaces that ID in a new immutable list, selects the date, and reveals the item. Only then does the dialog close. The [editor](../app/src/main/java/com/nyoike/myday/day/PlannerEditor.kt) retains a visual copy during the reverse stagger. Disabling animations skips the delays. Cancelling an edited draft requires confirmation.

[TimeControls](../app/src/main/java/com/nyoike/myday/day/TimeControls.kt) offers direct input alongside the vertical ribbon. Moving the ribbon snaps the start to a quarter hour and retains a valid duration. Select **Next day** to specify an overnight interval manually. Durations range from one minute to 24 hours. The editor warns about overlapping intervals and allows them. Entering task mode removes durations and optionally keeps a due time.

[Planner.kt](../app/src/main/java/com/nyoike/myday/day/model/Planner.kt) contains the local-time calculations. The half-open interval from 11:45 to 12:15 becomes two 7.5-degree arcs. An activity from 23:30 to 00:30 appears in two daily agendas but remains one record with one completion flag. Untimed tasks sort after the timed entries. [ScheduleTracks](../app/src/main/java/com/nyoike/myday/day/ScheduleTracks.kt) packs concurrent activities by track and uses the same radius for drawing and hit testing. The [agenda](../app/src/main/java/com/nyoike/myday/day/AgendaPanel.kt) makes every item accessible even if its arc is too small for a title.

**Storage boundary** — The session list lives in the retained Day ViewModel. The saved-state registry holds navigation and an unfinished draft. It does not contain a second copy of the schedule. Phase 2 should substitute a Room-backed repository with an observable list, commit acknowledgement and failure handling. Time-zone disambiguation, deleting and undoing changes remain later work.

## Verification

The [debug previews](../app/src/debug/java/com/nyoike/myday/day/DayPreviews.kt) use a fixed leap-day clock. Only previews and tests supply sample entries. The launch path always starts with an empty session.

| Layout | Native Android test render |
| --- | --- |
| Clock and three activity tracks | [Paper](screenshots/phase-1/clock-light.png) and [charcoal](screenshots/phase-1/clock-dark.png) |
| Editor | [Activity](screenshots/phase-1/editor-light.png) and [task with 200% text](screenshots/phase-1/task-large-text.png) |
| Details | [Stacked phone](screenshots/phase-1/details-dark.png) and [split tablet](screenshots/phase-1/wide-details.png) |
| Selected date | [Carousel and calendar agenda](screenshots/phase-1/calendar-dark.png) |

- [Projection and editor tests](../app/src/test/java/com/nyoike/myday/PlannerTest.kt) cover the ribbon, overlap lanes, date boundaries, validation, discard, redelivery and linked completion.
- [Launcher](../app/src/androidTest/java/com/nyoike/myday/LauncherTest.kt) and [planner interaction tests](../app/src/androidTest/java/com/nyoike/myday/PlannerInteractionTest.kt) run on the host via AndroidJUnit4 and Robolectric, and are compiled into the Android instrumentation APK.
- [Native rendering tests](../app/src/test/java/com/nyoike/myday/DayRenderingTest.kt) exercise fixed visual states and write PNGs under `app/build/reports/day`.
- [KDoc coverage](../app/src/test/java/com/nyoike/myday/KDocCoverageTest.kt) includes all handwritten Kotlin, including debug and both test roots.

```sh
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest :app:dokkaGenerate
```

All 28 host checks passed, including the nine shared Compose interactions on Robolectric API 36 and five rendering tests. The latter exercise pointer hit testing, both themes, an interrupted flip, enlarged text and tablet bounds. The earlier emulator run was blocked by repeated Android System UI stalls. The new instrumentation APK still needs a physical-device or responsive emulator run. Real keyboard behavior, TalkBack and frame timing remain device checks.

Lint reported zero errors and ten toolchain, target or dependency version advisories. Dokka generated 168 HTML pages, including private functions. All local file links in those pages resolved. Dokka warned about the inherited AndroidX `MenuHost.addMenuProvider` parameter `Lifecycle.State`.
