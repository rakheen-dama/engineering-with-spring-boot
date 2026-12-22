package com.engineeringwithspringboot.showcase.strava.activity.routes;

import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import java.util.Arrays;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Reads a chunk of points. It stops at the first number too many: a body of half a megabyte can hold a quarter of a million, and
 * a hundred such requests at once would fill the memory before anybody had counted them.
 */
class PointsReader extends StdDeserializer<Points> {

    static final int MOST = 5_000;
    private static final int USUAL = 1_000;

    PointsReader() {
        super(Points.class);
    }

    @Override
    public Points deserialize(JsonParser json, DeserializationContext context) {
        if (json.currentToken() != JsonToken.START_OBJECT) {
            throw new InvalidInput("points", "must have the columns lat, lon and at");
        }
        double[] lat = null;
        double[] lon = null;
        long[] at = null;
        while (json.nextToken() == JsonToken.PROPERTY_NAME) {
            var name = json.currentName();
            json.nextToken();
            switch (name) {
                case "lat" -> lat = degrees(json, "points.lat", 90);
                case "lon" -> lon = degrees(json, "points.lon", 180);
                case "at" -> at = times(json);
                default -> throw new InvalidInput("points", "must have the columns lat, lon and at, and no other");
            }
        }
        if (lat == null || lon == null || at == null) {
            throw new InvalidInput("points", "must have the columns lat, lon and at");
        }
        if (lat.length != at.length || lon.length != at.length) {
            throw new InvalidInput("points", "must have columns of the same length");
        }
        return new Points(lat, lon, at);
    }

    private static double[] degrees(JsonParser json, String column, int most) {
        var numbers = new double[USUAL];
        int n = 0;
        for (begin(json, column); json.nextToken() != JsonToken.END_ARRAY; n++) {
            if (n == numbers.length) {
                numbers = Arrays.copyOf(numbers, larger(n, column));
            }
            boolean number = json.currentToken() == JsonToken.VALUE_NUMBER_FLOAT || json.currentToken() == JsonToken.VALUE_NUMBER_INT;
            if (!number || !(Math.abs(numbers[n] = json.getDoubleValue()) <= most)) {
                throw new InvalidInput(column + "[" + n + "]", "must be a number from -" + most + " to " + most);
            }
        }
        return Arrays.copyOf(numbers, n);
    }

    private static long[] times(JsonParser json) {
        var numbers = new long[USUAL];
        int n = 0;
        for (begin(json, "points.at"); json.nextToken() != JsonToken.END_ARRAY; n++) {
            if (n == numbers.length) {
                numbers = Arrays.copyOf(numbers, larger(n, "points.at"));
            }
            if (json.currentToken() != JsonToken.VALUE_NUMBER_INT || json.getNumberType() == JsonParser.NumberType.BIG_INTEGER) {
                throw new InvalidInput("points.at[" + n + "]", "must be milliseconds since 1970, a whole number");
            }
            numbers[n] = json.getLongValue();
        }
        return Arrays.copyOf(numbers, n);
    }

    private static void begin(JsonParser json, String column) {
        if (json.currentToken() != JsonToken.START_ARRAY) {
            throw new InvalidInput(column, "must be a list of numbers");
        }
    }

    private static int larger(int n, String column) {
        if (n == MOST) {
            throw new InvalidInput(column, "must have at most " + MOST + " numbers");
        }
        return Math.min(MOST, n * 2);
    }
}
