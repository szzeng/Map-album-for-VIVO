package io.github.szzeng.mapalbum;

/** Size limit for opening a map group in the vivo gallery. */
final class GalleryViewerPolicy {
    private static final int LARGE_MEDIA_COUNT=50_000;
    private GalleryViewerPolicy(){}

    static boolean useInternalViewer(int count) {
        return count >= LARGE_MEDIA_COUNT;
    }
}
