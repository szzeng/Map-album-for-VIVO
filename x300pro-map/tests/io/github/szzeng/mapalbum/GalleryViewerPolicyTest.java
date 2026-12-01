package io.github.szzeng.mapalbum;

public final class GalleryViewerPolicyTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(!GalleryViewerPolicy.useInternalViewer(1,false));
        check(GalleryViewerPolicy.useInternalViewer(2,false));
        check(GalleryViewerPolicy.useInternalViewer(2158,false));
        check(GalleryViewerPolicy.useInternalViewer(100_000,false));
        check(!GalleryViewerPolicy.useInternalViewer(2158,true));
        check(!GalleryViewerPolicy.useInternalViewer(49_999,true));
        check(GalleryViewerPolicy.useInternalViewer(50_000,true));
        System.out.println("GalleryViewerPolicyTest passed");
    }
}
