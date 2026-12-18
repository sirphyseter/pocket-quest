# Pocket Quest

I wanted to stick to a weekly pocket-money budget, and a spreadsheet alone didn't keep me at it. So I turned the budget into a small game.

Every week (Monday to Sunday) starts with a fixed amount. Each purchase I log takes HP off the bar. If I end the week at €0 or more, I get XP, my streak goes up and whatever is left goes into the vault.

The app works offline. It has no internet permission and no tracking.

## Features

| Area | What it does |
|---|---|
| Weekly budget | Fixed amount per week. The amount can change from a given week on or stay open for a while. If I overspend, the difference comes off the next week. |
| Game | XP, levels, titles, streaks and badges. Days without spending can be confirmed with a star. |
| Vault | Collects what's left of finished weeks. Optional savings goal. Money can go back into the current week. |
| Accounts | Every entry gets an account, e.g. cash or a card. One receipt can be split across several categories. |
| Treasury | Month overview, spending per category and per account, six-month trend. |
| Find | Search by shop, note, amount, category, account and period. Several entries can be deleted at once. |
| Catch up | Days without an entry are listed so I can fill them in later. |
| Import | Bank CSV (Sparkasse, or any CSV with a date and an amount column), Pocket Quest backups, rows copied from a spreadsheet. I check every line before it's saved. An import can be undone. |
| Spreadsheet export | Entries as tab-separated rows to paste into a spreadsheet. Category and account names can be set to match the sheet. |
| Widget and reminder | Home-screen widget. Optional evening reminder that also warns when HP is low. |
| Backups | Share one by hand, or let the app write one a day into a folder I pick. The last 8 weeks are kept. |

On first start the app asks for the weekly amount, the first week and the accounts. All of that can be changed later under *Hero*.

## Privacy

- No `INTERNET` permission
- No ads, analytics or tracking libraries
- Data stays in the app's private storage on the phone
- Backups and exports only go where I send them

| Permission | Why |
|---|---|
| Notifications | Evening reminder (optional) |
| Wake lock, boot completed, foreground service, network state | Added by AndroidX WorkManager, which runs the reminder and the daily backup. Network state is only read; the app can't go online. |

## Spreadsheet row format

One row per entry, tab-separated, no header:

| Column | Content |
|---|---|
| A | Date (`dd.MM.yyyy`) |
| B | Description |
| C | Category |
| D | Amount with decimal comma. Positive = spent, negative = money back |
| E–H | empty |
| I | Account |
| J | Note, e.g. the total of a split receipt |
| K | empty |

## Building

Needs JDK 17 and the Android SDK with API 35 (`sdk.dir` in `local.properties`, or `ANDROID_HOME`).

| Command | Result |
|---|---|
| `./gradlew assembleRelease` | Unsigned release APK in `app/build/outputs/apk/release/` |
| `./gradlew assembleRelease -PlocalDebugSign=true` | Release APK signed with the debug key, to install it yourself |
| `./gradlew testDebugUnitTest` | Unit, Robolectric and screenshot tests |
| `./gradlew testDebugUnitTest -Droborazzi.test.record=true` | Also saves screenshots to `app/build/shots/` and store screenshots to `app/build/store/` |

The release APK is unsigned on purpose, because F-Droid signs builds with its own key. `tools/render-store-icon.py` draws the store icon from the launcher icon.

## Switching from a self-built version to F-Droid

Android only updates an app in place if both versions are signed with the same key. F-Droid uses its own key, so the switch goes through a backup:

1. Update the self-built copy to 1.5 and open it once. It saves the data in the new format.
2. *Hero → Backup → Share backup* and keep the file. Use this new file: backups from before 1.5 come back with default spreadsheet names and import words (the app warns about it).
3. Uninstall the old version. This deletes its data, so make sure the backup is safe.
4. Install Pocket Quest from F-Droid.
5. Open the backup file with Pocket Quest and choose *Replace everything*. This works on the setup screen, or later under *Hero → Import → Import file*.

`-PlocalDebugSign=true` only updates an installed copy in place if it uses the same `~/.android/debug.keystore` as the earlier build.

## Backup format

JSON: `{"v": 2, "S": {…settings…}, "entries": […]}`

| Backup | What comes back |
|---|---|
| Version 2 (from 1.5 on) | Everything, including spreadsheet names and the income and transfer words for imports |
| Older, without `"v"` | Entries and plan in full. Spreadsheet names and accounts fall back to the defaults, so check them under *Hero*. |

## Store listing

| Path | Content |
|---|---|
| `fastlane/metadata/android/en-US/` | F-Droid listing: title, descriptions, changelogs, icon, screenshots |
| `fdroid/io.github.sirphyseter.pocketquest.yml` | Metadata for the fdroiddata repository |

## License

GNU General Public License v3.0 or later (`GPL-3.0-or-later`), see [LICENSE](LICENSE).

The font [JetBrains Mono](https://www.jetbrains.com/lp/mono/) is under the SIL Open Font License 1.1, see [licenses/JetBrainsMono-OFL.txt](licenses/JetBrainsMono-OFL.txt).
