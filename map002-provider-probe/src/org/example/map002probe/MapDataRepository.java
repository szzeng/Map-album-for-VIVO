package org.example.map002probe;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.CancellationSignal;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import io.github.szzeng.mapalbum.BuildConfig;
import io.github.szzeng.mapalbum.MediaIdentity;

/** Read-only, process-local index. Device access requires an explicit build and manufacturer gate. */
public final class MapDataRepository implements AutoCloseable {
    public enum State { INACTIVE, IDLE, LOADING, READY, IDENTITY_UNVERIFIED, VOLUME_UNSUPPORTED, CAPACITY_EXCEEDED, ACCESS_DENIED, PROVIDER_INCOMPATIBLE, SCOPE_CHANGED, FAILED, CLOSED }
    static final class MediaScopeChangedException extends IllegalStateException {
        MediaScopeChangedException(){super("媒体集合发生变化");}
        MediaScopeChangedException(String reason){super(reason);}
    }
    static final class VideoReadException extends IllegalStateException { VideoReadException(Throwable cause){super(cause);} }
    public interface Callback<T> { void complete(T value); }
    /** The accumulating value is borrowed only for the duration of this synchronous callback. */
    public interface CacheProgress { void complete(PrimitiveLocationSet value,int processedCount); }
    /** Optional app-owned persistence implementation; the probe remains independently buildable. */
    public interface IndexFactory { IndexBackend create(Context context,PrimaryPhotoSource photo,PrimaryVideoSource video); }
    public interface IndexBackend {
        void begin(long[] ids,CancellationSignal signal);
        default PrimitiveLocationSet loadStartupCache(boolean photos,boolean videos,CancellationSignal signal){return null;}
        PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal);
        default PrimitiveLocationSet loadCachedProgress(long[] ids,CancellationSignal signal,CacheProgress partial){return loadCached(ids,signal);}
        void verifyCached(CancellationSignal signal);
        boolean canResumeInterrupted(CancellationSignal signal);
        void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal);
        void finish(boolean imagesChecked,boolean videosChecked,CancellationSignal signal);
        boolean needsPhotoLocationPermission();
        String progress();
        String photoSummary();
        boolean needsReconciliation();
        void removeTypes(boolean photos,boolean videos);
        void clear();
        void close();
    }
    private static volatile IndexFactory indexFactory;
    public static void installIndexFactory(IndexFactory factory){indexFactory=factory;}
    interface Backend {
        int batchPauseMillis();
        long[] visibleIds(int capacity,CancellationSignal signal);
        void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal);
        boolean scopeUnchanged(long[] ids,CancellationSignal signal);
        default boolean scopeStillAccessible(long[] previous,CancellationSignal signal){
            long[] visible=visibleIds(CAPACITY,signal);
            if(visible==null)return false;
            int at=0;
            for(long id:previous){
                signal.throwIfCanceled();
                while(at<visible.length && visible[at]<id)at++;
                if(at==visible.length || visible[at]!=id)return false;
            }
            return true;
        }
        MediaStoreLookup.Metadata metadata(long id,CancellationSignal signal);
        Bitmap thumbnail(long id,CancellationSignal signal);
        default void timelineBatch(long[] ids,int from,int to,long[] dates,long[] versions,CancellationSignal signal){
            for(int i=from;i<to;i++){
                signal.throwIfCanceled();
                MediaStoreLookup.Metadata item;
                try{item=metadata(ids[i],signal);}catch(MediaScopeChangedException missing){dates[i]=-1;continue;}
                if(item==null){dates[i]=-1;continue;}
                if(item.id!=ids[i])throw new IllegalStateException("metadata identity mismatch");
                dates[i]=item.dateTaken==null?0:item.dateTaken;
                versions[i]=item.mediaVersion;
            }
        }
    }
    /** Test seam for synthetic data only; not a device identity authority. */
    abstract static class SyntheticBackend implements Backend { abstract boolean fixtureEnabled(); }
    public static final class Point {
        public final long id,mediaVersion;public final double latitude,longitude;
        Point(long id,double latitude,double longitude,long mediaVersion){this.id=id;this.latitude=latitude;this.longitude=longitude;this.mediaVersion=mediaVersion;}
    }
    /** Contains only indexes; after invalidation it cannot retrieve location data. */
    public static final class Window {
        private final MapDataRepository owner;private final PrimitiveLocationSet data;private final long epoch;
        private final CancellationSignal signal,querySignal;private final long queryEpoch;private final int[] indexes;private final int count;
        Window(MapDataRepository owner,PrimitiveLocationSet data,long epoch,CancellationSignal signal,long queryEpoch,CancellationSignal querySignal,int[] indexes,int count){
            this.owner=owner;this.data=data;this.epoch=epoch;this.signal=signal;this.queryEpoch=queryEpoch;this.querySignal=querySignal;this.indexes=indexes;this.count=count;
        }
        public int size(){synchronized(owner){return owner.currentQuery(epoch,signal,queryEpoch,querySignal)&&owner.cache==data?count:0;}}
        public Point pointAt(int index){
            synchronized(owner){
                if(!owner.currentQuery(epoch,signal,queryEpoch,querySignal)||owner.cache!=data||index<0||index>=count)return null;
                synchronized(data){int at=indexes[index];return new Point(data.idAt(at),data.latitudeAt(at),data.longitudeAt(at),data.versionAt(at));}
            }
        }
        /** Copy a bounded group of primitive values without allocating per-point objects. */
        public boolean copyPoints(int from,int length,long[] ids,long[] versions,double[] latitudes,double[] longitudes){
            if(from<0||length<0||ids==null||versions==null||latitudes==null||longitudes==null
                    ||ids.length<length||versions.length<length||latitudes.length<length||longitudes.length<length)throw new IllegalArgumentException();
            synchronized(owner){
                if(!owner.currentQuery(epoch,signal,queryEpoch,querySignal)||owner.cache!=data||from>count||length>count-from)return false;
                synchronized(data){for(int i=0;i<length;i++){
                    int at=indexes[from+i];ids[i]=data.idAt(at);versions[i]=data.versionAt(at);
                    latitudes[i]=data.latitudeAt(at);longitudes[i]=data.longitudeAt(at);
                }}
                return true;
            }
        }
    }
    private static final int CAPACITY=PrimitiveLocationSet.MAX_POINTS, BATCH=256;
    private final Backend backend;
    private final SyntheticBackend synthetic;
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(1));
    private final ThreadPoolExecutor viewportWorker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(1));
    private final ThreadPoolExecutor mediaWorker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(1));
    private PhotoRequest activePhotoRequest;
    public final class PhotoRequest {
        private final CancellationSignal signal=new CancellationSignal();
        private Runnable task;
        public void cancel(){
            signal.cancel();
            mediaWorker.remove(task);
            synchronized(MapDataRepository.this){
                if(activePhotoRequest==this)activePhotoRequest=null;
            }
        }
    }
    private State state=State.INACTIVE;
    private State lastFailure;
    private String providerFailure;
    private long epoch;
    private CancellationSignal current;
    private PrimitiveLocationSet cache;
    private boolean foreground;
    private final boolean deviceEnabled;
    private long[] scope;
    private long loadMillis, filterMillis;
    private int visibleCount, validCount;
    private int validPhotos,validVideos;
    private long loadStarted;
    private boolean indexing;
    private boolean interruptedIndex;
    private boolean backgroundRefresh,indexRefreshFailed;
    private boolean mediaChangeNotice,mediaChangeNotified,indexDeferred;
    private long indexingTicket;
    private long snapshotRevision;
    private String retryNotice,indexFailure;
    private volatile String indexStage="准备";
    private Runnable pendingQuery;
    private CancellationSignal querySignal;
    private long queryEpoch;
    private MapDataRepository(Backend backend,SyntheticBackend synthetic,boolean enabled){if(backend==null)throw new IllegalArgumentException();this.backend=backend;this.synthetic=synthetic;this.deviceEnabled=enabled;}
    static MapDataRepository forDevice(Context context){return new MapDataRepository(new DeviceBackend(context),null,false);}
    public static MapDataRepository forConfirmedExperiment(Context context, boolean confirmed) {
        return new MapDataRepository(new DeviceBackend(context),null,confirmed && isSupportedDevice(context));
    }
    public static boolean isSupportedDevice(Context context) {
        return (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
            && (BuildConfig.ALL_DEVICES_TEST || "vivo".equalsIgnoreCase(android.os.Build.MANUFACTURER));
    }
    public static boolean isSupportedPersonalRelease(Context context) {
        return BuildConfig.PERSONAL_DEVICE_RELEASE
            && (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)==0
            && (BuildConfig.ALL_DEVICES_TEST || "vivo".equalsIgnoreCase(android.os.Build.MANUFACTURER));
    }
    public static MapDataRepository forConfirmedPersonalRelease(Context context, boolean confirmed) {
        return new MapDataRepository(new DeviceBackend(context),null,confirmed && isSupportedPersonalRelease(context));
    }
    public synchronized String diagnostics() {
        return "身份："+(deviceEnabled?"已确认":"未验证")+" · 状态："+state
            +"\n可见照片 "+visibleCount+" · 有效 GPS "+validCount
            +(backend instanceof DeviceBackend?((DeviceBackend)backend).diagnostics():"")+"\n加载耗时 "+loadMillis+" ms · 区域筛选 "+filterMillis+" ms";
    }
    public synchronized String providerFailureDetails(){return state==State.PROVIDER_INCOMPATIBLE?providerFailure:null;}
    private static String describeProviderFailure(PrimaryPhotoSource.ProviderException failure){
        Throwable cause=failure.getCause();
        String type=cause==null?"未知异常":cause.getClass().getSimpleName();
        if(!type.matches("[A-Za-z0-9_$]{1,80}"))type="未知异常";
        String kind=cause instanceof SecurityException?"访问被拒绝":cause instanceof IllegalArgumentException?"查询字段或参数可能不兼容":"图库接口读取失败";
        String message=cause==null?null:cause.getMessage();
        // Only known fixed messages are safe to display; provider messages may contain personal data.
        String detail="异常信息已隐藏，避免泄露照片信息";
        if("null provider cursor".equals(message)){kind="接口无响应";detail="图库接口返回空结果对象";}
        else if("unexpected or duplicate provider id".equals(message)){kind="照片 ID 异常";detail="图库接口返回了范围外或重复的照片 ID";}
        return "错误类型："+kind+"\n异常："+type+"\n异常信息："+detail;
    }
    /** Token is usable only with this repository and while the current scope is READY. */
    public synchronized long scopeToken(){return foreground && state==State.READY && cache!=null?epoch:-1;}
    public synchronized int visibleCount(){return visibleCount;}
    public synchronized int visibleVideoCount(){return backend instanceof DeviceBackend?((DeviceBackend)backend).videoCount:0;}
    /** The display filter never changes the authorized scope or starts a scan. */
    public synchronized void setMediaMode(int mode){
        if(mode<0||mode>2||!(backend instanceof DeviceBackend))throw new IllegalArgumentException();
        ((DeviceBackend)backend).mode=mode;
        if(querySignal!=null)querySignal.cancel();querySignal=null;queryEpoch++;
    }
    /** Set only before starting a scan; both authorized types share one index. */
    public synchronized void setAuthorizedMedia(boolean photos,boolean videos){
        if(!(backend instanceof DeviceBackend)||(!photos&&!videos))throw new IllegalArgumentException();
        if(state!=State.INACTIVE&&state!=State.IDLE)throw new IllegalStateException("repository must be stopped");
        ((DeviceBackend)backend).scopeMode=(photos?1:0)|(videos?2:0);
    }
    public synchronized boolean includesMedia(boolean video){
        if(!(backend instanceof DeviceBackend))return false;
        DeviceBackend device=(DeviceBackend)backend;
        return device.scopeMode<0?(video?device.mode!=0:device.mode!=2)
                :(device.scopeMode&(video?2:1))!=0;
    }
    public synchronized int validCount(){
        if(!(backend instanceof DeviceBackend))return validCount;
        int mode=((DeviceBackend)backend).mode;
        return mode==0?validPhotos:mode==2?validVideos:validCount;
    }
    public synchronized boolean indexing(){return indexing;}
    public synchronized boolean indexRefreshFailed(){return indexRefreshFailed;}
    public synchronized boolean indexDeferred(){return indexDeferred;}
    public synchronized boolean consumeMediaChangeNotice(){boolean result=mediaChangeNotice;mediaChangeNotice=false;return result;}
    public synchronized boolean needsReconciliation(){return backend instanceof DeviceBackend&&((DeviceBackend)backend).needsReconciliation();}
    public synchronized long snapshotRevision(){return snapshotRevision;}
    public synchronized String indexFailureDetails(){return indexFailure;}
    public synchronized boolean needsPhotoLocationPermission(){
        return backend instanceof DeviceBackend && ((DeviceBackend)backend).needsPhotoLocationPermission();
    }
    public synchronized String indexProgress(){
        return retryNotice!=null?retryNotice:backend instanceof DeviceBackend?((DeviceBackend)backend).indexProgress():null;
    }
    /** The single repository worker serializes clearing with any canceled scan. */
    public boolean clearLocationIndex(Callback<Boolean> callback) {
        if(callback==null)throw new IllegalArgumentException();
        synchronized(this) {
            if(!(backend instanceof DeviceBackend) || state==State.CLOSED)return false;
            try {
                worker.execute(()->{
                    boolean success=true;
                    try {((DeviceBackend)backend).clearIndex();}
                    catch(RuntimeException failure){success=false;}
                    callback.complete(success);
                });
                return true;
            } catch(RejectedExecutionException busy){return false;}
        }
    }
    public boolean discardUnavailableMedia(boolean photos,boolean videos,Callback<Boolean> callback) {
        if(callback==null)throw new IllegalArgumentException();
        if(!photos&&!videos){callback.complete(true);return true;}
        synchronized(this) {
            if(!(backend instanceof DeviceBackend)||state==State.CLOSED)return false;
            try {worker.execute(()->{boolean ok=true;try{((DeviceBackend)backend).removeTypes(photos,videos);}catch(RuntimeException failure){ok=false;}callback.complete(ok);});return true;}
            catch(RejectedExecutionException busy){return false;}
        }
    }
    public synchronized String photoLocationSummary(){
        if(state!=State.READY || cache==null || !(backend instanceof DeviceBackend))return null;
        DeviceBackend device=(DeviceBackend)backend;
        if(device.mode==2)return "当前为视频模式。请切换到“照片”或“全部”后查看照片 GPS 统计。";
        if(indexing)return "位置索引正在核对，统计将在扫描完成后更新。";
        if(device.index!=null)return device.index.photoSummary();
        int validPhotos=0;
        synchronized(cache){for(int i=0;i<cache.size();i++)if(!MediaIdentity.isVideo(cache.idAt(i)))validPhotos++;}
        PrimaryPhotoSource source=device.source;
        return "已授权照片："+(visibleCount-device.videoCount)+" 张\n有有效位置："+validPhotos+" 张\n坐标为空："+source.noGpsCount+" 张\n坐标无效："+source.invalidCount+" 张\n图库未返回记录："+source.missingCount+" 张\n\n未返回记录不代表照片没有 GPS。";
    }
    /** Called from a query callback, on a repository worker. */
    public MediaStoreLookup.Metadata metadataNow(long id) {
        final PrimitiveLocationSet data; final CancellationSignal signal; final long ticket;
        synchronized(this){if(state!=State.READY||cache==null)return null;data=cache;signal=current;ticket=epoch;}
        synchronized(data){if(!data.contains(id))return null;}
        try {
            MediaStoreLookup.Metadata value=backend.metadata(id,signal);
            if(value==null || value.id!=id){if(!MediaIdentity.isVideo(id))failIfCurrent(ticket,signal);return null;}
            return current(ticket,signal)?value:null;
        } catch(android.os.OperationCanceledException canceled){return null;}
          catch(MediaScopeChangedException missing){return null;}
          catch(RuntimeException failure){if(!MediaIdentity.isVideo(id))failIfCurrent(ticket,signal);return null;}
    }
    /** Called only inside a viewport callback; canceled when its viewport becomes stale. */
    public MediaStoreLookup.Metadata[] metadataBatchNow(long[] ids) {
        final PrimitiveLocationSet data;final CancellationSignal signal,query;final long ticket,queryTicket;
        synchronized(this){if(state!=State.READY||cache==null||querySignal==null)return null;data=cache;signal=current;query=querySignal;ticket=epoch;queryTicket=queryEpoch;}
        return metadataBatch(ids,data,signal,query,ticket,queryTicket);
    }
    private MediaStoreLookup.Metadata[] metadataBatch(long[] ids,PrimitiveLocationSet data,
        CancellationSignal signal,CancellationSignal query,long ticket,long queryTicket){
        try {
            synchronized(data){for(long id:ids){query.throwIfCanceled();if(!data.contains(id))throw new IllegalStateException("outside indexed scope");}}
            MediaStoreLookup.Metadata[] result;
            if(backend instanceof DeviceBackend)result=((DeviceBackend)backend).media.lookupBatch(ids,query);
            else {result=new MediaStoreLookup.Metadata[ids.length];for(int i=0;i<ids.length;i++){query.throwIfCanceled();result[i]=backend.metadata(ids[i],query);}}
            for(int i=0;i<ids.length;i++)if(result[i]==null||result[i].id!=ids[i])throw new IllegalStateException("metadata identity mismatch");
            return currentQuery(ticket,signal,queryTicket,query)?result:null;
        } catch(android.os.OperationCanceledException canceled){return null;}
          catch(VideoReadException unavailable){return null;}
          catch(MediaScopeChangedException missing){return null;}
          catch(SecurityException denied){failIfCurrent(ticket,signal,queryTicket,query,State.ACCESS_DENIED);return null;}
          catch(RuntimeException failure){failIfCurrent(ticket,signal,queryTicket,query,State.FAILED);return null;}
    }
    /** Load metadata for a selected cluster, tied to the scope and viewport at submission. */
    public boolean metadataForViewport(final long[] ids,final Callback<MediaStoreLookup.Metadata[]> callback){
        if(ids==null||callback==null||ids.length==0||ids.length>10000)throw new IllegalArgumentException();
        final PrimitiveLocationSet data;final CancellationSignal signal,query;final long ticket,queryTicket;
        synchronized(this){
            if(!foreground||state!=State.READY||cache==null||querySignal==null)return false;
            data=cache;signal=current;query=querySignal;ticket=epoch;queryTicket=queryEpoch;
        }
        try{mediaWorker.execute(()->{
            MediaStoreLookup.Metadata[] result=new MediaStoreLookup.Metadata[ids.length];
            for(int from=0;from<ids.length;from+=512){
                if(!currentQuery(ticket,signal,queryTicket,query)){callback.complete(null);return;}
                int end=Math.min(ids.length,from+512);
                MediaStoreLookup.Metadata[] batch=metadataBatch(Arrays.copyOfRange(ids,from,end),data,signal,query,ticket,queryTicket);
                if(batch==null){callback.complete(null);return;}System.arraycopy(batch,0,result,from,batch.length);
            }
            callback.complete(result);
        });return true;}catch(RejectedExecutionException ignored){return false;}
    }
    /** Reads only the date/version index; the UI constructs photo items by page after validation. */
    public PhotoRequest loadPhotoTimeline(long[] memberIds,Callback<PhotoTimeline> callback){
        if(memberIds==null||memberIds.length==0||memberIds.length>CAPACITY||callback==null)throw new IllegalArgumentException();
        final PrimitiveLocationSet data;
        final long ticket;
        final CancellationSignal scopeSignal;
        synchronized(this){
            if(!foreground||state!=State.READY||cache==null)return null;
            data=cache;ticket=epoch;scopeSignal=current;
        }
        long[] ids=memberIds.clone();
        PhotoRequest request=new PhotoRequest();
        request.task=()->{
            PhotoTimeline result=null;
            try{
                long[] dates=new long[ids.length],versions=new long[ids.length];
                for(int from=0;from<ids.length;from+=512){
                    request.signal.throwIfCanceled();
                    if(!current(ticket,scopeSignal))return;
                    int to=Math.min(from+512,ids.length);
                    synchronized(data){
                        for(int i=from;i<to;i++){
                            if((i>0&&ids[i-1]>=ids[i])||!data.contains(ids[i]))throw new IllegalArgumentException("invalid cluster membership");
                        }
                    }
                    backend.timelineBatch(ids,from,to,dates,versions,request.signal);
                }
                if(current(ticket,scopeSignal)&&!request.signal.isCanceled()){
                    int n=0;for(int i=0;i<ids.length;i++)if(dates[i]>=0){ids[n]=ids[i];dates[n]=dates[i];versions[n]=versions[i];n++;}
                    result=new PhotoTimeline(Arrays.copyOf(ids,n),Arrays.copyOf(dates,n),Arrays.copyOf(versions,n),request.signal);
                }
            }catch(android.os.OperationCanceledException canceled){
                return;
            }catch(VideoReadException unavailable){
                // Keep the verified map available when video metadata cannot be read.
            }catch(MediaScopeChangedException missing){
                // A removed item is refreshed on the next startup; keep the map usable.
            }catch(SecurityException denied){
                if(!request.signal.isCanceled())failIfCurrent(ticket,scopeSignal,0,null,State.ACCESS_DENIED);
            }catch(RuntimeException failed){
                // A failed list read can be retried without discarding a still-valid map.
            }finally{
                synchronized(this){
                    if(activePhotoRequest==request)activePhotoRequest=null;
                }
            }
            if(!request.signal.isCanceled())callback.complete(result!=null&&current(ticket,scopeSignal)?result:null);
        };
        synchronized(this){
            if(!current(ticket,scopeSignal)||activePhotoRequest!=null)return null;
            activePhotoRequest=request;
            try{mediaWorker.execute(request.task);return request;}
            catch(RejectedExecutionException busy){activePhotoRequest=null;return null;}
        }
    }
    /** Suspend display until current visible IDs have been checked. GPS is reused if unchanged. */
    public void resumeWithoutScopeCheck(final Callback<State> callback){
        synchronized(this){
            if(state==State.CLOSED){callback.complete(state);return;}
            if(state==State.READY&&cache!=null&&scope!=null){
                foreground=true;querySignal=new CancellationSignal();queryEpoch++;
                if(interruptedIndex){
                    interruptedIndex=false;indexing=true;indexingTicket=epoch;
                    final long ticket=epoch;final CancellationSignal signal=current;
                    try{worker.execute(()->loadWork(ticket,signal));}
                    catch(RejectedExecutionException busy){cancelAndRelease(State.FAILED);}
                }
                callback.complete(state);return;
            }
        }
        resumeChecked(callback);
    }
    public synchronized boolean resumePreviewWithoutScopeCheck(long expectedScope){
        if(epoch!=expectedScope||state!=State.READY||cache==null||scope==null)return false;
        foreground=true;querySignal=new CancellationSignal();queryEpoch++;return true;
    }
    public void resumeChecked(final Callback<State> callback) {
        final long[] previousScope; final PrimitiveLocationSet previousCache; final CancellationSignal signal; final long ticket;
        synchronized(this) {
            if (state==State.CLOSED) { callback.complete(state); return; }
            if (state==State.SCOPE_CHANGED) { callback.complete(state); return; }
            if(foreground && (state==State.LOADING || indexing)){callback.complete(state);return;}
            foreground=true;
            if (!deviceEnabled && (synthetic==null || !synthetic.fixtureEnabled())) { state=State.IDENTITY_UNVERIFIED; callback.complete(state); return; }
            if (state!=State.READY || cache==null || scope==null) {
                cancelAndRelease(State.IDLE);
                load();
                callback.complete(state());
                return;
            }
            previousScope=scope; previousCache=cache; signal=current; ticket=epoch; state=State.LOADING;
            if(querySignal!=null)querySignal.cancel(); querySignal=null;queryEpoch++;
            worker.getQueue().clear();viewportWorker.getQueue().clear();mediaWorker.getQueue().clear();pendingQuery=null;
            try { mediaWorker.execute(()->{
                long[] visible=null,retained=null;PrimitiveLocationSet filtered=null;
                boolean verified=false,changed=false;
                try {
                    visible=backend.visibleIds(CAPACITY,signal);
                    if(visible==null)throw new IllegalStateException("visible scope unavailable");
                    retained=intersection(previousScope,visible,signal);
                    changed=!Arrays.equals(previousScope,visible);
                    if(retained.length!=previousScope.length)
                        synchronized(previousCache){filtered=PrimitiveLocationSet.retainedSnapshot(previousCache,retained,signal);}
                    verified=backend.scopeUnchanged(visible,signal);
                    if(verified && backend instanceof DeviceBackend && ((DeviceBackend)backend).index!=null)
                        verified=((DeviceBackend)backend).canResumeInterrupted(signal);
                } catch(RuntimeException ignored) {verified=false;}
                PrimitiveLocationSet old=null;
                synchronized(MapDataRepository.this) {
                    if(!current(ticket,signal)){if(filtered!=null)filtered.close();return;}
                    if(verified) {
                        if(filtered!=null){
                            old=cache;cache=filtered;filtered=null;scope=retained;epoch++;snapshotRevision++;
                            validCount=cache.size();validPhotos=0;validVideos=0;
                            for(int i=0;i<cache.size();i++)if(MediaIdentity.isVideo(cache.idAt(i)))validVideos++;else validPhotos++;
                        }
                        visibleCount=retained.length;
                        if(backend instanceof DeviceBackend){int videos=0;for(long id:retained)if(MediaIdentity.isVideo(id))videos++;((DeviceBackend)backend).videoCount=videos;}
                        if(changed&&!mediaChangeNotified){mediaChangeNotified=true;mediaChangeNotice=true;}
                        if(changed&&interruptedIndex){interruptedIndex=false;indexing=false;indexDeferred=true;}
                        querySignal=new CancellationSignal();queryEpoch++;state=State.READY;
                        if(interruptedIndex) {
                            interruptedIndex=false;indexing=true;indexingTicket=ticket;
                            try {worker.execute(()->loadWork(ticket,signal));}
                            catch(RejectedExecutionException busy){cancelAndRelease(State.FAILED);callback.complete(state);return;}
                        }
                    }else{
                        if(filtered!=null)filtered.close();
                        cancelAndRelease(State.SCOPE_CHANGED);
                    }
                }
                if(old!=null)synchronized(old){old.close();}
                callback.complete(state());
            }); } catch(RejectedExecutionException e) { cancelAndRelease(State.FAILED); callback.complete(state()); }
        }
    }
    private static long[] intersection(long[] previous,long[] visible,CancellationSignal signal){
        long[] result=new long[Math.min(previous.length,visible.length)];int i=0,j=0,n=0;
        while(i<previous.length&&j<visible.length){
            if(((i+j)&1023)==0)signal.throwIfCanceled();
            if(previous[i]<visible[j])i++;else if(previous[i]>visible[j])j++;else{result[n++]=previous[i++];j++;}
        }
        return Arrays.copyOf(result,n);
    }
    /** Preview must not show its snapshot until the exact scope is checked again. */
    public void verifyExistingScope(long expectedScope,final Callback<Boolean> callback) {
        final long[] snapshot; final CancellationSignal signal; final long ticket;
        synchronized(this) {
            if(epoch!=expectedScope||(!deviceEnabled && (synthetic==null || !synthetic.fixtureEnabled()))||state!=State.READY||cache==null||scope==null){callback.complete(false);return;}
            foreground=true; snapshot=scope;signal=current;ticket=epoch;state=State.LOADING;
            try {mediaWorker.execute(()->{
                boolean same=false;try{same=backend.scopeStillAccessible(snapshot,signal);}catch(RuntimeException ignored){}
                synchronized(MapDataRepository.this){if(!current(ticket,signal))return;if(same){querySignal=new CancellationSignal();queryEpoch++;state=State.READY;callback.complete(true);return;}
                    // Keep the snapshot inaccessible until the map filters its scope on return.
                    foreground=false;state=State.READY;if(querySignal!=null)querySignal.cancel();querySignal=null;queryEpoch++;callback.complete(false);}
            });} catch(RejectedExecutionException e){cancelAndRelease(State.FAILED);callback.complete(false);}
        }
    }
    /** A one-photo preview can validate its one visible MediaStore row after the activity handoff. */
    public void verifyPreviewPhoto(long expectedScope,long id,Callback<MediaStoreLookup.Metadata> callback){
        final CancellationSignal signal;
        synchronized(this){
            if(epoch!=expectedScope||state!=State.READY||cache==null||scope==null||Arrays.binarySearch(scope,id)<0){
                callback.complete(null);
                return;
            }
            foreground=true;
            signal=current;
            state=State.LOADING;
            try{
                mediaWorker.execute(()->{
                    MediaStoreLookup.Metadata visible=null;
                    try{
                        signal.throwIfCanceled();
                        visible=backend.metadata(id,signal);
                    }catch(RuntimeException unavailable){}
                    synchronized(MapDataRepository.this){
                        if(!current(expectedScope,signal))return;
                        if(visible==null||visible.id!=id){foreground=false;state=State.READY;if(querySignal!=null)querySignal.cancel();querySignal=null;queryEpoch++;callback.complete(null);return;}
                        // MainActivity rechecks the full scope on return before showing its map.
                        state=State.READY;
                        callback.complete(visible);
                    }
                });
            }catch(RejectedExecutionException busy){
                state=State.READY;
                callback.complete(null);
            }
        }
    }
    public void suspend() {
        CancellationSignal old=null;
        PhotoRequest photo;
        synchronized(this){
            if(state==State.CLOSED)return;
            if(indexing)interruptedIndex=true;
            photo=activePhotoRequest;activePhotoRequest=null;
            foreground=false;
            if(querySignal!=null)querySignal.cancel();querySignal=null;queryEpoch++;
            worker.getQueue().clear();viewportWorker.getQueue().clear();mediaWorker.getQueue().clear();pendingQuery=null;
            if(cache!=null && scope!=null && (state==State.READY || state==State.LOADING)){
                // Invalidate any running scope verification without invalidating the snapshot token.
                old=current;current=new CancellationSignal();state=State.READY;
            }else{cancelAndRelease(State.INACTIVE);}
        }
        if(photo!=null)photo.cancel();
        if(old!=null)old.cancel();
    }
    public void stopAndClear(){background();}
    public void start(){foreground();}
    static MapDataRepository forSyntheticFixture(SyntheticBackend source){return new MapDataRepository(source,source,false);}
    public synchronized State state(){return state;}
    /** Returning to foreground invalidates old data and begins a fresh scope check. */
    void foreground(){
        State blocked;
        synchronized(this){if(state==State.CLOSED)throw new IllegalStateException();foreground=true;blocked=lastFailure;}
        cancelAndRelease(blocked==null?State.IDLE:blocked);
        if(blocked==null)load();
    }
    private void cancelAndRelease(State next) {
        CancellationSignal previous,previousQuery;PrimitiveLocationSet old;
        PhotoRequest photo;
        synchronized(this){
            if(state==State.CLOSED)return;
            photo=activePhotoRequest;activePhotoRequest=null;
            epoch++;queryEpoch++;previous=current;current=null;previousQuery=querySignal;querySignal=null;old=cache;cache=null;scope=null;
            state=(next==State.IDLE&&!foreground)?State.INACTIVE:next;worker.getQueue().clear();viewportWorker.getQueue().clear();mediaWorker.getQueue().clear();pendingQuery=null;
        }
        if(photo!=null)photo.cancel();
        if(previous!=null)previous.cancel();
        if(previousQuery!=null)previousQuery.cancel();
        if(old!=null)synchronized(old){old.close();}
    }
    void background(){synchronized(this){foreground=false;}cancelAndRelease(State.INACTIVE);}
    void clear(){State next;synchronized(this){next=foreground?State.IDLE:State.INACTIVE;}cancelAndRelease(next);}
    void cancel(){clear();}
    @Override public void close(){
        synchronized(this){if(state==State.CLOSED)return;foreground=false;providerFailure=null;}
        cancelAndRelease(State.CLOSED);
        try{worker.execute(()->{if(backend instanceof DeviceBackend)((DeviceBackend)backend).closeIndex();});}
        catch(RejectedExecutionException ignored){}
        worker.shutdown();
        viewportWorker.shutdownNow();
        mediaWorker.shutdownNow();
    }
    private synchronized boolean current(long expected,CancellationSignal signal){return foreground && state!=State.CLOSED && epoch==expected && current==signal && !signal.isCanceled();}
    private void failIfCurrent(long expected,CancellationSignal signal){
        failIfCurrent(expected,signal,0,null,State.FAILED);
    }
    private void failIfCurrent(long expected,CancellationSignal signal,long expectedQuery,CancellationSignal query,State failure){
        CancellationSignal old,oldQuery;PrimitiveLocationSet previous;
        synchronized(this){
            if(query==null ? !current(expected,signal) : !currentQuery(expected,signal,expectedQuery,query))return;
            epoch++;queryEpoch++;old=current;oldQuery=querySignal;current=null;querySignal=null;
            previous=cache;cache=null;scope=null;state=failure;lastFailure=failure;worker.getQueue().clear();viewportWorker.getQueue().clear();mediaWorker.getQueue().clear();pendingQuery=null;
        }
        if(old!=null)old.cancel();if(oldQuery!=null)oldQuery.cancel();
        if(previous!=null)synchronized(previous){previous.close();}
    }
    private synchronized boolean currentQuery(long expected,CancellationSignal signal,long expectedQuery,CancellationSignal query){
        return current(expected,signal) && queryEpoch==expectedQuery && querySignal==query && !query.isCanceled();
    }
    /** Reconcile after a media notification while retaining the current map. */
    public synchronized boolean refreshInBackground(){
        if(!foreground||state!=State.READY||cache==null||current==null||indexing)return false;
        final long ticket=epoch;final CancellationSignal signal=current;
        backgroundRefresh=true;indexRefreshFailed=false;indexFailure=null;retryNotice=null;
        indexing=true;indexingTicket=ticket;loadStarted=android.os.SystemClock.elapsedRealtime();
        try{worker.execute(()->loadWork(ticket,signal));return true;}
        catch(RejectedExecutionException busy){indexing=false;backgroundRefresh=false;return false;}
    }
    /** Duplicate loads are coalesced. False means rejected or identity not verified. */
    boolean load() {
        final long ticket;final CancellationSignal signal,previous,previousQuery;final PrimitiveLocationSet old;
        synchronized(this){
            if(!foreground || state==State.CLOSED)return false;
            if(state==State.LOADING)return true;
            lastFailure=null;providerFailure=null;indexFailure=null;retryNotice=null;
            if(!deviceEnabled && (synthetic==null || !synthetic.fixtureEnabled())){
                // A fixture-only gate never enables the unverified vendor device backend.
                epoch++;queryEpoch++;previous=current;previousQuery=querySignal;current=null;querySignal=null;
                old=cache;cache=null;state=State.IDENTITY_UNVERIFIED;worker.getQueue().clear();viewportWorker.getQueue().clear();mediaWorker.getQueue().clear();pendingQuery=null;
                ticket=-1;signal=null;
            } else {
                epoch++;queryEpoch++;previous=current;previousQuery=querySignal;querySignal=null;
                old=cache;cache=null;worker.getQueue().clear();viewportWorker.getQueue().clear();mediaWorker.getQueue().clear();pendingQuery=null;
                ticket=epoch;signal=new CancellationSignal();current=signal;state=State.LOADING;loadStarted=android.os.SystemClock.elapsedRealtime();
                indexing=true;indexingTicket=ticket;interruptedIndex=false;indexDeferred=false;mediaChangeNotice=false;mediaChangeNotified=false;backgroundRefresh=false;indexRefreshFailed=false;
            }
        }
        if(previous!=null)previous.cancel();if(previousQuery!=null)previousQuery.cancel();
        if(old!=null)synchronized(old){old.close();}
        if(signal==null)return false;
        synchronized(this){
            if(!current(ticket,signal))return false;
            try {worker.execute(new Runnable(){public void run(){loadWork(ticket,signal);}});return true;}
            catch(RejectedExecutionException ex){if(epoch==ticket){state=State.FAILED;lastFailure=State.FAILED;indexing=false;}return false;}
        }
    }
    private void loadWork(long ticket,CancellationSignal signal) {
        try {
            for(int attempt=0;attempt<3;attempt++) {
                try {
                    synchronized(this){if(current(ticket,signal))retryNotice=null;}
                    loadAttempt(ticket,signal);return;
                } catch(android.os.OperationCanceledException canceled){return;}
                  catch(PrimaryPhotoSource.UnsupportedVolumeException failure){failIfCurrent(ticket,signal,0,null,State.VOLUME_UNSUPPORTED);return;}
                  catch(PrimaryPhotoSource.CapacityException failure){failIfCurrent(ticket,signal,0,null,State.CAPACITY_EXCEEDED);return;}
                  catch(PrimaryPhotoSource.ProviderException failure){synchronized(this){if(current(ticket,signal))providerFailure=describeProviderFailure(failure);}failIfCurrent(ticket,signal,0,null,State.PROVIDER_INCOMPATIBLE);return;}
                  catch(SecurityException failure){failIfCurrent(ticket,signal,0,null,State.ACCESS_DENIED);return;}
                  catch(RuntimeException failure){
                    synchronized(this){
                        if(!current(ticket,signal))return;
                        String type=failure.getClass().getSimpleName();
                        if(!type.matches("[A-Za-z0-9_$]{1,80}"))type="Unknown";
                        indexFailure=failure instanceof MediaScopeChangedException
                                ?"阶段："+indexStage+" · "+failure.getMessage()
                                :"阶段："+indexStage+" · 错误类型："+type;
                    }
                    if(attempt==2){
                        synchronized(this){if(current(ticket,signal)&&backgroundRefresh&&cache!=null){indexRefreshFailed=true;return;}}
                        failIfCurrent(ticket,signal,0,null,failure instanceof MediaScopeChangedException?State.SCOPE_CHANGED:State.FAILED);
                        return;
                    }
                    discardSnapshotForRetry(ticket,signal,attempt+1);
                    pauseForRetry(signal,attempt==0?300:900);
                }
            }
        } catch(android.os.OperationCanceledException ignored) {
        } finally {synchronized(this){if(indexingTicket==ticket&&(current==signal||current==null)){indexing=false;retryNotice=null;backgroundRefresh=false;}}}
    }
    private void loadAttempt(long ticket,CancellationSignal signal) {
        PrimitiveLocationSet candidate=null,cached=null;
        try {
            DeviceBackend device=backend instanceof DeviceBackend?(DeviceBackend)backend:null;
            if(device!=null && !hasSnapshot(ticket,signal)){
                indexStage="读取本地索引";
                PrimitiveLocationSet startup=device.loadStartupCache(signal);
                if(startup!=null){
                    try{
                        long[] startupIds=new long[startup.size()];int videos=0;
                        for(int i=0;i<startupIds.length;i++){signal.throwIfCanceled();startupIds[i]=startup.idAt(i);if(MediaIdentity.isVideo(startupIds[i]))videos++;}
                        device.videoCount=videos;
                        if(publishSnapshot(ticket,signal,startupIds,startup)){
                            startup=null;
                            synchronized(this){if(current(ticket,signal))backgroundRefresh=true;}
                        }else startup=null;
                    }finally{if(startup!=null)startup.close();}
                }
            }
            indexStage="读取授权范围";
            if(backend instanceof DeviceBackend)((DeviceBackend)backend).source.resetCounts();
            long[] ids=backend.visibleIds(CAPACITY,signal);signal.throwIfCanceled();
            if(ids==null)throw new IllegalStateException("invalid scope");
            if(ids.length>CAPACITY)throw new PrimaryPhotoSource.CapacityException();
            for(int i=0;i<ids.length;i++)if(ids[i]<0 || (i>0 && ids[i]<=ids[i-1]))throw new IllegalStateException("invalid identities");
            PrimitiveLocationSet prior;
            synchronized(this){prior=current(ticket,signal)?cache:null;}
            if(prior!=null){
                PrimitiveLocationSet authorized=null;boolean alreadyContained;
                synchronized(prior){
                    signal.throwIfCanceled();alreadyContained=prior.entirelyWithin(ids,signal);
                    if(!alreadyContained)authorized=PrimitiveLocationSet.retainedSnapshot(prior,ids,signal);
                }
                if(alreadyContained){synchronized(this){if(current(ticket,signal)&&cache==prior){scope=ids;visibleCount=ids.length;}}}
                else publishSnapshot(ticket,signal,ids,authorized);
            }
            if(device!=null){
                indexStage="读取本地索引";
                device.beginIndex(ids,signal);
                cached=device.loadCachedProgress(ids,signal,(partial,processedCount)->{
                    PrimitiveLocationSet result=null,previous;
                    try{
                        device.verifyCached(signal);
                        synchronized(this){previous=backgroundRefresh&&current(ticket,signal)?cache:null;}
                        if(previous==null&&partial.size()==0)return;
                        if(previous!=null){
                            synchronized(previous){signal.throwIfCanceled();result=PrimitiveLocationSet.mergedSnapshot(partial,previous,ids,processedCount,signal);}
                        }else result=PrimitiveLocationSet.mergedSnapshot(partial,null,ids,processedCount,signal);
                        publishSnapshot(ticket,signal,ids,result);
                    }catch(RuntimeException failure){if(result!=null)result.close();throw failure;}
                });
                if(cached!=null){
                    device.verifyCached(signal);
                    if(publishSnapshot(ticket,signal,ids,cached))cached=null;
                }
            }
            candidate=new PrimitiveLocationSet(ids.length);
            long lastPublished=0;
            for(int from=0;from<ids.length;from+=BATCH){
                signal.throwIfCanceled();int end=Math.min(ids.length,from+BATCH);
                indexStage="同步媒体位置";
                backend.appendBatch(ids,from,end,candidate,signal);
                long now=android.os.SystemClock.elapsedRealtime();
                if(device!=null && end<ids.length && (lastPublished==0 || now-lastPublished>=5000)
                        && (candidate.size()>0 || hasSnapshot(ticket,signal))) {
                    indexStage="核对授权范围";
                    device.verifyCached(signal);
                    PrimitiveLocationSet snapshot=makeProgressSnapshot(ticket,signal,candidate,ids,end);
                    if(snapshot!=null)publishSnapshot(ticket,signal,ids,snapshot);
                    lastPublished=android.os.SystemClock.elapsedRealtime();
                }
                if(end<ids.length){
                    int delay=backend.batchPauseMillis();if(delay<0 || delay>5000)throw new IllegalStateException("invalid batch pause");
                    pauseForRetry(signal,delay);
                }
            }
            signal.throwIfCanceled();indexStage="核对授权范围";
            if(!backend.scopeUnchanged(ids,signal))throw new MediaScopeChangedException();
            if(device!=null){indexStage="完成索引";device.finishIndex(signal);}
            candidate.seal();
            for(int i=0;i<candidate.size();i++){
                if((i&255)==0)signal.throwIfCanceled();
                if(Arrays.binarySearch(ids,candidate.idAt(i))<0)throw new IllegalStateException("location outside visible scope");
            }
            if(publishSnapshot(ticket,signal,ids,candidate)){
                candidate=null;
                synchronized(this){loadMillis=android.os.SystemClock.elapsedRealtime()-loadStarted;indexFailure=null;}
            }
        } finally {
            if(cached!=null)cached.close();
            if(candidate!=null)candidate.close();
        }
    }
    private synchronized boolean hasSnapshot(long ticket,CancellationSignal signal){return current(ticket,signal)&&cache!=null;}
    private PrimitiveLocationSet makeProgressSnapshot(long ticket,CancellationSignal signal,PrimitiveLocationSet candidate,long[] ids,int processedCount){
        PrimitiveLocationSet previous;
        synchronized(this){if(!current(ticket,signal))return null;previous=cache;}
        if(previous==null)return PrimitiveLocationSet.mergedSnapshot(candidate,null,ids,processedCount,signal);
        synchronized(previous){signal.throwIfCanceled();return PrimitiveLocationSet.mergedSnapshot(candidate,previous,ids,processedCount,signal);}
    }
    /** Takes ownership only when accepted; a rejected snapshot is closed here. */
    private boolean publishSnapshot(long ticket,CancellationSignal signal,long[] ids,PrimitiveLocationSet snapshot){
        int photos=0,videos=0;
        int visibleAt=0;
        try{
            for(int i=0;i<snapshot.size();i++){
                if((i&1023)==0)signal.throwIfCanceled();
                long id=snapshot.idAt(i);while(visibleAt<ids.length&&ids[visibleAt]<id)visibleAt++;
                if(visibleAt==ids.length||ids[visibleAt]!=id)throw new IllegalStateException("location outside visible scope");
                if(MediaIdentity.isVideo(id))videos++;else photos++;
            }
        }catch(RuntimeException failure){snapshot.close();throw failure;}
        PrimitiveLocationSet previous=null;CancellationSignal previousQuery=null;boolean accepted=false;
        synchronized(this){if(current(ticket,signal)){
            previous=cache;previousQuery=querySignal;querySignal=null;queryEpoch++;
            cache=snapshot;scope=ids;visibleCount=ids.length;validCount=snapshot.size();validPhotos=photos;validVideos=videos;snapshotRevision++;
            state=State.READY;accepted=true;
        }}
        if(previousQuery!=null)previousQuery.cancel();
        if(previous!=null)synchronized(previous){previous.close();}
        if(!accepted)snapshot.close();
        return accepted;
    }
    private void discardSnapshotForRetry(long ticket,CancellationSignal signal,int attempt){
        PrimitiveLocationSet previous;CancellationSignal previousQuery;
        synchronized(this){
            if(!current(ticket,signal))throw new android.os.OperationCanceledException();
            if(backgroundRefresh&&cache!=null){retryNotice="图库暂时不可用，正在自动重试 "+attempt+"/2";return;}
            previous=cache;cache=null;scope=null;previousQuery=querySignal;querySignal=null;queryEpoch++;
            state=State.LOADING;retryNotice="图库暂时不可用，正在自动重试 "+attempt+"/2";snapshotRevision++;
        }
        if(previousQuery!=null)previousQuery.cancel();
        if(previous!=null)synchronized(previous){previous.close();}
    }
    private static void pauseForRetry(CancellationSignal signal,int millis) {
        long until=android.os.SystemClock.elapsedRealtime()+millis;
        while(true){
            signal.throwIfCanceled();long remaining=until-android.os.SystemClock.elapsedRealtime();if(remaining<=0)return;
            android.os.SystemClock.sleep(Math.min(100,remaining));
        }
    }
    /** Results are experimental only; callers must discard them on every lifecycle/scope change. */
    public boolean query(final double south,final double north,final double west,final double east,final Callback<Window> callback) {
        if(callback==null)throw new IllegalArgumentException();
        final PrimitiveLocationSet data;final long ticket,queryTicket;final CancellationSignal signal,localQuery,previous;final int mediaMode;
        synchronized(this){
            if(!foreground||state!=State.READY||cache==null)return false;
            data=cache;ticket=epoch;signal=current;previous=querySignal;localQuery=new CancellationSignal();querySignal=localQuery;queryTicket=++queryEpoch;
            mediaMode=backend instanceof DeviceBackend?((DeviceBackend)backend).mode:1;
            if(pendingQuery!=null)viewportWorker.remove(pendingQuery);pendingQuery=null;
        }
        if(previous!=null)previous.cancel();
        final Runnable task=new Runnable(){public void run(){
            synchronized(MapDataRepository.this){if(pendingQuery==this)pendingQuery=null;}
            long queryStarted=android.os.SystemClock.elapsedRealtime();
            Window result=null;
            try {
                synchronized(data){
                    localQuery.throwIfCanceled();int[] indexes=data.queryIndexes(south,north,west,east,localQuery);
                    if(mediaMode!=1){
                        int n=0;for(int index:indexes){localQuery.throwIfCanceled();if(MediaIdentity.isVideo(data.idAt(index))==(mediaMode==2))indexes[n++]=index;}
                        indexes=Arrays.copyOf(indexes,n);
                    }
                    localQuery.throwIfCanceled();
                    result=new Window(MapDataRepository.this,data,ticket,signal,queryTicket,localQuery,indexes,indexes.length);
                }
            } catch(android.os.OperationCanceledException ignored) {return;}
              catch(RuntimeException failure){if(currentQuery(ticket,signal,queryTicket,localQuery))callback.complete(null);return;}
            if(currentQuery(ticket,signal,queryTicket,localQuery)){synchronized(MapDataRepository.this){filterMillis=android.os.SystemClock.elapsedRealtime()-queryStarted;}callback.complete(result);}
        }};
        synchronized(this){
            if(!currentQuery(ticket,signal,queryTicket,localQuery))return false;
            pendingQuery=task;
            try {viewportWorker.execute(task);return true;}catch(RejectedExecutionException e){if(pendingQuery==task)pendingQuery=null;return false;}
        }
    }
    boolean metadata(final long id,final Callback<MediaStoreLookup.Metadata> callback){
        if(callback==null)throw new IllegalArgumentException();
        final long ticket;final CancellationSignal signal;final PrimitiveLocationSet data;
        synchronized(this){if(!foreground||state!=State.READY||cache==null)return false;ticket=epoch;signal=current;data=cache;}
        try {mediaWorker.execute(new Runnable(){public void run(){
            try {boolean present;synchronized(data){present=data.contains(id);}if(!present){if(current(ticket,signal))callback.complete(null);return;}MediaStoreLookup.Metadata result=backend.metadata(id,signal);if(result!=null && result.id!=id){if(!MediaIdentity.isVideo(id))failIfCurrent(ticket,signal);else if(current(ticket,signal))callback.complete(null);return;}if(current(ticket,signal))callback.complete(result);}
            catch(android.os.OperationCanceledException ignored) { }
            catch(RuntimeException failure){if(MediaIdentity.isVideo(id)){if(current(ticket,signal))callback.complete(null);}else failIfCurrent(ticket,signal);}
        }});return true;}catch(RejectedExecutionException e){return false;}
    }
    boolean thumbnail(final long id,final Callback<Bitmap> callback){
        if(callback==null)throw new IllegalArgumentException();
        final long ticket;final CancellationSignal signal;final PrimitiveLocationSet data;
        synchronized(this){if(!foreground||state!=State.READY||cache==null)return false;ticket=epoch;signal=current;data=cache;}
        try {mediaWorker.execute(new Runnable(){public void run(){
            Bitmap result=null;
            try {boolean present;synchronized(data){present=data.contains(id);}if(!present){if(current(ticket,signal))callback.complete(null);return;}result=backend.thumbnail(id,signal);if(current(ticket,signal)){callback.complete(result);result=null;}}
            catch(android.os.OperationCanceledException ignored) { }
            catch(RuntimeException failure){if(MediaIdentity.isVideo(id)){if(current(ticket,signal))callback.complete(null);}else failIfCurrent(ticket,signal);}
            finally {if(result!=null)result.recycle();}
        }});return true;}catch(RejectedExecutionException e){return false;}
    }
    static final class DeviceBackend implements Backend {
        private final PrimaryPhotoSource source;private final PrimaryVideoSource video;private final MediaStoreLookup media;private final IndexBackend index;
        private volatile int mode,videoCount,scopeMode=-1;private volatile boolean videoEnumerated;
        DeviceBackend(Context context){source=new PrimaryPhotoSource(context);video=new PrimaryVideoSource(context);media=new MediaStoreLookup(context);IndexFactory factory=indexFactory;index=factory==null?null:factory.create(context,source,video);}
        void beginIndex(long[] ids,CancellationSignal signal){if(index!=null)index.begin(ids,signal);}
        PrimitiveLocationSet loadStartupCache(CancellationSignal signal){return index==null?null:index.loadStartupCache(includePhotos(),includeVideos(),signal);}
        PrimitiveLocationSet loadCached(long[] ids,CancellationSignal signal){return index==null?null:index.loadCached(ids,signal);}
        PrimitiveLocationSet loadCachedProgress(long[] ids,CancellationSignal signal,CacheProgress partial){return index==null?null:index.loadCachedProgress(ids,signal,partial);}
        void verifyCached(CancellationSignal signal){if(index!=null)index.verifyCached(signal);}
        boolean canResumeInterrupted(CancellationSignal signal){return index!=null&&index.canResumeInterrupted(signal);}
        void finishIndex(CancellationSignal signal){if(index!=null)index.finish(includePhotos(),includeVideos()&&videoEnumerated,signal);}
        private boolean includePhotos(){return scopeMode<0?mode!=2:(scopeMode&1)!=0;}
        private boolean includeVideos(){return scopeMode<0?mode!=0:(scopeMode&2)!=0;}
        boolean needsPhotoLocationPermission(){return index!=null&&index.needsPhotoLocationPermission();}
        String indexProgress(){return index==null?null:index.progress();}
        boolean needsReconciliation(){return index!=null&&index.needsReconciliation();}
        void clearIndex(){if(index!=null)index.clear();}
        void removeTypes(boolean photos,boolean videos){if(index!=null)index.removeTypes(photos,videos);}
        void closeIndex(){if(index!=null)index.close();}
        // This backend is deliberately unreachable until a vendor identity contract is verified.
        String diagnostics(){return "\n本次 Provider：无 GPS "+source.noGpsCount+" · 无效坐标 "+source.invalidCount+" · 缺失 "+source.missingCount;}
        public int batchPauseMillis(){return 0;}
        public long[] visibleIds(int capacity,CancellationSignal signal){
            long[] photos=includePhotos()?source.visibleIds(capacity,signal):new long[0];
            if(!includeVideos()){videoCount=0;videoEnumerated=false;return photos;}
            long[] videos;
            try {videos=video.visibleIds(capacity-photos.length,signal);videoEnumerated=true;}
            catch(android.os.OperationCanceledException canceled){throw canceled;}
            catch(PrimaryPhotoSource.CapacityException exceeded){throw exceeded;}
            catch(RuntimeException unavailable){signal.throwIfCanceled();videoEnumerated=false;videos=new long[0];}
            videoCount=videos.length;
            long[] both=Arrays.copyOf(photos,photos.length+videos.length);
            System.arraycopy(videos,0,both,photos.length,videos.length);return both;
        }
        public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet output,CancellationSignal signal){
            if(index!=null){index.appendBatch(ids,from,to,output,signal);return;}
            int split=from;while(split<to&&!MediaIdentity.isVideo(ids[split]))split++;
            if(split>from)source.appendBatch(ids,from,split,output,signal);
            for(int start=split;start<to;start+=512){
                try {video.appendBatch(ids,start,Math.min(to,start+512),output,signal);}
                catch(android.os.OperationCanceledException canceled){throw canceled;}
                catch(RuntimeException unavailable){signal.throwIfCanceled();}
            }
        }
        public boolean scopeUnchanged(long[] ids,CancellationSignal signal){return source.primaryOnly() && Arrays.equals(ids,visibleIds(CAPACITY,signal));}
        public MediaStoreLookup.Metadata metadata(long id,CancellationSignal signal){return media.lookup(id,signal);}
        public Bitmap thumbnail(long id,CancellationSignal signal){return media.thumbnail(id,signal);}
        @Override public void timelineBatch(long[] ids,int from,int to,long[] dates,long[] versions,CancellationSignal signal){
            media.lookupTimelineBatch(ids,from,to,dates,versions,signal);
        }
    }
}
