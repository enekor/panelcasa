# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

An Android launcher for a wall-mounted ASUS ZenPad 10 tablet on **Android 7.0 (API 24)**. The panel has columns (weather, Renfe Cercanías trains, buses for chosen EMT Madrid and interurban stops, kitchen timers) shown two at a time and swiped sideways, plus a native sidebar to launch apps. No backend: the app downloads directly from Renfe, api.open-meteo.com and www.crtm.es (bus arrivals). Project docs, UI strings and code comments are in **Spanish**; keep them that way. Test function names are English camelCase. Commit messages are English Conventional Commits with a module scope (`fix(app): …`, `feat(renfe): …`).

Read `docs/ESTADO.md` (phase status, measurements, budgets) and `docs/entorno.md` (feeds, GTFS quirks, certificates) before non-trivial changes.

## Commands

Development happens in the Docker container `3b42393586e1` at `/root/panelcasa` (JDK 17, SDK at `/root/Android/Sdk`). `sync.sh` copies a Windows working folder into the container.

```sh
./gradlew test                                   # all tests (JUnit + Robolectric)
./gradlew :renfe:test --tests '*BoardBuilderTest*'           # one class
./gradlew :renfe:test --tests '*BoardBuilderTest.modeAShowsTwoBlocksWithTheirNextTrains'  # one test
./gradlew :app:testDebugUnitTest --tests '*PureTest*'        # app tests run under the debug variant
./gradlew :app:assembleDebug                     # debug APK
./gradlew :app:assembleRelease                   # R8 release; signed only if /root/credenciales/... keystore exists
./gradlew :app:lintDebug                         # lint, abortOnError = true
./gradlew :renfe:smoke -Pstation=70108           # live end-to-end against Renfe (network)
./gradlew :emt:smoke -Pstop=8_07901              # live bus arrivals from CRTM (6_… EMT, 8_… interurban), prints raw responses
./gradlew :emt:stops -Pzip=/path/gtfs_emt.zip    # regenerate app/src/main/assets/emt/paradas.txt
./gradlew :renfe:benchmark -Pzip=/path/fomento_transit.zip -Pstation=70108   # time/heap with 256 MB
./gradlew :net:liveTls -Paosp=/root/panelcasa-data/aosp-ca -Proots=app/src/main/res/raw  # real TLS as Android 7.0
sh tools/screenshots.sh                          # panel screenshots with Chrome 119 → tools/out/
```

The web panel can be opened in any browser via `panel/dev.html?mode=A&alerts=1` (query params defined in `panel/mock-data.js`).

## Architecture

Gradle modules: `:net` ← `:renfe`, `:meteo`, `:emt` ← `:app`. `net`, `renfe`, `meteo` and `emt` are **pure Kotlin/JVM** (no Android APIs) so they are tested and benchmarked on the JVM; keep Android dependencies out of them.

