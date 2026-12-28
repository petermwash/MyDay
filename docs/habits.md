# Habits in My Day

Tap **Habits** beside the clock or in Calendar. Both destinations share one selected date. **Today** resumes following the device date. For a quick check-in, tap the dial and scroll to **Daily habits** or open Calendar.

[Clock shortcut](screenshots/phase-4/habit-dial.png) · [Check-ins on Day](screenshots/phase-4/habit-day.png) · [Light theme](screenshots/phase-4/habits-light.png) · [Dark theme](screenshots/phase-4/habits-dark.png)

## Choose a goal

Tap **+ Habit**, give it a name, choose the weekdays and review the start date. An optional end date includes that day. Whole numbers up to 999,999 are supported. Choose a smaller unit when more precision is useful, for example minutes for a walk.

| Goal | What to enter | How to check in |
| --- | --- | --- |
| Build a routine | Target 1 for a simple daily action | Tap **Done**. |
| Build toward a minimum | Target 20, unit minutes | Tap **+1**, enter the total under **Adjust**, or use **Goal met** to record 20. |
| Break a habit | Limit 0 for sugary drinks | Tap **Stayed within limit** to confirm a zero day. **Log +1** records an occurrence, including after confirmation. |
| Reduce a habit | Limit 2, unit cups | Record occurrences. Confirm at or below two. Three counts as missed. |

[New habit editor](screenshots/phase-4/habit-editor.png) · [Narrow phone at 200% text](screenshots/phase-4/habit-large.png)

### Corrections and schedule changes

Tap a habit name for [history](screenshots/phase-4/habit-history.png). Pick a date in the grid or tap the date above the card to jump. Use **Adjust** to replace the total, clear a check-in or excuse that day. Removing an excuse restores any prior count and confirmation. After changing a limit total, confirm again if it is still within the limit. Check-ins are unavailable on future dates and outside the schedule.

Use **Edit habit** to change the latest definition. New habits can start in the past. Revisions start on or after today, the latest scheduled change and the day after the newest observation. When today's result is already logged the earliest change is tomorrow. Review the effective date before saving. Future revisions take effect on that date. A same-day change replaces only an unlogged version. The editor displays the latest definition even when opened from a past month.

Select **Paused** to suspend due days or **Archived** to move the habit to the collapsed archive. Select **Active** to resume or restore it. Open **Archived** from the list to find those histories. No records are deleted when a schedule stops.

## What counts

- A build goal succeeds at or above the minimum. A lower reported total is in progress today and missed after midnight.
- A limit requires explicit confirmation. A silent day is unknown. A reported total within the limit without confirmation stays open today and becomes unlogged after midnight. Going over the limit records a miss immediately.
- Current and best streaks always run through the device's current local date. A weekday-only habit can continue from Friday to Monday. Rest days, pauses, future dates and excuses neither add to nor break a run. A missed or unlogged past due day breaks it. An open today preserves the previous streak.
- Weekly consistency uses Monday through Sunday around the selected date. The numerator counts met days. The denominator includes met, missed and unlogged past due days plus today's confirmed success or reported excess. Open goals today and excluded dates are omitted. A week with no eligible days has no percentage. The unlogged count shows unresolved past days.
- Selecting an earlier date changes the editable observation and the week displayed. A correction recalculates both streaks from the recorded history.

## Architecture and storage

[MainActivity](../app/src/main/java/com/nyoike/myday/MainActivity.kt) sends local date changes to the Day and Habits controllers. [HabitsViewModel](../app/src/main/java/com/nyoike/myday/habits/HabitsViewModel.kt) combines the date with one Room observation. It keeps small editor fields, the adjustment and navigation in saved state. It derives streaks in the background. Choosing another date projects the existing history. Neither a clock tick nor an AM/PM flip reopens the query.

[Habit rules](../app/src/main/java/com/nyoike/myday/habits/model/Habit.kt) resolve the version in force on a civil date. [Progress calculations](../app/src/main/java/com/nyoike/myday/habits/model/HabitProgress.kt) walk sparse check-ins in date order. Between adjacent records they examine at most seven days per revision to detect a gap, including across long pauses. The current implementation reads the full habit histories when the habit tables change. Large multi-year histories still need device performance measurements.

[Room schema 4](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/4.json) adds three tables to the private planner file. The migration leaves existing plans intact.

| Table | Key | Stored data |
| --- | --- | --- |
| `habits` | `id` | Stable UUID allocated before saving |
| `habit_rules` | `habitId, firstDay` | Complete version, weekday mask, target, unit, direction, status and optional end |
| `habit_logs` | `habitId, day` | One replaceable total, explicit limit confirmation and excuse flag |

The [Room repository](../app/src/main/java/com/nyoike/myday/habits/data/RoomHabitRepository.kt) uses epoch days. The [DAO](../app/src/main/java/com/nyoike/myday/habits/data/HabitDao.kt) checks the expected rule and observation in the same transaction as a correction. Repeated submissions address the same key. A conflicting edit cannot overwrite a newer value. Both child tables reference the parent identity. Automatic backup and transfer are disabled. Clearing app data or uninstalling removes all local history.

The [tracker](../app/src/main/java/com/nyoike/myday/habits/HabitsScreen.kt) and Day use the same [check-in card](../app/src/main/java/com/nyoike/myday/habits/HabitCard.kt). The [editor](../app/src/main/java/com/nyoike/myday/habits/HabitEditor.kt) and adjustment form share the planner's four-stage sheet animation. The [previews](../app/src/debug/java/com/nyoike/myday/habits/HabitPreviews.kt) and sample observations live only in debug and test sources.

## Verification

- [Calendar and progress tests](../app/src/test/java/com/nyoike/myday/HabitProgressTest.kt) exercise year-end, leap day, modified targets, missing days, corrected results, zero limits and multi-year pauses.
- [ViewModel tests](../app/src/test/java/com/nyoike/myday/HabitsViewModelTest.kt) cover draft restoration, retry, midnight, double taps and future protection.
- [Database tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) migrate a populated file from version 1 through 4, close and reopen the pool, replay submissions and reject stale or ineligible changes.
- [Interaction checks](../app/src/androidTest/java/com/nyoike/myday/HabitInteractionTest.kt) use an isolated file in the production launcher. [Native rendering tests](../app/src/test/java/com/nyoike/myday/DayRenderingTest.kt) generate the linked captures using fixed dates.

### Phase 4 results

The offline suite passed all 75 host tests with zero skips. It includes four habit interaction tests, seven habit calculation and validation tests, four tracker ViewModel tests, eight file and privacy tests, twelve rendering checks and the handwritten KDoc coverage check. Both debug APKs passed archive and signature verification.

The fixed-time Day test without the new shortcut matches the Phase 1 light and dark references byte for byte. The planner editor and large-text retry captures match Phase 2. The screenshots above show the actual shortcut, due cards, history, editor and wrapped week header at double text size.

The shared Android tests ran under Robolectric API 36. No test device was attached. Physical force-stop and reboot, TalkBack, keyboard behavior, reduced-motion settings and device frame timing remain on the release checklist.

Lint reported zero errors and twelve version or target advisories. Dokka generated 520 HTML pages with no broken local file links. The existing unresolved AndroidX `Lifecycle.State` parameter on the inherited `MenuHost.addMenuProvider` method remains a documentation warning.
