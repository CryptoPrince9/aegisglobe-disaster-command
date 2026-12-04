package com.aegisglobe.disastercommand;

import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Resilient live hazard feed client.
 * Tries the static GitHub Pages snapshot first and falls back to direct USGS, GDACS, NASA EONET, and NOAA NWS APIs.
 */
public final class FeedSyncClient {

    public static final String PAGES_SNAPSHOT_URL =
            "https://cryptoprince9.github.io/aegisglobe-disaster-command/hazards.json";
    public static final String USGS_URL =
            "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_day.geojson";
    public static final String GDACS_URL =
            "https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH?eventlist=EQ;TC;FL;VO;DR;WF&alertlevel=Green;Orange;Red";
    public static final String EONET_URL =
            "https://eonet.gsfc.nasa.gov/api/v3/events?status=open&limit=100";
    public static final String NOAA_NWS_URL =
            "https://api.weather.gov/alerts/active?status=actual";

    private static final String USER_AGENT = "AegisGlobeCommand/1.0 (aakwaqf@gmail.com)";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;

    private FeedSyncClient() {
    }

    public static List<HazardRecord> fetchHazards() {
        String pagesBody = httpGet(PAGES_SNAPSHOT_URL);
        if (pagesBody != null) {
            List<HazardRecord> parsed = parseSnapshotJson(pagesBody);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        }

        Map<String, HazardRecord> merged = new LinkedHashMap<>();
        addAllUnique(merged, parseUsgsGeoJson(httpGet(USGS_URL)));
        addAllUnique(merged, parseGdacsGeoJson(httpGet(GDACS_URL)));
        addAllUnique(merged, parseEonetJson(httpGet(EONET_URL)));
        addAllUnique(merged, parseNoaaNwsGeoJson(httpGet(NOAA_NWS_URL)));
        return new ArrayList<>(merged.values());
    }

    private static void addAllUnique(Map<String, HazardRecord> target, List<HazardRecord> items) {
        if (items == null) {
            return;
        }
        for (HazardRecord item : items) {
            if (item != null && item.id != null && !item.id.isEmpty() && !target.containsKey(item.id)) {
                target.put(item.id, item);
            }
        }
    }

