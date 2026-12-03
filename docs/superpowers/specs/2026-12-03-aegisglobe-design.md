# Design Document: AegisGlobe — Worldwide Disasters Command Center (Desktop & Android)

## 1. Intent & Why
Build a unified, real-time **Worldwide Disasters Command Center** serving two distinct audiences from one system:
1. **Ordinary Citizens (Personal Safety & Preparedness):** A reliable early-warning sentinel that monitors active hazards against the user's **live GPS location** (plus saved family locations), triggers an unmistakable **audible siren + full-screen lockscreen takeover (`AlertActivity`)** when a severe hazard enters their radius, provides **offline survival checklists**, and enables **one-tap Telegram & WhatsApp alerts** ("I'm safe" or GPS-pinned hazard alert).
2. **Professionals, Strategy & Disaster Management Consultants (Command Mode):** A full Common Operating Picture (COP) combining the strengths of **PDC Disaster Alert** (impact & population exposure modeling), **GDACS** (Red/Orange/Green severity triage), **Zoom Earth** (fluid 3D spatial zooming and storm/fire tracking), **ReliefWeb** (humanitarian declarations & GLIDE briefings), and **World Monitor** (Natural vs. Non-Natural multi-domain OSINT matrix with transparent source provenance).

The product ships as two synchronized versions:
- **Desktop Edition:** A local `uv` Python/FastAPI live telemetry hub + interactive 3D WebGL Globe stored at `D:\Antigravity\scratch\global-disaster-command` with a Desktop `.lnk` launcher.
- **Android Edition:** A free, store-compliant Android app (`minSdk 24`, `targetSdk 34`) built locally via Gradle + Android 34 SDK with genuine native Android emergency services (Foreground GPS Guard Service, lockscreen full-screen siren `AlertActivity`, SQLite offline database, native Telegram/WhatsApp Share Intents, and a strictly non-intrusive **footnote banner ad**), published for `$0` to **Amazon Appstore**, **Uptodown**, and **GitHub Releases / Pages**.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- **Interactive Zoomable 3D Globe:** Hardware-accelerated 3D Earth (`Three.js` / `Globe.gl` WebGL, with graceful 2D Canvas fallback on older Fire OS / software GPUs) featuring orbital-to-local zooming, dynamic marker clustering that splits into individual hazard pins on zoom, severity pulse rings, GPS danger-radius dome, day/night terminator, and click/tap fly-to focus.
- **Complete Natural vs. Non-Natural Taxonomy & Filters:**
  - **Natural Disasters:** Earthquakes & Tsunamis, Floods & Flash Floods, Wildfires & Bushfires, Heat Waves & Cold Extremes, Tornadoes & Severe Storms, Tropical Cyclones / Hurricanes, Blizzards & Winter Storms, Volcanic Eruptions, Droughts, Landslides & Avalanches, Space Weather / Solar Storms.
  - **Non-Natural / Human-Induced Disasters:** Industrial & Chemical Accidents, Nuclear / Radiological Alerts, Oil Spills & Maritime Incidents, Major Grid & Power Outages, Cyber & Telecom Disruptions, Transport Disasters (Aviation / Rail), Armed Conflict & Civil Unrest Emergencies, Structural / Urban Fire Emergencies.
  - Multi-facet filters: Domain (`All` / `Natural` / `Non-Natural`), Subcategory chips, Severity (`Red`, `Orange`, `Yellow`, `Green`), Time Window (`6h`, `24h`, `7d`, `30d`), Distance from GPS, Source Feed, and Country/City Search.
