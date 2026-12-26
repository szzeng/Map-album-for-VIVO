package org.example.map002probe;

public final class Iso6709LocationParserTest {
    private static void valid(String value, double latitude, double longitude) {
        double[] result=Iso6709LocationParser.parse(value);
        if(result==null || Math.abs(result[0]-latitude)>1e-9 || Math.abs(result[1]-longitude)>1e-9)
            throw new AssertionError(value);
    }
    private static void invalid(String value) {
        if(Iso6709LocationParser.parse(value)!=null) throw new AssertionError(String.valueOf(value));
    }
    public static void main(String[] args) {
        valid("+31.230416+121.473701/",31.230416,121.473701);
        valid("-33.5-070.25+25.4/",-33.5,-70.25);
        valid("+90-180-12",90,-180);
        invalid(null); invalid(""); invalid("+91.0+121.0/"); invalid("+31.0+181.0/");
        invalid("+00.0+000.0/"); invalid("+31.0+121.0+garbage/");
        invalid("31.0+121.0/"); invalid("+31.0+121.0//"); invalid("+31.0+121.0/extra");
        System.out.println("Iso6709LocationParserTest passed");
    }
}
