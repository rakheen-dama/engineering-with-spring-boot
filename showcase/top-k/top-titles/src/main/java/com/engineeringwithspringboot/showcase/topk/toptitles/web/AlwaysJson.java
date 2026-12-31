package com.engineeringwithspringboot.showcase.topk.toptitles.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** There is one form of every answer, whatever {@code Accept} says: a browser that asks for a file gets an error it can read. */
@Configuration(proxyBeanMethods = false)
class AlwaysJson implements WebMvcConfigurer {

    @Override
    public void configureContentNegotiation(ContentNegotiationConfigurer negotiation) {
        negotiation.ignoreAcceptHeader(true).defaultContentType(MediaType.APPLICATION_JSON);
    }
}