- **GPS Proximity Guard with Sound & Full-Screen Alert:**
  - Configurable radius (`25 km`, `50 km`, `100 km`, `250 km`, `500 km`), severity threshold, and quiet-hours override.
  - **Android Real-Time Foreground Guard (`HazardMonitorService`):** Polls Android's native `LocationManager` GPS (no Google Play Services required) + feeds every **3–5 minutes** while displaying the required persistent `"AegisGlobe Guard Active"` status-bar notification. When a new authoritative hazard enters the user's radius, launches native **`AlertActivity`** (`setShowWhenLocked`, `setTurnScreenOn`, `USE_FULL_SCREEN_INTENT`), optionally requesting system DND override (`ACCESS_NOTIFICATION_POLICY`) for `Red` emergencies, playing a loud alarm via `MediaPlayer` (`USAGE_ALARM`) + SOS vibration, with oversized buttons to **Silence & Dismiss**, **Share SOS (WhatsApp/Telegram)**, or **Open Survival Checklist**.
  - **Desktop:** Browser Geolocation + Consultant "Simulate GPS Pin" mode with Web Audio API siren + full-screen red tactical alert overlay.
- **Dual Mode UX (`Citizen Guard` vs. `Consultant Command`):**
  - **Citizen Guard Mode:** Uncluttered safety HUD showing live GPS safety status, distance to nearest hazard, Saved Family Locations watchlist, interactive survival checklists, and big WhatsApp / Telegram share buttons.
  - **Consultant Command Mode:** Full tactical HUD adding GDACS exposure estimates, GLIDE/event IDs, multi-feed provenance badges, regional cluster analytics, feed latency monitor, and one-click **Executive Situation Brief Export** (Markdown / JSON / WhatsApp / Telegram).
- **11+ Verified Commercial-Safe Feeds + Full Android/Web Parity:**
  - Desktop's `uv` Python server and a **$0 scheduled GitHub Action (every 15 minutes)** on public repo `CryptoPrince9/aegisglobe-disaster-command` run the exact same normalizer to publish `hazards.json` to GitHub Pages—giving **Android, Desktop, and the live Web Preview 100% feed parity** without CORS errors or heavy mobile battery drain. Android ALSO keeps direct native HTTP fallback to `USGS`, `GDACS`, `NASA EONET`, and `NOAA NWS` if GitHub Pages is unreachable, plus a bundled offline baseline snapshot.
- **Footnote-Only Ad Monetization (Android):**
  - Free app monetized exclusively via a persistent **50–60 dp bottom footnote banner** (`AdFooterContainer`)—zero interstitial popups, zero rewarded walls, zero blocked emergency controls.
  - Compiled with **native Google AdMob `AdView` (`play-services-ads`)** in a native bottom `FrameLayout` (NEVER inside a WebView), safely guarded by a Play Services runtime check and controlled via GitHub Pages `monetization-config.json` + `app-ads.txt` (`pub-7832810596709340`) so **AADS (`User #519421`, `320×50`)** fills the footer on Day 1 (and on Fire OS tablets without Play Services) until Amazon Appstore approves the listing and AdMob switches on.

### Non-Goals
- No paid subscriptions, login walls, or monthly-cost cloud servers (`$0` operating cost).
- No non-commercial-only free endpoints (excluding Open-Meteo free tier because the app runs ads).
- No iOS App Store build or Windows `.msi` installer in v1 (Desktop uses local server + Chrome `--app` `.lnk`).

### Anti-Goals
- **No bare WebView wrapper APK:** Android implements real native Foreground GPS monitoring, native lockscreen `AlertActivity`, native SQLite offline storage, native Share intents, and native AdMob/footnote layout to pass Uptodown and Amazon review.
- **No false midnight sirens from news headlines:** Keyword-matched Non-Natural news alerts (`BBC`, `Al Jazeera`, `Sky News`) are display & briefing only—never triggering automatic sirens.
- **No ads over active emergencies:** `AlertActivity` (the emergency siren screen) contains zero ads.
- **No excluded regions:** Strictly exclude Israel, Palestine (West Bank/Gaza/oPt), and Ethiopia from store distribution settings.

---

