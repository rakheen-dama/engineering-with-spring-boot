package com.engineeringwithspringboot.youtube.video.web;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * The demo page's files come from the jar, whose entries all carry the build's fixed timestamp (1980): from that a
 * browser guesses they are years old and caches them for months, so a changed page never reached it. They are served
 * with {@code Cache-Control: no-cache} and without Last-Modified (video-service.yaml), and with an ETag of their
 * content: the browser asks each time and gets a 304 unless the file changed.
 */
@Configuration
class DemoPageCaching {

    @Bean
    FilterRegistrationBean<ShallowEtagHeaderFilter> demoPageEtags() {
        var registration = new FilterRegistrationBean<>(new ShallowEtagHeaderFilter());
        registration.addUrlPatterns("/index.html", "/demo/*");
        // "/" reaches index.html by a forward (Spring's welcome page), which a filter sees only if it asks to.
        registration.setDispatcherTypes(jakarta.servlet.DispatcherType.REQUEST, jakarta.servlet.DispatcherType.FORWARD);
        return registration;
    }
}
