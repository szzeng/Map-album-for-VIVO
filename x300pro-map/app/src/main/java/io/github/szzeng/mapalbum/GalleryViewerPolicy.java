package io.github.szzeng.mapalbum;

/** Avoid native viewer failures for very large media groups. */
final class GalleryViewerPolicy {
    private static final int LARGE_MEDIA_COUNT=50_000;
    private GalleryViewerPolicy(){}

    static boolean useInternalViewer(int mediaMode,int count){
        return count>=LARGE_MEDIA_COUNT;
    }
}
