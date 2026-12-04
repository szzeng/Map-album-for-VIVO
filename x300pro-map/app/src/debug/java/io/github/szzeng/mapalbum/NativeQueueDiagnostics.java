package io.github.szzeng.mapalbum;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Locale;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Opt-in by installation of the isolated experiment package. No media data is read. */
final class NativeQueueDiagnostics {
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor();
    private static boolean enabled(){return "io.github.szzeng.mapalbum.experiment".equals(BuildConfig.APPLICATION_ID)||BuildConfig.EMPTY_QUEUE_RESET;}
    static void captureClick(Context context, GalleryPhotoList list, int index, Uri bound, Uri thumbnail,
                             long elapsed, long viewportAge, long queueAge) {
        if(!enabled()||list==null)return;
        Context app=context.getApplicationContext();long time=System.currentTimeMillis();
        WORKER.execute(()->{try{
            JSONArray entries=new JSONArray();MessageDigest hash=MessageDigest.getInstance("SHA-256");int videos=0;
            HashSet<Long> photos=new HashSet<>(),videoIds=new HashSet<>();
            for(int i=0;i<list.size();i++){
                long key=list.mediaKeyAt(i);boolean video=MediaIdentity.isVideo(key);long id=MediaIdentity.id(key);if(video){videos++;videoIds.add(id);}else photos.add(id);
                String identity=(video?"video:":"photo:")+id;hash.update((identity+"\n").getBytes(StandardCharsets.UTF_8));
                JSONObject item=new JSONObject();item.put("type",video?"video":"photo");item.put("id",id);item.put("identity",identity);entries.put(item);
            }
            photos.retainAll(videoIds);ArrayList<Long> collisions=new ArrayList<>(photos);java.util.Collections.sort(collisions);
            JSONObject record=new JSONObject();record.put("event","map_cell_click");record.put("time",time);record.put("ordered_media",entries);record.put("sha256_identity_lines",hex(hash.digest()));record.put("count",list.size());record.put("photos",list.size()-videos);record.put("videos",videos);record.put("cross_type_duplicate_ids",new JSONArray(collisions));record.put("index",index);record.put("bound_uri",bound==null?JSONObject.NULL:bound.toString());record.put("thumbnail_source_uri",thumbnail==null?JSONObject.NULL:thumbnail.toString());record.put("thumbnail_source_basis","URI requested by thumbnail loader; provider output identity is not independently verified");
            if(index>=0&&index<list.size()){long key=list.mediaKeyAt(index);record.put("index_identity",(MediaIdentity.isVideo(key)?"video:":"photo:")+MediaIdentity.id(key));}
            record.put("elapsed_realtime_ms", elapsed);
            record.put("viewport_age_ms", viewportAge);
            record.put("queue_age_ms", queueAge);
            append(app,record);
        }catch(Exception e){Log.e("MapAlbumDiagnostics","Could not record map selection",e);}});
    }
    static void captureIntent(Context context,Intent intent,int count,int index){
        if(!enabled())return;
        Context app=context.getApplicationContext();long time=System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        int intentIndex = intent.getIntExtra("local_file_custom_index", -1);
        Uri data=intent.getData();String mime=intent.getType();String component=intent.getComponent()==null?"":intent.getComponent().flattenToString();
        ArrayList<Integer> ids=intent.getIntegerArrayListExtra("local_file_custom_id_list");
        boolean flag=intent.getBooleanExtra("local_file_custom_flag",false),thumb=intent.hasExtra("thumbnail_data"),stream=intent.hasExtra(Intent.EXTRA_STREAM),clip=intent.getClipData()!=null,grant=(intent.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0;
        WORKER.execute(()->{try{JSONObject o=new JSONObject();o.put("event","map_native_launch_attempt");o.put("time",time);o.put("action",Intent.ACTION_VIEW);o.put("component",component);o.put("selected_uri",data==null?JSONObject.NULL:data.toString());o.put("count",count);o.put("index",index);o.put("mime",mime);o.put("local_file_custom_flag",flag);o.put("local_file_custom_id_list",ids==null?JSONObject.NULL:new JSONArray(ids));o.put("thumbnail_data",thumb);o.put("extra_stream",stream);o.put("clip_data",clip);o.put("read_uri_grant",grant);
            o.put("elapsed_realtime_ms", elapsed);
            o.put("intent_index", intentIndex);
            append(app,o);
        }catch(Exception e){Log.e("MapAlbumDiagnostics","Could not record native intent",e);}});
    }
    static synchronized void append(Context c,JSONObject record)throws IOException{try(FileOutputStream f=new FileOutputStream(new File(c.getFilesDir(),"native-queue-experiment.jsonl"),true)){f.write((record.toString()+"\n").getBytes(StandardCharsets.UTF_8));}}
    static synchronized void export(Context c,Uri destination)throws IOException{try(InputStream in=new FileInputStream(new File(c.getFilesDir(),"native-queue-experiment.jsonl"));OutputStream out=c.getContentResolver().openOutputStream(destination)){if(out==null)throw new IOException("No output stream");byte[] bytes=new byte[8192];int n;while((n=in.read(bytes))!=-1)out.write(bytes,0,n);}}
    private static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(Locale.ROOT,"%02x",b&255));return s.toString();}
}
