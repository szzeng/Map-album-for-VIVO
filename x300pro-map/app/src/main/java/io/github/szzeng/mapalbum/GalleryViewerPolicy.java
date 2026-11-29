package io.github.szzeng.mapalbum;

/** Avoid a device-observed native viewer failure for very large all-media groups. */
final class GalleryViewerPolicy {
    private static final int LARGE_ALL_MEDIA_COUNT=55_000;
    private GalleryViewerPolicy(){}

    static boolean useInternalViewer(int mediaMode,int count){
        return mediaMode==1&&count>=LARGE_ALL_MEDIA_COUNT;
    }
}
