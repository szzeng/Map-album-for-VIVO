package org.example.map002probe;

import android.os.CancellationSignal;
import java.lang.reflect.Field;

/** Desktop-only synthetic allocation comparison, not a device performance result. */
public final class IndexAllocationBenchmark {
    private static final Field IDS;
    static {try{IDS=PrimitiveLocationSet.class.getDeclaredField("ids");IDS.setAccessible(true);}catch(Exception e){throw new IllegalStateException(e);}}
    private static int capacity(PrimitiveLocationSet points)throws Exception{return ((long[])IDS.get(points)).length;}
    private static void run(int media,int gps,boolean report)throws Exception{
        long start=System.nanoTime();PrimitiveLocationSet points=new PrimitiveLocationSet(media);
        int initial=capacity(points);
        for(int i=0;i<gps;i++)points.add(i,23,113,i);
        points.seal();long built=System.nanoTime();
        int finalCapacity=capacity(points);
        int[] matches=points.queryIndexes(22,24,112,114,new CancellationSignal());
        long end=System.nanoTime();
        if(matches.length!=gps)throw new AssertionError("missing points");
        if(report)System.out.printf("media=%d gps=%d initialBytes=%d finalBytes=%d buildMs=%.3f queryMs=%.3f%n",
                media,gps,initial*32L,finalCapacity*32L,(built-start)/1e6,(end-built)/1e6);
        points.close();
    }
    public static void main(String[] args)throws Exception{
        for(int i=0;i<4;i++)run(10000,1000,false);
        for(int media:new int[]{10000,50000,100000})for(int density:new int[]{10,100})run(media,media*density/100,true);
    }
}
