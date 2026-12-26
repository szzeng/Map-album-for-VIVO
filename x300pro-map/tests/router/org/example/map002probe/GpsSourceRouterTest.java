package org.example.map002probe;
public final class GpsSourceRouterTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args) {
        GpsSourceRouter router=new GpsSourceRouter();
        router.unavailable(false,1000);
        check(!router.shouldProbe(false,1001) && router.shouldProbe(true,1001));
        check(router.shouldProbe(false,1000+GpsSourceRouter.RETRY_DELAY_MS));
        router.unavailable(true,1000);
        router.recovered(false);
        check(router.shouldProbe(false,1001) && !router.shouldProbe(true,1001));
        check(!GpsSourceRouter.needsFallback(GpsSourceRouter.PROVIDER_NO_GPS));
        check(GpsSourceRouter.needsFallback(GpsSourceRouter.PROVIDER_MISSING));
        check(GpsSourceRouter.needsFallback(GpsSourceRouter.PROVIDER_INVALID));
        GpsResult previous=GpsResult.coordinates(LocationIndexStore.ANDROID_EXIF,31,121);
        GpsResult provider=GpsResult.coordinates(LocationIndexStore.VIVO_PROVIDER,32,120);
        check(GpsSourceRouter.choose(GpsSourceRouter.PROVIDER_GPS,provider,null,previous)==provider);
        check(GpsSourceRouter.choose(GpsSourceRouter.PROVIDER_NO_GPS,null,null,previous)==previous);
        check(GpsSourceRouter.choose(GpsSourceRouter.PROVIDER_NO_GPS,null,null,null).status==LocationIndexStore.NO_GPS);
        check(GpsSourceRouter.choose(GpsSourceRouter.PROVIDER_UNAVAILABLE,null,previous,null)==previous);
        check(GpsResult.coordinates(1,91,0).status==LocationIndexStore.INVALID_GPS);
        System.out.println("GpsSourceRouterTest passed");
    }
}