## 3. Constraints & Environment
- **Project Storage:** Physical folder `D:\Antigravity\scratch\global-disaster-command` + NTFS Directory Junction `C:\Users\aakwa\.gemini\antigravity\scratch\global-disaster-command`.
- **Desktop Launcher:** `C:\Users\aakwa\Desktop\Global Disaster Command.lnk` -> `cmd.exe /c "D:\Antigravity\scratch\global-disaster-command\launch_app.bat"` (`WindowStyle = 7`; zero `.vbs`/`wscript.exe`).
- **Toolchain:** JDK 17, `D:\Android\Sdk` (`android-34`, `build-tools/34.0.0`, `platform-tools/adb.exe`), Node 24, `uv`, `gh` CLI (`CryptoPrince9`).
- **Store Accounts:** Persistent browser profile reuses active sessions for **Amazon Appstore**, **Uptodown (`CryptoPrince9`)**, **Google AdMob (`pub-7832810596709340`)**, and **AADS (`User #519421`)**, pausing only if login or Amazon 2FA requires manual confirmation.

---

## 4. Approaches Considered & Selected Architecture
- **Approach 1 (Selected by User):** Shared Python Live Feed Normalizer (Desktop server + GitHub Actions `hazards.json` mirror) + 3D WebGL Globe UI (`Three.js` / `Globe.gl` + 2D Canvas fallback) + Native Android Gradle/Java shell (`minSdk 24 / targetSdk 34`) with Foreground GPS Guard, Full-Screen Siren `AlertActivity`, SQLite cache, native Share Intents, and native AdMob / AADS footnote `AdFooterContainer`.
- **Approach 2 (Rejected):** Expo / React Native (`expo-gl` + `react-native-google-mobile-ads`) — heavier APK (~40–60 MB), fragile WebGL on low-end Android devices, still requires custom native Java for lockscreen siren takeover.
- **Approach 3 (Rejected):** Separate pure Kotlin OpenGL ES globe + separate Rust/Tauri Desktop — doubles development and risks Desktop/Android divergence.

---

## 5. Technical Design Details

### 5.1 Live Commercial-Safe Data Feeds & Normalization Schema
All feeds normalize into a unified `HazardEvent` object (`id`, `domain`: `"natural" | "non_natural"`, `category`, `subcategory`, `title`, `summary`, `lat`, `lon`, `severity`: `"red" | "orange" | "yellow" | "green"`, `severity_score`, `radius_km`, `magnitude_or_metric`, `population_exposed`, `country`, `region`, `source_name`, `source_url`, `glide_id`, `published_at`, `updated_at`, `provenance`: `"LIVE" | "CACHED"`).

**Verified HTTP 200 Zero-Key Feeds:**
1. **USGS Earthquake Feed** (`earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_day.geojson` + `significant_month.geojson`)
2. **GDACS UN/EU Multi-Hazard API** (`gdacs.org/gdacsapi/api/events/geteventlist/SEARCH?eventlist=EQ;TC;FL;VO;DR;WF&alertlevel=Green;Orange;Red`)
3. **NASA EONET v3** (`eonet.gsfc.nasa.gov/api/v3/events?status=open` — including `manmade`, `wildfires`, `severeStorms`, `floods`, `snow`, `tempExtremes`, `volcanoes`, `landslides`, `drought`)
4. **NOAA NWS Active Alerts** (`api.weather.gov/alerts/active?status=actual` — Tornado, Flash Flood, Blizzard, Excessive Heat, Extreme Wind)
5. **NOAA NHC & Tsunami** (`nhc.noaa.gov/CurrentStorms.json`, `tsunami.gov/events/xml/PAAQAtom.xml`)
6. **Smithsonian Global Volcanism Program** (`volcano.si.edu/news/WeeklyVolcanoRSS.xml`)
7. **MeteoAlarm Europe** (`feeds.meteoalarm.org/feeds/meteoalarm-legacy-rss-europe`)
8. **NOAA Space Weather** (`services.swpc.noaa.gov/products/alerts.json`)
9. **ReliefWeb UN OCHA RSS** (`reliefweb.int/disasters/rss.xml` + `reliefweb.int/updates/rss.xml`)
10. **Cloudflare Status & CISA KEV** (`cloudflarestatus.com/api/v2/summary.json`, `cisa.gov/sites/default/files/feeds/known_exploited_vulnerabilities.json`)
11. **Global Non-Natural News Geo-Matcher** (`BBC World`, `Al Jazeera`, `Sky News` RSS matched against industrial/chemical, nuclear, oil/maritime, power grid, transport, and conflict taxonomy using a bundled 500+ global city/port/country gazetteer with SHA-256 deduplication; display & Consultant-briefing only).

