package org.example.map002probe;
import android.os.CancellationSignal; import android.graphics.Bitmap; import java.util.concurrent.CountDownLatch; import java.util.concurrent.TimeUnit;
public final class RepositoryLifecycleTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 static void waitState(MapDataRepository r,MapDataRepository.State state)throws Exception{long end=System.currentTimeMillis()+4000;while(r.state()!=state&&System.currentTimeMillis()<end)Thread.sleep(5);check(r.state()==state);}
 static class Backend extends MapDataRepository.SyntheticBackend {
  volatile long[] ids={1,2}; volatile int reads,visibleReads; volatile boolean denied,hold,wrongMetadata,holdVerification,missingMetadata,holdMetadata; volatile CountDownLatch verificationEntered=new CountDownLatch(1), verificationRelease=new CountDownLatch(1); final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
  final CountDownLatch metadataEntered=new CountDownLatch(1),metadataRelease=new CountDownLatch(1);
  boolean fixtureEnabled(){return true;} public int batchPauseMillis(){return 0;}
  public long[] visibleIds(int n,CancellationSignal c){visibleReads++;if(holdVerification){verificationEntered.countDown();try{verificationRelease.await(4,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}}c.throwIfCanceled();if(denied)throw new SecurityException();return ids.clone();}
  public void appendBatch(long[] x,int from,int to,PrimitiveLocationSet out,CancellationSignal c){reads++;entered.countDown();if(hold)try{release.await(4,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}for(int i=from;i<to;i++){c.throwIfCanceled();out.add(x[i],23,113);}}
  public boolean scopeUnchanged(long[] x,CancellationSignal c){if(holdVerification){verificationEntered.countDown();try{verificationRelease.await(4,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}}c.throwIfCanceled();if(denied)throw new SecurityException();return java.util.Arrays.equals(x,ids);}
  public MediaStoreLookup.Metadata metadata(long id,CancellationSignal c){
   if(holdMetadata){
    metadataEntered.countDown();
    try{check(metadataRelease.await(4,TimeUnit.SECONDS));}
    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
    throw new MapDataRepository.MediaScopeChangedException();
   }
   if(missingMetadata)throw new MapDataRepository.MediaScopeChangedException();
   return new MediaStoreLookup.Metadata(wrongMetadata?id+1:id);
  }
  public Bitmap thumbnail(long id,CancellationSignal c){return null;}
 }
 public static void main(String[] args)throws Exception {
  Backend backend=new Backend();MapDataRepository r=MapDataRepository.forSyntheticFixture(backend);r.foreground();waitState(r,MapDataRepository.State.READY);check(backend.reads==1);long originalScope=r.scopeToken();check(originalScope>=0);
  final MapDataRepository.Window[] firstWindow=new MapDataRepository.Window[1];CountDownLatch first=new CountDownLatch(1);r.query(22,24,112,114,w->{firstWindow[0]=w;check(w.size()==2);long[] ids=new long[2],versions=new long[2];double[] lat=new double[2],lon=new double[2];check(w.copyPoints(0,2,ids,versions,lat,lon));check(ids[0]==1&&ids[1]==2&&lat[0]==23&&lon[1]==113);MediaStoreLookup.Metadata[] metadata=r.metadataBatchNow(new long[]{w.pointAt(0).id,w.pointAt(1).id});check(metadata!=null&&metadata.length==2&&metadata[0].id==1&&metadata[1].id==2);first.countDown();});check(first.await(4,TimeUnit.SECONDS));
  CountDownLatch selected=new CountDownLatch(1);final boolean[] selectedOk={false};check(r.metadataForViewport(new long[]{1,2},values->{selectedOk[0]=values!=null&&values.length==2&&values[0].id==1&&values[1].id==2;selected.countDown();}));check(selected.await(4,TimeUnit.SECONDS)&&selectedOk[0]);
  int enumerations=backend.visibleReads;r.suspend();check(!firstWindow[0].copyPoints(0,1,new long[1],new long[1],new double[1],new double[1]));backend.ids=new long[]{1};r.resumeWithoutScopeCheck(v->check(v==MapDataRepository.State.READY));check(backend.visibleReads==enumerations&&r.scopeToken()==originalScope&&r.validCount()==2);backend.ids=new long[]{1,2};
  r.suspend();check(r.scopeToken()==-1);CountDownLatch resumed=new CountDownLatch(1);r.resumeChecked(v->resumed.countDown());check(resumed.await(4,TimeUnit.SECONDS));waitState(r,MapDataRepository.State.READY);check(backend.reads==1&&r.scopeToken()==originalScope);
  r.suspend();backend.holdVerification=true;CountDownLatch stale=new CountDownLatch(1);r.resumeChecked(v->stale.countDown());check(backend.verificationEntered.await(4,TimeUnit.SECONDS));r.suspend();backend.holdVerification=false;CountDownLatch again=new CountDownLatch(1);r.resumeChecked(v->again.countDown());backend.verificationRelease.countDown();check(again.await(4,TimeUnit.SECONDS));check(stale.getCount()==1&&backend.reads==1&&r.scopeToken()==originalScope);
  for(int i=0;i<3;i++){r.suspend();CountDownLatch cycle=new CountDownLatch(1);r.resumeChecked(v->cycle.countDown());check(cycle.await(4,TimeUnit.SECONDS));check(r.scopeToken()==originalScope&&backend.reads==1);}
  r.suspend();backend.ids=new long[]{1,2,3};CountDownLatch added=new CountDownLatch(1);r.resumeChecked(v->added.countDown());check(added.await(4,TimeUnit.SECONDS));waitState(r,MapDataRepository.State.READY);check(backend.reads==1&&r.visibleCount()==2&&r.scopeToken()==originalScope);
  r.suspend();backend.ids=new long[]{1};CountDownLatch changed=new CountDownLatch(1);r.resumeChecked(v->changed.countDown());check(changed.await(4,TimeUnit.SECONDS));waitState(r,MapDataRepository.State.READY);check(backend.reads==1&&r.visibleCount()==1&&r.validCount()==1&&r.scopeToken()!=originalScope);
  long changedScope=r.scopeToken();
  r.suspend();backend.ids=new long[]{2};CountDownLatch preview=new CountDownLatch(1);final boolean[] accepted={true};r.verifyExistingScope(changedScope,v->{accepted[0]=v;preview.countDown();});check(preview.await(4,TimeUnit.SECONDS));check(!accepted[0]&&r.scopeToken()<0);CountDownLatch afterPreview=new CountDownLatch(1);r.resumeChecked(v->afterPreview.countDown());check(afterPreview.await(4,TimeUnit.SECONDS));check(r.state()==MapDataRepository.State.READY&&r.validCount()==0);r.close();
  Backend revoke=new Backend();MapDataRepository revoked=MapDataRepository.forSyntheticFixture(revoke);revoked.foreground();waitState(revoked,MapDataRepository.State.READY);revoked.suspend();revoke.denied=true;CountDownLatch revokedCheck=new CountDownLatch(1);revoked.resumeChecked(v->revokedCheck.countDown());check(revokedCheck.await(4,TimeUnit.SECONDS));waitState(revoked,MapDataRepository.State.SCOPE_CHANGED);check(revoked.scopeToken()<0);revoked.close();
  android.content.Context release=new android.content.Context();MapDataRepository blocked=MapDataRepository.forConfirmedExperiment(release,true);blocked.resumeChecked(v->{});check(blocked.state()==MapDataRepository.State.IDENTITY_UNVERIFIED);blocked.close();
  android.content.Context debug=new android.content.Context(){@Override public android.content.pm.ApplicationInfo getApplicationInfo(){android.content.pm.ApplicationInfo info=new android.content.pm.ApplicationInfo();info.flags=android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE;return info;}};
  check(MapDataRepository.isSupportedDevice(debug));
  android.os.Build.MODEL="OTHER";android.os.Build.DEVICE="OTHER";check(MapDataRepository.isSupportedDevice(debug));check(MapDataRepository.isSupportedPersonalRelease(release)==false);android.os.Build.MANUFACTURER="other";check(!MapDataRepository.isSupportedDevice(debug));MapDataRepository wrong=MapDataRepository.forConfirmedExperiment(debug,true);wrong.resumeChecked(v->{});check(wrong.state()==MapDataRepository.State.IDENTITY_UNVERIFIED);wrong.close();android.os.Build.MANUFACTURER="vivo";
  MapDataRepository unconfirmed=MapDataRepository.forConfirmedExperiment(debug,false);unconfirmed.resumeChecked(v->{});check(unconfirmed.state()==MapDataRepository.State.IDENTITY_UNVERIFIED);unconfirmed.close();
  check(!MapDataRepository.isSupportedPersonalRelease(release));
  io.github.szzeng.mapalbum.BuildConfig.PERSONAL_DEVICE_RELEASE=true;
  check(MapDataRepository.isSupportedPersonalRelease(release));check(!MapDataRepository.isSupportedPersonalRelease(debug));
  MapDataRepository personal=MapDataRepository.forConfirmedPersonalRelease(release,true);personal.foreground();waitState(personal,MapDataRepository.State.READY);personal.close();
  MapDataRepository personalUnconfirmed=MapDataRepository.forConfirmedPersonalRelease(release,false);personalUnconfirmed.resumeChecked(v->{});check(personalUnconfirmed.state()==MapDataRepository.State.IDENTITY_UNVERIFIED);personalUnconfirmed.close();
  check(MapDataRepository.isSupportedPersonalRelease(release));android.os.Build.MANUFACTURER="other";check(!MapDataRepository.isSupportedPersonalRelease(release));MapDataRepository personalWrong=MapDataRepository.forConfirmedPersonalRelease(release,true);personalWrong.resumeChecked(v->{});check(personalWrong.state()==MapDataRepository.State.IDENTITY_UNVERIFIED);personalWrong.close();io.github.szzeng.mapalbum.BuildConfig.ALL_DEVICES_TEST=true;check(MapDataRepository.isSupportedDevice(debug));check(MapDataRepository.isSupportedPersonalRelease(release));io.github.szzeng.mapalbum.BuildConfig.ALL_DEVICES_TEST=false;android.os.Build.MANUFACTURER="vivo";
  io.github.szzeng.mapalbum.BuildConfig.PERSONAL_DEVICE_RELEASE=false;MapDataRepository personalFlagOff=MapDataRepository.forConfirmedPersonalRelease(release,true);personalFlagOff.resumeChecked(v->{});check(personalFlagOff.state()==MapDataRepository.State.IDENTITY_UNVERIFIED);personalFlagOff.close();check(MapDataRepository.isSupportedDevice(debug));
  Backend large=new Backend();large.ids=new long[100001];for(int i=0;i<large.ids.length;i++)large.ids[i]=i;MapDataRepository limit=MapDataRepository.forSyntheticFixture(large);limit.foreground();waitState(limit,MapDataRepository.State.READY);check(limit.validCount()==100001);limit.close();
  Backend deny=new Backend();deny.denied=true;MapDataRepository denied=MapDataRepository.forSyntheticFixture(deny);denied.foreground();waitState(denied,MapDataRepository.State.ACCESS_DENIED);check(deny.reads==0);denied.close();
  Backend incompatible=new Backend(){@Override public void appendBatch(long[] x,int from,int to,PrimitiveLocationSet out,CancellationSignal c){throw new PrimaryPhotoSource.ProviderException(new SecurityException("private /storage/photo.jpg"));}};MapDataRepository failedProvider=MapDataRepository.forSyntheticFixture(incompatible);failedProvider.foreground();waitState(failedProvider,MapDataRepository.State.PROVIDER_INCOMPATIBLE);check(failedProvider.scopeToken()<0);String detail=failedProvider.providerFailureDetails();check(detail.contains("SecurityException")&&detail.contains("访问被拒绝")&&!detail.contains("photo.jpg"));failedProvider.stopAndClear();check(failedProvider.providerFailureDetails()==null);failedProvider.close();
  Backend race=new Backend();race.hold=true;MapDataRepository changedDuringLoad=MapDataRepository.forSyntheticFixture(race);changedDuringLoad.foreground();check(race.entered.await(4,TimeUnit.SECONDS));race.ids=new long[]{1};race.release.countDown();waitState(changedDuringLoad,MapDataRepository.State.READY);check(changedDuringLoad.validCount()==1);changedDuringLoad.close();
  Backend changedMetadata=new Backend(){@Override public void appendBatch(long[] x,int from,int to,PrimitiveLocationSet out,CancellationSignal c){throw new MapDataRepository.MediaScopeChangedException("测试范围变化");}};MapDataRepository changedDuringSync=MapDataRepository.forSyntheticFixture(changedMetadata);changedDuringSync.foreground();waitState(changedDuringSync,MapDataRepository.State.SCOPE_CHANGED);check(changedDuringSync.scopeToken()<0);long changedDeadline=System.currentTimeMillis()+1000;while(changedDuringSync.indexing()&&System.currentTimeMillis()<changedDeadline)Thread.sleep(5);check(!changedDuringSync.indexing()&&changedDuringSync.indexFailureDetails().contains("测试范围变化"));changedDuringSync.close();
  Backend flaky=new Backend(){int attempts;@Override public long[] visibleIds(int n,CancellationSignal c){if(attempts++<2)throw new IllegalStateException("transient");return super.visibleIds(n,c);}};MapDataRepository recovered=MapDataRepository.forSyntheticFixture(flaky);recovered.foreground();waitState(recovered,MapDataRepository.State.READY);check(recovered.validCount()==2);recovered.close();
  Backend mismatch=new Backend();mismatch.wrongMetadata=true;MapDataRepository badMetadata=MapDataRepository.forSyntheticFixture(mismatch);badMetadata.foreground();waitState(badMetadata,MapDataRepository.State.READY);CountDownLatch invalidBatch=new CountDownLatch(1);badMetadata.query(22,24,112,114,w->{check(badMetadata.metadataBatchNow(new long[]{1,2})==null);invalidBatch.countDown();});check(invalidBatch.await(4,TimeUnit.SECONDS));check(badMetadata.state()==MapDataRepository.State.FAILED);badMetadata.close();
  checkSelectionCancellationAndRecovery();
  checkMissingTimelineItemIsSkipped();
  checkTimelineCancellationAndOrdering();
  checkVideoFailureIsolation();
  checkVideoMetadataFailure();
  checkMixedMediaScope();
  checkSinglePreviewScope();
  int[] across=ViewportFilter.queryIndexes(new double[]{0,0,0},new double[]{179.5,-179.5,0},3,-1,1,179,-179,new CancellationSignal());
  check(java.util.Arrays.equals(across,new int[]{0,1}));
  PrimitiveLocationSet cachedPoints=new PrimitiveLocationSet(3);cachedPoints.add(1,10,10);cachedPoints.add(2,20,20);cachedPoints.add(3,30,30);cachedPoints.seal();
  PrimitiveLocationSet processedPoints=new PrimitiveLocationSet(3);processedPoints.add(1,11,11);
  PrimitiveLocationSet merged=PrimitiveLocationSet.mergedSnapshot(processedPoints,cachedPoints,3);
  check(merged.size()==2&&merged.idAt(0)==1&&merged.latitudeAt(0)==11&&merged.idAt(1)==3);
  merged.close();processedPoints.close();cachedPoints.close();
  long video=io.github.szzeng.mapalbum.MediaIdentity.video(1);
  PrimitiveLocationSet oldMixed=new PrimitiveLocationSet(6);for(long id:new long[]{1,2,3,4,5,video})oldMixed.add(id,10,10);oldMixed.seal();
  PrimitiveLocationSet verified=new PrimitiveLocationSet(1);verified.add(1,20,20);verified.seal();
  long[] authorized={1,2,3,5,video};
  PrimitiveLocationSet safe=PrimitiveLocationSet.mergedSnapshot(verified,oldMixed,authorized,2,new CancellationSignal());
  check(safe.size()==4&&safe.idAt(0)==1&&safe.latitudeAt(0)==20&&safe.idAt(1)==3&&safe.idAt(2)==5&&safe.idAt(3)==video);
  safe.close();verified.close();oldMixed.close();
  PrimitiveLocationSet sparse=new PrimitiveLocationSet(1_000_000);
  java.lang.reflect.Field capacityField=PrimitiveLocationSet.class.getDeclaredField("ids");capacityField.setAccessible(true);
  check(((long[])capacityField.get(sparse)).length<=256);
  for(int i=0;i<10000;i++)sparse.add(i,23,113);
  sparse.seal();check(sparse.size()==10000&&sparse.idAt(9999)==9999);
  try{sparse.add(10000,23,113);throw new AssertionError();}catch(IllegalStateException expected){}
  sparse.close();check(capacityField.get(sparse)==null);
  System.out.println("RepositoryLifecycleTest: passed");
 }
 private static void checkMissingTimelineItemIsSkipped()throws Exception{
  Backend source=new Backend(){@Override public MediaStoreLookup.Metadata metadata(long id,CancellationSignal signal){if(id==2)throw new MapDataRepository.MediaScopeChangedException();return new MediaStoreLookup.Metadata(id);}};
  try(MapDataRepository repository=MapDataRepository.forSyntheticFixture(source)){
   repository.foreground();waitState(repository,MapDataRepository.State.READY);CountDownLatch done=new CountDownLatch(1);
   check(repository.loadPhotoTimeline(new long[]{1,2},timeline->{check(timeline!=null&&timeline.order(false).size()==1&&timeline.order(false).idAt(0)==1);done.countDown();})!=null);
   check(done.await(4,TimeUnit.SECONDS));check(repository.state()==MapDataRepository.State.READY);
  }
 }
 private static void checkVideoFailureIsolation(){
  long photo=io.github.szzeng.mapalbum.MediaIdentity.photo(7),video=io.github.szzeng.mapalbum.MediaIdentity.video(7);
  PrimaryPhotoSource.ids=new long[]{photo};PrimaryVideoSource.ids=new long[]{video};
  MapDataRepository.DeviceBackend backend=new MapDataRepository.DeviceBackend(new android.content.Context());
  try{
   java.lang.reflect.Field mode=MapDataRepository.DeviceBackend.class.getDeclaredField("mode");mode.setAccessible(true);mode.setInt(backend,1);
   CancellationSignal signal=new CancellationSignal();
   PrimaryVideoSource.listFailure=new SecurityException();
   check(java.util.Arrays.equals(backend.visibleIds(10,signal),new long[]{photo}));
   PrimaryVideoSource.listFailure=new IllegalStateException();
   check(java.util.Arrays.equals(backend.visibleIds(10,signal),new long[]{photo}));
   PrimaryVideoSource.listFailure=null;
   long[] ids=backend.visibleIds(10,signal);check(ids.length==2);
   PrimaryVideoSource.batchFailure=new PrimaryPhotoSource.ProviderException(new SecurityException("private /storage/photo.jpg"));
   PrimitiveLocationSet output=new PrimitiveLocationSet(2);backend.appendBatch(ids,0,2,output,signal);output.seal();
   check(output.size()==1&&output.idAt(0)==photo);output.close();
   signal.cancel();try{backend.visibleIds(10,signal);throw new AssertionError();}catch(android.os.OperationCanceledException expected){}
  }catch(ReflectiveOperationException e){throw new AssertionError(e);}
  finally{PrimaryPhotoSource.ids=new long[0];PrimaryVideoSource.ids=new long[0];PrimaryVideoSource.listFailure=null;PrimaryVideoSource.batchFailure=null;}
 }
 private static void checkVideoMetadataFailure()throws Exception {
  long photo=io.github.szzeng.mapalbum.MediaIdentity.photo(7),video=io.github.szzeng.mapalbum.MediaIdentity.video(7);
  Backend source=new Backend(){@Override public void timelineBatch(long[] ids,int from,int to,long[] dates,long[] versions,CancellationSignal signal){throw new MapDataRepository.VideoReadException(new SecurityException());}};
  source.ids=new long[]{photo,video};
  try(MapDataRepository repository=MapDataRepository.forSyntheticFixture(source)){
   repository.foreground();waitState(repository,MapDataRepository.State.READY);
   CountDownLatch done=new CountDownLatch(1);
   check(repository.loadPhotoTimeline(source.ids,result->{check(result==null);done.countDown();})!=null);
   check(done.await(4,TimeUnit.SECONDS));check(repository.state()==MapDataRepository.State.READY&&repository.validCount()==2);
  }
 }
 private static void checkMixedMediaScope()throws Exception {
  long photo=io.github.szzeng.mapalbum.MediaIdentity.photo(7),video=io.github.szzeng.mapalbum.MediaIdentity.video(7);
  Backend source=new Backend();source.ids=new long[]{photo,video};
  try(MapDataRepository repository=MapDataRepository.forSyntheticFixture(source)){
   repository.foreground();waitState(repository,MapDataRepository.State.READY);
   long scope=repository.scopeToken();CountDownLatch viewport=new CountDownLatch(1);
   check(repository.query(22,24,112,114,window->{check(window.size()==2&&window.pointAt(0).id==photo&&window.pointAt(1).id==video);viewport.countDown();}));
   check(viewport.await(4,TimeUnit.SECONDS));
   CountDownLatch timeline=new CountDownLatch(1);
   check(repository.loadPhotoTimeline(source.ids,result->{check(result!=null&&result.order(false).size()==2);timeline.countDown();})!=null);
   check(timeline.await(4,TimeUnit.SECONDS));
   repository.suspend();source.ids=new long[]{photo};CountDownLatch resumed=new CountDownLatch(1);
   repository.resumeChecked(state->resumed.countDown());check(resumed.await(4,TimeUnit.SECONDS));
   waitState(repository,MapDataRepository.State.READY);check(repository.validCount()==1);
  }
 }
 private static void checkSinglePreviewScope()throws Exception {
  java.util.concurrent.atomic.AtomicInteger fullChecks=new java.util.concurrent.atomic.AtomicInteger();
  java.util.concurrent.atomic.AtomicInteger itemChecks=new java.util.concurrent.atomic.AtomicInteger();
  Backend source=new Backend(){
   @Override public boolean scopeUnchanged(long[] ids,CancellationSignal signal){
    fullChecks.incrementAndGet();
    return super.scopeUnchanged(ids,signal);
   }
   @Override public MediaStoreLookup.Metadata metadata(long id,CancellationSignal signal){
    itemChecks.incrementAndGet();
    signal.throwIfCanceled();
    return java.util.Arrays.binarySearch(ids,id)<0?null:super.metadata(id,signal);
   }
  };
  try(MapDataRepository repository=MapDataRepository.forSyntheticFixture(source)){
   repository.foreground();
   waitState(repository,MapDataRepository.State.READY);
   long scope=repository.scopeToken();
   int before=fullChecks.get();
   repository.suspend();
   source.ids=new long[]{2};
   CountDownLatch visible=new CountDownLatch(1);
   repository.verifyPreviewPhoto(scope,2,item->{check(item!=null&&item.id==2);visible.countDown();});
   check(visible.await(4,TimeUnit.SECONDS));
   check(itemChecks.get()==1&&fullChecks.get()==before);

   repository.suspend();
   repository.verifyPreviewPhoto(scope+1,2,item->check(item==null));
   repository.verifyPreviewPhoto(scope,3,item->check(item==null));
   check(itemChecks.get()==1&&repository.scopeToken()==-1);

   repository.stopAndClear();repository.resumeChecked(v->{});
   long deadline=System.currentTimeMillis()+4000;
   while(repository.scopeToken()==scope||repository.scopeToken()<0){
    check(System.currentTimeMillis()<deadline);
    Thread.sleep(5);
   }
   check(repository.visibleCount()==1&&fullChecks.get()>before);
   long updatedScope=repository.scopeToken();
   repository.suspend();
   source.ids=new long[]{};
   CountDownLatch missing=new CountDownLatch(1);
   repository.verifyPreviewPhoto(updatedScope,2,item->{check(item==null);missing.countDown();});
   check(missing.await(4,TimeUnit.SECONDS));
   check(repository.scopeToken()<0&&itemChecks.get()==2);
  }
 }
 private static void checkTimelineCancellationAndOrdering()throws Exception {
  CountDownLatch timelineEntered=new CountDownLatch(1), observedCancel=new CountDownLatch(1);
  java.util.concurrent.atomic.AtomicBoolean block=new java.util.concurrent.atomic.AtomicBoolean(true);
  Backend source=new Backend(){
   @Override public void timelineBatch(long[] ids,int from,int to,long[] dates,long[] versions,CancellationSignal signal){
    if(block.getAndSet(false)){
     timelineEntered.countDown();
     long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
     while(!signal.isCanceled()&&System.nanoTime()<end)java.util.concurrent.locks.LockSupport.parkNanos(100_000);
     check(signal.isCanceled());
     observedCancel.countDown();
     signal.throwIfCanceled();
    }
    for(int i=from;i<to;i++){
     dates[i]=i%5==0?0:1_700_000_000_000L+(i%3)*86_400_000L;
     versions[i]=i+7;
    }
   }
  };
  source.ids=new long[10017];
  for(int i=0;i<source.ids.length;i++)source.ids[i]=i+1;
  try(MapDataRepository repository=MapDataRepository.forSyntheticFixture(source)){
   repository.foreground();
   waitState(repository,MapDataRepository.State.READY);
   long scope=repository.scopeToken();
   CountDownLatch staleResult=new CountDownLatch(1);
   MapDataRepository.PhotoRequest stale=repository.loadPhotoTimeline(source.ids,ignored->staleResult.countDown());
   check(stale!=null&&timelineEntered.await(4,TimeUnit.SECONDS));
   stale.cancel();
   check(observedCancel.await(4,TimeUnit.SECONDS));

   CountDownLatch finished=new CountDownLatch(1);
   PhotoTimeline[] result=new PhotoTimeline[1];
   check(repository.loadPhotoTimeline(source.ids,timeline->{result[0]=timeline;finished.countDown();})!=null);
   check(finished.await(4,TimeUnit.SECONDS)&&result[0]!=null);
   check(staleResult.getCount()==1&&repository.scopeToken()==scope);
   for(boolean oldest:new boolean[]{false,true}){
    PhotoTimeline.Order order=result[0].order(oldest);
    boolean[] seen=new boolean[source.ids.length];
    check(order.size()==seen.length);
    long precedingDate=0,precedingId=0;
    for(int i=0;i<order.size();i++){
     long id=order.idAt(i),date=order.dateAt(i);
     check(!seen[(int)id-1]&&order.versionAt(i)==id+6);
     seen[(int)id-1]=true;
     if(i>0){
      if(date==precedingDate)check(id>precedingId);
      else check(precedingDate!=0&&(date==0||(oldest?date>precedingDate:date<precedingDate)));
     }
     precedingDate=date;
     precedingId=id;
    }
    check(order.days().size()==4&&order.days().get(3).date==null);
   }
  }
 }
 private static void checkSelectionCancellationAndRecovery()throws Exception {
  Backend source=new Backend();
  try(MapDataRepository repository=MapDataRepository.forSyntheticFixture(source)){
   repository.foreground();
   waitState(repository,MapDataRepository.State.READY);
   long scope=repository.scopeToken();
   CountDownLatch firstViewport=new CountDownLatch(1);
   check(repository.query(22,24,112,114,w->firstViewport.countDown()));
   check(firstViewport.await(4,TimeUnit.SECONDS));

   source.holdMetadata=true;
   CountDownLatch canceled=new CountDownLatch(1), nextViewport=new CountDownLatch(1);
   check(repository.metadataForViewport(new long[]{2},items->{check(items==null);canceled.countDown();}));
   check(source.metadataEntered.await(4,TimeUnit.SECONDS));
   check(repository.query(21,25,111,115,w->nextViewport.countDown()));
   source.metadataRelease.countDown();
   check(canceled.await(4,TimeUnit.SECONDS)&&nextViewport.await(4,TimeUnit.SECONDS));
   check(repository.scopeToken()==scope);

   source.holdMetadata=false;
   source.missingMetadata=true;
   CountDownLatch missing=new CountDownLatch(1);
   check(repository.metadataForViewport(new long[]{2},items->{check(items==null);missing.countDown();}));
   check(missing.await(4,TimeUnit.SECONDS));
   check(repository.state()==MapDataRepository.State.READY&&repository.scopeToken()==scope);
   source.missingMetadata=false;
   source.ids=new long[]{1};
   repository.stopAndClear();repository.resumeChecked(v->{});
   waitState(repository,MapDataRepository.State.READY);
   check(repository.scopeToken()!=scope&&repository.visibleCount()==1);
  }
 }
}
