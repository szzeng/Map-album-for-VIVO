package org.example.map002probe;

/** Per-media-type provider health and deterministic fallback decisions. */
final class GpsSourceRouter {
    static final int PROVIDER_GPS=0, PROVIDER_NO_GPS=1, PROVIDER_INVALID=2,
            PROVIDER_MISSING=3, PROVIDER_UNAVAILABLE=4;
    static final long RETRY_DELAY_MS=15 * 60 * 1000L;
    private long photoRetryAfter,videoRetryAfter;
    boolean shouldProbe(boolean video,long now) {
        return now >= (video ? videoRetryAfter : photoRetryAfter);
    }
    void unavailable(boolean video,long now) {
        long next=now>Long.MAX_VALUE-RETRY_DELAY_MS ? Long.MAX_VALUE : now+RETRY_DELAY_MS;
        if(video)videoRetryAfter=next;else photoRetryAfter=next;
    }
    void recovered(boolean video) {if(video)videoRetryAfter=0;else photoRetryAfter=0;}
    long retryAfter(boolean video) {return video ? videoRetryAfter : photoRetryAfter;}
    void restore(boolean video,long value) {if(video)videoRetryAfter=value;else photoRetryAfter=value;}
    static boolean needsFallback(int providerStatus) {
        switch(providerStatus) {
            case PROVIDER_GPS: case PROVIDER_NO_GPS: return false;
            case PROVIDER_INVALID: case PROVIDER_MISSING: case PROVIDER_UNAVAILABLE: return true;
            default: throw new IllegalArgumentException("unknown provider status");
        }
    }
    /** Previous must refer to the same media fingerprint, never an edited or replaced file. */
    static GpsResult choose(int providerStatus,GpsResult provider,GpsResult fallback,GpsResult previous) {
        if(providerStatus==PROVIDER_GPS) {
            if(provider==null || provider.status!=LocationIndexStore.HAS_GPS
                    || provider.source!=LocationIndexStore.VIVO_PROVIDER)throw new IllegalArgumentException();
            return provider;
        }
        if(previous!=null && previous.status==LocationIndexStore.HAS_GPS
                && previous.source!=LocationIndexStore.VIVO_PROVIDER)return previous;
        if(providerStatus==PROVIDER_NO_GPS)
            return GpsResult.status(LocationIndexStore.NO_GPS,LocationIndexStore.VIVO_PROVIDER);
        if(!needsFallback(providerStatus) || fallback==null)throw new IllegalArgumentException();
        return fallback;
    }
}
