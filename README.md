# My Day

My Day is an offline Android planner under development. The [implementation plan](MYDAY_PLAN.md) lists the milestones, original design decisions and verification criteria. The [clock and planner reference](docs/reference/planner-clock.gist.txt) is an unchanged source snapshot outside the app build.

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
