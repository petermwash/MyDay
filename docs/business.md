# Business ledger

Open **Business** on [Day](screenshots/phase-5/business-shortcut.png). The shortcut shows no money or customer details. Confirm **Services only**, **KES** and **Africa/Nairobi** for the first ledger. Use **Restore backup** instead if you already have a MyDay business file. The currency, time zone and stock choice are fixed after setup so a later change cannot reinterpret a saved amount.

[Daily in light mode](screenshots/phase-5/business-light.png) · [Dark mode](screenshots/phase-5/business-dark.png) · [Debts](screenshots/phase-5/business-debts.png) · [Rent](screenshots/phase-5/business-rent.png) · [200% text](screenshots/phase-5/business-large.png)

See [business switching, scheduled rent and loan payments](release.md) and [monthly results, review, retention and recovery](months.md).

## Record a day

The business date follows Nairobi time by default, even if you browse another date in Day or travel. Tap the date to jump, use the arrows for adjacent days and tap **Today** to resume following the business clock. Future dates are read-only. Expense coverage and payment deadlines can extend into the future.

1. Tap **+ Entry** and choose **Income** when the work is earned. Add a description, a category and the total value of the service.
2. If a client pays only part, select **Partly received or unpaid**. Enter the amount actually received, including zero. Add their name and optionally a due date. The difference appears in **Owed to me**.
3. Choose **Expense** for an operating cost. Enter the purpose and a useful category such as transport, rent, fees or interest. Use **Partly paid or unpaid** to record supplier credit under **I owe**.
4. Open **Debts** to collect or make payments, including partial ones. Verify the payment date. At the close of a historical day the debt list shows what was open on that date. A backdated payment must still leave later transactions valid.
5. Tap a summary figure for its contributing rows. Open **History** to search across dates by category, party, description, amount, date or type.

### Rent and other shared costs

Choose **Expense**, enter the full bill and select **Spread across days**. This starts with the full calendar month of the entry, including leap days. Set **From** and **Through** for any other inclusive period. The entry date controls the immediate cash payment and creation of any unpaid balance. The coverage dates control the daily cost. Record the bill once per period. MyDay does not automatically post another month's rent.

For KES 29,000 covering February 2028, MyDay charges KES 1,000 to each of 29 days. Paying in full on February 1 records the full cash outflow that day. A KES 100 cost over three days contributes KES 33.34, 33.33 and 33.33. Whole cents left after division go to the earliest days. No synthetic daily transactions are stored.

### Understand the result

MyDay estimates the daily result from earned income less refunds, expenses and any matched cost of goods. It tracks actual receipts and payments separately. **No entries** means there was no active event or coverage on that day. **Break-even** includes a day with only a principal payment. Missing expenses or incomplete data can change the estimate. This is a management view, with no tax calculation, depreciation or financial filing.

| Recorded activity | Profit effect | Net cash movement | Closing balance |
| --- | ---: | ---: | --- |
| Dec 31, service worth KES 5,000 with 3,000 received and 1,200 spent | +3,800 | +1,800 | Client owes 2,000 |
| Jan 1, collect the remaining KES 2,000 | 0 | +2,000 | Client cleared |
| Jan 2, borrow KES 10,000 | 0 | +10,000 | Business owes 10,000 |
| Jan 3, repay KES 2,000 and pay KES 100 in interest as an expense | −100 | −2,100 | Business owes 8,000 |

