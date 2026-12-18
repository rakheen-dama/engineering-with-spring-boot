package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth.DashboardSession;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth.SignedRequests;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused.Code;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.web.PagePolicy;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.web.Problems;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * Two logins, and neither opens the other's paths (contracts/README.md, "Who is calling"): each has a chain of its own,
 * which knows nothing of the other. {@code /v1} looks at the signature only and has no session; {@code /api} looks at the
 * session only. The card fields and the dashboard's files are open. What isn't listed needs a login.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain cardFields(HttpSecurity http) throws Exception {
        return withoutASession(http.securityMatcher("/v1/elements/**"))
                .authorizeHttpRequests(paths -> paths.anyRequest().permitAll())
                .headers(headers -> headers.disable())      // card-vault's own, unchanged (contracts/card-fields.md)
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain merchantApi(HttpSecurity http, SignedRequests signedRequests) throws Exception {
        return withoutASession(http.securityMatcher("/v1/**"))
                .addFilterBefore(signedRequests, AuthorizationFilter.class)
                .authorizeHttpRequests(paths -> paths.anyRequest().authenticated())
                .build();
    }

    @Bean
    @Order(3)
    SecurityFilterChain dashboardApi(HttpSecurity http, DashboardSession session, CookieCsrfTokenRepository csrfTokens,
                                     PagePolicy policy) throws Exception {
        return plain(http.securityMatcher("/api/**"))
                .authorizeHttpRequests(paths -> paths
                        .requestMatchers(HttpMethod.DELETE, "/api/session").authenticated()
                        .requestMatchers("/api/session", "/api/meta", "/api/system/health", "/api/docs/**").permitAll()
                        .requestMatchers("/api/operator/**", "/api/demo/**").hasRole("OPERATOR")
                        .requestMatchers("/api/payments/**", "/api/balance/**", "/api/developers/**",
                                "/api/webhook-endpoints/**", "/api/webhook-deliveries/**").hasRole("MERCHANT")
                        .anyRequest().authenticated())
                .securityContext(context -> context.securityContextRepository(session))
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens)
                        .csrfTokenRequestHandler(new HeaderOnly()))
                .headers(headers -> page(headers, policy))
                .exceptionHandling(refusals -> refusals
                        .authenticationEntryPoint((request, response, e) ->
                                Problems.write(response, new Refused(Code.NOT_SIGNED_IN, "sign in first")))
                        .accessDeniedHandler((request, response, e) -> Problems.write(response,
                                e instanceof CsrfException
                                        ? new Refused(Code.CSRF, "send the XSRF-TOKEN cookie's value as X-XSRF-TOKEN")
                                        : new Refused(Code.WRONG_ROLE, "this account may not do that"))))
                .build();
    }

    @Bean
    @Order(4)
    SecurityFilterChain everythingElse(HttpSecurity http, PagePolicy policy) throws Exception {
        return withoutASession(http)
                .authorizeHttpRequests(paths -> paths.anyRequest().permitAll())
                .headers(headers -> page(headers, policy).cacheControl(cache -> cache.disable()))   // DashboardFiles' own
                .build();
    }

    /** The dashboard reads the cookie and sends its value back as a header, which no other origin's page can do. */
    @Bean
    CookieCsrfTokenRepository csrfTokens(@Value("${server.servlet.session.cookie.secure}") boolean secure) {
        var tokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
        tokens.setCookieCustomizer(cookie -> cookie.secure(secure).sameSite("Strict"));
        return tokens;
    }

    private static HeadersConfigurer<HttpSecurity> page(HeadersConfigurer<HttpSecurity> headers, PagePolicy policy) {
        return headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(policy.directives()))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER));
    }

    /** Spring's would take the token from a form parameter too, which is what a page elsewhere can send. */
    private static final class HeaderOnly extends CsrfTokenRequestAttributeHandler {

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
            return request.getHeader(token.getHeaderName());
        }
    }

    private static HttpSecurity withoutASession(HttpSecurity http) throws Exception {
        return plain(http)
                .csrf(csrf -> csrf.disable())
                .securityContext(context -> context.securityContextRepository(
                        new RequestAttributeSecurityContextRepository()));
    }

    /**
     * Without what Spring Security adds for logins of its own. Two of its defaults look into the session on every
     * request, open paths included, which would then fail with Redis: session management, and the session id it notes
     * down about someone who isn't signed in.
     */
    private static HttpSecurity plain(HttpSecurity http) throws Exception {
        var anonymous = new AnonymousAuthenticationFilter(UUID.randomUUID().toString());
        anonymous.setAuthenticationDetailsSource(request -> null);
        return http
                .sessionManagement(sessions -> sessions.disable())
                .anonymous(nobody -> nobody.authenticationFilter(anonymous))
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable());
    }
}
