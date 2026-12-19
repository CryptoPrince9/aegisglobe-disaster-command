import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright-core";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, "..");

const CHROMIUM_CANDIDATES = [
  "C:\\Users\\aakwa\\AppData\\Local\\ms-playwright\\chromium-1223\\chrome-win64\\chrome.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe"
];

function findBrowserExecutable() {
  for (const p of CHROMIUM_CANDIDATES) {
    if (fs.existsSync(p)) return p;
  }
  throw new Error("No local Chromium/Chrome executable found in expected paths.");
}

function getFreePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.unref();
    srv.on("error", reject);
    srv.listen(0, "127.0.0.1", () => {
      const addr = srv.address();
      srv.close(() => resolve(addr.port));
    });
  });
}

async function waitForHealth(baseUrl, timeoutMs = 60000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const resp = await fetch(`${baseUrl}/api/health`);
      if (resp.ok) {
        const data = await resp.json();
        if (data && data.status === "ok" && data.count > 0) return data;
      }
    } catch (_err) {
      // Retry
    }
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`Timed out waiting for ${baseUrl}/api/health`);
}

function startServer(port, dbPath) {
  const env = {
    ...process.env,
    PYTHONUNBUFFERED: "1",
    AEGISGLOBE_DISABLE_BG_SYNC: "1",
    AEGISGLOBE_DB_PATH: dbPath
  };
  const venvPython = path.join(ROOT_DIR, ".venv", "Scripts", "python.exe");
  const cmd = fs.existsSync(venvPython) ? venvPython : "uv";
  const args = fs.existsSync(venvPython)
    ? ["-m", "uvicorn", "server.app:app", "--host", "127.0.0.1", "--port", String(port)]
    : ["run", "uvicorn", "server.app:app", "--host", "127.0.0.1", "--port", String(port)];
  const proc = spawn(cmd, args, {
    cwd: ROOT_DIR,
    env,
    stdio: ["ignore", "pipe", "pipe"],
    shell: false
  });
  let logs = "";
  proc.stdout.on("data", (d) => { logs += d.toString(); });
  proc.stderr.on("data", (d) => { logs += d.toString(); });
  return { proc, getLogs: () => logs };
}

function stopServer(proc) {
  return new Promise((resolve) => {
    if (!proc || proc.killed) return resolve();
    if (process.platform === "win32") {
      const killer = spawn("taskkill", ["/PID", String(proc.pid), "/T", "/F"], { stdio: "ignore" });
      killer.on("exit", () => resolve());
    } else {
      proc.kill("SIGTERM");
      proc.on("exit", () => resolve());
    }
  });
}

function attachTelemetryMonitors(page, baseUrl) {
  const consoleErrors = [];
  const pageErrors = [];
  const externalRequests = [];
  const failedRequests = [];

  page.on("console", (msg) => {
    if (msg.type() === "error") {
      consoleErrors.push(msg.text());
    }
  });
  page.on("pageerror", (err) => {
    pageErrors.push(err.message || String(err));
  });
  page.on("request", (req) => {
    const u = req.url();
    if (!u.startsWith(baseUrl) && !u.startsWith("data:") && !u.startsWith("blob:") && !u.startsWith("about:")) {
      externalRequests.push(u);
    }
  });
  page.on("requestfailed", (req) => {
    failedRequests.push(`${req.url()} (${req.failure()?.errorText || "failed"})`);
  });

  return { consoleErrors, pageErrors, externalRequests, failedRequests };
}

