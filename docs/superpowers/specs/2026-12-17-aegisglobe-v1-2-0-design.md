# AegisGlobe v1.2.0 — Humanitarian Intelligence, Native Android Shell & Store Compliance Design

**Date:** 2026-12-17
**Version Target:** `v1.2.0` (`versionCode 5`)
**Status:** Approved by user (`confirm. access amazon to see what went wring`)

## 1. Intent & Why

Two real-world signals drive `v1.2.0`:
1. **Humanitarian Coordinator Feedback:** Pairing **GDACS affected-population exposure** with **GLIDE IDs** in the Consultant Markdown brief enables coordinators to cross-reference cluster reports against UN OCHA / ReliefWeb updates without manual reconciliation, and adding **INFORM Risk Index** layers sharpens crisis prioritization.
2. **App Store Publication Blockers:**
   - **Uptodown (`1000990503`):** Rejected on Dec 11, 2026 for *"doesn't meet the minimum quality standards"* because `MainActivity` presented a single full-screen WebView wrapper.
   - **Amazon Appstore (`v1.1.1`):** Rejected on Dec 9, 2026 under *Amazon Content Policy*. Console audit revealed COPPA/child-directed collisions (`Target Audience` included `0–12` and `13–15` while `Advertisements = Yes`, `Location = Yes`, and `User Data Privacy = No`) plus an external WebView ad slot (`ad.a-ads.com`).

## 2. Goals, Non-Goals & Guardrails

### Goals
- Fix GDACS ingestion to merge `gdacs.org/xml/rss.xml` (`<gdacs:population>`, `<gdacs:vulnerability>`, `<gdacs:glide>`) with GDACS GeoJSON, and cross-link shared GLIDE IDs across GDACS and ReliefWeb/UN OCHA.
- Bundle official zero-key **EU DRMKC INFORM Risk Mid 2026** (`WorkflowId 515`, `191` countries across `INFORM`, `HA`, `VU`, `CC`) with live refresh helper, toggleable 3D globe + 2D fallback choropleth overlays, Inspector/Brief badges, and optional **Risk-Weighted Priority** sorting in Consultant Command.
- Upgrade Markdown & JSON Situation Briefs (server + client + native Android) to display population exposure, clickable OCHA/ReliefWeb GLIDE links, INFORM country scores, and a Humanitarian GLIDE & Exposure Cross-Reference Table.
- Upgrade the Android app into a genuine **4-tab native Android Command Shell** (`Globe`, native `Live Alerts`, native `Citizen Guard`, native `Checklists & Brief`) backed by SQLite, native LocationManager, Foreground Service, and native Share intents.
- Introduce Gradle flavors: `direct` (GitHub Release / Uptodown, cookie-free contextual AADS footnote) and `amazon` (Amazon Appstore, zero external ad URLs/WebView ads, native safety footer bar) + update Amazon App Setup to `16–17` & `18+` target audience and `Advertisements = No`.

### Non-Goals & Guardrails
- **Citizen Guard Safety Invariant:** INFORM scores MUST NEVER alter raw `severity` (`red`/`orange`/`yellow`/`green`), `severity_score`, or `siren_eligible` gating. Only official physical hazards (`official_hazard`/`cap_alert`) at Red/Orange trigger sirens.
- **Zero Paid/Keyed APIs & Zero Tracking SDKs:** All data remains zero-key open data; APK must retain zero `play-services-ads`, `AD_ID`, or `ACCESS_ADSERVICES_*` permissions.
- **Regional Store Exclusions:** Preserve Amazon & Uptodown exclusions for **Israel**, **Palestine / Palestinian Territory (Occupied)**, and **Ethiopia**.

## 3. Approaches Considered

### INFORM Risk Data Delivery
- **Option A (Live-only client fetch):** Fails offline and adds CORS/latency risk on startup.
- **Option B (Bundled offline JSON + optional sync refresh — SELECTED):** Ship `data/inform_risk.json` (`~18 KB`, `INFORM Risk Mid 2026`, keyed by ISO-3 with UN M49 numeric codes matching `countries-110m.json`), mirrored to `web/data/`, `docs/data/`, and Android `assets/www/data/`, plus `server/inform.py` live refresh helper. Works offline everywhere with zero runtime latency.

### Android Uptodown Quality Upgrade
- **Option A (Keep single WebView, tweak metadata):** Already rejected twice across AnatoFit and AegisGlobe.
- **Option B (4-Tab Native Android Command Shell — SELECTED):** Native bottom navigation switching between the 3D WebGL Globe and 3 pure-native Android screens (`Live Alerts` SQLite list + search/filter/detail modal, `Citizen Guard` native perimeter/watchlist/siren controls, `Checklists & Brief` 28 offline guides + native Markdown brief generator/exporter). Zero external UI library bloat; unmistakably native Android UX.

### Amazon Content Policy Mitigation
- **Option A (Resubmit same APK with metadata edits only):** Leaves `ad.a-ads.com` external ad WebView in bytecode while declaring `User Data Privacy = No`.
- **Option B (`direct` + `amazon` Gradle flavors + App Setup reconciliation — SELECTED):** `amazon` flavor compiles with `ENABLE_CONTEXTUAL_FOOTER_AD = false` and renders only the native public-safety footer bar (`Advertisements = No`), paired with `Target Audience = 16–17 & 18+` on Amazon Console. GitHub Pages and `direct` APK preserve cookie-free AADS `#2463487`.

## 4. Key Interfaces & Data Contracts

- `data/inform_risk.json` → `{ release, workflow_id, source, source_url, updated_at, countries: { ISO3: { name, num, risk, hazard, vulnerability, coping, class } } }`
- `server/inform.py`: `classify_inform_score(score)`, `load_inform_dataset(path)`, `lookup_inform_country(country, iso3="")`, `compute_risk_weighted_priority(severity_score, inform_risk, population_exposed=0)`, `fetch_inform_risk_dataset(client)`
- `server/feeds.py`: `parse_gdacs_rss(xml_text)` (extracts population, vulnerability, glide), `merge_gdacs_events(geojson_events, rss_events)`, `reconcile_glide_cross_references(events)`
- `web/js/globe_engine.js`: `globe.setInformOverlay(informData, layerKey)` (`"off"|"risk"|"hazard"|"vulnerability"|"coping"`), `globe.getInformOverlayState()`
- `web/js/data_client.js`: `loadInformData()`, `lookupInform(country)`, `computeRiskPriority(ev)`, `getOchaGlideUrl(glideId, sourceUrl)`
- Android `MainActivity.java`: 4 native tabs (`tab_globe`, `tab_alerts`, `tab_guard`, `tab_brief`) + `NativeAlertsTabView`, `NativeGuardTabView`, `NativeBriefTabView` + `HazardDatabaseHelper` DB v3 storing `population_exposed`.
