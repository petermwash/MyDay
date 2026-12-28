# Monthly business reports

Open **Business → Month**. Tap the arrows for adjacent months or tap the month name and choose a date in the desired month. **Current** resumes following the business clock. The planner's selected day stays independent. The first launch after rollover and a periodic background job both catch up completed months. You can keep posting while the reports update.

[Light theme](screenshots/phase-6/month-light.png) · [Dark theme](screenshots/phase-6/month-dark.png) · [Performance and costs](screenshots/phase-6/month-costs.png) · [200% text](screenshots/phase-6/month-large.png)

## Read a month

The first card shows estimated profit or loss after costs and refunds. **Profit margin** divides the signed result by positive net income and rounds the percentage to one decimal. No margin is shown for zero or negative revenue. Cash in, cash out and net movement are separate. The [daily guide](business.md#understand-the-result) describes when to record service income, bills and payments.

| Example in KES | Earned income | Costs | Profit | Net cash | Owed to me at month end |
| --- | ---: | ---: | ---: | ---: | ---: |
| December service of 5,000, client pays 3,000 and you spend 1,200 | 5,000 | 1,200 | 3,800 | 1,800 | 2,000 |
| January collection of the remaining 2,000 | 0 | 0 | 0 | 2,000 | 0 |

December has a 76.0% margin. January includes the receipt without earning the income again. Rent is recognized over the dates it covers. KES 100 spread from February 28 through March 1 in a leap year contributes 66.67 in February and 33.33 in March. Cash moves on the payment date.

- **Change against the prior month** uses exact currency differences. On the 10th, both sides use days 1–10. When one month is shorter the comparison stops at the shorter span. The headline still includes all elapsed days. Completed months use both complete periods. Missing activity or insufficient retained detail can prevent a comparison.
- **Performance** counts only days with a transaction or a shared cost. A day with only a debt payment counts as break-even. Empty days are unknown. Tied results use the earliest recorded day. The animated chart draws profits above the midpoint and losses below it. Gaps have no recorded activity. **View best day** and **View worst day** open Daily while detail is retained. Cleaned months keep the two extremes and hide the chart.
- **Cost breakdown** ranks operating categories. Credits reduce the relevant cost. The bars show magnitude relative to the largest category. The exact signed values are printed. Stock cost is shown separately when enabled. Check for missing rent, transport or other costs when no net expense is recorded.
- **Opening → closing** shows amounts due in each direction, overdue amounts and any applicable inventory and owner contributions. **View closing debts** opens the obligations at the end of the displayed period.
- **Save text report** writes a readable, unencrypted UTF-8 summary to the selected destination. It includes amounts and category names. Avoid entering private information in category names. The encrypted Business backup is required for recovery.

## Review and close

1. Select a completed month with recorded activity. Check the profit, cash movement, costs, debt balances and missing days. A new report is **Provisional**. A backdated entry can change it. **Refresh reports** retries a failed update.
2. Tap **Review and close** and confirm **Close month**. My Day compares the monthly components with the underlying days and verifies that opening balances plus movements match the closing balances. If another posting arrives, review the refreshed result and retry.
3. The close locks postings and expense coverage through that month's last date, including earlier months that could change opening balances. Closing keeps every transaction. Record later payments in **Debts** or issue a current refund from the retained original in **History**. Both apply on their own dates.
4. To correct the original period, reopen the latest closed month first. Continue in reverse order as needed. Restore any removed detail before reopening that month. Review and close again after the corrections.

## Optional cleanup

**Keep all** is the default. Nothing is deleted on rollover, by a worker or when you close a month. Each request is for a single closed month. No recurring deletion preference is saved.

1. Under **Optional cleanup**, choose **Current only** to protect the running month, or protect a further 3, 6 or 12 complete months. The screen shows the number of eligible entries in the selected month. Choose only after deciding what records you need to retain.
2. **Export encrypted backup** after closing. Use a new document, confirm a passphrase of at least 12 characters and wait for success. Keep the original file and passphrase separately. The backup covers Business only. The selected document provider controls where it stores or syncs the file. A later export after cleanup contains the retained history and cannot recreate missing detail.
3. Tap **Choose backup for cleanup** and select the saved file. Check the period and count. Confirm your recordkeeping needs are met, enter the passphrase and tap **Verify and remove**.
4. My Day reads and authenticates the file and compares its entire contents with the current business. It checks the report revision, eligibility, business date and current journal again before removal. A failed check keeps the original data. After any new entry or report change, export a fresh backup.
5. A successful transaction records the cleanup date, number removed and retention choice. The month remains readable. Daily figures and receipt lookup for removed entries need the original backup. History shows retained records only.

Only fully paid, independent service income and expenses wholly within the month qualify. The app keeps credit transactions, settlements, original entries with linked actions, corrections, refunds, loans, opening balances, owner movements, inventory and costs spanning months. This preserves links and future balances. Plans and habits are outside the cleanup queries.

Cleanup removes eligible rows from the live SQLite journal. It does not promise immediate shrinkage of the on-disk file or secure erasure. SQLite may [keep freed pages available](https://www.sqlite.org/lang_vacuum.html) for later entries.

### Recover detail

Use **Restore detail** on the receipt, select the encrypted pre-cleanup file, review it and choose **Confirm restore**. For matching cleaned months My Day checks a digest of the original eligible entries, reconciles the restored result and appends just the missing independent rows. Later payments, refunds and new transactions remain. This recovery can restore multiple matching cleaned periods. A different business or mismatched detail cannot replace records. Without the original backup the month remains closed.

## Implementation

- The existing [BusinessViewModel](../app/src/main/java/com/nyoike/myday/business/BusinessViewModel.kt) owns month selection through its business date, cancellation of stale projections, file handling and review commands. [MonthPanel](../app/src/main/java/com/nyoike/myday/business/MonthPanel.kt) reuses the original palettes, theme reveal, animated navigation and spring fills. The confirmation uses the planner's staged editor.
- [MonthReport](../app/src/main/java/com/nyoike/myday/business/model/MonthReport.kt) computes daily buckets from the same signed ledger effects as Daily. It stores integer minor units. Margin and comparison differences are derived from period totals. Completed periods retain only aggregates and two dated extremes. [MonthText](../app/src/main/java/com/nyoike/myday/business/model/MonthText.kt) generates the readable copy.
- [Room schema 6](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/6.json) adds a composite business and month key. [MonthStorage](../app/src/main/java/com/nyoike/myday/business/data/MonthStorage.kt) keeps the format version, report revision and optional receipt. [MonthActions](../app/src/main/java/com/nyoike/myday/business/data/MonthActions.kt) checks transitions and restoration. [BusinessDao](../app/src/main/java/com/nyoike/myday/business/data/BusinessDao.kt) commits the reviewed snapshot or rolls back all changes. Entries retain their relative order even after sequence numbers acquire gaps.
- [MonthWorker](../app/src/main/java/com/nyoike/myday/business/data/MonthWorker.kt) uses [unique periodic work](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/manage-work) with [retry and backoff](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work). Android controls execution time. The foreground path uses the same repository, sorted by month. Repeated jobs leave identical revisions untouched. Empty gaps produce no artificial transactions.
- [LedgerBackup](../app/src/main/java/com/nyoike/myday/business/data/LedgerBackup.kt) still reads Phase 5 files. Files containing monthly records use format 2. The encrypted file limit is 16 MiB. The encoded aggregate for a single month is bounded at 512 KiB. Large multiyear journal performance still needs profiling.

## Verification

[Calculation tests](../app/src/test/java/com/nyoike/myday/MonthReportTest.kt) cover calendar boundaries, elapsed comparisons, upgrades of backup formats, receipt matching and archived periods. [Controller tests](../app/src/test/java/com/nyoike/myday/BusinessViewModelTest.kt) exercise stale files and confirmation. [Room tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) exercise an upgraded Phase 5 file and simulate a SQLite failure during cleanup. [Interaction tests](../app/src/androidTest/java/com/nyoike/myday/BusinessInteractionTest.kt) cover the actual report, close, retention and reopen controls using the [isolated runner](business.md#repeating-the-android-checks).

### Phase 6 results

- The offline Gradle build produced signed debug and test APKs. All 111 host tests passed with no skips, including KDoc coverage and light, dark and 200% font rendering. The four linked screenshots match the final render run.
- On the CPH2269 running Android 11 (API 30), all four Business interaction tests and 16 database checks passed in isolated storage. These included an encrypted round trip through Android's document streams, transaction rollback after a simulated write failure, and detail recovery with later entries intact. The upgraded app then launched normally. No cleanup ran on personal data.
- Lint reported zero errors and 13 advisories about target API, build tools and dependency versions, including WorkManager. Dokka generated 1,023 HTML pages, including 488 for Business, with no missing local files. It still warns about an inherited AndroidX `Lifecycle.State` reference in `MenuHost.addMenuProvider`.
- The Android tests used a temporary document. Manually choosing a third-party document provider, TalkBack navigation, background work across a real overnight rollover or reboot and performance over several years of entries remain release checks.
