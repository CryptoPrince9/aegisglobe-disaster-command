package com.aegisglobe.disastercommand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;

public class FeedSyncPayloadTest {

    @Test
    public void parseSnapshotResultPreservesFeedsAndSyncedAt() throws Exception {
        String snapshot = "{"
                + "\"synced_at\":\"2026-12-09T12:00:00Z\","
                + "\"hazards\":[{"
                + "  \"id\":\"usgs-1\","
                + "  \"domain\":\"natural\","
                + "  \"category\":\"Earthquake\","
                + "  \"subcategory\":\"earthquake\","
                + "  \"title\":\"M 5.4 Earthquake\","
                + "  \"summary\":\"Seismic event\","
                + "  \"lat\":35.6,"
                + "  \"lon\":139.7,"
                + "  \"severity\":\"orange\","
                + "  \"severity_score\":68,"
                + "  \"radius_km\":80.0,"
                + "  \"magnitude_or_metric\":\"M 5.4\","
                + "  \"population_exposed\":145000,"
                + "  \"country\":\"Japan\","
                + "  \"region\":\"East Asia\","
                + "  \"source_name\":\"USGS\","
                + "  \"source_type\":\"official_hazard\","
                + "  \"source_url\":\"https://earthquake.usgs.gov/\","
                + "  \"glide_id\":\"\","
                + "  \"published_at\":\"2026-12-09T11:55:00Z\","
                + "  \"provenance\":\"LIVE\","
                + "  \"siren_eligible\":true"
                + "}],"
                + "\"feeds\":["
                + "  {\"feed_id\":\"usgs\",\"name\":\"USGS Earthquakes\",\"source_type\":\"official_hazard\",\"status\":\"OK\",\"event_count\":1,\"cached_count\":0,\"latency_ms\":120},"
                + "  {\"feed_id\":\"gdacs\",\"name\":\"GDACS Multi-Hazard\",\"source_type\":\"official_hazard\",\"status\":\"OK\",\"event_count\":4,\"cached_count\":0,\"latency_ms\":210}"
                + "]"
                + "}";

        FeedSyncClient.SyncResult result = FeedSyncClient.parseSnapshotResult(snapshot);
        assertNotNull(result);
        assertEquals("2026-12-09T12:00:00Z", result.syncedAt);
        assertEquals(1, result.hazards.size());
        assertEquals(145000, result.hazards.get(0).populationExposed);
        assertEquals("LIVE", result.hazards.get(0).provenance);

        JSONArray feeds = new JSONArray(result.feedsJson);
        assertEquals(2, feeds.length());
        assertEquals("usgs", feeds.getJSONObject(0).getString("feed_id"));
        assertEquals("OK", feeds.getJSONObject(0).getString("status"));
    }

    @Test
    public void buildNativePayloadJsonIncludesFeedsAndRespectsProvenanceMode() throws Exception {
        HazardRecord rec = new HazardRecord.Builder("usgs-9", "earthquake", "M 5.9 Quake")
                .domain("natural")
                .category("Earthquake")
                .lat(30.0)
                .lon(31.2)
                .severity("orange")
                .severityScore(70)
                .populationExposed(25000)
                .sourceName("USGS")
                .sourceType("official_hazard")
                .provenance("LIVE")
                .sirenEligible(true)
                .build();

        String feedsJson = "[{\"feed_id\":\"usgs\",\"name\":\"USGS\",\"source_type\":\"official_hazard\",\"status\":\"OK\",\"event_count\":1,\"cached_count\":0,\"latency_ms\":95}]";

        String livePayload = FeedSyncClient.buildNativePayloadJson(
                Collections.singletonList(rec), feedsJson, "2026-12-09T12:05:00Z", false);
        JSONObject liveRoot = new JSONObject(livePayload);
        assertEquals("2026-12-09T12:05:00Z", liveRoot.getString("synced_at"));
        assertEquals(1, liveRoot.getInt("count"));
        assertEquals("LIVE", liveRoot.getJSONArray("hazards").getJSONObject(0).getString("provenance"));
        assertEquals(25000, liveRoot.getJSONArray("hazards").getJSONObject(0).getInt("population_exposed"));
        assertEquals(1, liveRoot.getJSONArray("feeds").length());
        assertEquals("OK", liveRoot.getJSONArray("feeds").getJSONObject(0).getString("status"));

        String cachedPayload = FeedSyncClient.buildNativePayloadJson(
                Collections.singletonList(rec), feedsJson, "2026-12-09T12:05:00Z", true);
        JSONObject cachedRoot = new JSONObject(cachedPayload);
        assertEquals("CACHED", cachedRoot.getJSONArray("hazards").getJSONObject(0).getString("provenance"));
        assertEquals(1, cachedRoot.getJSONArray("feeds").length());
    }

    @Test
    public void buildDirectFeedsJsonReportsHealthyAndFailedDirectApis() throws Exception {
        String feedsJson = FeedSyncClient.buildDirectFeedsJson(12, 5, 0, 8, 110, 220, 0, 180);
        JSONArray feeds = new JSONArray(feedsJson);
        assertEquals(4, feeds.length());
        assertEquals("OK", feeds.getJSONObject(0).getString("status"));
        assertEquals(12, feeds.getJSONObject(0).getInt("event_count"));
        assertEquals("OK", feeds.getJSONObject(1).getString("status"));
        assertEquals("ERROR", feeds.getJSONObject(2).getString("status"));
        assertEquals("OK", feeds.getJSONObject(3).getString("status"));
        assertFalse(feedsJson.trim().isEmpty());
        assertTrue(feedsJson.contains("USGS"));
    }
}
