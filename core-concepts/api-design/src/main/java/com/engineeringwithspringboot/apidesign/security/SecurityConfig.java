package com.engineeringwithspringboot.apidesign.security;

import org.springframework.beans.factory.annotation.Value;
import jakarta.servlet.DispatcherType;
import com.engineeringwithspringboot.apidesign.errors.SecurityErrors;
import com.engineeringwithspringboot.apidesign.ratelimit.Limiter;
import com.engineeringwithspringboot.apidesign.ratelimit.RateLimitFilter;
import com.engineeringwithspringboot.apidesign.ratelimit.RateLimitProperties;
import com.engineeringwithspringboot.apidesign.ratelimit.RateLimits;
import com.engineeringwithspringboot.apidesign.session.SessionFilter;
import com.engineeringwithspringboot.apidesign.session.SessionStore;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Deny by default: an endpoint is public only if {@link PublicEndpoints} names it. Callers prove who they are with
 * a Keycloak JWT ({@code Authorization: Bearer}), an API key ({@code X-Api-Key}) or, episode 10, a session cookie;
 * what they may then do is episode 8's access policy, checked in the handlers. The rate limiter (episode 9) runs
 * once the caller is known.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ApiKeys apiKeys, SecurityErrors errors,
                                    Map<String, SessionStore> sessions, Map<String, Limiter> limiters,
                                    RateLimits buckets, RateLimitProperties limits,
                                    @Value("${ewsb.demo.client-selects-policies:false}") boolean clientSelects)
            throws Exception {
        // CSRF protection guards cookie logins in browsers. Bearer tokens and API keys are not sent by the browser on
        // its own; episode 10's session cookie is SameSite=Strict, which other sites' pages cannot make it send.
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> {
                    requests.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    for (var endpoint : PublicEndpoints.ALL) {
                        requests.requestMatchers(endpoint.method(), endpoint.pattern()).permitAll();
                    }
                    requests.anyRequest().authenticated();
                })
                .oauth2ResourceServer(o -> o.jwt(jwt -> jwt.jwtAuthenticationConverter(new KeycloakRoles()))
                        .authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .exceptionHandling(e -> e.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .addFilterBefore(new ApiKeyFilter(apiKeys), BearerTokenAuthenticationFilter.class)
                .addFilterBefore(new SessionFilter(sessions), BearerTokenAuthenticationFilter.class)   // episode 10
                .addFilterAfter(new RateLimitFilter(limiters, buckets, limits, errors::tooManyRequests, clientSelects),
                        BearerTokenAuthenticationFilter.class);                                         // episode 9
        return http.build();
    }
}