async function runDesktopSuite(browser, baseUrl) {
  const context = await browser.newContext({
    viewport: { width: 1280, height: 800 },
    permissions: []
  });
  const page = await context.newPage();
  const mon = attachTelemetryMonitors(page, baseUrl);

  // Stub window.open to avoid external tab popups during share validation
  await page.addInitScript(() => {
    window.__openedUrls = [];
    window.open = (url) => {
      window.__openedUrls.push(String(url));
      return { closed: false };
    };
  });

  await page.goto(baseUrl, { waitUntil: "networkidle" });
  await page.waitForFunction(() => Number(document.getElementById("header-hazard-count")?.textContent?.replace(/,/g, "") || 0) > 0);

  const shotDir = process.env.AEGIS_SCREENSHOT_DIR;
  if (shotDir) {
    fs.mkdirSync(shotDir, { recursive: true });
    await page.screenshot({ path: path.join(shotDir, "desktop-citizen.png") });
  }

  // 1. Offline local vendor & renderer checks
  const bootState = await page.evaluate(() => {
    const globe = window.__aegisApp.getGlobe();
    const bg = document.querySelector("[data-testid='globe-render-canvas']");
    const ov = document.querySelector("[data-testid='globe-overlay-canvas']");
    const bgRect = bg.getBoundingClientRect();
    const ovRect = ov.getBoundingClientRect();
    return {
      hasThree: typeof window.THREE === "object" && Boolean(window.THREE.REVISION),
      hasTopo: typeof window.topojson === "object" && typeof window.topojson.mesh === "function",
      zoomState: globe.getZoomState(),
      landPolys: globe.landPolygons.length,
      bgSize: { w: bgRect.width, h: bgRect.height },
      ovSize: { w: ovRect.width, h: ovRect.height },
      adHidden: document.getElementById("ad-footnote-slot").hidden,
      overflowX: document.documentElement.scrollWidth > window.innerWidth
    };
  });

  assert.equal(bootState.hasThree, true, "Local Three.js must load");
  assert.equal(bootState.hasTopo, true, "Local topojson-client must load");
  assert.ok(bootState.landPolys > 0, "Local countries-110m.json land polygons must parse");
  assert.ok(bootState.zoomState.hazardCount > 0, "Globe must load baseline hazards");
  assert.ok(["webgl", "2d"].includes(bootState.zoomState.mode), "Renderer mode must be webgl or 2d");
  assert.ok(bootState.bgSize.w >= 800 && bootState.bgSize.h >= 500, "Globe canvas must fill Desktop stage");
  assert.equal(bootState.adHidden, true, "Desktop footnote ad slot must stay hidden");
  assert.equal(bootState.overflowX, false, "Desktop viewport must have zero horizontal overflow");

  // 2. Consultant Command: domain counts, 28 subcategories, 0-result filter
  await page.click("#mode-consultant-btn");
  await page.waitForSelector("#consultant-panel:not([hidden])");

  if (shotDir) {
    await page.screenshot({ path: path.join(shotDir, "desktop-consultant.png") });
  }

  const countsCheck = await page.evaluate(() => {
    const parseNum = (id) => Number(document.getElementById(id).textContent.replace(/,/g, ""));
    return {
      all: parseNum("count-domain-all"),
      nat: parseNum("count-domain-natural"),
      nonNat: parseNum("count-domain-non-natural"),
      subcatChips: document.querySelectorAll(".subcat-chip").length,
      natCountText: document.getElementById("nat-cat-selected-count").textContent.trim(),
      nonNatCountText: document.getElementById("nonnat-cat-selected-count").textContent.trim()
    };
  });
  assert.equal(countsCheck.subcatChips, 28, "All 28 subcategory toggles must render");
  assert.equal(countsCheck.natCountText, "14/14", "#nat-cat-selected-count must equal 14/14");
  assert.equal(countsCheck.nonNatCountText, "14/14", "#nonnat-cat-selected-count must equal 14/14");
  assert.equal(countsCheck.nat + countsCheck.nonNat, countsCheck.all, "Natural + Non-Natural must equal All");
  assert.ok(countsCheck.nat > 0 && countsCheck.nonNat > 0, "Both Natural and Non-Natural counts must be > 0");

  await page.click("#domain-non-natural-btn");
  await page.waitForFunction((expected) => window.__aegisApp.getGlobe().getZoomState().hazardCount === expected, countsCheck.nonNat);

  await page.click("#domain-natural-btn");
  await page.waitForFunction((expected) => window.__aegisApp.getGlobe().getZoomState().hazardCount === expected, countsCheck.nat);

  await page.click("#domain-all-btn");
  await page.waitForFunction((expected) => window.__aegisApp.getGlobe().getZoomState().hazardCount === expected, countsCheck.all);

  // 0-result search filter
  await page.fill("#consultant-search-input", "zzznonexistenthazard999");
  await page.waitForSelector("#empty-filter-state:not([hidden])");
  const zeroResultState = await page.evaluate(() => ({
    hazardCount: window.__aegisApp.getGlobe().getZoomState().hazardCount,
    markers: window.__aegisApp.getGlobe().getProjectedMarkers().length
  }));
  assert.equal(zeroResultState.hazardCount, 0, "0-result search must cleanly empty globe hazards");
  assert.equal(zeroResultState.markers, 0, "0-result search must clear projected markers");

  await page.click("#btn-reset-filters");
  await page.waitForFunction((expected) => window.__aegisApp.getGlobe().getZoomState().hazardCount === expected, countsCheck.all);

  // 2b. Event Inspector drawer open/close & Regression: Test Siren drill does NOT mute real selected hazard
  const firstCard = page.locator("#consultant-incident-list .incident-card").first();
  const selectedHazardId = await firstCard.getAttribute("data-hazard-id");
  await firstCard.click();
  await page.waitForSelector("#event-inspector:not([hidden])");
  const inspectorTitle = await page.textContent("#inspector-title");
  assert.ok(inspectorTitle && inspectorTitle.length > 3, "Event Inspector must show selected hazard title");

  await page.click("#mode-citizen-btn");
  await page.click("#btn-test-siren");
  await page.waitForSelector("#emergency-alert-overlay:not([hidden])");
  await page.click("#btn-dismiss-alert");
  await page.waitForFunction(() => document.getElementById("emergency-alert-overlay").hidden === true);

  const mutedByTest = await page.evaluate((id) => window.AegisDataClient.getAcknowledgedIds().has(id), selectedHazardId);
  assert.equal(mutedByTest, false, "Dismissing Test Siren while a real hazard is selected must NOT acknowledge/mute that hazard");

  await page.click("#mode-consultant-btn");
  await page.click("#inspector-close-btn");
  await page.waitForFunction(() => document.getElementById("event-inspector").hidden === true);

  // 3. Antimeridian (+-180 deg) projection, 2D fallback parity, & zero window.resize listener leak
  const antimeridianCheck = await page.evaluate(() => {
    const g = window.__aegisApp.getGlobe();
    g.flyTo(51.5, 179.9, 3.5);
    const checkCoords = [
      g.projectLatLon(51.1625, 179.7645),
      g.projectLatLon(-22.846, -176.43),
      g.projectLatLon(0, 180),
      g.projectLatLon(0, -180),
      g.projectLatLon(0, 540),
      g.projectLatLon(NaN, Infinity)
    ];
    const allFinite = checkCoords.every(
      (c) => Number.isFinite(c.x) && Number.isFinite(c.y) && Number.isFinite(c.z) && Number.isFinite(c.screenX) && Number.isFinite(c.screenY)
    );

    let resizeCalls = 0;
    const origResize = g._resizeCanvases.bind(g);
    g._resizeCanvases = () => {
      resizeCalls += 1;
      return origResize();
    };

    const prevMode = g.getZoomState().mode;
    g.setRendererMode("2d");
    const c2d = g.projectLatLon(51.1625, 179.7645);
    const c2dAnti = g.projectLatLon(-22.846, -176.43);
    const ok2d = Number.isFinite(c2d.screenX) && Number.isFinite(c2d.screenY) && Number.isFinite(c2dAnti.screenX) && Number.isFinite(c2dAnti.screenY);
    g.setRendererMode("webgl");
    g.setRendererMode("2d");
    if (prevMode === "webgl") g.setRendererMode("webgl");

    resizeCalls = 0;
    window.dispatchEvent(new Event("resize"));
    g._resizeCanvases = origResize;

    return { allFinite, ok2d, modeRestored: g.getZoomState().mode, resizeCalls };
  });
  assert.equal(antimeridianCheck.allFinite, true, "Antimeridian and edge coordinates must project to finite values");
  assert.equal(antimeridianCheck.ok2d, true, "2D Canvas fallback must project antimeridian coordinates cleanly");
  assert.equal(antimeridianCheck.resizeCalls, 1, "Toggling 2d/webgl renderer modes must not leak window resize listeners");

  // 4. INFORM Risk Index Globe Choropleth, Risk-Weighted Sort & Consultant Situation Brief Export (Markdown + JSON)
  await page.selectOption("#inform-layer-select", "risk");
  await page.waitForFunction(() => window.__aegisApp.getGlobe().getInformOverlayState().layer === "risk");
  const informWebglState = await page.evaluate(() => ({
    overlay: window.__aegisApp.getGlobe().getInformOverlayState(),
    legendVisible: !document.getElementById("inform-legend-bar").hidden,
    informCount: Object.keys(window.AegisDataClient.getState().inform?.countries || {}).length
  }));
  assert.ok(informWebglState.informCount >= 180, `Expected >=180 INFORM countries loaded, got ${informWebglState.informCount}`);
  assert.equal(informWebglState.overlay.layer, "risk", "INFORM risk choropleth layer must activate");
  assert.ok(informWebglState.overlay.shadedCountries >= 150, `Expected >=150 shaded country polygons, got ${informWebglState.overlay.shadedCountries}`);
  assert.equal(informWebglState.legendVisible, true, "INFORM legend bar must show when overlay is active");

  // Verify Risk-Weighted (INFORM) sort mode works cleanly and 2D mode preserves INFORM shading
  await page.selectOption("#consultant-sort-select", "risk_priority");
  await page.evaluate(() => window.__aegisApp.getGlobe().setRendererMode("2d"));
  const inform2dState = await page.evaluate(() => window.__aegisApp.getGlobe().getInformOverlayState());
  assert.equal(inform2dState.layer, "risk", "2D fallback must preserve INFORM overlay layer");
  assert.ok(inform2dState.shadedCountries >= 150, "2D fallback must shade >=150 INFORM country polygons");
  await page.evaluate(() => window.__aegisApp.getGlobe().setRendererMode("webgl"));
  await page.selectOption("#inform-layer-select", "off");
  await page.selectOption("#consultant-sort-select", "severity");

  await page.click("#btn-export-brief");
  await page.waitForSelector("#brief-modal:not([hidden])");
  const mdBrief = await page.inputValue("#brief-preview-text");
  assert.ok(mdBrief.includes("# AegisGlobe Executive Situation Brief"), "Brief Markdown header expected");
  assert.ok(mdBrief.includes("## Priority Incidents"), "Brief Priority Incidents section expected");
  assert.ok(mdBrief.includes("INFORM"), "Brief Markdown must include INFORM Risk context");
  assert.ok(mdBrief.includes("## Humanitarian GLIDE & Exposure Cross-Reference"), "Brief Markdown must include Humanitarian GLIDE & Exposure Cross-Reference table");
  await page.click("#brief-tab-json");
  const jsonBrief = JSON.parse(await page.inputValue("#brief-preview-text"));
  assert.ok(jsonBrief.total > 0 && Array.isArray(jsonBrief.top_hazards), "JSON brief payload must contain top_hazards");
  assert.ok(jsonBrief.inform_release && typeof jsonBrief.exposure_total === "number", "JSON brief must contain inform_release and exposure_total");
  await page.click("#brief-modal .modal-close");

  // 5. GPS Simulator -> Full-Screen Alert + Siren Audio + WhatsApp/Telegram Share + Dismiss
  await page.fill("#sim-lat-input", "51.7693");
  await page.fill("#sim-lon-input", "177.1494");
  await page.selectOption("#sim-radius-select", "100");
  await page.click("#btn-simulate-gps");

  await page.waitForSelector("#emergency-alert-overlay:not([hidden])");
  if (shotDir) {
    await page.screenshot({ path: path.join(shotDir, "desktop-alert.png") });
  }
  const alertState = await page.evaluate(() => ({
    title: document.getElementById("alert-hazard-title").textContent,
    sirenText: document.getElementById("alert-siren-status").textContent,
    audio: window.__aegisAudioState
  }));
  assert.ok(alertState.title.includes("Earthquake") || alertState.title.includes("Attu"), "Simulated GPS near M7.4 must trigger alert overlay");
  assert.equal(alertState.audio.active, true, "Siren audio state must become active");

  // Validate WhatsApp & Telegram SOS shares from Alert overlay
  await page.click("#btn-alert-whatsapp");
  const waShare = await page.evaluate(() => window.AegisShare.getLastShare());
  assert.ok(waShare.url.startsWith("https://wa.me/?text="), "WhatsApp share URL must format properly");

  await page.click("#btn-alert-telegram");
  const tgShare = await page.evaluate(() => window.AegisShare.getLastShare());
  assert.ok(tgShare.url.startsWith("https://t.me/share/url?"), "Telegram share URL must format properly");

  await page.click("#btn-dismiss-alert");
  await page.waitForFunction(() => document.getElementById("emergency-alert-overlay").hidden === true);
  const afterDismissAudio = await page.evaluate(() => window.__aegisAudioState);
  assert.equal(afterDismissAudio.active, false, "Dismissing alert must stop siren audio");

  // 6. Citizen Guard Mode, Checklists & Feed Health
  await page.click("#mode-citizen-btn");
  await page.waitForSelector("#citizen-panel:not([hidden])");
  const citizenBanner = await page.textContent("#citizen-status-badge");
  assert.equal(citizenBanner.trim(), "ALERT", "Citizen banner should reflect ALERT while simulated GPS is inside M7.4 radius");

  await page.click("#btn-open-checklists");
  await page.waitForSelector("#checklists-modal:not([hidden])");
  const checklistCount = await page.evaluate(() => ({
    options: document.querySelectorAll("#checklist-category-select option").length,
    steps: document.querySelectorAll("#checklist-steps-list li").length
  }));
  assert.equal(checklistCount.options, 28, "Checklists must include all 28 hazard categories");
  assert.ok(checklistCount.steps >= 3, "Selected checklist must show actionable survival steps");
  await page.click("#checklists-modal .modal-close");

  await page.click("#btn-open-feeds");
  await page.waitForSelector("#feeds-modal:not([hidden])");
  const feedRows = await page.locator("#feeds-table-body tr").count();
  assert.ok(feedRows >= 5, "Feed Health modal must display feed telemetry rows");
  await page.click("#feeds-modal .modal-close");

  // 7. Regression: Watchlist siren fires on Web when armed + sirenForWatchlist is enabled
  await page.click(".custom-pin-details summary");
  await page.fill("#pin-name-input", "Tonga Watchlist Pin");
  await page.fill("#pin-lat-input", "-22.846");
  await page.fill("#pin-lon-input", "-176.43");
  await page.click("#btn-add-custom-pin");
  await page.check("#chk-siren-watchlist");
  await page.click("#btn-toggle-guard"); // Arm guard

  await page.waitForSelector("#emergency-alert-overlay:not([hidden])");
  const watchlistAlertMeta = await page.textContent("#alert-hazard-meta");
  assert.ok(watchlistAlertMeta.includes("WATCHLIST: Tonga Watchlist Pin"), `Expected watchlist alert context, got: ${watchlistAlertMeta}`);
  const watchlistAudio = await page.evaluate(() => window.__aegisAudioState);
  assert.equal(watchlistAudio.active, true, "Watchlist siren must activate audio");
  await page.click("#btn-dismiss-alert");
  await page.waitForFunction(() => document.getElementById("emergency-alert-overlay").hidden === true);
  await page.click("#btn-toggle-guard"); // Disarm guard cleanly

  assert.deepEqual(mon.consoleErrors, [], `Desktop console errors: ${mon.consoleErrors.join(" | ")}`);
  assert.deepEqual(mon.pageErrors, [], `Desktop page errors: ${mon.pageErrors.join(" | ")}`);
  assert.deepEqual(mon.externalRequests, [], `Desktop external CDN requests forbidden: ${mon.externalRequests.join(" | ")}`);
  assert.deepEqual(mon.failedRequests, [], `Desktop failed local requests: ${mon.failedRequests.join(" | ")}`);

  await context.close();
  return { bootState, countsCheck, antimeridianCheck, alertState };
}

