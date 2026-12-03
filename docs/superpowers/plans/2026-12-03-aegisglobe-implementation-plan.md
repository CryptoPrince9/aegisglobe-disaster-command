# AegisGlobe: Worldwide Disasters Command Center Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build and verify **AegisGlobe: Disaster Command**—a dual-mode (Citizen Guard + Disaster/Strategy Consultant) 3D globe disaster command center with Natural vs. Non-Natural live feeds, GPS-triggered siren + full-screen alerts, WhatsApp/Telegram sharing, Desktop launcher, Gradle-compiled native Android APK with footnote ads, and store submissions to Amazon Appstore and Uptodown.

**Architecture:** A shared `uv` Python feed normalizer aggregates 11+ zero-key, commercial-safe global feeds into a canonical `HazardEvent` schema powering both the Desktop FastAPI app (`127.0.0.1:4890`) and a 15-minute GitHub Actions `hazards.json` mirror on public GitHub Pages (`CryptoPrince9/aegisglobe-disaster-command`). Desktop and Android share a Three.js 3D WebGL Globe UI (with automatic 2D Canvas fallback), while Android wraps it inside a genuine native Java/Android 34 shell containing a Foreground GPS Guard Service (`LocationManager`), lockscreen `AlertActivity` siren, SQLite offline cache, native Telegram/WhatsApp share intents, and a policy-compliant bottom footnote `AdFooterController` (native AdMob `AdView` + remote AADS fallback).

**Tech Stack:** Python 3.12+ (`uv`, FastAPI, Uvicorn, HTTPX, defusedxml, pytest), Vanilla ES Modules + Three.js + TopoJSON (`countries-110m.json`), Java 17 + Android SDK 34 + Gradle (`com.google.android.gms:play-services-ads`), GitHub Actions & Pages (`gh`), Playwright / Chrome DevTools & `adb`.

**Spec:** `docs/superpowers/specs/2026-12-03-aegisglobe-design.md`

---

## Global Constraints
- Physical directory strictly at `D:\Antigravity\scratch\global-disaster-command` with NTFS junction at `C:\Users\aakwa\.gemini\antigravity\scratch\global-disaster-command`.
- Desktop shortcut `C:\Users\aakwa\Desktop\Global Disaster Command.lnk` invokes `cmd.exe /c "D:\Antigravity\scratch\global-disaster-command\launch_app.bat"` (`WindowStyle = 7`); never use `.vbs` or `wscript.exe`.
- Android ID & SDK floors: `applicationId "com.aegisglobe.disastercommand"`, `minSdk 24`, `targetSdk 34`, release keystore strictly outside Git in `~/.android/aegisglobe-release.jks`.
- Commercial-safe feeds only (exclude Open-Meteo non-commercial free tier); no paid or key-gated commercial endpoints.
- Strict AdMob & store policy compliance: AdMob `AdView` (`pub-7832810596709340`) MUST run solely in native Android `FrameLayout` footer (never inside WebView), zero interstitials/rewarded walls, zero ads inside `AlertActivity`, and Android MUST include native GPS service, `AlertActivity`, SQLite cache, and native share intents (never a bare WebView wrapper).
- Regional exclusion rule: Exclude **Israel**, **Palestine (West Bank/Gaza/oPt)**, and **Ethiopia** on all store distribution tracks.