### 5.2 Dual-Mode 3D Globe & Watchlist System
- **3D Globe Interaction:** Zoom-reactive clustering splits regional cluster badges into individual hazard icons and blast/impact rings as the camera zooms in. Day/night lighting terminator, hover tooltips, smooth camera fly-to, and pulsing GPS danger-radius dome.
- **Watchlist Model *(Settled Call)*:** Supports **Saved Locations / Family Pins** (city/coordinate + radius, e.g., `"Cairo – 50 km"`) and **Starred Hazard Events**.
  - **Live Device GPS proximity match** (authoritative feeds) -> fires **Full-Screen Loud Siren (`AlertActivity`)**.
  - **Distant Saved Location match** -> fires a **High-Priority Push Notification** (never waking the user with a loud midnight siren for a distant city unless they manually enable "Siren for Saved Locations").
- **Telegram & WhatsApp Sharing:** One-tap share from any hazard drawer, Situation Brief, or `AlertActivity` SOS screen using native Android `Intent.ACTION_SEND` (`com.whatsapp` / `org.telegram.messenger` / fallback sharesheet) on Android and `wa.me` / `t.me/share` deep links on Desktop.

### 5.3 Android Architecture (`android/` — Gradle Project, `minSdk 24 / targetSdk 34`)
- **Manifest Hardware & Store Compatibility *(Settled Call)*:** `<uses-feature android:name="android.hardware.location.gps" android:required="false" />` + native Android `LocationManager` (GPS + Network provider, zero dependency on Google Play Services) + WebGL-to-2D-Canvas automatic fallback so the APK works reliably on **standard Android phones AND passes Amazon Fire OS tablet verification**.
- **Core Native Classes:**
  - `MainActivity.java`: Edge-to-edge host managing permissions (`ACCESS_FINE_LOCATION`, `POST_NOTIFICATIONS`, optional `ACCESS_NOTIFICATION_POLICY` DND bypass for Red alerts), WebGL/Canvas globe viewport above a native `50–60dp` `AdFooterContainer`, and `@JavascriptInterface` (`AegisNative`).
  - `HazardMonitorService.java`: Real-time Android 14 Foreground Service (`foregroundServiceType="location|dataSync"`) polling `LocationManager` + GitHub Pages `hazards.json` (with direct USGS/GDACS/EONET/NOAA fallback) every 3–5 minutes when armed, caching to SQLite and logging alerted event IDs to prevent duplicate triggers.
  - `BootReceiver.java`: Posts an actionable notification prompting one-tap Guard re-arm after device reboot (respecting Android 14 background foreground-service restrictions).
  - `AlertActivity.java`: Lockscreen-capable full-screen emergency alarm (`FLAG_SHOW_WHEN_LOCKED`, `FLAG_TURN_SCREEN_ON`, `USE_FULL_SCREEN_INTENT`), playing bundled dual-tone `res/raw/siren_alarm.wav` via `MediaPlayer` (`USAGE_ALARM`) + SOS vibration, with **Silence & Dismiss**, **WhatsApp/Telegram SOS**, and **Survival Checklist** controls. Zero ads on this screen.
  - `HazardDatabaseHelper.java`: Native SQLite store for cached hazards, saved family watchlist locations, alerted event deduplication, and offline survival checklists.
  - `AdFooterController.java`: Strictly bottom-anchored footnote ad controller: renders native Google AdMob `AdView` (`play-services-ads`) when Google Play Services is available and AdMob is switched active in remote `monetization-config.json`; otherwise renders a dedicated `320×50` AADS footnote slot (Day-1 launch + Fire OS compatibility).
