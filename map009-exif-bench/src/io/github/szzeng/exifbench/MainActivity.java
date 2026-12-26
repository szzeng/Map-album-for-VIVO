package io.github.szzeng.exifbench;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.widget.*;
import androidx.exifinterface.media.ExifInterface;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity {
  private static final String TAG = "MAP009";
  private TextView status;
  private Button start, stop, auth;
  private volatile boolean cancelled, running, foreground;
  private volatile String cancelReason = "";

  private boolean granted(String p) {
    return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
  }

  private boolean location() {
    return granted(Manifest.permission.ACCESS_MEDIA_LOCATION);
  }

  private boolean images() {
    return Build.VERSION.SDK_INT >= 33
        ? granted("android.permission.READ_MEDIA_IMAGES")
            || (Build.VERSION.SDK_INT >= 34
                && granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
        : granted(Manifest.permission.READ_EXTERNAL_STORAGE);
  }

  private String scope() {
    return Build.VERSION.SDK_INT >= 34
            && !granted("android.permission.READ_MEDIA_IMAGES")
            && granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        ? "selected"
        : "full";
  }

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(24, 24, 24, 24);
    status = new TextView(this);
    status.setTextSize(16);
    box.addView(status);
    auth = new Button(this);
    auth.setText("1. 授权照片与位置元数据");
    box.addView(auth);
    start = new Button(this);
    start.setText("2. 开始（最多 1000 张）");
    box.addView(start);
    stop = new Button(this);
    stop.setText("停止");
    box.addView(stop);
    setContentView(box);
    auth.setOnClickListener(
        v -> {
          if (running) return;
          if (Build.VERSION.SDK_INT >= 34)
            requestPermissions(
                new String[] {
                  "android.permission.READ_MEDIA_IMAGES",
                  "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
                  Manifest.permission.ACCESS_MEDIA_LOCATION
                },
                1);
          else if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(
                new String[] {
                  "android.permission.READ_MEDIA_IMAGES", Manifest.permission.ACCESS_MEDIA_LOCATION
                },
                1);
          else
            requestPermissions(
                new String[] {
                  Manifest.permission.READ_EXTERNAL_STORAGE,
                  Manifest.permission.ACCESS_MEDIA_LOCATION
                },
                1);
        });
    start.setOnClickListener(
        v -> {
          if (running) return;
          if (!images() || !location()) {
            show("缺少照片访问权或位置元数据权限，请先授权。\n" + permissionText());
            return;
          }
          cancelled = false;
          cancelReason = "";
          running = true;
          getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
          buttons();
          new Thread(this::runBench, "exif-bench").start();
        });
    stop.setOnClickListener(v -> cancel("user_stop"));
    show("不会自动扫描。授权后请手动开始。\n" + permissionText());
    buttons();
  }

  private String permissionText() {
    return "照片: " + (images() ? scope() : "未授权") + "；位置元数据: " + (location() ? "已授权" : "未授权");
  }

  @Override
  protected void onStart() {
    super.onStart();
    foreground = true;
  }

  @Override
  protected void onStop() {
    foreground = false;
    cancel("background");
    super.onStop();
  }

  @Override
  public void onRequestPermissionsResult(int r, String[] p, int[] g) {
    super.onRequestPermissionsResult(r, p, g);
    show("授权结果：" + permissionText() + "。请手动点击开始。");
  }

  private void cancel(String why) {
    if (running && !cancelled) {
      cancelReason = why;
      cancelled = true;
    }
  }

  private void buttons() {
    runOnUiThread(
        () -> {
          start.setEnabled(!running);
          auth.setEnabled(!running);
          stop.setEnabled(running);
        });
  }

  private void show(String s) {
    runOnUiThread(() -> status.setText(s));
  }

  private static long now() {
    return SystemClock.elapsedRealtimeNanos();
  }

  private static long heap() {
    Runtime r = Runtime.getRuntime();
    return r.totalMemory() - r.freeMemory();
  }

  private static long ms(long n) {
    return n / 1000000;
  }

  private static class Item {
    long id;
    String mime;

    Item(long i, String m) {
      id = i;
      mime = m;
    }
  }

  private void runBench() {
    long dStart = now(), d = 0, scanStart = 0, scanEnd = 0, heapStart = heap(), heapMax = heapStart;
    int total = 0, planned = 0, attempted = 0;
    String reason = "completed", access = scope();
    TreeMap<String, int[]> counts = new TreeMap<>();
    ArrayList<Long> times = new ArrayList<>(), batches = new ArrayList<>();
    ArrayList<Item> all = new ArrayList<>();
    long batchStart = 0;
    try {
      Uri base = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
      try (Cursor c =
          getContentResolver()
              .query(
                  base,
                  new String[] {MediaStore.Images.Media._ID, MediaStore.Images.Media.MIME_TYPE},
                  MediaStore.Images.Media.IS_PENDING
                      + "=0 AND "
                      + MediaStore.Images.Media.IS_TRASHED
                      + "=0",
                  null,
                  MediaStore.Images.Media._ID + " ASC")) {
        if (c == null) throw new IOException();
        long prev = -1;
        while (c.moveToNext()) {
          if (cancelled) break;
          long id = c.getLong(0);
          if (id <= prev) throw new IllegalStateException();
          prev = id;
          all.add(new Item(id, c.getString(1)));
        }
      }
      total = all.size();
      int[] selected = BenchCore.sample(total);
      planned = selected.length;
      d = now() - dStart;
      if (cancelled) reason = cancelReason;
      else if (!images() || !location()) {
        reason = "permission_lost";
      } else if (planned == 0) {
        reason = "empty";
      } else {
        scanStart = now();
        batchStart = scanStart;
        for (int index : selected) {
          if (cancelled) {
            reason = cancelReason;
            break;
          }
          if (!images() || !location() || !scope().equals(access)) {
            reason = "permission_lost";
            break;
          }
          Item item = all.get(index);
          String fmt = BenchCore.format(item.mime);
          int category;
          long begin = now();
          try {
            Uri original = MediaStore.setRequireOriginal(ContentUris.withAppendedId(base, item.id));
            try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(original, "r")) {
              if (fd == null) {
                category = 3;
              } else if (item.mime == null || !ExifInterface.isSupportedMimeType(item.mime)) {
                category = 4;
              } else {
                try {
                  ExifInterface exif = new ExifInterface(fd.getFileDescriptor());
                  category = BenchCore.classify(exif.getLatLong());
                } catch (SecurityException e) {
                  category = 5;
                } catch (Exception e) {
                  category = 4;
                }
              }
            }
          } catch (SecurityException e) {
            category = 5;
          } catch (Exception e) {
            category = 3;
          }
          long end = now();
          scanEnd = end;
          times.add(end - begin);
          counts.computeIfAbsent(fmt, k -> new int[6])[category]++;
          attempted++;
          if (category == 5) {
            reason = "permission_failure";
            cancelled = true;
            cancelReason = reason;
          }
          if (attempted % 100 == 0) {
            batches.add(end - batchStart);
            batchStart = end;
            heapMax = Math.max(heapMax, heap());
            show("读取进度：" + attempted + " / " + planned + "；范围：" + access);
          }
        }
        if (attempted % 100 != 0 && attempted > 0) batches.add(scanEnd - batchStart);
        if (cancelled && reason.equals("completed")) reason = cancelReason;
      }
    } catch (SecurityException e) {
      reason = "permission_lost";
      d = now() - dStart;
    } catch (Exception e) {
      reason = "directory_failed";
      d = now() - dStart;
    }
    long t = scanStart == 0 || scanEnd == 0 ? 0 : scanEnd - scanStart;
    int[] sum = new int[6];
    StringBuilder lines = new StringBuilder();
    for (Map.Entry<String, int[]> entry : counts.entrySet()) {
      lines
          .append(" format_")
          .append(entry.getKey())
          .append("=")
          .append(Arrays.toString(entry.getValue()));
      for (int i = 0; i < 6; i++) sum[i] += entry.getValue()[i];
    }
    Collections.sort(times);
    long p50 = times.isEmpty() ? 0 : times.get((int) Math.ceil(times.size() * 0.50) - 1),
        p95 = times.isEmpty() ? 0 : times.get((int) Math.ceil(times.size() * 0.95) - 1),
        max = times.isEmpty() ? 0 : times.get(times.size() - 1);
    StringBuilder batchText = new StringBuilder();
    for (long x : batches) {
      if (batchText.length() > 0) batchText.append(',');
      batchText.append(ms(x));
    }
    int failures = sum[3] + sum[4] + sum[5];
    String estimate = "unavailable";
    if (reason.equals("completed") && attempted == planned && attempted > 0 && failures == 0) {
      estimate = String.format(Locale.ROOT, "%.1f", (d + (double) t * total / attempted) / 1e9);
    }
    String result =
        String.format(
            Locale.ROOT,
            "scope=%s reason=%s visible=%d planned=%d attempted=%d directory_ms=%d scan_ms=%d"
                + " speed_per_s=%.3f mean_ms=%.3f p50_ms=%.3f p95_ms=%.3f max_ms=%.3f"
                + " batches_ms=[%s]"
                + " categories=[gps,no_gps,invalid,open_failed,parse_failed,permission_failed]"
                + " total=%s%s gps_rate=%.5f failures=%d heap_start_bytes=%d"
                + " heap_sample_max_bytes=%d heap_delta_bytes=%d estimate_seconds=%s"
                + " estimate_excludes=database_render_background_video apk=1.0 exifinterface=1.4.1",
            access,
            reason,
            total,
            planned,
            attempted,
            ms(d),
            ms(t),
            t == 0 ? 0 : attempted * 1e9 / t,
            attempted == 0 ? 0 : t / 1e6 / attempted,
            p50 / 1e6,
            p95 / 1e6,
            max / 1e6,
            batchText,
            Arrays.toString(sum),
            lines,
            attempted == 0 ? 0 : (double) sum[0] / attempted,
            failures,
            heapStart,
            heapMax,
            heapMax - heapStart,
            estimate);
    System.out.println(TAG + " " + result);
    running = false;
    runOnUiThread(
        () -> getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
    buttons();
    show(result);
  }
}
