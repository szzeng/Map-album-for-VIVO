package io.github.szzeng.exifbench;

import java.util.*;

public class CoreTest {
  public static void main(String[] args) {
    for (int n : new int[] {0, 1, 2, 999, 1000, 1001, 81000, 1000000}) {
      int[] a = BenchCore.sample(n);
      if (a.length != Math.min(n, 1000) || !Arrays.equals(a, BenchCore.sample(n)))
        throw new AssertionError();
      int last = -1;
      for (int x : a) {
        if (x <= last || x >= n) throw new AssertionError();
        last = x;
      }
    }
    if (BenchCore.classify(null) != 1
        || BenchCore.classify(new double[] {0, 0}) != 2
        || BenchCore.classify(new double[] {Double.NaN, 1}) != 2
        || BenchCore.classify(new double[] {91, 1}) != 2
        || BenchCore.classify(new double[] {90, -180}) != 0) throw new AssertionError();
    String[] mime = {
      "image/jpeg", "image/jpeg", "image/png", "image/png", "image/heic", "image/webp"
    };
    int[] outcome = {
      BenchCore.classify(new double[] {10, 20}),
      BenchCore.classify(null),
      BenchCore.classify(new double[] {0, 0}),
      3,
      4,
      5
    };
    Map<String, int[]> byFormat = new TreeMap<>();
    for (int i = 0; i < outcome.length; i++)
      byFormat.computeIfAbsent(BenchCore.format(mime[i]), key -> new int[6])[outcome[i]]++;
    int[] sums = new int[6];
    for (int[] row : byFormat.values()) for (int i = 0; i < row.length; i++) sums[i] += row[i];
    if (!Arrays.equals(sums, new int[] {1, 1, 1, 1, 1, 1})
        || !Arrays.equals(byFormat.get("jpeg"), new int[] {1, 1, 0, 0, 0, 0})
        || !Arrays.equals(byFormat.get("png"), new int[] {0, 0, 1, 1, 0, 0}))
      throw new AssertionError();
    System.out.println("synthetic core tests passed");
  }
}
