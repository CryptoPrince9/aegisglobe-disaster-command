# AegisGlobe: Global Disasters Command Center

![AegisGlobe Preview](docs/og-preview.png)

**Open Live 3D Globe (Auto-Updates Every 15 Min):** https://cryptoprince9.github.io/aegisglobe-disaster-command/  
**Download Signed Android APK (v1.1.0, 3.08 MB, Zero Ad SDKs):** https://github.com/CryptoPrince9/aegisglobe-disaster-command/releases/latest  
**Product Hunt:** https://www.producthunt.com/products/aegisglobe

AegisGlobe is a free global disaster monitoring platform and native Android early-warning app. It combines a real-time 3D WebGL Earth view with 23 live official and news feeds covering 28 natural and human-induced crisis categories, running on a $0 GitHub Actions telemetry pipeline plus optional local FastAPI desktop mode.

## Two Built-In Modes

### 1. Citizen Guard (Personal & Family Safety)
- **Live GPS Proximity Guard (`25–500 km`):** Android runs a native Foreground Location Service (`LocationManager`, zero Google Play Services required) that polls active threats and triggers a lockscreen full-screen audible siren (`AlertActivity`) when an authoritative hazard enters your radius.
- **Saved Family Locations:** Watch distant cities where family members live and receive priority notifications without false midnight sirens.
- **Offline Survival Checklists:** Pre-bundled emergency action lists stored locally in SQLite so they stay readable when cell networks go down.
- **One-Tap SOS Sharing:** Send your live status or GPS-pinned hazard alerts straight to WhatsApp or Telegram.

### 2. Consultant Command (Emergency Management & OSINT)
- **28 Crisis Categories (14 Natural + 14 Non-Natural):**
  - *Natural:* Earthquakes, Tsunamis, Floods, Wildfires, Extreme Heat/Cold, Tornadoes & Severe Storms, Tropical Cyclones, Blizzards & Ice Storms, Volcanic Activity, Drought & Landslide, Space Weather, Epidemics & Pandemics, Hazardous Air Quality & Dust, Famine & Food Crises.
  - *Non-Natural:* Wars & Armed Conflict, Civil Wars & Insurgency, Civil Unrest & Riots, Terrorism & Security, Financial & Currency Crises, Supply Chain & Energy Shocks, Mass Displacement, Industrial & Chemical Accidents, Nuclear & Radiological Alerts, Oil & Maritime Incidents, Power Grid Failures, Cyber & Telecom Outages, Transport Disasters, Major Structural Fires.
- **23 Commercial-Safe Live Feeds:** USGS Earthquakes, GDACS (UN/EU), NASA EONET v3, NOAA NWS, NOAA NHC, NOAA Tsunami, NOAA SWPC Space Weather, Smithsonian Global Volcanism Program, MeteoAlarm Europe, ReliefWeb (UN OCHA), WHO Disease Outbreak News, CDC Travel Health, US State Dept Level 3–4 Advisories, UN Peace & Health, Cloudflare Status, CISA KEV, and geo-matched BBC / Al Jazeera / Sky / CNBC feeds.
- **Executive Situation Brief Export:** Export filtered multi-agency threat briefs as Markdown, JSON, or share directly to WhatsApp and Telegram with source provenance and GLIDE IDs.

## Privacy & Architecture

- **Zero ad SDKs / zero `AD_ID` permissions** in Android `v1.1.0` (`minSdk 24`, `targetSdk 34`), with automatic 2D Canvas fallback for devices without hardware WebGL.
- **Zero-cost live backend:** A scheduled GitHub Action refreshes `docs/hazards.json` every 15 minutes for web and mobile parity, while Android keeps direct fallback to USGS, GDACS, NASA EONET, and NOAA plus a local offline SQLite baseline.

## Install on Android or Run Desktop Edition

- **Android APK:** Download `AegisGlobe-v1.1.0-release.apk` from [GitHub Releases](https://github.com/CryptoPrince9/aegisglobe-disaster-command/releases/latest), or add `https://github.com/CryptoPrince9/aegisglobe-disaster-command` to [Obtainium](https://obtainium.imranr.dev/) for automatic updates.
- **Desktop FastAPI Server:**
  ```bash
  uv sync
  uv run uvicorn server.app:app --port 4890
  ```

## Privacy Policy

Read the privacy policy at https://cryptoprince9.github.io/aegisglobe-disaster-command/privacy-policy.html.
