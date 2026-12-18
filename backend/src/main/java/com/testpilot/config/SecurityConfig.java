package com.testpilot.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Foundation security rules.
 *
 * <p>Only health, system status and API docs are public. Everything else is denied until
 * real authentication arrives in M7 (GitHub login for users, OIDC tokens for GitHub Actions,
 * HMAC signatures for webhooks). "Deny by default" means a forgotten endpoint is never
 * accidentally public.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // The API is stateless (no browser session cookies), so CSRF tokens are not needed.
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                .requestMatchers("/api/v1/system/**").permitAll()
                // Authenticated by its HMAC signature inside the controller, not by a login.
                .requestMatchers(HttpMethod.POST, "/api/v1/github/webhook").permitAll()
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .anyRequest().denyAll());
        return http.build();
    }

    /**
     * No username/password accounts exist in TestPilot (users log in with GitHub in M7).
     * Declaring an empty user store stops Spring Boot from generating a default password.
     */
    @Bean
    UserDetailsService noLocalUsers() {
        return new InMemoryUserDetailsManager();
    }
}
