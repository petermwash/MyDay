# My Day

My Day is an offline Android planner under development. The [implementation plan](MYDAY_PLAN.md) lists the milestones, original design decisions and verification criteria. The [clock and planner reference](docs/reference/planner-clock.gist.txt) is an unchanged source snapshot outside the app build.

## Try the Day screen

- Tap a weekday or swipe the clock left or right to change dates. Tap **Calendar**, swipe the date carousel, then use **Done** or Back. **Today** returns to local time.
- Tap the clock for the day's details. The agenda starts empty. Adding and storing activities is a later milestone.
- Tap **AM** or **PM** to flip the schedule. The dial and digital time always show device time. Use the sun or moon to change the palette.
- The Day ViewModel restores small selections after Android recreates the screen. Durable preferences and record storage are still pending.

The [Phase 0 record](docs/phase-0.md) describes the recovered build. The `myday-phase-0` tag keeps the original launcher available for comparison.

## Build on a development machine

Use JDK 21 to run the Gradle daemon, the Android SDK with platform 36.1 and Build Tools 36.0.0, and an Android 8.0 (API 26) or newer test device. Open the directory containing `settings.gradle.kts` in Android Studio. Let Studio create the machine-specific `local.properties`.

The project uses the Gradle 9.3.1 wrapper, Android Gradle Plugin 9.1.0 with built-in Kotlin, and the matching Compose compiler plugin from the [version catalog](gradle/libs.versions.toml). Java source compatibility remains at 11. Keep the built-in Kotlin defaults enabled.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Run the first command online to populate missing dependencies. To diagnose a suspected cache problem, point `GRADLE_USER_HOME` at a fresh directory outside the project for both commands. A successful offline build then confirms the required artifacts are available in that directory. Preserve the existing shared cache.

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. With only the intended test emulator connected, run `./gradlew :app:connectedDebugAndroidTest`. Reports are under `app/build/reports/`.

## Development conventions

- Keep domain rules in plain Kotlin. A screen ViewModel owns user choices and exposes immutable state. Compose renders that state and owns drawing, gestures and transition progress.
- Give every hand-written type and function KDoc, including private helpers, previews and tests. Explain the purpose, state ownership, boundary cases and mechanism in the same change as the code.
- Keep screenshots, sample schedules and test data out of production sources. Test motion with both normal and reduced system animation settings.
- Keep the local `myday-original` Git tag available for comparison. Inspect the original with `git show myday-original:app/build.gradle.kts`. Preserve uncommitted work when comparing milestones.

## Documentation

Run `./gradlew :app:testDebugUnitTest :app:dokkaGenerate` to check handwritten declarations and generate the [Dokka](https://kotlinlang.org/docs/dokka-gradle.html) handbook under `app/build/dokka/html/`. The [coverage test](app/src/test/java/com/nyoike/myday/KDocCoverageTest.kt) parses all Kotlin source sets, including unit and Android tests. It checks named functions, types and non-local properties, regardless of visibility. A deliberately undocumented private function verifies that omissions fail the check. Review the accuracy of the text, constructor parameter descriptions, local variable intent and callback behavior manually.

The [Day package guide](docs/day.md) explains state, time and gesture ownership.
