package com.aegisglobe.disastercommand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.aegisglobe.disastercommand.ProximityEvaluator.AlertAction;
import com.aegisglobe.disastercommand.ProximityEvaluator.AlertDecision;
import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;
import com.aegisglobe.disastercommand.ProximityEvaluator.WatchlistLocation;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

public class ProximityAndAlertLogicTest {

    private static final double CAIRO_LAT = 30.0444;
    private static final double CAIRO_LON = 31.2357;
    private static final double LONDON_LAT = 51.5074;
    private static final double LONDON_LON = -0.1278;
    private static final double TOKYO_LAT = 35.6762;
    private static final double TOKYO_LON = 139.6503;

    @Test
    public void authoritativeHazardInsideGpsRadiusFiresFullScreenSiren() {
        HazardRecord quake = new HazardRecord.Builder("usgs-eq-1", "earthquake", "M 6.2 Earthquake near Cairo")
                .domain("natural")
                .lat(30.1400)
                .lon(31.3000)
                .severity("red")
                .severityScore(92)
                .radiusKm(120.0)
                .sourceName("USGS")
                .sourceType("official_hazard")
                .sirenEligible(true)
                .build();

        AlertDecision decision = ProximityEvaluator.evaluate(
                Collections.singletonList(quake),
                CAIRO_LAT,
                CAIRO_LON,
                100.0,
                Collections.<WatchlistLocation>emptyList(),
                "orange",
                false,
                Collections.<String>emptySet()
        );

        assertEquals(AlertAction.TRIGGER_FULL_SCREEN_SIREN, decision.action);
        assertTrue(decision.gpsAvailable);
        assertNotNull(decision.matchedHazard);
        assertEquals("usgs-eq-1", decision.matchedHazard.id);
        assertTrue(decision.distanceKm < 25.0);
    }

    @Test
    public void newsSourcedItemInsideGpsRadiusNeverTriggersSiren() {
        HazardRecord newsExplicitFalse = new HazardRecord.Builder("news-1", "armed_conflict", "UN treaty debate in Cairo")
                .domain("non_natural")
                .lat(30.0500)
                .lon(31.2400)
                .severity("red")
                .severityScore(85)
                .sourceName("BBC World")
                .sourceType("news_rss")
                .sirenEligible(false)
                .build();

        HazardRecord newsClaimingTrue = new HazardRecord.Builder("news-2", "nuclear_radiological", "Press conference summary")
                .domain("non_natural")
                .lat(30.0500)
                .lon(31.2400)
                .severity("red")
                .severityScore(95)
                .sourceName("Sky News")
                .sourceType("news_rss")
                .sirenEligible(true)
                .build();

        AlertDecision decision = ProximityEvaluator.evaluate(
                Arrays.asList(newsExplicitFalse, newsClaimingTrue),
                CAIRO_LAT,
                CAIRO_LON,
                100.0,
                Collections.singletonList(new WatchlistLocation("pin-cairo", "Cairo Pin", CAIRO_LAT, CAIRO_LON, 100.0)),
                "yellow",
                true,
                Collections.<String>emptySet()
        );

        assertEquals(AlertAction.NONE, decision.action);
        assertNull(decision.matchedHazard);
    }

    @Test
    public void alreadyAcknowledgedIdSuppressesRepeatSiren() {
        HazardRecord quake = new HazardRecord.Builder("usgs-repeat-42", "earthquake", "M 5.9 Quake")
                .domain("natural")
                .lat(30.1000)
                .lon(31.2500)
                .severity("orange")
                .severityScore(75)
                .sourceName("USGS")
                .sourceType("official_hazard")
                .sirenEligible(true)
                .build();

        Set<String> alertedIds = new HashSet<String>(Collections.singletonList("usgs-repeat-42"));

        AlertDecision decision = ProximityEvaluator.evaluate(
                Collections.singletonList(quake),
                CAIRO_LAT,
                CAIRO_LON,
                100.0,
                Collections.singletonList(new WatchlistLocation("pin-cairo", "Cairo Pin", CAIRO_LAT, CAIRO_LON, 100.0)),
                "orange",
                true,
                alertedIds
        );

        assertEquals(AlertAction.NONE, decision.action);
        assertNull(decision.matchedHazard);
    }

