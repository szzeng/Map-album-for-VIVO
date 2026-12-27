package org.example.map002probe;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import java.util.List;
import io.github.szzeng.mapalbum.MediaIdentity;

/** Synchronous operations; the caller serializes writes on its repository worker. */
final class LocationIndexStore implements AutoCloseable {
    static final int PENDING=0, HAS_GPS=1, NO_GPS=2, INVALID_GPS=3, UNSUPPORTED=4,
            PERMISSION_REQUIRED=5, OPEN_FAILED=6, PARSE_FAILED=7, RETRYABLE=8;
    static final int VIVO_PROVIDER=1, ANDROID_EXIF=2, ANDROID_VIDEO_METADATA=3;
    private final LocationIndexDatabase helper;
    private final Context context;
    LocationIndexStore(Context context) { this.context=context.getApplicationContext();helper = new LocationIndexDatabase(this.context); }
    /** Replaces a batch atomically. Cancellation or any error rolls the entire batch back. */
    void saveBatch(List<ContentValues> rows, CancellationSignal signal) {
        saveBatch(rows,null,null,signal);
    }
    /** Batch data and its progress checkpoint commit together. */
    void saveBatch(List<ContentValues> rows, ContentValues scanState, ContentValues providerHealth,CancellationSignal signal) {
        saveBatch(rows,new long[0],0,scanState,providerHealth,signal);
    }
    void saveBatch(List<ContentValues> rows,long[] unchanged,long run,ContentValues scanState,ContentValues providerHealth,CancellationSignal signal) {
        if(unchanged==null||(unchanged.length>0&&run<=0))throw new IllegalArgumentException();
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            for (ContentValues row : rows) {
                signal.throwIfCanceled();
                String[] key={row.getAsString("volume_name"),row.getAsString("media_type"),row.getAsString("media_id")};
                if(db.update("media_location",row,"volume_name=? AND media_type=? AND media_id=?",key)==0)
                    db.insertOrThrow("media_location",null,row);
            }
            for(int from=0;from<unchanged.length;){
                signal.throwIfCanceled();boolean video=MediaIdentity.isVideo(unchanged[from]);
                int to=from+1;while(to<unchanged.length&&to-from<400&&MediaIdentity.isVideo(unchanged[to])==video)to++;
                StringBuilder where=new StringBuilder("volume_name=? AND media_type=? AND media_id IN (");
                String[] args=new String[to-from+2];args[0]=MediaStore.VOLUME_EXTERNAL_PRIMARY;args[1]=video?"2":"1";
                for(int i=from;i<to;i++){if(i>from)where.append(',');where.append('?');args[i-from+2]=Long.toString(MediaIdentity.id(unchanged[i]));}
                where.append(')');ContentValues seen=new ContentValues();seen.put("last_seen_run",run);
                if(db.update("media_location",seen,where.toString(),args)!=to-from)throw new IllegalStateException("missing unchanged media");
                from=to;
            }
            if(scanState!=null)db.replaceOrThrow("scan_state",null,scanState);
            if(providerHealth!=null && db.update("sync_state",providerHealth,"volume_name=?",new String[]{MediaStore.VOLUME_EXTERNAL_PRIMARY})!=1)
                throw new IllegalStateException("missing sync state");
            signal.throwIfCanceled();
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    Cursor find(String volume, int type, long id) {
        return helper.getReadableDatabase().query("media_location", null,
                "volume_name=? AND media_type=? AND media_id=?",
                new String[]{volume, Integer.toString(type), Long.toString(id)}, null, null, null);
    }
    Cursor findBatch(String volume,int type,long[] ids,int from,int to) {
        if(from>=to || to-from>512)throw new IllegalArgumentException();
        StringBuilder selection=new StringBuilder("volume_name=? AND media_type=? AND media_id IN (");
        String[] args=new String[to-from+2];args[0]=volume;args[1]=Integer.toString(type);
        for(int i=from;i<to;i++){
            if(i>from)selection.append(',');
            selection.append('?');args[i-from+2]=Long.toString(MediaIdentity.id(ids[i]));
        }
        selection.append(')');
        return helper.getReadableDatabase().query("media_location",null,selection.toString(),args,null,null,null);
    }
    /** Last-run locations; callers reconcile identities and permissions after restoring them. */
    Cursor validLocations(String volume, int type) {
        return helper.getReadableDatabase().query("media_location",null,
                "volume_name=? AND media_type=? AND gps_status=?",
                new String[]{volume,Integer.toString(type),Integer.toString(HAS_GPS)},null,null,"media_id ASC");
    }
    Cursor pending(String volume, int type, long now) {
        return helper.getReadableDatabase().query("media_location",null,
                "volume_name=? AND media_type=? AND (gps_status=? OR (gps_status IN (?,?,?,?) AND (retry_after_ms IS NULL OR retry_after_ms<=?)))",
                new String[]{volume,Integer.toString(type),Integer.toString(PENDING),Integer.toString(PERMISSION_REQUIRED),
                        Integer.toString(OPEN_FAILED),Integer.toString(PARSE_FAILED),Integer.toString(RETRYABLE),Long.toString(now)},
                null,null,"media_id ASC");
    }
    Cursor syncState(String volume) {
        return helper.getReadableDatabase().query("sync_state",null,"volume_name=?",new String[]{volume},null,null,null);
    }
    Cursor scanState(long scanId) {
        return helper.getReadableDatabase().query("scan_state",null,"scan_id=?",new String[]{Long.toString(scanId)},null,null,null);
    }
    /** Persist the MediaStore version before any rows from a run can be committed. */
    void beginRun(ContentValues state,CancellationSignal signal) {
        SQLiteDatabase db=helper.getWritableDatabase();
        db.beginTransaction();
        try {
            signal.throwIfCanceled();
            db.replaceOrThrow("sync_state",null,state);
            db.delete("scan_state",null,null);
            signal.throwIfCanceled();
            db.setTransactionSuccessful();
        } finally {db.endTransaction();}
    }
    /**
     * Finalize only after a complete, successful recheck of each selected type.
     * Cleanup and generation advancement are one transaction.
     */
    void completeScope(String volume, boolean imagesChecked, boolean videosChecked, long run,
            ContentValues syncState, ContentValues scanState, CancellationSignal signal) {
        if(volume==null || volume.isEmpty() || run<=0 || (!imagesChecked&&!videosChecked)
                || syncState==null || !volume.equals(syncState.getAsString("volume_name")))
            throw new IllegalArgumentException();
        SQLiteDatabase db=helper.getWritableDatabase();
        db.beginTransaction();
        try {
            signal.throwIfCanceled();
            if(imagesChecked)removeUnseen(db,volume,1,run);
            if(videosChecked)removeUnseen(db,volume,2,run);
            signal.throwIfCanceled();
            db.replaceOrThrow("sync_state",null,syncState);
            if(scanState!=null)db.replaceOrThrow("scan_state",null,scanState);
            signal.throwIfCanceled();
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    private static void removeUnseen(SQLiteDatabase db,String volume,int type,long successfulRun) {
        db.delete("media_location", "volume_name=? AND media_type=? AND last_seen_run!=?",
                new String[]{volume, Integer.toString(type), Long.toString(successfulRun)});
    }
    void removeTypes(boolean images,boolean videos) {
        SQLiteDatabase db=helper.getWritableDatabase();
        db.beginTransaction();
        try {
            if(images)db.delete("media_location","media_type=?",new String[]{"1"});
            if(videos)db.delete("media_location","media_type=?",new String[]{"2"});
            db.setTransactionSuccessful();
        } finally {db.endTransaction();}
    }
    void clear() {
        // The index is rebuildable. Removing the database also removes WAL/journal
        // files and works even when a schema migration prevents opening it.
        boolean existed=context.getDatabasePath("location-index.db").exists();
        helper.close();
        if(!context.deleteDatabase("location-index.db") && existed)
            throw new SQLiteException("Unable to clear location index");
    }
    @Override public void close() { helper.close(); }
}
