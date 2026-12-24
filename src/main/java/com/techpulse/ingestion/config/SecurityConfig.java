package com.techpulse.ingestion.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Security configuration for the News Ingestion Service.
 * Supports optional internal API key enforcement for POST /api/ingestion/fetch
 * when {@code ingestion.internal-api-key} is configured.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final String internalApiKey;

    public SecurityConfig(@Value("${ingestion.internal-api-key:}") String internalApiKey) {
        this.internalApiKey = internalApiKey != null ? internalApiKey.trim() : "";
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            )
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                    "/",
                    "/api/ingestion/health",
                    "/api/ingestion/status",
                    "/api/ingestion/**",
                    "/actuator/health",
                    "/swagger-ui/**",
                    "/swagger-ui.html",
                    "/v3/api-docs/**",
                    "/error"
                ).permitAll()
                .anyRequest().authenticated()
            );

        if (!internalApiKey.isEmpty()) {
            http.addFilterBefore(new InternalApiKeyFilter(internalApiKey),
                UsernamePasswordAuthenticationFilter.class);
        }

        return http.build();
    }

    /**
     * Guards manual ingestion triggers when an internal shared key is configured.
     */
    static class InternalApiKeyFilter extends OncePerRequestFilter {

        private static final String HEADER_NAME = "X-Ingestion-Key";
        private final byte[] expectedKeyBytes;

        InternalApiKeyFilter(String expectedKey) {
            this.expectedKeyBytes = expectedKey.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !(HttpMethod.POST.matches(request.getMethod())
                && "/api/ingestion/fetch".equals(request.getRequestURI()));
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request,
                HttpServletResponse response,
                FilterChain filterChain) throws ServletException, IOException {
            String provided = request.getHeader(HEADER_NAME);
            if (provided == null || !MessageDigest.isEqual(
                    expectedKeyBytes,
                    provided.trim().getBytes(StandardCharsets.UTF_8))) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.getWriter().write("{\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Missing or invalid X-Ingestion-Key\"}");
                return;
            }
            filterChain.doFilter(request, response);
        }
    }
}
