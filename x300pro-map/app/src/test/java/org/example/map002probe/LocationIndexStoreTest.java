package org.example.map002probe;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import java.util.Arrays;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29)
public class LocationIndexStoreTest {
    private Context context;
    private LocationIndexStore store;
    @Before public void setup() {
        context=RuntimeEnvironment.getApplication();
        context.deleteDatabase("location-index.db");
        store=new LocationIndexStore(context);
    }
    @After public void cleanup(){store.close();context.deleteDatabase("location-index.db");}
    private static ContentValues row(int type,long id,long run,double latitude) {
        ContentValues v=new ContentValues();
        v.put("volume_name","external_primary");v.put("media_type",type);v.put("media_id",id);
        v.put("gps_status",LocationIndexStore.HAS_GPS);v.put("gps_source",LocationIndexStore.VIVO_PROVIDER);
        v.put("latitude",latitude);v.put("longitude",100d);v.put("parser_version",1);v.put("last_seen_run",run);
        return v;
    }
    private int count(int type,long id) {
        try(Cursor c=store.find("external_primary",type,id)){return c.getCount();}
    }
    @Test public void identityUpsertAndPersistence() {
        CancellationSignal signal=new CancellationSignal();
        store.saveBatch(Arrays.asList(row(1,42,1,20),row(2,42,1,30)),signal);
        store.saveBatch(Arrays.asList(row(1,42,2,40)),signal);
        store.close();store=new LocationIndexStore(context);
        assertEquals(1,count(1,42));assertEquals(1,count(2,42));
        try(Cursor c=store.find("external_primary",1,42)){assertTrue(c.moveToFirst());assertEquals(40,c.getDouble(c.getColumnIndexOrThrow("latitude")),0);}
        store.clear();assertEquals(0,count(1,42));assertEquals(0,count(2,42));
    }
    @Test public void failedBatchRollsBackAndScopeCleanupIsPerType() {
        CancellationSignal signal=new CancellationSignal();
        store.saveBatch(Arrays.asList(row(1,1,1,20),row(1,2,2,30),row(2,1,1,40)),signal);
        try {store.saveBatch(Arrays.asList(row(1,3,2,20),row(1,4,2,91)),signal);fail();}
        catch(SQLiteException expected) { }
        assertEquals(0,count(1,3));
        ContentValues state=new ContentValues();state.put("volume_name","external_primary");state.put("generation",4);
        store.completeScope("external_primary",true,false,2,state,null,signal);
        assertEquals(0,count(1,1));assertEquals(1,count(1,2));assertEquals(1,count(2,1));
        try(Cursor c=store.syncState("external_primary")){assertTrue(c.moveToFirst());assertEquals(4,c.getLong(c.getColumnIndexOrThrow("generation")));}
    }
    @Test public void cancellationDoesNotCommitBatchOrCheckpoint() {
        CancellationSignal signal=new CancellationSignal();signal.cancel();
        ContentValues state=new ContentValues();state.put("volume_name","external_primary");
        try {store.beginRun(state,signal);fail();}catch(android.os.OperationCanceledException expected){}
        try(Cursor c=store.syncState("external_primary")){assertEquals(0,c.getCount());}
        try {store.saveBatch(Arrays.asList(row(1,5,1,20)),signal);fail();}catch(android.os.OperationCanceledException expected){}
        assertEquals(0,count(1,5));
    }
    @Test public void unchangedBatchIsAtomicAndKeepsPhotoVideoIdentitiesSeparate(){
        CancellationSignal signal=new CancellationSignal();
        store.saveBatch(Arrays.asList(row(1,1,1,20),row(2,1,1,30)),signal);
        long photo=io.github.szzeng.mapalbum.MediaIdentity.photo(1),video=io.github.szzeng.mapalbum.MediaIdentity.video(1);
        try{store.saveBatch(Arrays.asList(row(1,3,2,40)),new long[]{photo,io.github.szzeng.mapalbum.MediaIdentity.photo(99),video},2,null,null,signal);fail();}
        catch(IllegalStateException expected){}
        assertEquals(0,count(1,3));
        try(Cursor c=store.find("external_primary",1,1)){assertTrue(c.moveToFirst());assertEquals(1,c.getLong(c.getColumnIndexOrThrow("last_seen_run")));}
        store.saveBatch(java.util.Collections.emptyList(),new long[]{photo,video},2,null,null,signal);
        for(int type:new int[]{1,2})try(Cursor c=store.find("external_primary",type,1)){
            assertTrue(c.moveToFirst());assertEquals(2,c.getLong(c.getColumnIndexOrThrow("last_seen_run")));
            assertEquals(type==1?20:30,c.getDouble(c.getColumnIndexOrThrow("latitude")),0);
        }
    }
    @Test public void clearRecoversFromUnsupportedDatabaseVersion() {
        store.close();
        SQLiteDatabase raw=context.openOrCreateDatabase("location-index.db",0,null);
        raw.setVersion(LocationIndexDatabase.VERSION+1);raw.close();
        store=new LocationIndexStore(context);
        store.clear();
        store.saveBatch(Arrays.asList(row(1,99,1,20)),new CancellationSignal());
        assertEquals(1,count(1,99));
    }
    @Test public void migrationPreservesRowsAndSeparatesTypeCheckpoints() {
        store.close();context.deleteDatabase("location-index.db");
        SQLiteDatabase old=context.openOrCreateDatabase("location-index.db",0,null);
        old.execSQL("CREATE TABLE sync_state (volume_name TEXT PRIMARY KEY,generation INTEGER)");
        old.execSQL("INSERT INTO sync_state(volume_name,generation) VALUES('external_primary',42)");
        old.setVersion(1);old.close();
        store=new LocationIndexStore(context);
        try(Cursor c=store.syncState("external_primary")){
            assertTrue(c.moveToFirst());
            assertEquals(42,c.getLong(c.getColumnIndexOrThrow("photo_generation")));
            assertEquals(42,c.getLong(c.getColumnIndexOrThrow("video_generation")));
        }
    }
}