- **`net`**: minimal `HttpFetcher` (behind a `Fetcher` interface so tests/app can substitute it), tolerant PEM reader, and `BundledRootsTrustManager`, which falls back to PKIX validation against the bundled roots only when the system validation fails (Android 7.0 doesn't cut cross-signed chains at the bundled HARICA 2021 anchor).
- **`renfe`**: `GtfsScanner` processes the ~16 MB GTFS zip (273 MB `stop_times.txt`) in a **single streaming pass**, relying on `stop_times` being grouped by trip; it keeps only the selected station's departures plus a `StationIndex` for the search. Directions are inferred from the next stops (union of the next 8 so semi-express trains don't create fake directions). `BoardBuilder` produces the `Board` in mode A (by direction, through stations) or B (single list, hubs/terminals). `GtfsRealtime.kt` is a hand-written protobuf decoder for trip updates and alerts (no protobuf dependency). `RenfeRepository` only replaces the stored schedule after the new one parses successfully. Network prefixes (route_id → Cercanías network) live in `Model.kt` (`Networks`).
- **`meteo`**: Open-Meteo client, at most one request every 15 min (`MeteoRepository.REFRESH_MS`); an invalid response never replaces the previous one. The response is parsed once into `OpenMeteoData` and cached in memory; `forecast(now)` only selects entries. WMO weather codes are mapped to Met.no-style `symbol_code`s (`WmoSymbols`) because `panel/icons.js` draws those. Met.no was dropped on 15/12/2026 (6-hourly updates outside the Nordics).
- **`emt`**: `EmtClient` reads bus arrivals and stop info from the undocumented, account-free CRTM widget API (`www.crtm.es/widgets/api`). Stop ids are CRTM codes: `6_72` (EMT) or `8_07901` (interurban, 5 digits); `Prefs.emtStops` migrates v3's bare EMT numbers. Its JSON is converted XML, so single-element lists arrive as objects; `EmtParser` accepts both. Urban buses of other towns share interurban stops but get no times. The MobilityLabs API was rejected (needs an account with a phone number). For the map picker, `StopIndex` searches the bundled EMT stop list (`app/src/main/assets/emt/paradas.txt`, from the EMT open GTFS) and `interurbanAround` queries the CRTM ArcGIS `M8_Red` layer. CRTM's licence requires showing «Powered by CRTM». Classes keep the `Emt` prefix and the column id stays `emt` for compatibility.
- **`app`**: `PanelApp` builds the shared singletons (fetcher with TLS factory, `Prefs`, `DataEngine`, `Diagnostics`; `PanelApp.USER_AGENT` identifies the app). `DataEngine` runs coroutine loops (static schedule, realtime every 60 s, alerts every 5 min, meteo) that **pause when the panel isn't visible** (another app in front; `MainActivity.setActive` also pauses the WebView timers) — except the static schedule check, which must never be paused (pausing it previously caused duplicate downloads to the same temp file). There is deliberately no night mode: the tablet's own power schedule turns it on and off. All state is touched on the main thread; heavy work goes to `Dispatchers.IO`. `MainActivity` hosts a WebView and pushes the serialized `PanelState` via `window.panel.update(json)`; the native `Sidebar` sits beside it. Columns (`Columns`, ids shared with `data-col` in the HTML) are ordered in `Prefs.columns`; the panel tells native which are visible through `PanelBridge` (`window.PanelNative`, also used for timer buttons) and `DataEngine.setVisibleColumns` restarts only the loops of visible columns, with minimum gaps between fetches. `Timers` are native (AlarmManager → `TimerReceiver` → brings `MainActivity` to front; `MainActivity` shows the `timer-ring` overlay, turns the screen on and plays the alarm sound). `MapPickerActivity` is a separate WebView (`app/src/main/assets/map`, a hand-written slippy map) whose OSM tiles are fetched natively through `TileCache` in `shouldInterceptRequest`; every other request is blocked. `VersionGate` hides the Google Home column (`HomeColumn`) entirely while `HOME_MODULE_READY = false`, and otherwise requires API 29.
- **`panel/`**: dependency-free HTML/CSS/ES5-style JS for the Android 7 WebView (≈ Chrome 119). It makes **zero network requests**, only receives data from `window.panel.update()`. The `copyPanel` Gradle task syncs it into the app's generated assets, excluding `dev.html` and `mock-data.js`.

### Contracts and constraints to preserve

- **Kotlin ↔ JS contract**: `PureTest` checks that every field `panel/app.js` reads exists in the JSON produced from `PanelState`/`Board`/`Forecast`/`EmtBoard`/`TimerItem`, and that the `PanelBridge` methods the JS calls exist. Renaming a `@Serializable` field means updating `app.js`, `mock-data.js` and that test. R8 must keep the serializers (`proguard-rules.pro`).
- **Train list scrolling**: rows use `margin: auto 0` instead of `justify-content: space-around` so overflowing lists scroll from the first train; lists scroll back to the top 30 s after the last scroll. Train counts come from `Prefs.trainsPerDirection`/`trainsSingleList` (1–30); `BoardBuilder` sends 3 spare trains per block.
- **Panel budget**: < 150 KB, no animations/transitions/shadows/filters, update only changed DOM nodes.
- **Permissions**: only `INTERNET` and `RECEIVE_BOOT_COMPLETED` (asserted in tests). The lock button uses a device-admin policy (`force-lock`) without adding `uses-permission`. No location permission.
- **TLS**: no cleartext and nothing that accepts certificate errors. Bundled roots in `app/src/main/res/raw/` must be bare PEM blocks (Android 7.0's Conscrypt fails on leading text; a test enforces it) and must also be listed in `res/xml/network_security_config.xml`.
- **minSdk 24**: `java.time` works through core library desugaring; check API levels for anything else (lint runs with `abortOnError`).
