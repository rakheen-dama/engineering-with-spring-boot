package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.ExchangeDeadline;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import org.apache.catalina.connector.ClientAbortException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * How long a request may wait for its caller: 6 s in all for a body ({@code api.max-body-time}), which leaves the service 2 s of
 * the exchange's 8 ({@code ExchangeDeadline}); and an answer must have left 8 s after it began ({@code api.max-answer-time}).
 * One that says nothing at all for 5 s is Tomcat's to end ({@code server.tomcat.connection-timeout}); these are for what
 * trickles. Otherwise callers that have lost their signal would hold the places ({@code Places}) until nobody else got one.
 * Looked at whenever something came or went, so it can take one silence, 5 s, longer.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 6)
class SlowCallers extends OncePerRequestFilter {

    private static final String GAVE_UP = SlowCallers.class.getName() + ".gaveUp";

    /** The caller took too long: nobody else is to blame. */
    static final class TooSlow extends IOException {
        TooSlow() {
            super("the caller took too long");
        }
    }

    private final long mostForABody;
    private final long mostForAnAnswer;

    SlowCallers(@Value("${api.max-body-time}") Duration body, @Value("${api.max-answer-time}") Duration answer) {
        this.mostForABody = body.toNanos();
        this.mostForAnAnswer = answer.toNanos();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(new FromTheCaller(request), new ToTheCaller(request, response));
        } catch (ServletException | RuntimeException e) {
            if (tooSlow(e)) {
                throw new ClientAbortException(e);               // Tomcat closes the connection, without a word in the log
            }
            throw e;
        }
    }

    static boolean tooSlow(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof TooSlow) {
                return true;
            }
        }
        return false;
    }

    /** Whether the rest of the request's body isn't worth waiting for. */
    static boolean gaveUpOn(ServletRequest request) {
        return request.getAttribute(GAVE_UP) != null;
    }

    /** Counts the time spent waiting for the body, and not the time the service takes to accept it. */
    private final class FromTheCaller extends HttpServletRequestWrapper {

        private long waited;

        FromTheCaller(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            var in = super.getInputStream();
            return new ServletInputStream() {

                @Override
                public int read() throws IOException {
                    var one = new byte[1];
                    return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    long began = System.nanoTime();
                    try {
                        int read = in.read(buffer, offset, length);
                        waited += System.nanoTime() - began;
                        if (waited > mostForABody && !in.isFinished()) {
                            throw new TooSlow();
                        }
                        return read;
                    } catch (IOException e) {
                        setAttribute(GAVE_UP, true);
                        throw e;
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
    }

    /** Gives an answer up as a whole: what the service still has to say isn't waited for either. */
    private final class ToTheCaller extends HttpServletResponseWrapper {

        private final HttpServletRequest request;
        private ServletOutputStream timed;
        private boolean begun;
        private long start;
        private long waited;

        ToTheCaller(HttpServletRequest request, HttpServletResponse response) {
            super(response);
            this.request = request;
        }

        @Override
        public void resetBuffer() {
            super.resetBuffer();
            begun = false;                                       // another answer, an error's
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (timed == null) {
                timed = new Timed(super.getOutputStream());
            }
            return timed;
        }

        private void write(Writing writing) throws IOException {
            long now = System.nanoTime();
            if (!begun) {
                begun = true;
                start = now;
                waited = 0;
            }
            try {
                writing.run();
                long then = System.nanoTime();
                waited += then - now;
                if (then - start > mostForAnAnswer) {
                    throw waited > (then - start) / 2 ? new TooSlow() : new SocketTimeoutException("the whole answer took too long");
                }
            } catch (IOException e) {
                ExchangeDeadline.giveUp(request);
                throw e;
            }
        }

        private final class Timed extends ServletOutputStream {

            private final ServletOutputStream out;

            Timed(ServletOutputStream out) {
                this.out = out;
            }

            @Override
            public void write(int b) throws IOException {
                ToTheCaller.this.write(() -> out.write(b));
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                ToTheCaller.this.write(() -> out.write(buffer, offset, length));
            }

            @Override
            public void flush() throws IOException {
                ToTheCaller.this.write(out::flush);
            }

            @Override
            public void close() throws IOException {
                out.close();
            }

            @Override
            public boolean isReady() {
                return out.isReady();
            }

            @Override
            public void setWriteListener(WriteListener listener) {
                out.setWriteListener(listener);
            }
        }
    }

    private interface Writing {
        void run() throws IOException;
    }
}
