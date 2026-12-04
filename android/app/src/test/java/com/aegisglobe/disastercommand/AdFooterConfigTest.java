package com.aegisglobe.disastercommand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.aegisglobe.disastercommand.AdFooterController.AdMode;
import com.aegisglobe.disastercommand.AdFooterController.MonetizationConfig;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

public class AdFooterConfigTest {

    @Test
    public void dayOneBundledConfigFallsBackToSponsorBarEvenWithPlayServices() {
        String dayOneJson = "{"
                + "\"admob_enabled\": false,"
                + "\"admob_banner_unit_id\": \"\","
                + "\"aads_unit_id\": \"\","
                + "\"remote_config_url\": \"https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(dayOneJson, false);
        assertFalse(cfg.admobEnabled);
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, true, true));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, false, false));
    }

    @Test
    public void fireOsWithoutPlayServicesNeverSelectsAdMob() {
        String remoteJson = "{"
                + "\"admob_enabled\": true,"
                + "\"admob_banner_unit_id\": \"ca-app-pub-7832810596709340/1234567890\","
                + "\"aads_unit_id\": \"2345678\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(remoteJson, true);
        assertEquals(AdMode.AADS_IFRAME, AdFooterController.resolveAdMode(cfg, false, true));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, false, false));
    }

    @Test
    public void remoteAdMobEnabledWithPlayServicesAndValidUnitIdSelectsAdMobBanner() {
        String remoteJson = "{"
                + "\"admob_enabled\": true,"
                + "\"admob_banner_unit_id\": \"ca-app-pub-7832810596709340/1234567890\","
                + "\"aads_unit_id\": \"2345678\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(remoteJson, true);
        assertEquals(AdMode.ADMOB_BANNER, AdFooterController.resolveAdMode(cfg, true, true));
    }

    @Test
    public void localBundledConfigCannotEnableAdMobWithoutRemoteConfirmation() {
        String localJson = "{"
                + "\"admob_enabled\": true,"
                + "\"admob_banner_unit_id\": \"ca-app-pub-7832810596709340/1234567890\","
                + "\"aads_unit_id\": \"\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(localJson, false);
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, true, true));
    }

    @Test
    public void placeholderAndMalformedUnitIdsAreRejected() {
        assertFalse(AdFooterController.isValidAdMobBannerUnitId(null));
        assertFalse(AdFooterController.isValidAdMobBannerUnitId(""));
        assertFalse(AdFooterController.isValidAdMobBannerUnitId("ca-app-pub-XXXX/YYYY"));
        assertFalse(AdFooterController.isValidAdMobBannerUnitId("ca-app-pub-0000000000000000/0000000000"));
        assertFalse(AdFooterController.isValidAdMobBannerUnitId("placeholder-id"));
        assertTrue(AdFooterController.isValidAdMobBannerUnitId("ca-app-pub-7832810596709340/1234567890"));

        assertFalse(AdFooterController.isValidAadsUnitId(""));
        assertFalse(AdFooterController.isValidAadsUnitId("../evil"));
        assertTrue(AdFooterController.isValidAadsUnitId("2345678"));
    }

    @Test
    public void bundledMonetizationConfigAssetDefaultsSafeOnDayOne() throws Exception {
        File assetFile = new File("src/main/assets/www/monetization-config.json");
        if (!assetFile.exists()) {
            assetFile = new File("app/src/main/assets/www/monetization-config.json");
        }
        assertTrue("Expected bundled monetization-config.json asset", assetFile.exists());
        String raw = new String(Files.readAllBytes(assetFile.toPath()), StandardCharsets.UTF_8);
        MonetizationConfig cfg = AdFooterController.parseConfig(raw, false);
        assertFalse(cfg.admobEnabled);
        assertTrue(AdFooterController.isValidAdMobBannerUnitId(cfg.admobBannerUnitId));
        assertTrue(AdFooterController.isValidAadsUnitId(cfg.aadsUnitId));
        assertTrue(cfg.remoteConfigUrl.startsWith("https://"));
        assertEquals(AdMode.AADS_IFRAME, AdFooterController.resolveAdMode(cfg, true, true));
        assertEquals(AdMode.AADS_IFRAME, AdFooterController.resolveAdMode(cfg, false, true));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, true, false));
    }
}
