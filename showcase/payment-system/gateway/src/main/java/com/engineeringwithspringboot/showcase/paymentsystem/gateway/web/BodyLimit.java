package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The one place that reads request bodies off the wire: at most {@code api.max-body-size} (64 KB), whole, before
 * anything else. A larger one is a 413, whether it said its length or came in chunks. Everything after works on the
 * same bytes in memory: {@link #body} is what a signature covers, and what the routes forward.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
public class BodyLimit extends OncePerRequestFilter {

    private static final String BODY = BodyLimit.class.getName() + ".body";

    private final int limit;

    BodyLimit(@Value("${api.max-body-size:64KB}") DataSize limit) {
        this.limit = Math.toIntExact(limit.toBytes());
    }

    /** The bytes of this request's body; none when it has none. */
    public static byte[] body(HttpServletRequest request) {
        return (byte[]) request.getAttribute(BODY);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > limit) {
            tooLarge(response);
            return;
        }
        byte[] body;
        try {
            body = request.getInputStream().readNBytes(limit + 1);
        } catch (IOException e) {
            Problems.write(response, HttpStatus.BAD_REQUEST, "invalid-request", "the request body broke off");
            return;
        }
        if (body.length > limit) {
            tooLarge(response);
            return;
        }
        request.setAttribute(BODY, body);
        chain.doFilter(new Buffered(request, body), response);
    }

    private void tooLarge(HttpServletResponse response) throws IOException {
        Problems.write(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
                "the request body is too large (at most " + limit + " bytes)");
    }

    private static final class Buffered extends HttpServletRequestWrapper {

        private final ServletInputStream in;

        Buffered(HttpServletRequest request, byte[] body) {
            super(request);
            this.in = new InMemory(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return in;
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    private static final class InMemory extends ServletInputStream {

        private final ByteArrayInputStream bytes;

        InMemory(byte[] body) {
            this.bytes = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return bytes.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return bytes.read(buffer, offset, length);
        }

        @Override
        public boolean isFinished() {
            return bytes.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException();
        }
    }
}
