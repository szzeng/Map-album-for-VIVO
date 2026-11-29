package io.github.szzeng.mapalbum;

import java.util.ArrayList;
import java.util.function.IntToLongFunction;

/** Validates an entire ordered queue before any native viewer is launched. */
final class NativeGalleryQueue {
    final ArrayList<Integer> ids;
    final boolean hasPhotos,hasVideos;
    final long selectedKey;

    private NativeGalleryQueue(ArrayList<Integer> ids,boolean photos,boolean videos,long selectedKey){
        this.ids=ids;hasPhotos=photos;hasVideos=videos;this.selectedKey=selectedKey;
    }

    static NativeGalleryQueue create(int count,int index,IntToLongFunction keyAt){
        if(count<1||index<0||index>=count||keyAt==null)return null;
        ArrayList<Integer> ids=new ArrayList<>(count);
        boolean photos=false,videos=false;
        long selectedKey=-1;
        for(int i=0;i<count;i++){
            long key=keyAt.applyAsLong(i);
            if(i==index)selectedKey=key;
            if(key<0)return null;
            long id=MediaIdentity.id(key);
            if(id>Integer.MAX_VALUE)return null;
            boolean video=MediaIdentity.isVideo(key);
            videos|=video;photos|=!video;
            ids.add((int)id);
        }
        return new NativeGalleryQueue(ids,photos,videos,selectedKey);
    }

    String entryMimeType(){return hasVideos&&!hasPhotos?"video/mp4":"image/jpeg";}
}
