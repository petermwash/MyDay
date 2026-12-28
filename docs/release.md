# Phase 7 · Businesses, rent and loan payments

[Light theme](screenshots/phase-7/commitments.png) · [Dark theme](screenshots/phase-7/commitments-dark.png) · [200% text](screenshots/phase-7/commitments-large.png) · [PM schedule during the morning](screenshots/phase-7/opposite-pm.png)

## Start or switch a business

Open **Business**. Enter a name and check currency, stock tracking and time zone before you start. Tap the business name or **Switch ▾** to select another ledger, rename the current one or choose **Add business**. Each ledger has its own Daily, Month, Debts, History and Rent & loans pages. The device remembers your selection. The original Phase 6 ledger appears as **My business** after upgrading.

Back up each business separately. The name is a label. Encrypted files retain a permanent business ID, so renaming cannot merge businesses. To restore an additional business choose **Add business → Restore backup**. For an existing business select it first. The [monthly cleanup rules](months.md#optional-cleanup) apply separately to each ledger. Generated bills stay in the journal for payment links and to prevent duplicate charges. The [encrypted business format](../app/src/main/java/com/nyoike/myday/business/data/LedgerBackup.kt) reads the prior two versions. Version three carries the profile name and recurring instructions. **Save text report** includes the business name in plain text.

## Set up recurring costs

Open **Business → Rent & loans**. Choose this month or next. Starting this month includes the first day even when you configure it later. Check for a manual bill or opening debt you may have already entered. My Day cannot infer that two differently named records describe the same obligation.

**Add rent** takes a property name and monthly amount. Review the first day's cost before saving. Every month a single paid bill records the full cash outflow on the first. The expense is shared over every day. Any remainder goes one minor unit at a time to the earliest days. In leap February, KES 10,000.00 allocates KES 344.83 to each of the first 22 days and KES 344.82 to each of the last seven.

**Add loan** takes a lender or loan name, outstanding principal, annual interest percentage, term in months and regular payment including interest. The opening balance appears in Debts without recording any new loan proceeds. The forecast shows the final payment, which can differ from the regular amount. A payment must cover more than the initial interest. The first month and final month are whole calendar months.

The model uses the [monthly reducing-balance calculation](https://www.math.hawaii.edu/~hile/math100/consf.htm). Each month the opening principal is multiplied by the annual rate divided by 12. My Day rounds the interest half up once to the currency precision and spreads the interest bill over the month. The full payment target is divided separately into daily set-asides. These targets are for planning. They do not transfer money. Only confirmed payments move cash. Principal repayment reduces the balance. Interest is the cost included in profit.

| KES 10,000 loan at 12% annually, four months | Opening principal | Interest | Payment | Closing principal |
| --- | ---: | ---: | ---: | ---: |
| February | 10,000.00 | 100.00 | 3,000.00 | 7,100.00 |
| March | 7,100.00 | 71.00 | 3,000.00 | 4,171.00 |
| April | 4,171.00 | 41.71 | 3,000.00 | 1,212.71 |
| May | 1,212.71 | 12.13 | 1,224.84 | 0.00 |

- **Daily** shows the scheduled share by loan. **Month** shows the full-month targets alongside performance. **Rent & loans** follows the current business month. **Record payment** previews the remaining interest and principal before writing both in one transaction.
- For a partial payment use **Debts** and pay the relevant interest or principal balance. The current target deducts amounts already paid toward each part. Older unpaid interest remains a separate payable. The next interest bill uses actual outstanding principal. An early payoff stops future targets. The final target clears any residual principal plus that month's interest.
- The app estimates monthly interest without daily accrual, compounding unpaid interest, fees or penalties. Compare the terms with your lender's statement. A backdated payment that would change an already issued interest bill is rejected. Record payments promptly. The schedule ends at maturity and outstanding amounts remain in Debts.
- **Stop future charges** requires confirmation. It preserves prior bills, principal and payments. To change rent, stop its schedule and start the replacement next month. A scheduled item starting next month can be stopped before it posts. Stopping a loan schedule does not forgive the debt.

## Architecture and safeguards

[BusinessViewModel](../app/src/main/java/com/nyoike/myday/business/BusinessViewModel.kt) keeps setup, review, date, search, drafts, messages and navigation separate from the calculation model. [Room schema 7](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/7.json) adds a selected flag, display name and business-scoped instructions. The selector reads lightweight profiles. A different active ID resets transient UI, including restored drafts from any other profile.

[CostPlan](../app/src/main/java/com/nyoike/myday/business/model/CostPlan.kt) gives each generated charge a stable plan and month key. Foreground and periodic recovery both check the business clock, generate missing bills and consolidate prior reports in order. [BusinessDao](../app/src/main/java/com/nyoike/myday/business/data/BusinessDao.kt) validates the snapshot again under a write lock. One failed ledger can retry independently of successful writes in the others. The app needs no network account or server.

Each immutable ledger snapshot reuses a validated cancellation index and stable event order across report boundaries and daily reconciliation. Copies receive new indexes. The [clock](day.md#selection-and-time) skips the hands and second ticks on the opposite half-day. The original spring flip and theme reveal remain in use.

## Verification

### Build and regression checks

The offline build used the isolated Gradle home. All **126 host tests** passed with zero skips, including [KDoc coverage](../app/src/test/java/com/nyoike/myday/KDocCoverageTest.kt), ViewModel transitions and the [API 26 launch and Room check](../app/src/test/java/com/nyoike/myday/MinimumAndroidTest.kt) on Robolectric. The other rendering tests use API 36. The CPH2269 (Android 11, API 30) passed **42 of 42 checks** in a single run with [isolated test files](../app/src/androidTest/java/com/nyoike/myday/PlannerTestApplication.kt). These included six Business interactions, 19 database checks, three launcher checks, four habit scenarios and ten planner cases. They repeat shared cases on Android, so their results overlap the host count. The installed debug app then opened normally.

The [Room checks](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) migrate a populated version-six ledger, switch profiles, reject stale writes, catch up an inactive business, restart with the last selection and reject duplicate installment confirmation. [Business interactions](../app/src/androidTest/java/com/nyoike/myday/BusinessInteractionTest.kt) cover the editor and actual payment split. During earlier phone runs, keyboard movement and a popup appearing after an animation caused intermittent interaction failures. The tests now keep the keyboard clear during touch selection, check Task mode across Activity recreation, wait for the menu window and exercise accessible actions on the menu and the corrected payment.

Debug lint reported zero errors and 13 target, dependency or toolchain advisories. Release vital lint passed. All local file references resolved across 1,149 generated Dokka pages, including 612 Business pages. Dokka still reports an inherited AndroidX `Lifecycle.State` reference in `MenuHost.addMenuProvider`.

The debug and test APK signatures verified. The unsigned release APK and app bundle passed archive checks and exclude the test application and debug database schemas. The release APK passed 16 KiB native library alignment checks, targets API 36, requires API 26, disables Android backup and requests no Internet permission. Production signing and distribution remain separate.

To repeat the host checks after populating the cache, run the following from the project root.

```sh
./gradlew --offline :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest \
    :app:lintDebug :app:dokkaGenerate :app:assembleRelease :app:bundleRelease
```

### Offline use and accessibility

On a temporary Android 16 emulator (API 36) with airplane mode enabled and Wi-Fi off, the debug app flipped from PM to AM and back. A test ledger in KES survived landscape and portrait rotation, a force-stop and a cold launch in a new process. A System UI timeout dialog appeared during emulator startup. The checks ran after dismissing it.

One early emulator shutdown immediately after saving rent lost the sample schedule and reverted a system accessibility setting. The cause was not isolated. In a separate run, a copy of the release APK signed locally with the Android debug key retained the new schedule and daily share after both a force-stop and an Android reboot. The [writer synchronization setting](persistence.md#commit-durability) was strengthened after these checks.

For the final retest, the emulator ran a debug-signed copy of the rebuilt release APK with airplane mode on and Wi-Fi off. After adding a KES 3,100 monthly rent alongside the existing KES 10,000 rent, the emulator was terminated immediately after the save confirmation, without a separate sync command or snapshot. On a fresh boot the [December 28 daily costs](screenshots/phase-7/recovery-day.png) were KES 422.58 with zero daily cash outflow. The [month-to-date costs](screenshots/phase-7/recovery-month.png) were KES 11,832.26, which includes the two extra cents from the first two days. This single shutdown check cannot guarantee recovery from hardware failure.

With TalkBack bound and touch exploration enabled, keyboard focus reached both rent fields and [Review](screenshots/phase-7/talkback-rent.png). Pressing Enter moved accessibility focus to the [review heading](screenshots/phase-7/talkback-review.png). **Edit terms** preserved both values. Saving the synthetic KES 10,000 December rent showed KES 322.59 for day one and KES 322.58 for day 28. The emulator ran without audio. Spoken feedback still needs a listening pass.

[Rendering checks](../app/src/test/java/com/nyoike/myday/DayRenderingTest.kt) exercise a 320 dp screen at 200% font size, reachability of the installment action, at least 48 dp height for the main business controls and a minimum 4.5 to 1 contrast ratio for eight text and background pairs in both themes. The clock tests cover an interrupted flip, both opposite periods, noon and midnight. The separate **Now** value still follows the device.

### Performance and scope

The [five-year test](../app/src/test/java/com/nyoike/myday/CostPlanTest.kt) computes and reconciles 60 months from 5,400 service entries across 1,800 active days. Repeating the run with saved reports must produce zero pending reports. The final host run took 352 ms to compute the pending reports. This measures the calculation in memory. A large ledger still requires reading the selected journal from Room.

On the CPH2269, Android’s `gfxinfo` reported 511 janky frames out of 1,554 during automated Business tests (median 11 ms, 95th percentile 200 ms). A later cumulative sample across screens reported 1,493 of 3,929 (38%, median 12 ms, 95th percentile 250 ms). These debug figures include Activity launches, recreation and rapid automated input. They show missed frames and warrant a follow-up trace on physical hardware running a release build. They do not establish smooth animation in production.

The storage tests use [controlled delayed writes](../app/src/test/java/com/nyoike/myday/PlannerPersistenceTest.kt), competing payments, simulated transaction failure and encrypted temporary documents. The calendar tests use controlled dates and clocks. Real third-party file providers, a natural overnight rollover with background restrictions and physical API 26 hardware remain field checks. No personal entries were removed.
