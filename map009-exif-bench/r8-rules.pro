-dontwarn **
-keep,allowoptimization class ** { *; }
-assumenosideeffects class android.util.Log {
    public static *** *(...);
}
