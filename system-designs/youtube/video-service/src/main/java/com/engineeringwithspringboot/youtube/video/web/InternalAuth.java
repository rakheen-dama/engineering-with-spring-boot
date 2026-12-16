package com.engineeringwithspringboot.youtube.video.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The internal API ({@code /internal/**}) answers processing-service only: it must present the shared token
 * ({@code video.internal-token}), compared in constant time; 401 otherwise. The gateway doesn't route it either, but
 * that isn't what protects it: anything on the network could reach video-service directly.
 */
@Configuration
class InternalAuth implements HandlerInterceptor, WebMvcConfigurer {

    private final byte[] expected;

    InternalAuth(@Value("${video.internal-token}") String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("video.internal-token must be set");
        }
        this.expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/internal/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        var auth = request.getHeader("Authorization");
        if (auth != null && MessageDigest.isEqual(expected, auth.getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return false;
    }
}
