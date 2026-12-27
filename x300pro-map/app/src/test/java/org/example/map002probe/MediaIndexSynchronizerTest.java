package org.example.map002probe;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import androidx.exifinterface.media.ExifInterface;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.Ignore;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.util.ReflectionHelpers;
import io.github.szzeng.mapalbum.MediaIdentity;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29,shadows=MediaIndexSynchronizerTest.MediaStoreShadow.class)
public class MediaIndexSynchronizerTest {
    @Implements(MediaStore.class)
    public static class MediaStoreShadow {
        static String version="v1";
        static long generation=5;
        @Implementation protected static String getVersion(Context context){return version;}
        @Implementation protected static Set<String> getExternalVolumeNames(Context context){return Collections.singleton(MediaStore.VOLUME_EXTERNAL_PRIMARY);}
        @Implementation protected static long getGeneration(Context context,String volume){return generation;}
    }
    public static class FakeMedia extends ContentProvider {
        long photoModified=10,photoGeneration=1;boolean failQueries;File photoFile;int returnedMetadataRows,visibleCount=1,metadataQueries,enumerationQueries;
        volatile boolean holdEnumeration;
        final CountDownLatch enumerationEntered=new CountDownLatch(1),enumerationRelease=new CountDownLatch(1);
        @Override public boolean onCreate(){return true;}
        @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
            if(failQueries)throw new IllegalStateException("media query failed");
            if(args==null){enumerationQueries++;if(holdEnumeration){enumerationEntered.countDown();try{if(!enumerationRelease.await(5,TimeUnit.SECONDS))throw new IllegalStateException();}catch(InterruptedException e){throw new IllegalStateException(e);}}}
            MatrixCursor c=new MatrixCursor(projection);
            if(projection.length>=5 && !java.util.Arrays.asList(projection).contains("_data"))metadataQueries++;
            boolean video=uri.toString().contains("/video/");
            if(args==null){args=new String[visibleCount];for(int i=0;i<visibleCount;i++)args[i]=Long.toString(visibleCount==1?7:i+1);}
            boolean incremental=selection!=null && selection.contains("generation_added>?");
            int count=args.length-(incremental?2:0);
            long watermark=incremental?Long.parseLong(args[count]):0;
            for(int entry=0;entry<count;entry++) {
                long id=Long.parseLong(args[entry]);
                if(incremental && (video?1:photoGeneration)<=watermark)continue;
                Object[] row=new Object[projection.length];
                for(int i=0;i<projection.length;i++) {
                    switch(projection[i]) {
                        case "_id": row[i]=id;break;
                        case "_size": row[i]=100L;break;
                        case "date_modified": row[i]=video?10L:photoModified;break;
                        case "mime_type": row[i]=video?"video/mp4":"image/jpeg";break;
                        case "datetaken": row[i]=1L;break;
                        case "generation_added": row[i]=1L;break;
                        case "generation_modified": row[i]=video?1L:photoGeneration;break;
                        case "_data": row[i]="/verified/video.mp4";break;
                        default: throw new AssertionError(projection[i]);
                    }
                }
                c.addRow(row);
                if(projection.length>=5 && !java.util.Arrays.asList(projection).contains("_data"))returnedMetadataRows++;
            }
            return c;
        }
        @Override public String getType(Uri uri){return null;}
        @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
            if(photoFile==null)throw new FileNotFoundException();
            return ParcelFileDescriptor.open(photoFile,ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
        @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
        @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
    }
    public static class FakeGallery extends ContentProvider {
        int photos,videos;boolean photoFailure,videoFailure,videoMismatch,videoNoGps,photoNoGps,photoHalfGps,photoMissing,photoNull,videoNull;
        @Override public boolean onCreate(){return true;}
        @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
            boolean video=projection.length==5;
            if(video){videos++;if(videoFailure)throw new IllegalArgumentException("incompatible");}
            else {photos++;if(photoFailure)throw new IllegalArgumentException("incompatible");}
            if(video?videoNull:photoNull)return null;
            MatrixCursor c=new MatrixCursor(projection);
            for(String arg:args) {
                if(!video && photoMissing)continue;
                long id=Long.parseLong(arg);
                c.addRow(video?new Object[]{id,videoNoGps?null:30d,videoNoGps?null:110d,3,videoMismatch?"/wrong/video.mp4":"/verified/video.mp4"}:new Object[]{id,(photoNoGps||photoHalfGps)?null:31d,photoNoGps?null:121d});
            }
            return c;
        }
        @Override public String getType(Uri uri){return null;}
        @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
        @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
        @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
    }
    private Context context;
    private FakeMedia media;
    private FakeGallery gallery;
    private MediaIndexSynchronizer sync;
    @Before public void setup() {
        context=RuntimeEnvironment.getApplication();context.deleteDatabase("location-index.db");
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_EXTERNAL_STORAGE);
        MediaStoreShadow.version="v1";MediaStoreShadow.generation=5;
        media=new FakeMedia();gallery=new FakeGallery();
        ProviderInfo mediaInfo=new ProviderInfo();mediaInfo.authority="media";mediaInfo.exported=true;
        media.attachInfo(context,mediaInfo);
        ProviderInfo galleryInfo=new ProviderInfo();galleryInfo.authority="com.android.gallery3d.dataprovider";galleryInfo.exported=true;
        gallery.attachInfo(context,galleryInfo);
        ShadowContentResolver.registerProviderInternal("media",media);
        ShadowContentResolver.registerProviderInternal("com.android.gallery3d.dataprovider",gallery);
        sync=new MediaIndexSynchronizer(context,new PrimaryPhotoSource(context),new PrimaryVideoSource(context));
    }
    @After public void cleanup(){context.deleteDatabase("location-index.db");}
    private int scan(long[] ids) {
        CancellationSignal signal=new CancellationSignal();sync.begin(ids,signal);
        PrimitiveLocationSet points=new PrimitiveLocationSet(ids.length);
        sync.appendBatch(ids,0,ids.length,points,signal);
        sync.finish(true,true,signal);points.seal();
        int count=points.size();points.close();return count;
    }
    @Test public void videoMimeGuardKeepsUnknownVideoTypesEligible() {
        assertTrue(VideoMetadataSource.supported("video/mp4"));
        assertTrue(VideoMetadataSource.supported("video/3gpp"));
        assertTrue(VideoMetadataSource.supported("application/octet-stream"));
        assertTrue(VideoMetadataSource.supported("video/x-device-format"));
        assertFalse(VideoMetadataSource.supported("image/jpeg"));
    }
    @Test public void persistsReusesUpdatesAndCleansScope() {
        long[] both={MediaIdentity.photo(7),MediaIdentity.video(7)};
        assertEquals(2,scan(both));assertEquals(1,gallery.photos);assertEquals(1,gallery.videos);
        assertEquals(2,scan(both));assertEquals(1,gallery.photos);assertEquals(1,gallery.videos);
        media.photoModified++;gallery.photoFailure=true;
        assertEquals(1,scan(both));assertEquals(2,gallery.photos);assertEquals(1,gallery.videos);
        assertTrue(sync.needsPhotoLocationPermission());
        try(LocationIndexStore store=new LocationIndexStore(context);
            Cursor c=store.find("external_primary",1,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.PERMISSION_REQUIRED,c.getInt(c.getColumnIndexOrThrow("gps_status")));
        }
        assertEquals(1,scan(new long[]{MediaIdentity.video(7)}));
        try(LocationIndexStore store=new LocationIndexStore(context);
            Cursor c=store.find("external_primary",1,7)){assertEquals(0,c.getCount());}
    }
    @Test @Config(sdk=30) public void generationAndVersionChangesReprocessWithoutPrematureCheckpoint() {
        long[] ids={MediaIdentity.photo(7),MediaIdentity.video(7)};
        assertEquals(2,scan(ids));assertEquals(1,gallery.photos);
        assertFalse(sync.needsReconciliation());
        int initialMetadataRows=media.returnedMetadataRows;
        assertEquals(2,scan(ids));assertEquals(initialMetadataRows,media.returnedMetadataRows);
        media.photoGeneration=6;MediaStoreShadow.generation=6;
        assertTrue(sync.needsReconciliation());
        assertEquals(2,scan(ids));assertEquals(2,gallery.photos);assertEquals(1,gallery.videos);
        CancellationSignal signal=new CancellationSignal();sync.begin(ids,signal);
        PrimitiveLocationSet points=new PrimitiveLocationSet(ids.length);
        sync.appendBatch(ids,0,ids.length,points,signal);media.photoGeneration=7;MediaStoreShadow.generation=7;
        sync.finish(true,true,signal);assertTrue(sync.needsReconciliation());
        points.close();
        try(LocationIndexStore store=new LocationIndexStore(context);
            Cursor c=store.syncState("external_primary")){
            assertTrue(c.moveToFirst());assertEquals(6,c.getLong(c.getColumnIndexOrThrow("generation")));
        }
        assertEquals(2,scan(ids));assertEquals(3,gallery.photos);
        MediaStoreShadow.version="v2";assertEquals(2,scan(ids));
        assertEquals(4,gallery.photos);assertEquals(2,gallery.videos);
    }
    @Test public void failedEnumerationDoesNotDeleteAndVideoMismatchNeverUsesProviderGps() {
        long[] ids={MediaIdentity.photo(7),MediaIdentity.video(7)};
        gallery.videoMismatch=true;
        assertEquals(1,scan(ids));
        try(LocationIndexStore store=new LocationIndexStore(context);
            Cursor c=store.find("external_primary",2,7)) {
            assertTrue(c.moveToFirst());assertNotEquals(LocationIndexStore.HAS_GPS,c.getInt(c.getColumnIndexOrThrow("gps_status")));
        }
        // Change the version so the transient open failure is retried immediately.
        gallery.videoMismatch=false;MediaStoreShadow.version="v2";assertEquals(2,scan(ids));
        CancellationSignal signal=new CancellationSignal();sync.begin(ids,signal);
        PrimitiveLocationSet points=new PrimitiveLocationSet(ids.length);media.failQueries=true;
        try {sync.appendBatch(ids,0,ids.length,points,signal);fail();}catch(IllegalStateException expected){}
        points.close();
        try(LocationIndexStore store=new LocationIndexStore(context);
            Cursor c=store.find("external_primary",1,7)){assertEquals(1,c.getCount());}
    }
    @Test @Ignore("Robolectric Os.dup returns a null descriptor; validate real EXIF descriptor on device")
    public void photoProviderFailureUsesExifWhenPermissionGranted() throws Exception {
        media.photoFile=File.createTempFile("map010-photo-",".jpg",context.getCacheDir());
        try {
            try(InputStream in=getClass().getResourceAsStream("/map010-synthetic.jpg");
                    FileOutputStream out=new FileOutputStream(media.photoFile)) {
                assertNotNull(in);byte[] buffer=new byte[1024];int n;
                while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
            }
            ExifInterface exif=new ExifInterface(media.photoFile.getAbsolutePath());
            exif.setLatLong(31.23,121.47);exif.saveAttributes();
            Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
            gallery.photoFailure=true;
            int count=scan(new long[]{MediaIdentity.photo(7)});
            try(LocationIndexStore store=new LocationIndexStore(context);
                Cursor c=store.find("external_primary",1,7)) {
                assertTrue(c.moveToFirst());assertEquals("GPS status="+c.getInt(c.getColumnIndexOrThrow("gps_status")),1,count);
                assertEquals(LocationIndexStore.HAS_GPS,c.getInt(c.getColumnIndexOrThrow("gps_status")));
                assertEquals(LocationIndexStore.ANDROID_EXIF,c.getInt(c.getColumnIndexOrThrow("gps_source")));
                assertEquals(31.23,c.getDouble(c.getColumnIndexOrThrow("latitude")),0.00001);
            }
            assertFalse(sync.needsPhotoLocationPermission());
        } finally {media.photoFile.delete();}
    }
    @Test public void providerFailureRoutesPhotoToExifAndCachesResult() {
        ExifPhotoSource fake=new ExifPhotoSource(context) {
            @Override GpsResult read(Uri uri,String mime,CancellationSignal signal) {
                if(context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                    return GpsResult.status(LocationIndexStore.PERMISSION_REQUIRED,LocationIndexStore.ANDROID_EXIF);
                return GpsResult.coordinates(LocationIndexStore.ANDROID_EXIF,31.23,121.47);
            }
        };
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
        sync=new MediaIndexSynchronizer(context,new PrimaryPhotoSource(context),new PrimaryVideoSource(context),
                fake,new VideoMetadataSource(context));
        gallery.photoFailure=true;
        long[] ids={MediaIdentity.photo(7)};
        assertEquals(1,scan(ids));assertEquals(1,gallery.photos);
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",1,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.ANDROID_EXIF,c.getInt(c.getColumnIndexOrThrow("gps_source")));
        }
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
        assertEquals(0,scan(ids));assertTrue(sync.needsPhotoLocationPermission());
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",1,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.PERMISSION_REQUIRED,c.getInt(c.getColumnIndexOrThrow("gps_status")));
        }
    }
    @Test public void videoProviderFailureFallsBackIndependentlyAndRecovers() {
        final int[] fallbackReads={0};
        VideoMetadataSource fake=new VideoMetadataSource(context) {
            @Override GpsResult read(Uri uri,String mime,CancellationSignal signal) {
                fallbackReads[0]++;
                return GpsResult.coordinates(LocationIndexStore.ANDROID_VIDEO_METADATA,29,111);
            }
        };
        sync=new MediaIndexSynchronizer(context,new PrimaryPhotoSource(context),new PrimaryVideoSource(context),
                new ExifPhotoSource(context),fake);
        long[] ids={MediaIdentity.photo(7),MediaIdentity.video(7)};
        gallery.videoFailure=true;
        assertEquals(2,scan(ids));assertEquals(1,gallery.photos);assertEquals(1,gallery.videos);
        assertEquals(1,fallbackReads[0]);
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",2,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.ANDROID_VIDEO_METADATA,c.getInt(c.getColumnIndexOrThrow("gps_source")));
        }
        // Simulate the cooldown expiring without delaying the test.
        ContentValues state=new ContentValues();state.put("volume_name","external_primary");state.put("media_store_version","v1");
        state.put("scope_run",System.currentTimeMillis());state.put("photo_retry_ms",0);state.put("video_retry_ms",1);
        try(LocationIndexStore store=new LocationIndexStore(context)){store.beginRun(state,new CancellationSignal());}
        gallery.videoFailure=false;gallery.videoNoGps=true;
        assertEquals(2,scan(ids));assertEquals(1,gallery.photos);assertEquals(2,gallery.videos);assertEquals(1,fallbackReads[0]);
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",2,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.ANDROID_VIDEO_METADATA,c.getInt(c.getColumnIndexOrThrow("gps_source")));
        }
        try(LocationIndexStore store=new LocationIndexStore(context)){store.beginRun(state,new CancellationSignal());}
        gallery.videoNoGps=false;assertEquals(2,scan(ids));assertEquals(3,gallery.videos);
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",2,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.VIVO_PROVIDER,c.getInt(c.getColumnIndexOrThrow("gps_source")));
        }
    }
    @Test public void revokingMediaOrLocationPermissionDuringScanPreventsFinishing() {
        long[] ids={MediaIdentity.photo(7)};
        CancellationSignal signal=new CancellationSignal();
        sync.begin(ids,signal);
        PrimitiveLocationSet points=new PrimitiveLocationSet(1);
        sync.appendBatch(ids,0,1,points,signal);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(android.Manifest.permission.READ_EXTERNAL_STORAGE);
        try {sync.finish(true,false,signal);fail();}catch(SecurityException expected){}
        points.close();
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_EXTERNAL_STORAGE);
        sync.begin(ids,signal);points=new PrimitiveLocationSet(1);sync.appendBatch(ids,0,1,points,signal);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
        try {sync.finish(true,false,signal);fail();}catch(MapDataRepository.MediaScopeChangedException expected){}
        points.close();
    }
    @Test public void explicitNoGpsDoesNotReadExifButMissingRecordDoes() {
        final int[] reads={0};
        ExifPhotoSource fake=new ExifPhotoSource(context) {
            @Override GpsResult read(Uri uri,String mime,CancellationSignal signal) {
                reads[0]++;return GpsResult.coordinates(LocationIndexStore.ANDROID_EXIF,31,121);
            }
        };
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
        sync=new MediaIndexSynchronizer(context,new PrimaryPhotoSource(context),new PrimaryVideoSource(context),fake,new VideoMetadataSource(context));
        long[] ids={MediaIdentity.photo(7)};gallery.photoNoGps=true;
        assertEquals(0,scan(ids));assertEquals(0,reads[0]);
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",1,7)) {
            assertTrue(c.moveToFirst());assertEquals(LocationIndexStore.NO_GPS,c.getInt(c.getColumnIndexOrThrow("gps_status")));
        }
        MediaStoreShadow.version="v2";gallery.photoNoGps=false;gallery.photoHalfGps=true;
        assertEquals(1,scan(ids));assertEquals(1,reads[0]);
        MediaStoreShadow.version="v3";gallery.photoMissing=true;
        assertEquals(1,scan(ids));assertEquals(2,reads[0]);
    }
    @Test @Config(sdk=30) public void newlyAuthorizedOldGenerationIsIndexed() {
        assertEquals(2,scan(new long[]{MediaIdentity.photo(7),MediaIdentity.video(7)}));
        assertEquals(3,scan(new long[]{MediaIdentity.photo(7),MediaIdentity.photo(8),MediaIdentity.video(7)}));
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",1,8)) {
            assertEquals(1,c.getCount());
        }
    }
    @Test @Config(sdk=30) public void photoOnlyCheckpointAdvancesWithoutAdvancingVideo() {
        long[] photos={MediaIdentity.photo(7)};CancellationSignal signal=new CancellationSignal();
        sync.begin(photos,signal);PrimitiveLocationSet points=new PrimitiveLocationSet(1);
        sync.appendBatch(photos,0,1,points,signal);sync.finish(true,false,signal);points.close();
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.syncState("external_primary")) {
            assertTrue(c.moveToFirst());assertEquals(5,c.getLong(c.getColumnIndexOrThrow("photo_generation")));
            assertTrue(c.isNull(c.getColumnIndexOrThrow("video_generation")));
            assertTrue(c.isNull(c.getColumnIndexOrThrow("generation")));
        }
        int initialRows=media.returnedMetadataRows;
        sync.begin(photos,signal);points=new PrimitiveLocationSet(1);
        sync.appendBatch(photos,0,1,points,signal);sync.finish(true,false,signal);points.close();
        assertEquals(initialRows,media.returnedMetadataRows);
        MediaStoreShadow.generation=7;
        long[] videos={MediaIdentity.video(7)};sync.begin(videos,signal);points=new PrimitiveLocationSet(1);
        sync.appendBatch(videos,0,1,points,signal);sync.finish(false,true,signal);points.close();
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.syncState("external_primary")) {
            assertTrue(c.moveToFirst());assertEquals(5,c.getLong(c.getColumnIndexOrThrow("photo_generation")));
            assertEquals(7,c.getLong(c.getColumnIndexOrThrow("video_generation")));
            assertTrue(c.isNull(c.getColumnIndexOrThrow("generation")));
        }
    }
    @Test @Config(sdk=30) public void cachedSnapshotExcludesModifiedMediaBeforePublishing() {
        long[] ids={MediaIdentity.photo(7),MediaIdentity.video(7)};
        assertEquals(2,scan(ids));
        CancellationSignal signal=new CancellationSignal();
        sync.begin(ids,signal);
        PrimitiveLocationSet cached=sync.loadCached(ids,signal);
        assertNotNull(cached);assertEquals(2,cached.size());cached.close();
        media.photoGeneration=6;MediaStoreShadow.generation=6;
        sync.begin(ids,signal);cached=sync.loadCached(ids,signal);
        assertNotNull(cached);assertEquals(1,cached.size());assertEquals(MediaIdentity.video(7),cached.idAt(0));cached.close();
        MediaStoreShadow.generation=7;
        sync.verifyCached(signal);
    }
    @Test public void nullProvidersRetryThenFallBackIndependently() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION);
        ExifPhotoSource fakePhoto=new ExifPhotoSource(context) {
            @Override GpsResult read(Uri uri,String mime,CancellationSignal signal) {
                return GpsResult.coordinates(LocationIndexStore.ANDROID_EXIF,31,121);
            }
        };
        VideoMetadataSource fakeVideo=new VideoMetadataSource(context) {
            @Override GpsResult read(Uri uri,String mime,CancellationSignal signal) {
                return GpsResult.coordinates(LocationIndexStore.ANDROID_VIDEO_METADATA,30,110);
            }
        };
        sync=new MediaIndexSynchronizer(context,new PrimaryPhotoSource(context),new PrimaryVideoSource(context),fakePhoto,fakeVideo);
        gallery.photoNull=true;gallery.videoNull=true;
        assertEquals(2,scan(new long[]{MediaIdentity.photo(7),MediaIdentity.video(7)}));
        assertEquals(3,gallery.photos);assertEquals(3,gallery.videos);
    }
    @Test public void repositoryInstallsAndUsesPersistentBackend() throws Exception {
        media.visibleCount=1;
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        MediaIndexInstaller.install();
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.foreground();
            long deadline=System.currentTimeMillis()+10000;
            while((repository.state()!=MapDataRepository.State.READY||repository.indexing()) && System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(MapDataRepository.State.READY,repository.state());assertEquals(1,repository.validCount());
            try(LocationIndexStore store=new LocationIndexStore(context);Cursor c=store.find("external_primary",1,7)) {
                assertEquals(1,c.getCount());
            }
        } finally {repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void unchangedSyncUpdatesScopeWithoutRewritingGpsFields(){
        long[] ids={MediaIdentity.photo(7),MediaIdentity.video(7)};
        assertEquals(2,scan(ids));
        try(android.database.sqlite.SQLiteDatabase db=context.openOrCreateDatabase("location-index.db",0,null)){
            db.execSQL("CREATE TRIGGER reject_gps_rewrite BEFORE UPDATE OF latitude, longitude ON media_location BEGIN SELECT RAISE(ABORT, 'unexpected GPS rewrite'); END");
        }
        assertEquals(2,scan(ids));
        try(LocationIndexStore store=new LocationIndexStore(context);Cursor row=store.find("external_primary",1,7)){
            assertTrue(row.moveToFirst());assertEquals(LocationIndexStore.HAS_GPS,row.getInt(row.getColumnIndexOrThrow("gps_status")));
        }
    }
    @Test @Config(sdk=30) public void newlyGrantedOldMediaUsesBatchedMetadataQueries(){
        assertEquals(1,scan(new long[]{MediaIdentity.photo(1)}));
        long[] ids=new long[301];for(int i=0;i<ids.length;i++)ids[i]=MediaIdentity.photo(i+1);
        media.metadataQueries=0;
        assertEquals(301,scan(ids));
        assertEquals(2,media.metadataQueries);
    }
    @Test @Config(sdk=30) public void newlyGrantedPhotosAndVideosAreBatchedSeparately(){
        assertEquals(2,scan(new long[]{MediaIdentity.photo(1),MediaIdentity.video(1)}));
        long[] ids=new long[302];for(int i=0;i<151;i++){ids[i]=MediaIdentity.photo(i+1);ids[151+i]=MediaIdentity.video(i+1);}
        media.metadataQueries=0;assertEquals(302,scan(ids));assertEquals(4,media.metadataQueries);
    }
    @Test public void stableSyncEnumeratesMediaAtStartAndEndOnly() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        media.visibleCount=300;MediaIndexInstaller.install();
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try{
            repository.foreground();long deadline=System.currentTimeMillis()+10000;
            while((repository.state()!=MapDataRepository.State.READY||repository.indexing())&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(MapDataRepository.State.READY,repository.state());assertFalse(repository.indexing());
            assertEquals(2,media.enumerationQueries);
        }finally{repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void startupCacheRestoresOldPointsWithoutQueryingMedia() {
        long[] ids={MediaIdentity.photo(1),MediaIdentity.photo(2),MediaIdentity.photo(3)};
        assertEquals(3,scan(ids));media.returnedMetadataRows=0;media.failQueries=true;
        PrimitiveLocationSet cached=sync.loadStartupCache(true,false,new CancellationSignal());
        assertNotNull(cached);assertEquals(3,cached.size());assertEquals(0,media.returnedMetadataRows);cached.close();
        MediaStoreShadow.version="other";
        assertNull(sync.loadStartupCache(true,false,new CancellationSignal()));
    }
    @Test public void startupSnapshotAppearsBeforeMediaEnumeration() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        media.visibleCount=2;media.holdEnumeration=true;CountDownLatch filtered=new CountDownLatch(1),finish=new CountDownLatch(1);
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public PrimitiveLocationSet loadStartupCache(boolean photos,boolean videos,CancellationSignal signal){PrimitiveLocationSet cached=new PrimitiveLocationSet(3);cached.add(1,31,121);cached.add(2,32,122);cached.add(3,33,123);cached.seal();return cached;}
            public void begin(long[] ids,CancellationSignal signal){}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){filtered.countDown();try{if(!finish.await(5,TimeUnit.SECONDS))throw new IllegalStateException();}catch(InterruptedException e){throw new IllegalStateException(e);}return null;}
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal){for(int i=from;i<to;i++)output.add(ids[i],31,121);}
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return false;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try{
            repository.foreground();assertTrue(media.enumerationEntered.await(5,TimeUnit.SECONDS));
            assertEquals(MapDataRepository.State.READY,repository.state());assertTrue(repository.indexing());assertEquals(3,repository.validCount());
            media.holdEnumeration=false;media.enumerationRelease.countDown();assertTrue(filtered.await(5,TimeUnit.SECONDS));
            assertEquals(2,repository.validCount());CountDownLatch queried=new CountDownLatch(1);
            assertTrue(repository.query(-90,90,-180,180,window->{assertEquals(2,window.size());assertEquals(2,window.pointAt(1).id);queried.countDown();}));assertTrue(queried.await(5,TimeUnit.SECONDS));
            finish.countDown();long deadline=System.currentTimeMillis()+5000;
            while(repository.indexing()&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(2,repository.validCount());
        }finally{finish.countDown();media.holdEnumeration=false;media.enumerationRelease.countDown();repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void cachedPointsArePublishedBeforeRemainingBatchesAreChecked() {
        media.visibleCount=300;
        long[] ids=new long[300];for(int i=0;i<ids.length;i++)ids[i]=MediaIdentity.photo(i+1);
        assertEquals(300,scan(ids));
        CancellationSignal signal=new CancellationSignal();sync.begin(ids,signal);media.returnedMetadataRows=0;
        java.util.concurrent.atomic.AtomicInteger partialCount=new java.util.concurrent.atomic.AtomicInteger();
        PrimitiveLocationSet complete=sync.loadCachedProgress(ids,signal,(partial,processed)->{
            assertEquals(256,processed);
            assertEquals(256,partial.size());assertEquals(256,media.returnedMetadataRows);
            partialCount.incrementAndGet();
        });
        assertEquals(1,partialCount.get());assertEquals(300,complete.size());assertEquals(300,media.returnedMetadataRows);
        complete.close();
    }
    @Test public void repositoryShowsCachedBatchWhileRemainingCacheIsChecked() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        media.visibleCount=2;CountDownLatch first=new CountDownLatch(1),release=new CountDownLatch(1);
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return null;}
            public PrimitiveLocationSet loadCachedProgress(long[] ids,CancellationSignal signal,MapDataRepository.CacheProgress partial){
                PrimitiveLocationSet one=new PrimitiveLocationSet(1);one.add(ids[0],31,121);one.seal();partial.complete(one,1);one.close();first.countDown();
                try{if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException();}catch(InterruptedException e){throw new IllegalStateException(e);}
                signal.throwIfCanceled();PrimitiveLocationSet both=new PrimitiveLocationSet(2);both.add(ids[0],31,121);both.add(ids[1],32,122);both.seal();return both;
            }
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal){for(int i=from;i<to;i++)output.add(ids[i],31,121);}
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return false;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try{
            repository.foreground();assertTrue(first.await(5,TimeUnit.SECONDS));
            assertEquals(MapDataRepository.State.READY,repository.state());assertTrue(repository.indexing());assertEquals(1,repository.validCount());
            CountDownLatch queried=new CountDownLatch(1);assertTrue(repository.query(-90,90,-180,180,window->{assertEquals(1,window.size());queried.countDown();}));
            assertTrue(queried.await(5,TimeUnit.SECONDS));release.countDown();long deadline=System.currentTimeMillis()+5000;
            while(repository.indexing()&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(2,repository.validCount());
        }finally{release.countDown();repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void notificationRefreshKeepsExistingPointsDuringPartialReconciliation() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        media.visibleCount=4;CountDownLatch partialReady=new CountDownLatch(1),release=new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger starts=new java.util.concurrent.atomic.AtomicInteger();
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){starts.incrementAndGet();}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return null;}
            public PrimitiveLocationSet loadCachedProgress(long[] ids,CancellationSignal signal,MapDataRepository.CacheProgress partial){
                if(starts.get()==1)return null;
                PrimitiveLocationSet one=new PrimitiveLocationSet(1);one.add(ids[0],31,121);one.seal();partial.complete(one,2);one.close();partialReady.countDown();
                try{if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException();}catch(InterruptedException e){throw new IllegalStateException(e);}
                signal.throwIfCanceled();return null;
            }
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal){for(int i=from;i<to;i++)output.add(ids[i],31,121);}
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return false;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try{
            repository.foreground();long deadline=System.currentTimeMillis()+5000;
            while((repository.state()!=MapDataRepository.State.READY||repository.indexing())&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(4,repository.validCount());long token=repository.scopeToken();media.visibleCount=3;
            assertTrue(repository.refreshInBackground());assertTrue(partialReady.await(5,TimeUnit.SECONDS));
            assertFalse(repository.refreshInBackground());assertEquals(2,starts.get());
            assertEquals(MapDataRepository.State.READY,repository.state());assertEquals(token,repository.scopeToken());assertEquals(2,repository.validCount());
            CountDownLatch queried=new CountDownLatch(1);assertTrue(repository.query(-90,90,-180,180,window->{assertEquals(2,window.size());assertEquals(1,window.pointAt(0).id);assertEquals(3,window.pointAt(1).id);queried.countDown();}));assertTrue(queried.await(5,TimeUnit.SECONDS));
            release.countDown();deadline=System.currentTimeMillis()+5000;while(repository.indexing()&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(3,repository.validCount());assertFalse(repository.indexRefreshFailed());
        }finally{release.countDown();repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void repositoryServesCachedSnapshotWhileSynchronizationContinues() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        CountDownLatch scanStarted=new CountDownLatch(1),release=new CountDownLatch(1);
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){
                PrimitiveLocationSet cached=new PrimitiveLocationSet(ids.length);
                cached.add(ids[0],20,110);cached.seal();return cached;
            }
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal){
                scanStarted.countDown();try {if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException();}
                catch(InterruptedException interrupted){throw new IllegalStateException(interrupted);}
                signal.throwIfCanceled();output.add(ids[0],31,121);
            }
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return true;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.foreground();assertTrue(scanStarted.await(5,TimeUnit.SECONDS));
            assertEquals(MapDataRepository.State.READY,repository.state());assertTrue(repository.indexing());
            long oldToken=repository.scopeToken(),oldRevision=repository.snapshotRevision();CountDownLatch initial=new CountDownLatch(1);
            assertTrue(repository.query(19,21,109,111,window->{assertEquals(1,window.size());assertEquals(20,window.pointAt(0).latitude,0);initial.countDown();}));
            assertTrue(initial.await(5,TimeUnit.SECONDS));release.countDown();
            long deadline=System.currentTimeMillis()+5000;
            while(repository.indexing() && System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertFalse(repository.indexing());assertEquals(oldToken,repository.scopeToken());assertTrue(repository.snapshotRevision()>oldRevision);
            CountDownLatch updated=new CountDownLatch(1);
            assertTrue(repository.query(30,32,120,122,window->{assertEquals(1,window.size());assertEquals(31,window.pointAt(0).latitude,0);updated.countDown();}));
            assertTrue(updated.await(5,TimeUnit.SECONDS));
        } finally {release.countDown();repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void firstScanPublishesBatchesBeforeItFinishes() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        media.visibleCount=300;
        CountDownLatch secondBatch=new CountDownLatch(1),release=new CountDownLatch(1);
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return null;}
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet out,CancellationSignal signal){
                if(from>0){secondBatch.countDown();try{if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException();}
                    catch(InterruptedException e){throw new IllegalStateException(e);}}
                for(int i=from;i<to;i++)out.add(ids[i],31,121);
            }
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return true;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.foreground();assertTrue(secondBatch.await(5,TimeUnit.SECONDS));
            assertEquals(MapDataRepository.State.READY,repository.state());assertTrue(repository.indexing());
            assertEquals(256,repository.validCount());long token=repository.scopeToken(),revision=repository.snapshotRevision();
            release.countDown();long deadline=System.currentTimeMillis()+5000;
            while(repository.indexing()&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(300,repository.validCount());assertEquals(token,repository.scopeToken());
            assertTrue(repository.snapshotRevision()>revision);
        } finally {release.countDown();repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void returningFromPreviewResumesInterruptedIndex() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        CountDownLatch firstBatch=new CountDownLatch(1),resumed=new CountDownLatch(1);
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            int attempts;
            public void begin(long[] ids,CancellationSignal signal){attempts++;}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){PrimitiveLocationSet p=new PrimitiveLocationSet(1);p.add(ids[0],31,121);p.seal();return p;}
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet out,CancellationSignal signal){
                if(attempts==1){firstBatch.countDown();while(!signal.isCanceled())try{Thread.sleep(5);}catch(InterruptedException e){throw new IllegalStateException(e);}signal.throwIfCanceled();}
                resumed.countDown();out.add(ids[0],31,121);
            }
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return false;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.foreground();assertTrue(firstBatch.await(5,TimeUnit.SECONDS));
            long token=repository.scopeToken();repository.suspend();
            CountDownLatch checked=new CountDownLatch(1);repository.verifyExistingScope(token,ok->{assertTrue(ok);checked.countDown();});
            assertTrue(checked.await(5,TimeUnit.SECONDS));repository.suspend();
            repository.resumeChecked(state->{});
            assertTrue(resumed.await(5,TimeUnit.SECONDS));
            long deadline=System.currentTimeMillis()+5000;
            while(repository.indexing()&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(MapDataRepository.State.READY,repository.state());assertEquals(1,repository.validCount());
            assertEquals(token,repository.scopeToken());
        } finally {repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void returningFromPreviewDoesNotStartNewSyncAfterCompletion() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        java.util.concurrent.atomic.AtomicInteger starts=new java.util.concurrent.atomic.AtomicInteger();
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){starts.incrementAndGet();}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return null;}
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet out,CancellationSignal signal){out.add(ids[0],31,121);}
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return true;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.foreground();long deadline=System.currentTimeMillis()+5000;
            while((repository.state()!=MapDataRepository.State.READY||repository.indexing())&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(MapDataRepository.State.READY,repository.state());long token=repository.scopeToken();
            repository.suspend();CountDownLatch done=new CountDownLatch(1);
            repository.resumeChecked(state->done.countDown());assertTrue(done.await(5,TimeUnit.SECONDS));
            assertEquals(token,repository.scopeToken());assertEquals(1,starts.get());assertFalse(repository.indexing());
        } finally {repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void changedGalleryRetainsOnlyPreviouslyIndexedVisibleMedia() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        media.visibleCount=3;
        java.util.concurrent.atomic.AtomicInteger starts=new java.util.concurrent.atomic.AtomicInteger();
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){starts.incrementAndGet();}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return null;}
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet out,CancellationSignal signal){for(int i=from;i<to;i++)out.add(ids[i],31,121);}
            public void finish(boolean images,boolean videos,CancellationSignal signal){}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return false;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.foreground();long deadline=System.currentTimeMillis()+5000;
            while((repository.state()!=MapDataRepository.State.READY||repository.indexing())&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(3,repository.validCount());long token=repository.scopeToken();
            repository.suspend();media.visibleCount=4;CountDownLatch added=new CountDownLatch(1);
            repository.resumeChecked(state->added.countDown());assertTrue(added.await(5,TimeUnit.SECONDS));
            assertEquals(MapDataRepository.State.READY,repository.state());assertEquals(token,repository.scopeToken());
            assertEquals(3,repository.validCount());assertTrue(repository.consumeMediaChangeNotice());assertFalse(repository.consumeMediaChangeNotice());
            repository.suspend();media.visibleCount=2;CountDownLatch removed=new CountDownLatch(1);
            repository.resumeChecked(state->removed.countDown());assertTrue(removed.await(5,TimeUnit.SECONDS));
            assertEquals(MapDataRepository.State.READY,repository.state());assertNotEquals(token,repository.scopeToken());
            assertEquals(2,repository.validCount());assertEquals(2,repository.visibleCount());assertEquals(1,starts.get());
            CountDownLatch queried=new CountDownLatch(1);final MapDataRepository.Window[] window=new MapDataRepository.Window[1];
            assertTrue(repository.query(-90,90,-180,180,value->{window[0]=value;queried.countDown();}));
            assertTrue(queried.await(5,TimeUnit.SECONDS));assertEquals(2,window[0].size());
        } finally {repository.close();MapDataRepository.installIndexFactory(null);}
    }
    @Test public void switchingMediaFilterDoesNotRestartSync() throws Exception {
        context.getApplicationInfo().flags|=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;
        ReflectionHelpers.setStaticField(android.os.Build.class,"MANUFACTURER","vivo");
        java.util.concurrent.atomic.AtomicInteger starts=new java.util.concurrent.atomic.AtomicInteger();
        MapDataRepository.installIndexFactory((ctx,photo,video)->new MapDataRepository.IndexBackend(){
            public void begin(long[] ids,CancellationSignal signal){starts.incrementAndGet();}
            public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return null;}
            public void verifyCached(CancellationSignal signal){}
            public boolean canResumeInterrupted(CancellationSignal signal){return true;}
            public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet out,CancellationSignal signal){for(int i=from;i<to;i++)out.add(ids[i],31,121);}
            public void finish(boolean images,boolean videos,CancellationSignal signal){assertTrue(images);assertTrue(videos);}
            public boolean needsPhotoLocationPermission(){return false;}
            public String progress(){return "";}
            public String photoSummary(){return "";}
            public boolean needsReconciliation(){return true;}
            public void removeTypes(boolean photos,boolean videos){}
            public void clear(){}
            public void close(){}
        });
        MapDataRepository repository=MapDataRepository.forConfirmedExperiment(context,true);
        try {
            repository.setAuthorizedMedia(true,true);repository.setMediaMode(0);repository.foreground();
            long deadline=System.currentTimeMillis()+5000;
            while((repository.state()!=MapDataRepository.State.READY||repository.indexing())&&System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(MapDataRepository.State.READY,repository.state());assertEquals(1,repository.validCount());long token=repository.scopeToken();
            repository.setMediaMode(0);assertEquals(1,repository.validCount());CountDownLatch photos=new CountDownLatch(1);
            assertTrue(repository.query(30,32,120,122,w->{assertEquals(1,w.size());assertFalse(MediaIdentity.isVideo(w.pointAt(0).id));photos.countDown();}));
            assertTrue(photos.await(5,TimeUnit.SECONDS));
            repository.setMediaMode(2);assertEquals(1,repository.validCount());CountDownLatch videos=new CountDownLatch(1);
            assertTrue(repository.query(30,32,120,122,w->{assertEquals(1,w.size());assertTrue(MediaIdentity.isVideo(w.pointAt(0).id));videos.countDown();}));
            assertTrue(videos.await(5,TimeUnit.SECONDS));
            repository.setMediaMode(1);assertEquals(2,repository.validCount());assertEquals(token,repository.scopeToken());
            assertEquals(1,starts.get());assertFalse(repository.indexing());
        } finally {repository.close();MapDataRepository.installIndexFactory(null);}
    }
}
