package io.github.szzeng.mapalbum;

/** Timing and size limits for opening a map group in the vivo gallery. */
final class GalleryViewerPolicy {
    private static final int LARGE_MEDIA_COUNT=50_000;
    private static final long QUEUE_SETTLE_MILLIS = 500;
    private GalleryViewerPolicy(){}

    static boolean useInternalViewer(int count) {
        return count >= LARGE_MEDIA_COUNT;
    }

    static long nativeOpenDelayMillis(long queueAgeMillis) {
        if (queueAgeMillis < 0) return 0;
        return Math.max(0, QUEUE_SETTLE_MILLIS - queueAgeMillis);
    }
}
