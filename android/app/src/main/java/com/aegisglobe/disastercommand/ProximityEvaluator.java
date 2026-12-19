package com.aegisglobe.disastercommand;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure Java proximity, Haversine, and authoritative siren-gating evaluator.
 * Kept free of Android framework dependencies so it runs directly on the JVM under JUnit.
 */
public final class ProximityEvaluator {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private static final Set<String> OFFICIAL_SIREN_SOURCES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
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
            ))
    );

    private static final Set<String> BLOCKED_SIREN_SOURCES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "news_rss",
                    "cyber_advisory",
                    "health_advisory",
                    "security_advisory",
                    "rss",
                    "news"
            ))
    );

    private ProximityEvaluator() {
    }

    public enum AlertAction {
        NONE,
        TRIGGER_NOTIFICATION,
        TRIGGER_FULL_SCREEN_SIREN
    }

    public static class WatchlistLocation {
        public final String id;
        public final String name;
        public final double lat;
        public final double lon;
        public final double radiusKm;

        public WatchlistLocation(String id, String name, double lat, double lon, double radiusKm) {
            this.id = id != null ? id.trim() : "";
            this.name = name != null ? name.trim() : "";
            this.lat = lat;
            this.lon = lon;
            this.radiusKm = (Double.isFinite(radiusKm) && radiusKm > 0.0) ? radiusKm : 100.0;
        }
    }

    public static class HazardRecord {
        public final String id;
        public final String domain;
        public final String category;
        public final String subcategory;
        public final String title;
        public final String summary;
        public final double lat;
        public final double lon;
        public final String severity;
        public final int severityScore;
        public final double radiusKm;
        public final String magnitudeOrMetric;
        public final int populationExposed;
        public final String country;
        public final String region;
        public final String sourceName;
        public final String sourceType;
        public final String sourceUrl;
        public final String glideId;
        public final String publishedAt;
        public final String provenance;
        public final boolean sirenEligible;

        private HazardRecord(Builder b) {
            this.id = b.id;
            this.domain = b.domain;
            this.category = b.category;
            this.subcategory = b.subcategory;
            this.title = b.title;
            this.summary = b.summary;
            this.lat = b.lat;
            this.lon = b.lon;
            this.severity = b.severity;
            this.severityScore = b.severityScore;
            this.radiusKm = b.radiusKm;
            this.magnitudeOrMetric = b.magnitudeOrMetric;
            this.populationExposed = b.populationExposed;
            this.country = b.country;
            this.region = b.region;
            this.sourceName = b.sourceName;
            this.sourceType = b.sourceType;
            this.sourceUrl = b.sourceUrl;
            this.glideId = b.glideId;
            this.publishedAt = b.publishedAt;
            this.provenance = b.provenance;
            this.sirenEligible = b.sirenEligible;
        }

        public static class Builder {
            private final String id;
            private final String subcategory;
            private final String title;
            private String domain = "natural";
            private String category = "";
            private String summary = "";
            private double lat = Double.NaN;
            private double lon = Double.NaN;
            private String severity = "green";
            private int severityScore = 20;
            private double radiusKm = 50.0;
            private String magnitudeOrMetric = "";
            private int populationExposed = 0;
            private String country = "";
            private String region = "";
            private String sourceName = "";
            private String sourceType = "";
            private String sourceUrl = "";
            private String glideId = "";
            private String publishedAt = "";
            private String provenance = "LIVE";
            private boolean sirenEligible = false;

            public Builder(String id, String subcategory, String title) {
                this.id = id != null ? id.trim() : "";
                this.subcategory = subcategory != null ? subcategory.trim().toLowerCase(Locale.US) : "";
                this.title = title != null ? title.trim() : "";
            }

            public Builder domain(String domain) {
                this.domain = domain != null ? domain.trim().toLowerCase(Locale.US) : "natural";
                return this;
            }

            public Builder category(String category) {
                this.category = category != null ? category.trim() : "";
                return this;
            }

            public Builder summary(String summary) {
                this.summary = summary != null ? summary.trim() : "";
                return this;
            }

            public Builder lat(double lat) {
                this.lat = lat;
                return this;
            }

            public Builder lon(double lon) {
                this.lon = lon;
                return this;
            }

            public Builder severity(String severity) {
                this.severity = severity != null ? severity.trim().toLowerCase(Locale.US) : "green";
                return this;
            }

            public Builder severityScore(int severityScore) {
                this.severityScore = severityScore;
                return this;
            }

            public Builder radiusKm(double radiusKm) {
                this.radiusKm = (Double.isFinite(radiusKm) && radiusKm > 0.0) ? radiusKm : 50.0;
                return this;
            }

            public Builder magnitudeOrMetric(String magnitudeOrMetric) {
                this.magnitudeOrMetric = magnitudeOrMetric != null ? magnitudeOrMetric.trim() : "";
                return this;
            }

            public Builder populationExposed(int populationExposed) {
                this.populationExposed = Math.max(0, populationExposed);
                return this;
            }

            public Builder country(String country) {
                this.country = country != null ? country.trim() : "";
                return this;
            }

            public Builder region(String region) {
                this.region = region != null ? region.trim() : "";
                return this;
            }

            public Builder sourceName(String sourceName) {
                this.sourceName = sourceName != null ? sourceName.trim() : "";
                return this;
            }

            public Builder sourceType(String sourceType) {
                this.sourceType = sourceType != null ? sourceType.trim().toLowerCase(Locale.US) : "";
                return this;
            }

            public Builder sourceUrl(String sourceUrl) {
                this.sourceUrl = sourceUrl != null ? sourceUrl.trim() : "";
                return this;
            }

            public Builder glideId(String glideId) {
                this.glideId = glideId != null ? glideId.trim() : "";
                return this;
            }

            public Builder publishedAt(String publishedAt) {
                this.publishedAt = publishedAt != null ? publishedAt.trim() : "";
                return this;
            }

            public Builder provenance(String provenance) {
                this.provenance = provenance != null ? provenance.trim().toUpperCase(Locale.US) : "LIVE";
                return this;
            }

            public Builder sirenEligible(boolean sirenEligible) {
                this.sirenEligible = sirenEligible;
                return this;
            }

            public HazardRecord build() {
                return new HazardRecord(this);
            }
        }
    }

    public static class AlertDecision {
        public final AlertAction action;
        public final boolean gpsAvailable;
        public final HazardRecord matchedHazard;
        public final WatchlistLocation matchedWatchlist;
        public final double distanceKm;

        public AlertDecision(
                AlertAction action,
                boolean gpsAvailable,
                HazardRecord matchedHazard,
                WatchlistLocation matchedWatchlist,
                double distanceKm
        ) {
            this.action = action;
            this.gpsAvailable = gpsAvailable;
            this.matchedHazard = matchedHazard;
            this.matchedWatchlist = matchedWatchlist;
            this.distanceKm = distanceKm;
        }
    }

    /**
     * Strictly blocks news/cyber feeds from triggering sirens even if an upstream payload sets siren_eligible=true.
     */
    public static boolean isAuthoritativeSirenAllowed(String sourceType, boolean sirenEligibleFlag) {
        if (!sirenEligibleFlag || sourceType == null) {
            return false;
        }
        String norm = sourceType.trim().toLowerCase(Locale.US);
        if (norm.isEmpty() || BLOCKED_SIREN_SOURCES.contains(norm)) {
            return false;
        }
        return OFFICIAL_SIREN_SOURCES.contains(norm);
    }

    /**
     * Antimeridian-safe Haversine great-circle distance in kilometers.
     * Returns Double.NaN if any coordinate is non-finite.
     */
    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        if (!Double.isFinite(lat1) || !Double.isFinite(lon1)
                || !Double.isFinite(lat2) || !Double.isFinite(lon2)) {
            return Double.NaN;
        }
        double dLatRad = Math.toRadians(lat2 - lat1);
        double dLonDeg = lon2 - lon1;
        while (dLonDeg > 180.0) {
            dLonDeg -= 360.0;
        }
        while (dLonDeg < -180.0) {
            dLonDeg += 360.0;
        }
        double dLonRad = Math.toRadians(dLonDeg);
        double lat1Rad = Math.toRadians(lat1);
        double lat2Rad = Math.toRadians(lat2);

        double sinDLat = Math.sin(dLatRad / 2.0);
        double sinDLon = Math.sin(dLonRad / 2.0);
        double a = sinDLat * sinDLat + Math.cos(lat1Rad) * Math.cos(lat2Rad) * sinDLon * sinDLon;
        a = Math.max(0.0, Math.min(1.0, a));
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        return EARTH_RADIUS_KM * c;
    }

    public static int severityRank(String severity) {
        if (severity == null) {
            return 0;
        }
        switch (severity.trim().toLowerCase(Locale.US)) {
            case "red":
                return 4;
            case "orange":
                return 3;
            case "yellow":
                return 2;
            case "green":
                return 1;
            default:
                return 0;
        }
    }

    private static boolean meetsSeverity(String severity, String minSeverity) {
        int threshold = severityRank(minSeverity);
        if (threshold == 0) {
            threshold = 3; // Default to orange if caller passes unknown threshold
        }
        return severityRank(severity) >= threshold;
    }

    private static boolean isBetterMatch(HazardRecord candidate, double candidateDist,
                                         HazardRecord currentBest, double currentDist) {
        if (currentBest == null) {
            return true;
        }
        int candRank = severityRank(candidate.severity);
        int bestRank = severityRank(currentBest.severity);
        if (candRank != bestRank) {
            return candRank > bestRank;
        }
        if (candidate.severityScore != currentBest.severityScore) {
            return candidate.severityScore > currentBest.severityScore;
        }
        return candidateDist < currentDist;
    }

    /**
     * Evaluates live GPS proximity first (always triggering full-screen siren for authoritative hazards),
     * then falls back to configured Watchlist locations (even if GPS is unavailable).
     */
    public static AlertDecision evaluate(
            List<HazardRecord> hazards,
            double gpsLat,
            double gpsLon,
            double gpsRadiusKm,
            List<WatchlistLocation> watchlist,
            String minSeverity,
            boolean sirenForWatchlist,
            Set<String> alertedIds
    ) {
        boolean gpsAvailable = Double.isFinite(gpsLat) && Double.isFinite(gpsLon)
                && gpsLat >= -90.0 && gpsLat <= 90.0
                && gpsLon >= -180.0 && gpsLon <= 180.0;
        double effectiveGpsRadius = (Double.isFinite(gpsRadiusKm) && gpsRadiusKm > 0.0) ? gpsRadiusKm : 100.0;

        if (hazards == null || hazards.isEmpty()) {
            return new AlertDecision(AlertAction.NONE, gpsAvailable, null, null, Double.NaN);
        }

        HazardRecord bestGpsHazard = null;
        double bestGpsDist = Double.POSITIVE_INFINITY;

        HazardRecord bestWatchHazard = null;
        WatchlistLocation bestWatchPin = null;
        double bestWatchDist = Double.POSITIVE_INFINITY;

        for (HazardRecord hazard : hazards) {
            if (hazard == null || hazard.id == null || hazard.id.isEmpty()) {
                continue;
            }
            if (alertedIds != null && alertedIds.contains(hazard.id)) {
                continue;
            }
            if (!isAuthoritativeSirenAllowed(hazard.sourceType, hazard.sirenEligible)) {
                continue;
            }
            if (!meetsSeverity(hazard.severity, minSeverity)) {
                continue;
            }
            if (!Double.isFinite(hazard.lat) || !Double.isFinite(hazard.lon)) {
                continue;
            }

            if (gpsAvailable) {
                double distKm = haversineKm(gpsLat, gpsLon, hazard.lat, hazard.lon);
                if (Double.isFinite(distKm) && distKm <= effectiveGpsRadius) {
                    if (isBetterMatch(hazard, distKm, bestGpsHazard, bestGpsDist)) {
                        bestGpsHazard = hazard;
                        bestGpsDist = distKm;
                    }
                }
            }

            if (watchlist != null && !watchlist.isEmpty()) {
                for (WatchlistLocation pin : watchlist) {
                    if (pin == null || !Double.isFinite(pin.lat) || !Double.isFinite(pin.lon)) {
                        continue;
                    }
                    double pinDist = haversineKm(pin.lat, pin.lon, hazard.lat, hazard.lon);
                    if (Double.isFinite(pinDist) && pinDist <= pin.radiusKm) {
                        if (isBetterMatch(hazard, pinDist, bestWatchHazard, bestWatchDist)) {
                            bestWatchHazard = hazard;
                            bestWatchPin = pin;
                            bestWatchDist = pinDist;
                        }
                    }
                }
            }
        }

        if (bestGpsHazard != null) {
            return new AlertDecision(
                    AlertAction.TRIGGER_FULL_SCREEN_SIREN,
                    gpsAvailable,
                    bestGpsHazard,
                    null,
                    bestGpsDist
            );
        }

        if (bestWatchHazard != null) {
            AlertAction action = sirenForWatchlist
                    ? AlertAction.TRIGGER_FULL_SCREEN_SIREN
                    : AlertAction.TRIGGER_NOTIFICATION;
            return new AlertDecision(
                    action,
                    gpsAvailable,
                    bestWatchHazard,
                    bestWatchPin,
                    bestWatchDist
            );
        }

        return new AlertDecision(AlertAction.NONE, gpsAvailable, null, null, Double.NaN);
    }
}
