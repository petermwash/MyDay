# My Day

My Day is an offline Android planner under development. The [implementation plan](MYDAY_PLAN.md) lists the milestones, original design decisions and verification criteria. The [clock and planner reference](docs/reference/planner-clock.gist.txt) is an unchanged source snapshot outside the app build.

## Try the Day screen

- Tap a weekday, swipe the dock by a week or swipe the clock by a day. In **Calendar**, tap the month to jump to a date or swipe the carousel. **Today** returns to local time.
- Use **+ Add** on the clock, details or calendar. Pick **Task** for an optional deadline or **Activity** for a time block. Tap the times for minute precision, or drag the ribbon to move the whole block. Select **Next day** for an overnight end.
- Tap a colored arc to open its entry. Tap the dial for the complete agenda. The checkboxes and **Edit** actions work from both details and calendar.
- Tap **AM** or **PM** to flip the schedule. The dial and digital time always show device time. Use the sun or moon to change the palette. My Day remembers your choice.
- Open the three-dot menu on a card in **Day details** or **Calendar**. **Reschedule** moves the original, **Duplicate** opens an unchecked copy for review and **Delete** asks for confirmation. For an unfinished plan, choose **Reschedule** and tap **Tomorrow** to move it without retyping anything.
- Tap **Undo** after deleting, editing, moving or changing completion. The most recent action is available for ten seconds, extended by your accessibility settings. After the message disappears there is no recovery bin.
- **Plans are saved locally.** Reopen My Day and choose the same date to find saved tasks, activities, notes and completion. If a write fails, the editor keeps the draft and offers **Retry save**. Clearing storage or uninstalling removes local records. Automatic backup and device transfer are excluded. See the [storage guide](docs/persistence.md).

The `myday-phase-2` tag keeps the first Room version available for comparison. The `myday-phase-1` tag preserves the previous in-memory planner. The [Phase 0 record](docs/phase-0.md) describes the recovered build. The `myday-phase-0` tag keeps the original launcher available for comparison.

## Build on a development machine

Use JDK 21 to run the Gradle daemon, the Android SDK with platform 36.1 and Build Tools 36.0.0, and an Android 8.0 (API 26) or newer test device. Open the directory containing `settings.gradle.kts` in Android Studio. Let Studio create the machine-specific `local.properties`.

The project uses the Gradle 9.3.1 wrapper, Android Gradle Plugin 9.1.0 with built-in Kotlin, and the matching Compose compiler plugin from the [version catalog](gradle/libs.versions.toml). Java source compatibility remains at 11. Keep the built-in Kotlin defaults enabled. KSP generates the Room implementation. Commit the exported database schemas under `app/schemas` alongside each migration.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
```

Run the first command online to populate missing dependencies. To diagnose a suspected cache problem, point `GRADLE_USER_HOME` at a fresh directory outside the project for both commands. A successful offline build then confirms the required artifacts are available in that directory. Preserve the existing shared cache.

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. The JVM suite includes native-rendered Robolectric API 36 tests. Its first run needs the Android runtime from Maven Central in addition to Gradle's dependencies. The interaction tests use a dedicated test application and isolated files. On a disposable test device or emulator, run `./gradlew :app:connectedDebugAndroidTest` to exercise the shared interaction checks on Android. Reports are under `app/build/reports/`.

## Development conventions

- Keep domain rules in plain Kotlin. A screen ViewModel owns user choices and exposes immutable state. Compose renders that state and owns drawing, gestures and transition progress.
- Give every hand-written type and function KDoc, including private helpers, previews and tests. Explain the purpose, state ownership, boundary cases and mechanism in the same change as the code.
- Keep screenshots, sample schedules and test data out of production sources. Test motion with both normal and reduced system animation settings.
- Keep the local `myday-original` Git tag available for comparison. Inspect the original with `git show myday-original:app/build.gradle.kts`. Preserve uncommitted work when comparing milestones.

## Documentation

Run `./gradlew :app:testDebugUnitTest :app:dokkaGenerate` to check handwritten declarations and generate the [Dokka](https://kotlinlang.org/docs/dokka-gradle.html) handbook under `app/build/dokka/html/`. The [coverage test](app/src/test/java/com/nyoike/myday/KDocCoverageTest.kt) parses all Kotlin source sets, including unit and Android tests. It checks named functions, types and non-local properties, regardless of visibility. A deliberately undocumented private function verifies that omissions fail the check. Review the accuracy of the text, constructor parameter descriptions, local variable intent and callback behavior manually.

The [Day package guide](docs/day.md) explains state, time and gesture ownership and includes [renders of both themes and the editor](docs/day.md#verification).
