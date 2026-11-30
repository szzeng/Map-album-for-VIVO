package io.github.szzeng.mapalbum;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;

/** Standalone, opt-in experiment; all media access is read-only. */
public final class NativeQueueExperimentActivity extends Activity {
    private final ArrayList<Item> all=new ArrayList<>(), queue=new ArrayList<>();
    private final java.util.concurrent.ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout root; private TextView status; private EditText uriIndex,index,observation; private ListView list; private boolean showingQueue;
    private File logFile;
    static final class Item {
        final long id, date, modified, added; final boolean video; final Uri uri;
        Item(long id,boolean video,long date,long modified,long added){this.id=id;this.video=video;this.date=date;this.modified=modified;this.added=added;uri=ContentUris.withAppendedId(video?MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY):MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),id);}
        String key(){return (video?"video:":"photo:")+id;}
        long effective(){return date>0?date:modified>0?modified*1000:added>0?added*1000:0;}
    }
    @Override public void onCreate(Bundle b){super.onCreate(b);logFile=new File(getFilesDir(),"native-queue-experiment.jsonl"); render();}
    private Button button(String s,Runnable action){Button b=new Button(this);b.setText(s);b.setOnClickListener(v->action.run());return b;}
    private void render(){
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);setContentView(root);
        status=new TextView(this);root.addView(status); updateStatus();
        LinearLayout actions=new LinearLayout(this);root.addView(actions);
        actions.addView(button("授权并读取",this::permissions));actions.addView(button("媒体/队列",()->{showingQueue=!showingQueue;refresh();}));actions.addView(button("导出",this::export));
        root.addView(button("恢复上次实验队列",this::restoreLastQueue));
        LinearLayout positions=new LinearLayout(this);root.addView(positions);
        uriIndex=new EditText(this);uriIndex.setSingleLine();uriIndex.setInputType(2);uriIndex.setHint("URI序号(从0)");positions.addView(uriIndex,new LinearLayout.LayoutParams(0,-2,1));
        index=new EditText(this);index.setSingleLine();index.setInputType(2);index.setHint("index(从0)");positions.addView(index,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout runs=new LinearLayout(this);root.addView(runs);
        for(String group:new String[]{"A","B","C","D"})runs.addView(button(group,()->launch(group)),new LinearLayout.LayoutParams(0,-2,1));
        observation=new EditText(this);observation.setSingleLine();observation.setHint("返回后记录组别、显示位置和左右滑动身份");root.addView(observation);
        root.addView(button("保存观察",()->{try{JSONObject o=new JSONObject();o.put("event","manual_observation");o.put("time",System.currentTimeMillis());o.put("text",observation.getText().toString());append(o);observation.setText("");toast("已保存观察");}catch(Exception e){toast("保存失败");}}));
        list=new ListView(this);root.addView(list,new LinearLayout.LayoutParams(-1,0,1));refresh();
    }
    private void updateStatus(){status.setText((showingQueue?"队列：点行上移，长按删除":"媒体：点选加入队列")+"　已选 "+queue.size()+" / 20；同一队列依次运行 A–D");}
    private void refresh(){updateStatus();if(list==null)return;ArrayList<Item> source=showingQueue?queue:all;list.setAdapter(new android.widget.BaseAdapter(){
        public int getCount(){return source.size();} public Object getItem(int p){return source.get(p);} public long getItemId(int p){return p;}
        public View getView(int p,View old,ViewGroup parent){LinearLayout row=new LinearLayout(NativeQueueExperimentActivity.this);ImageView img=new ImageView(NativeQueueExperimentActivity.this);row.addView(img,new LinearLayout.LayoutParams(100,100));TextView text=new TextView(NativeQueueExperimentActivity.this);Item item=source.get(p);text.setText(p+"  "+item.key()+"  "+(queue.contains(item)?"✓":""));row.addView(text);img.setTag(item.key());worker.execute(()->{try{Bitmap b=getContentResolver().loadThumbnail(item.uri,new Size(96,96),null);runOnUiThread(()->{if(item.key().equals(img.getTag())){img.setImageBitmap(b);img.setContentDescription(item.key());}else b.recycle();});}catch(Exception ignored){}});return row;}
    });
    list.setOnItemClickListener((p,v,n,id)->{Item item=source.get(n);if(showingQueue){if(n>0)Collections.swap(queue,n,n-1);}else if(!queue.contains(item)&&queue.size()<20){queue.add(item);try{JSONObject o=new JSONObject();o.put("event","cell_click");o.put("bound_identity",item.key());CharSequence displayed=((ImageView)((LinearLayout)v).getChildAt(0)).getContentDescription();o.put("thumbnail_source_identity",displayed==null?JSONObject.NULL:displayed.toString());o.put("thumbnail_status",displayed==null?"not displayed":"displayed from MediaStore URI request");o.put("time",System.currentTimeMillis());append(o);}catch(Exception e){toast("记录失败");}}refresh();});
    list.setOnItemLongClickListener((p,v,n,id)->{if(showingQueue){queue.remove(n);refresh();return true;}return false;});}
    private void permissions(){if(Build.VERSION.SDK_INT>=34)requestPermissions(new String[]{Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED},1);else if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO},1);else requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},1);}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==1)load();}
    private void load(){status.setText("读取已授权媒体…");worker.execute(()->{ArrayList<Item> found=new ArrayList<>();String error="";try{query(found,false);query(found,true);found.sort(Comparator.comparingLong(Item::effective).reversed().thenComparing(x->x.video).thenComparingLong(x->x.id));}catch(Exception e){error=e.getClass().getSimpleName();}final String err=error;runOnUiThread(()->{all.clear();all.addAll(found);queue.clear();showingQueue=false;refresh();toast(err.isEmpty()?"已读取 "+all.size()+" 项":"读取失败 "+err);});});}
    private void query(ArrayList<Item> result,boolean video){Uri collection=video?MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY):MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);try(Cursor c=getContentResolver().query(collection,new String[]{"_id","datetaken","date_modified","date_added"},null,null,null)){if(c==null)throw new IllegalStateException();while(c.moveToNext())result.add(new Item(c.getLong(0),video,c.getLong(1),c.getLong(2),c.getLong(3)));}}
    private void restoreLastQueue(){
        if(all.isEmpty()){toast("请先读取已授权媒体");return;}
        worker.execute(()->{try{
            JSONObject last=null;try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(logFile),StandardCharsets.UTF_8))){String line;while((line=r.readLine())!=null){JSONObject o=new JSONObject(line);if("launch_attempt".equals(o.optString("event")))last=o;}}
            if(last==null)throw new IllegalStateException("没有先前实验");
            HashMap<String,Item> visible=new HashMap<>();for(Item item:all)visible.put(item.key(),item);
            JSONArray rows=last.getJSONArray("ordered_media");ArrayList<Item> restored=new ArrayList<>();for(int n=0;n<rows.length();n++){Item item=visible.get(rows.getJSONObject(n).getString("identity"));if(item==null)throw new IllegalStateException("媒体已不可访问，未恢复");restored.add(item);}
            int u=last.getInt("uri_index"),i=last.getInt("index");runOnUiThread(()->{queue.clear();queue.addAll(restored);uriIndex.setText(Integer.toString(u));index.setText(Integer.toString(i));showingQueue=true;refresh();toast("已恢复 "+restored.size()+" 项");});
        }catch(Exception e){runOnUiThread(()->toast("恢复失败："+e.getMessage()));}});
    }
    private void launch(String group){try{
        int u=Integer.parseInt(uriIndex.getText().toString()), i=Integer.parseInt(index.getText().toString());if(queue.size()<8||queue.size()>20||u<0||u>=queue.size()||i<0||i>=queue.size())throw new IllegalArgumentException("需要 8–20 项和有效序号");
        NativeGalleryQueue nativeQueue=NativeGalleryQueue.create(queue.size(),i,n->queue.get(n).video?MediaIdentity.video(queue.get(n).id):MediaIdentity.photo(queue.get(n).id));if(nativeQueue==null)throw new IllegalArgumentException("ID 超出整数范围");
        ArrayList<Uri> uris=new ArrayList<>();JSONArray identities=new JSONArray();StringBuilder canonical=new StringBuilder();int videos=0;for(Item item:queue){uris.add(item.uri);JSONObject row=new JSONObject();row.put("identity",item.key());row.put("type",item.video?"video":"photo");row.put("id",item.id);row.put("date_taken_ms",item.date);row.put("date_modified_s",item.modified);row.put("date_added_s",item.added);identities.put(row);canonical.append(item.key()).append('\n');if(item.video)videos++;}
        Intent intent=new Intent(Intent.ACTION_VIEW);intent.setClassName("com.vivo.gallery","com.android.gallery3d.app.Gallery");intent.setDataAndType(queue.get(u).uri,nativeQueue.entryMimeType());intent.putExtra("local_file_custom_flag",true);intent.putIntegerArrayListExtra("local_file_custom_id_list",nativeQueue.ids);intent.putExtra("local_file_custom_index",i);intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(group.equals("B")||group.equals("D"))intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
        if(group.equals("C")||group.equals("D")){ClipData clip=ClipData.newRawUri("media",uris.get(0));for(int n=1;n<uris.size();n++)clip.addItem(new ClipData.Item(uris.get(n)));intent.setClipData(clip);}
        JSONObject o=new JSONObject();o.put("event","launch_attempt");o.put("time",System.currentTimeMillis());o.put("group",group);o.put("ordered_media",identities);o.put("sha256_identity_lines",hex(MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8))));o.put("count",queue.size());o.put("photos",queue.size()-videos);o.put("videos",videos);o.put("selected_uri",queue.get(u).uri.toString());o.put("selected_uri_identity",queue.get(u).key());o.put("uri_index",u);o.put("index",i);o.put("index_identity",queue.get(i).key());o.put("mime",nativeQueue.entryMimeType());o.put("action",Intent.ACTION_VIEW);o.put("component","com.vivo.gallery/com.android.gallery3d.app.Gallery");o.put("local_file_custom_flag",true);o.put("local_file_custom_id_list",new JSONArray(nativeQueue.ids));o.put("extra_stream",group.equals("B")||group.equals("D"));o.put("clip_data",group.equals("C")||group.equals("D"));o.put("read_uri_grant",true);o.put("thumbnail_data",false);append(o);
        try{startActivity(intent);}catch(RuntimeException e){JSONObject failure=new JSONObject();failure.put("event","launch_failed");failure.put("time",System.currentTimeMillis());failure.put("group",group);failure.put("error",e.getClass().getSimpleName());append(failure);throw e;}
    }catch(Exception e){toast("无法启动："+e.getMessage());}}
    private String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return s.toString();}
    private void append(JSONObject o)throws IOException{NativeQueueDiagnostics.append(this,o);}
    private void export(){Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("application/x-ndjson");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"native-queue-experiment.jsonl");startActivityForResult(i,2);}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==2&&result==RESULT_OK&&data!=null){try{NativeQueueDiagnostics.export(this,data.getData());toast("已导出");}catch(Exception e){toast("导出失败：先产生记录");}}}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