async function runMobileSuite(browser, baseUrl) {
  const context = await browser.newContext({
    viewport: { width: 360, height: 800 },
    hasTouch: true,
    isMobile: true
  });
  const page = await context.newPage();
  const mon = attachTelemetryMonitors(page, baseUrl);

  await page.goto(baseUrl, { waitUntil: "networkidle" });
  await page.waitForFunction(() => Number(document.getElementById("header-hazard-count")?.textContent?.replace(/,/g, "") || 0) > 0);

  const shotDir = process.env.AEGIS_SCREENSHOT_DIR;
  if (shotDir) {
    fs.mkdirSync(shotDir, { recursive: true });
    await page.screenshot({ path: path.join(shotDir, "mobile-globe.png") });
  }

  const mobileLayout = await page.evaluate(() => {
    const drawer = document.getElementById("tactical-drawer").getBoundingClientRect();
    const globe = document.querySelector("[data-testid='globe-render-canvas']").getBoundingClientRect();
    return {
      overflowX: document.documentElement.scrollWidth > window.innerWidth,
      drawerHeightCollapsed: drawer.height,
      globeHeight: globe.height,
      adHidden: document.getElementById("ad-footnote-slot").hidden
    };
  });

  assert.equal(mobileLayout.overflowX, false, "Mobile 360x800 must have zero horizontal overflow");
  assert.ok(mobileLayout.drawerHeightCollapsed <= 64, "Mobile bottom sheet should start collapsed so globe stays visible");
  assert.ok(mobileLayout.globeHeight >= 480, "Mobile globe must fill stage cleanly");
  assert.equal(mobileLayout.adHidden, true, "Local mobile preview must keep ad slot hidden");

  // Expand mobile bottom sheet & verify >= 48px touch targets without clipping
  await page.click("#mobile-sheet-toggle");
  await page.waitForFunction(() => document.getElementById("tactical-drawer").classList.contains("drawer-expanded-mobile"));
  if (shotDir) {
    await page.screenshot({ path: path.join(shotDir, "mobile-sheet-open.png") });
  }

  const touchTargets = await page.evaluate(() => {
    const ids = ["btn-toggle-guard", "btn-test-siren", "btn-citizen-whatsapp", "btn-citizen-telegram"];
    return ids.map((id) => {
      const r = document.getElementById(id).getBoundingClientRect();
      return { id, height: r.height, left: r.left, right: r.right };
    });
  });

  for (const t of touchTargets) {
    assert.ok(t.height >= 48, `Mobile button ${t.id} must be >= 48px tall (got ${t.height})`);
    assert.ok(t.left >= 0 && t.right <= 360, `Mobile button ${t.id} must not clip horizontally (${t.left}..${t.right})`);
  }

  // Test Siren & Dismiss on Mobile
  await page.click("#btn-test-siren");
  await page.waitForSelector("#emergency-alert-overlay:not([hidden])");
  const dismissRect = await page.evaluate(() => {
    const r = document.getElementById("btn-dismiss-alert").getBoundingClientRect();
    return { height: r.height, left: r.left, right: r.right };
  });
  assert.ok(dismissRect.height >= 48 && dismissRect.right <= 360, "Mobile dismiss button must fit and meet 48px touch target");
  await page.click("#btn-dismiss-alert");
  await page.waitForFunction(() => document.getElementById("emergency-alert-overlay").hidden === true);

  assert.deepEqual(mon.consoleErrors, [], `Mobile console errors: ${mon.consoleErrors.join(" | ")}`);
  assert.deepEqual(mon.pageErrors, [], `Mobile page errors: ${mon.pageErrors.join(" | ")}`);
  assert.deepEqual(mon.externalRequests, [], `Mobile external CDN requests forbidden: ${mon.externalRequests.join(" | ")}`);
  assert.deepEqual(mon.failedRequests, [], `Mobile failed local requests: ${mon.failedRequests.join(" | ")}`);

  await context.close();
  return { mobileLayout, touchTargets };
}

