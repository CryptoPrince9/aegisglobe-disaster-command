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
const GRAPHICS_DIR = path.join(ROOT_DIR, "store-release", "graphics");
const BASELINE_PATH = path.join(ROOT_DIR, "data", "baseline_hazards.json");

const CHROMIUM_CANDIDATES = [
  "C:\\Users\\aakwa\\AppData\\Local\\ms-playwright\\chromium-1223\\chrome-win64\\chrome.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe"
];

function findBrowserExecutable() {
  for (const candidate of CHROMIUM_CANDIDATES) {
    if (fs.existsSync(candidate)) return candidate;
  }
  throw new Error("Chromium executable not found in expected paths.");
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

function startServer(port, dbPath) {
  const env = {
    ...process.env,
    AEGISGLOBE_DISABLE_BG_SYNC: "1",
    AEGISGLOBE_DB_PATH: dbPath
  };
  const venvPython = path.join(ROOT_DIR, ".venv", "Scripts", "python.exe");
  const cmd = fs.existsSync(venvPython) ? venvPython : "uv";
  const args = fs.existsSync(venvPython)
    ? ["-m", "uvicorn", "server.app:app", "--host", "127.0.0.1", "--port", String(port)]
    : ["run", "uvicorn", "server.app:app", "--host", "127.0.0.1", "--port", String(port)];

  return spawn(cmd, args, {
    cwd: ROOT_DIR,
    env,
    stdio: ["ignore", "pipe", "pipe"],
    windowsHide: true
  });
}

async function waitForHealth(baseUrl, timeoutMs = 20000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const resp = await fetch(`${baseUrl}/api/health`);
      if (resp.ok) {
        const data = await resp.json();
        if (data && data.status === "ok" && data.count > 0) return data;
      }
    } catch (_err) {
      // Retry until ready
    }
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`Timed out waiting for ${baseUrl}/api/health`);
}

function readPngDimensions(filePath) {
  const buf = fs.readFileSync(filePath);
  const PNG_SIG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  if (buf.length < 24 || !buf.subarray(0, 8).equals(PNG_SIG)) {
    throw new Error(`Invalid PNG signature: ${filePath}`);
  }
  const chunkType = buf.subarray(12, 16).toString("ascii");
  if (chunkType !== "IHDR") {
    throw new Error(`Missing IHDR chunk in ${filePath}`);
  }
  return {
    width: buf.readUInt32BE(16),
    height: buf.readUInt32BE(20),
    bytes: buf.length
  };
}

function loadBaselineSummary() {
  try {
    const raw = JSON.parse(fs.readFileSync(BASELINE_PATH, "utf-8"));
    const counts = raw.counts || {};
    return {
      total: Number(raw.count || counts.total || 655),
      natural: Number(counts.natural || 642),
      nonNatural: Number(counts.non_natural || 13),
      feeds: Array.isArray(raw.feeds) ? raw.feeds.filter((f) => f.status === "OK").length : 14
    };
  } catch (_err) {
    return { total: 655, natural: 642, nonNatural: 13, feeds: 14 };
  }
}

