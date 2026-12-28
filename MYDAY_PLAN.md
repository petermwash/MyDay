# My Day • Code review and implementation plan

**Status — [Phase 0 verified](docs/phase-0.md), [Phase 1 restored](docs/day.md#verification), [Phase 2 persisted](docs/persistence.md#verification), [Phase 3 implemented](docs/day.md#phase-3-results), [Phase 4 habits](docs/habits.md), [Phase 5 ledger](docs/business.md), [Phase 6 monthly reports](docs/months.md) and [Phase 7 release review](docs/release.md).** The [Day screen](app/src/main/java/com/nyoike/myday/day/DayScreen.kt) and [ViewModel](app/src/main/java/com/nyoike/myday/day/DayViewModel.kt) adapt the [recovered planner and clock gist](docs/reference/planner-clock.gist.txt). The [Phase 6 verification record](docs/months.md#verification) covers the 111 passing host tests and 20 passing phone checks, including upgrade and recovery. The [release record](docs/release.md#verification) tracks device coverage, performance and accessibility.

**Current scope** — The [Day guide](docs/day.md) describes the Room-backed planner, editor and rendering checks. The [editor](app/src/main/java/com/nyoike/myday/day/PlannerEditor.kt) accepts activities and tasks for any selected day. The [schedule](app/src/main/java/com/nyoike/myday/day/model/Planner.kt) supplies the clock, details and calendar. Sample entries exist only in debug previews and tests. The [KDoc test](app/src/test/java/com/nyoike/myday/KDocCoverageTest.kt) includes production, preview and test Kotlin.

**Phase 2 storage** — The [Room repository](app/src/main/java/com/nyoike/myday/day/data/RoomPlannerRepository.kt) owns tasks, activities and completion. A fresh installation starts empty. The [database](app/src/main/java/com/nyoike/myday/day/data/PlannerDatabase.kt) includes an indexed local-date window and a preserving upgrade. Private data is excluded from Android backup and transfer. The schema now also preserves offset choices for repeated minutes.

**Phase 3 Day actions** — The [agenda menu](app/src/main/java/com/nyoike/myday/day/PlanActions.kt) supports rescheduling, copying and confirmed deletion. [Conditional transactions](app/src/main/java/com/nyoike/myday/day/model/PlannerRepository.kt) protect newer changes during an edit or undo. The [Day guide](docs/day.md#card-actions-and-recovery) explains recovery and time-zone behavior.

**Phase 4 Habits** — [HabitsViewModel](app/src/main/java/com/nyoike/myday/habits/HabitsViewModel.kt) shares scheduled check-ins with Day. The [tracker guide](docs/habits.md) covers goal types, effective dates, corrections, history and streak calculations.

**Phase 5 Business** — [BusinessViewModel](app/src/main/java/com/nyoike/myday/business/BusinessViewModel.kt) coordinates service income, dated expenses, debts, receipts, refunds and encrypted backup. [Daily calculations](app/src/main/java/com/nyoike/myday/business/model/DailyReport.kt) distinguish the earned result from cash movement.

**Phase 6 Monthly reports** — The [monthly guide](docs/months.md) explains performance comparisons, cost allocation, review, encrypted backup and optional cleanup. The [monthly model](app/src/main/java/com/nyoike/myday/business/model/MonthReport.kt) shares the daily ledger. Its screen uses the existing Business ViewModel and its independently selected business date.

**First end-to-end milestone** — Choose tomorrow on the calendar, add a timed activity, see its matching arc and card, close the app and find the same activity offline after reopening. The three clock hands appear on the live half-day only. A fresh install starts empty.

[Gist findings](#recovered-planner-and-clock) · [Build recovery](#2-build-recovery) · [Day](#day) · [Clock and motion](#clock-theme-and-motion) · [Habits](#habits) · [Business](#business) · [MVVM](#4-mvvm-architecture) · [KDoc](#5-kdoc-requirements) · [Milestones](#6-implementation-sequence-and-release-checks)

## 1. Original project before Phase 0

| Evidence | Finding | Impact |
| --- | --- | --- |
| [Launcher](app/src/main/AndroidManifest.xml) and [MainActivity](app/src/main/java/com/nyoike/myday/MainActivity.kt) | The launcher opens “Hello Android!”. Production Kotlin consists of this file and three theme files. | Replace the greeting with the app shell after build recovery. The gist supplies the Day prototype. Habits, Business and persistence need new implementations. |
| [Theme](app/src/main/java/com/nyoike/myday/ui/theme/Theme.kt), [colors](app/src/main/java/com/nyoike/myday/ui/theme/Color.kt) and [launch theme](app/src/main/res/values/themes.xml) | The starter enables dynamic color and has purple, grey and pink fallbacks. The launch window uses a light theme. | Give the gist palette priority in both modes. Match the launch background and system bars to prevent a flash on dark launches. |
| [Build scripts](app/build.gradle.kts) and [versions](gradle/libs.versions.toml) | One module, Kotlin, Compose, minimum API 26, target 36, compile 36.1. Hilt and KSP are configured, including an internal validation override. There are no injection sites. | Resolve the plugin conflict and verify the gist's missing dependencies before integrating UI. |
| [Backup rules](app/src/main/res/xml/backup_rules.xml) and [extraction rules](app/src/main/res/xml/data_extraction_rules.xml) | Backup is enabled and the template rules have no active exclusions. | Set an explicit policy before saving private records. Android can include app databases in [Auto Backup](https://developer.android.com/identity/data/autobackup). |
| [Unit test](app/src/test/java/com/nyoike/myday/ClockAnglesTest.kt) and [device test](app/src/androidTest/java/com/nyoike/myday/LauncherTest.kt) | Original tests covered addition and the app package name. | Phase 0 replaces them with clock geometry, launcher and recreation tests. |

### Recovered planner and clock

The supplied gist is preserved verbatim as a text reference outside the build. The original folder lacked Git history. The local tag `myday-original` and a verified Git bundle now preserve it. The review below is based on reading the gist. The prototype has not been compiled or profiled on a device.

The gist already has an add flow. Tapping the clock opens a split dashboard, **+** opens `EventForgeModal`, and saving adds an event to the clock's in-memory list. The calendar builds its own agenda from a separate demo generator. This is why a new activity can appear on the clock and disappear from the calendar.

| Gist evidence | Effect | Change to make |
| --- | --- | --- |
| [Event model and generator, lines 112–188](docs/reference/planner-clock.gist.txt#L112), [screen state, 201–217](docs/reference/planner-clock.gist.txt#L201) and [save, 964–974](docs/reference/planner-clock.gist.txt#L964) | Events have times, a category and notes but no date, stable ID or completion. Today gets six samples and other dates get one to four. Recreation discards additions. The calendar's empty state is unreachable with these samples. | Move the generator into previews and tests. Give each real item an ID, date and completion state. All surfaces observe the same records. |
| [Dock, 1571–1579](docs/reference/planner-clock.gist.txt#L1571) and [calendar, 1635–1662](docs/reference/planner-clock.gist.txt#L1635) | The dock opens as a single button. The calendar only covers 30 days back through 29 ahead. It returns a close action without the selected date. | Make each day selectable, add a full date picker and Today shortcut, and keep selection when the calendar closes. |
| [Filtering, 389–392](docs/reference/planner-clock.gist.txt#L389) and [arcs, 531–579](docs/reference/planner-clock.gist.txt#L531) | The filter keys on list size and start hour. A same-size edit can be stale. A noon crossing loses its PM segment and an overnight interval produces a negative sweep. | Derive segments from the latest records and visible interval. Use IDs for cards, selection and highlights. Keep one underlying item across segments. |
| [Hand and label, 843–881](docs/reference/planner-clock.gist.txt#L843) and [visibility, 282–287](docs/reference/planner-clock.gist.txt#L282) | The only hand ends at `mainRadius + 10 × scale`. The text centre sits at `mainRadius + 60 × scale`. Both are explicitly outside the dial. Selecting the opposite half-day hides the entire indicator. | Use three independently styled hands constrained to the inner dial. Keep real time separate from the browsed schedule. |
| [Editor, 1190–1224](docs/reference/planner-clock.gist.txt#L1190), [drag area, 1393–1423](docs/reference/planner-clock.gist.txt#L1393) and [submit, 1457–1469](docs/reference/planner-clock.gist.txt#L1457) | A 90-minute block is fixed inside 08:00–20:00. The drag target is inside a clipped 4 dp parent. Saving waits 350 ms for dismissal and can be cancelled if the editor leaves composition. | Keep the time ribbon, enlarge its hit area and offer direct time input. Save first, animate on success and preserve the draft on failure. |
| [Ambient dashboard, 1002–1101](docs/reference/planner-clock.gist.txt#L1002) and [panel, 1514–1536](docs/reference/planner-clock.gist.txt#L1514) | The date and “Today’s Flow” always refer to today. Sunrise, sunset and “CHALCIS, GR” are constants. | Keep the large gradient date. Use the selected day, upcoming activity and completion counts. Remove fictitious context without requesting location access. |
| [Calendar animation, 1787–1825](docs/reference/planner-clock.gist.txt#L1787) | `AnimatedContent` ignores its page argument. Both incoming and outgoing lists can show the latest page's records. | Render each date's immutable agenda from its [transition argument](https://developer.android.com/develop/ui/compose/animation/composables-modifiers). Verify rapid forward and reverse swipes with distinct agendas. |
| [UI state, 201–261](docs/reference/planner-clock.gist.txt#L201) and [controls, 884–961](docs/reference/planner-clock.gist.txt#L884) | Multiple flags coordinate layers. The chosen half-day depends on a spring angle, and fading a control leaves its click handler attached. There is no explicit Back handling. | Model the active surface and half-day explicitly. Disable hidden controls and remove them from accessibility focus. Test interrupted transitions, Back and touch interception on a device. |

**Integration gaps** — The snippet has no package or activity entry point. Its [imports](docs/reference/planner-clock.gist.txt#L45) include rounded icons and a project-specific `com.zengrip.countdown.toPx` absent from MyDay. Put components under the existing namespace, provide local vector assets or the required icon dependency, and convert sizes in a Compose density scope, especially at [line 1754](docs/reference/planner-clock.gist.txt#L1754). Replace the direct `Activity` cast in [lines 219–225](docs/reference/planner-clock.gist.txt#L219) with system bar handling in the app shell. Verify compile and lint before porting further interactions.

## 2. Build recovery

Before recovery, Android Studio and Gradle logs showed repeated sync failures while applying `org.jetbrains.kotlin.android` 2.2.21. The plugin tries to cast the new Android application extension to `BaseExtension`. At `myday-original`, `gradle.properties` disabled built-in Kotlin and the app plugin block applied the older plugin while the new DSL was enabled. This explains the observed failure before app compilation.

**Offline diagnosis** — I ran `:app:assembleDebug` in temporary copies with a separate Gradle home, the locally available distribution and read-only access to the dependency cache. The shared cache was left intact.

| Configuration | Result |
| --- | --- |
| Unchanged project | Reproduced the same Kotlin Android plugin class cast as Android Studio. |
| Built-in Kotlin with current Hilt and KSP | Passed the original failure. KSP 2.2.21-2.0.5 explicitly rejected built-in Kotlin. |
| Original setup plus `-Pandroid.newDsl=false` | Passed configuration with deprecation warnings. Offline dependency resolution stopped at missing `hilt-android:2.59.2`. |
| Built-in Kotlin with unused Hilt and KSP removed | Reached `:app:compileDebugKotlin`. The local cache lacked `kotlin-build-tools-impl:2.2.21`. |

The earlier tests demonstrate two plugin conflicts and incomplete offline dependencies. There is no evidence here of cache tampering. None of these builds produced a new APK. The recovery build uses a fresh, isolated Gradle home.

**Repair sequence**

1. Keep AGP 9.1.0, Gradle 9.3.1, the existing JDK 21 daemon and installed SDK 36.1 for the first repair. The [AGP compatibility table](https://developer.android.com/build/releases/agp-9-1-0-release-notes) supports this Gradle version. The Java 11 compile target is separate from the JDK running Gradle.
2. Follow [Android's built-in Kotlin migration](https://developer.android.com/build/migrate-to-built-in-kotlin). Remove the Kotlin Android alias from the root and app plugin blocks and catalog, remove `android.builtInKotlin=false`, and retain the Compose compiler plugin. Remove unused Hilt and KSP wiring and the internal validation override for the initial build. Start with constructor injection and a small app container. Introduce compatible KSP for Room and verify schema generation and migration tests. Treat the legacy DSL opt-out as temporary.
3. Resolve any missing dependencies from the declared repositories in an isolated Gradle home. Verify the wrapper, review dependency verification metadata and pin versions. If a specific file fails integrity checks, quarantine and fetch that artifact again. Preserve the shared cache.
4. Require successful IDE sync, `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`, a repeat offline build with warmed dependencies, and a cold launch on a test device. Check the correct activity is packaged. Capture a version-controlled baseline before feature work.

The configured distribution hash matches Gradle 9.3.1. The original wrapper JAR matched the published Gradle 9.1.0 wrapper. Phase 0 regenerated the JAR and scripts using Gradle 9.3.1. These checks cover the [published wrapper and distribution checksums](https://gradle.org/release-checksums/), leaving the rest of the cache unaudited.

## 3. How the app should work

Keep three destinations — **Day**, **Habits** and **Business**. Open on Day. Put the relevant add action within thumb reach on each screen. Keep money private on the planner screen. Use a shared selected date for Day and Habits, and a clearly visible business date that defaults to today. Browsing next week's schedule should never silently backdate or future-date a sale.

### Day

1. **Choose a day.** Keep the week dock and raised calendar carousel. Tap a date, swipe the week, or jump to a month and year. Distinguish the selected date from today with a highlight and a separate marker. The dock, dashboard, cards, activity rings and editor share this selection. Show the full date, **Today** and **Add** even on an empty day.
2. **Add an item.** Open the recovered editor from the clock, dashboard or calendar. Preselect the displayed date and allow a change inside the form. A task requires a title and date, with an optional due time. A timed activity also requires start and end, with an explicit next-day option. Both allow notes. Keep Focus, Collaboration and Rest as categories for the three activity tracks.
3. **Choose times.** Retain the drag ribbon with 15-minute snapping, plus independently editable start and end times across all 24 hours with minute precision. Provide an accessible picker, a duration preview and inline validation. Warn on overlaps and allow intentional overlaps. Scroll the editor clear of the keyboard.
4. **Save and review.** On success show the saved date, switch to the relevant half-day for a timed activity and highlight the matching item. Show untimed tasks in an anytime list and due times as reminders in the agenda. Never invent a duration to draw a task arc. Allow done, undo, edit, move, duplicate and delete with recovery. Offer explicit rescheduling of unfinished items.
5. **Follow time deliberately.** Store date-only values as calendar dates. Preserve the intended local date, time and zone of timed activities. Flag nonexistent local times and disambiguate repeated times. Automatically follow noon and midnight when viewing Now. A deliberate selection stays fixed until the user returns to Today. Recheck date and time on resume, time change and zone change.

**One activity, multiple views** — Intersect each interval with the selected date and half-day, including its start and excluding its end. An 11:45–12:15 meeting produces two 15-minute segments, each sweeping 7.5° on its own half of the dial. A 23:30–00:30 shift appears on two dates with one ID and one completion state. An activity ending exactly at noon produces no PM segment. Show overlapping activities in separate lanes when possible, with all titles available in the list.

**Acceptance** — Choose a day 90 days ahead, create a task and activity, then restart offline. Edit the activity's time without changing list size. Verify the old arc disappears. Move the task to another day and undo. Try identical titles and times, a midnight crossing and a failed save. The correct item stays selected, no duplicate is inserted, and unsaved edits remain available after a failed write.

### Clock, theme and motion

#### What to preserve

| Interaction | Gist reference | Treatment |
| --- | --- | --- |
| Light and dark themes | [Palette and reveal, 289–431](docs/reference/planner-clock.gist.txt#L289), [sun and moon, 1983–2046](docs/reference/planner-clock.gist.txt#L1983) | Keep warm ivory `#F4EFE6` and near-black `#0F0F11`, blue–violet–red and cyan–violet–pink gradients, the morphing icon and 800 ms circular reveal. Anchor the reveal to the measured toggle position. Persist the theme preference. |
| Clock and activity tracks | [Clock layers, 394–645](docs/reference/planner-clock.gist.txt#L394) and [foreground, 687–841](docs/reference/planner-clock.gist.txt#L687) | Keep horizontal movement, the gradient dial, concentric Focus, Collaboration and Rest arcs, curved titles and dashed guides. Keep 48 quarter-hour divisions on the schedule and use 60 minute marks on the analog dial. |
| AM/PM change | [Pull and flip, 896–930](docs/reference/planner-clock.gist.txt#L896) | Start from the 400 ms pull, 150 ms rotation delay, 180° spring flip and spring return. Switch the visible schedule at the midpoint. Keep one logical destination even if animation is interrupted. |
| Details and selection | [Transitions, 240–287](docs/reference/planner-clock.gist.txt#L240), [dashboard and panel, 648–685](docs/reference/planner-clock.gist.txt#L648) | Retain the spring that shrinks the clock, slide-in split view, dimming and 500 ms selected arc. Retain the outgoing arc until its fade finishes. Stack content on narrow layouts. |
| Calendar and agenda | [Calendar layers, 935–962](docs/reference/planner-clock.gist.txt#L935), [date carousel, 1712–1829](docs/reference/planner-clock.gist.txt#L1712) | Preserve the 650 ms vertical transition, tilted dates, centre selection, directional slide and 300 ms fade. Keep the week dock clear of navigation and system insets. |
| Editor | [Entrance and exit, 1160–1197](docs/reference/planner-clock.gist.txt#L1160), [pills and ribbon, 1310–1446](docs/reference/planner-clock.gist.txt#L1310) | Retain four staggered groups, a 60 ms lead-in, 40 ms spacing, reverse exit, category glow and expanding pills. Use the same selection and confirmation motion for habit check-ins and business entries. |

#### How to fix the dial

- **Geometry.** The gist repeats the centre calculation across layers and parks it 60 raw pixels from either edge with a radius of 54% of screen width. Shortening the hand alone can still leave it off-screen. Compute the centre, scale, face, tracks and hit areas once from measured bounds and density. Keep the full inner dial visible at rest and constrain the original sideways travel to available space. Adapt ring widths before shrinking text. Measure curved titles against the available arc and fall back to the full agenda title when space runs out.
- **Hands.** Use a broad tapered hour hand, slender minute hand and fine accent seconds hand with a short counterweight and shared central cap. Start at 52%, 74% and 84% of the usable inner radius. Reserve clearance for strokes, numerals, shadows and tips. Keep an optional upright time label at the hour tip only. Test all four padded corners against the safe radius. Move the time to a fixed readout when hands overlap the label or space runs out.
- **Time.** Derive fractional hour, minute and second angles from one wall-clock sample. Show the hands only when the visible half-day matches the device clock. Keep the separate device time available during a flip. Label it “Now” separately from the selected schedule. Only show a current-activity highlight when viewing the actual date and half-day. Respect the device's 12/24-hour preference for text.
- **Rendering.** Separate the hands from static ticks, measured glyphs, brushes and schedule geometry. Recalculate cached elements when data, layout, font scale or theme changes. Align ticks to wall time, suspend when obscured or backgrounded and resync on return. Verify redraws and frame timing on a device. The gist measures individual letters inside draw loops, so smooth performance still needs measurement.

#### Contrast and accessibility

These are estimated contrast ratios from the gist's sRGB values after compositing alpha over solid backgrounds. Rendered gradients, dimmed states and transitions still need device checks. Target at least [4.5 to 1 for normal text and 3 to 1 for large text](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html), 3 to 1 for essential graphics and [48 dp touch targets](https://developer.android.com/guide/topics/ui/accessibility/apps).

| Element | Light / dark | Proposed correction |
| --- | --- | --- |
| Editor placeholders at 20% opacity | 1.51 / 1.88 | Keep permanent field labels. At 65% opacity the same placeholder colors give approximately 5.24 / 8.09. |
| White text on Collaboration | 3.09 / 2.06 | Use `#0F0F11` text on these fills for approximately 6.19 / 9.29. |
| White text on Rest | 3.32 / 2.26 | Use the same dark text for approximately 5.76 / 8.48. Keep white on the darker Focus fills. |
| Hour-tip time on the base face | 3.16 / 13.59 | Keep the accent hand. Give the time text a separate high-contrast surface or foreground. |

Use shared color roles, with text or icons alongside categories, habit outcomes and profit/loss. Provide one accessible time description without repeated second announcements. Give the canvas an equivalent list, label the theme and half-day controls, expose selection and provide alternatives to swiping or dragging. Respect reduced motion by skipping flips and stagger delays.

**Acceptance** — Test noon, six, 03:15, midnight rollover and every hand orientation at rest and in details. Check label bounds, long titles, very short arcs and overlapping events. Record the flip, theme reveal, editor and calendar in both themes, on narrow screens and at 200% text. Verify TalkBack, reduced motion and that a clock tick never reloads the agenda.

### Habits

- **Build** supports completion or a target count, such as walking for 20 minutes on weekdays. **Reduce or stop** supports a maximum, including zero, such as avoiding sugary drinks. Use a positive prompt like “Stayed within my limit” and a separate action to log an occurrence.
- Define start date, scheduled weekdays, target, unit and optional end or pause. Show due habits on Day and detailed history in Habits. Both screens edit the same record.
- Distinguish unlogged, in progress, met, missed and excused days. An empty log never counts as successfully avoiding a habit. Allow corrections, pause and archive. Schedule or target changes apply from an effective date so they preserve previous results.
- Show current and best streaks, weekly consistency, unlogged days and a monthly calendar. Count only scheduled days. Exclude paused, excused and future days. A missing past check-in interrupts a confirmed streak and remains visible as unknown. Keep today's open goal out of the completed-day rate until confirmed or the day ends.

**Acceptance** — A weekday streak crosses a weekend. A zero-limit habit needs confirmation. Recording a later occurrence revises the outcome. Correcting a past entry updates both screens and recalculates history without duplication.

### Business

**Confirmed choices** — Services only, KES, multiple independent businesses, rent paid in full on the first and allocated over every calendar day, and loan planning at an annual rate on the declining balance. The setup suggests Africa/Nairobi for the independent business clock. Each ledger uses a single confirmed currency and zone. Results are estimates from recorded entries. The cash date and expense coverage can differ.

The Business screen opens on **Today** with profit, loss or break-even, cash in and out, amounts owed to you and amounts you owe. Tap a total for its breakdown. Open **Month** for calendar reports and comparisons. Use **Debts** for outstanding balances and due dates. Keep past transactions searchable while retained.

| Entry | What the user records | Effect |
| --- | --- | --- |
| Sale or other earned income | Date, amount, category, amount received and optional customer | Recognize income once. Any unpaid portion becomes a receivable. |
| Expense | Purpose, category, date, amount and amount paid | Recognize operating costs, fees, interest or other expenses once. Unpaid amounts become payables. |
| Stock purchase and sale, if applicable | Purchase cost, quantities and units sold, or explicit cost of goods sold per sale | Track stock separately and match the cost of units sold to revenue. Carry unsold stock forward. Avoid charging the same purchase twice. |
| Borrowing, lending or settlement | Party, direction, principal, amount, due date and linked obligation | Track principal separately from interest. Support partial payments, prevent overpayment, and update the remaining balance. |
| Owner deposit or withdrawal | Date, amount and reason | Change cash and owner balance separately from operating performance. |
| Refund or correction | Link to the original entry where available, amount and reason | Reverse the appropriate income, cost, cash or debt effect exactly once. Retain a correction trail. |

Daily result = earned income after refunds − cost of goods sold − operating and other expenses, including applicable interest and fees. Cash movement = all cash received − all cash paid. Show “No entries” separately from a recorded break-even day. Use integer minor units, currency-specific decimal validation and explicit rounding. Prevent duplicate saves. Store one event with linked effects in one database transaction.

**Example to test** — Complete a service for 5,000 on the last day of a month. Collect 3,000 and pay 1,200 in costs. Show 3,800 profit, 1,800 net cash in and 2,000 still owed. Collecting 2,000 next month clears the debt and increases cash by 2,000 with zero additional income. Borrowing 10,000 increases cash and debt by 10,000 with zero additional profit.

The accounting distinctions follow the principles of [revenue recognition](https://www.ifrs.org/issued-standards/list-of-standards/ifrs-15-revenue-from-contracts-with-customers/), [inventory costs](https://www.ifrs.org/issued-standards/list-of-standards/ias-2-inventories/) and [cash flows](https://www.ifrs.org/issued-standards/list-of-standards/ias-7-statement-of-cash-flows/). This is a management view. Tax treatment, depreciation and formal reporting would need separate decisions.

### Month-end consolidation and retention

1. **Start the new month immediately.** Filter by business date. Generate the previous month's summary on first open after rollover and through a retryable background job. Process missed months in order. A missed job must never block new entries.
2. **Compute and verify.** Use a unique business and year-month key, a consistent database snapshot and a revision number. Save income, costs by category, profit/loss, margin when revenue is positive, cash movement, closing balances, debt totals, count of active days, profitable and loss days, best and worst active dates with amounts, and comparisons with the previous month. Show absolute changes where a percentage would mislead. Treat gaps as missing data. Compare an open month with the same elapsed period while detail is available, otherwise compare completed months only.
3. **Review and close.** Reconcile totals with daily sums and check opening balances plus movements against closing balances. Show overdue debts and any missing costs. Mark a report provisional until reviewed. Recompute for edits before close. Never add the same period twice. Preserve outstanding debts, their settlement references, opening balances and any unsold stock independently.
4. **Make cleanup optional.** Offer a user-controlled encrypted export with a tested restore path and a readable report. Keep itemized records by default until the user chooses a retention period and confirms that business recordkeeping needs are met. Explain that removing detail prevents drill-down, receipts lookup and exact historical recalculation. A summary alone cannot restore deleted transactions.
5. **Prune safely when enabled.** Only remove eligible closed-period finance detail after verifying the summary revision and backup. Keep monthly reports, essential outstanding records, adjustment history and a cleanup receipt. Recheck the revision and commit deletion and status together. Never touch the open month, tasks or habits. On failure retain data and retry. Use dated, linked adjustments for closed periods, or restore a backup to revise detailed history. Distinguish corrections from current trading.

**Acceptance** — Simulate December to January, leap day, months without opening the app, device time-zone changes, partial debt settlement, duplicate jobs, failure during export, a crash during cleanup and a late refund. The report stays reproducible from retained totals, balances carry forward once, and a failed check preserves all detail.

## 4. MVVM architecture

Use **Model–View–ViewModel** throughout the app. Keep a single Android module and group code by feature. Split the gist's [`ClockScreen`, lines 195–976](docs/reference/planner-clock.gist.txt#L195) into small components with explicit inputs. Follow [Android's architecture recommendations](https://developer.android.com/topic/architecture/recommendations) for observable state and one-way data flow.

| Layer | Proposed components | Responsibilities |
| --- | --- | --- |
| Model | `PlannerRepository`, `HabitRepository`, `BusinessRepository`, Room DAOs, DataStore, Kotlin models and calculation functions | Own persisted data, validation, date slicing, streaks, balances and reports. Inject a controllable clock and zone. WorkManager shares the foreground consolidation logic. Only the user can close a month. |
| ViewModel | `DayViewModel`, `PlannerEditorViewModel`, `HabitsViewModel`, `BusinessViewModel` with monthly projections on the same business snapshot | Accept user actions, combine repository streams, validate commands, coordinate saves and expose immutable `StateFlow<UiState>` including loading, empty, content, saving and error states as applicable. Keep Android views, drawing objects and animation controllers out of these classes. |
| View | `MainActivity`, app navigation, Compose routes, `ClockFace`, `ScheduleTracks`, `AgendaPanel`, `WeekDock`, `CalendarView` and `PlannerEditor` | Collect state with lifecycle awareness, render it and send actions upward. Own focus, gestures, scroll, animation progress, drawing caches and accessibility. Previews receive plain state and callbacks. |

### Ownership and lifecycle

- **Date and surfaces.** A navigation-scoped date state shared by Day and Habits holds the selected date and whether it follows today. Business owns an independent date. Day owns the half-day, selected item ID and active surface. Back closes the editor first, then returns from calendar or details to the clock. Ask before discarding a changed draft.
- **Restoration.** Keep small navigation values and editor draft fields in `SavedStateHandle` for system recreation. Restore records by ID from Room. Save theme and user preferences in DataStore. Committed data must survive force-stop and restart. Recreate transient animations from the restored destination.
- **Time.** Use one injectable source for real time. Only the visible hand layer needs seconds. Update the selected day, half-day or next-activity summary on relevant boundaries. The database and agenda do not depend on a per-second stream.
- **Storage.** Index timed items for interval queries and tasks by date. Store versioned habit schedules with one daily result per habit and date. Link entries, obligations and settlements by stable IDs. Enforce unique monthly summaries and referential integrity. Test upgrades with populated databases. Avoid destructive migration fallbacks and sensitive logs. Exclude private data from automatic backup and transfer. Validate export format, schema, currency and totals before restoring.

**Example save path** — The editor receives the selected date and optional item ID. Save submits one command with a stable ID. The ViewModel prevents repeated taps, validates the draft and asks the repository to commit it. Room emits the updated schedule to the clock, agenda and calendar. The editor closes on confirmed success. A failure keeps the draft and offers retry. Replaying the same command must not create another record.

## 5. KDoc requirements

**Every hand-written Kotlin declaration must explain what it represents, why it exists and how it works.** Apply this from the first implementation change to retained starter code, adapted gist code, new features, previews and tests. Cover every visibility level, including private, internal, local and overridden functions.

| Scope | Required documentation |
| --- | --- |
| Types and data | Document classes, interfaces, objects, sealed variants, enum entries, constructors, type aliases, properties and constants. Explain ownership, units, nullability, defaults, invariants and storage relationships. |
| Functions | Document member, top-level, local, extension, suspend, override and helper functions. Describe inputs, result, algorithm, side effects, boundary cases, errors and cancellation where relevant. |
| Compose and motion | Document every route, composable, preview, drawing helper and gesture handler. Explain state ownership, callback timing, coordinate system, units, accessibility, animation trigger and interruption behavior. Describe meaningful anonymous callbacks in their enclosing KDoc. |
| ViewModels, repositories and workers | Explain state transitions, flow lifetimes, concurrency, transaction boundaries, retries and failure recovery. Document each query, mapper, migration, schedule rule, streak rule and money calculation with concrete edge cases. |
| Tests and supporting files | Document every test class, test function, fixture and fake. Explain the scenario and regression prevented. Use native comments for XML, SQL and build configuration, plus short package guides for dependencies, schema and feature flows. |

Use [Kotlin's KDoc conventions](https://kotlinlang.org/docs/kotlin-doc.html). Start with a clear summary, then explain the mechanism and constraints. Use `@constructor`, `@property`, `@param`, `@receiver`, `@return`, `@throws`, `@sample` and links to related declarations where relevant. Add focused implementation comments for non-obvious individual steps. Avoid generic descriptions and unmeasured performance claims.

**Example of the expected depth** — A schedule projection helper's KDoc should explain why one stored event may produce two arcs, how it intersects the selected half-day, why the end boundary is exclusive, how minutes map to degrees, what an empty result means, and why both arcs keep one ID. Link the 11:45–12:15 test. A debt settlement function should explain how a partial payment changes cash and outstanding principal while preserving previously recorded income.

**Completion rule for every milestone** — Include KDoc in the same change as the code. Add automated checks for missing documentation across production and test sources, including private declarations. Verify the check with a deliberately undocumented private function in a test fixture. Generate API documentation with Dokka, check links and review coverage manually for declarations outside the automated checks. Require accurate explanations alongside passing tests before marking a feature complete.

## 6. Implementation sequence and release checks

Implementation is authorized. Work in small, reviewable changes. Apply the MVVM and KDoc rules at each step.

| Order | Deliverable | Ready when |
| --- | --- | --- |
| 0 | Preserve baseline and recover build | Starter launches, Gradle sync, unit tests, lint and repeat offline assembly pass. Shared cache is untouched by recovery. |
| 1 | MVVM shell, documentation checks and recovered design | [Completed with fixed-time previews and tests](docs/day.md#verification). Both themes, three hands, tracks, flip, details, dock, carousel and editor are available. No demo records populate the app. |
| 2 | First persistent planner workflow | [Implemented and verified on the host](docs/persistence.md#verification). Tomorrow’s plans survive a new Activity, repository and Room connection. The upgrade preserves populated records and the packaged rules exclude backup and transfer. |
| 3 | Complete Day | [Implemented with host checks](docs/day.md#phase-3-results). Delete, undo, copy, reschedule, time-zone validation, draft recovery and theme persistence are available. Physical accessibility and motion checks remain on the release checklist. |
| 4 | Habits | [Implemented with host checks](docs/habits.md#verification). Build and break goals share Day check-ins, dated revisions, corrections, streaks and weekly and monthly history. |
| 5 | Business ledger and daily report | [Verified on the host and phone](docs/business.md#verification). Service income, allocated costs, stock when enabled, refunds, loans, payments and balances reconcile. Encrypted backup and restore preserve original links. |
| 6 | Monthly reports, then optional cleanup | [Verified on the host and phone](docs/months.md#verification). Monthly reports reconcile against retained detail. Explicit review, a retention choice, a verified backup and confirmation protect cleanup. |
| 7 | [Businesses, rent, loans, clock and release review](docs/release.md) | [Implemented and tested](docs/release.md#verification). Room 7 keeps independent ledgers and scheduled costs. Coverage includes API 26 on the host, a physical Android 11 phone and an offline Android 16 emulator. The release record identifies outstanding field checks and signing. |

**Retention** — Keep all by default. Each cleanup request must specify a single reviewed month and protect the current month plus an optional 3, 6 or 12 complete months. A background job can consolidate but cannot close or remove entries.
