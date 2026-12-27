# Phase 0 — reproducible Android baseline

## Recovery points

- `myday-original` records the original launcher, build files, resources, review and unchanged gist. A local, verified bundle at `.myday-local/myday-original.bundle` contains that initial history. This copy lives on the same disk and cannot protect against device loss.
- `myday-phase-0` identifies the repaired starter. The starter deliberately displays “Hello Android!” to isolate build and launch behavior from the subsequent UI changes.
- The original reference file has SHA-256 `4d757978d366bf7a8ed63e3ded96e6635237ac773af8fa3dc0e6f4841442fcf9`. Keep it out of the compiled source sets.

## Changes

AGP 9.1.0 now handles Kotlin compilation with the Compose compiler plugin. Removed the legacy Kotlin Android plugin, built-in Kotlin opt-out, unused Hilt/KSP dependencies and the internal validation override. The starter and reference use no injection sites. Reintroduce a compatible processor alongside Room in the storage phase.

The Gradle 9.3.1 wrapper JAR now matches published SHA-256 `b3a875ddc1f044746e1b1a55f645584505f4a10438c1afea9f15e92a7c42ec13`. The wrapper checked the newly downloaded distribution against the existing pinned hash. No shared cache files were deleted. Android Studio ran its own normal sync.

The command-line build used a separate Gradle home. A read-only comparison of the resulting JAR and AAR files found 211 byte-identical matches in the shared cache and 17 missing artifacts at the time of comparison. This check covers that build's artifacts only. Project-level dependency verification metadata was absent. Review and pin trusted checksums as the final dependency set stabilizes.

## Verification

| Check | Result |
| --- | --- |
| Android Studio import | Project import completed successfully after removing the conflicting plugins. |
| Gradle Tooling API | AGP returned `:app`, namespace `com.nyoike.myday`, debug and release variants, and an empty sync-issues list. |
| Fresh build | Generated both debug and instrumentation APKs. The manifest identifies `com.nyoike.myday.MainActivity` as launcher and the class is present in DEX. |
| Offline rerun | Debug assembly, unit tests, lint and test APK assembly passed using the isolated home. |
| Geometry unit tests | Three passed, including every whole second over 24 hours, rollover and fractional hand positions. |
| Android lint | Zero errors. Eight upgrade advisories for target SDK and pinned toolchain or library versions. No suppressions were added. |
| Cold launch | Installed both APKs on an isolated API 36 emulator. A forced cold start of `com.nyoike.myday/.MainActivity` returned `Status: ok`. A screenshot confirmed the greeting on screen. |
| Instrumentation | The initial emulator timed out during instrumented process startup, before the starter assertions ran. Android also reported startup timeouts for system services. The launch result above comes from the separate manual cold start. |

See the [build guide](../README.md) for repeatable commands. Keep the SDK and toolchain upgrade review separate from this baseline.