## Review Focus
1. **Noisy News False-Alarm Guard:** Headlines mentioning crisis keywords in diplomatic/non-disaster context (e.g., `"UN discusses nuclear energy treaty in Geneva"`) must get `siren_eligible = false` and never fire `AlertActivity` (pinned in Task 1 & Task 5).
2. **Upstream Feed Partial Failures:** HTTP 500/timeout/malformed XML from any single upstream feed (e.g., GDACS or MeteoAlarm) must retain previously cached events tagged `provenance = "CACHED"` and report error details in `/api/feeds/status` without crashing sync (pinned in Task 2).
3. **Antimeridian & Empty-Filter Globe Safety:** Filtering to 0 events or rendering Pacific/Kamchatka hazards near `±180°` longitude must produce finite 3D coordinates (`Number.isFinite`) and zero WebGL/Canvas runtime exceptions (pinned in Task 4 & Task 7).
4. **Fire OS / Missing Play Services & Null GPS Guard:** Running `MainActivity`, `HazardMonitorService`, and `AdFooterController` without Google Play Services or hardware GPS (`getLastKnownLocation == null`) must fall back to Network location and AADS footer without crashing (pinned in Task 5 & Task 6).
5. **Android Repeat-Siren Suppression:** Repeated 3-minute Foreground Service checks while standing inside an active hazard's radius must not re-open `AlertActivity` once that event ID is acknowledged/logged in SQLite `alerted_events` (pinned in Task 5).

---

### Task 1: Project Scaffold, Taxonomy, Gazetteer, and Haversine Core

**Files:**
- Create: `.gitignore`, `pyproject.toml`, `server/__init__.py`, `server/taxonomy.py`, `server/gazetteer.py`
- Test: `tests/test_taxonomy_gazetteer.py`

**Interfaces:**
- Produces in `server/taxonomy.py`:
  - `NATURAL_CATEGORIES: dict[str, dict]` (11 keys: `earthquake`, `tsunami`, `flood`, `wildfire`, `heatwave_cold`, `tornado_storm`, `cyclone`, `blizzard`, `volcano`, `drought_landslide`, `space_weather`)
  - `NON_NATURAL_CATEGORIES: dict[str, dict]` (8 keys: `industrial_chemical`, `nuclear_radiological`, `oil_maritime`, `power_grid`, `cyber_telecom`, `transport_disaster`, `armed_conflict`, `structural_fire`)
  - `SURVIVAL_CHECKLISTS: dict[str, list[str]]`
  - `classify_non_natural_article(title: str, summary: str) -> tuple[str, str] | None` (returns `(subcategory, severity)` or `None`)
  - `is_siren_eligible(source_type: str, severity: str) -> bool`
- Produces in `server/gazetteer.py`:
  - `GAZETTEER: list[dict]` (500+ global cities, capitals, ports, and industrial hubs with `name`, `aliases`, `country`, `region`, `lat`, `lon`)
  - `resolve_location(text: str) -> dict | None`
  - `haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float`

- [ ] **Step 1: Create `.gitignore` and `pyproject.toml`**
  Include Python/Node/Android/keystore exclusions in `.gitignore`; declare `fastapi>=0.115`, `uvicorn[standard]>=0.32`, `httpx>=0.28`, `defusedxml>=0.7`, `pytest>=8.3` in `pyproject.toml`.

- [ ] **Step 2: Write failing tests in `tests/test_taxonomy_gazetteer.py`**
  ```python
  def test_news_diplomatic_headline_never_siren_eligible():
      assert is_siren_eligible("news_rss", "red") is False
      assert is_siren_eligible("official_hazard", "orange") is True

  def test_non_natural_negation_ignores_treaty_talks():
      assert classify_non_natural_article("UN discusses nuclear energy treaty in Geneva", "Diplomatic summit") is None
      assert classify_non_natural_article("Major chemical plant explosion sparks evacuation in Texas", "Hazmat teams respond") == ("industrial_chemical", "orange")

  def test_gazetteer_and_haversine_distance():
      loc = resolve_location("Port blackout hits Rotterdam terminal")
      assert loc is not None and loc["country"] == "Netherlands"
      dist = haversine_km(30.0444, 31.2357, 31.2001, 29.9187)  # Cairo <-> Alexandria (~178 km)
      assert 170.0 <= dist <= 195.0
  ```

- [ ] **Step 3: Run tests to verify they fail**
  Run: `uv run pytest tests/test_taxonomy_gazetteer.py -v`
  Expected: FAIL (`ModuleNotFoundError: No module named 'server.taxonomy'`).

