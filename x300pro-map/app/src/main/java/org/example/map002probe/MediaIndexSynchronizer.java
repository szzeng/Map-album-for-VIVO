package org.example.map002probe;

import android.content.ContentResolver;
import android.Manifest;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import io.github.szzeng.mapalbum.MediaIdentity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Runs exclusively on the repository worker, after a successful scope enumeration. */
final class MediaIndexSynchronizer implements MapDataRepository.IndexBackend {
    private static final String VOLUME=MediaStore.VOLUME_EXTERNAL_PRIMARY;
    private static final int PARSER_VERSION=1;
    private final Context context;
    private final ContentResolver resolver;
    private final PrimaryPhotoSource photo;
    private final PrimaryVideoSource video;
    private final ExifPhotoSource exif;
    private final VideoMetadataSource metadata;
    private final LocationIndexStore store;
    private final GpsSourceRouter router=new GpsSourceRouter();
    private String version;
    private long generation,run,started;
    private Long previousGeneration,previousPhotoGeneration,previousVideoGeneration,previousSuccess;
    private boolean photoRecovery,videoRecovery;
    private boolean photoRecoverySucceeded,videoRecoverySucceeded;
    private boolean photoLocationAtStart;
    private volatile boolean photoPermissionRequired;
    private int completed,gpsCount,noGpsCount,failed,imageCount,videoCount;
    private int photoGps,photoNoGps,photoOther;
    private volatile String progress,photoSummary;
    private String completedVersion;
    private long completedGeneration,nextRetry;

