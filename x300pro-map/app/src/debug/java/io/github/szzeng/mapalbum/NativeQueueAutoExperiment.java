package io.github.szzeng.mapalbum;

import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;

/** Debug-only candidate; two activities do not imply a ready callback. */
final class NativeQueueAutoExperiment {
    static boolean launch(Activity activity,long[] keys,int target){
        try{
            NativeGalleryQueue warm=NativeGalleryQueue.create(keys.length,0,i->keys[i]);
            NativeGalleryQueue chosen=NativeGalleryQueue.create(keys.length,target,i->keys[i]);
            if(warm==null||chosen==null||warm.hasVideos||chosen.hasVideos||!warm.ids.equals(chosen.ids))return false;
            Intent first=intent(warm,0),second=intent(chosen,target);
            first.addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY|Intent.FLAG_ACTIVITY_NO_ANIMATION);
            NativeQueueDiagnostics.captureIntent(activity,first,keys.length,0);
            NativeQueueDiagnostics.captureIntent(activity,second,keys.length,target);
            activity.startActivities(new Intent[]{first,second});
            return true;
        }catch(RuntimeException failure){return false;}
    }
    private static Intent intent(NativeGalleryQueue q,int index){
        Uri collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri uri=ContentUris.withAppendedId(collection,MediaIdentity.id(q.selectedKey));
        Intent intent=new Intent(Intent.ACTION_VIEW);
        intent.setClassName("com.vivo.gallery","com.android.gallery3d.app.Gallery");
        intent.setDataAndType(uri,q.entryMimeType());
        intent.putExtra("local_file_custom_flag",true);
        intent.putIntegerArrayListExtra("local_file_custom_id_list",q.ids);
        intent.putExtra("local_file_custom_index",index);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }
}
