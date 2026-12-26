package org.example.map002probe;

/** Result of one source read. Coordinates are present only for HAS_GPS. */
final class GpsResult {
    final int status, source;
    final double latitude, longitude;
    private GpsResult(int status, int source, double latitude, double longitude) {
        this.status=status; this.source=source; this.latitude=latitude; this.longitude=longitude;
    }
    static GpsResult status(int status, int source) {
        if (status == LocationIndexStore.HAS_GPS) throw new IllegalArgumentException();
        return new GpsResult(status,source,0,0);
    }
    static GpsResult coordinates(int source, double latitude, double longitude) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || Math.abs(latitude)>90 || Math.abs(longitude)>180
                || (latitude==0 && longitude==0))
            return status(LocationIndexStore.INVALID_GPS,source);
        return new GpsResult(LocationIndexStore.HAS_GPS,source,latitude,longitude);
    }
}