    MediaIndexSynchronizer(Context context,PrimaryPhotoSource photo,PrimaryVideoSource video) {
        this(context,photo,video,new ExifPhotoSource(context),new VideoMetadataSource(context));
    }
    MediaIndexSynchronizer(Context context,PrimaryPhotoSource photo,PrimaryVideoSource video,
            ExifPhotoSource exif,VideoMetadataSource metadata) {
        this.context=context.getApplicationContext();resolver=this.context.getContentResolver();
        this.photo=photo;this.video=video;this.exif=exif;
        this.metadata=metadata;store=new LocationIndexStore(this.context);
    }
    public boolean needsPhotoLocationPermission(){return photoPermissionRequired;}
    public String progress(){return progress;}
    public String photoSummary(){return photoSummary;}
    public boolean needsReconciliation() {
        if(Build.VERSION.SDK_INT<30 || completedVersion==null)return true;
        long now=System.currentTimeMillis();
        if((router.retryAfter(false)>0 && now>=router.retryAfter(false))
                || (router.retryAfter(true)>0 && now>=router.retryAfter(true))
                || (nextRetry>0 && now>=nextRetry))return true;
        try {
            return !completedVersion.equals(MediaStore.getVersion(context))
                    || completedGeneration!=MediaStore.getGeneration(context,VOLUME);
        } catch(RuntimeException failure){return true;}
    }
    /** Restore last-run points immediately; reconciliation validates each identity afterward. */
    public PrimitiveLocationSet loadStartupCache(boolean photos,boolean videos,CancellationSignal signal){
        signal.throwIfCanceled();
        try(Cursor state=store.syncState(VOLUME)){
            String currentVersion=MediaStore.getVersion(context);
            if(currentVersion==null||!state.moveToFirst()||!currentVersion.equals(state.getString(state.getColumnIndexOrThrow("media_store_version"))))return null;
        }
        boolean images=photos&&hasReadPermission(false),movies=videos&&hasReadPermission(true);
        try(Cursor imageRows=images?store.validLocations(VOLUME,1):null;Cursor videoRows=movies?store.validLocations(VOLUME,2):null){
            int capacity=(imageRows==null?0:imageRows.getCount())+(videoRows==null?0:videoRows.getCount());
            if(capacity==0)return null;
            PrimitiveLocationSet result=new PrimitiveLocationSet(capacity);
            try{
                appendStartupRows(imageRows,false,result,signal);
                appendStartupRows(videoRows,true,result,signal);
                if(result.size()==0){result.close();return null;}
                result.seal();return result;
            }catch(RuntimeException failure){result.close();throw failure;}
        }
    }
    private void appendStartupRows(Cursor rows,boolean video,PrimitiveLocationSet output,CancellationSignal signal){
        if(rows==null)return;
        int id=rows.getColumnIndexOrThrow("media_id"),lat=rows.getColumnIndexOrThrow("latitude"),lon=rows.getColumnIndexOrThrow("longitude");
        int source=rows.getColumnIndexOrThrow("gps_source"),parser=rows.getColumnIndexOrThrow("parser_version"),modified=rows.getColumnIndexOrThrow("date_modified");
        while(rows.moveToNext()){
            signal.throwIfCanceled();
            if(rows.getInt(parser)!=PARSER_VERSION || (rows.getInt(source)==LocationIndexStore.ANDROID_EXIF&&!hasPhotoLocationPermission()))continue;
            if(rows.isNull(id)||rows.isNull(lat)||rows.isNull(lon))continue;
            double latitude=rows.getDouble(lat),longitude=rows.getDouble(lon);
            if(!Double.isFinite(latitude)||!Double.isFinite(longitude)||latitude< -90||latitude>90||longitude< -180||longitude>180||(latitude==0&&longitude==0))continue;
            long raw=rows.getLong(id);output.add(video?MediaIdentity.video(raw):MediaIdentity.photo(raw),latitude,longitude,rows.getLong(modified));
        }
    }
    public void begin(long[] ids,CancellationSignal signal) {
        signal.throwIfCanceled();
        version=MediaStore.getVersion(context);
        if(version==null)throw new IllegalStateException("missing MediaStore version");
        generation=Build.VERSION.SDK_INT>=30 ? MediaStore.getGeneration(context,VOLUME) : 0;
        long previousRun=0,photoRetry=0,videoRetry=0;
        String previousVersion=null;
        previousGeneration=previousPhotoGeneration=previousVideoGeneration=previousSuccess=null;
        try(Cursor c=store.syncState(VOLUME)) {
            if(c.moveToFirst()) {
                previousVersion=c.getString(c.getColumnIndexOrThrow("media_store_version"));
                previousRun=c.getLong(c.getColumnIndexOrThrow("scope_run"));
                photoRetry=c.getLong(c.getColumnIndexOrThrow("photo_retry_ms"));
                videoRetry=c.getLong(c.getColumnIndexOrThrow("video_retry_ms"));
                int genColumn=c.getColumnIndexOrThrow("generation"),successColumn=c.getColumnIndexOrThrow("last_success_ms");
                if(!c.isNull(genColumn))previousGeneration=c.getLong(genColumn);
                if(!c.isNull(successColumn))previousSuccess=c.getLong(successColumn);
                int photoGen=c.getColumnIndexOrThrow("photo_generation"),videoGen=c.getColumnIndexOrThrow("video_generation");
                if(!c.isNull(photoGen))previousPhotoGeneration=c.getLong(photoGen);
                if(!c.isNull(videoGen))previousVideoGeneration=c.getLong(videoGen);
            }
        }
        if(MediaSyncPolicy.requiresRebuild(previousVersion,version)
                || (Build.VERSION.SDK_INT>=30 && ((previousGeneration!=null && previousGeneration>generation)
                    || (previousPhotoGeneration!=null && previousPhotoGeneration>generation)
                    || (previousVideoGeneration!=null && previousVideoGeneration>generation)))) {
            store.clear();photoRetry=videoRetry=0;previousGeneration=previousPhotoGeneration=previousVideoGeneration=previousSuccess=null;
        }
        router.restore(false,photoRetry);router.restore(true,videoRetry);
        started=System.currentTimeMillis();
        run=Math.max(started,previousRun+1);
        photoRecovery=photoRetry>0 && router.shouldProbe(false,started);
        videoRecovery=videoRetry>0 && router.shouldProbe(true,started);
        photoRecoverySucceeded=videoRecoverySucceeded=false;
        completed=gpsCount=noGpsCount=failed=imageCount=videoCount=0;
        photoGps=photoNoGps=photoOther=0;
        nextRetry=0;
        photoPermissionRequired=false;
        photoLocationAtStart=hasPhotoLocationPermission();
        for(long id:ids)if(MediaIdentity.isVideo(id))videoCount++;else imageCount++;
        progress="正在检查位置索引 0 / "+ids.length;
        photoSummary="已授权照片："+imageCount+" 张\n有有效位置：0 张\n明确无 GPS：0 张\n待授权、无效或读取失败：0 张";
        ContentValues active=new ContentValues();
        active.put("volume_name",VOLUME);active.put("media_store_version",version);
        if(previousGeneration==null)active.putNull("generation");else active.put("generation",previousGeneration);
        if(previousPhotoGeneration==null)active.putNull("photo_generation");else active.put("photo_generation",previousPhotoGeneration);
        if(previousVideoGeneration==null)active.putNull("video_generation");else active.put("video_generation",previousVideoGeneration);
        if(previousSuccess==null)active.putNull("last_success_ms");else active.put("last_success_ms",previousSuccess);
        active.put("task_status",1);active.put("scope_run",run);
        active.put("photo_provider_state",photoRetry>0?1:0);active.put("video_provider_state",videoRetry>0?1:0);
        active.put("photo_retry_ms",photoRetry);active.put("video_retry_ms",videoRetry);
        store.beginRun(active,signal);
    }
    private static final class Item {
        long key,size,modified,addedGen,modifiedGen,dateTaken;
        String mime;
        GpsResult old,result;
        int oldParser,attempts;
        long retryAfter;
        boolean unchanged,process,providerOnly;
    }
    /** Load only cached points whose current identity, fingerprint and permissions still match. */
    public PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal) {
        return loadCachedProgress(ids,signal,null);
    }
    public PrimitiveLocationSet loadCachedProgress(long[] ids,CancellationSignal signal,MapDataRepository.CacheProgress partial) {
        PrimitiveLocationSet cached=new PrimitiveLocationSet(ids.length);
        try {
            boolean imagesPresent=false,videosPresent=false;
            long lastPublished=0;int publishedCount=0;
            for(int from=0;from<ids.length;from+=256) {
                signal.throwIfCanceled();
                int to=Math.min(ids.length,from+256);
                Map<Long,Item> stored=readStored(ids,from,to,signal);
                long[] candidates=new long[to-from];int count=0;
                for(int i=from;i<to;i++) {
                    Item old=stored.get(ids[i]);
                    if(old==null || old.old.status!=LocationIndexStore.HAS_GPS || old.oldParser!=PARSER_VERSION)continue;
                    if(old.old.source==LocationIndexStore.ANDROID_EXIF && !hasPhotoLocationPermission())continue;
                    candidates[count++]=ids[i];
                }
                progress="正在核对已有位置 "+to+" / "+ids.length;
                if(count>0){
                    candidates=Arrays.copyOf(candidates,count);
                    Item[] current=readMedia(candidates,0,count,stored,signal);
                    for(Item item:current) {
                        readPrevious(item,stored.get(item.key));
                        if(item.old==null || !item.unchanged || item.old.status!=LocationIndexStore.HAS_GPS)continue;
                        if(MediaIdentity.isVideo(item.key))videosPresent=true;else imagesPresent=true;
                        cached.add(item.key,item.old.latitude,item.old.longitude,item.modified);
                    }
                }
                long now=android.os.SystemClock.elapsedRealtime();
                if(partial!=null && to<ids.length && (publishedCount==0 || now-lastPublished>=1500)) {
                    verifyCached(signal);
                    partial.complete(cached,to);
                    publishedCount=to;lastPublished=now;
                }
            }
            signal.throwIfCanceled();
            if((imagesPresent&&!hasReadPermission(false))||(videosPresent&&!hasReadPermission(true)))
                throw new SecurityException("media permission changed");
            verifyCached(signal);
            if(cached.size()==0){
                if(partial!=null){partial.complete(cached,ids.length);cached.close();return null;}
                cached.close();return null;
            }
            cached.seal();return cached;
        } catch(RuntimeException failure){cached.close();throw failure;}
    }
    public void verifyCached(CancellationSignal signal) {
        signal.throwIfCanceled();
        if((imageCount>0&&!hasReadPermission(false))||(videoCount>0&&!hasReadPermission(true)))
            throw new SecurityException("media permission changed");
        if(imageCount>0 && photoLocationAtStart!=hasPhotoLocationPermission())
            throw new MapDataRepository.MediaScopeChangedException("照片位置权限发生变化");
        // Generation may advance continuously as the system scans unrelated files.
        // Keep this run's starting watermark; newer changes are picked up next run.
        if(!version.equals(MediaStore.getVersion(context)))
            throw new MapDataRepository.MediaScopeChangedException("系统媒体库版本发生变化");
        if(Build.VERSION.SDK_INT>=30 && MediaStore.getGeneration(context,VOLUME)<generation)
            throw new MapDataRepository.MediaScopeChangedException("系统媒体库代数发生回退");
    }
    public boolean canResumeInterrupted(CancellationSignal signal) {
        verifyCached(signal);
        // Scope and permissions were checked separately; changed media will be
        // reconciled asynchronously without discarding the preview session.
        return true;
    }
    public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal) {
        if(to-from>512)throw new IllegalArgumentException();
        Map<Long,Item> stored=readStored(ids,from,to,signal);
        Item[] items=readMedia(ids,from,to,stored,signal);
        ArrayList<Long> photos=new ArrayList<>(),videos=new ArrayList<>();
        for(Item item:items) {
            signal.throwIfCanceled();
            readPrevious(item,stored.get(item.key));
            MediaSyncPolicy.Fingerprint current=fingerprint(item);
            // readPrevious sets unchanged only after comparing all current metadata.
            int decision=item.old==null ? MediaSyncPolicy.PROCESS
                    : MediaSyncPolicy.decide(current,item.unchanged?current:null,Build.VERSION.SDK_INT>=30,
                        item.oldParser,PARSER_VERSION,item.old.status,item.old.source,item.retryAfter,
                        System.currentTimeMillis(),MediaIdentity.isVideo(item.key)?videoRecovery:photoRecovery);
            item.process=decision!=MediaSyncPolicy.REUSE;
            item.providerOnly=decision==MediaSyncPolicy.RECHECK_PROVIDER;
            if(!item.process)item.result=item.old;
            else if(MediaIdentity.isVideo(item.key))videos.add(item.key);else photos.add(item.key);
        }
        readProvider(items,photos,false,signal);
        readProvider(items,videos,true,signal);
        ArrayList<ContentValues> rows=new ArrayList<>(items.length);
        long[] unchanged=new long[items.length];int unchangedCount=0;
        for(Item item:items) {
            signal.throwIfCanceled();
            if(item.result==null)throw new IllegalStateException("missing location result");
            if(item.result.status==LocationIndexStore.PERMISSION_REQUIRED && !MediaIdentity.isVideo(item.key)) {
                if(hasPhotoLocationPermission())throw new SecurityException("photo access unavailable");
                photoPermissionRequired=true;
            }
            if(item.result.status==LocationIndexStore.PERMISSION_REQUIRED && MediaIdentity.isVideo(item.key))
                throw new SecurityException("video access unavailable");
            if(item.result.status==LocationIndexStore.HAS_GPS) {
                output.add(item.key,item.result.latitude,item.result.longitude,item.modified);gpsCount++;
            } else if(item.result.status==LocationIndexStore.NO_GPS)noGpsCount++;
            else failed++;
            if(!MediaIdentity.isVideo(item.key)) {
                if(item.result.status==LocationIndexStore.HAS_GPS)photoGps++;
                else if(item.result.status==LocationIndexStore.NO_GPS)photoNoGps++;
                else photoOther++;
            }
            completed++;
            if(item.process)rows.add(values(item));else unchanged[unchangedCount++]=item.key;
        }
        ContentValues health=new ContentValues();
        health.put("photo_provider_state",router.retryAfter(false)>0?1:0);
        health.put("video_provider_state",router.retryAfter(true)>0?1:0);
        health.put("photo_retry_ms",router.retryAfter(false));health.put("video_retry_ms",router.retryAfter(true));
        store.saveBatch(rows,Arrays.copyOf(unchanged,unchangedCount),run,scanState(),health,signal);
        progress="正在检查位置索引 "+completed+" / "+(imageCount+videoCount);
        photoSummary="已授权照片："+imageCount+" 张\n有有效位置："+photoGps+" 张\n明确无 GPS："+photoNoGps+" 张\n待授权、无效或读取失败："+photoOther+" 张";
    }
    private Item[] readMedia(long[] ids,int from,int to,Map<Long,Item> stored,CancellationSignal signal) {
        Item[] result=new Item[to-from];
        int split=from;while(split<to&&!MediaIdentity.isVideo(ids[split]))split++;
        Long photoCheckpoint=Build.VERSION.SDK_INT>=30?previousPhotoGeneration:null;
        Long videoCheckpoint=Build.VERSION.SDK_INT>=30?previousVideoGeneration:null;
        readMediaType(ids,from,split,result,from,false,signal,photoCheckpoint);
        readMediaType(ids,split,to,result,from,true,signal,videoCheckpoint);
        long[] missing=new long[to-from];int missingCount=0;
        for(int i=from;i<to;i++)if(result[i-from]==null
                && (MediaIdentity.isVideo(ids[i])?videoCheckpoint:photoCheckpoint)!=null) {
            signal.throwIfCanceled();
            result[i-from]=copyMetadata(stored.get(ids[i]));
            // Newly granted media can predate the last generation checkpoint.
            if(result[i-from]==null)missing[missingCount++]=ids[i];
        }
        if(missingCount>0){
            missing=Arrays.copyOf(missing,missingCount);Item[] extra=new Item[missingCount];
            int videoStart=0;while(videoStart<missingCount&&!MediaIdentity.isVideo(missing[videoStart]))videoStart++;
            readMediaType(missing,0,videoStart,extra,0,false,signal,null);
            readMediaType(missing,videoStart,missingCount,extra,0,true,signal,null);
            for(int i=0;i<missingCount;i++)if(extra[i]!=null){
                int at=Arrays.binarySearch(ids,from,to,missing[i]);
                if(at<from||result[at-from]!=null)throw new IllegalStateException("unexpected media identity");
                result[at-from]=extra[i];
            }
        }
        for(Item item:result)if(item==null)throw new MapDataRepository.MediaScopeChangedException("授权媒体集合发生变化");
        return result;
    }
    private static Item copyMetadata(Item previous) {
        if(previous==null)return null;
        Item item=new Item();item.key=previous.key;item.size=previous.size;item.modified=previous.modified;
        item.mime=previous.mime;item.dateTaken=previous.dateTaken;item.addedGen=previous.addedGen;
        item.modifiedGen=previous.modifiedGen;return item;
    }
    private void readMediaType(long[] ids,int from,int to,Item[] result,int base,boolean isVideo,CancellationSignal signal,Long checkpoint) {
        if(from==to)return;
        StringBuilder where=new StringBuilder("_id IN (");
        String[] args=new String[to-from+(checkpoint!=null?2:0)];
        for(int i=from;i<to;i++) {
            if(i>from)where.append(',');
            where.append('?');args[i-from]=Long.toString(MediaIdentity.id(ids[i]));
        }
        where.append(')');
        if(checkpoint!=null) {
            where.append(" AND (generation_added>? OR generation_modified>?)");
            args[to-from]=Long.toString(checkpoint);args[to-from+1]=Long.toString(checkpoint);
        }
        String[] columns=Build.VERSION.SDK_INT>=30
                ? new String[]{"_id","_size","date_modified","mime_type","datetaken","generation_added","generation_modified"}
                : new String[]{"_id","_size","date_modified","mime_type","datetaken"};
        Uri uri=collection(isVideo);
        try(Cursor cursor=resolver.query(uri,columns,where.toString(),args,null,signal)) {
            if(cursor==null)throw new IllegalStateException("null MediaStore cursor");
            while(cursor.moveToNext()) {
                signal.throwIfCanceled();
                if(cursor.isNull(0))throw new IllegalStateException("missing identity");
                long key=isVideo?MediaIdentity.video(cursor.getLong(0)):MediaIdentity.photo(cursor.getLong(0));
                int at=Arrays.binarySearch(ids,from,to,key);
                if(at<0 || result[at-base]!=null)throw new IllegalStateException("unexpected media identity");
                Item item=new Item();item.key=key;item.size=cursor.getLong(1);item.modified=cursor.getLong(2);
                item.mime=cursor.getString(3);item.dateTaken=cursor.getLong(4);
                if(Build.VERSION.SDK_INT>=30){item.addedGen=cursor.getLong(5);item.modifiedGen=cursor.getLong(6);}
                result[at-base]=item;
            }
        }
    }
    private Map<Long,Item> readStored(long[] ids,int from,int to,CancellationSignal signal) {
        Map<Long,Item> items=new HashMap<>();
        int split=from;while(split<to&&!MediaIdentity.isVideo(ids[split]))split++;
        readStoredType(ids,from,split,false,items,signal);
        readStoredType(ids,split,to,true,items,signal);
        return items;
    }
    private void readStoredType(long[] ids,int from,int to,boolean isVideo,Map<Long,Item> items,CancellationSignal signal) {
        if(from==to)return;
        try(Cursor c=store.findBatch(VOLUME,isVideo?2:1,ids,from,to)) {
            while(c.moveToNext()) {
                signal.throwIfCanceled();
                long raw=c.getLong(c.getColumnIndexOrThrow("media_id"));
                long key=isVideo?MediaIdentity.video(raw):MediaIdentity.photo(raw);
                if(Arrays.binarySearch(ids,from,to,key)<0 || items.containsKey(key))throw new IllegalStateException("unexpected stored identity");
                Item old=new Item();old.key=key;old.size=c.getLong(c.getColumnIndexOrThrow("size_bytes"));
                old.modified=c.getLong(c.getColumnIndexOrThrow("date_modified"));
                old.mime=c.getString(c.getColumnIndexOrThrow("mime_type"));old.dateTaken=c.getLong(c.getColumnIndexOrThrow("date_taken_ms"));
                old.addedGen=c.getLong(c.getColumnIndexOrThrow("generation_added"));
                old.modifiedGen=c.getLong(c.getColumnIndexOrThrow("generation_modified"));
                int status=c.getInt(c.getColumnIndexOrThrow("gps_status")),source=c.getInt(c.getColumnIndexOrThrow("gps_source"));
                old.old=status==LocationIndexStore.HAS_GPS
                        ? GpsResult.coordinates(source,c.getDouble(c.getColumnIndexOrThrow("latitude")),c.getDouble(c.getColumnIndexOrThrow("longitude")))
                        : GpsResult.status(status,source);
                old.oldParser=c.getInt(c.getColumnIndexOrThrow("parser_version"));
                old.attempts=c.getInt(c.getColumnIndexOrThrow("attempt_count"));
                old.retryAfter=c.getLong(c.getColumnIndexOrThrow("retry_after_ms"));
                items.put(key,old);
            }
        }
    }
    private void readPrevious(Item item,Item old) {
        if(old==null)return;
        item.unchanged=item.size==old.size && item.modified==old.modified && same(item.mime,old.mime)
                && (Build.VERSION.SDK_INT<30 || (item.addedGen==old.addedGen && item.modifiedGen==old.modifiedGen));
        if(old.old.source==LocationIndexStore.ANDROID_EXIF && !hasPhotoLocationPermission()) {
            item.unchanged=false;return;
        }
        item.old=old.old;item.oldParser=old.oldParser;item.attempts=old.attempts;item.retryAfter=old.retryAfter;
    }
    private static boolean same(String a,String b){return a==null?b==null:a.equals(b);}
    private static MediaSyncPolicy.Fingerprint fingerprint(Item i) {
        return new MediaSyncPolicy.Fingerprint(i.size,i.modified,i.addedGen,i.modifiedGen,i.mime);
    }
    private void readProvider(Item[] items,ArrayList<Long> requested,boolean isVideo,CancellationSignal signal) {
        if(requested.isEmpty())return;
        long[] keys=new long[requested.size()];for(int i=0;i<keys.length;i++)keys[i]=requested.get(i);
        PrimaryPhotoSource.Batch batch=null;
        if(router.shouldProbe(isVideo,System.currentTimeMillis())) {
            try {
                batch=isVideo ? video.readBatch(keys,0,keys.length,signal).locations : photo.readBatch(keys,0,keys.length,signal);
                if(isVideo && videoRecovery)videoRecoverySucceeded=true;
                else if(!isVideo && photoRecovery)photoRecoverySucceeded=true;
                else router.recovered(isVideo);
            } catch(android.os.OperationCanceledException canceled){throw canceled;}
              catch(MapDataRepository.MediaScopeChangedException changed){throw changed;}
              catch(PrimaryPhotoSource.ProviderException failure){
                  router.unavailable(isVideo,System.currentTimeMillis());
                  if(isVideo){videoRecovery=false;videoRecoverySucceeded=false;}
                  else {photoRecovery=false;photoRecoverySucceeded=false;}
              }
        }
        int index=0;
        for(Item item:items) {
            if(!item.process || MediaIdentity.isVideo(item.key)!=isVideo)continue;
            signal.throwIfCanceled();
            int status=batch==null?GpsSourceRouter.PROVIDER_UNAVAILABLE:batch.status[index];
            GpsResult provider=status==GpsSourceRouter.PROVIDER_GPS
                    ? GpsResult.coordinates(LocationIndexStore.VIVO_PROVIDER,batch.latitude[index],batch.longitude[index]):null;
            GpsResult old=item.unchanged?item.old:null;
            GpsResult fallback=null;
            if(GpsSourceRouter.needsFallback(status)
                    && !(item.providerOnly && old!=null)) {
                Uri uri=ContentUris.withAppendedId(collection(isVideo),MediaIdentity.id(item.key));
                fallback=isVideo?metadata.read(uri,item.mime,signal):exif.read(uri,item.mime,signal);
            } else if(GpsSourceRouter.needsFallback(status))fallback=old;
            item.result=GpsSourceRouter.choose(status,provider,fallback,old);
            item.attempts++;
            index++;
        }
    }
    private Uri collection(boolean isVideo) {
        return isVideo?MediaStore.Video.Media.getContentUri(VOLUME):MediaStore.Images.Media.getContentUri(VOLUME);
    }
    private ContentValues values(Item item) {
        ContentValues v=new ContentValues();
        v.put("volume_name",VOLUME);v.put("media_type",MediaIdentity.isVideo(item.key)?2:1);
        v.put("media_id",MediaIdentity.id(item.key));v.put("generation_added",item.addedGen);
        v.put("generation_modified",item.modifiedGen);v.put("size_bytes",item.size);
        v.put("date_modified",item.modified);v.put("mime_type",item.mime);v.put("date_taken_ms",item.dateTaken);
        v.put("gps_status",item.result.status);v.put("gps_source",item.result.source);
        if(item.result.status==LocationIndexStore.HAS_GPS) {
            v.put("latitude",item.result.latitude);v.put("longitude",item.result.longitude);v.put("coordinate_crs",1);
        } else {v.putNull("latitude");v.putNull("longitude");v.putNull("coordinate_crs");}
        v.put("parser_version",PARSER_VERSION);v.put("attempt_count",item.attempts);
        long retry=(item.result.status==LocationIndexStore.PERMISSION_REQUIRED)?0:
                (item.result.status==LocationIndexStore.OPEN_FAILED || item.result.status==LocationIndexStore.PARSE_FAILED
                || item.result.status==LocationIndexStore.RETRYABLE)
                ?(item.process?System.currentTimeMillis()+GpsSourceRouter.RETRY_DELAY_MS:item.retryAfter):0;
        if(retry>0 && (nextRetry==0||retry<nextRetry))nextRetry=retry;
        v.put("retry_after_ms",retry);v.put("last_seen_run",run);return v;
    }
    private ContentValues scanState() {
        ContentValues v=new ContentValues();v.put("scan_id",run);v.put("image_count",imageCount);v.put("video_count",videoCount);
        v.put("completed_count",completed);v.put("gps_count",gpsCount);v.put("no_gps_count",noGpsCount);
        v.put("failure_count",failed);v.put("checkpoint",Integer.toString(completed));v.put("updated_ms",System.currentTimeMillis());return v;
    }
    public void finish(boolean imagesChecked,boolean videosChecked,CancellationSignal signal) {
        signal.throwIfCanceled();
        if(imagesChecked && photoLocationAtStart!=hasPhotoLocationPermission())
            throw new MapDataRepository.MediaScopeChangedException("照片位置权限发生变化");
        boolean photoAllowed=hasReadPermission(false),videoAllowed=hasReadPermission(true);
        if((imagesChecked&&!photoAllowed)||(videosChecked&&!videoAllowed))throw new SecurityException("media permission changed");
        if(!version.equals(MediaStore.getVersion(context)))
            throw new MapDataRepository.MediaScopeChangedException("系统媒体库版本发生变化");
        if(photoRecovery){if(photoRecoverySucceeded)router.recovered(false);else router.unavailable(false,System.currentTimeMillis());}
        if(videoRecovery){if(videoRecoverySucceeded)router.recovered(true);else router.unavailable(true,System.currentTimeMillis());}
        ContentValues state=new ContentValues();
        state.put("volume_name",VOLUME);state.put("media_store_version",version);
        if(imagesChecked && videosChecked)state.put("generation",generation);
        else if(previousGeneration!=null)state.put("generation",previousGeneration);else state.putNull("generation");
        if(imagesChecked)state.put("photo_generation",generation);
        else if(previousPhotoGeneration!=null)state.put("photo_generation",previousPhotoGeneration);else state.putNull("photo_generation");
        if(videosChecked)state.put("video_generation",generation);
        else if(previousVideoGeneration!=null)state.put("video_generation",previousVideoGeneration);else state.putNull("video_generation");
        state.put("last_success_ms",System.currentTimeMillis());state.put("task_status",0);state.put("scope_run",run);
        state.put("photo_provider_state",router.retryAfter(false)>0?1:0);
        state.put("video_provider_state",router.retryAfter(true)>0?1:0);
        state.put("photo_retry_ms",router.retryAfter(false));state.put("video_retry_ms",router.retryAfter(true));
        // A denied media permission makes that type's authorized set empty.
        // A failed query with permission still present is never treated as an empty set.
        store.completeScope(VOLUME,imagesChecked||!photoAllowed,
                videosChecked||!videoAllowed,run,state,scanState(),signal);
        completedVersion=version;completedGeneration=generation;
    }
    private boolean hasReadPermission(boolean isVideo) {
        if(Build.VERSION.SDK_INT<33)
            return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
        boolean full=context.checkSelfPermission(isVideo?Manifest.permission.READ_MEDIA_VIDEO:Manifest.permission.READ_MEDIA_IMAGES)==PackageManager.PERMISSION_GRANTED;
        return full || (Build.VERSION.SDK_INT>=34 && context.checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")==PackageManager.PERMISSION_GRANTED);
    }
    private boolean hasPhotoLocationPermission() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }
    public void removeTypes(boolean photos,boolean videos){store.removeTypes(photos,videos);}
    public void clear(){store.clear();completedVersion=null;}
    public void close(){store.close();}
}
