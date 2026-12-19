/**
 * AegisGlobe Data Client, Taxonomy, Haversine Proximity Guard, Web Audio Siren,
 * and window.AegisNative bridge adapter.
 */
(function (global) {
  "use strict";

  var EARTH_RADIUS_KM = 6371.0;
  var WATCHLIST_STORAGE_KEY = "aegisglobe_watchlist_v1";
  var GUARD_STORAGE_KEY = "aegisglobe_guard_v1";
  var ACK_STORAGE_KEY = "aegisglobe_acknowledged_v1";
  var REMOTE_MIRROR_URL = "https://cryptoprince9.github.io/aegisglobe-disaster-command/hazards.json";

  var NATURAL_CATEGORIES = {
    earthquake: {
      id: "earthquake",
      label: "Earthquake",
      group: "natural",
      icon: "activity",
      color: "#ef4444",
      description: "Seismic ground shaking, fault rupture, and aftershock hazards."
    },
    tsunami: {
      id: "tsunami",
      label: "Tsunami",
      group: "natural",
      icon: "waves",
      color: "#0ea5e9",
      description: "Oceanic displacement waves threatening coastal zones."
    },
    flood: {
      id: "flood",
      label: "Flood",
      group: "natural",
      icon: "droplets",
      color: "#3b82f6",
      description: "Riverine overflow, flash flooding, and coastal storm surge."
    },
    wildfire: {
      id: "wildfire",
      label: "Wildfire",
      group: "natural",
      icon: "flame",
      color: "#f97316",
      description: "Uncontrolled brush, forest, or wildland-urban interface fires."
    },
    heatwave_cold: {
      id: "heatwave_cold",
      label: "Extreme Heat / Cold",
      group: "natural",
      icon: "thermometer",
      color: "#eab308",
      description: "Prolonged extreme temperature anomalies and cold snaps."
    },
    tornado_storm: {
      id: "tornado_storm",
      label: "Tornado & Severe Storm",
      group: "natural",
      icon: "wind",
      color: "#8b5cf6",
      description: "Convective supercells, tornadoes, derechos, and hailstorms."
    },
    cyclone: {
      id: "cyclone",
      label: "Tropical Cyclone",
      group: "natural",
      icon: "hurricane",
      color: "#6366f1",
      description: "Hurricanes, typhoons, and tropical cyclonic storm systems."
    },
    blizzard: {
      id: "blizzard",
      label: "Blizzard & Ice Storm",
      group: "natural",
      icon: "snowflake",
      color: "#38bdf8",
      description: "Heavy snow, whiteout wind conditions, and freezing rain."
    },
    volcano: {
      id: "volcano",
      label: "Volcanic Activity",
      group: "natural",
      icon: "mountain",
      color: "#dc2626",
      description: "Volcanic eruptions, ash plumes, pyroclastic flows, and lahars."
    },
    drought_landslide: {
      id: "drought_landslide",
      label: "Drought & Landslide",
      group: "natural",
      icon: "layers",
      color: "#a16207",
      description: "Severe hydrological drought, mudslides, and slope failures."
    },
    space_weather: {
      id: "space_weather",
      label: "Space Weather",
      group: "natural",
      icon: "sun",
      color: "#f59e0b",
      description: "Geomagnetic storms, solar flares, and radiation belt events."
    },
    epidemic_pandemic: {
      id: "epidemic_pandemic",
      label: "Epidemic & Pandemic",
      group: "natural",
      icon: "biohazard",
      color: "#10b981",
      description: "Infectious disease outbreaks, WHO PHEIC alerts, epidemics, and pandemics."
    },
    air_quality_haze: {
      id: "air_quality_haze",
      label: "Air Quality & Dust",
      group: "natural",
      icon: "cloud-fog",
      color: "#94a3b8",
      description: "Severe dust storms, hazardous PM2.5 smog, and toxic smoke plumes."
    },
    famine_food_crisis: {
      id: "famine_food_crisis",
      label: "Famine & Food Crisis",
      group: "natural",
      icon: "wheat-off",
      color: "#d97706",
      description: "IPC Phase 4-5 famine emergencies, acute food insecurity, and water scarcity."
    }
  };

  var NON_NATURAL_CATEGORIES = {
    armed_conflict: {
      id: "armed_conflict",
      label: "Wars & Armed Conflict",
      group: "non_natural",
      icon: "shield-alert",
      color: "#dc2626",
      description: "Interstate wars, airstrikes, missile barrages, shelling, and military invasions."
    },
    civil_war: {
      id: "civil_war",
      label: "Civil War & Insurgency",
      group: "non_natural",
      icon: "swords",
      color: "#b91c1c",
      description: "Internal armed conflicts, coups d'état, rebel offensives, and militia clashes."
    },
    civil_unrest: {
      id: "civil_unrest",
      label: "Civil Unrest & Riots",
      group: "non_natural",
      icon: "megaphone",
      color: "#f43f5e",
      description: "Violent protests, mass riots, martial law, curfews, and state-of-emergency crackdowns."
    },
    terrorism_security: {
      id: "terrorism_security",
      label: "Terrorism & Security",
      group: "non_natural",
      icon: "alert-octagon",
      color: "#991b1b",
      description: "Terrorist attacks, bombings, hostage crises, and extreme security travel advisories."
    },
    financial_crisis: {
      id: "financial_crisis",
      label: "Financial & Currency Crisis",
      group: "non_natural",
      icon: "trending-down",
      color: "#fbbf24",
      description: "Bank runs, sovereign debt defaults, hyperinflation, currency crashes, and systemic market shocks."
    },
    supply_chain_energy: {
      id: "supply_chain_energy",
      label: "Supply Chain & Energy",
      group: "non_natural",
      icon: "ship",
      color: "#06b6d4",
      description: "Maritime chokepoint blockades, fuel rationing, pipeline cutoffs, and airspace closures."
    },
    humanitarian_displacement: {
      id: "humanitarian_displacement",
      label: "Mass Displacement",
      group: "non_natural",
      icon: "users",
      color: "#e11d48",
      description: "Refugee emergencies, mass evacuations, border closures, and humanitarian corridor collapses."
    },
    industrial_chemical: {
      id: "industrial_chemical",
      label: "Industrial & Chemical",
      group: "non_natural",
      icon: "flask",
      color: "#f97316",
      description: "Chemical releases, plant explosions, and hazmat incidents."
    },
    nuclear_radiological: {
      id: "nuclear_radiological",
      label: "Nuclear & Radiological",
      group: "non_natural",
      icon: "radiation",
      color: "#eab308",
      description: "Reactor emergencies, radiation leaks, and radiological dispersal."
    },
    oil_maritime: {
      id: "oil_maritime",
      label: "Oil & Maritime",
      group: "non_natural",
      icon: "anchor",
      color: "#0284c7",
      description: "Marine oil spills, vessel collisions, and port disasters."
    },
    power_grid: {
      id: "power_grid",
      label: "Power Grid Failure",
      group: "non_natural",
      icon: "zap-off",
      color: "#facc15",
      description: "Widespread blackouts, substation failures, and grid collapse."
    },
    cyber_telecom: {
      id: "cyber_telecom",
      label: "Cyber & Telecom Outage",
      group: "non_natural",
      icon: "wifi-off",
      color: "#a855f7",
      description: "Critical infrastructure cyberattacks and telecom disruptions."
    },
    transport_disaster: {
      id: "transport_disaster",
      label: "Transport Disaster",
      group: "non_natural",
      icon: "train",
      color: "#ec4899",
      description: "Major aviation crashes, rail derailments, and bridge collapses."
    },
    structural_fire: {
      id: "structural_fire",
      label: "Major Structural Fire",
      group: "non_natural",
      icon: "flame-kindling",
      color: "#ea580c",
      description: "Large-scale urban, warehouse, or high-rise conflagrations."
    }
  };

  var ALL_CATEGORIES = Object.assign({}, NATURAL_CATEGORIES, NON_NATURAL_CATEGORIES);

  var SURVIVAL_CHECKLISTS = {
    earthquake: [
      "Drop, cover under sturdy furniture, and hold on until shaking stops.",
      "Stay away from glass, exterior walls, and heavy unsecured shelving.",
      "If outdoors, move to an open area clear of buildings, trees, and power lines.",
      "Expect aftershocks and inspect gas/water lines before re-entering structures."
    ],
    tsunami: [
      "Move immediately to high ground or inland at least 30 meters above sea level.",
      "Never wait for an official siren if you feel strong coastal shaking.",
      "Stay away from beaches, harbors, and river mouths for several hours.",
      "Wait for official all-clear; subsequent waves can be larger than the first."
    ],
    flood: [
      "Move to higher floors or elevated terrain before water blocks exit routes.",
      "Never walk, swim, or drive through moving floodwaters ('Turn Around, Don't Drown').",
      "Shut off main electrical breakers if water approaches outlets and it is safe.",
      "Boil or disinfect tap water until local authorities confirm supply safety."
    ],
    wildfire: [
      "Evacuate immediately if ordered; pre-pack N95 masks, medications, and documents.",
      "Close all windows, vents, and doors to block embers and smoke infiltration.",
      "Keep vehicle headlights on and follow designated evacuation corridors.",
      "Monitor air quality (PM2.5) and create a clean-air room if sheltering in place."
    ],
    heatwave_cold: [
      "Hydrate regularly with water and electrolytes; avoid strenuous midday activity.",
      "Use cooling centers or shaded, ventilated spaces; check vulnerable neighbors.",
      "During extreme cold, layer dry insulated clothing and prevent pipe freezing.",
      "Never run fuel generators or charcoal grills indoors due to carbon monoxide risk."
    ],
    tornado_storm: [
      "Seek shelter in a basement, storm cellar, or interior windowless room on the lowest floor.",
      "Protect head and neck with heavy blankets, pillows, or a helmet.",
      "Avoid mobile homes, auditoriums, and highway overpasses.",
      "Watch for downed power lines and structural debris after the storm passes."
    ],
    cyclone: [
      "Board windows, secure outdoor objects, and evacuate storm-surge zones early.",
      "Stock at least 72 hours of drinking water, non-perishable food, and backup power.",
      "Do not go outside during the calm eye of the storm; winds reverse violently.",
      "Avoid flooded roads and downed lines once the cyclone moves inland."
    ],
    blizzard: [
      "Stay indoors and avoid all non-essential road travel during whiteout warnings.",
      "Keep emergency blankets, flashlights, and battery radio accessible.",
      "If stranded in a vehicle, stay inside, clear the exhaust pipe, and run heat intermittently.",
      "Use safe indoor heating practices and watch for frostbite and hypothermia."
    ],
    volcano: [
      "Follow exclusion-zone and lahar-valley evacuation orders immediately.",
      "Wear N95 respirators and goggles to protect lungs and eyes from volcanic ash.",
      "Close windows, doors, and HVAC intakes; seal gaps with damp towels.",
      "Clear heavy ash accumulation from flat roofs safely to prevent collapse."
    ],
    drought_landslide: [
      "Evacuate steep slopes immediately if cracking ground, tilting trees, or rumbling occurs.",
      "Conserve potable water and store emergency reserves in sealed food-grade containers.",
      "Avoid river canyons and debris-flow channels during intense rainfall after drought.",
      "Report broken water mains or hillside seepage to local civil protection."
    ],
    space_weather: [
      "Unplug sensitive electronics and use surge protectors during severe geomagnetic alerts.",
      "Expect GPS, HF radio, and satellite internet degradation; keep offline maps ready.",
      "Maintain local cash and backup battery banks in case of regional power fluctuations.",
      "Monitor official aviation and grid operator advisories for restoration timelines."
    ],
    epidemic_pandemic: [
      "Follow WHO, CDC, and national Ministry of Health guidance for transmission mode (respiratory, vector, or waterborne).",
      "Stock a 14-day supply of essential medications, oral rehydration salts, thermometer, soap, and N95/FFP2 masks.",
      "Avoid crowded enclosed spaces, unsafe water/food sources, or mosquito vectors depending on the pathogen.",
      "Isolate early if symptomatic and contact medical hotlines before visiting clinics to avoid spreading infection."
    ],
    air_quality_haze: [
      "Stay indoors with windows and doors sealed; run HEPA air purifiers or recirculating AC filters.",
      "Wear a properly fitted N95/KN95/FFP2 respirator if outdoor travel is unavoidable.",
      "Avoid outdoor exercise, especially for children, seniors, and anyone with asthma or cardiac conditions.",
      "Pull over safely with lights off during zero-visibility dust storms ('Pull Aside, Stay Alive')."
    ],
    famine_food_crisis: [
      "Prioritize safe drinking water (boil, filter, or chlorine-treat) and calorie-dense non-perishable staples.",
      "Verify official humanitarian food distribution sites and community nutrition clinics via UN/local agencies.",
      "Protect vulnerable infants, pregnant women, and elderly members with micronutrient and hydration support.",
      "Coordinate with local mutual-aid networks and avoid hoarding rumors that destabilize local markets."
    ],
    civil_war: [
      "Monitor checkpoint locations, faction control lines, and verified humanitarian evacuation corridors.",
      "Keep physical copies of identity documents, offline maps, backup power, and multi-currency cash.",
      "Avoid political symbols, photographing armed checkpoints, and night travel outside safe zones.",
      "Register with your embassy or humanitarian coordination desk and establish family check-in times."
    ],
    civil_unrest: [
      "Avoid protest zones, government plazas, transit hubs, and police barricades; monitor curfew hours.",
      "If caught near tear gas, move upwind immediately, do not rub eyes, and flush face with clean water.",
      "Keep a charged phone, offline maps, and alternative walking routes home in case transit shuts down.",
      "Maintain a 72-hour household buffer of water, food, cash, and medications during prolonged strikes."
    ],
    terrorism_security: [
      "Follow 'Run, Hide, Tell': evacuate immediately if safe, hide behind solid cover out of sight, silence phone.",
      "Avoid secondary explosions by clearing the perimeter rapidly and staying away from unattended packages.",
      "Follow emergency responder commands with hands visible and report verified details only.",
      "Monitor official embassy and local police advisories before resuming transit through affected districts."
    ],
    financial_crisis: [
      "Keep a diversified emergency buffer in small-denomination physical cash for 1-2 weeks of essentials.",
      "Maintain access to at least two independent financial institutions/payment rails in case of bank holidays.",
      "Avoid panic-driven fraudulent recovery schemes, fake currency exchanges, or unverified transfer apps.",
      "Review official central bank deposit-insurance notices, capital-control rules, and essential supply budgets."
    ],
    supply_chain_energy: [
      "Keep vehicle fuel tanks above half during energy disruptions and store safe backup lighting/power banks.",
      "Refill critical prescription medications early before distribution delays affect local pharmacies.",
      "For consultants/operations: activate dual-source suppliers, alternate ports/routes, and buffer inventory.",
      "Avoid unsafe indoor fuel storage or unvented generators during rationing or heating shortages."
    ],
    humanitarian_displacement: [
      "Pack lightweight grab-bags: waterproof ID/civil docs, meds, water purification tablets, cash, and phone chargers.",
      "Verify border crossing status, visa/asylum rules, and official UNHCR/Red Cross reception points before departing.",
      "Travel in daylight on verified routes and share live checkpoints with trusted family contacts.",
      "Protect children with written emergency contact cards and guard against trafficking or unofficial brokers."
    ],
    industrial_chemical: [
      "Shelter in place immediately unless ordered to evacuate upwind of the plume.",
      "Shut off HVAC, fans, and vents; seal window and door gaps with plastic and tape.",
      "Move to an upper interior room for dense gases; avoid low-lying basements.",
      "If exposed, remove outer clothing, seal it in a bag, and wash skin with soap and water."
    ],
    nuclear_radiological: [
      "Get inside the nearest sturdy concrete or brick building immediately; stay inside.",
      "Move to a basement or center room away from exterior walls and roofs.",
      "Remove contaminated clothing and shower gently without scrubbing or conditioner.",
      "Take potassium iodide (KI) only if explicitly instructed by public health authorities."
    ],
    oil_maritime: [
      "Keep clear of affected shorelines, harbors, and slick zones.",
      "Avoid contact with crude oil, dispersants, and contaminated seafood or water.",
      "Close coastal building ventilation intakes if hydrocarbon fumes blow onshore.",
      "Follow port authority and coast guard exclusion perimeters."
    ],
    power_grid: [
      "Switch off major appliances to prevent surge damage when power returns.",
      "Keep refrigerator and freezer doors closed to preserve food temperature.",
      "Place generators outdoors at least 6 meters from windows and doors.",
      "Conserve phone battery by enabling low-power mode and using text/SMS."
    ],
    cyber_telecom: [
      "Use offline-capable maps, emergency radio broadcasts, and printed contact lists.",
      "Carry small denominations of physical cash in case payment networks are offline.",
      "Verify emergency instructions through official broadcast channels rather than rumors.",
      "Avoid clicking unverified outage-relief links or sharing credentials during disruptions."
    ],
    transport_disaster: [
      "Stay clear of crash or derailment corridors to keep access open for rescue teams.",
      "Watch for secondary hazards such as fuel leaks, fires, or hazardous cargo.",
      "Move upwind if smoke or chemical tankers are involved in a rail or road wreck.",
      "Follow official rerouting and passenger reunification hotlines."
    ],
    armed_conflict: [
      "Move to an interior reinforced room, stairwell, or designated shelter away from glass.",
      "Keep away from windows during sirens or explosions; lie flat and cover your head.",
      "Prepare a grab bag with IDs, trauma kit, water, power bank, and essential meds.",
      "Avoid unexploded ordnance, suspicious debris, and active military positions."
    ],
    structural_fire: [
      "Evacuate immediately via stairs; never use elevators during a fire alarm.",
      "Stay low beneath toxic smoke layers and test closed doors for heat before opening.",
      "If trapped, seal door gaps with wet cloth and signal responders from a window.",
      "Keep clear of falling facade debris and upwind of heavy industrial smoke plumes."
    ]
  };

  var CITY_PRESETS = [
    { name: "Cairo, Egypt", lat: 30.0444, lon: 31.2357 },
    { name: "Tokyo, Japan", lat: 35.6762, lon: 139.6503 },
    { name: "Attu Station, Alaska (Antimeridian)", lat: 52.8481, lon: 173.1753 },
    { name: "Nuku'alofa, Tonga (Antimeridian)", lat: -21.1393, lon: -175.2049 },
    { name: "Istanbul, Turkey", lat: 41.0082, lon: 28.9784 },
    { name: "London, UK", lat: 51.5074, lon: -0.1278 },
    { name: "Rotterdam, Netherlands", lat: 51.9244, lon: 4.4777 },
    { name: "New York, USA", lat: 40.7128, lon: -74.0060 },
    { name: "San Francisco, USA", lat: 37.7749, lon: -122.4194 },
    { name: "Mexico City, Mexico", lat: 19.4326, lon: -99.1332 },
    { name: "Manila, Philippines", lat: 14.5995, lon: 120.9842 },
    { name: "Jakarta, Indonesia", lat: -6.2088, lon: 106.8456 },
    { name: "Dakar, Senegal", lat: 14.7167, lon: -17.4677 },
    { name: "Sydney, Australia", lat: -33.8688, lon: 151.2093 }
  ];

  var SEVERITY_RANK = { red: 0, orange: 1, yellow: 2, green: 3 };
  var SEVERITY_COLORS = {
    red: "#EF4444",
    orange: "#F97316",
    yellow: "#EAB308",
    green: "#22C55E"
  };

  var OFFICIAL_SIREN_SOURCES = new Set([
    "official_hazard",
    "cap_alert",
    "usgs",
    "gdacs",
    "noaa",
    "nws",
    "ptwc",
    "vaac",
    "swpc",
    "eonet"
  ]);
  var SIREN_BLOCKED_SOURCES = new Set(["news_rss", "cyber_advisory", "health_advisory", "security_advisory", "rss", "news"]);

  var state = {
    hazards: [],
    feeds: [],
    syncedAt: "",
    sourceMode: "offline",
    inform: null,
    informByNum: {},
    informByName: {},
    checklists: Object.assign({}, SURVIVAL_CHECKLISTS),
    categories: {
      natural: NATURAL_CATEGORIES,
      non_natural: NON_NATURAL_CATEGORIES
    }
  };

  var INFORM_COUNTRY_ALIASES = {
    "united states": "USA", "united states of america": "USA", "us": "USA", "usa": "USA",
    "united kingdom": "GBR", "uk": "GBR", "great britain": "GBR", "britain": "GBR",
    "russia": "RUS", "russian federation": "RUS",
    "iran": "IRN", "iran (islamic republic of)": "IRN",
    "syria": "SYR", "syrian arab republic": "SYR",
    "venezuela": "VEN", "venezuela (bolivarian republic of)": "VEN",
    "bolivia": "BOL", "bolivia (plurinational state of)": "BOL",
    "tanzania": "TZA", "united republic of tanzania": "TZA",
    "vietnam": "VNM", "viet nam": "VNM",
    "south korea": "KOR", "republic of korea": "KOR", "korea, republic of": "KOR",
    "north korea": "PRK", "democratic people's republic of korea": "PRK",
    "dr congo": "COD", "drc": "COD", "democratic republic of the congo": "COD", "congo, dem. rep.": "COD",
    "republic of the congo": "COG", "congo": "COG",
    "ivory coast": "CIV", "cote d'ivoire": "CIV", "côte d'ivoire": "CIV",
    "laos": "LAO", "lao pdr": "LAO", "lao people's democratic republic": "LAO",
    "moldova": "MDA", "republic of moldova": "MDA",
    "turkey": "TUR", "turkiye": "TUR", "türkiye": "TUR",
    "czechia": "CZE", "czech republic": "CZE",
    "eswatini": "SWZ", "swaziland": "SWZ",
    "myanmar": "MMR", "burma": "MMR",
    "north macedonia": "MKD", "macedonia": "MKD",
    "brunei": "BRN", "cape verde": "CPV", "cabo verde": "CPV",
    "timor-leste": "TLS", "east timor": "TLS",
    "uae": "ARE", "united arab emirates": "ARE",
    "central african republic": "CAF", "south sudan": "SSD",
    "bosnia and herzegovina": "BIH", "dominican republic": "DOM",
    "palestine": "PSE", "state of palestine": "PSE"
  };

  function classifyInformScore(score) {
    var val = Number(score);
    if (!Number.isFinite(val)) return "Unrated";
    if (val >= 6.5) return "Very High";
    if (val >= 5.0) return "High";
    if (val >= 3.5) return "Medium";
    if (val >= 2.0) return "Low";
    return "Very Low";
  }

  function isValidGlideId(glideId) {
    var s = String(glideId || "").trim().toUpperCase();
    if (!s || s === "-" || s === "N/A" || s === "NONE" || s === "NULL") return false;
    return /^[A-Z]{2}-\d{4}-\d{6}-[A-Z]{3}$/.test(s) || (s.length >= 8 && s.indexOf("-") !== -1 && /\d/.test(s));
  }

  function ochaGlideUrl(glideId, matchedUrl) {
    var s = String(glideId || "").trim().toUpperCase();
    if (!isValidGlideId(s)) return "";
    var cand = String(matchedUrl || "").trim();
    if (/^https?:\/\/reliefweb\.int\//i.test(cand)) return cand;
    return "https://reliefweb.int/disasters?search=" + encodeURIComponent(s);
  }

  function indexInformDataset(data) {
    if (!data || !data.countries) return null;
    var byNum = {};
    var byName = {};
    var codes = Object.keys(data.countries);
    for (var i = 0; i < codes.length; i++) {
      var iso3 = codes[i].toUpperCase();
      var entry = Object.assign({ iso3: iso3 }, data.countries[codes[i]]);
      entry.class = entry.class || classifyInformScore(entry.risk);
      if (entry.num) {
        var padded = String(entry.num).padStart(3, "0");
        byNum[padded] = entry;
      }
      if (entry.name) {
        var low = String(entry.name).trim().toLowerCase();
        byName[low] = entry;
        var clean = low.replace(/\([^)]*\)/g, "").replace(/\s+/g, " ").trim();
        if (clean) byName[clean] = entry;
      }
    }
    var aliasKeys = Object.keys(INFORM_COUNTRY_ALIASES);
    for (var j = 0; j < aliasKeys.length; j++) {
      var ak = aliasKeys[j];
      var code = INFORM_COUNTRY_ALIASES[ak];
      if (data.countries[code]) {
        byName[ak] = Object.assign({ iso3: code }, data.countries[code]);
      }
    }
    state.inform = data;
    state.informByNum = byNum;
    state.informByName = byName;
    return data;
  }

  async function loadInformData() {
    var urls = ["./data/inform_risk.json"];
    var isFileProto = Boolean(global.location && global.location.protocol === "file:");
    if (!isFileProto && !isNativeAndroid()) {
      urls.push("./api/inform");
    }
    for (var i = 0; i < urls.length; i++) {
      try {
        var data = await fetchJsonLocalOrRemote(urls[i], { timeoutMs: 5000 });
        if (data && data.countries && Object.keys(data.countries).length > 0) {
          return indexInformDataset(data);
        }
      } catch (_err) {
        // Try next source
      }
    }
    return state.inform;
  }

  function lookupInform(country) {
    if (!state.inform || !state.inform.countries) return null;
    var raw = String(country || "").trim();
    if (!raw) return null;
    var low = raw.toLowerCase();
    if (low === "global" || low === "world" || low === "unknown" || low === "simulation") return null;

    var tryOne = function (token) {
      var t = String(token || "").trim();
      if (!t) return null;
      var up = t.toUpperCase();
      if (up.length === 3 && state.inform.countries[up]) {
        return Object.assign({ iso3: up }, state.inform.countries[up]);
      }
      var tl = t.toLowerCase();
      if (state.informByName[tl]) return state.informByName[tl];
      var clean = tl.replace(/\([^)]*\)/g, "").replace(/\s+/g, " ").trim();
      return state.informByName[clean] || null;
    };

    var direct = tryOne(raw);
    if (direct) return direct;

    var parts = raw.split(/[,;/|]+|\band\b/i);
    var best = null;
    for (var i = 0; i < parts.length; i++) {
      var hit = tryOne(parts[i]);
      if (hit && (!best || Number(hit.risk || 0) > Number(best.risk || 0))) {
        best = hit;
      }
    }
    return best;
  }

  function computeRiskPriority(ev) {
    if (!ev) return 0;
    var sev = Math.max(0, Math.min(100, Number(ev.severity_score || 0)));
    var pop = Math.max(0, Number(ev.population_exposed || 0));
    var expBonus = pop > 0 ? Math.min(15, Math.log10(1 + pop) * 2.2) : 0;
    var inf = lookupInform(ev.country);
    var raw = inf && Number.isFinite(Number(inf.risk))
      ? sev * (0.75 + 0.05 * Math.max(0, Math.min(10, Number(inf.risk)))) + expBonus
      : sev + expBonus;
    return Math.round(Math.max(0, Math.min(130, raw)) * 10) / 10;
  }

  var sirenRuntime = {
    active: false,
    audioState: "idle",
    ctx: null,
    osc: null,
    gain: null,
    timerId: null
  };

  function syncGlobalAudioState() {
    global.__aegisAudioState = {
      active: sirenRuntime.active,
      audioState: sirenRuntime.audioState,
      contextState: sirenRuntime.ctx ? sirenRuntime.ctx.state : "none"
    };
  }
  syncGlobalAudioState();

  function wrapLon(lon) {
    var num = Number(lon);
    if (!Number.isFinite(num)) {
      return 0;
    }
    if (num > 180 || num < -180) {
      num = ((((num + 180) % 360) + 360) % 360) - 180;
    }
    return Math.round(num * 100000) / 100000;
  }

  function clampLat(lat) {
    var num = Number(lat);
    if (!Number.isFinite(num)) {
      return 0;
    }
    return Math.round(Math.max(-90, Math.min(90, num)) * 100000) / 100000;
  }

  function haversineKm(lat1, lon1, lat2, lon2) {
    var a1 = Number(lat1);
    var o1 = Number(lon1);
    var a2 = Number(lat2);
    var o2 = Number(lon2);
    if (![a1, o1, a2, o2].every(Number.isFinite)) {
      return Infinity;
    }
    var toRad = Math.PI / 180;
    var p1 = a1 * toRad;
    var p2 = a2 * toRad;
    var dLat = (a2 - a1) * toRad;
    var dLon = (o2 - o1) * toRad;
    var sinDLat = Math.sin(dLat / 2);
    var sinDLon = Math.sin(dLon / 2);
    var h = sinDLat * sinDLat + Math.cos(p1) * Math.cos(p2) * sinDLon * sinDLon;
    return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0, 1 - h)));
  }

  function isSirenEligible(sourceType, severity) {
    var src = String(sourceType || "").trim().toLowerCase();
    var sev = String(severity || "").trim().toLowerCase();
    if (SIREN_BLOCKED_SOURCES.has(src)) {
      return false;
    }
    if (!OFFICIAL_SIREN_SOURCES.has(src)) {
      return false;
    }
    return sev === "red" || sev === "orange";
  }

  function normalizeHazard(raw) {
    if (!raw || typeof raw !== "object") {
      return null;
    }
    var lat = Number(raw.lat);
    var lon = Number(raw.lon);
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
      return null;
    }
    var sub = String(raw.subcategory || "").trim().toLowerCase();
    var meta = ALL_CATEGORIES[sub] || null;
    var domain = String(raw.domain || (meta ? meta.group : "natural")).trim().toLowerCase();
    if (domain !== "natural" && domain !== "non_natural") {
      domain = meta ? meta.group : "natural";
    }
    var sev = String(raw.severity || "green").trim().toLowerCase();
    if (SEVERITY_RANK[sev] === undefined) {
      sev = "green";
    }
    var srcType = String(raw.source_type || "news_rss").trim().toLowerCase();
    var policySiren = isSirenEligible(srcType, sev);
    var sirenFlag = raw.siren_eligible === undefined || raw.siren_eligible === null
      ? policySiren
      : Boolean(raw.siren_eligible) && policySiren;

    var publishedAt = String(raw.published_at || "");
    var epoch = Date.parse(publishedAt);

    return {
      id: String(raw.id || Math.random().toString(36).slice(2)),
      domain: domain,
      category: String(raw.category || (meta ? meta.label : "Hazard")),
      subcategory: sub || (domain === "non_natural" ? "industrial_chemical" : "earthquake"),
      title: String(raw.title || "Active Hazard"),
      summary: String(raw.summary || ""),
      lat: clampLat(lat),
      lon: wrapLon(lon),
      severity: sev,
      severity_score: Math.max(0, Math.min(100, Number(raw.severity_score || 25))),
      radius_km: Math.max(1, Number(raw.radius_km || 25)),
      magnitude_or_metric: String(raw.magnitude_or_metric || ""),
      population_exposed: Math.max(0, Number(raw.population_exposed || 0)),
      country: String(raw.country || "Global"),
      region: String(raw.region || "Global"),
      source_name: String(raw.source_name || "Unknown"),
      source_type: srcType,
      source_url: String(raw.source_url || ""),
      glide_id: String(raw.glide_id || ""),
      published_at: publishedAt,
      updated_at: String(raw.updated_at || publishedAt),
      provenance: String(raw.provenance || "LIVE").toUpperCase() === "CACHED" ? "CACHED" : "LIVE",
      siren_eligible: sirenFlag,
      feed_id: String(raw.feed_id || ""),
      _epochMs: Number.isFinite(epoch) ? epoch : 0
    };
  }

  function hasNativeBridge() {
    return Boolean(global.AegisNative && typeof global.AegisNative.getOfflineOrLiveHazards === "function");
  }

  function isNativeAndroid() {
    if (!global.AegisNative) {
      return false;
    }
    if (typeof global.AegisNative.isNativeAndroid === "function") {
      try {
        return Boolean(global.AegisNative.isNativeAndroid());
      } catch (_err) {
        return true;
      }
    }
    return hasNativeBridge();
  }

  function fetchJsonLocalOrRemote(url, options) {
    var opts = options || {};
    var timeoutMs = opts.timeoutMs || 8000;
    if (typeof global.fetch === "function") {
      var controller = typeof AbortController === "function" ? new AbortController() : null;
      var timer = controller ? setTimeout(function () { controller.abort(); }, timeoutMs) : null;
      return global.fetch(url, {
        method: opts.method || "GET",
        headers: opts.headers,
        body: opts.body,
        cache: "no-store",
        signal: controller ? controller.signal : undefined
      }).then(function (resp) {
        if (timer) {
          clearTimeout(timer);
        }
        if (!resp.ok) {
          throw new Error("HTTP " + resp.status + " for " + url);
        }
        return resp.json();
      }).catch(function (err) {
        if (timer) {
          clearTimeout(timer);
        }
        if (global.location && global.location.protocol === "file:" && (!opts.method || opts.method === "GET")) {
          return xhrJson(url);
        }
        throw err;
      });
    }
    return xhrJson(url);
  }

  function xhrJson(url) {
    return new Promise(function (resolve, reject) {
      try {
        var xhr = new XMLHttpRequest();
        xhr.open("GET", url, true);
        xhr.onload = function () {
          if (xhr.status === 200 || xhr.status === 0) {
            try {
              resolve(JSON.parse(xhr.responseText));
            } catch (parseErr) {
              reject(parseErr);
            }
          } else {
            reject(new Error("XHR status " + xhr.status + " for " + url));
          }
        };
        xhr.onerror = function () {
          reject(new Error("XHR network error for " + url));
        };
        xhr.send();
      } catch (err) {
        reject(err);
      }
    });
  }

  function ingestPayload(payload, sourceMode) {
    var rawList = Array.isArray(payload) ? payload : (payload && Array.isArray(payload.hazards) ? payload.hazards : []);
    var normalized = [];
    for (var i = 0; i < rawList.length; i++) {
      var item = normalizeHazard(rawList[i]);
      if (item) {
        normalized.push(item);
      }
    }
    state.hazards = normalized;
    if (payload && Array.isArray(payload.feeds)) {
      state.feeds = payload.feeds;
    }
    state.syncedAt = (payload && payload.synced_at) || state.syncedAt || "";
    state.sourceMode = sourceMode;
    return {
      hazards: state.hazards.slice(),
      feeds: state.feeds.slice(),
      counts: computeCounts(state.hazards),
      syncedAt: state.syncedAt,
      sourceMode: state.sourceMode
    };
  }

  function isNewerIso(candidateIso, existingIso) {
    if (!candidateIso) {
      return false;
    }
    if (!existingIso) {
      return true;
    }
    var t1 = Date.parse(candidateIso);
    var t2 = Date.parse(existingIso);
    if (Number.isFinite(t1) && Number.isFinite(t2)) {
      return t1 > t2;
    }
    return String(candidateIso) > String(existingIso);
  }

  async function loadHazards(options) {
    var opts = options || {};
    var forceRemote = Boolean(opts.forceRemote);
    var useNativeCacheOnly = Boolean(opts.useNativeCacheOnly);

    // 1. Android Native Bridge priority (instant local cache + absolute remote live refresh)
    if (hasNativeBridge()) {
      var nativeData = null;
      try {
        var rawStr = global.AegisNative.getOfflineOrLiveHazards();
        var parsed = typeof rawStr === "string" ? JSON.parse(rawStr || "{}") : rawStr;
        nativeData = ingestPayload(parsed, "android_native");
      } catch (_nativeErr) {
        nativeData = null;
      }

      if (useNativeCacheOnly && nativeData && nativeData.hazards.length > 0) {
        var hasFeeds = Array.isArray(nativeData.feeds) && nativeData.feeds.length > 0;
        var mode = hasFeeds ? "android_live_direct" : "android_offline_cache";
        state.sourceMode = mode;
        nativeData.sourceMode = mode;
        return nativeData;
      }

      var canTryRemote = !global.navigator || global.navigator.onLine !== false;
      if (canTryRemote) {
        // 1a. Fetch absolute GitHub Pages live mirror (never relative ./hazards.json which 404s on appassets)
        try {
          var liveMirror = await fetchJsonLocalOrRemote(REMOTE_MIRROR_URL, { timeoutMs: 8000 });
          if (liveMirror && Array.isArray(liveMirror.hazards) && liveMirror.hazards.length > 0) {
            var nativeHasFeeds = Boolean(nativeData && Array.isArray(nativeData.feeds) && nativeData.feeds.length > 0);
            var nativeStrictlyNewer = Boolean(nativeData && nativeHasFeeds && isNewerIso(nativeData.syncedAt, liveMirror.synced_at));
            if (forceRemote || !nativeData || nativeData.hazards.length === 0 || !nativeStrictlyNewer) {
              if (global.AegisNative && typeof global.AegisNative.cacheLiveSnapshot === "function") {
                try {
                  global.AegisNative.cacheLiveSnapshot(JSON.stringify(liveMirror));
                } catch (_cacheErr) {
                  // Non-fatal
                }
              }
              return ingestPayload(liveMirror, "android_live_mirror");
            }
          }
        } catch (_ignoreMirrorErr) {
          // Fall through to native direct-API sync
        }

        // 1b. Native direct sync fallback (Pages mirror via HttpURLConnection + direct USGS/GDACS/EONET/NWS APIs)
        if (global.AegisNative && typeof global.AegisNative.syncLiveHazardsNow === "function") {
          try {
            var syncedStr = global.AegisNative.syncLiveHazardsNow();
            if (syncedStr) {
              var syncedParsed = typeof syncedStr === "string" ? JSON.parse(syncedStr) : syncedStr;
              if (syncedParsed && Array.isArray(syncedParsed.hazards) && syncedParsed.hazards.length > 0) {
                return ingestPayload(syncedParsed, "android_live_direct");
              }
            }
          } catch (_nativeSyncErr) {
            // Fall through to cached native payload
          }
        }
      }

      if (nativeData && nativeData.hazards.length > 0) {
        state.sourceMode = "android_offline_cache";
        nativeData.sourceMode = "android_offline_cache";
        return nativeData;
      }
    }

    var isFileProto = Boolean(global.location && global.location.protocol === "file:");

    // 2. Desktop FastAPI Server (/api/hazards + /api/feeds/status)
    if (!isFileProto) {
      try {
        var apiPayload = await fetchJsonLocalOrRemote("./api/hazards", { timeoutMs: 6000 });
        try {
          var feedsPayload = await fetchJsonLocalOrRemote("./api/feeds/status", { timeoutMs: 4000 });
          if (feedsPayload && Array.isArray(feedsPayload.feeds)) {
            apiPayload.feeds = feedsPayload.feeds;
          }
        } catch (_feedStatusErr) {
          // Optional
        }
        return ingestPayload(apiPayload, "desktop_api");
      } catch (_apiErr) {
        // Fall through to static snapshots
      }
    }

    // 3. GitHub Pages mirror (./hazards.json)
    try {
      var pagesPayload = await fetchJsonLocalOrRemote("./hazards.json", { timeoutMs: 6000 });
      return ingestPayload(pagesPayload, "pages_mirror");
    } catch (_pagesErr) {
      // Fall through to bundled baseline
    }

    // 4. Offline Baseline Snapshot (./baseline_hazards.json)
    try {
      var baselinePayload = await fetchJsonLocalOrRemote("./baseline_hazards.json", { timeoutMs: 6000 });
      return ingestPayload(baselinePayload, "offline_baseline");
    } catch (_baselineErr) {
      return ingestPayload({ hazards: [], feeds: [], synced_at: "" }, "empty");
    }
  }

  async function syncNow() {
    if (isNativeAndroid()) {
      return loadHazards({ forceRemote: true });
    }
    var isFileProto = Boolean(global.location && global.location.protocol === "file:");
    if (!isFileProto) {
      try {
        await fetchJsonLocalOrRemote("./api/sync", { method: "POST", timeoutMs: 25000 });
      } catch (_syncErr) {
        // Fallback to reload
      }
    }
    return loadHazards();
  }

  async function loadChecklists() {
    var isFileProto = Boolean(global.location && global.location.protocol === "file:");
    if (!isFileProto && !isNativeAndroid()) {
      try {
        var data = await fetchJsonLocalOrRemote("./api/checklists", { timeoutMs: 4000 });
        if (data && data.checklists) {
          state.checklists = Object.assign({}, SURVIVAL_CHECKLISTS, data.checklists);
        }
      } catch (_err) {
        // Keep bundled offline checklists
      }
    }
    return state.checklists;
  }

  function computeCounts(hazards) {
    var list = Array.isArray(hazards) ? hazards : state.hazards;
    var bySub = {};
    var keys = Object.keys(ALL_CATEGORIES);
    for (var k = 0; k < keys.length; k++) {
      bySub[keys[k]] = 0;
    }
    var counts = {
      total: list.length,
      natural: 0,
      non_natural: 0,
      red: 0,
      orange: 0,
      yellow: 0,
      green: 0,
      live: 0,
      cached: 0,
      siren_eligible: 0,
      by_subcategory: bySub
    };
    for (var i = 0; i < list.length; i++) {
      var ev = list[i];
      if (ev.domain === "natural") counts.natural++;
      else if (ev.domain === "non_natural") counts.non_natural++;
      if (counts[ev.severity] !== undefined) counts[ev.severity]++;
      if (ev.provenance === "CACHED") counts.cached++;
      else counts.live++;
      if (ev.siren_eligible) counts.siren_eligible++;
      bySub[ev.subcategory] = (bySub[ev.subcategory] || 0) + 1;
    }
    return counts;
  }

  function sortHazards(list, sortBy) {
    var mode = sortBy || "severity";
    return list.slice().sort(function (a, b) {
      if (mode === "risk_priority") {
        var pa = computeRiskPriority(a);
        var pb = computeRiskPriority(b);
        if (pb !== pa) return pb - pa;
      }
      if (mode === "distance") {
        var da = Number.isFinite(a.distance_km) ? a.distance_km : Infinity;
        var db = Number.isFinite(b.distance_km) ? b.distance_km : Infinity;
        if (da !== db) return da - db;
      }
      if (mode === "newest") {
        if ((b._epochMs || 0) !== (a._epochMs || 0)) {
          return (b._epochMs || 0) - (a._epochMs || 0);
        }
      }
      var ra = SEVERITY_RANK[a.severity] !== undefined ? SEVERITY_RANK[a.severity] : 9;
      var rb = SEVERITY_RANK[b.severity] !== undefined ? SEVERITY_RANK[b.severity] : 9;
      if (ra !== rb) return ra - rb;
      if ((b.severity_score || 0) !== (a.severity_score || 0)) {
        return (b.severity_score || 0) - (a.severity_score || 0);
      }
      if ((b._epochMs || 0) !== (a._epochMs || 0)) {
        return (b._epochMs || 0) - (a._epochMs || 0);
      }
      return String(a.id).localeCompare(String(b.id));
    });
  }

  function toSet(val) {
    if (!val) return null;
    if (val instanceof Set) return val;
    if (Array.isArray(val)) return new Set(val.map(function (x) { return String(x).toLowerCase(); }));
    return null;
  }

  function filterHazards(hazardsOrState, maybeState) {
    var list = Array.isArray(hazardsOrState) ? hazardsOrState : state.hazards;
    var f = Array.isArray(hazardsOrState) ? (maybeState || {}) : (hazardsOrState || {});

    var domain = String(f.domain || "all").toLowerCase();
    var catSet = toSet(f.categories);
    var sevSet = toSet(f.severities);
    var windowHours = Number(f.windowHours || 0);
    var cutoffMs = windowHours > 0 ? Date.now() - windowHours * 3600 * 1000 : 0;
    var feedId = String(f.feedId || "all").trim().toLowerCase();
    var q = String(f.query || "").trim().toLowerCase();
    var onlySiren = Boolean(f.onlySirenEligible);

    var filtered = [];
    for (var i = 0; i < list.length; i++) {
      var ev = list[i];
      if (domain === "natural" || domain === "non_natural") {
        if (ev.domain !== domain) continue;
      }
      if (catSet !== null) {
        if (!catSet.has(ev.subcategory)) continue;
      }
      if (sevSet !== null) {
        if (!sevSet.has(ev.severity)) continue;
      }
      if (cutoffMs > 0 && ev._epochMs > 0 && ev._epochMs < cutoffMs) {
        continue;
      }
      if (feedId && feedId !== "all") {
        var evFeed = String(ev.feed_id || ev.source_name || "").toLowerCase();
        if (evFeed !== feedId) continue;
      }
      if (onlySiren && !ev.siren_eligible) {
        continue;
      }
      if (q) {
        var haystack = (
          ev.title + " " +
          ev.summary + " " +
          ev.country + " " +
          ev.region + " " +
          ev.source_name + " " +
          ev.glide_id + " " +
          ev.category + " " +
          ev.subcategory
        ).toLowerCase();
        if (haystack.indexOf(q) === -1) continue;
      }
      filtered.push(ev);
    }

    if (f.userPos && Number.isFinite(Number(f.userPos.lat)) && Number.isFinite(Number(f.userPos.lon))) {
      var uLat = Number(f.userPos.lat);
      var uLon = Number(f.userPos.lon);
      filtered = filtered.map(function (ev) {
        var copy = Object.assign({}, ev);
        copy.distance_km = Math.round(haversineKm(uLat, uLon, ev.lat, ev.lon) * 10) / 10;
        return copy;
      });
    }

    return sortHazards(filtered, f.sortBy || "severity");
  }

  function severityMeetsThreshold(severity, minSeverity) {
    var threshold = String(minSeverity || "orange").toLowerCase();
    var sev = String(severity || "green").toLowerCase();
    if (threshold === "all") return true;
    if (threshold === "yellow") return sev === "red" || sev === "orange" || sev === "yellow";
    if (threshold === "red") return sev === "red";
    return sev === "red" || sev === "orange";
  }

  function evaluateProximity(hazards, userPos, radiusKm, minSeverity, options) {
    var list = Array.isArray(hazards) ? hazards : state.hazards;
    var rKm = Math.max(1, Number(radiusKm || 100));
    var opts = options || {};
    var acknowledgedIds = opts.acknowledgedIds instanceof Set ? opts.acknowledgedIds : new Set();

    if (!userPos || !Number.isFinite(Number(userPos.lat)) || !Number.isFinite(Number(userPos.lon))) {
      return {
        hasLocation: false,
        status: "STANDBY",
        radiusKm: rKm,
        nearestHazard: null,
        nearestDistanceKm: null,
        nearbyAll: [],
        sirenMatches: [],
        unacknowledgedSirenMatches: []
      };
    }

    var uLat = clampLat(userPos.lat);
    var uLon = wrapLon(userPos.lon);
    var nearest = null;
    var nearestDist = Infinity;
    var nearbyAll = [];
    var sirenMatches = [];
    var unackSiren = [];

    for (var i = 0; i < list.length; i++) {
      var ev = list[i];
      var dist = haversineKm(uLat, uLon, ev.lat, ev.lon);
      if (!Number.isFinite(dist)) continue;
      if (dist < nearestDist) {
        nearestDist = dist;
        nearest = Object.assign({}, ev, { distance_km: Math.round(dist * 10) / 10 });
      }
      if (dist <= rKm) {
        var enriched = Object.assign({}, ev, { distance_km: Math.round(dist * 10) / 10 });
        nearbyAll.push(enriched);
        if (ev.siren_eligible && severityMeetsThreshold(ev.severity, minSeverity)) {
          sirenMatches.push(enriched);
          if (!acknowledgedIds.has(ev.id)) {
            unackSiren.push(enriched);
          }
        }
      }
    }

    nearbyAll = sortHazards(nearbyAll, "distance");
    sirenMatches = sortHazards(sirenMatches, "severity");
    unackSiren = sortHazards(unackSiren, "severity");

    var status = sirenMatches.length > 0 ? "ALERT" : (nearbyAll.length > 0 ? "WATCH" : "SAFE");
    return {
      hasLocation: true,
      status: status,
      radiusKm: rKm,
      nearestHazard: nearest,
      nearestDistanceKm: Number.isFinite(nearestDist) ? Math.round(nearestDist * 10) / 10 : null,
      nearbyAll: nearbyAll,
      sirenMatches: sirenMatches,
      unacknowledgedSirenMatches: unackSiren
    };
  }

  function evaluateWatchlist(hazards, watchlist, minSeverity, options) {
    var list = Array.isArray(hazards) ? hazards : state.hazards;
    var pins = Array.isArray(watchlist) ? watchlist : [];
    return pins.map(function (pin) {
      var res = evaluateProximity(list, { lat: pin.lat, lon: pin.lon }, pin.radiusKm || 50, minSeverity || "orange", options);
      return Object.assign({}, pin, {
        status: res.status,
        matches: res.sirenMatches,
        unacknowledgedMatches: res.unacknowledgedSirenMatches,
        nearbyCount: res.nearbyAll.length,
        nearestDistanceKm: res.nearestDistanceKm
      });
    });
  }

  function playSirenTone() {
    stopSirenTone();
    sirenRuntime.active = true;
    var AudioCtx = global.AudioContext || global.webkitAudioContext;
    if (!AudioCtx) {
      sirenRuntime.audioState = "unavailable";
      syncGlobalAudioState();
      return { active: true, audioState: sirenRuntime.audioState };
    }

    try {
      var ctx = sirenRuntime.ctx || new AudioCtx();
      sirenRuntime.ctx = ctx;

      if (ctx.state === "suspended" && typeof ctx.resume === "function") {
        ctx.resume().then(function () {
          if (sirenRuntime.active && sirenRuntime.ctx && sirenRuntime.ctx.state === "running") {
            sirenRuntime.audioState = "playing";
            syncGlobalAudioState();
          }
        }).catch(function () {
          // Keep active visual alert; audio may wait for user gesture
        });
      }

      var osc = ctx.createOscillator();
      var gain = ctx.createGain();
      osc.type = "sawtooth";
      osc.frequency.setValueAtTime(880, ctx.currentTime);
      gain.gain.setValueAtTime(0.001, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.18, ctx.currentTime + 0.08);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();

      var high = false;
      sirenRuntime.osc = osc;
      sirenRuntime.gain = gain;
      sirenRuntime.timerId = setInterval(function () {
        if (!sirenRuntime.active || !sirenRuntime.osc || !sirenRuntime.ctx) return;
        high = !high;
        var targetFreq = high ? 1320 : 880;
        try {
          sirenRuntime.osc.frequency.setTargetAtTime(targetFreq, sirenRuntime.ctx.currentTime, 0.04);
        } catch (_e) {
          // Ignore disposed context
        }
      }, 420);

      sirenRuntime.audioState = ctx.state === "running" ? "playing" : "pending_gesture";
      syncGlobalAudioState();
    } catch (_audioErr) {
      sirenRuntime.audioState = "blocked_by_autoplay";
      syncGlobalAudioState();
    }

    return { active: sirenRuntime.active, audioState: sirenRuntime.audioState };
  }

  function stopSirenTone() {
    sirenRuntime.active = false;
    if (sirenRuntime.timerId !== null) {
      clearInterval(sirenRuntime.timerId);
      sirenRuntime.timerId = null;
    }
    if (sirenRuntime.gain && sirenRuntime.ctx) {
      try {
        sirenRuntime.gain.gain.setTargetAtTime(0.0001, sirenRuntime.ctx.currentTime, 0.03);
      } catch (_e) {}
    }
    if (sirenRuntime.osc) {
      try {
        sirenRuntime.osc.stop();
        sirenRuntime.osc.disconnect();
      } catch (_e2) {}
      sirenRuntime.osc = null;
    }
    if (sirenRuntime.gain) {
      try {
        sirenRuntime.gain.disconnect();
      } catch (_e3) {}
      sirenRuntime.gain = null;
    }
    sirenRuntime.audioState = "idle";
    syncGlobalAudioState();
  }

  function getSirenState() {
    return {
      active: sirenRuntime.active,
      audioState: sirenRuntime.audioState,
      contextState: sirenRuntime.ctx ? sirenRuntime.ctx.state : "none"
    };
  }

  function safeStorageGet(key, fallback) {
    try {
      var raw = global.localStorage ? global.localStorage.getItem(key) : null;
      return raw ? JSON.parse(raw) : fallback;
    } catch (_e) {
      return fallback;
    }
  }

  function safeStorageSet(key, value) {
    try {
      if (global.localStorage) {
        global.localStorage.setItem(key, JSON.stringify(value));
      }
    } catch (_e) {}
  }

  function getWatchlist() {
    if (global.AegisNative && typeof global.AegisNative.getWatchlist === "function") {
      try {
        var raw = global.AegisNative.getWatchlist();
        var parsed = typeof raw === "string" ? JSON.parse(raw || "[]") : raw;
        if (Array.isArray(parsed)) return parsed;
      } catch (_e) {}
    }
    var stored = safeStorageGet(WATCHLIST_STORAGE_KEY, null);
    if (Array.isArray(stored)) return stored;
    return [
      { id: "preset-cairo", name: "Cairo Family Pin", lat: 30.0444, lon: 31.2357, radiusKm: 100 }
    ];
  }

  function saveWatchlist(list) {
    var clean = Array.isArray(list) ? list : [];
    safeStorageSet(WATCHLIST_STORAGE_KEY, clean);
    if (global.AegisNative && typeof global.AegisNative.saveWatchlist === "function") {
      try {
        global.AegisNative.saveWatchlist(JSON.stringify(clean));
      } catch (_e) {}
    }
    return clean;
  }

  function getGuardConfig() {
    return safeStorageGet(GUARD_STORAGE_KEY, {
      armed: false,
      radiusKm: 100,
      minSeverity: "orange",
      dndOverride: false,
      sirenForWatchlist: false
    });
  }

  function saveGuardConfig(cfg) {
    var merged = Object.assign(getGuardConfig(), cfg || {});
    safeStorageSet(GUARD_STORAGE_KEY, merged);
    return merged;
  }

  function armGuard(radiusKm, minSeverity, dndOverride, sirenForWatchlist) {
    var cfg = saveGuardConfig({
      armed: true,
      radiusKm: Number(radiusKm || 100),
      minSeverity: String(minSeverity || "orange"),
      dndOverride: Boolean(dndOverride),
      sirenForWatchlist: Boolean(sirenForWatchlist)
    });
    if (global.AegisNative && typeof global.AegisNative.armGuard === "function") {
      try {
        global.AegisNative.armGuard(cfg.radiusKm, cfg.minSeverity, cfg.dndOverride, cfg.sirenForWatchlist);
      } catch (_e) {}
    }
    return cfg;
  }

  function disarmGuard() {
    var cfg = saveGuardConfig({ armed: false });
    if (global.AegisNative && typeof global.AegisNative.disarmGuard === "function") {
      try {
        global.AegisNative.disarmGuard();
      } catch (_e) {}
    }
    return cfg;
  }

  function getCurrentLocation() {
    return new Promise(function (resolve, reject) {
      if (global.AegisNative && typeof global.AegisNative.getCurrentLocation === "function") {
        try {
          var raw = global.AegisNative.getCurrentLocation();
          var parsed = typeof raw === "string" ? JSON.parse(raw || "null") : raw;
          if (parsed && Number.isFinite(Number(parsed.lat)) && Number.isFinite(Number(parsed.lon))) {
            resolve({
              lat: clampLat(parsed.lat),
              lon: wrapLon(parsed.lon),
              accuracy: Number(parsed.accuracy || 0),
              provider: String(parsed.provider || "android"),
              timestamp: parsed.timestamp || Date.now()
            });
            return;
          }
        } catch (_nativeErr) {}
      }

      if (global.navigator && global.navigator.geolocation) {
        global.navigator.geolocation.getCurrentPosition(
          function (pos) {
            resolve({
              lat: clampLat(pos.coords.latitude),
              lon: wrapLon(pos.coords.longitude),
              accuracy: Number(pos.coords.accuracy || 0),
              provider: "browser_geolocation",
              timestamp: pos.timestamp || Date.now()
            });
          },
          function (err) {
            reject(err || new Error("Geolocation unavailable"));
          },
          { enableHighAccuracy: true, timeout: 8000, maximumAge: 60000 }
        );
        return;
      }

      reject(new Error("Geolocation unavailable"));
    });
  }

  function triggerNativeSirenIfAvailable() {
    if (global.AegisNative && typeof global.AegisNative.testFullScreenSiren === "function") {
      try {
        global.AegisNative.testFullScreenSiren();
        return true;
      } catch (_e) {}
    }
    return false;
  }

  function openSystemNotificationSettings() {
    if (global.AegisNative && typeof global.AegisNative.openSystemNotificationSettings === "function") {
      try {
        global.AegisNative.openSystemNotificationSettings();
        return true;
      } catch (_e) {}
    }
    return false;
  }

  function getAcknowledgedIds() {
    var list = safeStorageGet(ACK_STORAGE_KEY, []);
    return new Set(Array.isArray(list) ? list : []);
  }

  function acknowledgeHazardId(id) {
    if (!id) return;
    var s = getAcknowledgedIds();
    s.add(String(id));
    safeStorageSet(ACK_STORAGE_KEY, Array.from(s).slice(-250));
  }

  global.AegisDataClient = {
    NATURAL_CATEGORIES: NATURAL_CATEGORIES,
    NON_NATURAL_CATEGORIES: NON_NATURAL_CATEGORIES,
    ALL_CATEGORIES: ALL_CATEGORIES,
    SURVIVAL_CHECKLISTS: SURVIVAL_CHECKLISTS,
    CITY_PRESETS: CITY_PRESETS,
    SEVERITY_COLORS: SEVERITY_COLORS,
    wrapLon: wrapLon,
    clampLat: clampLat,
    haversineKm: haversineKm,
    isSirenEligible: isSirenEligible,
    normalizeHazard: normalizeHazard,
    loadHazards: loadHazards,
    syncNow: syncNow,
    loadChecklists: loadChecklists,
    loadInformData: loadInformData,
    lookupInform: lookupInform,
    classifyInformScore: classifyInformScore,
    computeRiskPriority: computeRiskPriority,
    isValidGlideId: isValidGlideId,
    ochaGlideUrl: ochaGlideUrl,
    filterHazards: filterHazards,
    computeCounts: computeCounts,
    evaluateProximity: evaluateProximity,
    evaluateWatchlist: evaluateWatchlist,
    playSirenTone: playSirenTone,
    stopSirenTone: stopSirenTone,
    getSirenState: getSirenState,
    hasNativeBridge: hasNativeBridge,
    isNativeAndroid: isNativeAndroid,
    getWatchlist: getWatchlist,
    saveWatchlist: saveWatchlist,
    getGuardConfig: getGuardConfig,
    saveGuardConfig: saveGuardConfig,
    armGuard: armGuard,
    disarmGuard: disarmGuard,
    getCurrentLocation: getCurrentLocation,
    triggerNativeSirenIfAvailable: triggerNativeSirenIfAvailable,
    openSystemNotificationSettings: openSystemNotificationSettings,
    getAcknowledgedIds: getAcknowledgedIds,
    acknowledgeHazardId: acknowledgeHazardId,
    getState: function () { return state; }
  };
})(window);
