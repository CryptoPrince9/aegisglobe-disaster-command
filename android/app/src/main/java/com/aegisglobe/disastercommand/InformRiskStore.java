package com.aegisglobe.disastercommand;

import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-Java EU DRMKC INFORM Risk Index store, OCHA GLIDE cross-reference helper,
 * Consultant Markdown brief builder, and offline 28-hazard survival checklist catalog.
 */
public final class InformRiskStore {

    private static final Pattern GLIDE_PATTERN =
            Pattern.compile("^[A-Z]{2}-\\d{4}-\\d{6}-[A-Z]{3}$");

    private static final Map<String, String> COUNTRY_ALIASES = new HashMap<>();
    private static final Map<String, List<String>> SURVIVAL_CHECKLISTS = new LinkedHashMap<>();

    static {
        COUNTRY_ALIASES.put("united states", "USA");
        COUNTRY_ALIASES.put("united states of america", "USA");
        COUNTRY_ALIASES.put("us", "USA");
        COUNTRY_ALIASES.put("usa", "USA");
        COUNTRY_ALIASES.put("united kingdom", "GBR");
        COUNTRY_ALIASES.put("uk", "GBR");
        COUNTRY_ALIASES.put("great britain", "GBR");
        COUNTRY_ALIASES.put("russia", "RUS");
        COUNTRY_ALIASES.put("russian federation", "RUS");
        COUNTRY_ALIASES.put("iran", "IRN");
        COUNTRY_ALIASES.put("syria", "SYR");
        COUNTRY_ALIASES.put("syrian arab republic", "SYR");
        COUNTRY_ALIASES.put("venezuela", "VEN");
        COUNTRY_ALIASES.put("bolivia", "BOL");
        COUNTRY_ALIASES.put("tanzania", "TZA");
        COUNTRY_ALIASES.put("vietnam", "VNM");
        COUNTRY_ALIASES.put("viet nam", "VNM");
        COUNTRY_ALIASES.put("south korea", "KOR");
        COUNTRY_ALIASES.put("north korea", "PRK");
        COUNTRY_ALIASES.put("dr congo", "COD");
        COUNTRY_ALIASES.put("drc", "COD");
        COUNTRY_ALIASES.put("democratic republic of the congo", "COD");
        COUNTRY_ALIASES.put("congo", "COG");
        COUNTRY_ALIASES.put("ivory coast", "CIV");
        COUNTRY_ALIASES.put("laos", "LAO");
        COUNTRY_ALIASES.put("moldova", "MDA");
        COUNTRY_ALIASES.put("turkey", "TUR");
        COUNTRY_ALIASES.put("turkiye", "TUR");
        COUNTRY_ALIASES.put("czechia", "CZE");
        COUNTRY_ALIASES.put("czech republic", "CZE");
        COUNTRY_ALIASES.put("eswatini", "SWZ");
        COUNTRY_ALIASES.put("myanmar", "MMR");
        COUNTRY_ALIASES.put("burma", "MMR");
        COUNTRY_ALIASES.put("uae", "ARE");
        COUNTRY_ALIASES.put("united arab emirates", "ARE");
        COUNTRY_ALIASES.put("south sudan", "SSD");
        COUNTRY_ALIASES.put("central african republic", "CAF");
        COUNTRY_ALIASES.put("palestine", "PSE");
        COUNTRY_ALIASES.put("state of palestine", "PSE");

        // 14 Natural & Biological categories
        SURVIVAL_CHECKLISTS.put("Earthquake", Arrays.asList(
                "Drop, cover under sturdy furniture, and hold on until shaking stops.",
                "Stay away from glass, exterior walls, and heavy unsecured shelving.",
                "If outdoors, move to an open area clear of buildings, trees, and power lines.",
                "Expect aftershocks and inspect gas/water lines before re-entering structures."));
        SURVIVAL_CHECKLISTS.put("Tsunami", Arrays.asList(
                "Move immediately to high ground or inland at least 30 meters above sea level.",
                "Never wait for an official siren if you feel strong coastal shaking.",
                "Stay away from beaches, harbors, and river mouths for several hours.",
                "Wait for official all-clear; subsequent waves can be larger than the first."));
        SURVIVAL_CHECKLISTS.put("Flood", Arrays.asList(
                "Move to higher floors or elevated terrain before water blocks exit routes.",
                "Never walk, swim, or drive through moving floodwaters ('Turn Around, Don't Drown').",
                "Shut off main electrical breakers if water approaches outlets and it is safe.",
                "Boil or disinfect tap water until local authorities confirm supply safety."));
        SURVIVAL_CHECKLISTS.put("Wildfire", Arrays.asList(
                "Evacuate immediately if ordered; pre-pack N95 masks, medications, and documents.",
                "Close all windows, vents, and doors to block embers and smoke infiltration.",
                "Keep vehicle headlights on and follow designated evacuation corridors.",
                "Monitor air quality (PM2.5) and create a clean-air room if sheltering in place."));
        SURVIVAL_CHECKLISTS.put("Extreme Heat / Cold", Arrays.asList(
                "Hydrate regularly with water and electrolytes; avoid strenuous midday activity.",
                "Use cooling centers or shaded, ventilated spaces; check vulnerable neighbors.",
                "During extreme cold, layer dry insulated clothing and prevent pipe freezing.",
                "Never run fuel generators or charcoal grills indoors due to carbon monoxide risk."));
        SURVIVAL_CHECKLISTS.put("Tornado & Severe Storm", Arrays.asList(
                "Seek shelter in a basement, storm cellar, or interior windowless room on lowest floor.",
                "Protect head and neck with heavy blankets, pillows, or a helmet.",
                "Avoid mobile homes, auditoriums, and highway overpasses.",
                "Watch for downed power lines and structural debris after the storm passes."));
        SURVIVAL_CHECKLISTS.put("Tropical Cyclone", Arrays.asList(
                "Board windows, secure outdoor objects, and evacuate storm-surge zones early.",
                "Stock at least 72 hours of drinking water, non-perishable food, and backup power.",
                "Do not go outside during the calm eye of the storm; winds reverse violently.",
                "Avoid flooded roads and downed lines once the cyclone moves inland."));
        SURVIVAL_CHECKLISTS.put("Blizzard & Ice Storm", Arrays.asList(
                "Stay indoors and avoid all non-essential road travel during whiteout warnings.",
                "Keep emergency blankets, flashlights, and battery radio accessible.",
                "If stranded in a vehicle, clear the exhaust pipe and run heat intermittently.",
                "Use safe indoor heating practices and watch for frostbite and hypothermia."));
        SURVIVAL_CHECKLISTS.put("Volcanic Activity", Arrays.asList(
                "Follow exclusion-zone and lahar-valley evacuation orders immediately.",
                "Wear N95 respirators and goggles to protect lungs and eyes from volcanic ash.",
                "Close windows, doors, and HVAC intakes; seal gaps with damp towels.",
                "Clear heavy ash accumulation from flat roofs safely to prevent collapse."));
        SURVIVAL_CHECKLISTS.put("Drought & Landslide", Arrays.asList(
                "Evacuate steep slopes immediately if cracking ground or rumbling occurs.",
                "Conserve potable water and store emergency reserves in sealed containers.",
                "Avoid river canyons and debris-flow channels during intense rainfall after drought.",
                "Report broken water mains or hillside seepage to local civil protection."));
        SURVIVAL_CHECKLISTS.put("Space Weather", Arrays.asList(
                "Unplug sensitive electronics and use surge protectors during geomagnetic alerts.",
                "Expect GPS, HF radio, and satellite degradation; keep offline maps ready.",
                "Maintain local cash and backup battery banks for regional grid fluctuations.",
                "Monitor official aviation and grid operator advisories for restoration timelines."));
        SURVIVAL_CHECKLISTS.put("Epidemic & Pandemic", Arrays.asList(
                "Follow WHO, CDC, and national Ministry of Health transmission guidance.",
                "Stock a 14-day supply of essential medications, ORS, thermometer, and N95/FFP2 masks.",
                "Avoid crowded enclosed spaces or unsafe water/vector exposure per pathogen.",
                "Isolate early if symptomatic and call medical hotlines before clinic visits."));
        SURVIVAL_CHECKLISTS.put("Air Quality & Dust", Arrays.asList(
                "Stay indoors with windows and doors sealed; run HEPA or recirculating AC filters.",
                "Wear a properly fitted N95/KN95/FFP2 respirator if outdoor travel is unavoidable.",
                "Avoid outdoor exercise, especially for children, seniors, and asthma patients.",
                "Pull over safely with lights off during zero-visibility dust storms."));
        SURVIVAL_CHECKLISTS.put("Famine & Food Crisis", Arrays.asList(
                "Prioritize safe drinking water (boil, filter, or chlorine-treat) and dense staples.",
                "Verify official humanitarian food distribution sites via UN/local agencies.",
                "Protect infants, pregnant women, and elderly with hydration and micronutrients.",
                "Coordinate with local mutual-aid networks and verified aid announcements."));

        // 14 Geopolitical, Economic & Non-Natural categories
        SURVIVAL_CHECKLISTS.put("Wars & Armed Conflict", Arrays.asList(
                "Move to an interior reinforced room, stairwell, or shelter away from glass.",
                "Keep away from windows during sirens or explosions; lie flat and cover head.",
                "Prepare a grab bag with IDs, trauma kit, water, power bank, and essential meds.",
                "Avoid unexploded ordnance, suspicious debris, and active military positions."));
        SURVIVAL_CHECKLISTS.put("Civil War & Insurgency", Arrays.asList(
                "Monitor checkpoint locations, control lines, and verified evacuation corridors.",
                "Keep physical copies of IDs, offline maps, backup power, and multi-currency cash.",
                "Avoid political symbols, photographing checkpoints, and night travel.",
                "Register with your embassy or humanitarian coordination desk."));
        SURVIVAL_CHECKLISTS.put("Civil Unrest & Riots", Arrays.asList(
                "Avoid protest zones, plazas, transit hubs, and barricades; monitor curfews.",
                "If near tear gas, move upwind immediately, do not rub eyes, flush with clean water.",
                "Keep a charged phone, offline maps, and alternate walking routes home.",
                "Maintain a 72-hour household buffer of water, food, cash, and medications."));
        SURVIVAL_CHECKLISTS.put("Terrorism & Security", Arrays.asList(
                "Follow 'Run, Hide, Tell': evacuate if safe, hide behind solid cover, silence phone.",
                "Clear the perimeter rapidly to avoid secondary devices or unattended packages.",
                "Follow responder commands with hands visible and report verified details only.",
                "Check official embassy and police advisories before resuming transit."));
        SURVIVAL_CHECKLISTS.put("Financial & Currency Crisis", Arrays.asList(
                "Keep a diversified emergency buffer in small-denomination physical cash.",
                "Maintain access to at least two independent payment rails or institutions.",
                "Avoid panic-driven fraudulent recovery schemes or unverified transfer apps.",
                "Review official central bank notices and essential household supply budgets."));
        SURVIVAL_CHECKLISTS.put("Supply Chain & Energy", Arrays.asList(
                "Keep vehicle fuel tanks above half and store safe backup lighting/power banks.",
                "Refill critical prescription medications early before distribution delays.",
                "For operations: activate dual-source suppliers and buffer inventory.",
                "Avoid unsafe indoor fuel storage or unvented generators during rationing."));
        SURVIVAL_CHECKLISTS.put("Mass Displacement", Arrays.asList(
                "Pack grab-bags: waterproof IDs, meds, water purification tablets, cash, chargers.",
                "Verify border status and official UNHCR/Red Cross reception points before moving.",
                "Travel in daylight on verified routes and share checkpoints with trusted contacts.",
                "Protect children with written emergency contact cards."));
        SURVIVAL_CHECKLISTS.put("Industrial & Chemical", Arrays.asList(
                "Shelter in place immediately unless ordered to evacuate upwind of the plume.",
                "Shut off HVAC, fans, and vents; seal window and door gaps with plastic and tape.",
                "Move to an upper interior room for dense gases; avoid low-lying basements.",
                "If exposed, seal outer clothing in a bag and wash skin with soap and water."));
        SURVIVAL_CHECKLISTS.put("Nuclear & Radiological", Arrays.asList(
                "Get inside the nearest sturdy concrete or brick building immediately; stay inside.",
                "Move to a basement or center room away from exterior walls and roofs.",
                "Remove contaminated clothing and shower gently without scrubbing or conditioner.",
                "Take potassium iodide (KI) only if explicitly instructed by health authorities."));
        SURVIVAL_CHECKLISTS.put("Oil & Maritime", Arrays.asList(
                "Keep clear of affected shorelines, harbors, and slick zones.",
                "Avoid contact with crude oil, dispersants, and contaminated seafood or water.",
                "Close coastal ventilation intakes if hydrocarbon fumes blow onshore.",
                "Follow port authority and coast guard exclusion perimeters."));
        SURVIVAL_CHECKLISTS.put("Power Grid Failure", Arrays.asList(
                "Switch off major appliances to prevent surge damage when power returns.",
                "Keep refrigerator and freezer doors closed to preserve food temperature.",
                "Place generators outdoors at least 6 meters from windows and doors.",
                "Conserve phone battery by enabling low-power mode and using SMS."));
        SURVIVAL_CHECKLISTS.put("Cyber & Telecom Outage", Arrays.asList(
                "Use offline-capable maps, emergency radio broadcasts, and printed contact lists.",
                "Carry small denominations of physical cash if payment networks go offline.",
                "Verify instructions through official broadcast channels rather than rumors.",
                "Avoid unverified outage-relief links or sharing credentials during disruptions."));
        SURVIVAL_CHECKLISTS.put("Transport Disaster", Arrays.asList(
                "Stay clear of crash or derailment corridors to keep access open for rescue teams.",
                "Watch for secondary hazards such as fuel leaks, fires, or hazardous cargo.",
                "Move upwind if smoke or chemical tankers are involved in a rail or road wreck.",
                "Follow official rerouting and passenger reunification hotlines."));
        SURVIVAL_CHECKLISTS.put("Major Structural Fire", Arrays.asList(
                "Evacuate immediately via stairs; never use elevators during a fire alarm.",
                "Stay low beneath toxic smoke layers and test closed doors for heat before opening.",
                "If trapped, seal door gaps with wet cloth and signal responders from a window.",
                "Keep clear of falling facade debris and upwind of heavy smoke plumes."));
    }