- [ ] **Step 4: Implement `server/taxonomy.py` and `server/gazetteer.py`**
  Implement the 11 Natural + 8 Non-Natural categories, offline checklists per hazard category, strict positive+negation keyword matcher (`classify_non_natural_article` ignoring treaty/summit/drill/film/opinion context), `is_siren_eligible` rejecting `"news_rss"`/`"cyber_advisory"`, `haversine_km`, and 500+ global cities/ports/countries in `GAZETTEER`.

- [ ] **Step 5: Run tests and commit**
  Run: `uv run pytest tests/test_taxonomy_gazetteer.py -v`
  Expected: PASS (`3 passed`).
  Commit: `git add .gitignore pyproject.toml server/ tests/ docs/ && git commit -m "feat: scaffold project, hazard taxonomy, and global gazetteer"`

---

### Task 2: Live Commercial-Safe Feed Aggregators, SQLite Cache & Snapshot CLI

**Files:**
- Create: `server/models.py`, `server/feeds.py`, `server/store.py`, `server/sync_snapshot.py`, `data/baseline_hazards.json`
- Test: `tests/test_feed_normalizers.py`

**Interfaces:**
- Consumes: `server/taxonomy.py`, `server/gazetteer.py`
- Produces in `server/models.py`: `HazardEvent` dataclass/Pydantic schema + `FeedStatus`
- Produces in `server/feeds.py`: `async def sync_all_feeds(client: httpx.AsyncClient | None = None) -> tuple[list[HazardEvent], list[FeedStatus]]` plus pure parser helpers `parse_usgs_geojson()`, `parse_gdacs_geojson()`, `parse_eonet_json()`, `parse_noaa_nws_geojson()`, `parse_noaa_swpc_json()`, `parse_volcano_rss()`, `parse_meteoalarm_rss()`, `parse_reliefweb_rss()`, `parse_cyber_feeds()`, `parse_news_rss()`
- Produces in `server/store.py`: `HazardStore` (SQLite WAL cache `upsert_events`, `query_events`, `get_feed_statuses`, `build_situation_brief`)

- [ ] **Step 1: Write failing tests in `tests/test_feed_normalizers.py`**
  ```python
  def test_normalizers_map_natural_and_non_natural_with_schema():
      eq = parse_usgs_geojson({"features": [{"id": "us1", "geometry": {"coordinates": [140.5, 35.6, 10]}, "properties": {"mag": 6.3, "place": "Near East Coast of Honshu", "time": 1796310000000, "url": "https://usgs.gov/1", "tsunami": 1}}]})
      assert len(eq) == 1 and eq[0].domain == "natural" and eq[0].subcategory == "earthquake" and eq[0].siren_eligible is True
      eonet_manmade = parse_eonet_json({"events": [{"id": "EON1", "title": "Port Tank Farm Blaze", "categories": [{"id": "manmade"}], "geometry": [{"date": "2026-12-03T10:00:00Z", "coordinates": [4.47, 51.92]}], "sources": [{"url": "https://eonet.gsfc.nasa.gov"}]}]})
      assert eonet_manmade[0].domain == "non_natural" and eonet_manmade[0].siren_eligible is True

  def test_partial_feed_failure_preserves_cached_events(tmp_path):
      store = HazardStore(str(tmp_path / "test.sqlite"))
      # Seed 1 cached GDACS event, simulate GDACS returning 500 while USGS succeeds:
      # Assert cached GDACS record stays with provenance == "CACHED" and GDACS status == "ERROR"
  ```

- [ ] **Step 2: Run tests to verify they fail**
  Run: `uv run pytest tests/test_feed_normalizers.py -v`
  Expected: FAIL (`ModuleNotFoundError`).

