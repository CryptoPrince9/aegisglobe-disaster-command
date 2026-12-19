package com.aegisglobe.disastercommand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.aegisglobe.disastercommand.InformRiskStore.InformEntry;
import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class InformAndBriefTest {

    private static final String SAMPLE_INFORM_JSON = "{"
            + "\"release\":\"INFORM Risk Mid 2026\","
            + "\"workflow_id\":515,"
            + "\"countries\":{"
            + "  \"SOM\":{\"name\":\"Somalia\",\"num\":\"706\",\"risk\":8.5,\"hazard\":7.9,\"vulnerability\":8.9,\"coping\":8.7,\"class\":\"Very High\"},"
            + "  \"JPN\":{\"name\":\"Japan\",\"num\":\"392\",\"risk\":2.2,\"hazard\":5.2,\"vulnerability\":1.4,\"coping\":1.5,\"class\":\"Low\"},"
            + "  \"USA\":{\"name\":\"United States of America\",\"num\":\"840\",\"risk\":3.3,\"hazard\":5.6,\"vulnerability\":2.6,\"coping\":2.3,\"class\":\"Low\"}"
            + "}}";

    @Test
    public void informStoreParsesLooksUpAliasesAndComputesRiskWeightedPriority() {
        InformRiskStore store = InformRiskStore.fromJson(SAMPLE_INFORM_JSON);
        assertEquals("INFORM Risk Mid 2026", store.getReleaseName());
        assertEquals(3, store.size());

        InformEntry som = store.lookupCountry("Somalia");
        assertNotNull(som);
        assertEquals("SOM", som.iso3);
        assertEquals(8.5, som.risk, 0.01);
        assertEquals("Very High", som.riskClass);

        InformEntry usa = store.lookupCountry("United States");
        assertNotNull(usa);
        assertEquals("USA", usa.iso3);

        InformEntry multi = store.lookupCountry("Japan, Somalia");
        assertNotNull(multi);
        assertEquals("SOM", multi.iso3);

        assertNull(store.lookupCountry("Global"));
        assertNull(store.lookupCountry(""));

        double pSom = InformRiskStore.computeRiskWeightedPriority(70, som, 420000);
        double pJpn = InformRiskStore.computeRiskWeightedPriority(70, store.lookupCountry("Japan"), 0);
        assertTrue("High-INFORM exposed event must outrank low-INFORM event", pSom > pJpn);

        assertEquals("https://reliefweb.int/disasters?search=DR-2025-000172-SOM",
                InformRiskStore.ochaGlideUrl("DR-2025-000172-SOM", ""));
        assertEquals("", InformRiskStore.ochaGlideUrl("-", ""));
        assertFalse(InformRiskStore.isValidGlideId("N/A"));
        assertTrue(InformRiskStore.isValidGlideId("EQ-2026-000188-PAN"));
    }

    @Test
    public void nativeMarkdownBriefIncludesExposureClickableGlideAndInformTable() {
        InformRiskStore store = InformRiskStore.fromJson(SAMPLE_INFORM_JSON);
        HazardRecord somDrought = new HazardRecord.Builder("gdacs-DR-1016412", "drought_landslide", "Drought in Somalia")
                .domain("natural")
                .category("Drought & Landslide")
                .lat(5.15)
                .lon(46.19)
                .severity("orange")
                .severityScore(70)
                .populationExposed(420000)
                .country("Somalia")
                .region("Africa")
                .sourceName("GDACS")
                .sourceType("official_hazard")
                .sourceUrl("https://www.gdacs.org/report.aspx?eventtype=DR&eventid=1016412")
                .glideId("DR-2025-000172-SOM")
                .provenance("LIVE")
                .sirenEligible(true)
                .build();

        HazardRecord rwDrought = new HazardRecord.Builder("rw-dr-som", "drought_landslide", "Somalia: Drought - Dec 2026")
                .domain("natural")
                .category("Drought & Landslide")
                .lat(5.15)
                .lon(46.19)
                .severity("red")
                .severityScore(85)
                .populationExposed(420000)
                .country("Somalia")
                .region("Africa")
                .sourceName("ReliefWeb UN OCHA")
                .sourceType("news_rss")
                .sourceUrl("https://reliefweb.int/disaster/dr-2025-000172-som")
                .glideId("DR-2025-000172-SOM")
                .provenance("LIVE")
                .sirenEligible(false)
                .build();

        List<HazardRecord> list = Arrays.asList(rwDrought, somDrought);
        String md = InformRiskStore.buildMarkdownBrief(list, store, "2026-12-17T20:00:00Z");

        assertTrue(md.contains("# AegisGlobe Executive Situation Brief"));
        assertTrue("Shared GLIDE exposure must be deduplicated to 420,000",
                md.contains("GLIDE-Tracked Crises: 1 | Reported Exposure: 420,000"));
        assertFalse("Shared GLIDE exposure must not be double-counted to 840,000",
                md.contains("840,000"));
        assertTrue(md.contains("DR-2025-000172-SOM"));
        assertTrue(md.contains("https://reliefweb.int/disaster/dr-2025-000172-som"));
        assertTrue(md.contains("INFORM"));
        assertTrue(md.contains("8.5"));
        assertTrue(md.contains("## Humanitarian GLIDE & Exposure Cross-Reference"));
        assertEquals(28, InformRiskStore.getAllChecklistCategories().size());

        HazardRecord nonGlideEq = new HazardRecord.Builder("usgs-jp-1", "earthquake", "M 6.1 Quake")
                .domain("natural")
                .category("Earthquake")
                .lat(35.6)
                .lon(139.7)
                .severity("orange")
                .severityScore(72)
                .populationExposed(50000)
                .country("Japan")
                .sourceName("USGS")
                .provenance("LIVE")
                .sirenEligible(true)
                .build();
        InformRiskStore.BriefMetrics metrics = InformRiskStore.computeBriefMetrics(
                Arrays.asList(rwDrought, somDrought, nonGlideEq));
        assertEquals(1, metrics.uniqueGlideCount);
        assertEquals(470000L, metrics.deduplicatedExposure);
    }
}
