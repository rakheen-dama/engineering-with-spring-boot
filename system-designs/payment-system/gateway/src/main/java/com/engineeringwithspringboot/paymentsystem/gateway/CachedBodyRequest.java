package com.engineeringwithspringboot.paymentsystem.gateway;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The request as the routes see it: the body, already read (the signature covers it), and the authenticated
 * merchant in {@code X-Merchant-Id}. Whatever the client sent as {@code X-Merchant-Id} or {@code Authorization} is
 * not passed on: the services trust only what the gateway established.
 */
class CachedBodyRequest extends HttpServletRequestWrapper {

    static final String MERCHANT_HEADER = "X-Merchant-Id";
    private static final Set<String> HIDDEN = Set.of("x-merchant-id", "authorization", "x-signature");

    private final byte[] body;
    private final String merchantId;

    CachedBodyRequest(HttpServletRequest request, byte[] body, String merchantId) {
        super(request);
        this.body = body;
        this.merchantId = merchantId;
    }

    @Override
    public ServletInputStream getInputStream() {
        var in = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                return in.read();
            }

            @Override
            public int read(byte[] b, int off, int len) {
                return in.read(b, off, len);
            }

            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
                throw new UnsupportedOperationException();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }

    @Override
    public int getContentLength() {
        return body.length;
    }

    @Override
    public long getContentLengthLong() {
        return body.length;
    }

    @Override
    public String getHeader(String name) {
        if (MERCHANT_HEADER.equalsIgnoreCase(name)) {
            return merchantId;
        }
        if ("content-length".equalsIgnoreCase(name)) {
            return String.valueOf(body.length);
        }
        return hidden(name) ? null : super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        var value = getHeader(name);
        if (MERCHANT_HEADER.equalsIgnoreCase(name) || "content-length".equalsIgnoreCase(name)) {
            return value == null ? Collections.emptyEnumeration() : Collections.enumeration(Set.of(value));
        }
        return hidden(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        var names = new LinkedHashSet<String>();
        for (var e = super.getHeaderNames(); e.hasMoreElements(); ) {
            var name = e.nextElement();
            if (!hidden(name)) {
                names.add(name);
            }
        }
        if (merchantId != null) {
            names.add(MERCHANT_HEADER);
        }
        return Collections.enumeration(names);
    }

    private boolean hidden(String name) {
        return HIDDEN.contains(name.toLowerCase(Locale.ROOT));
    }
}
