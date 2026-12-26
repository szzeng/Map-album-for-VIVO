package org.example.map002probe;
public final class MediaSyncPolicyTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args) {
        MediaSyncPolicy.Fingerprint a=new MediaSyncPolicy.Fingerprint(100,20,1,2,"image/jpeg");
        MediaSyncPolicy.Fingerprint edited=new MediaSyncPolicy.Fingerprint(100,20,1,3,"image/jpeg");
        check(!a.matches(edited,true) && a.matches(edited,false));
        check(MediaSyncPolicy.requiresRebuild("a","b") && !MediaSyncPolicy.requiresRebuild("a","a"));
        check(MediaSyncPolicy.decide(a,a,true,1,1,LocationIndexStore.HAS_GPS,LocationIndexStore.ANDROID_EXIF,0,10,false)==MediaSyncPolicy.REUSE);
        check(MediaSyncPolicy.decide(a,a,true,1,1,LocationIndexStore.HAS_GPS,LocationIndexStore.ANDROID_EXIF,0,10,true)==MediaSyncPolicy.RECHECK_PROVIDER);
        check(MediaSyncPolicy.decide(a,a,true,1,1,LocationIndexStore.NO_GPS,LocationIndexStore.ANDROID_EXIF,0,10,true)==MediaSyncPolicy.RECHECK_PROVIDER);
        check(MediaSyncPolicy.decide(a,edited,true,1,1,LocationIndexStore.NO_GPS,1,0,10,false)==MediaSyncPolicy.PROCESS);
        check(MediaSyncPolicy.decide(a,a,true,1,1,LocationIndexStore.RETRYABLE,1,50,10,false)==MediaSyncPolicy.REUSE);
        check(MediaSyncPolicy.decide(a,a,true,1,1,LocationIndexStore.RETRYABLE,1,50,50,false)==MediaSyncPolicy.PROCESS);
        check(MediaSyncPolicy.decide(a,a,true,1,2,LocationIndexStore.NO_GPS,1,0,10,false)==MediaSyncPolicy.PROCESS);
        System.out.println("MediaSyncPolicyTest passed");
    }
}
