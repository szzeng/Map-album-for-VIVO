package org.example.map002probe;

import android.os.CancellationSignal;
import java.util.Arrays;

/** Process-local primitive storage; authorization and identity are enforced by its owner. */
final class PrimitiveLocationSet {
    static final int MAX_POINTS=Integer.MAX_VALUE-8;
    private long[] ids,versions;
    private double[] lat,lon;
    private int size;
    private boolean sealed,closed;
    PrimitiveLocationSet(int capacity) {
        if(capacity<0 || capacity>MAX_POINTS)throw new IllegalArgumentException("capacity");
        ids=new long[capacity];versions=new long[capacity];lat=new double[capacity];lon=new double[capacity];
    }
    void add(long id,double latitude,double longitude) {
        add(id,latitude,longitude,0);
    }
    void add(long id,double latitude,double longitude,long version) {
        if(closed||sealed)throw new IllegalStateException("not writable");
        if(size==ids.length)throw new IllegalStateException("capacity exceeded");
        if(id<0 || (size>0 && id<=ids[size-1]) || !Double.isFinite(latitude)||!Double.isFinite(longitude)||
           latitude< -90||latitude>90||longitude< -180||longitude>180||(latitude==0 && longitude==0))
            throw new IllegalArgumentException("invalid point");
        ids[size]=id;lat[size]=latitude;lon[size]=longitude;versions[size]=version;size++;
    }
    void seal(){if(closed)throw new IllegalStateException("closed");sealed=true;}
    /** Copy only points whose identities remain visible to the application. */
    static PrimitiveLocationSet retainedSnapshot(PrimitiveLocationSet source,long[] visible,CancellationSignal signal){
        if(source.closed||!source.sealed)throw new IllegalStateException("invalid cache");
        PrimitiveLocationSet result=new PrimitiveLocationSet(Math.min(source.size,visible.length));
        int at=0;
        for(int i=0;i<source.size;i++){
            if((i&1023)==0)signal.throwIfCanceled();
            while(at<visible.length&&visible[at]<source.ids[i])at++;
            if(at<visible.length&&visible[at]==source.ids[i])
                result.add(source.ids[i],source.lat[i],source.lon[i],source.versions[i]);
        }
        result.seal();return result;
    }
    /** Replace the processed prefix while retaining verified cached points after it. */
    static PrimitiveLocationSet mergedSnapshot(PrimitiveLocationSet processed,PrimitiveLocationSet cached,long nextId) {
        if(processed==null||processed.closed)throw new IllegalStateException("invalid source");
        int suffix=0,cachedSize=0;
        if(cached!=null) {
            if(cached.closed||!cached.sealed)throw new IllegalStateException("invalid cache");
            cachedSize=cached.size;
            int at=Arrays.binarySearch(cached.ids,0,cachedSize,nextId);
            suffix=at>=0?at:-at-1;
        }
        int size=processed.size+cachedSize-suffix;
        PrimitiveLocationSet result=new PrimitiveLocationSet(size);
        System.arraycopy(processed.ids,0,result.ids,0,processed.size);
        System.arraycopy(processed.versions,0,result.versions,0,processed.size);
        System.arraycopy(processed.lat,0,result.lat,0,processed.size);
        System.arraycopy(processed.lon,0,result.lon,0,processed.size);
        if(cached!=null) {
            int n=cachedSize-suffix;
            System.arraycopy(cached.ids,suffix,result.ids,processed.size,n);
            System.arraycopy(cached.versions,suffix,result.versions,processed.size,n);
            System.arraycopy(cached.lat,suffix,result.lat,processed.size,n);
            System.arraycopy(cached.lon,suffix,result.lon,processed.size,n);
        }
        result.size=size;result.seal();return result;
    }
    int size(){return closed?0:size;}
    private void checkIndex(int index){if(closed||!sealed||index<0||index>=size)throw new IllegalStateException("unavailable");}
    long idAt(int index){checkIndex(index);return ids[index];}
    long versionAt(int index){checkIndex(index);return versions[index];}
    double latitudeAt(int index){checkIndex(index);return lat[index];}
    double longitudeAt(int index){checkIndex(index);return lon[index];}
    boolean contains(long id){return !closed && sealed && Arrays.binarySearch(ids,0,size,id)>=0;}
    int query(double south,double north,double west,double east,int[] result,CancellationSignal cancel) {
        if(closed||!sealed)throw new IllegalStateException("unavailable");
        if(cancel==null)throw new IllegalArgumentException("cancel");
        return ViewportFilter.query(lat,lon,size,south,north,west,east,result,cancel);
    }
    int[] queryIndexes(double south,double north,double west,double east,CancellationSignal cancel){
        if(closed||!sealed)throw new IllegalStateException("unavailable");
        return ViewportFilter.queryIndexes(lat,lon,size,south,north,west,east,cancel);
    }
    void close() {
        if(closed)return;
        Arrays.fill(ids,0);Arrays.fill(versions,0);Arrays.fill(lat,0);Arrays.fill(lon,0);
        ids=null;versions=null;lat=null;lon=null;size=0;closed=true;sealed=false;
    }
}
