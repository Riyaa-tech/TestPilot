package com.testpilot.config;

import com.testpilot.github.ActionsOidc;
import com.testpilot.github.GitHubProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Who may call what.
 *
 * <ul>
 *   <li>Public: health, system status, API docs.</li>
 *   <li>Webhook: public URL, but the controller accepts only GitHub-signed bodies (HMAC).</li>
 *   <li>Action endpoints (selections, results): a GitHub Actions OIDC token is required.</li>
 *   <li>Everything else: denied ("deny by default", so a forgotten endpoint is never public).
 *       Dashboard login comes with the dashboard milestone.</li>
 * </ul>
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
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                // Authenticated by its HMAC signature inside the controller, not by a login.
                .requestMatchers(HttpMethod.POST, "/api/v1/github/webhook").permitAll()
                // Called by the TestPilot Action with a GitHub Actions OIDC token.
                .requestMatchers(HttpMethod.POST, "/api/v1/selections", "/api/v1/runs/*/results")
                    .authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(o -> o.jwt(jwt -> { }));
        return http.build();
    }

    /** Checks Actions tokens against GitHub's published keys (fetched lazily and cached). */
    @Bean
    @ConditionalOnMissingBean
    JwtDecoder actionsTokenDecoder(GitHubProperties github) {
        return ActionsOidc.decoder(github.oidc());
    }

    /**
     * No username/password accounts exist in TestPilot (users will log in with GitHub).
     * Declaring an empty user store stops Spring Boot from generating a default password.
     */
    @Bean
    UserDetailsService noLocalUsers() {
        return new InMemoryUserDetailsManager();
    }
}
