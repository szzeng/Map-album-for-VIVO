package io.github.szzeng.mapalbum;

public final class NativeGalleryQueueTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        long[] keys={MediaIdentity.photo(81),MediaIdentity.video(4144),MediaIdentity.photo(95)};
        NativeGalleryQueue q=NativeGalleryQueue.create(keys.length,1,i->keys[i]);
        check(q!=null&&q.ids.equals(java.util.Arrays.asList(81,4144,95)));
        check(q.selectedKey==keys[1]);
        int[] calls={0};
        NativeGalleryQueue once=NativeGalleryQueue.create(1,0,i->{calls[0]++;return calls[0]==1?MediaIdentity.video(42):MediaIdentity.photo(99);});
        check(calls[0]==1&&once.selectedKey==MediaIdentity.video(42)&&once.ids.get(0)==42);
        check(q.hasPhotos&&q.hasVideos&&q.entryMimeType().equals("image/jpeg"));
        check(NativeGalleryQueue.create(1,0,i->MediaIdentity.video(1)).entryMimeType().equals("video/mp4"));
        check(NativeGalleryQueue.create(1,0,i->MediaIdentity.photo(Integer.MAX_VALUE))!=null);
        check(NativeGalleryQueue.create(1,0,i->MediaIdentity.video((long)Integer.MAX_VALUE+1))==null);
        check(NativeGalleryQueue.create(4096,4095,i->i)!=null);
        check(NativeGalleryQueue.create(128,127,i->i)!=null);
        check(NativeGalleryQueue.create(2,2,i->1)==null);
        check(NativeGalleryQueue.create(1,0,i->-1)==null);
        System.out.println("NativeGalleryQueueTest passed");
    }
}
