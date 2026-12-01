package io.github.szzeng.mapalbum;

/** Keep grouped browsing in the app unless explicitly testing the vivo queue. */
final class GalleryViewerPolicy {
    private static final int LARGE_MEDIA_COUNT=50_000;
    private GalleryViewerPolicy(){}

    static boolean useInternalViewer(int count, boolean nativeQueueExperiment){
        if (nativeQueueExperiment) return count >= LARGE_MEDIA_COUNT;
        return count > 1;
    }
}
