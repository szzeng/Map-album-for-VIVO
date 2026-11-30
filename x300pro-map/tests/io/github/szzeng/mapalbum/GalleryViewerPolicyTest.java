package io.github.szzeng.mapalbum;

public final class GalleryViewerPolicyTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        for(int mode=0;mode<=2;mode++){
            check(!GalleryViewerPolicy.useInternalViewer(mode,49_999));
            check(GalleryViewerPolicy.useInternalViewer(mode,50_000));
            check(GalleryViewerPolicy.useInternalViewer(mode,100_000));
        }
        System.out.println("GalleryViewerPolicyTest passed");
    }
}
