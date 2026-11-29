package io.github.szzeng.mapalbum;

public final class GalleryViewerPolicyTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(!GalleryViewerPolicy.useInternalViewer(1,54_999));
        check(GalleryViewerPolicy.useInternalViewer(1,55_000));
        check(GalleryViewerPolicy.useInternalViewer(1,100_000));
        check(!GalleryViewerPolicy.useInternalViewer(0,100_000));
        check(!GalleryViewerPolicy.useInternalViewer(2,100_000));
        System.out.println("GalleryViewerPolicyTest passed");
    }
}
