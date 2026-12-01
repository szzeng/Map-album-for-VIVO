package io.github.szzeng.mapalbum;

public final class GalleryViewerPolicyTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(!GalleryViewerPolicy.useInternalViewer(1));
        check(!GalleryViewerPolicy.useInternalViewer(2158));
        check(!GalleryViewerPolicy.useInternalViewer(49_999));
        check(GalleryViewerPolicy.useInternalViewer(50_000));
        check(GalleryViewerPolicy.useInternalViewer(100_000));
        System.out.println("GalleryViewerPolicyTest passed");
    }
}