- [ ] **Step 3: Implement `server/models.py`, `server/feeds.py`, `server/store.py`, and `server/sync_snapshot.py`**
  Implement pure parsers using `defusedxml.ElementTree` for XML/RSS/Atom, SHA-256 deduplication across overlapping outlets, `User-Agent: AegisGlobeCommand/1.0 (aakwaqf@gmail.com)` for NOAA NWS, resilient `try/except` per feed preserving SQLite cached records tagged `"CACHED"` when an upstream errors, and `sync_snapshot.py` writing a live `data/baseline_hazards.json` + `docs/hazards.json`.

- [ ] **Step 4: Run live smoke sync & unit tests**
  Run: `uv run pytest tests/test_feed_normalizers.py -v` and `uv run python -m server.sync_snapshot --out data/baseline_hazards.json`
  Expected: Unit tests PASS; `data/baseline_hazards.json` populated with verified Natural + Non-Natural live events (`> 0` records) and per-feed telemetry report.

- [ ] **Step 5: Commit**
  Commit: `git add server/ data/baseline_hazards.json tests/test_feed_normalizers.py && git commit -m "feat: implement 11+ live commercial-safe disaster feed normalizers and SQLite store"`

---

### Task 3: Desktop FastAPI Server, Brief Exporter & Desktop Launcher

**Files:**
- Create: `server/app.py`, `launch_app.bat`, `scripts/create_shortcut.ps1`
- Test: `tests/test_api_and_snapshot.py`

**Interfaces:**
- Consumes: `server/store.py`, `server/feeds.py`, `server/taxonomy.py`, `data/baseline_hazards.json`
- Produces: HTTP endpoints on `127.0.0.1:4890`:
  - `GET /api/health` -> `{"status": "ok", "count": int, "last_sync": str}`
  - `GET /api/hazards` (query: `domain`, `categories`, `severity`, `window_hours`, `q`, `lat`, `lon`, `radius_km`) -> `{"hazards": [...], "counts": {...}, "synced_at": str}`
  - `POST /api/sync` -> refreshes feeds and returns summary
  - `GET /api/feeds/status` -> `{"feeds": [...]}`
  - `GET /api/checklists` -> `{"checklists": ...}`
  - `POST /api/brief` -> `{"markdown": str, "share_text": str, "json": dict}`

- [ ] **Step 1: Write failing API tests in `tests/test_api_and_snapshot.py`**
  Use `fastapi.testclient.TestClient` to assert `/api/health` returns `200`, `/api/hazards?domain=non_natural` filters strictly to `"non_natural"`, `/api/hazards?lat=35.6&lon=140.5&radius_km=50` returns distance-filtered matches with computed `distance_km`, and `/api/brief` emits valid Markdown + Telegram/WhatsApp share text.

- [ ] **Step 2: Run tests to verify they fail**
  Run: `uv run pytest tests/test_api_and_snapshot.py -v`
  Expected: FAIL (`ModuleNotFoundError: No module named 'server.app'`).

- [ ] **Step 3: Implement `server/app.py`, `launch_app.bat`, and `scripts/create_shortcut.ps1`**
  Serve `web/` static files at `/` (loading baseline snapshot immediately on boot so startup is instantaneous while kicking off async background live refresh + 5-min loop). Write `launch_app.bat` checking port `4890` and opening Chrome `--app=http://127.0.0.1:4890`. Write `create_shortcut.ps1` creating `C:\Users\aakwa\Desktop\Global Disaster Command.lnk` with `WindowStyle = 7` (strictly no `.vbs`).

- [ ] **Step 4: Run tests, create shortcut, and verify**
  Run: `uv run pytest -v` and `powershell -ExecutionPolicy Bypass -File scripts/create_shortcut.ps1`
  Expected: All pytest suites PASS; `.lnk` exists on `C:\Users\aakwa\Desktop\Global Disaster Command.lnk`.

- [ ] **Step 5: Commit**
  Commit: `git add server/app.py launch_app.bat scripts/create_shortcut.ps1 tests/test_api_and_snapshot.py && git commit -m "feat: add FastAPI desktop server, consultant brief API, and Windows launcher"`

---

