package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.web.Problems;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Deny by default: what is listed here is open, and every other path under {@code /api} and {@code /v1} is refused until
 * its login exists (contracts/README.md, "Who is calling"). The rest is the UI's static files.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    SecurityFilterChain paths(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(paths -> paths
                        .requestMatchers("/api/meta", "/api/system/health", "/api/docs/**").permitAll()
                        .requestMatchers("/api/**", "/v1/**").denyAll()
                        .anyRequest().permitAll())
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .exceptionHandling(refusals -> refusals
                        .authenticationEntryPoint((request, response, e) -> Problems.write(response,
                                HttpStatus.UNAUTHORIZED, "not-signed-in", "sign in first"))
                        .accessDeniedHandler((request, response, e) -> Problems.write(response,
                                HttpStatus.FORBIDDEN, "wrong-role", "this account may not do that")))
                .build();
    }
}
