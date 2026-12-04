package io.github.szzeng.mapalbum;

import android.app.Activity;
import android.content.Intent;
import java.util.ArrayList;

/** Separate debug package only; consecutive starts do not prove Gallery processed the first. */
final class EmptyQueueResetExperiment {
    static boolean launch(Activity activity, Intent full, int count, int index) {
        Intent empty=new Intent(full);
        empty.putIntegerArrayListExtra("local_file_custom_id_list",new ArrayList<Integer>());
        empty.putExtra("local_file_custom_index",0);
        Intent original=new Intent(full);
        NativeQueueDiagnostics.captureIntent(activity,empty,0,0);
        activity.startActivity(empty);
        NativeQueueDiagnostics.captureIntent(activity,original,count,index);
        activity.startActivity(original);
        return true;
    }
}
