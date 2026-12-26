package org.example.map002probe;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteException;

/** Private on-device index. No media paths or raw metadata are stored. */
final class LocationIndexDatabase extends SQLiteOpenHelper {
    static final int VERSION = 2;
    LocationIndexDatabase(Context context) {
        super(context.getApplicationContext(), "location-index.db", null, VERSION);
        setWriteAheadLoggingEnabled(true);
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE media_location (volume_name TEXT NOT NULL, media_type INTEGER NOT NULL CHECK(media_type IN (1,2)), media_id INTEGER NOT NULL, generation_added INTEGER, generation_modified INTEGER, size_bytes INTEGER, date_modified INTEGER, mime_type TEXT, date_taken_ms INTEGER, gps_status INTEGER NOT NULL, gps_source INTEGER, latitude REAL, longitude REAL, coordinate_crs INTEGER, parser_version INTEGER NOT NULL, attempt_count INTEGER NOT NULL DEFAULT 0, retry_after_ms INTEGER, last_seen_run INTEGER NOT NULL, PRIMARY KEY(volume_name,media_type,media_id), CHECK((gps_status=1 AND latitude IS NOT NULL AND longitude IS NOT NULL AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND (latitude != 0 OR longitude != 0)) OR (gps_status!=1 AND latitude IS NULL AND longitude IS NULL)))");
        db.execSQL("CREATE INDEX media_location_pending ON media_location(gps_status,retry_after_ms)");
        db.execSQL("CREATE TABLE sync_state (volume_name TEXT PRIMARY KEY, media_store_version TEXT, generation INTEGER, photo_generation INTEGER, video_generation INTEGER, last_success_ms INTEGER, task_status INTEGER, scope_run INTEGER, photo_provider_state INTEGER, video_provider_state INTEGER, photo_retry_ms INTEGER, video_retry_ms INTEGER)");
        db.execSQL("CREATE TABLE scan_state (scan_id INTEGER PRIMARY KEY, image_count INTEGER NOT NULL DEFAULT 0, video_count INTEGER NOT NULL DEFAULT 0, completed_count INTEGER NOT NULL DEFAULT 0, gps_count INTEGER NOT NULL DEFAULT 0, no_gps_count INTEGER NOT NULL DEFAULT 0, failure_count INTEGER NOT NULL DEFAULT 0, checkpoint TEXT, updated_ms INTEGER NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if(oldVersion==1 && newVersion==2) {
            db.execSQL("ALTER TABLE sync_state ADD COLUMN photo_generation INTEGER");
            db.execSQL("ALTER TABLE sync_state ADD COLUMN video_generation INTEGER");
            // Version 1 advanced this checkpoint only when both types completed.
            db.execSQL("UPDATE sync_state SET photo_generation=generation, video_generation=generation");
            return;
        }
        throw new SQLiteException("Unsupported location index migration " + oldVersion + " -> " + newVersion);
    }
}
