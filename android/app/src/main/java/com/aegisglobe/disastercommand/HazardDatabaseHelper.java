package com.aegisglobe.disastercommand;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;
import com.aegisglobe.disastercommand.ProximityEvaluator.WatchlistLocation;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Local SQLite persistence for offline hazard cache, watchlist pins, acknowledged sirens, and guard config.
 */
public class HazardDatabaseHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "aegisglobe_command.db";
    private static final int DB_VERSION = 3;

    private static final String TABLE_HAZARDS = "hazards_cache";
    private static final String TABLE_WATCHLIST = "watchlist_locations";
    private static final String TABLE_ALERTED = "alerted_events";
    private static final String TABLE_SETTINGS = "guard_settings";

    private static volatile HazardDatabaseHelper sInstance;

    public static class GuardSettings {
        public final boolean armed;
        public final double radiusKm;
        public final String minSeverity;
        public final boolean dndOverride;
        public final boolean sirenForWatchlist;
        public final String lastSyncedAt;
        public final String feedsJson;

        public GuardSettings(
                boolean armed,
                double radiusKm,
                String minSeverity,
                boolean dndOverride,
                boolean sirenForWatchlist,
                String lastSyncedAt
        ) {
            this(armed, radiusKm, minSeverity, dndOverride, sirenForWatchlist, lastSyncedAt, "[]");
        }

        public GuardSettings(
                boolean armed,
                double radiusKm,
                String minSeverity,
                boolean dndOverride,
                boolean sirenForWatchlist,
                String lastSyncedAt,
                String feedsJson
        ) {
            this.armed = armed;
            this.radiusKm = (Double.isFinite(radiusKm) && radiusKm > 0.0) ? radiusKm : 100.0;
            this.minSeverity = (minSeverity != null && !minSeverity.trim().isEmpty())
                    ? minSeverity.trim().toLowerCase(Locale.US)
                    : "orange";
            this.dndOverride = dndOverride;
            this.sirenForWatchlist = sirenForWatchlist;
            this.lastSyncedAt = lastSyncedAt != null ? lastSyncedAt : "";
            this.feedsJson = (feedsJson != null && !feedsJson.trim().isEmpty()) ? feedsJson.trim() : "[]";
        }
    }

    public static HazardDatabaseHelper getInstance(Context context) {
        if (sInstance == null) {
            synchronized (HazardDatabaseHelper.class) {
                if (sInstance == null) {
                    sInstance = new HazardDatabaseHelper(context.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    public HazardDatabaseHelper(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_HAZARDS + " ("
                + "id TEXT PRIMARY KEY,"
                + "domain TEXT,"
                + "category TEXT,"
                + "subcategory TEXT,"
                + "title TEXT,"
                + "summary TEXT,"
                + "lat REAL,"
                + "lon REAL,"
                + "severity TEXT,"
                + "severity_score INTEGER,"
                + "radius_km REAL,"
                + "magnitude_or_metric TEXT,"
                + "population_exposed INTEGER DEFAULT 0,"
                + "country TEXT,"
                + "region TEXT,"
                + "source_name TEXT,"
                + "source_type TEXT,"
                + "source_url TEXT,"
                + "glide_id TEXT,"
                + "published_at TEXT,"
                + "provenance TEXT,"
                + "siren_eligible INTEGER,"
                + "updated_epoch INTEGER"
                + ")");

        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_WATCHLIST + " ("
                + "id TEXT PRIMARY KEY,"
                + "name TEXT,"
                + "lat REAL,"
                + "lon REAL,"
                + "radius_km REAL"
                + ")");

        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_ALERTED + " ("
                + "event_id TEXT PRIMARY KEY,"
                + "acknowledged_at INTEGER"
                + ")");

        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_SETTINGS + " ("
                + "id INTEGER PRIMARY KEY CHECK (id = 1),"
                + "armed INTEGER DEFAULT 0,"
                + "radius_km REAL DEFAULT 100.0,"
                + "min_severity TEXT DEFAULT 'orange',"
                + "dnd_override INTEGER DEFAULT 0,"
                + "siren_for_watchlist INTEGER DEFAULT 0,"
                + "last_synced_at TEXT DEFAULT '',"
                + "feeds_json TEXT DEFAULT '[]'"
                + ")");

        db.execSQL("INSERT OR IGNORE INTO " + TABLE_SETTINGS
                + " (id, armed, radius_km, min_severity, dnd_override, siren_for_watchlist, last_synced_at, feeds_json) "
                + "VALUES (1, 0, 100.0, 'orange', 0, 0, '', '[]')");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_SETTINGS + " ADD COLUMN feeds_json TEXT DEFAULT '[]'");
            } catch (Exception ignored) {
            }
        }
        if (oldVersion < 3) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_HAZARDS + " ADD COLUMN population_exposed INTEGER DEFAULT 0");
            } catch (Exception ignored) {
            }
        }
    }

    public synchronized void upsertHazards(List<HazardRecord> hazards) {
        upsertHazards(hazards, nowIsoUtc(), null);
    }

    public synchronized void upsertHazards(List<HazardRecord> hazards, String syncedAt) {
        upsertHazards(hazards, syncedAt, null);
    }

    public synchronized void upsertHazards(List<HazardRecord> hazards, String syncedAt, String feedsJson) {
        if (hazards == null) {
            return;
        }
        SQLiteDatabase db = getWritableDatabase();
        long nowEpoch = System.currentTimeMillis();
        db.beginTransaction();
        try {
            if (!hazards.isEmpty()) {
                db.delete(TABLE_HAZARDS, null, null);
                for (HazardRecord h : hazards) {
                    if (h == null || h.id == null || h.id.isEmpty()) {
                        continue;
                    }
                    ContentValues cv = new ContentValues();
                    cv.put("id", h.id);
                    cv.put("domain", h.domain);
                    cv.put("category", h.category);
                    cv.put("subcategory", h.subcategory);
                    cv.put("title", h.title);
                    cv.put("summary", h.summary);
                    cv.put("lat", Double.isFinite(h.lat) ? h.lat : 0.0);
                    cv.put("lon", Double.isFinite(h.lon) ? h.lon : 0.0);
                    cv.put("severity", h.severity);
                    cv.put("severity_score", h.severityScore);
                    cv.put("radius_km", h.radiusKm);
                    cv.put("magnitude_or_metric", h.magnitudeOrMetric);
                    cv.put("population_exposed", Math.max(0, h.populationExposed));
                    cv.put("country", h.country);
                    cv.put("region", h.region);
                    cv.put("source_name", h.sourceName);
                    cv.put("source_type", h.sourceType);
                    cv.put("source_url", h.sourceUrl);
                    cv.put("glide_id", h.glideId);
                    cv.put("published_at", h.publishedAt);
                    cv.put("provenance", h.provenance);
                    cv.put("siren_eligible", h.sirenEligible ? 1 : 0);
                    cv.put("updated_epoch", nowEpoch);
                    db.insertWithOnConflict(TABLE_HAZARDS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            ContentValues settingsCv = new ContentValues();
            settingsCv.put("last_synced_at", (syncedAt != null && !syncedAt.trim().isEmpty()) ? syncedAt.trim() : nowIsoUtc());
            if (feedsJson != null && !feedsJson.trim().isEmpty()) {
                settingsCv.put("feeds_json", feedsJson.trim());
            }
            db.update(TABLE_SETTINGS, settingsCv, "id = 1", null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void saveRawSnapshot(String snapshotJson) {
        if (snapshotJson == null || snapshotJson.trim().isEmpty()) {
            return;
        }
        FeedSyncClient.SyncResult parsed = FeedSyncClient.parseSnapshotResult(snapshotJson);
        if (!parsed.hazards.isEmpty()) {
            upsertHazards(parsed.hazards, parsed.syncedAt, parsed.feedsJson);
        }
    }

    public synchronized List<HazardRecord> getAllHazards() {
        List<HazardRecord> results = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT id, domain, category, subcategory, title, summary, lat, lon, "
                    + "severity, severity_score, radius_km, magnitude_or_metric, country, region, "
                    + "source_name, source_type, source_url, glide_id, published_at, provenance, siren_eligible, "
                    + "population_exposed "
                    + "FROM " + TABLE_HAZARDS + " ORDER BY severity_score DESC", null);
            while (c.moveToNext()) {
                results.add(new HazardRecord.Builder(c.getString(0), c.getString(3), c.getString(4))
                        .domain(c.getString(1))
                        .category(c.getString(2))
                        .summary(c.getString(5))
                        .lat(c.getDouble(6))
                        .lon(c.getDouble(7))
                        .severity(c.getString(8))
                        .severityScore(c.getInt(9))
                        .radiusKm(c.getDouble(10))
                        .magnitudeOrMetric(c.getString(11))
                        .populationExposed(c.getInt(21))
                        .country(c.getString(12))
                        .region(c.getString(13))
                        .sourceName(c.getString(14))
                        .sourceType(c.getString(15))
                        .sourceUrl(c.getString(16))
                        .glideId(c.getString(17))
                        .publishedAt(c.getString(18))
                        .provenance(c.getString(19))
                        .sirenEligible(c.getInt(20) == 1)
                        .build());
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return results;
    }

    public synchronized String getAllHazardsJson() {
        return getAllHazardsJson(false);
    }

    public synchronized String getAllHazardsJson(boolean markCached) {
        List<HazardRecord> hazards = getAllHazards();
        GuardSettings settings = getGuardSettings();
        return FeedSyncClient.buildNativePayloadJson(hazards, settings.feedsJson, settings.lastSyncedAt, markCached);
    }

    public synchronized void saveWatchlistJson(String watchlistJson) {
        if (watchlistJson == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray(watchlistJson);
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                db.delete(TABLE_WATCHLIST, null, null);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    String id = item.optString("id", "").trim();
                    if (id.isEmpty()) {
                        id = "pin-" + i;
                    }
                    double lat = item.optDouble("lat", Double.NaN);
                    double lon = item.optDouble("lon", Double.NaN);
                    if (!Double.isFinite(lat) || !Double.isFinite(lon)) {
                        continue;
                    }
                    double radiusKm = item.has("radiusKm")
                            ? item.optDouble("radiusKm", 100.0)
                            : item.optDouble("radius_km", 100.0);
                    ContentValues cv = new ContentValues();
                    cv.put("id", id);
                    cv.put("name", item.optString("name", "Watchlist Pin"));
                    cv.put("lat", lat);
                    cv.put("lon", lon);
                    cv.put("radius_km", Double.isFinite(radiusKm) && radiusKm > 0.0 ? radiusKm : 100.0);
                    db.insertWithOnConflict(TABLE_WATCHLIST, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } catch (Exception ignored) {
            // Preserve existing watchlist if malformed JSON is passed
        }
    }

    public synchronized List<WatchlistLocation> getWatchlist() {
        List<WatchlistLocation> pins = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT id, name, lat, lon, radius_km FROM " + TABLE_WATCHLIST, null);
            while (c.moveToNext()) {
                pins.add(new WatchlistLocation(
                        c.getString(0),
                        c.getString(1),
                        c.getDouble(2),
                        c.getDouble(3),
                        c.getDouble(4)
                ));
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return pins;
    }

    public synchronized String getWatchlistJson() {
        List<WatchlistLocation> pins = getWatchlist();
        JSONArray arr = new JSONArray();
        try {
            for (WatchlistLocation pin : pins) {
                JSONObject obj = new JSONObject();
                obj.put("id", pin.id);
                obj.put("name", pin.name);
                obj.put("lat", pin.lat);
                obj.put("lon", pin.lon);
                obj.put("radiusKm", pin.radiusKm);
                arr.put(obj);
            }
        } catch (Exception ignored) {
            return "[]";
        }
        return arr.toString();
    }

    public synchronized void markAlerted(String eventId) {
        if (eventId == null || eventId.trim().isEmpty()) {
            return;
        }
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("event_id", eventId.trim());
        cv.put("acknowledged_at", System.currentTimeMillis());
        db.insertWithOnConflict(TABLE_ALERTED, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized Set<String> getAlertedIds() {
        Set<String> ids = new HashSet<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT event_id FROM " + TABLE_ALERTED, null);
            while (c.moveToNext()) {
                String id = c.getString(0);
                if (id != null && !id.isEmpty()) {
                    ids.add(id);
                }
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return ids;
    }

    public synchronized void saveGuardSettings(
            boolean armed,
            double radiusKm,
            String minSeverity,
            boolean dndOverride,
            boolean sirenForWatchlist
    ) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("armed", armed ? 1 : 0);
        cv.put("radius_km", (Double.isFinite(radiusKm) && radiusKm > 0.0) ? radiusKm : 100.0);
        cv.put("min_severity", (minSeverity != null && !minSeverity.trim().isEmpty())
                ? minSeverity.trim().toLowerCase(Locale.US)
                : "orange");
        cv.put("dnd_override", dndOverride ? 1 : 0);
        cv.put("siren_for_watchlist", sirenForWatchlist ? 1 : 0);
        int updated = db.update(TABLE_SETTINGS, cv, "id = 1", null);
        if (updated == 0) {
            ContentValues initCv = new ContentValues(cv);
            initCv.put("id", 1);
            initCv.put("last_synced_at", "");
            initCv.put("feeds_json", "[]");
            db.insertWithOnConflict(TABLE_SETTINGS, null, initCv, SQLiteDatabase.CONFLICT_IGNORE);
        }
    }

    public synchronized GuardSettings getGuardSettings() {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT armed, radius_km, min_severity, dnd_override, siren_for_watchlist, last_synced_at, feeds_json "
                    + "FROM " + TABLE_SETTINGS + " WHERE id = 1", null);
            if (c.moveToFirst()) {
                return new GuardSettings(
                        c.getInt(0) == 1,
                        c.getDouble(1),
                        c.getString(2),
                        c.getInt(3) == 1,
                        c.getInt(4) == 1,
                        c.getString(5),
                        c.getString(6)
                );
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return new GuardSettings(false, 100.0, "orange", false, false, "", "[]");
    }

    @Override
    public synchronized void close() {
        try {
            super.close();
        } catch (Exception ignored) {
        }
    }

    private static String nowIsoUtc() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date());
    }
}
