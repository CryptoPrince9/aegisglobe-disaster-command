/**
 * AegisGlobe Command Center UI Controller.
 * Coordinates Citizen Guard, Consultant Command, 3D/2D Globe, GPS Simulator,
 * Watchlist, Survival Checklists, Situation Brief Export, and Emergency Siren Overlay.
 */
(function (global) {
  "use strict";

  var DC = global.AegisDataClient;
  var Share = global.AegisShare;

  var appState = {
    mode: "citizen",
    allHazards: [],
    filteredHazards: [],
    feeds: [],
    syncedAt: "",
    selectedHazard: null,
    activeAlertHazard: null,
    activeAlertIsTest: false,
    userPos: null,
    proximity: null,
    watchlist: [],
    guard: DC.getGuardConfig(),
    filters: {
      domain: "all",
      categories: new Set(Object.keys(DC.ALL_CATEGORIES)),
      severities: new Set(["red", "orange", "yellow", "green"]),
      windowHours: 0,
      feedId: "all",
      query: "",
      sortBy: "severity"
    },
    currentBrief: null,
    briefTab: "markdown",
    informData: null,
    informLayer: "off",
    showAllStream: false
  };

  var globe = null;
  var searchTimer = null;
  var toastTimer = null;

  function $(id) {
    return document.getElementById(id);
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = String(text);
    return node;
  }

  function showToast(message) {
    var region = $("toast-region");
    if (!region) return;
    region.innerHTML = "";
    region.appendChild(el("div", "toast-msg", message));
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      region.innerHTML = "";
    }, 3200);
  }

  function formatUtcShort(isoStr) {
    if (!isoStr) return "Offline Baseline";
    var d = new Date(isoStr);
    if (Number.isNaN(d.getTime())) return String(isoStr).slice(0, 16);
    return d.toISOString().replace("T", " ").slice(0, 16) + " UTC";
  }

  function formatNumber(n) {
    var num = Number(n || 0);
    return Number.isFinite(num) ? num.toLocaleString("en-US") : "0";
  }

  function setMode(nextMode) {
    appState.mode = nextMode === "consultant" ? "consultant" : "citizen";
    var isCitizen = appState.mode === "citizen";
    document.body.classList.toggle("mode-citizen", isCitizen);
    document.body.classList.toggle("mode-consultant", !isCitizen);

    $("mode-citizen-btn").classList.toggle("is-active", isCitizen);
    $("mode-citizen-btn").setAttribute("aria-selected", String(isCitizen));
    $("mode-consultant-btn").classList.toggle("is-active", !isCitizen);
    $("mode-consultant-btn").setAttribute("aria-selected", String(!isCitizen));

    $("citizen-panel").hidden = !isCitizen;
    $("consultant-panel").hidden = isCitizen;

    updateMobileSheetSummary();
  }

  function updateMobileSheetSummary() {
    var summary = $("mobile-sheet-summary");
    if (!summary) return;
    if (appState.mode === "citizen") {
      var st = appState.proximity ? appState.proximity.status : "STANDBY";
      summary.textContent = "Citizen Guard · " + st + " (" + appState.allHazards.length + ")";
    } else {
      summary.textContent = "Consultant Stream (" + appState.filteredHazards.length + "/" + appState.allHazards.length + ")";
    }
  }

  function toggleMobileSheet(forceExpand) {
    var drawer = $("tactical-drawer");
    var btn = $("mobile-sheet-toggle");
    var chev = $("mobile-sheet-chevron");
    if (!drawer || !btn) return;
    var currentlyExpanded = drawer.classList.contains("drawer-expanded-mobile");
    var expand = typeof forceExpand === "boolean" ? forceExpand : !currentlyExpanded;
    drawer.classList.toggle("drawer-expanded-mobile", expand);
    drawer.classList.toggle("drawer-collapsed-mobile", !expand);
    btn.setAttribute("aria-expanded", String(expand));
    if (chev) chev.textContent = expand ? "Collapse ▼" : "Expand ▲";
  }

  function updateZoomReadout(zoomState) {
    var z = zoomState || (globe ? globe.getZoomState() : null);
    if (!z) return;
    var readout = $("globe-zoom-readout");
    if (readout) {
      readout.textContent = String(z.mode).toUpperCase() + " · " + z.zoom.toFixed(2) + "x · " + z.hazardCount;
    }
    var toggleBtn = $("btn-toggle-renderer");
    if (toggleBtn) {
      toggleBtn.textContent = z.mode === "webgl" ? "3D" : "2D";
    }
  }

  function populatePresetsAndTaxonomy() {
    // Watchlist city presets
    var wSelect = $("watchlist-preset-select");
    if (wSelect) {
      wSelect.innerHTML = "";
      DC.CITY_PRESETS.forEach(function (c, idx) {
        var opt = el("option", "", c.name);
        opt.value = String(idx);
        wSelect.appendChild(opt);
      });
    }

    // Checklist selector (all 28)
    var cSelect = $("checklist-category-select");
    if (cSelect) {
      cSelect.innerHTML = "";
      var groups = [
        { label: "Natural & Biological (" + Object.keys(DC.NATURAL_CATEGORIES).length + ")", map: DC.NATURAL_CATEGORIES },
        { label: "Geopolitical, Economic & Non-Natural (" + Object.keys(DC.NON_NATURAL_CATEGORIES).length + ")", map: DC.NON_NATURAL_CATEGORIES }
      ];
      groups.forEach(function (g) {
        var optgroup = document.createElement("optgroup");
        optgroup.label = g.label;
        Object.keys(g.map).forEach(function (key) {
          var meta = g.map[key];
          var opt = el("option", "", meta.label);
          opt.value = key;
          optgroup.appendChild(opt);
        });
        cSelect.appendChild(optgroup);
      });
    }

    buildSubcategoryChips("natural", DC.NATURAL_CATEGORIES, $("natural-subcat-list"));
    buildSubcategoryChips("non_natural", DC.NON_NATURAL_CATEGORIES, $("non-natural-subcat-list"));
  }

  function buildSubcategoryChips(groupName, categoryMap, container) {
    if (!container) return;
    container.innerHTML = "";
    Object.keys(categoryMap).forEach(function (key) {
      var meta = categoryMap[key];
      var btn = el("button", "subcat-chip is-selected");
      btn.type = "button";
      btn.setAttribute("data-subcat", key);
      btn.setAttribute("data-group", groupName);
      btn.setAttribute("aria-pressed", "true");

      var dot = el("span", "cat-dot");
      dot.style.background = meta.color || "#22D3EE";
      var label = el("span", "cat-label", meta.label);
      var count = el("span", "cat-count tabular", "0");
      count.id = "subcat-count-" + key;

      btn.appendChild(dot);
      btn.appendChild(label);
      btn.appendChild(count);

      btn.addEventListener("click", function () {
        if (appState.filters.categories.has(key)) {
          appState.filters.categories.delete(key);
        } else {
          appState.filters.categories.add(key);
        }
        syncSubcatChipVisuals();
        applyFiltersAndRender();
      });

      container.appendChild(btn);
    });
  }

  function syncSubcatChipVisuals() {
    var chips = document.querySelectorAll(".subcat-chip");
    var natSel = 0;
    var nonNatSel = 0;
    chips.forEach(function (chip) {
      var key = chip.getAttribute("data-subcat");
      var grp = chip.getAttribute("data-group");
      var active = appState.filters.categories.has(key);
      chip.classList.toggle("is-selected", active);
      chip.setAttribute("aria-pressed", String(active));
      if (active) {
        if (grp === "natural") natSel++;
        else nonNatSel++;
      }
    });
    var natTotal = Object.keys(DC.NATURAL_CATEGORIES || {}).length;
    var nonNatTotal = Object.keys(DC.NON_NATURAL_CATEGORIES || {}).length;
    if ($("nat-cat-selected-count")) $("nat-cat-selected-count").textContent = natSel + "/" + natTotal;
    if ($("nonnat-cat-selected-count")) $("nonnat-cat-selected-count").textContent = nonNatSel + "/" + nonNatTotal;
  }

  function refreshSimulatorPresets() {
    var simSelect = $("sim-city-select");
    if (!simSelect) return;
    simSelect.innerHTML = "";
    simSelect.appendChild(el("option", "", "Select preset city or Red hazard..."));

    var redOfficial = appState.allHazards.find(function (h) {
      return h.severity === "red" && h.siren_eligible;
    }) || appState.allHazards.find(function (h) {
      return h.siren_eligible;
    });

    if (redOfficial) {
      var rOpt = el("option", "", "Nearest Red Alert: " + redOfficial.title.slice(0, 42));
      rOpt.value = redOfficial.lat + "," + redOfficial.lon;
      simSelect.appendChild(rOpt);
    }

    DC.CITY_PRESETS.forEach(function (c) {
      var opt = el("option", "", c.name + " (" + c.lat.toFixed(2) + ", " + c.lon.toFixed(2) + ")");
      opt.value = c.lat + "," + c.lon;
      simSelect.appendChild(opt);
    });
  }

  function refreshFeedFilterDropdown() {
    var select = $("feed-filter-select");
    if (!select) return;
    var prev = select.value || "all";
    select.innerHTML = "";
    select.appendChild(el("option", "", "All Verified Feeds")).value = "all";

    var seen = new Map();
    appState.feeds.forEach(function (f) {
      if (f && f.feed_id) {
        seen.set(String(f.feed_id).toLowerCase(), f.name || f.feed_id);
      }
    });
    appState.allHazards.forEach(function (h) {
      var fid = String(h.feed_id || "").toLowerCase();
      if (fid && !seen.has(fid)) {
        seen.set(fid, h.source_name || fid);
      }
    });

    Array.from(seen.entries()).sort(function (a, b) {
      return a[1].localeCompare(b[1]);
    }).forEach(function (entry) {
      var opt = el("option", "", entry[1]);
      opt.value = entry[0];
      select.appendChild(opt);
    });

    if (seen.has(prev)) select.value = prev;
  }

  function applyFiltersAndRender() {
    // 1. Facet counts independent of domain/subcategory selection
    var facetBase = DC.filterHazards(appState.allHazards, {
      domain: "all",
      categories: null,
      severities: appState.filters.severities,
      windowHours: appState.filters.windowHours,
      feedId: appState.filters.feedId,
      query: appState.filters.query
    });
    var facetCounts = DC.computeCounts(facetBase);

    if ($("count-domain-all")) $("count-domain-all").textContent = formatNumber(facetCounts.total);
    if ($("count-domain-natural")) $("count-domain-natural").textContent = formatNumber(facetCounts.natural);
    if ($("count-domain-non-natural")) $("count-domain-non-natural").textContent = formatNumber(facetCounts.non_natural);

    Object.keys(DC.ALL_CATEGORIES).forEach(function (key) {
      var badge = $("subcat-count-" + key);
      if (badge) {
        badge.textContent = String(facetCounts.by_subcategory[key] || 0);
      }
    });

    // 2. Apply full filter state
    var filtered = DC.filterHazards(appState.allHazards, {
      domain: appState.filters.domain,
      categories: appState.filters.categories,
      severities: appState.filters.severities,
      windowHours: appState.filters.windowHours,
      feedId: appState.filters.feedId,
      query: appState.filters.query,
      userPos: appState.userPos,
      sortBy: appState.filters.sortBy
    });

    appState.filteredHazards = filtered;

    if (globe) {
      globe.setHazards(filtered);
      updateZoomReadout();
    }

    renderConsultantStream(filtered);
    renderCitizenStream();
    updateMobileSheetSummary();
  }

  function buildIncidentCard(ev, showDistance) {
    var card = el("button", "incident-card");
    card.type = "button";
    card.setAttribute("data-hazard-id", ev.id);
    if (appState.selectedHazard && appState.selectedHazard.id === ev.id) {
      card.classList.add("is-selected");
    }

    var top = el("div", "incident-top");
    var sevPill = el("span", "sev-pill sev-" + ev.severity, ev.severity.toUpperCase());
    top.appendChild(sevPill);

    var tagText = (ev.domain === "natural" ? "NATURAL" : "NON-NAT") + " · " + ev.category;
    top.appendChild(el("span", "tag", tagText));
    top.appendChild(el("span", "tag", ev.provenance));

    var title = el("div", "incident-title", ev.title);

    var meta = el("div", "incident-meta tabular");
    meta.appendChild(el("span", "", ev.country || "Global"));
    if (showDistance && Number.isFinite(Number(ev.distance_km))) {
      meta.appendChild(el("span", "", ev.distance_km.toFixed(1) + " km away"));
    }
    if (ev.population_exposed > 0) {
      meta.appendChild(el("span", "", formatNumber(ev.population_exposed) + " exposed"));
    }
    var inf = DC.lookupInform ? DC.lookupInform(ev.country) : null;
    if (inf && Number.isFinite(Number(inf.risk))) {
      var infCls = inf.risk >= 6.5 ? "inform-vhigh"
        : (inf.risk >= 5.0 ? "inform-high"
          : (inf.risk >= 3.5 ? "inform-med"
            : (inf.risk >= 2.0 ? "inform-low" : "inform-vlow")));
      meta.appendChild(el("span", "inform-pill " + infCls, "INFORM " + Number(inf.risk).toFixed(1)));
    }
    if (ev.magnitude_or_metric) {
      meta.appendChild(el("span", "", ev.magnitude_or_metric));
    }
    meta.appendChild(el("span", "", ev.source_name));

    card.appendChild(top);
    card.appendChild(title);
    card.appendChild(meta);

    card.addEventListener("click", function () {
      selectHazard(ev, true);
    });
    return card;
  }

  function renderConsultantStream(filtered) {
    var listEl = $("consultant-incident-list");
    var countEl = $("consultant-stream-count");
    var emptyEl = $("empty-filter-state");
    if (!listEl || !countEl || !emptyEl) return;

    countEl.textContent = formatNumber(filtered.length) + " of " + formatNumber(appState.allHazards.length) + " hazards";
    listEl.innerHTML = "";

    if (filtered.length === 0) {
      emptyEl.hidden = false;
      return;
    }

    emptyEl.hidden = true;
    var limit = appState.showAllStream ? filtered.length : Math.min(80, filtered.length);
    var frag = document.createDocumentFragment();
    for (var i = 0; i < limit; i++) {
      frag.appendChild(buildIncidentCard(filtered[i], Boolean(appState.userPos)));
    }
    listEl.appendChild(frag);

    if (filtered.length > limit) {
      var moreBtn = el("button", "btn btn-secondary btn-sm btn-block", "Show All " + filtered.length + " Hazards");
      moreBtn.type = "button";
      moreBtn.addEventListener("click", function () {
        appState.showAllStream = true;
        renderConsultantStream(appState.filteredHazards);
      });
      listEl.appendChild(moreBtn);
    }
  }

  function renderCitizenStream() {
    var listEl = $("citizen-incident-list");
    var countEl = $("citizen-feed-count");
    if (!listEl || !countEl) return;

    var items = DC.filterHazards(appState.allHazards, {
      userPos: appState.userPos,
      sortBy: appState.userPos ? "distance" : "severity"
    });

    var top = items.slice(0, 25);
    countEl.textContent = String(items.length);
    listEl.innerHTML = "";
    var frag = document.createDocumentFragment();
    top.forEach(function (ev) {
      frag.appendChild(buildIncidentCard(ev, Boolean(appState.userPos)));
    });
    listEl.appendChild(frag);
  }

  function selectHazard(hazard, flyToPin) {
    appState.selectedHazard = hazard || null;
    var inspector = $("event-inspector");
    if (!inspector) return;

    if (!hazard) {
      inspector.hidden = true;
      document.body.classList.remove("inspector-open");
      if (globe) globe.selectHazard(null);
      return;
    }

    document.body.classList.add("inspector-open");
    inspector.hidden = false;

    var sevBadge = $("inspector-sev-badge");
    sevBadge.className = "sev-badge sev-pill sev-" + hazard.severity;
    sevBadge.textContent = hazard.severity.toUpperCase();

    var domBadge = $("inspector-domain-badge");
    domBadge.className = "domain-badge " + (hazard.domain === "natural" ? "is-natural" : "is-non-natural");
    domBadge.textContent = hazard.domain === "natural" ? "Natural" : "Non-Natural";

    $("inspector-prov-badge").textContent = hazard.provenance || "LIVE";

    var sirenBadge = $("inspector-siren-badge");
    sirenBadge.className = "siren-badge " + (hazard.siren_eligible ? "is-eligible" : "is-advisory");
    sirenBadge.textContent = hazard.siren_eligible ? "SIREN ELIGIBLE" : "ADVISORY ONLY";

    $("inspector-category").textContent = hazard.category;
    $("inspector-title").textContent = hazard.title;
    $("inspector-summary").textContent = hazard.summary || "No additional narrative provided by upstream feed.";
    $("inspector-coords").textContent = hazard.lat.toFixed(4) + ", " + hazard.lon.toFixed(4);
    $("inspector-radius").textContent = hazard.radius_km + " km" +
      (Number.isFinite(Number(hazard.distance_km)) ? " (" + hazard.distance_km.toFixed(1) + " km from GPS)" : "");
    $("inspector-metric").textContent = hazard.magnitude_or_metric || "—";
    $("inspector-exposure").textContent = hazard.population_exposed > 0 ? formatNumber(hazard.population_exposed) + " est." : "—";
    $("inspector-location").textContent = (hazard.country || "Global") + " / " + (hazard.region || "Global");

    var glideEl = $("inspector-glide");
    if (glideEl) {
      glideEl.innerHTML = "";
      var rawGlide = String(hazard.glide_id || "").trim().toUpperCase();
      if (DC.isValidGlideId && DC.isValidGlideId(rawGlide)) {
        var ochaUrl = DC.ochaGlideUrl(rawGlide, hazard.source_url);
        if (ochaUrl && /^https?:\/\//i.test(ochaUrl)) {
          var gLink = document.createElement("a");
          gLink.id = "inspector-glide-link";
          gLink.className = "glide-inline-link";
          gLink.href = ochaUrl;
          gLink.target = "_blank";
          gLink.rel = "noopener noreferrer";
          gLink.textContent = rawGlide + " (OCHA ↗)";
          glideEl.appendChild(gLink);
        } else {
          glideEl.textContent = rawGlide;
        }
      } else {
        glideEl.textContent = "—";
      }
    }

    var informEl = $("inspector-inform");
    if (informEl) {
      var hInf = DC.lookupInform ? DC.lookupInform(hazard.country) : null;
      if (hInf && Number.isFinite(Number(hInf.risk))) {
        informEl.textContent = Number(hInf.risk).toFixed(1) + "/10 " + hInf.class +
          " (HA " + Number(hInf.hazard).toFixed(1) + " · VU " + Number(hInf.vulnerability).toFixed(1) + " · CC " + Number(hInf.coping).toFixed(1) + ")";
      } else {
        informEl.textContent = "—";
      }
    }

    $("inspector-source").textContent = hazard.source_name + " (" + hazard.source_type + ")";
    $("inspector-published").textContent = formatUtcShort(hazard.published_at);

    var srcLink = $("inspector-source-link");
    if (srcLink) {
      var rawSourceUrl = typeof hazard.source_url === "string" ? hazard.source_url.trim() : "";
      if (/^https?:\/\//i.test(rawSourceUrl)) {
        srcLink.href = rawSourceUrl;
        srcLink.hidden = false;
        srcLink.removeAttribute("aria-disabled");
      } else {
        srcLink.href = "#";
        srcLink.hidden = true;
        srcLink.setAttribute("aria-disabled", "true");
      }
    }

    if (globe) {
      globe.selectHazard(hazard.id);
      if (flyToPin) {
        globe.flyTo(hazard.lat, hazard.lon, Math.max(globe.getZoomState().zoom, 3.0));
      }
    }
  }

  function checkWatchlistSiren(evaluatedPins) {
    if (!appState.guard.armed || !appState.guard.sirenForWatchlist) return;
    if (DC.isNativeAndroid()) return;
    var overlay = $("emergency-alert-overlay");
    if (overlay && !overlay.hidden) return;
    for (var i = 0; i < evaluatedPins.length; i++) {
      var pin = evaluatedPins[i];
      if (pin.status === "ALERT" && Array.isArray(pin.unacknowledgedMatches) && pin.unacknowledgedMatches.length > 0) {
        openEmergencyAlert(pin.unacknowledgedMatches[0], {
          isWatchlist: true,
          watchlistName: pin.name
        });
        return;
      }
    }
  }

  function renderWatchlist(options) {
    var opts = options || {};
    var listEl = $("watchlist-cards");
    var badge = $("watchlist-count-badge");
    if (!listEl || !badge) return;

    var evaluated = DC.evaluateWatchlist(appState.allHazards, appState.watchlist, appState.guard.minSeverity, {
      acknowledgedIds: DC.getAcknowledgedIds()
    });
    badge.textContent = String(evaluated.length);
    if (globe) globe.setWatchlistLocations(evaluated);

    listEl.innerHTML = "";
    if (evaluated.length === 0) {
      listEl.appendChild(el("p", "muted-note", "No saved family locations yet. Add a city or custom pin above."));
      return;
    }

    evaluated.forEach(function (pin) {
      var item = el("div", "watchlist-item" + (pin.status === "ALERT" ? " is-alert" : ""));
      var info = el("div", "watchlist-info");
      info.appendChild(el("div", "watchlist-name", pin.name));
      var distTxt = Number.isFinite(pin.nearestDistanceKm) ? " · Nearest: " + pin.nearestDistanceKm.toFixed(1) + " km" : "";
      info.appendChild(el("div", "watchlist-meta tabular", pin.status + " · " + pin.radiusKm + " km" + distTxt));

      var actions = el("div", "watchlist-actions");
      var flyBtn = el("button", "btn btn-secondary btn-sm", "Fly");
      flyBtn.type = "button";
      flyBtn.addEventListener("click", function () {
        if (globe) globe.flyTo(pin.lat, pin.lon, 3.5);
      });

      var rmBtn = el("button", "btn btn-secondary btn-sm", "×");
      rmBtn.type = "button";
      rmBtn.setAttribute("aria-label", "Remove " + pin.name);
      rmBtn.addEventListener("click", function () {
        appState.watchlist = appState.watchlist.filter(function (w) { return w.id !== pin.id; });
        DC.saveWatchlist(appState.watchlist);
        renderWatchlist();
      });

      actions.appendChild(flyBtn);
      actions.appendChild(rmBtn);
      item.appendChild(info);
      item.appendChild(actions);
      listEl.appendChild(item);
    });

    if (!opts.suppressSiren) {
      checkWatchlistSiren(evaluated);
    }
  }

  function syncGuardControlsUI() {
    var g = appState.guard;
    var toggleBtn = $("btn-toggle-guard");
    var armedTag = $("guard-armed-tag");
    if (toggleBtn) {
      toggleBtn.textContent = g.armed ? "Disarm GPS Guard" : "Arm GPS Guard";
      toggleBtn.classList.toggle("is-armed", Boolean(g.armed));
    }
    if (armedTag) {
      armedTag.textContent = g.armed ? "ARMED" : "DISARMED";
      armedTag.className = "tag " + (g.armed ? "tag-armed" : "tag-muted");
    }

    document.querySelectorAll("#citizen-radius-group .pill-btn").forEach(function (btn) {
      btn.classList.toggle("is-selected", Number(btn.getAttribute("data-radius")) === Number(g.radiusKm));
    });

    if ($("citizen-min-severity")) $("citizen-min-severity").value = g.minSeverity || "orange";
    if ($("chk-siren-watchlist")) $("chk-siren-watchlist").checked = Boolean(g.sirenForWatchlist);
    if ($("chk-dnd-override")) $("chk-dnd-override").checked = Boolean(g.dndOverride);
    if ($("btn-native-notif-settings")) $("btn-native-notif-settings").hidden = !DC.isNativeAndroid();
  }

  function applyUserLocation(lat, lon, radiusKm, options) {
    var opts = options || {};
    var cLat = DC.clampLat(lat);
    var wLon = DC.wrapLon(lon);
    var rKm = Number(radiusKm || appState.guard.radiusKm || 100);

    appState.userPos = {
      lat: cLat,
      lon: wLon,
      label: opts.label || "GPS"
    };

    var ackIds = opts.ignoreAcknowledged ? new Set() : DC.getAcknowledgedIds();
    var prox = DC.evaluateProximity(appState.allHazards, appState.userPos, rKm, appState.guard.minSeverity, {
      acknowledgedIds: ackIds
    });
    appState.proximity = prox;

    if (globe) {
      globe.setUserLocation(cLat, wLon, rKm, {
        status: prox.status,
        label: opts.label || "GPS"
      });
    }

    updateProximityBanner(prox);
    applyFiltersAndRender();

    var triggerMatches = opts.ignoreAcknowledged ? prox.sirenMatches : prox.unacknowledgedSirenMatches;
    if (opts.autoAlert !== false && triggerMatches.length > 0 && (appState.guard.armed || opts.isSimulated)) {
      openEmergencyAlert(triggerMatches[0], { isSimulated: Boolean(opts.isSimulated) });
    }
    return prox;
  }

  function updateProximityBanner(prox) {
    var banner = $("citizen-safety-banner");
    var badge = $("citizen-status-badge");
    var coords = $("citizen-coords-readout");
    var headline = $("citizen-status-headline");
    var sub = $("citizen-status-sub");
    var actions = $("citizen-alert-actions");
    var headerPill = $("header-gps-pill");
    var headerLabel = $("header-gps-label");

    if (!banner || !prox || !prox.hasLocation) {
      if (headerPill) headerPill.className = "gps-pill status-standby";
      if (headerLabel) headerLabel.textContent = "STANDBY";
      return;
    }

    var stClass = prox.status === "ALERT" ? "alert" : (prox.status === "WATCH" ? "watch" : "safe");
    banner.className = "safety-banner state-" + stClass;
    badge.textContent = prox.status;
    coords.textContent = appState.userPos.lat.toFixed(3) + ", " + appState.userPos.lon.toFixed(3) + " (" + prox.radiusKm + " km)";

    if (headerPill) headerPill.className = "gps-pill status-" + stClass;
    if (headerLabel) headerLabel.textContent = prox.status;

    if (prox.status === "ALERT") {
      var top = prox.sirenMatches[0];
      headline.textContent = prox.sirenMatches.length + " authoritative alert(s) inside " + prox.radiusKm + " km!";
      sub.textContent = top.title + " (" + top.distance_km.toFixed(1) + " km away)";
      actions.hidden = false;
    } else if (prox.status === "WATCH") {
      var near = prox.nearbyAll[0];
      headline.textContent = prox.nearbyAll.length + " lower/advisory hazard(s) inside " + prox.radiusKm + " km";
      sub.textContent = near.title + " (" + near.distance_km.toFixed(1) + " km away) — no siren threshold met.";
      actions.hidden = false;
    } else {
      headline.textContent = "SAFE — No active hazards within " + prox.radiusKm + " km";
      sub.textContent = prox.nearestHazard
        ? "Nearest global hazard: " + prox.nearestHazard.title + " (" + prox.nearestDistanceKm.toFixed(1) + " km)"
        : "No active hazards loaded.";
      actions.hidden = true;
    }
  }

  function openEmergencyAlert(hazard, options) {
    var opts = options || {};
    if (opts.allowNative && DC.triggerNativeSirenIfAvailable()) {
      return;
    }

    var target = hazard || appState.allHazards.find(function (h) { return h.siren_eligible; }) || appState.allHazards[0] || {
      id: "test-siren-alert",
      subcategory: "earthquake",
      category: "Earthquake",
      severity: "red",
      title: "AegisGlobe Emergency Siren Verification",
      summary: "Test of Citizen Guard full-screen takeover and dual-tone Web Audio siren.",
      lat: 30.0444,
      lon: 31.2357,
      country: "Simulation",
      source_name: "AegisGlobe Guard",
      provenance: "LIVE",
      distance_km: 0
    };

    appState.activeAlertHazard = target;
    appState.activeAlertIsTest = Boolean(opts.isTest);
    var overlay = $("emergency-alert-overlay");
    $("alert-hazard-title").textContent = "[" + String(target.severity || "red").toUpperCase() + "] " + target.title;
    var distStr = Number.isFinite(Number(target.distance_km)) ? (Number(target.distance_km).toFixed(1) + " km from " + (opts.isWatchlist ? "Watchlist" : "GPS") + " · ") : "";
    var contextTag = opts.isTest
      ? " · TEST DRILL"
      : (opts.isWatchlist
        ? (" · WATCHLIST: " + (opts.watchlistName || "Saved Pin"))
        : (opts.isSimulated ? " · SIMULATED GPS" : ""));
    $("alert-hazard-meta").textContent = distStr + (target.country || "Global") + " · " + (target.source_name || "Official Feed") + contextTag;
    $("alert-hazard-summary").textContent = target.summary || "Follow official civil defense instructions immediately.";

    var audioRes = DC.playSirenTone();
    $("alert-siren-status").textContent = audioRes.audioState === "playing"
      ? "SIREN PLAYING (880/1320Hz)"
      : "VISUAL + SIREN ARMED (" + audioRes.audioState.toUpperCase() + ")";

    Share.setAdEmergencyHidden(true);
    overlay.hidden = false;
  }

  function dismissEmergencyAlert() {
    DC.stopSirenTone();
    var wasTest = Boolean(appState.activeAlertIsTest);
    appState.activeAlertIsTest = false;
    if (!wasTest && appState.activeAlertHazard && appState.activeAlertHazard.id && appState.activeAlertHazard.id !== "test-siren-alert") {
      DC.acknowledgeHazardId(appState.activeAlertHazard.id);
    }
    appState.activeAlertHazard = null;
    $("emergency-alert-overlay").hidden = true;
    Share.setAdEmergencyHidden(false);
    if (appState.userPos) {
      var prox = DC.evaluateProximity(appState.allHazards, appState.userPos, appState.guard.radiusKm, appState.guard.minSeverity, {
        acknowledgedIds: DC.getAcknowledgedIds()
      });
      appState.proximity = prox;
      updateProximityBanner(prox);
    }
    renderWatchlist({ suppressSiren: true });
  }

  function openChecklistsModal(initialSubcat) {
    var select = $("checklist-category-select");
    if (select && initialSubcat && DC.ALL_CATEGORIES[initialSubcat]) {
      select.value = initialSubcat;
    }
    renderChecklistSteps(select ? select.value : "earthquake");
    $("checklists-modal").hidden = false;
  }

  function renderChecklistSteps(subcatKey) {
    var meta = DC.ALL_CATEGORIES[subcatKey] || DC.NATURAL_CATEGORIES.earthquake;
    var steps = (DC.getState().checklists || DC.SURVIVAL_CHECKLISTS)[subcatKey] || [];
    $("checklist-category-desc").textContent = meta.description || "";
    var list = $("checklist-steps-list");
    list.innerHTML = "";
    steps.forEach(function (step) {
      list.appendChild(el("li", "", step));
    });
  }

  function openFeedsModal() {
    var tbody = $("feeds-table-body");
    var bar = $("feeds-summary-bar");
    tbody.innerHTML = "";
    var feeds = appState.feeds || [];
    var ok = feeds.filter(function (f) { return f.status === "OK"; }).length;
    bar.textContent = ok + "/" + feeds.length + " Feeds Healthy · Snapshot: " + formatUtcShort(appState.syncedAt);

    if (feeds.length === 0) {
      var tr = document.createElement("tr");
      var td = el("td", "", "Using bundled offline snapshot (" + appState.allHazards.length + " events).");
      td.colSpan = 6;
      tr.appendChild(td);
      tbody.appendChild(tr);
    } else {
      feeds.forEach(function (f) {
        var row = document.createElement("tr");
        row.appendChild(el("td", "", f.name || f.feed_id));
        row.appendChild(el("td", "", f.source_type || "—"));
        var stCell = el("td", "tabular", f.status || "—");
        stCell.style.color = f.status === "OK" ? "#22C55E" : "#EF4444";
        row.appendChild(stCell);
        row.appendChild(el("td", "tabular", String(f.event_count || 0)));
        row.appendChild(el("td", "tabular", String(f.cached_count || 0)));
        row.appendChild(el("td", "tabular", Math.round(Number(f.latency_ms || 0)) + " ms"));
        tbody.appendChild(row);
      });
    }
    $("feeds-modal").hidden = false;
  }

  async function openBriefModal() {
    var brief = await Share.copyConsultantBrief(appState.filteredHazards, {
      domain: appState.filters.domain,
      categories: appState.filters.categories,
      severities: appState.filters.severities,
      windowHours: appState.filters.windowHours,
      query: appState.filters.query,
      userPos: appState.userPos,
      radiusKm: appState.guard.radiusKm,
      feeds: appState.feeds
    });
    appState.currentBrief = brief;
    appState.briefTab = "markdown";
    syncBriefModalView();
    $("brief-modal").hidden = false;
    showToast("Situation Brief generated & Markdown copied");
  }

  function syncBriefModalView() {
    if (!appState.currentBrief) return;
    var isMd = appState.briefTab === "markdown";
    $("brief-tab-md").classList.toggle("is-selected", isMd);
    $("brief-tab-json").classList.toggle("is-selected", !isMd);
    $("brief-preview-text").value = isMd
      ? appState.currentBrief.markdown
      : JSON.stringify(appState.currentBrief.json, null, 2);
  }

  async function refreshTelemetry(isManualSync, options) {
    var dot = $("sync-status-dot");
    if (dot) dot.classList.add("is-syncing");

    var data = isManualSync
      ? await DC.syncNow()
      : await DC.loadHazards(options || {});
    appState.allHazards = data.hazards || [];
    appState.feeds = data.feeds || [];
    appState.syncedAt = data.syncedAt || "";

    var isOfflineMode = data.sourceMode === "offline_baseline"
      || data.sourceMode === "android_offline_cache"
      || data.sourceMode === "empty";

    if (dot) {
      dot.classList.remove("is-syncing");
      dot.classList.toggle("is-offline", isOfflineMode);
    }

    $("header-hazard-count").textContent = formatNumber(appState.allHazards.length);
    $("header-sync-time").textContent = formatUtcShort(appState.syncedAt);

    var feeds = appState.feeds;
    var okCount = feeds.filter(function (f) { return f.status === "OK"; }).length;
    $("header-feeds-badge").textContent = (!isOfflineMode && feeds.length > 0)
      ? (okCount + "/" + feeds.length)
      : "OFFLINE";

    refreshFeedFilterDropdown();
    refreshSimulatorPresets();
    renderWatchlist();
    applyFiltersAndRender();

    if (appState.userPos) {
      applyUserLocation(appState.userPos.lat, appState.userPos.lon, appState.guard.radiusKm, { autoAlert: false });
    }
  }

  function bindUIEvents() {
    // Mode Tabs
    $("mode-citizen-btn").addEventListener("click", function () { setMode("citizen"); });
    $("mode-consultant-btn").addEventListener("click", function () { setMode("consultant"); });
    $("header-gps-pill").addEventListener("click", function () { setMode("citizen"); });

    // Mobile Bottom Sheet
    $("mobile-sheet-toggle").addEventListener("click", function () { toggleMobileSheet(); });

    // Top Sync & Feeds
    $("btn-sync-now").addEventListener("click", function () {
      showToast("Syncing live feeds...");
      refreshTelemetry(true).then(function () {
        showToast("Synced " + appState.allHazards.length + " active hazards");
      });
    });
    $("btn-open-feeds").addEventListener("click", openFeedsModal);

    // Globe Floating Controls
    $("btn-zoom-in").addEventListener("click", function () { if (globe) globe.zoomIn(); });
    $("btn-zoom-out").addEventListener("click", function () { if (globe) globe.zoomOut(); });
    $("btn-zoom-reset").addEventListener("click", function () { if (globe) globe.resetView(); });
    $("btn-toggle-renderer").addEventListener("click", function () {
      if (!globe) return;
      var next = globe.getZoomState().mode === "webgl" ? "2d" : "webgl";
      globe.setRendererMode(next);
      updateZoomReadout();
    });

    function syncArmedGuardConfig(recheckLocation) {
      if (appState.guard.armed) {
        appState.guard = DC.armGuard(
          appState.guard.radiusKm,
          appState.guard.minSeverity,
          appState.guard.dndOverride,
          appState.guard.sirenForWatchlist
        );
      }
      syncGuardControlsUI();
      if (recheckLocation && appState.userPos) {
        applyUserLocation(appState.userPos.lat, appState.userPos.lon, appState.guard.radiusKm, {
          autoAlert: Boolean(appState.guard.armed)
        });
      }
      renderWatchlist();
    }

    // Citizen Guard Controls
    $("btn-toggle-guard").addEventListener("click", function () {
      if (appState.guard.armed) {
        appState.guard = DC.disarmGuard();
        syncGuardControlsUI();
        showToast("GPS Guard disarmed");
      } else {
        appState.guard = DC.armGuard(
          appState.guard.radiusKm,
          appState.guard.minSeverity,
          appState.guard.dndOverride,
          appState.guard.sirenForWatchlist
        );
        syncGuardControlsUI();
        renderWatchlist();
        showToast("GPS Guard armed (" + appState.guard.radiusKm + " km)");
        DC.getCurrentLocation().then(function (pos) {
          applyUserLocation(pos.lat, pos.lon, appState.guard.radiusKm, { label: "LIVE GPS", autoAlert: true });
          if (globe) globe.flyTo(pos.lat, pos.lon, 3.2);
        }).catch(function () {
          showToast("Guard armed — allow browser GPS or simulate a pin");
        });
      }
    });

    $("btn-use-gps").addEventListener("click", function () {
      DC.getCurrentLocation().then(function (pos) {
        applyUserLocation(pos.lat, pos.lon, appState.guard.radiusKm, { label: "LIVE GPS", autoAlert: true });
        if (globe) globe.flyTo(pos.lat, pos.lon, 3.4);
        showToast("GPS locked: " + pos.lat.toFixed(3) + ", " + pos.lon.toFixed(3));
      }).catch(function () {
        showToast("Device GPS unavailable; use Consultant GPS Simulator or Watchlist");
      });
    });

    document.querySelectorAll("#citizen-radius-group .pill-btn").forEach(function (btn) {
      btn.addEventListener("click", function () {
        var r = Number(btn.getAttribute("data-radius") || 100);
        appState.guard = DC.saveGuardConfig({ radiusKm: r });
        syncArmedGuardConfig(true);
      });
    });

    $("citizen-min-severity").addEventListener("change", function (e) {
      appState.guard = DC.saveGuardConfig({ minSeverity: e.target.value });
      syncArmedGuardConfig(true);
    });

    $("chk-siren-watchlist").addEventListener("change", function (e) {
      appState.guard = DC.saveGuardConfig({ sirenForWatchlist: e.target.checked });
      syncArmedGuardConfig(false);
    });

    $("chk-dnd-override").addEventListener("change", function (e) {
      appState.guard = DC.saveGuardConfig({ dndOverride: e.target.checked });
      syncArmedGuardConfig(false);
    });

    $("btn-test-siren").addEventListener("click", function () {
      openEmergencyAlert(appState.selectedHazard, { isTest: true, allowNative: true });
    });

    $("btn-native-notif-settings").addEventListener("click", function () {
      DC.openSystemNotificationSettings();
    });

    $("btn-fly-nearest").addEventListener("click", function () {
      if (appState.proximity && appState.proximity.nearestHazard) {
        selectHazard(appState.proximity.nearestHazard, true);
      }
    });

    $("btn-nearest-checklist").addEventListener("click", function () {
      var h = appState.proximity && appState.proximity.nearestHazard;
      openChecklistsModal(h ? h.subcategory : "earthquake");
    });

    // Watchlist
    $("btn-add-preset-pin").addEventListener("click", function () {
      var idx = Number($("watchlist-preset-select").value || 0);
      var preset = DC.CITY_PRESETS[idx];
      if (!preset) return;
      appState.watchlist.push({
        id: "pin-" + Date.now(),
        name: preset.name,
        lat: preset.lat,
        lon: preset.lon,
        radiusKm: 100
      });
      DC.saveWatchlist(appState.watchlist);
      renderWatchlist();
      showToast("Added " + preset.name + " to Watchlist");
    });

    $("btn-add-custom-pin").addEventListener("click", function () {
      var name = ($("pin-name-input").value || "").trim() || "Saved Location";
      var lat = Number($("pin-lat-input").value);
      var lon = Number($("pin-lon-input").value);
      var rad = Number($("pin-radius-select").value || 100);
      if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
        showToast("Enter valid latitude and longitude");
        return;
      }
      appState.watchlist.push({
        id: "pin-" + Date.now(),
        name: name,
        lat: DC.clampLat(lat),
        lon: DC.wrapLon(lon),
        radiusKm: rad
      });
      DC.saveWatchlist(appState.watchlist);
      renderWatchlist();
      $("pin-name-input").value = "";
      showToast("Saved " + name);
    });

    // Citizen Share & Checklists
    $("btn-citizen-whatsapp").addEventListener("click", function () {
      var target = (appState.proximity && appState.proximity.nearestHazard) || appState.selectedHazard || appState.allHazards[0];
      Share.shareWhatsApp(target || Share.formatSafeStatusText(appState.userPos), { sos: true });
      showToast("Prepared WhatsApp SOS alert");
    });
    $("btn-citizen-telegram").addEventListener("click", function () {
      var target = (appState.proximity && appState.proximity.nearestHazard) || appState.selectedHazard || appState.allHazards[0];
      Share.shareTelegram(target || Share.formatSafeStatusText(appState.userPos), { sos: true });
      showToast("Prepared Telegram SOS alert");
    });
    $("btn-citizen-safe-share").addEventListener("click", function () {
      Share.shareWhatsApp(Share.formatSafeStatusText(appState.userPos));
      showToast("Prepared 'I'm Safe' status share");
    });
    $("btn-open-checklists").addEventListener("click", function () {
      openChecklistsModal(appState.selectedHazard ? appState.selectedHazard.subcategory : "earthquake");
    });

    // Consultant Domain & Filter Controls
    document.querySelectorAll("#domain-filter-group .domain-btn").forEach(function (btn) {
      btn.addEventListener("click", function () {
        document.querySelectorAll("#domain-filter-group .domain-btn").forEach(function (b) {
          b.classList.remove("is-selected");
        });
        btn.classList.add("is-selected");
        appState.filters.domain = btn.getAttribute("data-domain") || "all";
        applyFiltersAndRender();
      });
    });

    $("consultant-search-input").addEventListener("input", function (e) {
      var val = e.target.value || "";
      if (searchTimer) clearTimeout(searchTimer);
      searchTimer = setTimeout(function () {
        appState.filters.query = val;
        applyFiltersAndRender();
      }, 90);
    });

    $("btn-clear-search").addEventListener("click", function () {
      $("consultant-search-input").value = "";
      appState.filters.query = "";
      applyFiltersAndRender();
    });

    document.querySelectorAll("#window-filter-group .pill-btn").forEach(function (btn) {
      btn.addEventListener("click", function () {
        document.querySelectorAll("#window-filter-group .pill-btn").forEach(function (b) { b.classList.remove("is-selected"); });
        btn.classList.add("is-selected");
        appState.filters.windowHours = Number(btn.getAttribute("data-hours") || 0);
        applyFiltersAndRender();
      });
    });

    document.querySelectorAll("#severity-filter-group .pill-btn").forEach(function (btn) {
      btn.addEventListener("click", function () {
        var sev = btn.getAttribute("data-sev");
        if (appState.filters.severities.has(sev)) {
          appState.filters.severities.delete(sev);
        } else {
          appState.filters.severities.add(sev);
        }
        btn.classList.toggle("is-selected", appState.filters.severities.has(sev));
        applyFiltersAndRender();
      });
    });

    $("feed-filter-select").addEventListener("change", function (e) {
      appState.filters.feedId = e.target.value || "all";
      applyFiltersAndRender();
    });

    $("consultant-sort-select").addEventListener("change", function (e) {
      appState.filters.sortBy = e.target.value || "severity";
      applyFiltersAndRender();
    });

    document.querySelectorAll("[data-group-action]").forEach(function (btn) {
      btn.addEventListener("click", function () {
        var grp = btn.getAttribute("data-group");
        var act = btn.getAttribute("data-group-action");
        var map = grp === "natural" ? DC.NATURAL_CATEGORIES : DC.NON_NATURAL_CATEGORIES;
        Object.keys(map).forEach(function (k) {
          if (act === "all") appState.filters.categories.add(k);
          else appState.filters.categories.delete(k);
        });
        syncSubcatChipVisuals();
        applyFiltersAndRender();
      });
    });

    function resetAllConsultantFilters() {
      appState.filters.domain = "all";
      appState.filters.categories = new Set(Object.keys(DC.ALL_CATEGORIES));
      appState.filters.severities = new Set(["red", "orange", "yellow", "green"]);
      appState.filters.windowHours = 0;
      appState.filters.feedId = "all";
      appState.filters.query = "";
      appState.showAllStream = false;

      $("consultant-search-input").value = "";
      $("feed-filter-select").value = "all";
      document.querySelectorAll("#domain-filter-group .domain-btn").forEach(function (b) {
        b.classList.toggle("is-selected", b.getAttribute("data-domain") === "all");
      });
      document.querySelectorAll("#window-filter-group .pill-btn").forEach(function (b) {
        b.classList.toggle("is-selected", b.getAttribute("data-hours") === "0");
      });
      document.querySelectorAll("#severity-filter-group .pill-btn").forEach(function (b) {
        b.classList.add("is-selected");
      });
      syncSubcatChipVisuals();
      applyFiltersAndRender();
    }

    $("btn-select-all-cats").addEventListener("click", function () {
      appState.filters.categories = new Set(Object.keys(DC.ALL_CATEGORIES));
      syncSubcatChipVisuals();
      applyFiltersAndRender();
    });
    $("btn-consultant-reset").addEventListener("click", resetAllConsultantFilters);
    $("btn-reset-filters").addEventListener("click", resetAllConsultantFilters);

    // GPS Simulator
    $("sim-city-select").addEventListener("change", function (e) {
      if (!e.target.value) return;
      var parts = e.target.value.split(",");
      if (parts.length === 2) {
        $("sim-lat-input").value = parts[0];
        $("sim-lon-input").value = parts[1];
      }
    });

    $("btn-simulate-gps").addEventListener("click", function () {
      var lat = Number($("sim-lat-input").value);
      var lon = Number($("sim-lon-input").value);
      var rad = Number($("sim-radius-select").value || 100);
      if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
        showToast("Enter valid latitude and longitude to simulate");
        return;
      }
      if (globe) globe.flyTo(lat, lon, 3.6);
      var prox = applyUserLocation(lat, lon, rad, {
        label: "SIM GPS",
        isSimulated: true,
        autoAlert: true,
        ignoreAcknowledged: true
      });
      showToast("Simulated GPS (" + lat.toFixed(2) + ", " + lon.toFixed(2) + ") · Status: " + prox.status);
    });

    $("btn-clear-gps").addEventListener("click", function () {
      appState.userPos = null;
      appState.proximity = null;
      if (globe) globe.setUserLocation(NaN, NaN, 100);
      $("citizen-safety-banner").className = "safety-banner state-standby";
      $("citizen-status-badge").textContent = "STANDBY";
      $("citizen-coords-readout").textContent = "GPS Not Active";
      $("citizen-status-headline").textContent = "Arm Guard or enable GPS to monitor your local perimeter.";
      $("citizen-alert-actions").hidden = true;
      updateProximityBanner(null);
      applyFiltersAndRender();
      showToast("Cleared GPS beacon");
    });

    // INFORM Risk Index Globe Choropleth Selector
    var informSel = $("inform-layer-select");
    if (informSel) {
      informSel.addEventListener("change", function (e) {
        applyInformOverlayLayer(e.target.value);
      });
    }

    // Brief Export
    $("btn-export-brief").addEventListener("click", openBriefModal);
    $("brief-tab-md").addEventListener("click", function () {
      appState.briefTab = "markdown";
      syncBriefModalView();
    });
    $("brief-tab-json").addEventListener("click", function () {
      appState.briefTab = "json";
      syncBriefModalView();
    });
    $("btn-brief-copy-md").addEventListener("click", function () {
      if (!appState.currentBrief) return;
      Share.copyToClipboard(appState.currentBrief.markdown).then(function () {
        showToast("Markdown Brief copied to clipboard");
      });
    });
    $("btn-brief-copy-json").addEventListener("click", function () {
      if (!appState.currentBrief) return;
      Share.copyToClipboard(JSON.stringify(appState.currentBrief.json, null, 2)).then(function () {
        showToast("JSON Brief copied to clipboard");
      });
    });
    $("btn-brief-download-md").addEventListener("click", function () {
      if (!appState.currentBrief) return;
      Share.downloadTextFile("aegisglobe-situation-brief.md", appState.currentBrief.markdown, "text/markdown;charset=utf-8");
    });
    $("btn-brief-whatsapp").addEventListener("click", function () {
      if (!appState.currentBrief) return;
      Share.shareWhatsApp(appState.currentBrief.share_text);
    });
    $("btn-brief-telegram").addEventListener("click", function () {
      if (!appState.currentBrief) return;
      Share.shareTelegram(appState.currentBrief.share_text);
    });

    // Inspector Actions
    $("inspector-close-btn").addEventListener("click", function () { selectHazard(null); });
    $("inspector-fly-btn").addEventListener("click", function () {
      if (appState.selectedHazard && globe) {
        globe.flyTo(appState.selectedHazard.lat, appState.selectedHazard.lon, 4.2);
      }
    });
    $("inspector-checklist-btn").addEventListener("click", function () {
      openChecklistsModal(appState.selectedHazard ? appState.selectedHazard.subcategory : "earthquake");
    });
    $("inspector-wa-btn").addEventListener("click", function () {
      if (appState.selectedHazard) Share.shareWhatsApp(appState.selectedHazard);
    });
    $("inspector-tg-btn").addEventListener("click", function () {
      if (appState.selectedHazard) Share.shareTelegram(appState.selectedHazard);
    });

    // Emergency Alert Overlay Actions
    $("btn-dismiss-alert").addEventListener("click", dismissEmergencyAlert);
    $("btn-alert-checklist").addEventListener("click", function () {
      var h = appState.activeAlertHazard;
      dismissEmergencyAlert();
      openChecklistsModal(h ? h.subcategory : "earthquake");
    });
    $("btn-alert-whatsapp").addEventListener("click", function () {
      Share.shareWhatsApp(appState.activeAlertHazard, { sos: true });
    });
    $("btn-alert-telegram").addEventListener("click", function () {
      Share.shareTelegram(appState.activeAlertHazard, { sos: true });
    });

    // Modals & Checklists
    $("checklist-category-select").addEventListener("change", function (e) {
      renderChecklistSteps(e.target.value);
    });

    document.querySelectorAll(".modal-close").forEach(function (btn) {
      btn.addEventListener("click", function () {
        var modalId = btn.getAttribute("data-close-modal");
        if (modalId && $(modalId)) $(modalId).hidden = true;
      });
    });

    document.querySelectorAll(".modal-backdrop").forEach(function (backdrop) {
      backdrop.addEventListener("click", function (e) {
        if (e.target === backdrop) backdrop.hidden = true;
      });
    });
  }

  function applyInformOverlayLayer(layerKey) {
    var labels = {
      risk: "INFORM OVERALL RISK (0–10)",
      hazard: "INFORM HAZARD & EXPOSURE (0–10)",
      vulnerability: "INFORM VULNERABILITY (0–10)",
      coping: "INFORM LACK OF COPING (0–10)"
    };
    appState.informLayer = labels[layerKey] ? layerKey : "off";
    if (globe && typeof globe.setInformOverlay === "function") {
      globe.setInformOverlay(appState.informData, appState.informLayer);
    }
    var legendBar = $("inform-legend-bar");
    var legendTitle = $("inform-legend-title");
    if (legendBar) {
      legendBar.hidden = appState.informLayer === "off";
    }
    if (legendTitle && labels[appState.informLayer]) {
      legendTitle.textContent = labels[appState.informLayer];
    }
  }

  async function init() {
    populatePresetsAndTaxonomy();
    syncGuardControlsUI();
    bindUIEvents();

    globe = new global.AegisGlobeCanvas($("globe-container"), {
      worldAtlasUrl: "./js/vendor/countries-110m.json",
      onSelectHazard: function (h) {
        selectHazard(h, false);
      },
      onZoomChange: function (z) {
        updateZoomReadout(z);
      }
    });

    appState.watchlist = DC.getWatchlist();
    Share.initAdFootnote($("ad-footnote-slot"));

    await DC.loadChecklists();
    appState.informData = await DC.loadInformData();
    await refreshTelemetry(false);
    setMode("citizen");
    updateZoomReadout();

    // Auto-pull native Android location if running inside Android WebView
    if (DC.isNativeAndroid()) {
      DC.getCurrentLocation().then(function (pos) {
        applyUserLocation(pos.lat, pos.lon, appState.guard.radiusKm, {
          label: "GPS",
          autoAlert: false
        });
      }).catch(function () {});
    }

    global.__aegisApp = {
      getGlobe: function () { return globe; },
      getState: function () { return appState; },
      setMode: setMode,
      applyUserLocation: applyUserLocation,
      openEmergencyAlert: openEmergencyAlert,
      dismissEmergencyAlert: dismissEmergencyAlert,
      reloadFromNativeCache: function () { return refreshTelemetry(false, { useNativeCacheOnly: true }); }
    };
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})(window);
