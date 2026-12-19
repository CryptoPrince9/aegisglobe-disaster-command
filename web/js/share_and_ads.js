/**
 * AegisGlobe Share Integrations (WhatsApp / Telegram / Native Share / Consultant Brief Export)
 * and Policy-Compliant Footnote Ad Controller (Desktop ad-free, Android native-footer-only,
 * Web Preview optional 320x50 monetization-config.json slot).
 */
(function (global) {
  "use strict";

  var lastShare = null;

  function copyToClipboard(text) {
    if (global.navigator && global.navigator.clipboard && typeof global.navigator.clipboard.writeText === "function") {
      return global.navigator.clipboard.writeText(text).then(function () {
        return true;
      }).catch(function () {
        return legacyCopy(text);
      });
    }
    return Promise.resolve(legacyCopy(text));
  }

  function legacyCopy(text) {
    try {
      var ta = document.createElement("textarea");
      ta.value = text;
      ta.setAttribute("readonly", "");
      ta.style.cssText = "position:fixed;left:-9999px;top:-9999px;opacity:0;";
      document.body.appendChild(ta);
      ta.select();
      var ok = document.execCommand("copy");
      document.body.removeChild(ta);
      return Boolean(ok);
    } catch (_err) {
      return false;
    }
  }

  function formatHazardShareText(hazardOrText, options) {
    if (typeof hazardOrText === "string") {
      return hazardOrText;
    }
    var h = hazardOrText || {};
    var opts = options || {};
    var sev = String(h.severity || "alert").toUpperCase();
    var lines = [];
    if (opts.sos) {
      lines.push("SOS EMERGENCY ALERT - AegisGlobe Guard");
    } else {
      lines.push("AEGISGLOBE HAZARD ALERT [" + sev + "]");
    }
    lines.push((h.title || h.category || "Active Hazard") + (h.magnitude_or_metric ? " (" + h.magnitude_or_metric + ")" : ""));
    if (Number.isFinite(Number(h.distance_km))) {
      lines.push("Distance from my GPS: " + Number(h.distance_km).toFixed(1) + " km");
    }
    var locParts = [];
    if (h.country) locParts.push(h.country);
    if (Number.isFinite(Number(h.lat)) && Number.isFinite(Number(h.lon))) {
      locParts.push(Number(h.lat).toFixed(4) + ", " + Number(h.lon).toFixed(4));
    }
    if (locParts.length > 0) {
      lines.push("Location: " + locParts.join(" | "));
    }
    if (h.source_name) {
      lines.push("Source: " + h.source_name + " [" + (h.provenance || "LIVE") + "]" + (h.glide_id ? " | GLIDE: " + h.glide_id : ""));
    }
    if (Number.isFinite(Number(h.lat)) && Number.isFinite(Number(h.lon))) {
      lines.push("Map: https://maps.google.com/?q=" + Number(h.lat).toFixed(4) + "," + Number(h.lon).toFixed(4));
    }
    return lines.join("\n");
  }

  function buildWhatsAppUrl(text) {
    return "https://wa.me/?text=" + encodeURIComponent(text);
  }

  function buildTelegramUrl(text, sourceUrl) {
    var targetUrl = sourceUrl || "https://cryptoprince9.github.io/aegisglobe-disaster-command/";
    return "https://t.me/share/url?url=" + encodeURIComponent(targetUrl) + "&text=" + encodeURIComponent(text);
  }

  function openExternalUrl(url) {
    try {
      var win = global.open(url, "_blank", "noopener,noreferrer");
      return Boolean(win);
    } catch (_e) {
      return false;
    }
  }

  function shareWhatsApp(hazardOrText, options) {
    var text = formatHazardShareText(hazardOrText, options);
    var url = buildWhatsAppUrl(text);
    lastShare = { channel: "whatsapp", url: url, text: text };

    if (global.AegisNative && typeof global.AegisNative.shareToApp === "function") {
      try {
        global.AegisNative.shareToApp("whatsapp", text);
        return lastShare;
      } catch (_err) {}
    }
    openExternalUrl(url);
    return lastShare;
  }

  function shareTelegram(hazardOrText, options) {
    var text = formatHazardShareText(hazardOrText, options);
    var srcUrl = hazardOrText && typeof hazardOrText === "object" ? hazardOrText.source_url : "";
    var url = buildTelegramUrl(text, srcUrl);
    lastShare = { channel: "telegram", url: url, text: text };

    if (global.AegisNative && typeof global.AegisNative.shareToApp === "function") {
      try {
        global.AegisNative.shareToApp("telegram", text);
        return lastShare;
      } catch (_err) {}
    }
    openExternalUrl(url);
    return lastShare;
  }

  function shareSystem(text) {
    var msg = String(text || "");
    lastShare = { channel: "system", url: "", text: msg };
    if (global.AegisNative && typeof global.AegisNative.shareToApp === "function") {
      try {
        global.AegisNative.shareToApp("system", msg);
        return Promise.resolve(lastShare);
      } catch (_err) {}
    }
    if (global.navigator && typeof global.navigator.share === "function") {
      return global.navigator.share({ title: "AegisGlobe Alert", text: msg }).then(function () {
        return lastShare;
      }).catch(function () {
        return copyToClipboard(msg).then(function () { return lastShare; });
      });
    }
    return copyToClipboard(msg).then(function () { return lastShare; });
  }

  function formatSafeStatusText(userPos) {
    var lines = ["I'M SAFE — AegisGlobe Citizen Guard Check-In"];
    if (userPos && Number.isFinite(Number(userPos.lat)) && Number.isFinite(Number(userPos.lon))) {
      var lat = Number(userPos.lat).toFixed(4);
      var lon = Number(userPos.lon).toFixed(4);
      lines.push("Coordinates: " + lat + ", " + lon);
      lines.push("Map: https://maps.google.com/?q=" + lat + "," + lon);
    }
    lines.push("Timestamp (UTC): " + new Date().toISOString().slice(0, 19) + "Z");
    return lines.join("\n");
  }

  function buildClientBrief(hazards, feeds, options) {
    var items = Array.isArray(hazards) ? hazards : [];
    var feedList = Array.isArray(feeds) ? feeds : [];
    var opts = options || {};
    var title = opts.title || "AegisGlobe Executive Situation Brief";
    var maxItems = Math.max(1, Math.min(100, Number(opts.maxItems || 12)));
    var generatedAt = new Date().toISOString().slice(0, 19) + "Z";
    var DC = global.AegisDataClient;
    var informState = DC && DC.getState ? DC.getState().inform : null;
    var informRelease = (informState && informState.release) ? informState.release : "INFORM Risk Index";

    var counts = DC
      ? DC.computeCounts(items)
      : { total: items.length, natural: 0, non_natural: 0, red: 0, orange: 0, yellow: 0, green: 0 };

    var top = items.slice(0, maxItems);
    var okFeeds = feedList.filter(function (f) { return f.status === "OK"; }).length;
    var errFeeds = feedList.filter(function (f) { return f.status !== "OK"; }).map(function (f) { return f.feed_id; });

    var reliefwebUrlByGlide = {};
    var nonGlideExposure = 0;
    var maxExposureByGlide = {};
    var glideSet = {};
    for (var allIdx = 0; allIdx < items.length; allIdx++) {
      var cur = items[allIdx];
      var pCount = Math.max(0, Number(cur.population_exposed || 0));
      var rawG = String(cur.glide_id || "").trim().toUpperCase();
      if (DC && DC.isValidGlideId && DC.isValidGlideId(rawG)) {
        glideSet[rawG] = true;
        if (pCount > (maxExposureByGlide[rawG] || 0)) {
          maxExposureByGlide[rawG] = pCount;
        }
        if (/^https?:\/\/reliefweb\.int\//i.test(String(cur.source_url || "")) && !reliefwebUrlByGlide[rawG]) {
          reliefwebUrlByGlide[rawG] = String(cur.source_url).trim();
        }
      } else {
        nonGlideExposure += pCount;
      }
    }
    var exposureTotal = nonGlideExposure;
    var glideKeys = Object.keys(maxExposureByGlide);
    for (var gk = 0; gk < glideKeys.length; gk++) {
      exposureTotal += maxExposureByGlide[glideKeys[gk]];
    }
    var glideCount = Object.keys(glideSet).length;

    var mdLines = [
      "# " + title,
      "**Generated:** " + generatedAt + " UTC  ",
      "**Active Hazards:** " + counts.total + " (Natural: " + counts.natural + " | Non-Natural: " + counts.non_natural + ")  ",
      "**Severity Triage:** Red: " + counts.red + " | Orange: " + counts.orange + " | Yellow: " + counts.yellow + " | Green: " + counts.green + "  ",
      "**Humanitarian Context:** " + informRelease + " | GLIDE-Tracked Crises: " + glideCount + " | Reported Exposure: " + exposureTotal.toLocaleString("en-US") + "  ",
      "**Feed Telemetry:** " + okFeeds + "/" + feedList.length + " OK" + (errFeeds.length ? " (Degraded/Cached: " + errFeeds.join(", ") + ")" : ""),
      "",
      "## Priority Incidents"
    ];

    var enrichedTop = [];
    var xrefRows = [];

    if (top.length === 0) {
      mdLines.push("_No active hazards matching the current operational filter._");
    } else {
      for (var i = 0; i < top.length; i++) {
        var ev = top[i];
        var gNorm = String(ev.glide_id || "").trim().toUpperCase();
        var validG = (DC && DC.isValidGlideId && DC.isValidGlideId(gNorm)) ? gNorm : "";
        var ochaUrl = (validG && DC && DC.ochaGlideUrl) ? DC.ochaGlideUrl(validG, reliefwebUrlByGlide[validG] || "") : "";
        var pop = Math.max(0, Number(ev.population_exposed || 0));
        var inf = (DC && DC.lookupInform) ? DC.lookupInform(ev.country) : null;
        var priority = (DC && DC.computeRiskPriority) ? DC.computeRiskPriority(ev) : Number(ev.severity_score || 0);

        enrichedTop.push(Object.assign({}, ev, {
          ocha_glide_url: ochaUrl,
          inform: inf,
          risk_weighted_priority: priority
        }));

        var metric = ev.magnitude_or_metric ? " (" + ev.magnitude_or_metric + ")" : "";
        var expStr = pop > 0 ? " | Exposed: **" + pop.toLocaleString("en-US") + "**" : "";
        var infStr = inf
          ? (" | INFORM: **" + Number(inf.risk).toFixed(1) + "/10** (" + inf.class +
             ", HA " + Number(inf.hazard).toFixed(1) + " / VU " + Number(inf.vulnerability).toFixed(1) + " / CC " + Number(inf.coping).toFixed(1) + ")")
          : "";
        var glideStr = (validG && ochaUrl) ? (" | GLIDE: [`" + validG + "`](" + ochaUrl + ")") : "";

        mdLines.push(
          (i + 1) + ". **[" + String(ev.severity || "green").toUpperCase() + "] " + ev.title + "**" + metric +
          " — " + (ev.country || "Global") + " (" + (ev.region || "Global") + ") | Source: " +
          (ev.source_name || "Unknown") + " [" + (ev.provenance || "LIVE") + "]" + expStr + infStr + glideStr
        );

        if (validG || pop > 0 || inf) {
          var safeTitle = String(ev.title || "").replace(/\|/g, "/").trim();
          var safeCountry = String(ev.country || "Global").replace(/\|/g, "/").trim();
          var popCell = pop > 0 ? pop.toLocaleString("en-US") : "—";
          var gCell = (validG && ochaUrl) ? ("[`" + validG + "`](" + ochaUrl + ")") : "—";
          var infCell = inf ? (Number(inf.risk).toFixed(1) + " (" + inf.class + ")") : "—";
          xrefRows.push(
            "| " + safeTitle + " | " + safeCountry + " | " + String(ev.severity || "green").toUpperCase() +
            " | " + popCell + " | " + gCell + " | " + infCell + " | " + priority.toFixed(1) + " |"
          );
        }
      }
    }

    if (xrefRows.length > 0) {
      mdLines.push("");
      mdLines.push("## Humanitarian GLIDE & Exposure Cross-Reference");
      mdLines.push("| Incident | Country | Severity | Exposed Pop. | GLIDE / OCHA Link | INFORM Risk | Priority |");
      mdLines.push("| --- | --- | --- | ---: | --- | --- | ---: |");
      for (var r = 0; r < xrefRows.length; r++) {
        mdLines.push(xrefRows[r]);
      }
    }

    var shareLines = [
      "AEGISGLOBE SITUATION BRIEF (" + generatedAt + ")",
      "Active: " + counts.total + " | Red: " + counts.red + " | Orange: " + counts.orange +
        " | GLIDE: " + glideCount + " | Exposed: " + exposureTotal.toLocaleString("en-US")
    ];
    for (var j = 0; j < Math.min(5, enrichedTop.length); j++) {
      var s = enrichedTop[j];
      var sParts = ["- [" + String(s.severity || "green").toUpperCase() + "] " + s.title + " (" + (s.country || "Global") + ") [" + (s.source_name || "Unknown") + "]"];
      if (s.population_exposed > 0) sParts.push("Exposed: " + Number(s.population_exposed).toLocaleString("en-US"));
      if (s.inform) sParts.push("INFORM " + Number(s.inform.risk).toFixed(1));
      if (s.glide_id && DC && DC.isValidGlideId && DC.isValidGlideId(s.glide_id)) sParts.push("GLIDE " + s.glide_id);
      shareLines.push(sParts.join(" | "));
    }

    return {
      markdown: mdLines.join("\n"),
      share_text: shareLines.join("\n"),
      json: {
        generated_at: generatedAt,
        inform_release: informRelease,
        total: counts.total,
        exposure_total: exposureTotal,
        glide_count: glideCount,
        counts: counts,
        top_hazards: enrichedTop,
        feeds: feedList
      }
    };
  }

  async function generateConsultantBrief(hazards, filterState, feeds) {
    var f = filterState || {};
    var isFileProto = Boolean(global.location && global.location.protocol === "file:");
    var isNative = global.AegisDataClient && global.AegisDataClient.isNativeAndroid();

    if (!isFileProto && !isNative && typeof global.fetch === "function") {
      try {
        var payload = {
          domain: f.domain && f.domain !== "all" ? f.domain : null,
          categories: f.categories ? Array.from(f.categories) : null,
          severity: f.severities ? Array.from(f.severities) : null,
          window_hours: f.windowHours ? Number(f.windowHours) : null,
          q: f.query || null,
          lat: f.userPos && Number.isFinite(Number(f.userPos.lat)) ? Number(f.userPos.lat) : null,
          lon: f.userPos && Number.isFinite(Number(f.userPos.lon)) ? Number(f.userPos.lon) : null,
          radius_km: f.radiusKm ? Number(f.radiusKm) : null,
          event_ids: Array.isArray(hazards) && hazards.length <= 80 ? hazards.map(function (h) { return h.id; }) : null,
          title: f.title || "AegisGlobe Executive Situation Brief",
          max_items: 12
        };
        var resp = await global.fetch("./api/brief", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload)
        });
        if (resp.ok) {
          return await resp.json();
        }
      } catch (_err) {
        // Fallback to local client brief
      }
    }

    return buildClientBrief(hazards, feeds, { title: f.title });
  }

  async function copyConsultantBrief(hazards, options) {
    var brief = await generateConsultantBrief(hazards, options || {}, options && options.feeds);
    await copyToClipboard(brief.markdown);
    return brief;
  }

  function downloadTextFile(filename, content, mimeType) {
    try {
      var blob = new Blob([content], { type: mimeType || "text/plain;charset=utf-8" });
      var url = URL.createObjectURL(blob);
      var a = document.createElement("a");
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      setTimeout(function () { URL.revokeObjectURL(url); }, 1000);
      return true;
    } catch (_e) {
      return false;
    }
  }

  var adSlotEl = null;

  function setAdEmergencyHidden(hidden) {
    if (!adSlotEl) return;
    if (hidden) {
      adSlotEl.classList.add("is-emergency-hidden");
    } else {
      adSlotEl.classList.remove("is-emergency-hidden");
    }
  }

  async function initAdFootnote(containerEl) {
    adSlotEl = containerEl || document.getElementById("ad-footnote-slot");
    if (!adSlotEl) return;

    var isAndroid = global.AegisDataClient && global.AegisDataClient.isNativeAndroid();
    var host = global.location ? global.location.hostname : "";
    var proto = global.location ? global.location.protocol : "";
    var isDesktopLocal = proto === "file:" || host === "127.0.0.1" || host === "localhost" || host === "0.0.0.0" || host === "[::1]" || host === "";

    if (isAndroid || isDesktopLocal) {
      adSlotEl.hidden = true;
      adSlotEl.innerHTML = "";
      return;
    }

    // Public static web preview: optionally read monetization-config.json
    try {
      var resp = await global.fetch("./monetization-config.json", { cache: "no-store" });
      if (!resp.ok) {
        adSlotEl.hidden = true;
        return;
      }
      var cfg = await resp.json();
      if (!cfg || cfg.web_footnote_enabled === false) {
        adSlotEl.hidden = true;
        return;
      }
      var unitId = cfg.aads_unit_id ? String(cfg.aads_unit_id).trim() : "";
      var iframeSrc = cfg.web_aads_iframe_src ? String(cfg.web_aads_iframe_src).trim() : "";
      if (!iframeSrc || !/^https:\/\//i.test(iframeSrc)) {
        adSlotEl.hidden = true;
        return;
      }
      adSlotEl.hidden = false;
      var existingFrame = adSlotEl.querySelector("iframe[data-aa]");
      if (existingFrame && existingFrame.getAttribute("src") === iframeSrc) {
        return;
      }
      adSlotEl.innerHTML = "";
      var frame = document.createElement("iframe");
      if (unitId) {
        frame.setAttribute("data-aa", unitId);
      }
      frame.src = iframeSrc;
      frame.width = "320";
      frame.height = "50";
      frame.title = "Sponsored Safety Footer";
      frame.setAttribute("scrolling", "no");
      frame.setAttribute("frameborder", "0");
      frame.style.cssText = "width:320px;height:50px;border:0;overflow:hidden;display:block;margin:0 auto;";
      adSlotEl.appendChild(frame);
    } catch (_err) {
      adSlotEl.hidden = true;
    }
  }

  global.AegisShare = {
    formatHazardShareText: formatHazardShareText,
    formatSafeStatusText: formatSafeStatusText,
    buildWhatsAppUrl: buildWhatsAppUrl,
    buildTelegramUrl: buildTelegramUrl,
    shareWhatsApp: shareWhatsApp,
    shareTelegram: shareTelegram,
    shareSystem: shareSystem,
    buildClientBrief: buildClientBrief,
    generateConsultantBrief: generateConsultantBrief,
    copyConsultantBrief: copyConsultantBrief,
    copyToClipboard: copyToClipboard,
    downloadTextFile: downloadTextFile,
    initAdFootnote: initAdFootnote,
    setAdEmergencyHidden: setAdEmergencyHidden,
    getLastShare: function () { return lastShare; }
  };
})(window);