### Task 4: Interactive 3D WebGL Globe & Dual-Mode Citizen/Consultant UI (`web/`)

**Files:**
- Create: `web/index.html`, `web/css/styles.css`, `web/js/vendor/three.min.js`, `web/js/vendor/topojson-client.min.js`, `web/js/vendor/countries-110m.json`, `web/js/globe_engine.js`, `web/js/data_client.js`, `web/js/share_and_ads.js`, `web/js/app.js`
- Test: `tests/e2e_desktop.mjs`

**Interfaces:**
- Consumes: `server/app.py` (`/api/*`) on Desktop, `./hazards.json` / `./baseline_hazards.json` on Web Preview, `window.AegisNative` bridge on Android
- Produces:
  - `AegisGlobeCanvas` (`setHazards(list)`, `setUserLocation(lat, lon, radiusKm)`, `flyTo(lat, lon, zoom)`, `getZoomState()`, WebGL + 2D Canvas fallback)
  - `AegisDataClient` (`loadHazards()`, `filterHazards(state)`, `evaluateProximity(hazards, userPos, radiusKm, minSeverity)`, `playSirenTone()`, `stopSirenTone()`)
  - `AegisShare` (`shareWhatsApp(hazard)`, `shareTelegram(hazard)`, `copyConsultantBrief(hazards)`)

- [ ] **Step 1: Download/vendor `three.min.js`, `topojson-client.min.js`, and `countries-110m.json` locally into `web/js/vendor/`**
  Verify all three local vendor files exist and are non-empty so offline desktop & Android APK work with zero CDN dependency.

- [ ] **Step 2: Build `web/js/globe_engine.js` (`AegisGlobeCanvas`)**
  Implement 3D Earth sphere with procedural day/night shading, Natural Earth coastline/country line loops from `countries-110m.json`, atmospheric rim glow, zoom-reactive spatial clustering (orbital cluster badges splitting into individual category markers + severity pulse rings as camera zooms closer), GPS beacon + radius dome, click hit-testing, antimeridian (`±180°`) safe projection, and automatic `2D Canvas` fallback when WebGL context is unavailable.

- [ ] **Step 3: Build `web/js/data_client.js`, `web/js/share_and_ads.js`, `web/index.html`, `web/css/styles.css`, and `web/js/app.js`**
  Implement:
  - **Citizen Guard vs. Consultant Command** dual-mode layout (`Citizen`: GPS safety status banner, Watchlist Saved Family Locations + radius alerts, Survival Checklists, Siren Test button, WhatsApp/Telegram SOS; `Consultant`: Natural/Non-Natural multi-facet filter tree across all 19 subcategories, GDACS exposure & GLIDE telemetry, Feed Health drawer, Consultant Situation Brief Markdown/JSON export, and Simulate GPS Coordinate pin-dropper).
  - **In-browser GPS Proximity Alert Overlay + Web Audio Siren** on Desktop/Web when simulated or live GPS enters a hazard radius.
  - **Clean responsive mobile drawer/bottom-sheet layout (`360×800`)** leaving space for Android's native bottom footnote container.

- [ ] **Step 4: Run headless Playwright/Browser visual & functional check (`tests/e2e_desktop.mjs`) on Desktop (`1280×800`) and Mobile (`360×800`)**
  Assert zero console/page errors, Natural/Non-Natural filter counts update live, 0-result filter doesn't crash globe, antimeridian (`±180°`) marker coordinates stay finite, Consultant brief exports, GPS proximity simulator triggers full-screen alert + siren audio state, and both viewports render cleanly with zero clipped controls.

- [ ] **Step 5: Commit**
  Commit: `git add web/ tests/e2e_desktop.mjs && git commit -m "feat: build 3D zoomable globe UI with dual Citizen/Consultant modes, GPS simulator, and share tools"`

---

### Task 5: Native Android Emergency Core (GPS Foreground Service, Lockscreen Siren `AlertActivity`, SQLite, Native Share)

