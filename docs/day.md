# Day screen

The [activity](../app/src/main/java/com/nyoike/myday/MainActivity.kt) hosts one lifecycle-aware collection of [DayViewModel](../app/src/main/java/com/nyoike/myday/day/DayViewModel.kt). It owns the system bars and resolves a missing appearance preference against Android's theme. No activity or drawing reference is held by the ViewModel.

## Selection and time

A missing date follows local midnight and a missing half-day follows local noon and midnight. Tapping a date pins it, including today. The Today action clears both choices. Back dismisses the active panel and leaves the selected date intact. Dates cross the saved-state boundary as epoch days, with no zone conversion. This state supports Android recreation and is separate from durable preferences and user records.

[DayScreen](../app/src/main/java/com/nyoike/myday/day/DayScreen.kt) samples the local clock while visible. Minute changes update the time label and date. The moving hands read the full timestamp during drawing. The [angle calculation](../app/src/main/java/com/nyoike/myday/day/model/ClockAngles.kt) maps time to clockwise degrees from twelve, regardless of the selected day or schedule period. The [dial](../app/src/main/java/com/nyoike/myday/day/ClockFace.kt) uses a shorter hour blade, a minute baton and a counterweighted seconds needle. Time text sits below the face to keep the hands clear of a moving label.

## Gestures and motion

The Day surface is a single choice of clock, details or calendar. The screen animates toward that choice. Reversing the AM/PM flip changes the destination immediately. The visible rotation never supplies the schedule selection. The [palette](../app/src/main/java/com/nyoike/myday/ui/theme/Color.kt) blends its gradient stops in step with the reveal around the measured theme button.

The [week dock and calendar](../app/src/main/java/com/nyoike/myday/day/CalendarPanel.kt) share the selected date. Settling a carousel page commits its epoch day. The agenda transition receives its own date for each outgoing and incoming page. Future storage should supply a single schedule stream for all Day surfaces. Keep item creation, database writes and second-by-second ticks out of that transition.

## Verification

Use the two fixed-time previews in DayScreen for side-by-side theme inspection. Run [clock angle tests](../app/src/test/java/com/nyoike/myday/ClockAnglesTest.kt), [ViewModel tests](../app/src/test/java/com/nyoike/myday/DayViewModelTest.kt) and [device tests](../app/src/androidTest/java/com/nyoike/myday/LauncherTest.kt) when changing the dial, restoration keys or gestures.

The first Day build produced a debug APK and an instrumentation APK. The following command also succeeded offline in the warmed, isolated Gradle home.

```sh
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest :app:dokkaGenerate
```

All seven JVM tests passed. Three exercise the clock, three exercise selection and recreation, and one enforces KDoc coverage. Lint reported zero errors and ten toolchain, target or dependency update advisories. Dokka generated 69 HTML pages including private helpers. A check of local file links found no missing targets. Dokka warned about resolving the inherited AndroidX `MenuHost.addMenuProvider` parameter `Lifecycle.State`.

### API 36 emulator

The installed Day APK cold-started into the [light clock](screenshots/day-light.png). Opening the [calendar](screenshots/calendar.png), choosing Tuesday and closing it updated the date and week dock. The [dark clock](screenshots/day-dark.png) shows the PM schedule for Tuesday while the hands and digital time still read the device's current AM time. Tapping the clock opened the [details panel](screenshots/day-details.png). These screenshots are manual checks of the settled screens. Smoothness and transitions on a physical device still need review.

The automated Compose suite is **incomplete**. The emulator initially timed out during process startup. After precompiling both APKs the runner began the recreation test. Repeated Android System UI stalls blocked the run. Retry the three launcher tests on a responsive emulator before signing off Phase 1. In particular, verify activity recreation on device in addition to the passing saved-state JVM tests.