    @Test
    public void distantWatchlistMatchTriggersNotificationOrSirenOnlyWhenConfigured() {
        HazardRecord tokyoTyphoon = new HazardRecord.Builder("gdacs-tc-9", "cyclone", "Typhoon approaching Tokyo Bay")
                .domain("natural")
                .lat(35.5500)
                .lon(139.7500)
                .severity("red")
                .severityScore(90)
                .sourceName("GDACS")
                .sourceType("official_hazard")
                .sirenEligible(true)
                .build();

        List<WatchlistLocation> watchlist = Collections.singletonList(
                new WatchlistLocation("pin-tokyo", "Tokyo Office", TOKYO_LAT, TOKYO_LON, 60.0)
        );

        AlertDecision notifyOnly = ProximityEvaluator.evaluate(
                Collections.singletonList(tokyoTyphoon),
                LONDON_LAT,
                LONDON_LON,
                100.0,
                watchlist,
                "orange",
                false,
                Collections.<String>emptySet()
        );

        assertEquals(AlertAction.TRIGGER_NOTIFICATION, notifyOnly.action);
        assertNotNull(notifyOnly.matchedHazard);
        assertNotNull(notifyOnly.matchedWatchlist);
        assertEquals("pin-tokyo", notifyOnly.matchedWatchlist.id);

        AlertDecision sirenWatchlist = ProximityEvaluator.evaluate(
                Collections.singletonList(tokyoTyphoon),
                LONDON_LAT,
                LONDON_LON,
                100.0,
                watchlist,
                "orange",
                true,
                Collections.<String>emptySet()
        );

        assertEquals(AlertAction.TRIGGER_FULL_SCREEN_SIREN, sirenWatchlist.action);
        assertNotNull(sirenWatchlist.matchedWatchlist);
        assertEquals("gdacs-tc-9", sirenWatchlist.matchedHazard.id);
    }

    @Test
    public void nullOrUnavailableGpsFallsBackGracefullyWithoutCrashing() {
        HazardRecord cairoFlood = new HazardRecord.Builder("gdacs-fl-3", "flood", "Flash Flood Alert")
                .domain("natural")
                .lat(30.0800)
                .lon(31.2600)
                .severity("orange")
                .severityScore(70)
                .sourceName("GDACS")
                .sourceType("official_hazard")
                .sirenEligible(true)
                .build();

        AlertDecision noWatchlistDecision = ProximityEvaluator.evaluate(
                Collections.singletonList(cairoFlood),
                Double.NaN,
                Double.NaN,
                100.0,
                Collections.<WatchlistLocation>emptyList(),
                "orange",
                false,
                Collections.<String>emptySet()
        );

        assertEquals(AlertAction.NONE, noWatchlistDecision.action);
        assertFalse(noWatchlistDecision.gpsAvailable);
        assertNull(noWatchlistDecision.matchedHazard);

        AlertDecision watchlistFallbackDecision = ProximityEvaluator.evaluate(
                Collections.singletonList(cairoFlood),
                Double.NaN,
                Double.NaN,
                100.0,
                Collections.singletonList(new WatchlistLocation("pin-cairo", "Cairo Pin", CAIRO_LAT, CAIRO_LON, 80.0)),
                "orange",
                false,
                Collections.<String>emptySet()
        );

        assertEquals(AlertAction.TRIGGER_NOTIFICATION, watchlistFallbackDecision.action);
        assertFalse(watchlistFallbackDecision.gpsAvailable);
        assertNotNull(watchlistFallbackDecision.matchedHazard);
        assertEquals("gdacs-fl-3", watchlistFallbackDecision.matchedHazard.id);
    }

    @Test
    public void haversineKmHandlesKnownDistanceAndAntimeridian() {
        double cairoAlexKm = ProximityEvaluator.haversineKm(30.0444, 31.2357, 31.2001, 29.9187);
        assertTrue(cairoAlexKm >= 170.0 && cairoAlexKm <= 195.0);

        double datelineKm = ProximityEvaluator.haversineKm(0.0, 179.5, 0.0, -179.5);
        assertTrue(datelineKm >= 105.0 && datelineKm <= 118.0);
    }
}
