package io.github.szzeng.exifbench;

import java.util.*;

final class BenchCore {
  static final String[] CATEGORIES = {
    "gps", "no_gps", "invalid", "open_failed", "parse_failed", "permission_failed"
  };

  static int[] sample(int size) {
    int n = Math.min(size, 1000);
    int[] out = new int[n];
    Random random = new Random(9009);
    for (int i = 0; i < n; i++) {
      int lo = (int) ((long) i * size / n), hi = (int) ((long) (i + 1) * size / n);
      out[i] = lo + random.nextInt(hi - lo);
    }
    return out;
  }

  static int classify(double[] p) {
    if (p == null) return 1;
    double a = p[0], b = p[1];
    return Double.isNaN(a)
            || Double.isNaN(b)
            || Double.isInfinite(a)
            || Double.isInfinite(b)
            || a < -90
            || a > 90
            || b < -180
            || b > 180
            || (a == 0 && b == 0)
        ? 2
        : 0;
  }

  static String format(String mime) {
    if (mime == null) return "other";
    switch (mime.toLowerCase(Locale.ROOT)) {
      case "image/jpeg":
        return "jpeg";
      case "image/heic":
      case "image/heif":
        return "heif";
      case "image/png":
        return "png";
      case "image/webp":
        return "webp";
      case "image/dng":
      case "image/x-adobe-dng":
        return "dng";
      default:
        return "other";
    }
  }
}
