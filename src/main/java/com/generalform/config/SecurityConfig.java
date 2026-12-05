package com.generalform.config;

import com.generalform.security.JwtAuthFilter;
import com.generalform.security.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.ArrayList;
import java.util.List;

/**
 * Enterprise security configuration, gated by app.security.require-auth:
 *
 *  - require-auth=false (DEFAULT, backward compatible): the API stays open,
 *    matching the current production behavior.
 *  - require-auth=true: JWT bearer authentication is enforced for /api/**,
 *    compliance endpoints require ADMIN (audit reads: ADMIN or AUDITOR),
 *    and docs/health stay public.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Value("${cors.allowed-origins}")
    private String allowedOrigins;

    @Value("${app.security.require-auth:false}")
    private boolean requireAuth;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtAuthFilter jwtAuthFilter) throws Exception {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> {
                if (requireAuth) {
                    auth
                        .requestMatchers(
                            "/api/auth/**",
                            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
                            "/actuator/health/**", "/actuator/info", "/actuator/flyway"
                        ).permitAll()
                        .requestMatchers("/api/compliance/audit", "/api/compliance/audit/verify")
                            .hasAnyRole("ADMIN", "AUDITOR")
                        .requestMatchers("/api/compliance/**").hasRole("ADMIN")
                        .anyRequest().authenticated();
                } else {
                    auth.anyRequest().permitAll();
                }
            });
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public UserDetailsService userDetailsService(UserRepository userRepository) {
        return username -> userRepository.findByUsername(username)
            .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowCredentials(true);

        // Allow the Vite dev server (any localhost port) and the deployed
        // Azure frontends. Patterns (not exact origins) are used so that
        // credentials stay permitted and wildcard ports/subdomains work.
        List<String> patterns = new ArrayList<>(List.of(
                "http://localhost:*",
                "https://*.azurewebsites.net",
                "https://i2vworld.com"));
        if (allowedOrigins != null && !allowedOrigins.isBlank()) {
            for (String o : allowedOrigins.split(",")) {
                String t = o.trim();
                if (!t.isEmpty()) {
                    patterns.add(t);
                }
            }
        }
        config.setAllowedOriginPatterns(patterns);
        config.setAllowedHeaders(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
