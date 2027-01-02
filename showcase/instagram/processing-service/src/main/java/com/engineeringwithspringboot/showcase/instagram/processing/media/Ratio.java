package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.Locale;

/**
 * An exact fraction, for times and picture rates: 23.976 is 24000/1001, and rounding it once per piece would let picture and
 * sound part. Written as {@code 24000/1001} or {@code 25}, as ffmpeg reads it.
 */
public record Ratio(BigInteger over, BigInteger under) implements Comparable<Ratio> {

    public static final Ratio ZERO = of(0);

    public Ratio {
        if (under.signum() == 0) {
            throw new ArithmeticException("a fraction over zero");
        }
        var common = under.signum() < 0 ? over.gcd(under).negate() : over.gcd(under);
        over = over.divide(common);
        under = under.divide(common);
    }

    public static Ratio of(long whole) {
        return new Ratio(BigInteger.valueOf(whole), BigInteger.ONE);
    }

    public static Ratio of(long over, long under) {
        return new Ratio(BigInteger.valueOf(over), BigInteger.valueOf(under));
    }

    /** {@code 24000/1001}, {@code 25} or {@code 10.04}. */
    @JsonCreator
    public static Ratio parse(String text) {
        int slash = text.indexOf('/');
        if (slash >= 0) {
            return new Ratio(new BigInteger(text.substring(0, slash)), new BigInteger(text.substring(slash + 1)));
        }
        var decimal = new BigDecimal(text);
        return decimal.scale() <= 0 ? new Ratio(decimal.toBigIntegerExact(), BigInteger.ONE)
                : new Ratio(decimal.unscaledValue(), BigInteger.TEN.pow(decimal.scale()));
    }

    public Ratio plus(Ratio other) {
        return new Ratio(over.multiply(other.under).add(other.over.multiply(under)), under.multiply(other.under));
    }

    public Ratio minus(Ratio other) {
        return plus(new Ratio(other.over.negate(), other.under));
    }

    public Ratio times(Ratio other) {
        return new Ratio(over.multiply(other.over), under.multiply(other.under));
    }

    public Ratio by(Ratio other) {
        return new Ratio(over.multiply(other.under), under.multiply(other.over));
    }

    public Ratio min(Ratio other) {
        return compareTo(other) <= 0 ? this : other;
    }

    /** To the nearest whole number; a half goes to the even one. */
    public long round() {
        var twice = over.shiftLeft(1);
        var floor = floor(twice.add(under), under.shiftLeft(1));           // a half rounds up here,
        boolean half = twice.add(under).mod(under.shiftLeft(1)).signum() == 0;
        return (half && floor.testBit(0) ? floor.subtract(BigInteger.ONE) : floor).longValueExact();   // and to even here
    }

    private static BigInteger floor(BigInteger a, BigInteger b) {
        var parts = a.divideAndRemainder(b);
        return parts[1].signum() < 0 ? parts[0].subtract(BigInteger.ONE) : parts[0];
    }

    @Override
    public int compareTo(Ratio other) {
        return over.multiply(other.under).compareTo(other.over.multiply(under));
    }

    public double toDouble() {
        return new BigDecimal(over).divide(new BigDecimal(under), MathContext.DECIMAL64).doubleValue();
    }

    /** With six decimals: how every time is given to ffmpeg. */
    public String seconds() {
        return String.format(Locale.ROOT, "%.6f", toDouble());
    }

    @JsonValue
    @Override
    public String toString() {
        return under.equals(BigInteger.ONE) ? over.toString() : over + "/" + under;
    }
}
