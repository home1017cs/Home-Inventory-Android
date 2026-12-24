# Home Inventory for Android

A native Android build of [Home Inventory](../home-inventory), the calm, local-first way to track everything in your home, kitchen, garage, and beyond.

The app is fully offline: inventory data lives in a private SQLite database on the device and the app requests no network permission. All features from the original Python/local-first app are included — overview, inventory filters, global search with all options, locations, categories, shopping list, settings/currency, stock and expiry insights, sample data, and JSON/CSV backup export plus JSON restore.

## How it is built

- **Single-activity Android shell** (`MainActivity`): a `WebView` displays the bundled single-page frontend from `app/src/main/assets/www/`. Static files are served locally from assets through `https://appassets.androidplatform.net/`; requests never leave the app.
- **Native Java backend** (`app/src/main/java/com/homeinventory/app/core/`): a direct port of the original `db.py` and `server.py` rules — SQLite schema, seed data, validation and exact error messages, stock/expiry derivation, value/summary calculations, import/export and CSV formatting. It uses a small `SqlDb` interface so the same code runs on Android's `SQLiteDatabase` and on a plain JVM with `sqlite-jdbc` in tests.
- **Synchronous JS bridge** (`window.AndroidInventory`): the copied frontend calls `request(method, path, body)`; native returns `{status, body}` envelopes. The frontend keeps its `fetch` fallback for regular browsers.
- **Native integration points**: JSON import uses the system document picker and WebView file chooser; JSON/CSV export uses the system "save as" document picker; shopping-list copy uses Android's clipboard; back closes an inline form or open modal before navigating/exiting.
- **No third-party runtime dependencies**; the APK bundles only the app code, assets, and Android framework APIs. Debug builds can be inspected with WebView remote debugging; release builds do not enable it.

Original behavior preserved, including flat locations, the default Home/Kitchen/Garage locations and 10 categories, stock status (`out` when quantity `<= 0`, `low` when minimum `> 0` and quantity `< minimum`), `suggested_qty = max(1, ceil(min - qty))`, expiry status derived from the device date with a 30-day window, value rounding, and the 21-item sample dataset totals (78 units, 297.85 value).

## Building

Requirements:

- JDK 17
- Android SDK with platform `android-35` and build-tools `35.0.0` (set `ANDROID_HOME` or create `local.properties` with `sdk.dir=...`)
- No standalone Gradle installation needed — the Gradle wrapper downloads Gradle 8.9 on first run. Android Gradle Plugin 8.7.3 is resolved from Google Maven.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk

./gradlew assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install it on a connected device or emulator:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app ID is `com.homeinventory.app`, version name `0.1.0`, minSdk 26 (Android 8.0), targetSdk/compileSdk 35.

For a signed release build, configure your own signing config and run `./gradlew assembleRelease`.

## Tests

The JVM test suite runs the ported storage and API rules against SQLite through `sqlite-jdbc`:

```bash
./gradlew testDebugUnitTest
```

It covers seeding and reopening, creation/defaults/enrichment, stock and expiry boundaries, values and summaries, update/merge/clear/delete, stock adjustment clamping and validation, all validation messages, location/category CRUD and uniqueness/conflicts, settings, export/import round trips, invalid backup rollback, sample totals, and all local API endpoints and error responses (24 test methods, 0 failures).

## Verification

- **JVM unit tests:** 24/24 test methods pass (`tests="24" failures="0" errors="0"`), covering seeding, CRUD, validation errors, stock/expiry, summaries, settings, import/export, sample data totals, and API contracts.
- **On Android 15 (API 35, x86_64) emulator:** installed and launched the debug APK, then drove the real WebView through DevTools — 30/30 device checks passed: native bridge envelopes, sample load, overview totals (21 items, 78 units, 297.85 USD), global search with all four option selects, adding an item into native SQLite, shopping-list copy via Android clipboard, CSV/JSON export bodies, backup import round-trip and validation, settings controls, item edit modal, stock stepper persistence, and clean WebView console.
- **Native system integrations on the emulator:** exported JSON and CSV through the Android document picker and validated the saved files (JSON: 22 items; CSV: UTF-8 BOM, 19 columns, 23 rows); restored a backup through the system open-document picker and confirmation dialog (2 items replaced correctly, toast shown); hardware Back closed an open inline form, then the modal, while keeping the app in the foreground.
- **Headless browser UI suite:** the copied frontend was exercised in Chrome against the original Python backend with a JS shim implementing the same bridge; 223/223 UI checks passed, including bridge paths for requests, downloads, clipboard copy and back handling.

## Project layout

```text
Home-Inventory-Android/
├── build.gradle.kts           # top-level Gradle config (AGP 8.7.3)
├── settings.gradle.kts
├── gradle/wrapper/            # Gradle 8.9 wrapper
├── gradlew, gradlew.bat
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── assets/www/    # copied frontend (index.html, static/)
        │   ├── java/com/homeinventory/app/
        │   │   ├── MainActivity.java
        │   │   ├── AndroidSqlDb.java
        │   │   └── core/
        │   │       ├── InventoryApi.java
        │   │       ├── InventoryStore.java
        │   │       ├── InventoryException.java
        │   │       ├── ApiResponse.java
        │   │       └── SqlDb.java
        │   └── res/           # layout, theme, colors, adaptive launcher icon
        └── test/java/com/homeinventory/app/core/
            ├── InventoryCoreTest.java
            └── JdbcSqlDb.java
```

## Data and backups

- Inventory is stored in the app-private database `home_inventory.db` (SQLite, WAL mode). No inventory data leaves the device.
- Android auto backup is disabled; use **Settings → Export backup** to save a JSON backup to a location you choose, and **Import backup** to restore one. **Export CSV** saves a spreadsheet-friendly copy.
- Uninstalling the app removes its database; export a backup first if you want to keep your inventory.

## Changes from the original project

- The sidebar privacy note now says the inventory is stored privately in a SQLite database on this device.
- `api.js` gained the Android bridge path while keeping the browser `fetch` fallback.
- `app.js` sends export downloads and shopping-list copy through native Android integrations when running inside the app.
- All backend logic was reimplemented in Java to match the original rules; the original Python project in `../home-inventory` is untouched.