    public static final class InformEntry {
        public final String iso3;
        public final String name;
        public final double risk;
        public final double hazard;
        public final double vulnerability;
        public final double coping;
        public final String riskClass;

        public InformEntry(String iso3, String name, double risk, double hazard,
                           double vulnerability, double coping, String riskClass) {
            this.iso3 = iso3;
            this.name = name;
            this.risk = risk;
            this.hazard = hazard;
            this.vulnerability = vulnerability;
            this.coping = coping;
            this.riskClass = (riskClass != null && !riskClass.isEmpty()) ? riskClass : classifyScore(risk);
        }
    }

    private final String releaseName;
    private final Map<String, InformEntry> byIso3;
    private final Map<String, InformEntry> byName;

    private InformRiskStore(String releaseName, Map<String, InformEntry> byIso3, Map<String, InformEntry> byName) {
        this.releaseName = releaseName;
        this.byIso3 = byIso3;
        this.byName = byName;
    }

    public static InformRiskStore empty() {
        return new InformRiskStore("INFORM Risk Index", Collections.<String, InformEntry>emptyMap(),
                Collections.<String, InformEntry>emptyMap());
    }

    public static InformRiskStore fromJson(String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            return empty();
        }
        Map<String, InformEntry> isoMap = new HashMap<>();
        Map<String, InformEntry> nameMap = new HashMap<>();
        String release = "INFORM Risk Index";
        try {
            JSONObject root = new JSONObject(jsonText);
            release = root.optString("release", release);
            JSONObject countries = root.optJSONObject("countries");
            if (countries != null) {
                Iterator<String> keys = countries.keys();
                while (keys.hasNext()) {
                    String iso3 = keys.next().trim().toUpperCase(Locale.US);
                    JSONObject c = countries.optJSONObject(iso3);
                    if (c == null) {
                        continue;
                    }
                    double risk = c.optDouble("risk", Double.NaN);
                    if (!Double.isFinite(risk)) {
                        continue;
                    }
                    String name = c.optString("name", iso3).trim();
                    InformEntry entry = new InformEntry(
                            iso3,
                            name,
                            risk,
                            c.optDouble("hazard", risk),
                            c.optDouble("vulnerability", risk),
                            c.optDouble("coping", risk),
                            c.optString("class", classifyScore(risk))
                    );
                    isoMap.put(iso3, entry);
                    String low = name.toLowerCase(Locale.US);
                    nameMap.put(low, entry);
                    String cleaned = cleanCountryToken(name);
                    if (!cleaned.isEmpty()) {
                        nameMap.put(cleaned, entry);
                    }
                }
                for (Map.Entry<String, String> alias : COUNTRY_ALIASES.entrySet()) {
                    InformEntry hit = isoMap.get(alias.getValue());
                    if (hit != null) {
                        nameMap.put(alias.getKey(), hit);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return new InformRiskStore(release, isoMap, nameMap);
    }

    public String getReleaseName() {
        return releaseName;
    }

    public int size() {
        return byIso3.size();
    }

    public InformEntry lookupCountry(String country) {
        if (country == null || country.trim().isEmpty() || byIso3.isEmpty()) {
            return null;
        }
        String raw = country.trim();
        String low = raw.toLowerCase(Locale.US);
        if ("global".equals(low) || "world".equals(low) || "unknown".equals(low) || "simulation".equals(low)) {
            return null;
        }
        InformEntry direct = lookupToken(raw);
        if (direct != null) {
            return direct;
        }
        String[] parts = raw.split("[,;/|]+|\\band\\b");
        InformEntry best = null;
        for (String part : parts) {
            InformEntry hit = lookupToken(part);
            if (hit != null && (best == null || hit.risk > best.risk)) {
                best = hit;
            }
        }
        return best;
    }

    private InformEntry lookupToken(String token) {
        if (token == null) return null;
        String t = token.trim();
        if (t.isEmpty()) return null;
        String upper = t.toUpperCase(Locale.US);
        if (upper.length() == 3 && byIso3.containsKey(upper)) {
            return byIso3.get(upper);
        }
        String low = t.toLowerCase(Locale.US);
        if (byName.containsKey(low)) {
            return byName.get(low);
        }
        return byName.get(cleanCountryToken(t));
    }

    private static String cleanCountryToken(String s) {
        return s.replaceAll("\\([^)]*\\)", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.US);
    }

    public static String classifyScore(double score) {
        if (!Double.isFinite(score)) return "Unrated";
        if (score >= 6.5) return "Very High";
        if (score >= 5.0) return "High";
        if (score >= 3.5) return "Medium";
        if (score >= 2.0) return "Low";
        return "Very Low";
    }

    public static boolean isValidGlideId(String glideId) {
        if (glideId == null) return false;
        String s = glideId.trim().toUpperCase(Locale.US);
        if (s.isEmpty() || "-".equals(s) || "N/A".equals(s) || "NONE".equals(s) || "NULL".equals(s)) {
            return false;
        }
        return GLIDE_PATTERN.matcher(s).matches() || (s.length() >= 8 && s.contains("-") && s.matches(".*\\d.*"));
    }

    public static String ochaGlideUrl(String glideId, String matchedUrl) {
        if (!isValidGlideId(glideId)) return "";
        String clean = glideId.trim().toUpperCase(Locale.US);
        if (matchedUrl != null) {
            String cand = matchedUrl.trim();
            if (cand.startsWith("https://reliefweb.int/") || cand.startsWith("http://reliefweb.int/")) {
                return cand;
            }
        }
        try {
            return "https://reliefweb.int/disasters?search=" + URLEncoder.encode(clean, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            return "https://reliefweb.int/disasters?search=" + clean;
        }
    }

    public static double computeRiskWeightedPriority(int severityScore, InformEntry inform, int populationExposed) {
        double sev = Math.max(0.0, Math.min(100.0, severityScore));
        int pop = Math.max(0, populationExposed);
        double expBonus = pop > 0 ? Math.min(15.0, Math.log10(1.0 + pop) * 2.2) : 0.0;
        double raw = (inform != null && Double.isFinite(inform.risk))
                ? sev * (0.75 + 0.05 * Math.max(0.0, Math.min(10.0, inform.risk))) + expBonus
                : sev + expBonus;
        return Math.round(Math.max(0.0, Math.min(130.0, raw)) * 10.0) / 10.0;
    }

    public static final class BriefMetrics {
        public final int uniqueGlideCount;
        public final long deduplicatedExposure;

        public BriefMetrics(int uniqueGlideCount, long deduplicatedExposure) {
            this.uniqueGlideCount = uniqueGlideCount;
            this.deduplicatedExposure = deduplicatedExposure;
        }
    }

    public static BriefMetrics computeBriefMetrics(List<HazardRecord> hazards) {
        List<HazardRecord> list = hazards != null ? hazards : Collections.<HazardRecord>emptyList();
        Map<String, Integer> maxExposureByGlide = new HashMap<>();
        long nonGlideExposure = 0;
        for (HazardRecord h : list) {
            int pop = Math.max(0, h.populationExposed);
            if (isValidGlideId(h.glideId)) {
                String g = h.glideId.trim().toUpperCase(Locale.US);
                Integer prev = maxExposureByGlide.get(g);
                if (prev == null || pop > prev) {
                    maxExposureByGlide.put(g, pop);
                }
            } else if (pop > 0) {
                nonGlideExposure += pop;
            }
        }
        long totalExposed = nonGlideExposure;
        for (Integer pop : maxExposureByGlide.values()) {
            totalExposed += pop;
        }
        return new BriefMetrics(maxExposureByGlide.size(), totalExposed);
    }

    public static String buildMarkdownBrief(List<HazardRecord> hazards, InformRiskStore informStore, String syncedAt) {
        List<HazardRecord> list = hazards != null ? hazards : Collections.<HazardRecord>emptyList();
        InformRiskStore store = informStore != null ? informStore : empty();
        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.US);

        int natCount = 0;
        int nonNatCount = 0;
        int red = 0;
        int orange = 0;
        int yellow = 0;
        int green = 0;
        Map<String, String> rwUrlByGlide = new HashMap<>();

        for (HazardRecord h : list) {
            if ("natural".equals(h.domain)) natCount++;
            else nonNatCount++;
            if ("red".equals(h.severity)) red++;
            else if ("orange".equals(h.severity)) orange++;
            else if ("yellow".equals(h.severity)) yellow++;
            else green++;
            if (isValidGlideId(h.glideId)) {
                String g = h.glideId.trim().toUpperCase(Locale.US);
                if (h.sourceUrl != null && h.sourceUrl.startsWith("https://reliefweb.int/") && !rwUrlByGlide.containsKey(g)) {
                    rwUrlByGlide.put(g, h.sourceUrl);
                }
            }
        }
        BriefMetrics metrics = computeBriefMetrics(list);

        StringBuilder md = new StringBuilder();
        md.append("# AegisGlobe Executive Situation Brief\n");
        md.append("**Snapshot:** ").append((syncedAt != null && !syncedAt.isEmpty()) ? syncedAt : "Local Cache").append("  \n");
        md.append("**Active Hazards:** ").append(list.size())
                .append(" (Natural: ").append(natCount).append(" | Non-Natural: ").append(nonNatCount).append(")  \n");
        md.append("**Severity Triage:** Red: ").append(red).append(" | Orange: ").append(orange)
                .append(" | Yellow: ").append(yellow).append(" | Green: ").append(green).append("  \n");
        md.append("**Humanitarian Context:** ").append(store.getReleaseName())
                .append(" | GLIDE-Tracked Crises: ").append(metrics.uniqueGlideCount)
                .append(" | Reported Exposure: ").append(nf.format(metrics.deduplicatedExposure)).append("\n\n");
        md.append("## Priority Incidents\n");

        List<String> xrefRows = new ArrayList<>();
        int maxItems = Math.min(12, list.size());
        for (int i = 0; i < maxItems; i++) {
            HazardRecord h = list.get(i);
            InformEntry inf = store.lookupCountry(h.country);
            String g = isValidGlideId(h.glideId) ? h.glideId.trim().toUpperCase(Locale.US) : "";
            String ochaUrl = !g.isEmpty() ? ochaGlideUrl(g, rwUrlByGlide.get(g)) : "";
            double priority = computeRiskWeightedPriority(h.severityScore, inf, h.populationExposed);

            md.append(i + 1).append(". **[").append(h.severity.toUpperCase(Locale.US)).append("] ")
                    .append(h.title).append("**");
            if (h.magnitudeOrMetric != null && !h.magnitudeOrMetric.isEmpty()) {
                md.append(" (").append(h.magnitudeOrMetric).append(")");
            }
            md.append(" — ").append(h.country != null && !h.country.isEmpty() ? h.country : "Global")
                    .append(" | Source: ").append(h.sourceName).append(" [").append(h.provenance).append("]");
            if (h.populationExposed > 0) {
                md.append(" | Exposed: **").append(nf.format(h.populationExposed)).append("**");
            }
            if (inf != null) {
                md.append(String.format(Locale.US,
                        " | INFORM: **%.1f/10** (%s, HA %.1f / VU %.1f / CC %.1f)",
                        inf.risk, inf.riskClass, inf.hazard, inf.vulnerability, inf.coping));
            }
            if (!g.isEmpty() && !ochaUrl.isEmpty()) {
                md.append(" | GLIDE: [`").append(g).append("`](").append(ochaUrl).append(")");
            }
            md.append("\n");

            if (!g.isEmpty() || h.populationExposed > 0 || inf != null) {
                String safeTitle = h.title.replace("|", "/").trim();
                String safeCountry = (h.country != null && !h.country.isEmpty() ? h.country : "Global").replace("|", "/");
                String popCell = h.populationExposed > 0 ? nf.format(h.populationExposed) : "—";
                String gCell = (!g.isEmpty() && !ochaUrl.isEmpty()) ? ("[`" + g + "`](" + ochaUrl + ")") : "—";
                String infCell = inf != null ? String.format(Locale.US, "%.1f (%s)", inf.risk, inf.riskClass) : "—";
                xrefRows.add(String.format(Locale.US, "| %s | %s | %s | %s | %s | %s | %.1f |",
                        safeTitle, safeCountry, h.severity.toUpperCase(Locale.US), popCell, gCell, infCell, priority));
            }
        }

        if (!xrefRows.isEmpty()) {
            md.append("\n## Humanitarian GLIDE & Exposure Cross-Reference\n");
            md.append("| Incident | Country | Severity | Exposed Pop. | GLIDE / OCHA Link | INFORM Risk | Priority |\n");
            md.append("| --- | --- | --- | ---: | --- | --- | ---: |\n");
            for (String row : xrefRows) {
                md.append(row).append("\n");
            }
        }
        return md.toString();
    }

    public static List<String> getAllChecklistCategories() {
        return new ArrayList<>(SURVIVAL_CHECKLISTS.keySet());
    }

    public static List<String> getChecklistSteps(String categoryLabel) {
        List<String> steps = SURVIVAL_CHECKLISTS.get(categoryLabel);
        if (steps != null) {
            return steps;
        }
        return SURVIVAL_CHECKLISTS.values().iterator().next();
    }
}
