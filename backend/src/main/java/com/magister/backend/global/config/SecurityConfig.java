package com.magister.backend.global.config;

import com.magister.backend.domain.user.repository.UserRepository;
import com.magister.backend.domain.user.security.AuthRequestLimiter;
import com.magister.backend.domain.user.security.SessionAccountFilter;
import com.magister.backend.domain.user.security.SessionAuthenticationService;
import com.magister.backend.global.security.AuthRateLimitFilter;
import com.magister.backend.global.security.SecurityResponseHandler;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.List;

@Configuration
@EnableConfigurationProperties(AuthRateLimitProperties.class)
public class SecurityConfig {
    @Bean
    AuthenticationManager authenticationManager(
            UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    @Bean
    HttpSessionSecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(
            HttpSessionCsrfTokenRepository csrfTokenRepository) {
        return new CompositeSessionAuthenticationStrategy(
                List.of(
                        new ChangeSessionIdAuthenticationStrategy(),
                        new CsrfAuthenticationStrategy(csrfTokenRepository)));
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
                    List<String> allowedOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(
                allowedOrigins.stream()
                        .map(String::strip)
                        .filter(origin -> !origin.isEmpty())
                        .map(SecurityConfig::validateCorsOrigin)
                        .distinct()
                        .toList());
        configuration.setAllowedMethods(
                List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Content-Type", "X-CSRF-TOKEN", "Accept"));
        configuration.setExposedHeaders(List.of("Content-Disposition"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    private static String validateCorsOrigin(String origin) {
        String errorMessage = "CORS_ALLOWED_ORIGINS must contain comma-separated HTTP(S) origins.";
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(errorMessage);
        }

        if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || !("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath()))) {
            throw new IllegalArgumentException(errorMessage);
        }
        return origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            SecurityResponseHandler securityResponseHandler,
            HttpSessionSecurityContextRepository securityContextRepository,
            HttpSessionCsrfTokenRepository csrfTokenRepository,
            UserRepository userRepository,
            SessionAuthenticationService sessionAuthenticationService,
            AuthRequestLimiter authRequestLimiter,
            ObjectMapper objectMapper,
            @Value("${springdoc.api-docs.enabled:true}") boolean apiDocsEnabled,
            @Value("${springdoc.swagger-ui.enabled:true}") boolean swaggerUiEnabled)
            throws Exception {
        // CSRF 기본값 유지: /api/user/csrf에서 마스킹된 토큰을 받아 헤더로 전달한다.
        // 저장소를 로그인 처리와 공유해 요청 사이에서 동일한 세션 인증을 복원한다.
        http.cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository))
                .headers(
                        headers ->
                                headers.contentSecurityPolicy(
                                                csp ->
                                                        csp.policyDirectives(
                                                                "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'"))
                                        .referrerPolicy(
                                                referrer ->
                                                        referrer.policy(
                                                                ReferrerPolicyHeaderWriter
                                                                        .ReferrerPolicy
                                                                        .STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                                        .httpStrictTransportSecurity(
                                                hsts ->
                                                        hsts.includeSubDomains(true)
                                                                .maxAgeInSeconds(31536000)))
                .securityContext(
                        context -> context.securityContextRepository(securityContextRepository))
                .addFilterAfter(
                        new AuthRateLimitFilter(authRequestLimiter, objectMapper),
                        CsrfFilter.class)
                .addFilterBefore(
                        new SessionAccountFilter(userRepository, sessionAuthenticationService),
                        AuthorizationFilter.class)
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(
                        auth -> {
                            auth.requestMatchers(
                                            HttpMethod.POST,
                                            "/api/user",
                                            "/api/user/login",
                                            "/api/user/email/check")
                                    .permitAll()
                                    .requestMatchers(HttpMethod.GET, "/api/user/csrf", "/api/health")
                                    .permitAll();
                            if (apiDocsEnabled || swaggerUiEnabled) {
                                auth.requestMatchers(
                                                "/v3/api-docs/**",
                                                "/swagger-ui/**",
                                                "/swagger-ui.html")
                                        .permitAll();
                            }
                            auth.anyRequest().authenticated();
                        })
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(securityResponseHandler)
                                        .accessDeniedHandler(securityResponseHandler))
                // 기본 LogoutFilter가 CSRF 확인 후 세션 무효화와 동일 속성(SameSite·Secure) 쿠키 삭제를 수행한다.
                .logout(
                        logout ->
                                logout.logoutUrl("/api/user/logout")
                                        .addLogoutHandler(
                                                (request, response, authentication) ->
                                                        sessionAuthenticationService
                                                                .invalidateSession(
                                                                        request, response))
                                        .logoutSuccessHandler(securityResponseHandler));
        return http.build();
    }
}