    static List<HazardRecord> parseSnapshotJson(String body) {
        List<HazardRecord> list = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) {
            return list;
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONArray arr = root.optJSONArray("hazards");
            if (arr == null) {
                return list;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String id = o.optString("id", "").trim();
                String subcat = o.optString("subcategory", "earthquake").trim();
                String title = o.optString("title", "Hazard Alert").trim();
                double lat = o.optDouble("lat", Double.NaN);
                double lon = o.optDouble("lon", Double.NaN);
                if (id.isEmpty() || !Double.isFinite(lat) || !Double.isFinite(lon)) {
                    continue;
                }
                String sourceType = o.optString("source_type", "official_hazard");
                boolean sirenFlag = o.optBoolean("siren_eligible", false);
                list.add(new HazardRecord.Builder(id, subcat, title)
                        .domain(o.optString("domain", "natural"))
                        .category(o.optString("category", ""))
                        .summary(o.optString("summary", ""))
                        .lat(lat)
                        .lon(lon)
                        .severity(o.optString("severity", "green"))
                        .severityScore(o.optInt("severity_score", 25))
                        .radiusKm(o.optDouble("radius_km", 50.0))
                        .magnitudeOrMetric(o.optString("magnitude_or_metric", ""))
                        .country(o.optString("country", ""))
                        .region(o.optString("region", ""))
                        .sourceName(o.optString("source_name", ""))
                        .sourceType(sourceType)
                        .sourceUrl(o.optString("source_url", ""))
                        .glideId(o.optString("glide_id", ""))
                        .publishedAt(o.optString("published_at", ""))
                        .provenance(o.optString("provenance", "LIVE"))
                        .sirenEligible(ProximityEvaluator.isAuthoritativeSirenAllowed(sourceType, sirenFlag))
                        .build());
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static List<HazardRecord> parseUsgsGeoJson(String body) {
        List<HazardRecord> list = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) {
            return list;
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONArray features = root.optJSONArray("features");
            if (features == null) {
                return list;
            }
            for (int i = 0; i < features.length(); i++) {
                JSONObject feat = features.optJSONObject(i);
                if (feat == null) {
                    continue;
                }
                String fid = feat.optString("id", "").trim();
                JSONObject props = feat.optJSONObject("properties");
                JSONObject geom = feat.optJSONObject("geometry");
                JSONArray coords = geom != null ? geom.optJSONArray("coordinates") : null;
                if (fid.isEmpty() || props == null || coords == null || coords.length() < 2) {
                    continue;
                }
                double lon = coords.optDouble(0, Double.NaN);
                double lat = coords.optDouble(1, Double.NaN);
                double depth = coords.length() > 2 ? coords.optDouble(2, Double.NaN) : Double.NaN;
                double mag = props.optDouble("mag", Double.NaN);
                if (!Double.isFinite(lat) || !Double.isFinite(lon) || !Double.isFinite(mag)) {
                    continue;
                }
                int tsunami = props.optInt("tsunami", 0);
                String alert = props.optString("alert", "").trim().toLowerCase(Locale.US);
                String severity;
                int score;
                if (mag >= 7.0 || "red".equals(alert)) {
                    severity = "red";
                    score = Math.min(100, (int) (82 + Math.max(0.0, mag - 7.0) * 10));
                } else if (mag >= 5.5 || "orange".equals(alert) || (tsunami == 1 && mag >= 5.0)) {
                    severity = "orange";
                    score = Math.min(84, (int) (58 + Math.max(0.0, mag - 5.5) * 12));
                } else if (mag >= 4.5 || "yellow".equals(alert)) {
                    severity = "yellow";
                    score = Math.min(59, (int) (38 + Math.max(0.0, mag - 4.5) * 18));
                } else {
                    severity = "green";
                    score = Math.max(10, Math.min(35, (int) (mag * 8)));
                }
                String place = props.optString("place", "Global Seismic Event").trim();
                String metric = String.format(Locale.US, "M %.1f", mag)
                        + (Double.isFinite(depth) ? String.format(Locale.US, " • Depth %.0f km", depth) : "")
                        + (tsunami == 1 ? " • Tsunami Flag" : "");
                double radiusKm = Math.min(500.0, Math.max(20.0, Math.pow(Math.max(mag, 1.0), 2) * 3.5));
                boolean sirenEligible = "red".equals(severity) || "orange".equals(severity);
                list.add(new HazardRecord.Builder("usgs-" + fid, "earthquake",
                        String.format(Locale.US, "M %.1f Earthquake - %s", mag, place))
                        .domain("natural")
                        .category("Earthquake")
                        .summary(metric + " seismic event near " + place + ".")
                        .lat(lat)
                        .lon(lon)
                        .severity(severity)
                        .severityScore(score)
                        .radiusKm(radiusKm)
                        .magnitudeOrMetric(metric)
                        .country(place.contains(",") ? place.substring(place.lastIndexOf(',') + 1).trim() : place)
                        .region("Global")
                        .sourceName("USGS")
                        .sourceType("official_hazard")
                        .sourceUrl(props.optString("url", "https://earthquake.usgs.gov/"))
                        .publishedAt(epochMsToIso(props.optLong("time", 0L)))
                        .provenance("LIVE")
                        .sirenEligible(sirenEligible)
                        .build());
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static List<HazardRecord> parseGdacsGeoJson(String body) {
        List<HazardRecord> list = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) {
            return list;
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONArray features = root.optJSONArray("features");
            if (features == null) {
                return list;
            }
            for (int i = 0; i < features.length(); i++) {
                JSONObject feat = features.optJSONObject(i);
                if (feat == null) {
                    continue;
                }
                JSONObject props = feat.optJSONObject("properties");
                double[] centroid = extractCentroid(feat.optJSONObject("geometry"));
                if (props == null || centroid == null) {
                    continue;
                }
                String evType = props.optString("eventtype", "").trim().toUpperCase(Locale.US);
                String subcat = mapGdacsSubcategory(evType);
                String evId = props.optString("eventid", "").trim();
                if (subcat == null || evId.isEmpty()) {
                    continue;
                }
                String rawAlert = props.optString("alertlevel", "Green").trim().toLowerCase(Locale.US);
                String severity = ("red".equals(rawAlert) || "orange".equals(rawAlert) || "green".equals(rawAlert))
                        ? rawAlert
                        : "yellow";
                int score = "red".equals(severity) ? 88 : ("orange".equals(severity) ? 68 : ("yellow".equals(severity) ? 45 : 22));
                String title = props.optString("name", props.optString("eventname", "GDACS " + evType)).trim();
                String summary = stripHtml(props.optString("htmldescription", props.optString("description", title)));
                String country = props.optString("country", "Global").trim();
                JSONObject sevData = props.optJSONObject("severitydata");
                String metric = sevData != null
                        ? sevData.optString("severitytext", "GDACS " + severity.toUpperCase(Locale.US))
                        : "GDACS " + severity.toUpperCase(Locale.US);
                JSONObject urlObj = props.optJSONObject("url");
                String srcUrl = urlObj != null ? urlObj.optString("report", "https://www.gdacs.org/") : "https://www.gdacs.org/";
                boolean sirenEligible = "red".equals(severity) || "orange".equals(severity);
                list.add(new HazardRecord.Builder("gdacs-" + evType + "-" + evId, subcat, title)
                        .domain("natural")
                        .category(subcat)
                        .summary(summary)
                        .lat(centroid[0])
                        .lon(centroid[1])
                        .severity(severity)
                        .severityScore(score)
                        .radiusKm(gdacsDefaultRadius(subcat))
                        .magnitudeOrMetric(metric)
                        .country(country)
                        .region("Global")
                        .sourceName("GDACS")
                        .sourceType("official_hazard")
                        .sourceUrl(srcUrl)
                        .glideId(props.optString("glide", "").trim())
                        .publishedAt(props.optString("fromdate", ""))
                        .provenance("LIVE")
                        .sirenEligible(sirenEligible)
                        .build());
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static List<HazardRecord> parseEonetJson(String body) {
        List<HazardRecord> list = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) {
            return list;
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONArray events = root.optJSONArray("events");
            if (events == null) {
                return list;
            }
            for (int i = 0; i < events.length(); i++) {
                JSONObject ev = events.optJSONObject(i);
                if (ev == null) {
                    continue;
                }
                String eid = ev.optString("id", "").trim();
                JSONArray geoms = ev.optJSONArray("geometry");
                if (eid.isEmpty() || geoms == null || geoms.length() == 0) {
                    continue;
                }
                JSONObject latest = geoms.optJSONObject(geoms.length() - 1);
                double[] centroid = extractCentroid(latest);
                if (centroid == null) {
                    continue;
                }
                JSONArray cats = ev.optJSONArray("categories");
                String primaryCat = (cats != null && cats.length() > 0 && cats.optJSONObject(0) != null)
                        ? cats.optJSONObject(0).optString("id", "wildfires")
                        : "wildfires";
                String title = ev.optString("title", eid).trim();
                String subcat = mapEonetSubcategory(primaryCat, title);
                String domain = "manmade".equals(primaryCat) ? "non_natural" : "natural";
                String severity = ("volcanoes".equals(primaryCat) || "severeStorms".equals(primaryCat)
                        || "floods".equals(primaryCat) || "manmade".equals(primaryCat))
                        ? "orange"
                        : ("seaLakeIce".equals(primaryCat) ? "green" : "yellow");
                int score = "orange".equals(severity) ? 68 : ("yellow".equals(severity) ? 45 : 22);
                boolean sirenEligible = "red".equals(severity) || "orange".equals(severity);
                list.add(new HazardRecord.Builder("eonet-" + eid, subcat, title)
                        .domain(domain)
                        .category(subcat)
                        .summary(ev.optString("description", title).trim())
                        .lat(centroid[0])
                        .lon(centroid[1])
                        .severity(severity)
                        .severityScore(score)
                        .radiusKm(50.0)
                        .magnitudeOrMetric(subcat)
                        .country("Global")
                        .region("Global")
                        .sourceName("NASA EONET")
                        .sourceType("official_hazard")
                        .sourceUrl(ev.optString("link", "https://eonet.gsfc.nasa.gov/"))
                        .publishedAt(latest != null ? latest.optString("date", "") : "")
                        .provenance("LIVE")
                        .sirenEligible(sirenEligible)
                        .build());
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static List<HazardRecord> parseNoaaNwsGeoJson(String body) {
        List<HazardRecord> list = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) {
            return list;
        }
        try {
            JSONObject root = new JSONObject(body);
            JSONArray features = root.optJSONArray("features");
            if (features == null) {
                return list;
            }
            for (int i = 0; i < features.length(); i++) {
                JSONObject feat = features.optJSONObject(i);
                if (feat == null) {
                    continue;
                }
                JSONObject props = feat.optJSONObject("properties");
                double[] centroid = extractCentroid(feat.optJSONObject("geometry"));
                if (props == null || centroid == null) {
                    continue;
                }
                String eventName = props.optString("event", "Weather Alert").trim();
                String rawSev = props.optString("severity", "Minor").trim();
                String severity = mapNwsSeverity(rawSev);
                int score = "red".equals(severity) ? 88 : ("orange".equals(severity) ? 68 : ("yellow".equals(severity) ? 45 : 22));
                String rawId = feat.optString("id", props.optString("id", eventName + i));
                String eid = "nws-" + sha256Short(rawId);
                String headline = props.optString("headline", eventName).trim();
                String subcat = mapNwsSubcategory(eventName);
                boolean sirenEligible = "red".equals(severity) || "orange".equals(severity);
                list.add(new HazardRecord.Builder(eid, subcat, headline)
                        .domain("natural")
                        .category(subcat)
                        .summary(stripHtml(props.optString("description", headline)))
                        .lat(centroid[0])
                        .lon(centroid[1])
                        .severity(severity)
                        .severityScore(score)
                        .radiusKm(("red".equals(severity) || "orange".equals(severity)) ? 60.0 : 35.0)
                        .magnitudeOrMetric(eventName + " (" + rawSev + ")")
                        .country("United States")
                        .region("North America")
                        .sourceName("NOAA NWS")
                        .sourceType("official_hazard")
                        .sourceUrl(props.optString("@id", "https://www.weather.gov/"))
                        .publishedAt(props.optString("sent", props.optString("effective", "")))
                        .provenance("LIVE")
                        .sirenEligible(sirenEligible)
                        .build());
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static String httpGet(String urlString) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/geo+json, application/json, */*;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static double[] extractCentroid(JSONObject geom) {
        if (geom == null) {
            return null;
        }
        String type = geom.optString("type", "");
        JSONArray coords = geom.optJSONArray("coordinates");
        if (coords == null || coords.length() == 0) {
            return null;
        }
        if ("Point".equalsIgnoreCase(type) && coords.length() >= 2) {
            double lon = coords.optDouble(0, Double.NaN);
            double lat = coords.optDouble(1, Double.NaN);
            return (Double.isFinite(lat) && Double.isFinite(lon)) ? new double[]{lat, lon} : null;
        }
        if ("Polygon".equalsIgnoreCase(type)) {
            JSONArray ring = coords.optJSONArray(0);
            return averageRingCentroid(ring);
        }
        if ("MultiPolygon".equalsIgnoreCase(type)) {
            JSONArray poly = coords.optJSONArray(0);
            JSONArray ring = poly != null ? poly.optJSONArray(0) : null;
            return averageRingCentroid(ring);
        }
        return null;
    }

    private static double[] averageRingCentroid(JSONArray ring) {
        if (ring == null || ring.length() == 0) {
            return null;
        }
        double sumLat = 0.0;
        double sumLon = 0.0;
        int count = 0;
        for (int i = 0; i < ring.length(); i++) {
            JSONArray pt = ring.optJSONArray(i);
            if (pt != null && pt.length() >= 2) {
                double lon = pt.optDouble(0, Double.NaN);
                double lat = pt.optDouble(1, Double.NaN);
                if (Double.isFinite(lat) && Double.isFinite(lon)) {
                    sumLat += lat;
                    sumLon += lon;
                    count++;
                }
            }
        }
        return count > 0 ? new double[]{sumLat / count, sumLon / count} : null;
    }

    private static String mapGdacsSubcategory(String evType) {
        switch (evType) {
            case "EQ":
                return "earthquake";
            case "TC":
                return "cyclone";
            case "FL":
                return "flood";
            case "VO":
                return "volcano";
            case "DR":
                return "drought_landslide";
            case "WF":
                return "wildfire";
            case "TS":
                return "tsunami";
            default:
                return null;
        }
    }

    private static double gdacsDefaultRadius(String subcat) {
        switch (subcat) {
            case "cyclone":
                return 300.0;
            case "tsunami":
                return 250.0;
            case "drought_landslide":
                return 150.0;
            case "earthquake":
                return 120.0;
            case "flood":
                return 80.0;
            case "volcano":
                return 60.0;
            default:
                return 50.0;
        }
    }

    private static String mapEonetSubcategory(String cat, String title) {
        String lowerTitle = title != null ? title.toLowerCase(Locale.US) : "";
        if ("manmade".equals(cat)) {
            if (lowerTitle.contains("oil") || lowerTitle.contains("spill") || lowerTitle.contains("ship")) {
                return "oil_maritime";
            }
            return "industrial_chemical";
        }
        if ("severeStorms".equals(cat)) {
            if (lowerTitle.contains("cyclone") || lowerTitle.contains("typhoon") || lowerTitle.contains("hurricane")) {
                return "cyclone";
            }
            return "tornado_storm";
        }
        switch (cat) {
            case "volcanoes":
                return "volcano";
            case "floods":
                return "flood";
            case "drought":
            case "landslides":
                return "drought_landslide";
            case "snow":
            case "seaLakeIce":
                return "blizzard";
            case "tempExtremes":
                return "heatwave_cold";
            default:
                return "wildfire";
        }
    }

    private static String mapNwsSeverity(String rawSev) {
        switch (rawSev) {
            case "Extreme":
                return "red";
            case "Severe":
                return "orange";
            case "Moderate":
                return "yellow";
            default:
                return "green";
        }
    }

    private static String mapNwsSubcategory(String eventName) {
        String low = eventName.toLowerCase(Locale.US);
        if (low.contains("tsunami")) return "tsunami";
        if (low.contains("hurricane") || low.contains("tropical") || low.contains("typhoon")) return "cyclone";
        if (low.contains("flood")) return "flood";
        if (low.contains("blizzard") || low.contains("winter") || low.contains("ice storm") || low.contains("snow")) return "blizzard";
        if (low.contains("heat") || low.contains("cold") || low.contains("chill")) return "heatwave_cold";
        if (low.contains("fire") || low.contains("red flag")) return "wildfire";
        if (low.contains("volcan") || low.contains("ash")) return "volcano";
        if (low.contains("earthquake")) return "earthquake";
        return "tornado_storm";
    }

    private static String stripHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String epochMsToIso(long epochMs) {
        if (epochMs <= 0L) {
            return "";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(epochMs));
    }

    private static String sha256Short(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8 && i < hash.length; i++) {
                sb.append(String.format(Locale.US, "%02x", hash[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
