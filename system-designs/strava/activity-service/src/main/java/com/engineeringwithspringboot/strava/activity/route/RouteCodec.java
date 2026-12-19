package com.engineeringwithspringboot.strava.activity.route;

import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * A route as one block of bytes. The points are written column by column (all latitudes, then all longitudes, then
 * all times), each as the difference from what the one before predicts: a runner's next position is metres away, and
 * the next point comes as long after the last as that one did. The differences are small whole numbers, written as
 * variable-length integers and deflated.
 *
 * <p>Positions are kept to 0.000001 degrees (11 cm at most), finer than GPS itself; times to the millisecond.
 */
public final class RouteCodec {

    private static final double UNITS_PER_DEGREE = 1e6;

    private RouteCodec() {
    }

    public static byte[] encode(List<GpsPoint> points) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DeflaterOutputStream(bytes)) {
            writeVarint(out, points.size());
            long previous = 0;
            for (var p : points) {
                long lat = Math.round(p.lat() * UNITS_PER_DEGREE);
                writeVarint(out, zigzag(lat - previous));
                previous = lat;
            }
            previous = 0;
            for (var p : points) {
                long lon = Math.round(p.lon() * UNITS_PER_DEGREE);
                writeVarint(out, zigzag(lon - previous));
                previous = lon;
            }
            previous = 0;
            long step = 0;
            for (var p : points) {
                long at = p.at().toEpochMilli();
                writeVarint(out, zigzag(at - previous - step));     // 0 while points come at a steady interval
                step = at - previous;
                previous = at;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    public static List<GpsPoint> decode(byte[] data) {
        try (var in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data)))) {
            int n = (int) readVarint(in);
            var lat = new long[n];
            var lon = new long[n];
            long value = 0;
            for (int i = 0; i < n; i++) {
                lat[i] = value += unzigzag(readVarint(in));
            }
            value = 0;
            for (int i = 0; i < n; i++) {
                lon[i] = value += unzigzag(readVarint(in));
            }
            var points = new ArrayList<GpsPoint>(n);
            long at = 0;
            long step = 0;
            for (int i = 0; i < n; i++) {
                step += unzigzag(readVarint(in));
                at += step;
                points.add(new GpsPoint(lat[i] / UNITS_PER_DEGREE, lon[i] / UNITS_PER_DEGREE, Instant.ofEpochMilli(at)));
            }
            return points;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Small numbers of either sign become small unsigned numbers: 0, -1, 1, -2 -> 0, 1, 2, 3. */
    private static long zigzag(long n) {
        return (n << 1) ^ (n >> 63);
    }

    private static long unzigzag(long n) {
        return (n >>> 1) ^ -(n & 1);
    }

    /** Seven bits a byte, the lowest first; the top bit says that more follow. */
    private static void writeVarint(java.io.OutputStream out, long n) throws IOException {
        while ((n & ~0x7FL) != 0) {
            out.write((int) (n & 0x7F) | 0x80);
            n >>>= 7;
        }
        out.write((int) n);
    }

    private static long readVarint(DataInputStream in) throws IOException {
        long n = 0;
        for (int shift = 0; ; shift += 7) {
            int b = in.readUnsignedByte();
            n |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return n;
            }
        }
    }
}
