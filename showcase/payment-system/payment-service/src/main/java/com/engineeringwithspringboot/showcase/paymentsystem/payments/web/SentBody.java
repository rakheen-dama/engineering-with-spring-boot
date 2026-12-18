package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKey;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** Keeps the body's bytes as they were sent: an idempotency key is checked against a hash of exactly those. */
@ControllerAdvice(assignableTypes = PaymentIntentsController.class)
class SentBody extends RequestBodyAdviceAdapter {

    private static final String BYTES = SentBody.class.getName();

    private final HttpServletRequest request;                        // the current request's, through Spring's proxy

    SentBody(HttpServletRequest request) {
        this.request = request;
    }

    static IdempotencyKey key(HttpServletRequest request) {
        return IdempotencyKey.of(request.getHeader(IdempotencyKey.HEADER), request.getRequestURI(),
                (byte[]) request.getAttribute(BYTES));
    }

    @Override
    public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage input, MethodParameter parameter, Type type,
                                           Class<? extends HttpMessageConverter<?>> converter) throws IOException {
        var bytes = input.getBody().readAllBytes();
        request.setAttribute(BYTES, bytes);
        return new HttpInputMessage() {

            @Override
            public InputStream getBody() {
                return new ByteArrayInputStream(bytes);
            }

            @Override
            public HttpHeaders getHeaders() {
                return input.getHeaders();
            }
        };
    }
}
