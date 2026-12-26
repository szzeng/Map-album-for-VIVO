package org.example.map002probe;

import android.content.ContentResolver;
import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.util.Locale;

/** Reads container location metadata without decoding frames. */
class VideoMetadataSource {
    private final ContentResolver resolver;
    VideoMetadataSource(Context context){resolver=context.getApplicationContext().getContentResolver();}
    GpsResult read(Uri uri,String mime,CancellationSignal signal) {
        final int source=LocationIndexStore.ANDROID_VIDEO_METADATA;
        signal.throwIfCanceled();
        if(!supported(mime))return GpsResult.status(LocationIndexStore.UNSUPPORTED,source);
        try(ParcelFileDescriptor fd=resolver.openFileDescriptor(uri,"r",signal)) {
            if(fd==null)return GpsResult.status(LocationIndexStore.OPEN_FAILED,source);
            MediaMetadataRetriever retriever=new MediaMetadataRetriever();
            try {
                signal.throwIfCanceled();
                retriever.setDataSource(fd.getFileDescriptor());
                String location=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION);
                signal.throwIfCanceled();
                if(location==null || location.isEmpty())return GpsResult.status(LocationIndexStore.NO_GPS,source);
                double[] coordinates=Iso6709LocationParser.parse(location);
                return coordinates==null ? GpsResult.status(LocationIndexStore.INVALID_GPS,source)
                        : GpsResult.coordinates(source,coordinates[0],coordinates[1]);
            } catch(android.os.OperationCanceledException canceled){throw canceled;}
              catch(RuntimeException failure){return GpsResult.status(LocationIndexStore.PARSE_FAILED,source);}
            finally {try {retriever.release();} catch(RuntimeException ignored) { }}
        } catch(android.os.OperationCanceledException canceled){throw canceled;}
          catch(SecurityException denied){return GpsResult.status(LocationIndexStore.PERMISSION_REQUIRED,source);}
          catch(IOException | IllegalArgumentException failure){return GpsResult.status(LocationIndexStore.OPEN_FAILED,source);}
    }
    static boolean supported(String mime) {
        if(mime==null || mime.isEmpty())return true;
        switch(mime.toLowerCase(Locale.ROOT)) {
            case "application/mp4": case "application/octet-stream":
            case "video/mp4": case "video/3gpp": case "video/3gpp2": case "video/quicktime":
            case "video/webm": case "video/x-matroska": case "video/x-msvideo": case "video/avi":
            case "video/mp2t": case "video/mpeg": case "video/x-flv": case "video/ogg": return true;
            // Let Android decide support for less common video MIME types.
            default: return mime.toLowerCase(Locale.ROOT).startsWith("video/");
        }
    }
}