The reporting choices draw on [IFRS 15 revenue recognition](https://www.ifrs.org/issued-standards/list-of-standards/ifrs-15-revenue-from-contracts-with-customers/), [IAS 7 cash flows](https://www.ifrs.org/issued-standards/list-of-standards/ias-7-statement-of-cash-flows/) and [IAS 2 inventory costs](https://www.ifrs.org/issued-standards/list-of-standards/ias-2-inventories/).

### Debts, refunds and corrections

- **More types** offers borrowing, lending, owner deposits and withdrawals. Principal affects cash and debt. Record interest or charges separately on manual loans. A scheduled loan creates its own monthly interest bill. Use **Already owed to me** or **I already owe** for an existing balance with no new cash or earnings.
- **Refund** is available in the original daily card's details. Select the actual refund date. Use a split to distinguish cash returned from credit against an unpaid balance. A supplier refund reduces expenses on the refund day. An earlier coverage schedule remains intact.
- **Void entry** requires a reason. It cancels the event on its original date while keeping the original and correction in History. To replace a mistaken charge, void it and post the corrected one. Void dependent payments and refunds before cancelling their source. Voiding a payment reopens that part of the debt.
- **Services only** hides inventory controls. Optional **Include stock** supports an opening value, purchases and product sales with explicit cost of goods. Unsold stock carries forward at recorded cost. It does not count units by product or infer a cost. Returns can restore a specified cost to stock.

## Backup and restore

The ledger is stored locally in the same private Room file as Day and Habits. Removing the app or clearing its storage removes that file. Automatic cloud backup and device migration remain disabled.

Choose **Backup**, then **Export encrypted backup**. Pick a location, enter a passphrase of at least 12 characters twice and wait for confirmation. Keep the passphrase separately. There is no recovery key. The selected document provider controls where the file is stored. This file covers Business only. A failed or cancelled save can leave an empty or incomplete document. Keep an earlier working backup.

To restore, choose **Restore backup**, select the file, enter its passphrase and review its currency, zone and event count. Only **Confirm restore** writes data. An empty installation can receive the full ledger. An existing installation accepts an exact replay or a longer file beginning with the same profile and identical local events in the same order. Older or divergent records cannot replace local history. After cleanup an older verified file can also [restore matching detail](months.md#recover-detail). MyDay does not merge unrelated ledgers.

[LedgerBackup](../app/src/main/java/com/nyoike/myday/business/data/LedgerBackup.kt) uses a versioned binary format with a 16 MiB encrypted-body limit. It authenticates before decoding, checks event links and recomputes cumulative totals and closing balances. It uses the platform's [AES-GCM implementation](https://developer.android.com/privacy-and-security/cryptography) and a fresh salt and nonce per file. Password derivation uses PBKDF2-HMAC-SHA256 with 600,000 iterations, following the [OWASP work factor guidance](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html). There is no extra application-level encryption of the Room database itself.

## Architecture

- [BusinessViewModel](../app/src/main/java/com/nyoike/myday/business/BusinessViewModel.kt) owns navigation, business-day rollover, recoverable drafts, asynchronous projections, posting and restore review. [BusinessState](../app/src/main/java/com/nyoike/myday/business/BusinessState.kt) exposes immutable state. No passphrase or complete journal enters the saved-state registry.
- [BusinessScreen](../app/src/main/java/com/nyoike/myday/business/BusinessScreen.kt) reuses the clock colors, animated reveal and a scrollable daily report. [BusinessEditor](../app/src/main/java/com/nyoike/myday/business/BusinessEditor.kt) and the [file flow](../app/src/main/java/com/nyoike/myday/business/BusinessRoute.kt) share the planner's four animated groups and reverse exit. [Previews](../app/src/debug/java/com/nyoike/myday/business/BusinessPreviews.kt) use synthetic entries only in debug builds.
- [Ledger](../app/src/main/java/com/nyoike/myday/business/model/Ledger.kt) parses ISO currency precision into integer minor units and rejects excess decimals, negative amounts and grouping separators. [DailyReport](../app/src/main/java/com/nyoike/myday/business/model/DailyReport.kt) validates links in insertion order, then replays active events by business date. Stock and principal cannot go negative. A separate date slice allocates shared costs independently of cash.
- [Schema 5](../app/schemas/com.nyoike.myday.day.data.PlannerDatabase/5.json) adds a business profile and an indexed event table. [BusinessDao](../app/src/main/java/com/nyoike/myday/business/data/BusinessDao.kt) compares command IDs and checks the timeline in the same transaction as the append. Replays of an identical command are harmless. A duplicate ID with different contents fails. Import rolls back on a failed write. Each snapshot reads the selected business’s retained journal. See the [five-year workload and device results](release.md#verification).

## Verification

[Ledger examples](../app/src/test/java/com/nyoike/myday/LedgerTest.kt) cover decimal precision, income and cash, credit, costs spanning leap day, stock, corrections and portable backups. [ViewModel checks](../app/src/test/java/com/nyoike/myday/BusinessViewModelTest.kt) cover failures, timing and restored forms. [Database tests](../app/src/androidTest/java/com/nyoike/myday/PlannerDatabaseTest.kt) validate a populated upgrade from version 4, competing payments and restore after reopening. [Interaction checks](../app/src/androidTest/java/com/nyoike/myday/BusinessInteractionTest.kt) use isolated databases, and [rendering checks](../app/src/test/java/com/nyoike/myday/DayRenderingTest.kt) produce the screenshots above.

### Phase 5 results

- All 98 host tests passed with no skips, including the KDoc coverage check. The six Business screenshots above matched the final rendering run.
- Both APKs passed signature and archive verification. Lint reported zero errors and 12 version or target advisories. The offline build packaged the AndroidX graphics and DataStore native libraries as supplied because it could not strip their symbols.
- Dokka generated 874 pages, including 342 Business pages. All local file links resolved. Dokka still reports an unresolved AndroidX `Lifecycle.State` parameter on the inherited `MenuHost.addMenuProvider` method.
- All 15 ledger and database checks passed on a CPH2269 running Android 11 (API 30). These include three interactions with the launcher and 12 file-backed checks. The app also launched normally after instrumentation.
- The upgrade tests preserved an overnight plan through versions 1 to 5 and a populated planner and habit log through versions 4 to 5. The tests used disposable databases.
- The backup test used the Android content resolver and a private temporary file to export and decrypt a ledger, restore into Room, reopen it and verify the remaining debt. Manual selection of an external document provider, TalkBack and a full device reboot remain release checks.

[Phase 6](months.md) adds monthly consolidation and optional cleanup. Keeping every entry remains the default.

### Repeating the Android checks

The debug app and Android test package load the same Kotlin serialization runtime as Room’s migration reader. This matters when the device loads classes from the installed app first. The [debug dependency](../app/build.gradle.kts) leaves the release configuration unchanged.

After [building the debug and test APKs](../README.md#build-on-a-development-machine), use a test device with a matching signing key. Set `ANDROID_SERIAL` to its ADB identifier. These commands update the two packages in place, then run the ledger and database suites with the [isolated application](../app/src/androidTest/java/com/nyoike/myday/PlannerTestApplication.kt). An incompatible signature should be investigated before proceeding. Removing My Day deletes local records.

```sh
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.nyoike.myday.BusinessInteractionTest,com.nyoike.myday.PlannerDatabaseTest com.nyoike.myday.test/com.nyoike.myday.PlannerTestRunner
```
