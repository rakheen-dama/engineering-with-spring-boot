package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties;
import java.time.InstantSource;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AuthBeans {

    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }

    @Bean
    SignedRequests signedRequests(SigningKeys keys, Nonces nonces, GatewayProperties properties, InstantSource clock) {
        return new SignedRequests(keys, nonces, properties.signatureWindow(), clock);
    }

    /** It belongs to the security chain of /v1; Boot would run every Filter bean on every path as well. */
    @Bean
    FilterRegistrationBean<SignedRequests> notByItself(SignedRequests filter) {
        var registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