async function runAndroidBridgeMockSuite(browser, baseUrl) {
  const context = await browser.newContext({
    viewport: { width: 360, height: 800 },
    hasTouch: true,
    isMobile: true
  });
  const page = await context.newPage();
  const mon = attachTelemetryMonitors(page, baseUrl);

  const baseline = JSON.parse(fs.readFileSync(path.join(ROOT_DIR, "data", "baseline_hazards.json"), "utf8"));
  // Reproduce the Android SQLite cache bug: cached payload with stale timestamp & missing feeds array
  const staleNativePayload = JSON.stringify({
    synced_at: "2026-12-01T00:00:00Z",
    hazards: baseline.hazards.slice(0, 3)
  });

  const remoteMirrorUrl = "https://cryptoprince9.github.io/aegisglobe-disaster-command/hazards.json";
  const remoteMirrorFeeds = [
    { feed_id: "usgs", name: "USGS Earthquakes", source_type: "official_hazard", status: "OK", event_count: 4, cached_count: 0, latency_ms: 95 },
    { feed_id: "gdacs", name: "GDACS Multi-Hazard", source_type: "official_hazard", status: "OK", event_count: 3, cached_count: 0, latency_ms: 140 }
  ];
  let failRemoteMirror = false;
  let remoteMirrorHits = 0;

  // Simulate Android AssetWebViewClient: relative ./hazards.json is NOT bundled in APK assets -> 404
  await page.route(`${baseUrl}/hazards.json`, async (route) => {
    await route.fulfill({ status: 404, contentType: "application/json", body: "" });
  });

  // Intercept the absolute remote GitHub Pages mirror that Android WebView should fetch
  await page.route(remoteMirrorUrl, async (route) => {
    remoteMirrorHits += 1;
    if (failRemoteMirror) {
      await route.abort("failed");
      return;
    }
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      headers: { "Access-Control-Allow-Origin": "*" },
      body: JSON.stringify({
        synced_at: "2026-12-09T12:00:00Z",
        hazards: baseline.hazards.slice(0, 6),
        feeds: remoteMirrorFeeds
      })
    });
  });

  const directFallbackPayload = JSON.stringify({
    synced_at: "2026-12-09T12:05:00Z",
    hazards: baseline.hazards.slice(0, 7),
    feeds: remoteMirrorFeeds
  });

  await page.addInitScript(({ staleStr, directStr }) => {
    window.__nativeCalls = [];
    window.AegisNative = {
      isNativeAndroid: () => true,
      getOfflineOrLiveHazards: () => {
        window.__nativeCalls.push("getOfflineOrLiveHazards");
        return staleStr;
      },
      cacheLiveSnapshot: (json) => window.__nativeCalls.push(`cacheLiveSnapshot:${json.length}`),
      syncLiveHazardsNow: () => {
        window.__nativeCalls.push("syncLiveHazardsNow");
        return directStr;
      },
      getCurrentLocation: () => JSON.stringify({ lat: 30.0444, lon: 31.2357, accuracy: 12, provider: "gps", timestamp: Date.now() }),
      armGuard: (r, s, d, w) => window.__nativeCalls.push(`armGuard:${r}:${s}:${d}:${w}`),
      disarmGuard: () => window.__nativeCalls.push("disarmGuard"),
      testFullScreenSiren: () => window.__nativeCalls.push("testFullScreenSiren"),
      saveWatchlist: (json) => window.__nativeCalls.push(`saveWatchlist:${json.length}`),
      getWatchlist: () => JSON.stringify([{ id: "native-1", name: "Cairo Native Pin", lat: 30.0444, lon: 31.2357, radiusKm: 50 }]),
      shareToApp: (target, text) => window.__nativeCalls.push(`shareToApp:${target}:${text.length}`),
      openSystemNotificationSettings: () => window.__nativeCalls.push("openSystemNotificationSettings")
    };
  }, { staleStr: staleNativePayload, directStr: directFallbackPayload });

  await page.goto(baseUrl, { waitUntil: "networkidle" });
  await page.waitForFunction(() => Number(document.getElementById("header-hazard-count")?.textContent || 0) === 6);

  const initialOnlineState = await page.evaluate(() => ({
    feedsBadge: document.getElementById("header-feeds-badge")?.textContent?.trim(),
    dotOffline: document.getElementById("sync-status-dot")?.classList.contains("is-offline"),
    calls: window.__nativeCalls.slice()
  }));
  assert.equal(remoteMirrorHits, 1, "Android WebView must fetch the absolute remote mirror instead of 404ing on ./hazards.json");
  assert.equal(initialOnlineState.feedsBadge, "2/2", "Android header badge must show live feeds (2/2), never OFFLINE");
  assert.equal(initialOnlineState.dotOffline, false, "Android live mirror load must not mark status dot offline");
  assert.ok(initialOnlineState.calls.some((c) => c.startsWith("cacheLiveSnapshot:")), "Android WebView must cache remote mirror snapshot into native SQLite");

  // Manual Sync fallback: if remote mirror fails on Android, fall back to AegisNative.syncLiveHazardsNow()
  failRemoteMirror = true;
  await page.click("#btn-sync-now");
  await page.waitForFunction(() => Number(document.getElementById("header-hazard-count")?.textContent || 0) === 7);

  const fallbackSyncState = await page.evaluate(() => ({
    feedsBadge: document.getElementById("header-feeds-badge")?.textContent?.trim(),
    dotOffline: document.getElementById("sync-status-dot")?.classList.contains("is-offline"),
    calls: window.__nativeCalls.slice()
  }));
  assert.equal(fallbackSyncState.feedsBadge, "2/2", "Android native direct sync fallback must keep live feed badge");
  assert.equal(fallbackSyncState.dotOffline, false, "Android native direct sync fallback must not mark status dot offline");
  assert.ok(fallbackSyncState.calls.includes("syncLiveHazardsNow"), "Android Sync must invoke AegisNative.syncLiveHazardsNow when mirror fails");

  await page.click("#mobile-sheet-toggle");
  await page.click("#btn-toggle-guard");
  await page.selectOption("#citizen-min-severity", "red");
  await page.check("#chk-siren-watchlist");
  await page.check("#chk-dnd-override");
  await page.click("#btn-test-siren");
  await page.click("#btn-citizen-whatsapp");

  const bridgeState = await page.evaluate(() => ({
    calls: window.__nativeCalls,
    adHidden: document.getElementById("ad-footnote-slot").hidden,
    notifBtnVisible: !document.getElementById("btn-native-notif-settings").hidden
  }));

  assert.equal(bridgeState.adHidden, true, "Web ad slot must remain hidden when native Android bridge is active");
  assert.equal(bridgeState.notifBtnVisible, true, "Native notification settings button must show on Android");
  assert.ok(bridgeState.calls.includes("getOfflineOrLiveHazards"), "Bridge must read offline/live hazards");
  assert.ok(bridgeState.calls.includes("armGuard:100:orange:false:false"), "Bridge must invoke initial armGuard");
  assert.ok(bridgeState.calls.includes("armGuard:100:red:false:false"), "Changing minSeverity while armed must sync AegisNative.armGuard");
  assert.ok(bridgeState.calls.includes("armGuard:100:red:false:true"), "Toggling sirenForWatchlist while armed must sync AegisNative.armGuard");
  assert.ok(bridgeState.calls.includes("armGuard:100:red:true:true"), "Toggling dndOverride while armed must sync AegisNative.armGuard");
  assert.ok(bridgeState.calls.includes("testFullScreenSiren"), "Bridge must invoke testFullScreenSiren");
  assert.ok(bridgeState.calls.some((c) => c.startsWith("shareToApp:whatsapp:")), "Bridge must route WhatsApp share natively");

  const unexpectedConsoleErrors = mon.consoleErrors.filter((e) => !e.includes("Failed to load resource: net::ERR_FAILED"));
  assert.deepEqual(unexpectedConsoleErrors, [], `Android bridge console errors: ${unexpectedConsoleErrors.join(" | ")}`);
  assert.deepEqual(mon.pageErrors, [], `Android bridge page errors: ${mon.pageErrors.join(" | ")}`);

  await context.close();
  return bridgeState;
}

