package org.example.map002probe;

import android.graphics.Bitmap;
import android.os.CancellationSignal;
import java.lang.management.ManagementFactory;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Compares per-point objects with bounded primitive batches on the desktop JVM. */
public final class WindowCopyBenchmark {
    private static volatile long sink;
    private static final class Source extends MapDataRepository.SyntheticBackend{
        final int count;Source(int count){this.count=count;}
        boolean fixtureEnabled(){return true;}
        public int batchPauseMillis(){return 0;}
        public long[] visibleIds(int capacity,CancellationSignal signal){long[] ids=new long[count];for(int i=0;i<count;i++)ids[i]=i;return ids;}
        public void appendBatch(long[] ids,int from,int to,PrimitiveLocationSet out,CancellationSignal signal){for(int i=from;i<to;i++)out.add(ids[i],23,113,i);}
        public boolean scopeUnchanged(long[] ids,CancellationSignal signal){return true;}
        public MediaStoreLookup.Metadata metadata(long id,CancellationSignal signal){return null;}
        public Bitmap thumbnail(long id,CancellationSignal signal){return null;}
    }
    private static long points(MapDataRepository.Window window){long sum=0;int total=window.size();for(int i=0;i<total;i++)sum+=window.pointAt(i).id;return sum;}
    private static long batches(MapDataRepository.Window window){
        long sum=0;long[] ids=new long[256],versions=new long[256];double[] lat=new double[256],lon=new double[256];
        int total=window.size();for(int from=0;from<total;from+=256){int n=Math.min(256,total-from);
            if(!window.copyPoints(from,n,ids,versions,lat,lon))throw new IllegalStateException();
            for(int i=0;i<n;i++)sum+=ids[i];
        }return sum;
    }
    public static void main(String[] args)throws Exception{
        com.sun.management.ThreadMXBean bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int n:new int[]{10000,50000,100000}){
            MapDataRepository repo=MapDataRepository.forSyntheticFixture(new Source(n));
            try{
                repo.foreground();long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(repo.state()!=MapDataRepository.State.READY&&System.nanoTime()<deadline)Thread.sleep(5);
                CountDownLatch done=new CountDownLatch(1);
                if(!repo.query(-90,90,-180,180,window->{
                    for(int i=0;i<3;i++){sink=points(window);sink=batches(window);}
                    long thread=Thread.currentThread().getId(),bytes=bean.getThreadAllocatedBytes(thread),start=System.nanoTime();
                    long pointSum=points(window);long pointNs=System.nanoTime()-start,pointBytes=bean.getThreadAllocatedBytes(thread)-bytes;
                    bytes=bean.getThreadAllocatedBytes(thread);start=System.nanoTime();long batchSum=batches(window);
                    long batchNs=System.nanoTime()-start,batchBytes=bean.getThreadAllocatedBytes(thread)-bytes;
                    if(pointSum!=batchSum)throw new AssertionError();sink=batchSum;
                    System.out.printf("points=%d objectBytes=%d batchBytes=%d objectMs=%.3f batchMs=%.3f%n",n,pointBytes,batchBytes,pointNs/1e6,batchNs/1e6);done.countDown();
                }))throw new IllegalStateException("query rejected");
                if(!done.await(15,TimeUnit.SECONDS))throw new IllegalStateException("benchmark timed out");
            }finally{repo.close();}
        }
    }
}