function buildIconHtml(sizePx) {
  const compact = sizePx <= 128;
  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  html, body {
    width: ${sizePx}px;
    height: ${sizePx}px;
    overflow: hidden;
    background: radial-gradient(circle at 30% 25%, #162744 0%, #0A111E 58%, #05080F 100%);
    display: flex;
    align-items: center;
    justify-content: center;
    font-family: "Segoe UI", system-ui, sans-serif;
  }
  .canvas {
    position: relative;
    width: ${sizePx}px;
    height: ${sizePx}px;
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .glow {
    position: absolute;
    inset: 10%;
    border-radius: 50%;
    background: radial-gradient(circle, rgba(34, 211, 238, 0.22) 0%, rgba(239, 68, 68, 0.14) 55%, transparent 74%);
  }
  svg {
    position: relative;
    width: ${compact ? "94%" : "90%"};
    height: ${compact ? "94%" : "90%"};
    filter: drop-shadow(0 ${Math.round(sizePx * 0.03)}px ${Math.round(sizePx * 0.06)}px rgba(0,0,0,0.65));
  }
</style>
</head>
<body>
  <div class="canvas">
    <div class="glow"></div>
    <svg viewBox="0 0 512 512" fill="none" xmlns="http://www.w3.org/2000/svg">
      <defs>
        <radialGradient id="globeGrad" cx="38%" cy="32%" r="68%">
          <stop offset="0%" stop-color="#1E4B7A"/>
          <stop offset="48%" stop-color="#0C223D"/>
          <stop offset="100%" stop-color="#050B16"/>
        </radialGradient>
        <linearGradient id="shieldGrad" x1="256" y1="64" x2="256" y2="452" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#38BDF8"/>
          <stop offset="55%" stop-color="#22D3EE"/>
          <stop offset="100%" stop-color="#0284C7"/>
        </linearGradient>
        <linearGradient id="radarGrad" x1="160" y1="160" x2="420" y2="320" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#EF4444" stop-opacity="0.92"/>
          <stop offset="100%" stop-color="#F97316" stop-opacity="0.12"/>
        </linearGradient>
      </defs>

      <!-- Outer tactical radar ring -->
      <circle cx="256" cy="256" r="218" stroke="#1E3A5F" stroke-width="${compact ? 8 : 4}" stroke-dasharray="14 10" />
      <circle cx="256" cy="256" r="196" stroke="#22D3EE" stroke-opacity="0.35" stroke-width="${compact ? 6 : 3}" />

      <!-- Shield crest silhouette -->
      <path d="M256 44 L424 104 V242 C424 356 352 430 256 468 C160 430 88 356 88 242 V104 L256 44 Z"
            fill="#091322" fill-opacity="0.88" stroke="url(#shieldGrad)" stroke-width="${compact ? 16 : 10}" stroke-linejoin="round" />

      <!-- Inner 3D globe sphere -->
      <circle cx="256" cy="248" r="126" fill="url(#globeGrad)" stroke="#38BDF8" stroke-width="${compact ? 8 : 5}" />

      <!-- Latitude & Longitude tactical wireframe -->
      <ellipse cx="256" cy="248" rx="58" ry="126" stroke="#38BDF8" stroke-opacity="0.45" stroke-width="${compact ? 6 : 3.5}" />
      <ellipse cx="256" cy="248" rx="102" ry="126" stroke="#38BDF8" stroke-opacity="0.25" stroke-width="${compact ? 5 : 2.5}" />
      <line x1="130" y1="248" x2="382" y2="248" stroke="#38BDF8" stroke-opacity="0.5" stroke-width="${compact ? 6 : 3.5}" />
      <path d="M148 192 Q256 212 364 192" stroke="#38BDF8" stroke-opacity="0.38" stroke-width="${compact ? 5 : 3}" fill="none" />
      <path d="M148 304 Q256 284 364 304" stroke="#38BDF8" stroke-opacity="0.38" stroke-width="${compact ? 5 : 3}" fill="none" />

      <!-- Stylized continental tectonic silhouettes -->
      <path d="M174 214 C194 194 222 198 234 214 C246 230 232 254 214 268 C196 282 178 264 170 242 Z"
            fill="#22D3EE" fill-opacity="0.28" stroke="#22D3EE" stroke-opacity="0.65" stroke-width="2" />
      <path d="M268 182 C298 176 332 196 340 226 C346 250 328 286 300 294 C280 282 262 246 262 214 Z"
            fill="#22D3EE" fill-opacity="0.24" stroke="#22D3EE" stroke-opacity="0.6" stroke-width="2" />

      <!-- Amber/Red radar pulse arc & active critical beacon -->
      <path d="M256 248 L354 174 A126 126 0 0 1 376 282 Z" fill="url(#radarGrad)" />
      <circle cx="322" cy="194" r="46" stroke="#F97316" stroke-opacity="0.55" stroke-width="${compact ? 8 : 5}" />
      <circle cx="322" cy="194" r="28" stroke="#EF4444" stroke-opacity="0.85" stroke-width="${compact ? 8 : 5}" />
      <circle cx="322" cy="194" r="${compact ? 18 : 14}" fill="#EF4444" stroke="#FEF2F2" stroke-width="${compact ? 6 : 4}" />

      <!-- Non-natural diamond telemetry node -->
      <polygon points="196,294 212,310 196,326 180,310" fill="#E879F9" stroke="#FDF4FF" stroke-width="${compact ? 5 : 3}" />
    </svg>
  </div>
</body>
</html>`;
}

function buildBannerHtml(width, height, stats) {
  const isWideFeature = width === 1024;
  const scale = isWideFeature ? 0.92 : 1.08;
  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  html, body {
    width: ${width}px;
    height: ${height}px;
    overflow: hidden;
    background:
      radial-gradient(circle at 76% 48%, rgba(34, 211, 238, 0.22) 0%, rgba(14, 165, 233, 0.08) 36%, transparent 62%),
      radial-gradient(circle at 82% 28%, rgba(239, 68, 68, 0.20) 0%, transparent 45%),
      linear-gradient(135deg, #05080F 0%, #091221 54%, #0B192E 100%);
    color: #F1F5F9;
    font-family: "Segoe UI", system-ui, -apple-system, sans-serif;
  }
  .grid-overlay {
    position: absolute;
    inset: 0;
    background-image:
      linear-gradient(rgba(34, 211, 238, 0.05) 1px, transparent 1px),
      linear-gradient(90deg, rgba(34, 211, 238, 0.05) 1px, transparent 1px);
    background-size: 40px 40px;
  }
  .layout {
    position: relative;
    width: 100%;
    height: 100%;
    display: grid;
    grid-template-columns: 1.25fr 0.9fr;
    align-items: center;
    padding: ${isWideFeature ? "38px 48px" : "52px 64px"};
    gap: 28px;
  }
  .kicker {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    padding: 6px 14px;
    border-radius: 999px;
    background: rgba(239, 68, 68, 0.14);
    border: 1px solid rgba(239, 68, 68, 0.45);
    color: #FCA5A5;
    font-size: ${Math.round(13 * scale)}px;
    font-weight: 700;
    letter-spacing: 0.1em;
    text-transform: uppercase;
    margin-bottom: 14px;
  }
  .dot-live {
    width: 9px;
    height: 9px;
    border-radius: 50%;
    background: #EF4444;
    box-shadow: 0 0 10px #EF4444;
  }
  h1 {
    font-size: ${Math.round(48 * scale)}px;
    font-weight: 800;
    line-height: 1.06;
    letter-spacing: -0.02em;
    margin-bottom: 12px;
  }
  h1 span {
    color: #22D3EE;
  }
  .subtitle {
    color: #CBD5E1;
    font-size: ${Math.round(18 * scale)}px;
    line-height: 1.45;
    max-width: 560px;
    margin-bottom: 22px;
  }
  .telemetry-row {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    margin-bottom: 20px;
  }
  .stat-pill {
    padding: 10px 14px;
    border-radius: 12px;
    background: rgba(13, 20, 32, 0.88);
    border: 1px solid #1E2D45;
    min-width: ${isWideFeature ? "134px" : "154px"};
  }
  .stat-pill.natural { border-color: rgba(34, 211, 238, 0.45); }
  .stat-pill.non-natural { border-color: rgba(232, 121, 249, 0.45); }
  .stat-pill.feeds { border-color: rgba(34, 197, 94, 0.45); }
  .stat-label {
    font-size: ${Math.round(11 * scale)}px;
    text-transform: uppercase;
    letter-spacing: 0.08em;
    color: #94A3B8;
    margin-bottom: 2px;
  }
  .stat-val {
    font-family: "Cascadia Code", Consolas, monospace;
    font-size: ${Math.round(22 * scale)}px;
    font-weight: 700;
    color: #F8FAFC;
  }
  .stat-pill.natural .stat-val { color: #22D3EE; }
  .stat-pill.non-natural .stat-val { color: #E879F9; }
  .stat-pill.feeds .stat-val { color: #22C55E; }
  .cap-strip {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    color: #94A3B8;
    font-size: ${Math.round(13 * scale)}px;
    font-weight: 600;
  }
  .cap-chip {
    padding: 5px 11px;
    border-radius: 8px;
    background: rgba(18, 28, 45, 0.85);
    border: 1px solid #263A59;
    color: #E2E8F0;
  }
  .globe-showcase {
    position: relative;
    display: flex;
    align-items: center;
    justify-content: center;
    height: 100%;
  }
  .globe-showcase svg {
    width: ${isWideFeature ? "380px" : "480px"};
    height: ${isWideFeature ? "380px" : "480px"};
    filter: drop-shadow(0 18px 40px rgba(0, 0, 0, 0.7));
  }
</style>
</head>
<body>
  <div class="grid-overlay"></div>
  <div class="layout">
    <div class="copy-col">
      <div class="kicker"><span class="dot-live"></span> 15-Min Live Multi-Agency Telemetry</div>
      <h1>Aegis<span>Globe</span><br />Disaster Command</h1>
      <p class="subtitle">
        Real-time 3D tactical hazard globe, on-device Citizen GPS Proximity Guard with emergency sirens, and Consultant Situation Briefs.
      </p>
      <div class="telemetry-row">
        <div class="stat-pill natural">
          <div class="stat-label">Natural Hazards</div>
          <div class="stat-val">${stats.natural} ACTIVE</div>
        </div>
        <div class="stat-pill non-natural">
          <div class="stat-label">Non-Natural / Infra</div>
          <div class="stat-val">${stats.nonNatural} ACTIVE</div>
        </div>
        <div class="stat-pill feeds">
          <div class="stat-label">Verified Sources</div>
          <div class="stat-val">${stats.feeds} FEEDS OK</div>
        </div>
      </div>
      <div class="cap-strip">
        <span class="cap-chip">Citizen GPS Guard</span>
        <span class="cap-chip">19 Hazard Categories</span>
        <span class="cap-chip">Offline Survival Checklists</span>
        <span class="cap-chip">WhatsApp &amp; Telegram SOS</span>
      </div>
    </div>
    <div class="globe-showcase">
      <svg viewBox="0 0 420 420" fill="none" xmlns="http://www.w3.org/2000/svg">
        <defs>
          <radialGradient id="bgGlobe" cx="35%" cy="32%" r="70%">
            <stop offset="0%" stop-color="#1E4B7A"/>
            <stop offset="52%" stop-color="#0C223D"/>
            <stop offset="100%" stop-color="#050B16"/>
          </radialGradient>
        </defs>
        <circle cx="210" cy="210" r="196" stroke="#22D3EE" stroke-opacity="0.28" stroke-width="2" stroke-dasharray="10 8" />
        <circle cx="210" cy="210" r="172" stroke="#38BDF8" stroke-opacity="0.35" stroke-width="2" />
        <circle cx="210" cy="210" r="146" fill="url(#bgGlobe)" stroke="#22D3EE" stroke-width="3.5" />
        <ellipse cx="210" cy="210" rx="64" ry="146" stroke="#38BDF8" stroke-opacity="0.4" stroke-width="2" />
        <ellipse cx="210" cy="210" rx="116" ry="146" stroke="#38BDF8" stroke-opacity="0.22" stroke-width="1.5" />
        <line x1="64" y1="210" x2="356" y2="210" stroke="#38BDF8" stroke-opacity="0.45" stroke-width="2" />
        <path d="M84 148 Q210 172 336 148" stroke="#38BDF8" stroke-opacity="0.32" stroke-width="2" />
        <path d="M84 272 Q210 248 336 272" stroke="#38BDF8" stroke-opacity="0.32" stroke-width="2" />

        <!-- Natural & Non-Natural markers -->
        <circle cx="268" cy="146" r="42" stroke="#EF4444" stroke-opacity="0.42" stroke-width="3" />
        <circle cx="268" cy="146" r="24" stroke="#F97316" stroke-opacity="0.78" stroke-width="3" />
        <circle cx="268" cy="146" r="11" fill="#EF4444" stroke="#FEF2F2" stroke-width="3" />

        <circle cx="152" cy="176" r="16" stroke="#22D3EE" stroke-opacity="0.55" stroke-width="2" />
        <circle cx="152" cy="176" r="7" fill="#F97316" stroke="#FFF7ED" stroke-width="2" />

        <circle cx="234" cy="264" r="18" stroke="#22C55E" stroke-opacity="0.6" stroke-width="2" />
        <circle cx="234" cy="264" r="7" fill="#22C55E" stroke="#F0FDF4" stroke-width="2" />

        <polygon points="154,242 167,255 154,268 141,255" fill="#E879F9" stroke="#FDF4FF" stroke-width="2.5" />
        <polygon points="296,222 308,234 296,246 284,234" fill="#E879F9" stroke="#FDF4FF" stroke-width="2" />
      </svg>
    </div>
  </div>
</body>
</html>`;
}

async function renderHtmlPng(browser, html, width, height, outFile) {
  const context = await browser.newContext({
    viewport: { width, height },
    deviceScaleFactor: 1
  });
  const page = await context.newPage();
  await page.setContent(html, { waitUntil: "load" });
  await page.waitForTimeout(150);
  await page.screenshot({ path: outFile, type: "png" });
  await context.close();
}

async function captureAppScreenshots(browser, baseUrl) {
  const context = await browser.newContext({
    viewport: { width: 360, height: 640 },
    deviceScaleFactor: 3
  });
  const page = await context.newPage();

  // Grant geolocation override to a safe reference coordinate so Citizen Guard shows crisp armed/safe UI
  await context.grantPermissions(["geolocation"]);
  await context.setGeolocation({ latitude: 30.0444, longitude: 31.2357 });

  await page.goto(baseUrl, { waitUntil: "domcontentloaded" });
  await page.waitForFunction(() => {
    const el = document.getElementById("header-hazard-count");
    return el && Number(el.textContent) > 0;
  }, { timeout: 20000 });
  await page.waitForTimeout(1200);

  // Screenshot 1: 3D Globe Command View (mobile portrait with collapsed bottom sheet + live markers)
  await page.screenshot({
    path: path.join(GRAPHICS_DIR, "screenshot-1-3d-globe-command-1080x1920.png"),
    type: "png"
  });

  // Screenshot 2: Citizen GPS Guard + Footnote Ad (armed & safe, expanded sheet, visible 320x50 footnote bar)
  await page.click("#mobile-sheet-toggle");
  await page.click("#btn-use-gps");
  await page.waitForTimeout(250);
  await page.click("#btn-toggle-guard");
  await page.waitForTimeout(350);
  await page.evaluate(() => {
    const toast = document.getElementById("toast-region");
    if (toast) toast.innerHTML = "";
    const drawer = document.getElementById("tactical-drawer");
    if (drawer) {
      drawer.style.bottom = "54px";
      drawer.style.height = "62vh";
    }
    const slot = document.getElementById("ad-footnote-slot");
    if (slot) {
      slot.hidden = false;
      slot.classList.remove("is-emergency-hidden");
      slot.style.position = "fixed";
      slot.style.left = "0";
      slot.style.right = "0";
      slot.style.bottom = "0";
      slot.style.zIndex = "55";
      slot.innerHTML =
        '<div style="width:320px;height:50px;border-radius:8px;background:linear-gradient(90deg,#0F172A,#1E293B);border:1px solid #334155;display:flex;align-items:center;justify-content:space-between;padding:0 12px;color:#E2E8F0;font-size:11px;">' +
        '<span><strong style="color:#22D3EE;">AEGIS</strong> Free Tier · Safety Sponsor</span>' +
        '<span style="font-family:monospace;font-size:10px;padding:2px 6px;border-radius:4px;border:1px solid #38BDF8;color:#38BDF8;">AD 320×50</span>' +
        "</div>";
    }
  });
  await page.waitForTimeout(250);
  await page.screenshot({
    path: path.join(GRAPHICS_DIR, "screenshot-2-citizen-gps-guard-1080x1920.png"),
    type: "png"
  });

  // Screenshot 3: Consultant Natural/Non-Natural Filter & Brief
  await page.evaluate(() => {
    const drawer = document.getElementById("tactical-drawer");
    if (drawer) {
      drawer.style.bottom = "";
      drawer.style.height = "";
    }
    const slot = document.getElementById("ad-footnote-slot");
    if (slot) {
      slot.hidden = true;
      slot.innerHTML = "";
    }
  });
  await page.click("#mode-consultant-btn");
  await page.waitForTimeout(450);
  await page.screenshot({
    path: path.join(GRAPHICS_DIR, "screenshot-3-consultant-filters-brief-1080x1920.png"),
    type: "png"
  });

  // Screenshot 4: Full-Screen Emergency Alert Screen
  await page.click("#mode-citizen-btn");
  await page.waitForTimeout(250);
  await page.evaluate(() => {
    const cards = Array.from(document.querySelectorAll("#citizen-incident-list .incident-card"));
    const quakeCard = cards.find((c) => /earthquake|tsunami|flood/i.test(c.textContent || ""));
    if (quakeCard) quakeCard.click();
    const inspectorClose = document.getElementById("inspector-close-btn");
    if (inspectorClose) inspectorClose.click();
  });
  await page.waitForTimeout(200);
  await page.click("#btn-test-siren");
  await page.waitForSelector("#emergency-alert-overlay:not([hidden])", { timeout: 5000 });
  await page.evaluate(() => {
    const overlay = document.getElementById("emergency-alert-overlay");
    if (overlay) overlay.scrollTop = 0;
    const summary = document.getElementById("alert-hazard-summary");
    if (summary && summary.textContent && summary.textContent.length > 180) {
      summary.textContent = summary.textContent.slice(0, 177).trimEnd() + "...";
    }
  });
  await page.waitForTimeout(350);
  await page.screenshot({
    path: path.join(GRAPHICS_DIR, "screenshot-4-emergency-siren-alert-1080x1920.png"),
    type: "png"
  });

  await context.close();
}

async function main() {
  fs.mkdirSync(GRAPHICS_DIR, { recursive: true });
  const stats = loadBaselineSummary();
  const browserPath = findBrowserExecutable();
  const port = await getFreePort();
  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "aegisglobe-gfx-"));
  const dbPath = path.join(tempDir, "gfx_hazards.sqlite");
  const serverProc = startServer(port, dbPath);
  const baseUrl = `http://127.0.0.1:${port}`;

  let browser;
  try {
    await waitForHealth(baseUrl);
    browser = await chromium.launch({
      executablePath: browserPath,
      headless: true,
      args: [
        "--use-gl=angle",
        "--use-angle=swiftshader",
        "--enable-webgl",
        "--ignore-gpu-blocklist"
      ]
    });

    await renderHtmlPng(browser, buildIconHtml(512), 512, 512, path.join(GRAPHICS_DIR, "icon-512x512.png"));
    await renderHtmlPng(browser, buildIconHtml(114), 114, 114, path.join(GRAPHICS_DIR, "icon-114x114.png"));
    await renderHtmlPng(
      browser,
      buildBannerHtml(1024, 500, stats),
      1024,
      500,
      path.join(GRAPHICS_DIR, "feature-graphic-1024x500.png")
    );
    await renderHtmlPng(
      browser,
      buildBannerHtml(1280, 720, stats),
      1280,
      720,
      path.join(GRAPHICS_DIR, "amazon-banner-1280x720.png")
    );

    await captureAppScreenshots(browser, baseUrl);

    const expected = [
      ["icon-512x512.png", 512, 512],
      ["icon-114x114.png", 114, 114],
      ["feature-graphic-1024x500.png", 1024, 500],
      ["amazon-banner-1280x720.png", 1280, 720],
      ["screenshot-1-3d-globe-command-1080x1920.png", 1080, 1920],
      ["screenshot-2-citizen-gps-guard-1080x1920.png", 1080, 1920],
      ["screenshot-3-consultant-filters-brief-1080x1920.png", 1080, 1920],
      ["screenshot-4-emergency-siren-alert-1080x1920.png", 1080, 1920]
    ];

    for (const [name, expW, expH] of expected) {
      const fullPath = path.join(GRAPHICS_DIR, name);
      const dims = readPngDimensions(fullPath);
      assert.equal(dims.width, expW, `${name} width mismatch: got ${dims.width}, expected ${expW}`);
      assert.equal(dims.height, expH, `${name} height mismatch: got ${dims.height}, expected ${expH}`);
      console.log(`VERIFIED ${name}: ${dims.width}x${dims.height} (${dims.bytes} bytes)`);
    }
  } finally {
    if (browser) await browser.close();
    serverProc.kill();
    await new Promise((r) => setTimeout(r, 350));
    try {
      fs.rmSync(tempDir, { recursive: true, force: true, maxRetries: 3, retryDelay: 150 });
    } catch (_err) {
      // Ignore Windows file-lock cleanup race on temporary SQLite file
    }
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