async function main() {
  const executablePath = findBrowserExecutable();
  const port = await getFreePort();
  const baseUrl = `http://127.0.0.1:${port}`;
  const tmpDb = path.join(os.tmpdir(), `aegis_e2e_${port}.sqlite`);

  const srv = startServer(port, tmpDb);
  let browser = null;

  try {
    const health = await waitForHealth(baseUrl);
    browser = await chromium.launch({
      headless: true,
      executablePath,
      args: [
        "--no-sandbox",
        "--disable-dev-shm-usage",
        "--enable-webgl",
        "--ignore-gpu-blocklist"
      ]
    });

    const desktopRes = await runDesktopSuite(browser, baseUrl);
    const mobileRes = await runMobileSuite(browser, baseUrl);
    const bridgeRes = await runAndroidBridgeMockSuite(browser, baseUrl);

    console.log(JSON.stringify({
      status: "PASS",
      healthCount: health.count,
      desktop: {
        renderer: desktopRes.bootState.zoomState.mode,
        landPolygons: desktopRes.bootState.landPolys,
        counts: desktopRes.countsCheck,
        antimeridianFinite: desktopRes.antimeridianCheck.allFinite,
        sirenActiveOnTrigger: desktopRes.alertState.audio.active
      },
      mobile: {
        overflowX: mobileRes.mobileLayout.overflowX,
        drawerCollapsedHeight: mobileRes.mobileLayout.drawerHeightCollapsed,
        touchTargetsMinHeight: Math.min(...mobileRes.touchTargets.map((t) => t.height))
      },
      androidBridgeCalls: bridgeRes.calls
    }, null, 2));
  } catch (err) {
    console.error("E2E FAILURE:", err);
    console.error("SERVER LOGS:\n" + srv.getLogs());
    process.exitCode = 1;
  } finally {
    if (browser) await browser.close();
    await stopServer(srv.proc);
    for (const suffix of ["", "-wal", "-shm"]) {
      const f = `${tmpDb}${suffix}`;
      try {
        if (fs.existsSync(f)) fs.unlinkSync(f);
      } catch (_cleanupErr) {
        // Ignore transient Windows file lock on temp DB cleanup
      }
    }
  }
}

main();
