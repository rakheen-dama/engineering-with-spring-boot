package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * There is one form of every answer, so nobody chooses: whatever {@code Accept} says, even something that can't be read, a good
 * request gets its answer and a refused one its {@code code}. Else the one was a bare 406, and the other had no body.
 */
@Configuration(proxyBeanMethods = false)
class AcceptIgnored implements WebMvcConfigurer {

    @Override
    public void configureContentNegotiation(ContentNegotiationConfigurer negotiation) {
        negotiation.ignoreAcceptHeader(true).defaultContentType(MediaType.APPLICATION_JSON, MediaType.ALL);
    }
}
