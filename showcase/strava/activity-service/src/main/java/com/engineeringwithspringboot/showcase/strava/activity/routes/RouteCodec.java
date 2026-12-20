package com.engineeringwithspringboot.showcase.strava.activity.routes;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * A route as one block of bytes, about 4 a point. It is written column by column, each number as the difference from what the
 * one before predicts: a runner's next position is metres away, and the next point comes as long after the last as that one
 * did. The differences are small whole numbers, written as variable-length integers and deflated.
 * <p>
 * Positions are kept to six decimals (11 cm at most), as the phones send them; times to the millisecond.
 */
public final class RouteCodec {

    private static final double UNITS_PER_DEGREE = 1e6;

    private RouteCodec() {
    }

    public static byte[] encode(Points points) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new BufferedOutputStream(new DeflaterOutputStream(bytes))) {
            write(out, points.size());
            writeDegrees(out, points.lat());
            writeDegrees(out, points.lon());
            long previous = 0;
            long step = 0;
            for (long at : points.at()) {
                write(out, zigzag(at - previous - step));                // 0 while points come at a steady interval
                step = at - previous;
                previous = at;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void writeDegrees(OutputStream out, double[] column) throws IOException {
        long previous = 0;
        for (double degrees : column) {
            long units = Math.round(degrees * UNITS_PER_DEGREE);
            write(out, zigzag(units - previous));
            previous = units;
        }
    }

    public static Points decode(byte[] data) {
        try (var in = new Reader(data)) {
            var points = Points.ofSize(in.size());
            in.startColumn();
            for (int i = 0; i < in.size(); i++) {
                points.lat()[i] = in.degrees();
            }
            in.startColumn();
            for (int i = 0; i < in.size(); i++) {
                points.lon()[i] = in.degrees();
            }
            in.startColumn();
            for (int i = 0; i < in.size(); i++) {
                points.at()[i] = in.time();
            }
            return points;
        }
    }

    /** Reads the numbers one after the other: all latitudes, all longitudes, all times. */
    static final class Reader implements AutoCloseable {

        private final InputStream in;
        private final int size;
        private long value;
        private long step;

        Reader(byte[] data) {
            in = new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(data)));
            size = (int) read();
        }

        int size() {
            return size;
        }

        void startColumn() {
            value = 0;
            step = 0;
        }

        double degrees() {
            return (value += unzigzag(read())) / UNITS_PER_DEGREE;
        }

        long time() {
            step += unzigzag(read());
            return value += step;
        }

        /** Seven bits a byte, the lowest first; the top bit says that more follow. */
        private long read() {
            try {
                long n = 0;
                for (int shift = 0; ; shift += 7) {
                    int b = in.read();
                    if (b < 0) {
                        throw new EOFException("a route ends too early");
                    }
                    n |= (long) (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        return n;
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            try {
                in.close();                              // gives back the inflater's memory, which isn't on the heap
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private static void write(OutputStream out, long n) throws IOException {
        while ((n & ~0x7FL) != 0) {
            out.write((int) (n & 0x7F) | 0x80);
            n >>>= 7;
        }
        out.write((int) n);
    }

    /** Small numbers of either sign become small unsigned ones: 0, -1, 1, -2 -> 0, 1, 2, 3. */
    private static long zigzag(long n) {
        return (n << 1) ^ (n >> 63);
    }

    private static long unzigzag(long n) {
        return (n >>> 1) ^ -(n & 1);
    }
}