**Files:**
- Create: `android/settings.gradle`, `android/build.gradle`, `android/gradle.properties`, `android/app/build.gradle`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/raw/siren_alarm.wav`, `android/app/src/main/res/values/strings.xml`, `android/app/src/main/res/values/styles.xml`, `android/app/src/main/res/mipmap-*/ic_launcher*.png`, `android/app/src/main/java/com/aegisglobe/disastercommand/HazardDatabaseHelper.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/FeedSyncClient.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/HazardMonitorService.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/BootReceiver.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/AlertActivity.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/ShareBridge.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/ProximityEvaluator.java`
- Test: `android/app/src/test/java/com/aegisglobe/disastercommand/ProximityAndAlertLogicTest.java`

**Interfaces:**
- Produces in `ProximityEvaluator.java`:
  - `public static double haversineKm(double lat1, double lon1, double lat2, double lon2)`
  - `public static AlertDecision evaluate(List<HazardRecord> hazards, double gpsLat, double gpsLon, double gpsRadiusKm, List<WatchlistLocation> watchlist, String minSeverity, boolean sirenForWatchlist, Set<String> alertedIds)`
- Produces in `HazardDatabaseHelper.java`: SQLite persistence for `hazards_cache`, `watchlist_locations`, `alerted_events`, and `guard_settings`.
- Produces in `HazardMonitorService.java`: Android 14 Foreground Service (`location|dataSync`), polling `LocationManager` (GPS + Network fallback, zero Play Services dependency) & `FeedSyncClient` every 3–5 minutes when armed.

- [ ] **Step 1: Generate synthesized `siren_alarm.wav` and app launcher mipmap icons**
  Run Python/Node helper script to synthesize a clean dual-tone `880Hz/1320Hz` civil defense WAV (`res/raw/siren_alarm.wav`) and generate launcher icons.

- [ ] **Step 2: Write `ProximityEvaluator.java` + failing JUnit tests in `ProximityAndAlertLogicTest.java`**
  Test:
  1. Authoritative hazard inside live GPS radius fires `TRIGGER_FULL_SCREEN_SIREN`.
  2. News-sourced (`sirenEligible = false`) item inside GPS radius NEVER triggers siren.
  3. Already-dismissed ID in `alertedIds` suppresses repeat siren (`NONE`).
  4. Distant Watchlist location match fires `TRIGGER_NOTIFICATION` (or siren only if `sirenForWatchlist == true`).
  5. Null/unavailable GPS location falls back gracefully without crashing.

- [ ] **Step 3: Implement Gradle config, `AndroidManifest.xml`, SQLite helper, `FeedSyncClient.java`, `HazardMonitorService.java`, `BootReceiver.java`, `AlertActivity.java`, and `ShareBridge.java`**
  Configure `<uses-feature android:name="android.hardware.location.gps" android:required="false" />`, Android 14 Foreground Service permissions, `USE_FULL_SCREEN_INTENT` + `ACCESS_NOTIFICATION_POLICY` prompt support, `AlertActivity` lockscreen override (`MediaPlayer` with `USAGE_ALARM`, SOS vibration, Dismiss / WhatsApp / Telegram / Checklist actions, zero ads), and `ShareBridge` targeting `com.whatsapp` and `org.telegram.messenger`.

- [ ] **Step 4: Run JUnit tests & compile Android Java classes**
  Run Gradle unit tests (`.\gradlew.bat testReleaseUnitTest` or JDK `javac` test runner against JUnit if offline).
  Expected: All 5 `ProximityAndAlertLogicTest` cases PASS.

- [ ] **Step 5: Commit**
  Commit: `git add android/ && git commit -m "feat: implement native Android GPS foreground monitor, lockscreen siren, SQLite cache, and share intents"`

---

### Task 6: Android `MainActivity`, Native Footnote `AdFooterController`, Signed Release APK Build & Verification

**Files:**
- Create: `android/app/src/main/java/com/aegisglobe/disastercommand/AdFooterController.java`, `android/app/src/main/java/com/aegisglobe/disastercommand/MainActivity.java`, `scripts/build_android_release.ps1`
- Output: `store-release/AegisGlobe-v1.0.0-release.apk`

**Interfaces:**
- Consumes: `web/` synced into `android/app/src/main/assets/www/`, `data/baseline_hazards.json`, `HazardDatabaseHelper`, `HazardMonitorService`, `ShareBridge`, remote `monetization-config.json`
- Produces:
  - `@JavascriptInterface AegisNative`: `getOfflineOrLiveHazards()`, `getCurrentLocation()`, `armGuard(radiusKm, minSeverity, dndOverride, sirenForWatchlist)`, `disarmGuard()`, `testFullScreenSiren()`, `saveWatchlist(json)`, `getWatchlist()`, `shareToApp(target, text)`, `openSystemNotificationSettings()`
  - Bottom-anchored native `50–60dp` `AdFooterController` (native AdMob `AdView` when Play Services present + AdMob active in remote config; AADS `320×50` / safety sponsor footer fallback on Day 1 and Fire OS—zero AdMob-in-WebView, zero interstitials).

- [ ] **Step 1: Implement `AdFooterController.java` and `MainActivity.java`**
  Wire edge-to-edge dark Material theme, runtime permission handler (`ACCESS_FINE_LOCATION`, `POST_NOTIFICATIONS`, optional DND policy access), WebView hardware-accelerated viewport stacked cleanly ABOVE the `56dp` native `FrameLayout` footer ad container, and full `@JavascriptInterface` bridge. Guard `MobileAds` / `AdView` calls behind Google Play Services availability check so Amazon Fire OS never throws `NoClassDefFoundError` or crashes.

- [ ] **Step 2: Write `scripts/build_android_release.ps1` and generate non-debug RSA release keystore outside Git**
  Sync `web/` + `data/baseline_hazards.json` -> `android/app/src/main/assets/www/`, build signed release APK via Gradle (`assembleRelease`) — with clean `aapt2 + javac + d8 + zipalign + apksigner` fallback if needed — using `~/.android/aegisglobe-release.jks`, and copy verified APK to `store-release/AegisGlobe-v1.0.0-release.apk`.

- [ ] **Step 3: Build & verify Release APK signature and manifest badging**
  Run: `powershell -ExecutionPolicy Bypass -File scripts/build_android_release.ps1`
  Verify: `apksigner verify --verbose --print-certs store-release/AegisGlobe-v1.0.0-release.apk` passes v2+v3 (`Verifies: true`), and `aapt2 dump badging` confirms `com.aegisglobe.disastercommand`, `minSdkVersion:'24'`, `targetSdkVersion:'34'`, and GPS `uses-feature` non-required.

- [ ] **Step 4: Commit**
  Commit: `git add android/ scripts/build_android_release.ps1 && git commit -m "feat: add MainActivity, native footnote AdFooterController, and signed release APK pipeline"`

---

### Task 7: Store Graphics, Public GitHub Pages + 15-Min Scheduled Feed Action, and Privacy/Ad Config

**Files:**
- Create: `docs/index.html`, `docs/privacy-policy.html`, `docs/app-ads.txt`, `docs/monetization-config.json`, `docs/hazards.json`, `.github/workflows/sync-hazards.yml`, `scripts/generate_store_graphics.mjs`, `store-release/graphics/*`

- [ ] **Step 1: Mirror `web/` to `docs/` and author `privacy-policy.html`, `app-ads.txt`, and `monetization-config.json`**
  - `app-ads.txt`: `google.com, pub-7832810596709340, DIRECT, f08c47fec0942fa0`
  - `privacy-policy.html`: Explicitly covers on-device GPS location processing for hazard proximity alerts, optional Google AdMob / AADS banner disclosure, and zero personal data server storage.

- [ ] **Step 2: Create `.github/workflows/sync-hazards.yml`**
  Schedule cron `*/15 * * * *` + `workflow_dispatch` running `uv run python -m server.sync_snapshot --out docs/hazards.json --baseline data/baseline_hazards.json` and committing changes cleanly.

- [ ] **Step 3: Generate exact-pixel store graphics & real UI screenshots (`store-release/graphics/`)**
  Generate `icon-512x512.png`, `icon-114x114.png`, `feature-graphic-1024x500.png`, `amazon-banner-1280x720.png`, and capture 4 authentic `1080×1920` phone screenshots from the running app (Globe Command View, Citizen GPS Guard + Footnote Ad, Consultant Natural/Non-Natural Filter & Brief, and Full-Screen Emergency Alert Screen).

- [ ] **Step 4: Push public repo `CryptoPrince9/aegisglobe-disaster-command`, enable GitHub Pages, trigger Action & publish GitHub Release**
  Use `gh repo create CryptoPrince9/aegisglobe-disaster-command --public --source=. --push`, activate GitHub Pages on `docs/` (`main`), run the workflow manually (`gh workflow run sync-hazards.yml`), publish `store-release/AegisGlobe-v1.0.0-release.apk` via `gh release create v1.0.0`, and verify HTTP 200 on `index.html`, `hazards.json`, `privacy-policy.html`, `app-ads.txt`, and `monetization-config.json`.

- [ ] **Step 5: Commit any generated metadata updates**

---

### Task 8: Live Ad Units & Multi-Store Publishing (Amazon Appstore, Uptodown, AdMob, AADS)

**Files:**
- Modify: `docs/monetization-config.json`, `android/app/src/main/res/values/strings.xml` (only if updating new AdMob App ID / Banner Unit ID and rebuilding final `v1.0.0` APK before upload)

- [ ] **Step 1: Create/verify live AADS `320×50` unit and Google AdMob Android App + Banner Unit via `browser` subagent**
  Launch `browser` subagent inside the persistent browser profile:
  1. Check `https://aads.com` (`User #519421`) -> create dedicated `320×50` unit for `https://cryptoprince9.github.io/aegisglobe-disaster-command/` (family-safe filters, USDT wallet `0x32C2c16b8821dE40F1d71FB67b050542F87f58F8`).
  2. Check `https://admob.google.com` (`pub-7832810596709340`) -> add Android app **AegisGlobe: Disaster Command** (not yet listed -> obtain real AdMob Android App ID + single **Adaptive Banner** Unit ID for footnote ads).
  3. If new AdMob IDs are issued, update `AndroidManifest.xml` / `AdFooterController.java` + `docs/monetization-config.json`, rebuild & re-sign `store-release/AegisGlobe-v1.0.0-release.apk`, and update GitHub Release + Pages.

- [ ] **Step 2: Submit to Amazon Appstore via `browser` subagent**
  Stage `AegisGlobe-v1.0.0-release.apk` + graphics in browser uploads sandbox; navigate to `https://developer.amazon.com/apps-and-games/console` in persistent profile (pausing cleanly for the user ONLY if Amazon prompts for login/2FA). Create new Android app, set Free pricing, **exclude Israel, Palestine, and Ethiopia**, upload APK, icons (`114×114`, `512×512`), `amazon-banner-1280x720.png`, screenshots, privacy policy URL, and submit.

- [ ] **Step 3: Submit to Uptodown Developers Console via `browser` subagent**
  Navigate to `https://www.uptodown.dev` (`CryptoPrince9`), submit new Android app highlighting genuine native Android GPS foreground alarm, lockscreen `AlertActivity`, SQLite offline store, and native Share intents (so it passes Uptodown's non-WebView criteria), excluding Israel/Palestine/Ethiopia where region controls apply.

- [ ] **Step 4: Final End-to-End Verification & User Summary**
  Verify Desktop shortcut + server (`/api/health`, `/api/hazards`), GitHub Pages URLs (`200 OK`), APK verification (`apksigner verify`), and report exact verified store submission statuses & screenshots.
