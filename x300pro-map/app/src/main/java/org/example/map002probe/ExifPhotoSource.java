package org.example.map002probe;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import androidx.exifinterface.media.ExifInterface;
import java.io.IOException;
import java.util.Locale;

/** Reads only EXIF metadata from the original MediaStore URI, never the bitmap. */
class ExifPhotoSource {
    private final Context context;
    private final ContentResolver resolver;
    ExifPhotoSource(Context context) {
        this.context=context.getApplicationContext(); resolver=this.context.getContentResolver();
    }
    GpsResult read(Uri uri, String mime, CancellationSignal signal) {
        final int source=LocationIndexStore.ANDROID_EXIF;
        signal.throwIfCanceled();
        if (!supported(mime)) return GpsResult.status(LocationIndexStore.UNSUPPORTED,source);
        if (context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)!=PackageManager.PERMISSION_GRANTED)
            return GpsResult.status(LocationIndexStore.PERMISSION_REQUIRED,source);
        try (ParcelFileDescriptor fd=resolver.openFileDescriptor(MediaStore.setRequireOriginal(uri),"r",signal)) {
            if (fd==null) return GpsResult.status(LocationIndexStore.OPEN_FAILED,source);
            signal.throwIfCanceled();
            try {
                ExifInterface exif=new ExifInterface(fd.getFileDescriptor());
                signal.throwIfCanceled();
                double[] gps=exif.getLatLong();
                if (gps!=null) return GpsResult.coordinates(source,gps[0],gps[1]);
                boolean gpsTags=exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)!=null
                        || exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE)!=null
                        || exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF)!=null
                        || exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF)!=null;
                return GpsResult.status(gpsTags ? LocationIndexStore.INVALID_GPS
                        : LocationIndexStore.NO_GPS,source);
            } catch (android.os.OperationCanceledException canceled) {throw canceled;}
              catch (SecurityException denied) {throw denied;}
              catch (IOException | RuntimeException e) {
                return GpsResult.status(LocationIndexStore.PARSE_FAILED,source);
            }
        } catch (android.os.OperationCanceledException canceled) { throw canceled; }
          catch (SecurityException denied) { return GpsResult.status(LocationIndexStore.PERMISSION_REQUIRED,source); }
          catch (IOException | IllegalArgumentException failure) { return GpsResult.status(LocationIndexStore.OPEN_FAILED,source); }
    }
    private static boolean supported(String mime) {
        if(mime==null)return false;
        switch(mime.toLowerCase(Locale.ROOT)) {
            case "image/jpeg": case "image/heic": case "image/heif": case "image/png":
            case "image/webp": case "image/x-adobe-dng": case "image/dng":
            case "image/x-canon-cr2": case "image/x-nikon-nef": case "image/x-sony-arw":
            case "image/x-olympus-orf": case "image/x-panasonic-rw2": return true;
            default: return false;
        }
    }
}
