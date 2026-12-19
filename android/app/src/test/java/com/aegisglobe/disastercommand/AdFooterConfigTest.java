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
    public void emptyConfigFallsBackToSponsorBarOnlineAndOffline() {
        String emptyJson = "{"
                + "\"aads_unit_id\": \"\","
                + "\"remote_config_url\": \"https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(emptyJson, false);
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, true));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, false));
    }

    @Test
    public void validAadsUnitSelectsContextualIframeOnlineAndSponsorBarOffline() {
        String remoteJson = "{"
                + "\"aads_unit_id\": \"2463487\","
                + "\"remote_config_url\": \"https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(remoteJson, true);
        assertEquals(AdMode.AADS_IFRAME, AdFooterController.resolveAdMode(cfg, true));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, false));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, true, false));
        if (FooterAdProvider.isEnabled()) {
            assertEquals("https://ad.a-ads.com/2463487/?size=320x50", AdFooterController.buildAadsSlotUrl(cfg.aadsUnitId));
        } else {
            assertEquals("", AdFooterController.buildAadsSlotUrl(cfg.aadsUnitId));
        }
    }

    @Test
    public void malformedAadsUnitIdsAreRejected() {
        assertFalse(AdFooterController.isValidAadsUnitId(null));
        assertFalse(AdFooterController.isValidAadsUnitId(""));
        assertFalse(AdFooterController.isValidAadsUnitId("12"));
        assertFalse(AdFooterController.isValidAadsUnitId("../evil"));
        assertFalse(AdFooterController.isValidAadsUnitId("2463487?x=1"));
        assertTrue(AdFooterController.isValidAadsUnitId("2463487"));
    }

    @Test
    public void invalidRemoteConfigUrlFallsBackToDefaultHttpsUrl() {
        String badUrlJson = "{"
                + "\"aads_unit_id\": \"2463487\","
                + "\"remote_config_url\": \"http://insecure.example.com/config.json\""
                + "}";
        MonetizationConfig cfg = AdFooterController.parseConfig(badUrlJson, false);
        assertEquals(AdFooterController.DEFAULT_REMOTE_CONFIG_URL, cfg.remoteConfigUrl);
        if (FooterAdProvider.isEnabled()) {
            assertTrue(cfg.remoteConfigUrl.startsWith("https://"));
        } else {
            assertEquals("", cfg.remoteConfigUrl);
        }
    }

    @Test
    public void bundledMonetizationConfigAssetUsesPrivacyFirstAadsAndFallsBackOffline() throws Exception {
        File assetFile = new File("src/main/assets/www/monetization-config.json");
        if (!assetFile.exists()) {
            assetFile = new File("app/src/main/assets/www/monetization-config.json");
        }
        assertTrue("Expected bundled monetization-config.json asset", assetFile.exists());
        String raw = new String(Files.readAllBytes(assetFile.toPath()), StandardCharsets.UTF_8);
        MonetizationConfig cfg = AdFooterController.parseConfig(raw, false);
        assertTrue(AdFooterController.isValidAadsUnitId(cfg.aadsUnitId));
        assertTrue(cfg.remoteConfigUrl.startsWith("https://"));
        assertEquals(AdMode.AADS_IFRAME, AdFooterController.resolveAdMode(cfg, true));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(cfg, false));

        File amazonAsset = new File("src/amazon/assets/www/monetization-config.json");
        if (!amazonAsset.exists()) {
            amazonAsset = new File("app/src/amazon/assets/www/monetization-config.json");
        }
        assertTrue("Expected amazon flavor ad-free monetization-config.json", amazonAsset.exists());
        String amazonRaw = new String(Files.readAllBytes(amazonAsset.toPath()), StandardCharsets.UTF_8);
        MonetizationConfig amazonCfg = AdFooterController.parseConfig(amazonRaw, false);
        assertFalse("Amazon flavor must have empty aads_unit_id", AdFooterController.isValidAadsUnitId(amazonCfg.aadsUnitId));
        assertEquals(AdMode.SPONSOR_BAR, AdFooterController.resolveAdMode(amazonCfg, true));
    }
}
