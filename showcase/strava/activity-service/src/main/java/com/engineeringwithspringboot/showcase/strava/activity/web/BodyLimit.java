package com.engineeringwithspringboot.showcase.strava.activity.web;

import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bounds request bodies, or any caller could make it parse megabytes. A declared {@code Content-Length} over the limit is
 * refused at once with 413; a body without one (chunked) is counted as it is read, and reading past the limit fails with
 * {@link TooLarge}, which {@link ApiErrors} answers with the same 413. How long the reading waits is taken off the request's
 * {@link Deadline}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
class BodyLimit extends OncePerRequestFilter {

    /** Reading a body went past the limit. */
    static final class TooLarge extends IOException {
        TooLarge(long limit) {
            super("request body larger than " + limit + " bytes");
        }
    }

    /** The one body that is larger: a piece of a route. */
    private static final Pattern POINTS = Pattern.compile("/api/athletes/[^/]+/activities/[^/]+/points/[^/]+");

    private final long forAll;
    private final long forPoints;

    BodyLimit(@Value("${api.max-body-size}") DataSize limit, @Value("${api.max-points-body-size}") DataSize points) {
        this.forAll = limit.toBytes();
        this.forPoints = points.toBytes();
    }

    private long limit(HttpServletRequest request) {
        return POINTS.matcher(request.getRequestURI()).matches() ? forPoints : forAll;
    }

    static boolean exceeded(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof TooLarge) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long limit = limit(request);
        long declared = request.getContentLengthLong();
        if (declared > limit) {
            Answers.write(response, Code.BODY_TOO_LARGE);
            return;
        }
        chain.doFilter(new Counted(request, limit), response);
    }

    /** A request whose body fails with {@link TooLarge} once more than {@code limit} bytes have been read. */
    private static final class Counted extends HttpServletRequestWrapper {

        private final long limit;
        private ServletInputStream counted;
        private BufferedReader reader;

        Counted(HttpServletRequest request, long limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (counted == null) {
                var in = super.getInputStream();
                counted = new ServletInputStream() {
                    private long read;

                    @Override
                    public int read() throws IOException {
                        long began = System.nanoTime();
                        int b = in.read();
                        Deadline.waitedForBody(System.nanoTime() - began);
                        if (b >= 0) {
                            count(1);
                        }
                        return b;
                    }

                    @Override
                    public int read(byte[] buffer, int offset, int length) throws IOException {
                        long began = System.nanoTime();
                        int n = in.read(buffer, offset, length);
                        Deadline.waitedForBody(System.nanoTime() - began);
                        if (n > 0) {
                            count(n);
                        }
                        return n;
                    }

                    private void count(int n) throws TooLarge {
                        read += n;
                        if (read > limit) {
                            throw new TooLarge(limit);
                        }
                    }

                    @Override
                    public boolean isFinished() {
                        return in.isFinished();
                    }

                    @Override
                    public boolean isReady() {
                        return in.isReady();
                    }

                    @Override
                    public void setReadListener(ReadListener listener) {
                        in.setReadListener(listener);
                    }
                };
            }
            return counted;
        }

        /** The same bytes, counted the same way. */
        @Override
        public BufferedReader getReader() throws IOException {
            if (reader == null) {
                var encoding = getCharacterEncoding();
                reader = new BufferedReader(new InputStreamReader(getInputStream(),
                        encoding == null ? StandardCharsets.UTF_8.name() : encoding));
            }
            return reader;
        }
    }
}
