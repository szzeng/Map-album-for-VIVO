package io.github.szzeng.mapalbum;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
/** Release variant: no diagnostics. */
final class NativeQueueDiagnostics {
    static void captureClick(Context c, GalleryPhotoList list, int index, Uri bound, Uri thumbnail,
                             long elapsed, long viewportAge, long queueAge) { }
    static void captureIntent(Context c,Intent intent,int count,int index) { }
}
