package org.example.map002probe;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the decimal-degree form used by Android video location metadata. */
final class Iso6709LocationParser {
    private static final Pattern LOCATION = Pattern.compile("^([+-]\\d{2}(?:\\.\\d+)?)([+-]\\d{3}(?:\\.\\d+)?)(?:[+-]\\d+(?:\\.\\d+)?)?/?$");
    static double[] parse(String text) {
        if (text == null) return null;
        Matcher matcher = LOCATION.matcher(text);
        if (!matcher.matches()) return null;
        try {
            double latitude = Double.parseDouble(matcher.group(1));
            double longitude = Double.parseDouble(matcher.group(2));
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                    || Math.abs(latitude) > 90 || Math.abs(longitude) > 180
                    || (latitude == 0 && longitude == 0)) return null;
            return new double[]{latitude, longitude};
        } catch (NumberFormatException invalid) { return null; }
    }
    private Iso6709LocationParser() { }
}