- **Release Signing:** Non-debug 27-year RSA keystore stored outside Git at `~/.android/aegisglobe-release.jks`.

### 5.4 Desktop Architecture (`server/` + `launch_app.bat`)
- `uv` Python/FastAPI backend (`server/app.py`) running on `http://127.0.0.1:4890`, polling all 11+ feeds concurrently via `httpx`, persisting SQLite snapshot cache, serving `/api/hazards`, `/api/feeds/status`, `/api/brief/export`, `/api/checklists`, and static `web/` assets.
- `launch_app.bat` starts `uv run uvicorn server.app:app --port 4890` silently if free and opens Chrome `--app=http://127.0.0.1:4890`, linked from `C:\Users\aakwa\Desktop\Global Disaster Command.lnk`.

### 5.5 Store Assets, GitHub Hosting & Submission
- Public GitHub repo `CryptoPrince9/aegisglobe-disaster-command` hosting GitHub Pages (`index.html`, `hazards.json` updated every 15 min via GitHub Actions, `privacy-policy.html`, `app-ads.txt`, `monetization-config.json`) + signed `.apk` on GitHub Releases.
- Programmatic store graphics (`512×512`, `114×114`, `1024×500`, `1280×720`, 4 `1080×1920` screenshots).
- Browser-agent submission to **Amazon Appstore** and **Uptodown** (with Israel, Palestine, and Ethiopia unchecked), plus registering the new app & banner unit in Google AdMob (`pub-7832810596709340`) and AADS (`User #519421`).

---

## 6. Calls Settled & What's Left to the Builder

### Calls Made (Review & Correct If Needed)
1. **Question #2 (Device Targeting & Footnote Ad SDK):** Built with Play-Services-free Android `LocationManager` GPS (`required="false"`) + WebGL-to-2D-Canvas fallback so it works on all Android phones and Amazon Fire OS tablets without crashing, AND compiled with **native Google AdMob `AdView` SDK in v1** alongside an **AADS Day-1 fallback** controlled remotely by `monetization-config.json` (never placing AdMob inside a WebView).
2. **Question #3 (Feed Parity — Plain Summary):** Chose **Option A (Free 15-min GitHub Actions `hazards.json` mirror on a public `CryptoPrince9` repo)** so Android and the public web preview get the exact same 11+ Natural & Non-Natural disaster feeds as Desktop (industrial blasts, oil spills, cyber/grid outages, European storms, volcanoes) without mobile battery drain or browser blocking, while keeping direct fallback to USGS/GDACS/NASA/NOAA.
3. **Watchlist Behavior:** Watchlist stores **Saved Family Locations** + **Starred Events**; only **Live GPS proximity** fires the full-screen loud siren, while distant Saved Locations send high-priority notifications (unless user toggles sirens for Watchlist too).
4. **News RSS Siren Safety:** Keyword-matched Non-Natural news headlines are display & Consultant-briefing only—automatic sirens fire strictly from authoritative geo-located feeds.
5. **Brand & Commercial-Safe Feeds:** Named **AegisGlobe: Disaster Command** (`com.aegisglobe.disastercommand`), excluding Open-Meteo's non-commercial tier in favor of commercial-permitted USGS, GDACS, NASA, NOAA, MeteoAlarm, Smithsonian, ReliefWeb, Cloudflare, CISA, and News RSS.

### Left to the Builder
- Three.js / Globe.gl shader styling, zoom clustering thresholds, and 2D Canvas fallback rendering details.
- Synthesized dual-tone emergency siren waveform (`res/raw/siren_alarm.wav`).
- SQLite schema indexes, feed parsing edge cases, and automated unit / Playwright / ADB verification suites.
