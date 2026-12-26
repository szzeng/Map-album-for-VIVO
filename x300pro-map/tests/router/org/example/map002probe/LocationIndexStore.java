package org.example.map002probe;
final class LocationIndexStore {
    static final int PENDING=0,HAS_GPS=1, NO_GPS=2, INVALID_GPS=3,UNSUPPORTED=4,
        PERMISSION_REQUIRED=5,OPEN_FAILED=6,PARSE_FAILED=7,RETRYABLE=8;
    static final int VIVO_PROVIDER=1, ANDROID_EXIF=2, ANDROID_VIDEO_METADATA=3;
}
